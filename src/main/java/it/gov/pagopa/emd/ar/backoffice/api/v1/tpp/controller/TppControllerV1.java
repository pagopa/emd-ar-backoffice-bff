package it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.controller;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOWithoutTokenSectionV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPagopaCredentialsDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPatchDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppSearchResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppTemplatePreviewDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppTemplateValidationRequestDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateIsPaymentEnabledDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateStateDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.RecipientIdOnWhitelistDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TokenSectionDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppConnectionResponseDTOV1;
import jakarta.validation.Valid;
import reactor.core.publisher.Mono;
import java.util.List;

@RequestMapping("/emd/backoffice/api/v1")
public interface TppControllerV1 {


    /**
     * Endpoint to save TPP information. Expects a valid TppDTOV1 payload in the request body.
     * It will contact the TPP service to save the provided TPP information. Then it will create a new client
     * in Keycloak with the TPP information. Finally it will return the tppId of the saved TPP as response.
     *
     * <p>The {@code entityId} is injected by APIM from the JWT claim {@code orgFiscalCode} via
     * URL-rewrite; the request body must NOT include it.</p>
     *
     * <p>When the optional query parameter {@code internal} is {@code true} the TPP is persisted
     * on emd-tpp: <strong>no Keycloak client is created</strong> (and therefore no
     * service-account user, group link or {@code entityId} mapper). It defaults to {@code false},
     * which keeps the standard behaviour (TPP + Keycloak client). A TPP saved with
     * {@code internal=true} has no PagoPA credentials, so {@code GET tpp/{entityId}/credentials/pagopa}
     * answers 404 for it.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) injected by APIM
     * @param tppDTO     the TPP data to be saved
     * @param internal   (Optional, default {@code false}) when {@code true} skips the Keycloak client creation
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<TppResponseDTOV1>>} The full TPP representation with status OK
     */
    @PostMapping(value = "tpp/{entityId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppResponseDTOV1>> saveTpp(
            @PathVariable("entityId") String entityId,
            @Valid @RequestBody TppDTOV1 tppDTO,
            @RequestParam(name = "internal", defaultValue = "false") boolean internal,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Checks whether a TPP with the given {@code entityId} (CF or P.IVA) already exists
     * and returns its details.
     *
     * <p>Returns HTTP 200 with a {@code TppResponseDTOV1} payload if found, or HTTP 404 if no TPP
     * exists for that {@code entityId}.</p>
     *
     * <p>When {@code detailed=true} all server-managed fields (entityId,
     * state, creationDate, lastUpdateDate, isPaymentEnabled, messageTemplate, whitelistRecipient,
     * clientId) are included in the response. When {@code detailed=false} (default) only the
     * standard business fields are returned.</p>
     *
     * @param entityId the fiscal code (11 digits) or VAT number (up to 16 alphanumeric chars)
     * @param detailed {@code true} to include all server-managed fields; {@code false} (default)
     *                 for the standard reduced payload
     * @return {@code Mono<ResponseEntity<TppResponseDTOV1>>} with TPP details, or 404
     */
    @GetMapping(value = "tpp/{entityId}", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppResponseDTOV1>> getTppByEntityId(
            @PathVariable("entityId") String entityId,
            @RequestParam(defaultValue = "false") boolean detailed);

    /**
     * <strong>TEST ONLY — NOT exposed on APIM.</strong>
     *
     * <p>Permanently deletes the TPP identified by {@code entityId} (CF o P.IVA) from the
     * emd-tpp service and removes the associated Keycloak OIDC client.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP to delete
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} with HTTP 204 No Content on success
     */
    @DeleteMapping(value = "tpp/{entityId}")
    Mono<ResponseEntity<Void>> deleteTpp(@PathVariable("entityId") String entityId,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Retrieves the PagoPA credentials (Keycloak OIDC client ID and secret) for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>The BFF first resolves the {@code tppId} from the emd-tpp service using the
     * {@code entityId}, then queries Keycloak for the client credentials using that
     * {@code tppId}. No intermediate storage or caching is performed.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<ResponseEntity<TppPagopaCredentialsDTOV1>>} HTTP 200 with credentials,
     *         404 if no TPP or Keycloak client exists for that {@code entityId}
     */
    @GetMapping(value = "tpp/{entityId}/credentials/pagopa", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppPagopaCredentialsDTOV1>> getTppPagopaCredentials(
            @PathVariable("entityId") String entityId);

    /**
     * Creates the Keycloak OIDC client (PagoPA credentials) for an already existing TPP
     * identified by {@code entityId} (CF o P.IVA), e.g. a TPP saved with {@code internal=true}
     * or whose client has been previously deleted.
     *
     * <p>The BFF resolves the TPP from emd-tpp and creates the client with the same
     * configuration used during onboarding (service-account in the TPP group, {@code entityId}
     * claim mapper, {@code mdc-claims} default scope). The Keycloak {@code clientId} is the
     * TPP {@code clientId} when present (legacy TPPs), otherwise the {@code entityId}.
     * The TPP record on emd-tpp is never modified.</p>
     *
     * <p>The operation is idempotent: if the client already exists it completes successfully
     * without changing it.</p>
     *
     * @param entityId   the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @param authHeader (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 204 No Content on success,
     *         404 if no TPP exists for that {@code entityId}, 502 if emd-tpp or Keycloak fail
     */
    @PostMapping(value = "tpp/{entityId}/credentials/pagopa")
    Mono<ResponseEntity<Void>> createTppPagopaCredentials(
            @PathVariable("entityId") String entityId,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Deletes the Keycloak OIDC client (PagoPA credentials) of the TPP identified by
     * {@code entityId} (CF o P.IVA). The TPP record on emd-tpp is never modified.
     *
     * <p>After the deletion the TPP can no longer obtain tokens from Keycloak.
     * The operation is idempotent: if the client does not exist it completes successfully.</p>
     *
     * @param entityId   the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @param authHeader (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 204 No Content on success,
     *         404 if no TPP exists for that {@code entityId}, 502 if emd-tpp or Keycloak fail
     */
    @DeleteMapping(value = "tpp/{entityId}/credentials/pagopa")
    Mono<ResponseEntity<Void>> deleteTppPagopaCredentials(
            @PathVariable("entityId") String entityId,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Retrieves the token-section credentials stored in the database for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>The BFF resolves the {@code tppId} from the emd-tpp service using the
     * {@code entityId}, then fetches the token section via
     * {@code GET /emd/tpp/{tppId}/token}. No intermediate storage or caching is performed.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<ResponseEntity<TokenSectionDTOV1>>} HTTP 200 with the token
     *         configuration, or 404 if no TPP exists for that {@code entityId}
     */
    @GetMapping(value = "tpp/{entityId}/credentials", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TokenSectionDTOV1>> getTppCredentials(
            @PathVariable("entityId") String entityId);

    /**
     * Updates the token-section credentials stored in the database for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>The APIM extracts the {@code entityId} from the JWT claim {@code orgFiscalCode}
     * and rewrites the URL to include it as a path variable before forwarding to this BFF
     * endpoint. The BFF resolves the corresponding {@code tppId} and delegates the update
     * to emd-tpp via {@code PUT /update/{tppId}/token}.</p>
     *
     * <p><strong>Privacy:</strong> the body may contain sensitive values (e.g.
     * {@code client_secret}). The payload must never appear in logs.</p>
     *
     * @param entityId       the fiscal code (CF) or VAT number (P.IVA) injected by APIM
     * @param tokenSectionDTO the new token-section data to persist
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<TokenSectionDTOV1>>} HTTP 200 with the persisted token section,
     *         404 if no TPP is found, 502 if emd-tpp is unreachable
     */
    @PutMapping(value = "tpp/{entityId}/credentials",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TokenSectionDTOV1>> updateTppCredentials(
            @PathVariable("entityId") String entityId,
            @Valid @RequestBody TokenSectionDTOV1 tokenSectionDTO,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Partially updates the TPP identified by {@code entityId} (CF o P.IVA).
     *
     * <p>The APIM extracts the {@code entityId} from the JWT claim {@code orgFiscalCode}
     * and rewrites the URL to include it as a path variable before forwarding to this BFF
     * endpoint. The BFF resolves the corresponding {@code tppId} and delegates the patch
     * to emd-tpp via {@code PATCH /emd/tpp/{tppId}}.</p>
     *
     * <p>Only non-null fields in the request body are applied; all others retain their
     * current values in the database.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) injected by APIM
     * @param patchDTO the partial update payload
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<TppResponseDTOV1>>} HTTP 200 with the full updated TPP,
     *         404 if no TPP is found, 502 if emd-tpp is unreachable
     */
    @PatchMapping(value = "tpp/{entityId}",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppResponseDTOV1>> patchTpp(
            @PathVariable("entityId") String entityId,
            @Valid @RequestBody TppPatchDTOV1 patchDTO,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Performs a paginated search for TPPs.
     *
     * <p>At least one filter ({@code entityId} or {@code businessName}) should be provided
     * for meaningful results, though both are technically optional.</p>
     *
     * <ul>
     *   <li>{@code entityId} — exact match on the fiscal/VAT code.</li>
     *   <li>{@code businessName} — partial, case-insensitive match on the business name.</li>
     *   <li>{@code page} — zero-based page index (default {@code 0}).</li>
     *   <li>{@code size} — page size (default {@code 10}, upstream cap {@code 100}).</li>
     *   <li>{@code fields} — optional multi-value list of field names to include in each
     *       result element. When absent, upstream defaults are used ({@code businessName},
     *       {@code entityId}, {@code isPaymentEnabled}, {@code tppId}, {@code state},
     *       {@code lastUpdateDate}). An unknown field name causes HTTP 400.</li>
     * </ul>
     *
     * @param entityId     optional exact-match filter on the entity fiscal/VAT code
     * @param businessName optional partial match on the business name
     * @param page         zero-based page index (default 0)
     * @param size         page size (default 10)
     * @param fields       optional list of field names to project onto each result element
     * @return {@code Mono<ResponseEntity<TppSearchResponseDTOV1>>} HTTP 200 with the
     *         paginated result, HTTP 400 for an invalid field name, or HTTP 502 if
     *         the upstream emd-tpp service is unavailable
     */
    @GetMapping(value = "tpp/search", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppSearchResponseDTOV1>> searchTpp(
            @RequestParam(required = false) String entityId,
            @RequestParam(required = false) String businessName,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) List<String> fields);

    /**
     * Updates the operational state (active/inactive) of the TPP identified by {@code tppId}.
     *
     * <p>This endpoint allows administrative control over the TPP status. The BFF receives 
     * the request and delegates the update to the emd-tpp service via {@code PUT /emd/tpp}. 
     * Unlike other endpoints, this uses the {@code tppId} directly.</p>
     *
     * @param tppId             the identifier of the TPP
     * @param tppUpdateStateDTO the payload containing the new state (true/false)
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<TppDTOWithoutTokenSectionV1>>} HTTP 200 with TPP details,
     *         404 if no TPP exists for that {@code tppId}, 502 if emd-tpp is unreachable
     */
    @PutMapping(value = "tpp/{tppId}/state",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppDTOWithoutTokenSectionV1>> updateTppState(
            @PathVariable("tppId") String tppId,
            @Valid @RequestBody TppUpdateStateDTOV1 tppUpdateStateDTO,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Updates the TPP's ability to execute the payment. The TPP is identified by {@code tppId}.
     *
     * <p>The BFF delegates the update to the emd-tpp service via 
     * {@code PUT /emd/tpp/{tppId}/payment-enabled}. This flag determines if the TPP 
     * is allowed to perform payment operations.</p>
     *
     * @param tppId                         the identifier of the TPP
     * @param tppUpdateIsPaymentEnabledDTO  the payload containing the payment enabled flag
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 204 No Content on success,
     *         404 if the TPP is not found, 502 if emd-tpp is unreachable
     */
    @PutMapping(value = "tpp/{tppId}/payment-enabled",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<Void>> updateTppIsPaymentEnabled(
            @PathVariable("tppId") String tppId,
            @Valid @RequestBody TppUpdateIsPaymentEnabledDTOV1 tppUpdateIsPaymentEnabledDTO,
            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Adds a recipient ID to the whitelist for a specific TPP identified by {@code tppId}.
     *
     * <p>This operation delegates to the emd-tpp service to persist the association.
     * If the recipient ID is already present, the return code will be 409 Conflict).
     * </p>
     *
     * @param tppId                    the identifier of the TPP
     * @param recipientIdOnWhitelistDTO containing the recipientId to be whitelisted
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 201 Created on success, 404 if TPP not found, 409 if already exists
     */
    @PostMapping(value = "tpp/{tppId}/whitelist", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<Void>> insertRecipientIdOnWhitelist(@PathVariable("tppId") String tppId, @Valid @RequestBody RecipientIdOnWhitelistDTOV1 recipientIdOnWhitelistDTO,
                                                            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Removes a recipient ID from the whitelist of a specific TPP identified by {@code tppId}.
     *
     * @param tppId       the identifier of the TPP
     * @param recipientId the recipient identifier to remove from the whitelist
     * @param authHeader  (Optional) the authorization token for the request
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 204 No Content on success, 404 if TPP or recipient not found
     */
    @DeleteMapping("tpp/{tppId}/whitelist/{recipientId}")
    Mono<ResponseEntity<Void>> removeRecipientIdOnWhitelist(@PathVariable("tppId") String tppId, @PathVariable("recipientId") String recipientId,
                                                            @RequestHeader(name = "Authorization", required = false) String authHeader);

    /**
     * Replace the entire whitelist of a specific tpp with the provided list.
     * 
     * <p>Note: This is a destructive operation. All previous whitelist entries for this TPP
     * will be replaced by the new list.</p>
     *
     * @param tppId        of the tpp whose whitelist is to be replaced
     * @param recipientIds new list of recipientId to set on whitelist
     * @return {@code Mono<ResponseEntity<Void>>} HTTP 204 No Content on success, 404 if TPP not found
     */
    @PutMapping(value = "tpp/{tppId}/whitelist", consumes = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<Void>> updateRecipientIdOnWhitelist(@PathVariable("tppId") String tppId, @RequestBody List<String> recipientIds,
                                                            @RequestHeader(name = "Authorization", required = false) String authHeader);
    
    /**
     * Tests the connectivity and authentication for a specific TPP.
     * 
     * <p>This endpoint orchestrates a real-time test toward the TPP's authorization server
     * (BFF → emd-tpp → TPP). The HTTP status reflects the outcome of the test:</p>
     * <ul>
     *   <li>{@code 200 OK} – test succeeded ({@code status=SUCCESS}).</li>
     *   <li>{@code 502 Bad Gateway} – the TPP answered with an error or could not be reached
     *       ({@code errorType=HTTP_ERROR | NETWORK_ERROR}).</li>
     *   <li>{@code 504 Gateway Timeout} – the test did not complete in time ({@code errorType=TIMEOUT}).</li>
     *   <li>{@code 409 Conflict} – the TPP auth configuration is incomplete or invalid
     *       ({@code errorType=CONFIG_ERROR}).</li>
     * </ul>
     * <p>In all the cases above the body is a {@link TppConnectionResponseDTOV1}.
     * When the test cannot be executed at all, the standard {@code ErrorDTO} is returned instead:
     * {@code 404} if the TPP does not exist, {@code 502} if emd-tpp fails or is unreachable.
     * Clients can tell the two 502 cases apart by the body: {@code errorType} (TPP failure)
     * vs {@code code} (emd-tpp failure).</p>
     *
     * @param tppId the unique identifier of the TPP
     * @return {@code Mono<ResponseEntity<TppConnectionResponseDTOV1>>} the structured test result
     */
    @GetMapping(value = "tpp/{tppId}/network/connection/test", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppConnectionResponseDTOV1>> testAuthConnection(@PathVariable("tppId") String tppId);

    /**
     * Validates a FreeMarker template source and returns the rendered preview.
     * 
     * @param validationRequest the raw template source to validate
     * @return {@code Mono<ResponseEntity<TppTemplatePreviewDTOV1>>} with the rendered result
     */
    @PostMapping(value = "tpp/template/validate", 
                consumes = MediaType.APPLICATION_JSON_VALUE, 
                produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<TppTemplatePreviewDTOV1>> validateTemplate(
            @Valid @RequestBody TppTemplateValidationRequestDTOV1 validationRequest);

    /**
     * Returns the Selfcare onboarding status, for the MDC product, of the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return HTTP 200 with the onboarding status,
     *         400 if {@code entityId} is blank,
     *         404 ({@code TPP_NOT_ON_SELFCARE}) if no MDC onboarding is found,
     *         502 if Selfcare fails or is unreachable
     */
    @GetMapping(value = "tpp/selfcare/{entityId}", produces = MediaType.APPLICATION_JSON_VALUE)
    Mono<ResponseEntity<SelfcareStatusDTO>> getTppStatusOnSelfcare(@PathVariable("entityId") String entityId);
}
