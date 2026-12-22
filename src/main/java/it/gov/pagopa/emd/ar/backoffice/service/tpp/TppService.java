package it.gov.pagopa.emd.ar.backoffice.service.tpp;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOWithoutTokenSectionV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPagopaCredentialsDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPatchDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppSearchResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppTemplatePreviewDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateIsPaymentEnabledDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateStateDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.RecipientIdOnWhitelistDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TokenSectionDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppConnectionResponseDTOV1;
import reactor.core.publisher.Mono;
import java.util.List;

public interface TppService {

    /**
     * Creates a new TPP by first saving it through the connector and then, unless the TPP is
     * {@code internal}, creating a corresponding Keycloak client.
     *
     * <p>When {@code internal} is {@code true} only the TPP record is persisted: the Keycloak
     * client (with its service-account user, group link and {@code entityId} mapper) is not
     * created and no compensation is needed.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) injected by APIM
     * @param tppDTO   the TPP data to create (body fields only — entityId comes separately)
     * @param internal {@code true} to skip the Keycloak client creation; {@code false} for the
     *                 standard behaviour (TPP + Keycloak client)
     * @return {@code Mono<TppResponseDTOV1>} with the full representation of the created TPP,
     *         matching the same format returned by GET and PATCH
     */
    Mono<TppResponseDTOV1> createTppAndKeycloakClient(String entityId, TppDTOV1 tppDTO, boolean internal);

    /**
     * Looks up an existing TPP by its {@code entityId} (CF o P.IVA).
     *
     * @param entityId the fiscal code or VAT number
     * @param detailed when {@code true} all server-managed fields (entityId,
     *                 state, creationDate, lastUpdateDate, isPaymentEnabled, messageTemplate,
     *                 whitelistRecipient, clientId) are included in the response;
     *                 when {@code false} only the base subset is returned (default behaviour)
     * @return {@code Mono<TppResponseDTOV1>} with the TPP details if found,
     *         or a {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException}
     *         (HTTP 404) if no TPP exists for that entityId
     */
    Mono<TppResponseDTOV1> getTppByEntityId(String entityId, boolean detailed);

    /**
     * Deletes a TPP from the emd-tpp service and its associated Keycloak client.
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the {@code tppId} from the emd-tpp service via {@code entityId}.</li>
     *   <li>Deletes the Keycloak OIDC client using the resolved {@code tppId}.</li>
     *   <li>Deletes the TPP record from emd-tpp using the resolved {@code tppId}.</li>
     * </ol>
     * </p>
     *
     * <p><strong>NOTE:</strong> This operation is intended for testing purposes only
     * and must not be exposed on APIM.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP to delete
     * @return {@code Mono<Void>} completing when both the TPP record and the Keycloak client
     *         have been removed
     */
    Mono<Void> deleteTppAndKeycloakClient(String entityId);

    /**
     * Retrieves the PagoPA credentials (Keycloak client ID and secret) for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the {@code tppId} from the emd-tpp service via {@code entityId}.</li>
     *   <li>Fetches the Keycloak client credentials using the resolved {@code tppId}.</li>
     * </ol>
     * No caching or persistence is performed.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<TppPagopaCredentialsDTOV1>} with the resolved credentials,
     *         or 404 if no TPP or Keycloak client exists for that {@code entityId}
     */
    Mono<TppPagopaCredentialsDTOV1> getTppPagopaCredentials(String entityId);

    /**
     * Creates the Keycloak OIDC client for an already existing TPP identified by
     * {@code entityId} (CF o P.IVA).
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the TPP from the emd-tpp service via {@code entityId}.</li>
     *   <li>Creates the Keycloak client using the resolved Keycloak client ID
     *       (TPP {@code clientId} if present, otherwise {@code entityId}) and the TPP
     *       {@code businessName}.</li>
     * </ol>
     * The TPP record is never modified and no compensation on emd-tpp is performed.
     * If the client already exists the operation completes without changes.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<Void>} completing when the client exists in Keycloak,
     *         or 404 if no TPP exists for that {@code entityId}
     */
    Mono<Void> createTppKeycloakClient(String entityId);

    /**
     * Deletes the Keycloak OIDC client of the TPP identified by {@code entityId} (CF o P.IVA),
     * leaving the TPP record on emd-tpp untouched.
     *
     * <p>If the client does not exist in Keycloak the operation completes as a no-op.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<Void>} completing when the client has been removed,
     *         or 404 if no TPP exists for that {@code entityId}
     */
    Mono<Void> deleteTppKeycloakClient(String entityId);

    /**
     * Retrieves the token-section credentials stored in the database for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the {@code tppId} from the emd-tpp service via {@code entityId}.</li>
     *   <li>Fetches the token section from emd-tpp using the resolved {@code tppId}
     *       ({@code GET /emd/tpp/{tppId}/token}).</li>
     * </ol>
     * No caching or intermediate storage is performed.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return {@code Mono<TokenSectionDTOV1>} with the token configuration,
     *         or 404 if no TPP exists for that {@code entityId}
     */
    Mono<TokenSectionDTOV1> getTppCredentials(String entityId);

    /**
     * Updates the token-section credentials stored in the database for the TPP
     * identified by {@code entityId} (CF o P.IVA).
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the {@code tppId} from the emd-tpp service via {@code entityId}.</li>
     *   <li>Sends the updated token section to emd-tpp via
     *       {@code PUT /update/{tppId}/token}.</li>
     * </ol>
     * No intermediate caching is performed. Keycloak is not involved.</p>
     *
     * <p><strong>Privacy:</strong> the {@code tokenSectionDTO} body may contain sensitive
     * values (e.g. {@code client_secret}). Implementations must never log payload contents.</p>
     *
     * @param entityId       the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @param tokenSectionDTO the new token-section data to persist
     * @return {@code Mono<TokenSectionDTOV1>} with the persisted token section (mirrors the request)
     *         on success, or 404 if the TPP is not found, or 502 if emd-tpp is unreachable
     */
    Mono<TokenSectionDTOV1> updateTppCredentials(String entityId, TokenSectionDTOV1 tokenSectionDTO);

    /**
     * Partially updates the TPP identified by {@code entityId} (CF o P.IVA).
     *
     * <p>Execution order:
     * <ol>
     *   <li>Resolves the {@code tppId} from the emd-tpp service via {@code entityId}.</li>
     *   <li>Sends the partial update to emd-tpp via {@code PATCH /emd/tpp/{tppId}}.</li>
     * </ol>
     * Only non-null fields in {@code patchDTO} are applied; all others retain their current
     * values in the database.</p>
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @param patchDTO the partial update payload
     * @return {@code Mono<TppResponseDTOV1>} with the full, updated TPP representation,
     *         or 404 if the TPP is not found, or 502 if emd-tpp is unreachable
     */
    Mono<TppResponseDTOV1> patchTpp(String entityId, TppPatchDTOV1 patchDTO);

    /**
     * Searches for TPPs using a paginated, filtered query.
     *
     * <p>Delegates directly to the upstream {@code GET /emd/tpp/search} endpoint via the
     * connector. Filter parameters are optional — pass {@code null} or empty string to
     * omit them. When both are supplied, {@code entityId} (exact match) takes precedence
     * on the upstream side.</p>
     *
     * <p>The optional {@code fields} list restricts which fields are populated in each
     * element of {@code content}. When {@code null} or empty, upstream defaults apply
     * ({@code businessName}, {@code entityId}, {@code isPaymentEnabled}, {@code tppId},
     * {@code state}, {@code lastUpdateDate}). An invalid field name causes HTTP 400
     * ({@link it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException}).</p>
     *
     * @param entityId     optional exact-match filter on the entity fiscal/VAT code
     * @param businessName optional partial (case-insensitive) match on the business name
     * @param page         zero-based page index (default 0)
     * @param size         page size (default 10, max 100)
     * @param fields       optional list of field names to include in each result element
     * @return {@code Mono<TppSearchResponseDTOV1>} with the paginated result, or an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException}
     *         (HTTP 400) for an invalid field, or an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException}
     *         (HTTP 502) on any other upstream error
     */
    Mono<TppSearchResponseDTOV1> searchTpp(String entityId, String businessName, int page, int size, List<String> fields);

    /**
     *  Updates the operational state of a TPP in the remote service.
     *
     * <p>Execution order:
     * <ol>
     *   <li>Enriches the DTO with the {@code tppId} provided in the path.</li>
     *   <li>Sends the update request to the emd-tpp service via {@code PUT /emd/tpp}.</li>
     * </ol>
     * </p>
     *
     * @param tppId             the identifier of the TPP
     * @param tppUpdateStateDTO the state update data
     * @return {@code Mono<TppDTOWithoutTokenSectionV1>} with the updated TPP details,
     *         or 404 if the TPP is not found
     */
    Mono<TppDTOWithoutTokenSectionV1> updateTppState(String tppId, TppUpdateStateDTOV1 tppUpdateStateDTO);

    /**
     * Updates the payment enabled flag for a TPP in the remote service.
     *
     * <p>Execution order:
     * <ol>
     *   <li>Sends the update request to emd-tpp via {@code PUT /emd/tpp/{tppId}/payment-enabled}.</li>
     * </ol>
     * </p>
     *
     * @param tppId                         the identifier of the TPP
     * @param tppUpdateIsPaymentEnabledDTO  the payment enablement status to persist
     * @return {@code Mono<Void>} completing when the update is successful
     */
    Mono<Void> updateTppIsPaymentEnabled(String tppId, TppUpdateIsPaymentEnabledDTOV1 tppUpdateIsPaymentEnabledDTO);

    /**
     * Adds a recipient identifier to the TPP's whitelist.
     *
     * @param tppId                    the identifier of the TPP
     * @param recipientIdOnWhitelistDTO the DTO containing the recipient identifier
     * @return {@code Mono<Void>} completing when the recipient has been added
     */
    Mono<Void> insertRecipientIdOnWhitelist(String tppId, RecipientIdOnWhitelistDTOV1 recipientIdOnWhitelistDTO);

    /**
     * Removes a recipient identifier from the TPP's whitelist.
     *
     * @param tppId       the identifier of the TPP
     * @param recipientId the recipient identifier to remove
     * @return {@code Mono<Void>} completing when the recipient has been removed
     */
    Mono<Void> removeRecipientIdOnWhitelist(String tppId, String recipientId);

    /**
     * Replaces the entire whitelist for the specified TPP.
     *
     * @param tppId        the identifier of the TPP
     * @param recipientIds the new list of recipient identifiers
     * @return {@code Mono<Void>} completing when the whitelist has been updated
     */
    Mono<Void> updateRecipientIdOnWhitelist(String tppId, List<String> recipientIds);

    /**
     * Performs a connectivity and authentication test for the specified TPP.
     *
     * @param tppId the identifier of the TPP
     * @return {@code Mono<TppConnectionResponseDTOV1>} structured result of the test (SUCCESS or FAILURE);
     *         emits {@code ResourceNotFoundException} or {@code ExternalServiceException} when the test
     *         cannot be executed
     */
    Mono<TppConnectionResponseDTOV1> testAuthConnection(String tppId);

    /**
     * Validates a raw FreeMarker template source and returns its rendered preview.
     *
     * <p>The provided {@code templateSource} is compiled and processed against a fixed set
     * of mock data (no TPP lookup is performed), so the caller can preview how an arbitrary
     * template will render before persisting it.</p>
     *
     * <p>The FreeMarker rendering is blocking and is therefore offloaded to a bounded-elastic
     * scheduler.</p>
     *
     * @param templateSource the raw FreeMarker template to validate and render; may be
     *                       {@code null} or blank, in which case an empty rendered message
     *                       is produced
     * @return {@code Mono<TppTemplatePreviewDTOV1>} containing the original {@code rawTemplate}
     *         and the {@code renderedMessage}; the Mono fails with an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidTemplateException}
     *         (HTTP 4xx) if the template has a syntax error or cannot be rendered
     */
    Mono<TppTemplatePreviewDTOV1> validateAndRenderTemplate(String templateSource);

    /**
     * Retrieves the Selfcare onboarding status of the TPP identified by {@code entityId}.
     *
     * @param entityId the fiscal code (CF) or VAT number (P.IVA) of the TPP
     * @return the onboarding status, or an error with {@code TppNotOnSelfcareException}
     *         if no MDC onboarding is found
     */
    Mono<SelfcareStatusDTO> getTppStatusOnSelfcare(String entityId);
}
