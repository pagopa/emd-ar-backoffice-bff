package it.gov.pagopa.emd.ar.backoffice.connector.tpp;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateIsPaymentEnabledDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateStateDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.RecipientIdOnWhitelistDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppConnectionResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TokenSection;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppCreateRequest;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppEntityIdResponse;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppPatchRequest;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppSearchResponse;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Abstraction for the outbound TPP persistence adapter.
 */
public interface TppConnector {

    /**
     * Saves TPP data by sending a POST request to the remote emd-tpp service.
     *
     * @param request the outbound payload (already enriched with defaults)
     * @return {@code Mono<TppEntityIdResponse>} containing the full TPP representation returned by
     *         the upstream service, or an error if the operation fails
     */
    Mono<TppEntityIdResponse> saveTpp(TppCreateRequest request);

    /**
     * Deletes a previously saved TPP by its identifier.
     *
     * <p>Used as a <em>compensating transaction</em>: if the Keycloak client creation
     * fails after the TPP has been persisted, this method rolls back the DB record to
     * prevent orphan entries with {@code state=false}.
     *
     * @param tppId the identifier of the TPP to delete
     * @return {@code Mono<Void>} completing when the TPP is deleted, or an error
     */
    Mono<Void> deleteTpp(String tppId);

    /**
     * Retrieves a TPP by its {@code entityId} (CF or P.IVA).
     *
     * @param entityId the fiscal code or VAT number of the TPP
     * @return {@code Mono<TppEntityIdResponse>} containing at least the {@code tppId}, or
     *         a {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException}
     *         if the TPP does not exist (upstream 404)
     */
    Mono<TppEntityIdResponse> getTppByEntityId(String entityId);

    /**
     * Retrieves the token-section credentials for the TPP identified by {@code tppId},
     * calling {@code GET /emd/tpp/{tppId}/token} on the emd-tpp service.
     *
     * @param tppId the identifier of the TPP
     * @return {@code Mono<TokenSection>} with the token configuration, or a
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException}
     *         if no TPP exists for that {@code tppId} (upstream 404)
     */
    Mono<TokenSection> getTppToken(String tppId);

    /**
     * Updates the token-section credentials for the TPP identified by {@code tppId},
     * calling {@code PUT /update/{tppId}/token} on the emd-tpp service.
     *
     * <p><strong>Privacy:</strong> the {@code tokenSection} body may contain sensitive values
     * (e.g. {@code client_secret}). Callers must never log the payload contents.</p>
     *
     * @param tppId       the identifier of the TPP to update
     * @param tokenSection the new token-section data to persist
     * @return {@code Mono<TokenSection>} with the persisted token section (mirrors the request body)
     *         on success, or an error if the upstream call fails
     *         (404 → {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException},
     *         others → {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException})
     */
    Mono<TokenSection> updateTppToken(String tppId, TokenSection tokenSection);

    /**
     * Partially updates the TPP identified by {@code tppId} by sending a
     * {@code PATCH /emd/tpp/{tppId}} request to the emd-tpp service.
     *
     * <p>Only the non-null fields in {@code patchRequest} are serialized and applied;
     * all omitted fields retain their existing values in the database.</p>
     *
     * @param tppId        the identifier of the TPP to patch
     * @param patchRequest the partial update payload
     * @return {@code Mono<TppEntityIdResponse>} with the full, updated TPP representation,
     *         or a {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException}
     *         if no TPP exists for that {@code tppId} (upstream 404), or an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException}
     *         for any other upstream error
     */
    Mono<TppEntityIdResponse> patchTpp(String tppId, TppPatchRequest patchRequest);

    /**
     * Performs a paginated search for TPPs by calling
     * {@code GET /emd/tpp/search} on the emd-tpp service.
     *
     * <p>Parameters are optional: pass {@code null} or empty string for those that
     * should be omitted from the query string. When both {@code entityId} and
     * {@code businessName} are provided, {@code entityId} (exact match) takes
     * precedence on the upstream side.</p>
     *
     * <p>The optional {@code fields} parameter allows requesting only a subset of the
     * fields of each TPP element in {@code content}. When {@code null} or empty, the
     * upstream default set is returned ({@code businessName}, {@code entityId},
     * {@code isPaymentEnabled}, {@code tppId}, {@code state}, {@code lastUpdateDate}).
     * {@code tppId} is always included even if not explicitly requested.</p>
     *
     * <p>If an unknown field name is included in {@code fields}, the upstream returns
     * HTTP 400 ({@code INVALID_SEARCH_FIELD}), which is mapped to
     * {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException}.</p>
     *
     * @param entityId     optional exact-match filter on the entity fiscal/VAT code
     * @param businessName optional partial (case-insensitive) match on the business name
     * @param page         zero-based page index (negative values are normalised to 0 upstream)
     * @param size         page size (values &lt;= 0 default to 10 upstream; values &gt; 100 are capped at 100)
     * @param fields       optional list of field names to include in each {@code content} element;
     *                     {@code null} or empty means use upstream defaults
     * @return {@code Mono<TppSearchResponse>} with the paginated result, or an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException}
     *         for an invalid field name (upstream 400), or an
     *         {@link it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException}
     *         on any other upstream error (401/429/500)
     */
    Mono<TppSearchResponse> searchTpp(String entityId, String businessName, int page, int size, List<String> fields);

    /**
     * Updates the TPP state by sending a PUT request to the remote emd-tpp service.
     *
     * @param tppUpdateStateDTO the update payload (must include tppId)
     * @return {@code Mono<TppEntityIdResponse>} with the updated TPP representation, 
     *         or an error if the operation fails
     */
    Mono<TppEntityIdResponse> updateTppState(TppUpdateStateDTOV1 tppUpdateStateDTO);

    /**
     * Updates the payment enabled flag by sending a PUT request to the remote emd-tpp service.
     *
     * @param tppId                         the identifier of the TPP
     * @param tppUpdateIsPaymentEnabledDTO  the payment status data
     * @return {@code Mono<Void>} completing on success, or an error if the call fails
     */
    Mono<Void> updateTppIsPaymentEnabled(String tppId, TppUpdateIsPaymentEnabledDTOV1 tppUpdateIsPaymentEnabledDTO);
    
    /**
     * Sends a POST request to add a recipient to the whitelist of a TPP.
     *
     * @param tppId                    the identifier of the TPP
     * @param recipientIdOnWhitelistDTO the recipient data
     * @return {@code Mono<Void>} on success, or an error if the upstream call fails
     */
    Mono<Void> insertRecipientIdOnWhitelist(String tppId, RecipientIdOnWhitelistDTOV1 recipientIdOnWhitelistDTO);

    /**
     * Sends a DELETE request to remove a recipient from the whitelist of a TPP.
     *
     * @param tppId       the identifier of the TPP
     * @param recipientId the identifier of the recipient to remove
     * @return {@code Mono<Void>} on success, or an error if the upstream call fails
     */
    Mono<Void> removeRecipientIdOnWhitelist(String tppId, String recipientId);

    /**
     * Sends a PUT request to replace the entire whitelist of a TPP with a new list.
     *
     * @param tppId        the identifier of the TPP
     * @param recipientIds the new list of recipient identifiers to set on the whitelist
     * @return {@code Mono<Void>} on success, or an error if the upstream call fails
     */
    Mono<Void> updateRecipientIdOnWhitelist(String tppId, List<String> recipientIds);
    
    /**
     * Tests the authentication connection for the TPP identified by {@code tppId}.
     *
     * <p>Delegates to the upstream {@code GET /emd/tpp/{tppId}/network/connection/test}
     * endpoint. Failures of the TPP call (HTTP error, network error, timeout, incomplete
     * auth configuration) are returned as a {@link TppConnectionResponseDTOV1} with FAILURE status.
     * Errors of emd-tpp itself are propagated as exceptions.</p>
     *
     * @param tppId the identifier of the TPP
     * @return {@code Mono<TppConnectionResponseDTOV1>} the outcome of the test
     * @throws it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException if the TPP does not exist
     * @throws it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException if emd-tpp fails or is unreachable
     */
    Mono<TppConnectionResponseDTOV1> testAuthConnection(String tppId);
}
