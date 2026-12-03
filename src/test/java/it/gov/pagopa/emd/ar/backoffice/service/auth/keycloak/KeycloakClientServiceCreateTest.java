package it.gov.pagopa.emd.ar.backoffice.service.auth.keycloak;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests per {@code createKeycloakClient} di {@link KeycloakClientServiceImpl}.
 *
 * <p>Scenari coperti:
 * <ol>
 *   <li>POST /clients → 409: il client esistente viene risolto e il metodo completa
 *       senza ripetere il setup (gruppo, mapper, scope)</li>
 *   <li>POST /clients → 500: {@link ExternalServiceException} propagata</li>
 *   <li>POST /clients → 201 (client nuovo): vengono eseguiti in parallelo tramite
 *       {@code Mono.when} {@code linkClientToGroup}, {@code addHardcodedClaimMappers}
 *       (claim {@code sub} e {@code tppId}) e {@code moveServiceAccountScopeToOptional}.
 *       Se uno qualsiasi fallisce, il client viene cancellato (compensazione) e
 *       l'errore originale propagato.</li>
 * </ol>
 * </p>
 *
 * <p>Gli scenari 1-2 sono sequenziali e usano {@link #queuedExchange} (risposte in ordine).
 * Lo scenario 3 usa {@link #routedExchange} (risposte per metodo + path), perché le chiamate
 * parallele di {@code Mono.when} non hanno un ordine garantito.</p>
 */
class KeycloakClientServiceCreateTest {

    private static final String BASE_URL      = "https://keycloak.test";
    private static final String REALM         = "test-realm";
    private static final String TPP_GROUP     = "tpp-group";
    private static final String ADMIN_TOKEN   = "admin-token";
    private static final String CLIENT_ID     = "12345678901";
    private static final String ENTITY_ID     = "12345678901";
    private static final String TPP_ID        = "tpp-id-1";
    private static final String BUSINESS_NAME = "Test TPP";
    private static final String INTERNAL_ID   = "kc-internal-uuid-001";
    private static final String GROUP_ID      = "group-uuid-001";
    private static final String SA_USER_ID    = "sa-user-uuid-001";
    private static final String SCOPE_ID      = "scope-sa-uuid-001";

    private static final String ADMIN = "/admin/realms/" + REALM;

    private static final String CREATE_CLIENT       = "POST "   + ADMIN + "/clients";
    private static final String GET_GROUPS          = "GET "    + ADMIN + "/groups";
    private static final String GET_SA_USER         = "GET "    + ADMIN + "/clients/" + INTERNAL_ID + "/service-account-user";
    private static final String ADD_USER_TO_GROUP   = "PUT "    + ADMIN + "/users/" + SA_USER_ID + "/groups/" + GROUP_ID;
    private static final String ADD_MAPPERS         = "POST "   + ADMIN + "/clients/" + INTERNAL_ID + "/protocol-mappers/add-models";
    private static final String GET_DEFAULT_SCOPES  = "GET "    + ADMIN + "/clients/" + INTERNAL_ID + "/default-client-scopes";
    private static final String REMOVE_DEFAULT      = "DELETE " + ADMIN + "/clients/" + INTERNAL_ID + "/default-client-scopes/" + SCOPE_ID;
    private static final String ADD_OPTIONAL        = "PUT "    + ADMIN + "/clients/" + INTERNAL_ID + "/optional-client-scopes/" + SCOPE_ID;
    private static final String COMPENSATION_DELETE = "DELETE " + ADMIN + "/clients/" + INTERNAL_ID;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Risposte per "METHOD path", usate dai test sul client nuovo: gli step post-creazione
     * girano in parallelo, quindi l'ordine delle chiamate non è deterministico.
     * Supplier perché ogni ClientResponse è consumabile una sola volta.
     */
    private Map<String, Supplier<ClientResponse>> routes;
    private List<String> calls;
    private Map<String, String> requestBodies;

    /**
     * Configura uno scenario di default in cui tutte le chiamate Keycloak della creazione
     * di un client nuovo hanno successo. Ogni test sovrascrive in {@link #routes} solo
     * la risposta che vuole far fallire.
     */
    @BeforeEach
    void setUp() {
        calls = new CopyOnWriteArrayList<>();
        requestBodies = new ConcurrentHashMap<>();
        routes = new ConcurrentHashMap<>();

        routes.put(CREATE_CLIENT, () -> ClientResponse.create(HttpStatus.CREATED)
                .header(HttpHeaders.LOCATION, BASE_URL + ADMIN + "/clients/" + INTERNAL_ID)
                .build());
        routes.put(GET_GROUPS, () -> ok("[{\"id\":\"" + GROUP_ID + "\",\"name\":\"" + TPP_GROUP + "\"}]"));
        routes.put(GET_SA_USER, () -> ok("{\"id\":\"" + SA_USER_ID + "\"}"));
        routes.put(ADD_USER_TO_GROUP, this::noContent);
        routes.put(ADD_MAPPERS, this::noContent);
        routes.put(GET_DEFAULT_SCOPES, () -> ok("[{\"id\":\"" + SCOPE_ID + "\",\"name\":\"service_account\"},"
                + "{\"id\":\"scope-mdc\",\"name\":\"mdc-claims\"}]"));
        routes.put(REMOVE_DEFAULT, this::noContent);
        routes.put(ADD_OPTIONAL, this::noContent);
        routes.put(COMPENSATION_DELETE, this::noContent);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ClientResponse ok(String json) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build();
    }

    private ClientResponse noContent() {
        return ClientResponse.create(HttpStatus.NO_CONTENT).build();
    }

    private ClientResponse error(HttpStatus status, String json) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build();
    }

    private KeycloakClientServiceImpl serviceWith(ExchangeFunction exchangeFunction) {
        WebClient webClient = WebClient.builder()
                .exchangeFunction(exchangeFunction)
                .build();
        KeycloakTokenService tokenService = mock(KeycloakTokenService.class);
        when(tokenService.getManagerToken()).thenReturn(Mono.just(ADMIN_TOKEN));
        return new KeycloakClientServiceImpl(webClient, objectMapper, tokenService,
                BASE_URL, REALM, TPP_GROUP);
    }

    private ExchangeFunction queuedExchange(Queue<ClientResponse> responses,
                                             List<String> recordedRequests) {
        return request -> {
            recordedRequests.add(request.method().name() + " " + request.url().getPath());
            ClientResponse next = responses.poll();
            if (next == null) {
                throw new IllegalStateException("Risposta non attesa: "
                        + request.method() + " " + request.url());
            }
            return Mono.just(next);
        };
    }

    /** Exchange basato su {@link #routes}: registra chiamate e body delle richieste. */
    private ExchangeFunction routedExchange() {
        return request -> {
            String key = request.method().name() + " " + request.url().getPath();
            calls.add(key);
            requestBodies.put(key, serializeBody(request));
            Supplier<ClientResponse> response = routes.get(key);
            if (response == null) {
                throw new IllegalStateException("Risposta non attesa: " + key);
            }
            return Mono.just(response.get());
        };
    }

    /** Serializza il body della richiesta usando i writer di default del WebClient. */
    private String serializeBody(ClientRequest request) {
        MockClientHttpRequest mockRequest = new MockClientHttpRequest(request.method(), request.url());
        request.body().insert(mockRequest, new BodyInserter.Context() {
            @Override
            public List<HttpMessageWriter<?>> messageWriters() {
                return ExchangeStrategies.withDefaults().messageWriters();
            }

            @Override
            public Optional<ServerHttpRequest> serverRequest() {
                return Optional.empty();
            }

            @Override
            public Map<String, Object> hints() {
                return Map.of();
            }
        }).block();
        return mockRequest.getBodyAsString().defaultIfEmpty("").block();
    }

    private Mono<String> createNewClient() {
        return serviceWith(routedExchange())
                .createKeycloakClient(CLIENT_ID, ENTITY_ID, TPP_ID, BUSINESS_NAME);
    }

    private List<Map<String, Object>> mappersPayload() throws Exception {
        return objectMapper.readValue(requestBodies.get(ADD_MAPPERS), new TypeReference<>() {});
    }

    // ── Client già esistente / errore creazione ──────────────────────────────

    /**
     * Client già esistente:
     *   1. POST /clients → 409 Conflict
     *   2. GET /clients?clientId=...&exact=true → 200 [{id: INTERNAL_ID}]
     * Atteso: completa emettendo il clientId, senza ulteriori chiamate di setup.
     */
    @Test
    void createKeycloakClient_ClientAlreadyExists_CompletesWithoutSetup() {
        String clientsJson = "[{\"id\":\"" + INTERNAL_ID + "\",\"clientId\":\"" + CLIENT_ID + "\"}]";

        Queue<ClientResponse> responses = new LinkedList<>(List.of(
                error(HttpStatus.CONFLICT, "{\"errorMessage\":\"Client " + CLIENT_ID + " already exists\"}"),
                ok(clientsJson)
        ));
        List<String> calls = new CopyOnWriteArrayList<>();

        StepVerifier.create(serviceWith(queuedExchange(responses, calls))
                        .createKeycloakClient(CLIENT_ID, ENTITY_ID, TPP_ID, BUSINESS_NAME))
                .expectNext(CLIENT_ID)
                .verifyComplete();

        assertThat(calls).containsExactly(
                "POST /admin/realms/" + REALM + "/clients",
                "GET /admin/realms/" + REALM + "/clients");
    }

    /**
     * Errore Keycloak diverso dal 409 sulla creazione → {@link ExternalServiceException}.
     */
    @Test
    void createKeycloakClient_ServerError_PropagatesExternalServiceException() {
        Queue<ClientResponse> responses = new LinkedList<>(List.of(
                error(HttpStatus.INTERNAL_SERVER_ERROR,
                        "{\"error\":\"server_error\",\"error_description\":\"Internal error\"}")
        ));
        List<String> calls = new CopyOnWriteArrayList<>();

        StepVerifier.create(serviceWith(queuedExchange(responses, calls))
                        .createKeycloakClient(CLIENT_ID, ENTITY_ID, TPP_ID, BUSINESS_NAME))
                .expectError(ExternalServiceException.class)
                .verify();

        assertThat(calls).containsExactly("POST /admin/realms/" + REALM + "/clients");
    }

    // ── Client nuovo: setup post-creazione ───────────────────────────────────

    /**
     * Client nuovo: tutti e tre gli step post-creazione vengono eseguiti, nessuna compensazione.
     */
    @Test
    void createKeycloakClient_NewClient_ExecutesAllPostCreateSteps() {
        StepVerifier.create(createNewClient())
                .expectNext(CLIENT_ID)
                .verifyComplete();

        assertThat(calls).first().isEqualTo(CREATE_CLIENT);
        assertThat(calls).containsExactlyInAnyOrder(
                CREATE_CLIENT,
                GET_GROUPS, GET_SA_USER, ADD_USER_TO_GROUP,
                ADD_MAPPERS,
                GET_DEFAULT_SCOPES, REMOVE_DEFAULT, ADD_OPTIONAL);
        assertThat(calls).doesNotContain(COMPENSATION_DELETE);
        // service_account: prima rimosso dai default, poi aggiunto agli optional
        assertThat(calls.indexOf(REMOVE_DEFAULT)).isLessThan(calls.indexOf(ADD_OPTIONAL));
    }

    /**
     * La POST add-models invia un'unica lista con un mapper hardcoded per {@code sub}
     * (valorizzato con entityId) e uno per {@code tppId}, con la configurazione attesa.
     */
    @Test
    @SuppressWarnings("unchecked")
    void createKeycloakClient_NewClient_SendsHardcodedClaimMappersPayload() throws Exception {
        StepVerifier.create(createNewClient())
                .expectNext(CLIENT_ID)
                .verifyComplete();

        List<Map<String, Object>> mappers = mappersPayload();
        assertThat(mappers).hasSize(2);
        assertThat(mappers).extracting(m -> m.get("name"))
                .containsExactlyInAnyOrder("sub", "tppId");

        Map<String, String> expectedValues = Map.of("sub", ENTITY_ID, "tppId", TPP_ID);
        for (Map<String, Object> mapper : mappers) {
            String claimName = (String) mapper.get("name");
            assertThat(mapper)
                    .containsEntry("protocol", "openid-connect")
                    .containsEntry("protocolMapper", "oidc-hardcoded-claim-mapper")
                    .containsEntry("consentRequired", false);

            Map<String, Object> config = (Map<String, Object>) mapper.get("config");
            assertThat(config)
                    .containsEntry("claim.name", claimName)
                    .containsEntry("claim.value", expectedValues.get(claimName))
                    .containsEntry("jsonType.label", "String")
                    .containsEntry("id.token.claim", "true")
                    .containsEntry("access.token.claim", "true")
                    .containsEntry("userinfo.token.claim", "true")
                    .containsEntry("access.tokenResponse.claim", "false")
                    .hasSize(7);
        }
    }

    /**
     * add-models → 409 Conflict: il conflitto viene loggato e ignorato, il flusso completa
     * senza compensazione.
     */
    @Test
    void createKeycloakClient_ClaimMappersConflict_IgnoredAndCompletes() {
        routes.put(ADD_MAPPERS, () -> error(HttpStatus.CONFLICT,
                "{\"errorMessage\":\"Protocol mapper exists with same name\"}"));

        StepVerifier.create(createNewClient())
                .expectNext(CLIENT_ID)
                .verifyComplete();

        assertThat(calls).contains(ADD_MAPPERS, ADD_USER_TO_GROUP, ADD_OPTIONAL);
        assertThat(calls).doesNotContain(COMPENSATION_DELETE);
    }

    /**
     * service_account non presente tra gli scope di default: lo step è un no-op.
     */
    @Test
    void createKeycloakClient_ServiceAccountScopeNotInDefaults_NoOp() {
        routes.put(GET_DEFAULT_SCOPES, () -> ok("[{\"id\":\"scope-mdc\",\"name\":\"mdc-claims\"}]"));

        StepVerifier.create(createNewClient())
                .expectNext(CLIENT_ID)
                .verifyComplete();

        assertThat(calls).contains(GET_DEFAULT_SCOPES)
                .doesNotContain(REMOVE_DEFAULT, ADD_OPTIONAL, COMPENSATION_DELETE);
    }

    // ── Client nuovo: compensazione ──────────────────────────────────────────

    /**
     * add-models → 500: {@link ExternalServiceException} propagata e client cancellato.
     */
    @Test
    void createKeycloakClient_ClaimMappersServerError_CompensatesAndPropagates() {
        routes.put(ADD_MAPPERS, () -> error(HttpStatus.INTERNAL_SERVER_ERROR,
                "{\"error\":\"server_error\",\"error_description\":\"mapper failure\"}"));

        StepVerifier.create(createNewClient())
                .expectErrorSatisfies(ex -> assertThat(ex)
                        .isInstanceOf(ExternalServiceException.class)
                        .hasMessageContaining("mapper failure"))
                .verify();

        assertThat(calls).containsOnlyOnce(ADD_MAPPERS);
        assertThat(calls).contains(COMPENSATION_DELETE);
    }

    /**
     * add-models → 400: errore client non retriable, compensazione eseguita.
     */
    @Test
    void createKeycloakClient_ClaimMappersBadRequest_CompensatesAndPropagates() {
        routes.put(ADD_MAPPERS, () -> error(HttpStatus.BAD_REQUEST,
                "{\"error\":\"invalid_request\",\"error_description\":\"bad mapper\"}"));

        StepVerifier.create(createNewClient())
                .expectErrorSatisfies(ex -> assertThat(ex)
                        .isInstanceOf(ExternalServiceException.class)
                        .hasMessageContaining("bad mapper"))
                .verify();

        assertThat(calls).contains(COMPENSATION_DELETE);
    }

    /**
     * Gruppo TPP non trovato: linkClientToGroup fallisce, compensazione eseguita.
     */
    @Test
    void createKeycloakClient_TppGroupNotFound_CompensatesAndPropagates() {
        routes.put(GET_GROUPS, () -> ok("[{\"id\":\"other\",\"name\":\"other-group\"}]"));

        StepVerifier.create(createNewClient())
                .expectErrorSatisfies(ex -> assertThat(ex)
                        .isInstanceOf(ExternalServiceException.class)
                        .hasMessageContaining(TPP_GROUP))
                .verify();

        assertThat(calls).contains(COMPENSATION_DELETE).doesNotContain(ADD_USER_TO_GROUP);
    }

    /**
     * Errore nello spostamento dello scope service_account: compensazione eseguita.
     */
    @Test
    void createKeycloakClient_MoveScopeFails_CompensatesAndPropagates() {
        routes.put(ADD_OPTIONAL, () -> error(HttpStatus.INTERNAL_SERVER_ERROR,
                "{\"error\":\"server_error\",\"error_description\":\"scope failure\"}"));

        StepVerifier.create(createNewClient())
                .expectErrorSatisfies(ex -> assertThat(ex)
                        .isInstanceOf(ExternalServiceException.class)
                        .hasMessageContaining("scope failure"))
                .verify();

        assertThat(calls).contains(COMPENSATION_DELETE);
    }

    /**
     * Anche la DELETE di compensazione fallisce: viene propagato l'errore originale
     * (add-models), non quello della compensazione.
     */
    @Test
    void createKeycloakClient_CompensationFails_PropagatesOriginalError() {
        routes.put(ADD_MAPPERS, () -> error(HttpStatus.INTERNAL_SERVER_ERROR,
                "{\"error\":\"server_error\",\"error_description\":\"mapper failure\"}"));
        routes.put(COMPENSATION_DELETE, () -> error(HttpStatus.INTERNAL_SERVER_ERROR,
                "{\"error\":\"server_error\",\"error_description\":\"delete failure\"}"));

        StepVerifier.create(createNewClient())
                .expectErrorSatisfies(ex -> assertThat(ex)
                        .isInstanceOf(ExternalServiceException.class)
                        .hasMessageContaining("mapper failure")
                        .hasMessageNotContaining("delete failure"))
                .verify();

        assertThat(calls).contains(COMPENSATION_DELETE);
    }
}
