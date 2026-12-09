package it.gov.pagopa.emd.ar.backoffice.service.auth.keycloak;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPagopaCredentialsDTOV1;
import it.gov.pagopa.emd.ar.backoffice.config.WebClientRetrySpecs;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Creates Keycloak OIDC clients for TPP onboarding and associates them with the TPP group.
 *
 * <p>Client creation is <strong>idempotent</strong>: if a 409 Conflict is returned (the
 * client already exists — e.g., after a partial failure and retry), the method looks up
 * the existing client by {@code clientId} and proceeds with the group-linking step.
 * This makes the whole TPP creation flow safe to retry without leaving duplicate clients.
 *
 * <p><strong>Atomicity / compensation:</strong> if the post-creation steps (group linking
 * or entityId mapper) fail after a <em>newly created</em> client, the client is deleted
 * from Keycloak so no orphan client is left behind. If the compensation itself fails, the
 * error is logged and the original exception is still propagated (worst case: a single
 * inert client, subject to manual reconciliation). Pre-existing clients (409 path) are
 * never deleted during compensation.
 *
 * <p>The TPP group ID is resolved once and cached for the lifetime of the application,
 * since the group name is static configuration.
 */
@Service
@Slf4j
public class KeycloakClientServiceImpl extends AbstractKeycloakService implements KeycloakClientService {

    private final WebClient webClient;
    private final KeycloakTokenService tokenService;
    private final String tppGroupName;

    private static final String KEYCLOAK = "KEYCLOAK";

    /**
     * OAuth2 grant type used by all TPP PagoPA clients. These clients are created with
     * {@code serviceAccountsEnabled=true} and {@code directAccessGrantsEnabled=false},
     * so the only supported flow is {@code client_credentials}.
     */
    private static final String PAGOPA_GRANT_TYPE = "client_credentials";

    /** Lazy cache for the TPP group UUID — resolved once, never changes at runtime. */
    private final AtomicReference<String> cachedTppGroupId = new AtomicReference<>();

    public KeycloakClientServiceImpl(
            WebClient webClient,
            ObjectMapper objectMapper,
            KeycloakTokenService tokenService,
            @Value("${keycloak.auth-server-url}") String authServerUrl,
            @Value("${keycloak.realm}") String realm,
            @Value("${keycloak.groups.tpp-name}") String tppGroupName) {
        super(authServerUrl, realm, objectMapper);
        this.webClient = webClient;
        this.tokenService = tokenService;
        this.tppGroupName = tppGroupName;
    }

    /** {@inheritDoc} */
    @Override
    public Mono<String> createKeycloakClient(String clientId, String entityId, String tppId, String businessName) {
        log.info("[AR-BFF][CREATE_CLIENT] Starting process for clientId={}", clientId);

        return tokenService.getManagerToken()
                .flatMap(adminToken -> resolveInternalClientId(adminToken, clientId, businessName)
                        .flatMap(resolution -> {
                            if (!resolution.newlyCreated()) {
                                log.info("[AR-BFF][CREATE_CLIENT] Client already existed, skipping group/mapper setup for clientId={}", clientId);
                                return Mono.empty();
                            }
                            return Mono.when(
                                    linkClientToGroup(adminToken, resolution.internalId(), clientId),
                                    addHardcodedClaimMappers(adminToken, resolution.internalId(),
                                            Map.of("sub", entityId, "tppId", tppId)),
                                    moveServiceAccountScopeToOptional(adminToken, resolution.internalId())
                            ).onErrorResume(ex ->
                                    compensateDeleteKcClient(adminToken, resolution.internalId(), clientId, ex)
                            );
                        })
                )
                .thenReturn(clientId)
                .doOnSuccess(res -> log.info("[AR-BFF][CREATE_CLIENT] Successfully created client: {}", clientId))
                .doOnError(e -> log.error("[AR-BFF][CREATE_CLIENT] Failed: {}", e.getMessage()));
    }

    /** {@inheritDoc} */
    @Override
    public Mono<Void> deleteKeycloakClient(String clientId) {
        log.info("[AR-BFF][DELETE_CLIENT] Deleting Keycloak client for clientId={}", clientId);
        return tokenService.getManagerToken()
                .flatMap(adminToken -> findClientInternalId(adminToken, clientId)
                        .flatMap(internalId -> webClient.delete()
                                .uri(adminUri("/clients/{id}", internalId))
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .retrieve()
                                .onStatus(HttpStatusCode::isError, response ->
                                        response.bodyToMono(String.class)
                                                .flatMap(body -> handleKeycloakError("deleteClient", body)))
                                .toBodilessEntity()
                                .retryWhen(WebClientRetrySpecs.transientNetwork())
                                .then()
                        )
                        .onErrorResume(ExternalServiceException.class, ex -> {
                            // findClientInternalId throws ExternalServiceException when not found
                            if (ex.getMessage() != null && ex.getMessage().contains("Client not found")) {
                                log.warn("[AR-BFF][DELETE_CLIENT] Client not found in Keycloak for clientId={}, treating as no-op", clientId);
                                return Mono.empty();
                            }
                            return Mono.error(ex);
                        })
                )
                .doOnSuccess(v -> log.info("[AR-BFF][DELETE_CLIENT] Keycloak client deleted for clientId={}", clientId))
                .doOnError(e -> log.error("[AR-BFF][DELETE_CLIENT] Failed to delete Keycloak client for clientId={}: {}", clientId, e.getMessage()));
    }

    /** {@inheritDoc} */
    @Override
    public Mono<TppPagopaCredentialsDTOV1> getPagopaClientCredentials(String clientId) {
        log.info("[AR-BFF][GET_PAGOPA_CREDENTIALS] Retrieving PagoPA credentials for clientId={}", clientId);
        return tokenService.getManagerToken()
                .flatMap(adminToken -> findClientInternalId(adminToken, clientId)
                        .onErrorMap(
                                ex -> ex instanceof ExternalServiceException
                                        && ex.getMessage() != null
                                        && ex.getMessage().contains("Client not found"),
                                ex -> new ResourceNotFoundException("Keycloak client", clientId)
                        )
                        .flatMap(internalId -> fetchClientSecret(adminToken, internalId, clientId))
                )
                .map(secret -> new TppPagopaCredentialsDTOV1(clientId, secret, PAGOPA_GRANT_TYPE))
                .doOnSuccess(c -> log.info("[AR-BFF][GET_PAGOPA_CREDENTIALS] PagoPA credentials retrieved successfully for clientId={}", clientId))
                .doOnError(e -> log.error("[AR-BFF][GET_PAGOPA_CREDENTIALS] Failed to retrieve PagoPA credentials for clientId={}: {}", clientId, e.getMessage()));
    }

    /**
     * Calls {@code GET /admin/realms/{realm}/clients/{internalId}/client-secret} and returns
     * the plain-text secret value.
     *
     * <p><strong>Privacy:</strong> the secret is deliberately never logged here or in callers.</p>
     */
    private Mono<String> fetchClientSecret(String adminToken, String internalId, String clientId) {
        return webClient.get()
                .uri(adminUri("/clients/{id}/client-secret", internalId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("fetchClientSecret", body)))
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .flatMap(body -> {
                    String secret = (String) body.get("value");
                    if (secret == null) {
                        return Mono.error(new ExternalServiceException(KEYCLOAK, "fetchClientSecret",
                                "client-secret response missing 'value' field for clientId: " + clientId));
                    }
                    return Mono.just(secret);
                });
    }

    /**
     * Creates the Keycloak client and returns a {@link ClientResolution} carrying the
     * internal UUID and a flag indicating whether the client was freshly created.
     * <p>
     * If Keycloak returns 409 Conflict (the client already exists), the method transparently
     * looks up and returns the existing client's internal UUID with {@code newlyCreated=false},
     * making the whole operation idempotent.
     */
    private Mono<ClientResolution> resolveInternalClientId(String adminToken, String clientId, String businessName) {
        return webClient.post()
                .uri(adminUri("/clients"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(buildClientPayload(clientId, businessName))
                .retrieve()
                // 409 is excluded so that the default WebClientResponseException reaches the
                // idempotency handler below instead of being converted to ExternalServiceException.
                .onStatus(status -> status.isError() && !status.isSameCodeAs(HttpStatus.CONFLICT), response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("createClient", body)))
                .toBodilessEntity()
                .retryWhen(WebClientRetrySpecs.connectFailureOnly())
                .flatMap(response -> {
                    String location = response.getHeaders().getFirst(HttpHeaders.LOCATION);
                    if (location == null) {
                        return Mono.error(new ExternalServiceException(KEYCLOAK, "createClient",
                                "Location header missing in response"));
                    }
                    String internalId = location.substring(location.lastIndexOf('/') + 1);
                    log.debug("[AR-BFF][CREATE_CLIENT] Client created, internalId={}", internalId);
                    return Mono.just(new ClientResolution(internalId, true));
                })
                // 409: client already exists — idempotency path, newlyCreated=false
                .onErrorResume(WebClientResponseException.class, ex -> {
                    if (ex.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT)) {
                        log.warn("[AR-BFF][CREATE_CLIENT] 409 for clientId={} — resolving existing internal ID", clientId);
                        return findClientInternalId(adminToken, clientId)
                                .map(internalId -> new ClientResolution(internalId, false));
                    }
                    return Mono.error(ex);
                });
    }

    /**
     * Looks up an existing Keycloak client by its {@code clientId} string and returns its internal UUID.
     */
    private Mono<String> findClientInternalId(String adminToken, String clientId) {
        URI uri = UriComponentsBuilder.fromUriString(authServerUrl)
                .path("/admin/realms/{realm}/clients")
                .queryParam("clientId", clientId)
                .queryParam("exact", true)
                .buildAndExpand(realm)
                .toUri();

        return webClient.get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("findClientByClientId", body)))
                .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .flatMap(clients -> clients.stream()
                        .map(c -> (String) c.get("id"))
                        .filter(id -> id != null)
                        .findFirst()
                        .map(Mono::just)
                        .orElseGet(() -> Mono.error(new ExternalServiceException(KEYCLOAK, "findClientByClientId",
                                "Client not found after 409 Conflict — inconsistent Keycloak state for clientId: " + clientId))));
    }

    /**
     * Compensating transaction: deletes the newly-created Keycloak client when a post-creation
     * step (group linking or mapper setup) fails. Always re-propagates the original exception
     * after compensation, regardless of whether the delete succeeded or not.
     */
    private <T> Mono<T> compensateDeleteKcClient(String adminToken, String internalId, String clientId, Throwable cause) {
        log.warn("[AR-BFF][CREATE_CLIENT] Post-create step failed for clientId={}, " +
                "attempting KC client compensation delete. Cause: {}", clientId, cause.getMessage());
        return webClient.delete()
                .uri(adminUri("/clients/{id}", internalId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("deleteClientCompensation", body)))
                .toBodilessEntity()
                .doOnSuccess(v -> log.info("[AR-BFF][CREATE_CLIENT] KC client compensation delete succeeded for clientId={}", clientId))
                .onErrorResume(deleteEx -> {
                    log.error("[AR-BFF][CREATE_CLIENT] KC client compensation delete FAILED for clientId={}. " +
                            "Manual reconciliation required. deleteError={}", clientId, deleteEx.getMessage());
                    return Mono.empty();
                })
                .then(Mono.error(cause));
    }

    /**
     * Resolves the TPP group ID and the client's service-account user ID in parallel,
     * then adds the service-account to the TPP group.
     */
    private Mono<String> linkClientToGroup(String adminToken, String internalClientId, String clientId) {
        return Mono.zip(
                        getTppGroupId(adminToken),
                        getServiceAccountUserId(adminToken, internalClientId))
                .flatMap(tuple -> addUserToGroup(adminToken, tuple.getT2(), tuple.getT1()))
                .thenReturn(clientId);
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private Map<String, Object> buildClientPayload(String clientId, String businessName) {
        Map<String, Object> client = new HashMap<>();
        client.put("clientId", clientId);
        client.put("name", "[TPP] " + businessName);
        client.put("enabled", true);
        client.put("protocol", "openid-connect");
        client.put("standardFlowEnabled", false);
        client.put("directAccessGrantsEnabled", false);
        client.put("webOrigins", List.of());
        client.put("bearerOnly", false);
        client.put("publicClient", false);
        client.put("serviceAccountsEnabled", true);
        client.put("redirectUris", List.of());
        client.put("attributes", Map.of("use.refresh.tokens", "true"));
        // Only mdc-claims is assigned as default scope.
        // profile, roles, service_account and web-origins are moved to optional
        // so they are not included in tokens unless explicitly requested.
        client.put("defaultClientScopes", List.of("mdc-claims"));
        client.put("optionalClientScopes", List.of("profile", "roles", "service_account", "web-origins"));
        return client;
    }

    /**
     * Resolves the TPP group UUID, using the in-memory cache after the first call.
     */
    private Mono<String> getTppGroupId(String adminToken) {
        String cached = cachedTppGroupId.get();
        if (cached != null) {
            return Mono.just(cached);
        }
        return resolveGroupIdByName(adminToken, tppGroupName)
                .doOnSuccess(cachedTppGroupId::set);
    }

    private Mono<String> resolveGroupIdByName(String adminToken, String groupName) {
        log.debug("[AR-BFF][GET_GROUP_ID] Searching for group: {}", groupName);

        URI uri = UriComponentsBuilder.fromUriString(authServerUrl)
                .path("/admin/realms/{realm}/groups")
                .queryParam("search", groupName)
                .buildAndExpand(realm)
                .toUri();

        return webClient.get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("getGroupByName", body)))
                .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .flatMap(groups -> groups.stream()
                        .filter(g -> groupName.equals(g.get("name")))
                        .map(g -> (String) g.get("id"))
                        .findFirst()
                        .map(Mono::just)
                        .orElseGet(() -> Mono.error(new ExternalServiceException(KEYCLOAK, "resolveGroupByName",
                                "Keycloak TPP group not found — check KEYCLOAK_TPP_GROUP_NAME config: " + groupName))));
    }

    private Mono<String> getServiceAccountUserId(String adminToken, String internalClientId) {
        return webClient.get()
                .uri(adminUri("/clients/{clientId}/service-account-user", internalClientId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("getServiceAccountUser", body)))
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() {})
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .map(user -> (String) user.get("id"));
    }

    private Mono<Void> addUserToGroup(String adminToken, String userId, String groupId) {
        return webClient.put()
                .uri(adminUri("/users/{userId}/groups/{groupId}", userId, groupId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("addUserToGroup", body)))
                .toBodilessEntity()
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .then();
    }

    /**
     * Adds hardcoded-claim protocol mappers to the given client in a single call
     * ({@code POST .../protocol-mappers/add-models}), so that every token it issues carries
     * each entry of {@code claims} as a top-level JSON claim (key = claim name, value = claim
     * value) in the access token, ID token, and userinfo endpoint. Used for {@code sub}
     * (entityId) and {@code tppId}.
     *
     * <p>Mappers are only added to newly created clients, so a 409 Conflict is not expected;
     * if it happens it is logged and ignored to keep the TPP creation flow safe to retry.
     * Note: with {@code add-models} a 409 may mean that none of the mappers were applied.
     */
    private Mono<Void> addHardcodedClaimMappers(String adminToken, String internalClientId, Map<String, String> claims) {
        List<Map<String, Object>> mappers = claims.entrySet().stream()
                .map(entry -> buildHardcodedClaimMapper(entry.getKey(), entry.getValue()))
                .toList();

        return webClient.post()
                .uri(adminUri("/clients/{clientId}/protocol-mappers/add-models", internalClientId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(mappers)
                .retrieve()
                .onStatus(status -> status.isError() && status.value() != 409, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("addHardcodedClaimMappers", body)))
                .onStatus(status -> status.value() == 409, response ->
                        response.bodyToMono(String.class)
                                .doOnNext(body -> log.warn(
                                        "[AR-BFF][CREATE_CLIENT] claim mappers {} already exist " +
                                        "for internalClientId={}, skipping", claims.keySet(), internalClientId))
                                .then(Mono.<Throwable>empty()))
                .toBodilessEntity()
                .retryWhen(WebClientRetrySpecs.connectFailureOnly())
                .then();
    }

    private Map<String, Object> buildHardcodedClaimMapper(String claimName, String claimValue) {
        Map<String, Object> config = new HashMap<>();
        config.put("claim.value", claimValue);
        config.put("claim.name", claimName);
        config.put("jsonType.label", "String");
        config.put("id.token.claim", "true");
        config.put("access.token.claim", "true");
        config.put("userinfo.token.claim", "true");
        config.put("access.tokenResponse.claim", "false");

        Map<String, Object> mapper = new HashMap<>();
        mapper.put("name", claimName);
        mapper.put("protocol", "openid-connect");
        mapper.put("protocolMapper", "oidc-hardcoded-claim-mapper");
        mapper.put("consentRequired", false);
        mapper.put("config", config);
        return mapper;
    }
    /**
     * Moves the {@code service_account} client scope from default to optional on the newly created
     * client. Keycloak automatically re-assigns it as a default scope when
     * {@code serviceAccountsEnabled=true}, ignoring the {@code optionalClientScopes} array in the
     * creation payload — so this post-creation fixup is required.
     *
     * <p>Steps:
     * <ol>
     *   <li>Fetch the client's current default client scopes.</li>
     *   <li>Find {@code service_account} by name.</li>
     *   <li>Remove it from defaults (DELETE) then add to optional (PUT).</li>
     * </ol>
     * If the scope is not found among the defaults (already optional or absent), the step is a no-op.
     */
    private Mono<Void> moveServiceAccountScopeToOptional(String adminToken, String internalClientId) {
        return webClient.get()
                .uri(adminUri("/clients/{id}/default-client-scopes", internalClientId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("getDefaultClientScopes", body)))
                .bodyToMono(new ParameterizedTypeReference<List<Map<String, Object>>>() {})
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .flatMap(scopes -> scopes.stream()
                        .filter(s -> "service_account".equals(s.get("name")))
                        .map(s -> (String) s.get("id"))
                        .findFirst()
                        .map(scopeId -> removeFromDefaultScopes(adminToken, internalClientId, scopeId)
                                .then(addToOptionalScopes(adminToken, internalClientId, scopeId)))
                        .orElseGet(() -> {
                            log.debug("[AR-BFF][CREATE_CLIENT] service_account not found in default scopes for internalClientId={}, no-op", internalClientId);
                            return Mono.empty();
                        })
                );
    }

    private Mono<Void> removeFromDefaultScopes(String adminToken, String internalClientId, String scopeId) {
        return webClient.delete()
                .uri(adminUri("/clients/{id}/default-client-scopes/{scopeId}", internalClientId, scopeId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("removeDefaultScope", body)))
                .toBodilessEntity()
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .doOnSuccess(v -> log.debug("[AR-BFF][CREATE_CLIENT] Removed service_account from default scopes for internalClientId={}", internalClientId))
                .then();
    }

    private Mono<Void> addToOptionalScopes(String adminToken, String internalClientId, String scopeId) {
        return webClient.put()
                .uri(adminUri("/clients/{id}/optional-client-scopes/{scopeId}", internalClientId, scopeId))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                .retrieve()
                .onStatus(HttpStatusCode::isError, response ->
                        response.bodyToMono(String.class)
                                .flatMap(body -> handleKeycloakError("addOptionalScope", body)))
                .toBodilessEntity()
                .retryWhen(WebClientRetrySpecs.transientNetwork())
                .doOnSuccess(v -> log.info("[AR-BFF][CREATE_CLIENT] Moved service_account to optional scopes for internalClientId={}", internalClientId))
                .then();
    }

    /**
     * Tracks whether a Keycloak client was freshly created or already existed (409 idempotency path).
     * Used to decide whether compensation (DELETE) is needed on post-creation failure.
     */
    private record ClientResolution(String internalId, boolean newlyCreated) {}
}
