package it.gov.pagopa.emd.ar.backoffice.connector.selfcare;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import reactor.core.publisher.Mono;

/**
 * Abstraction for the outbound selfcare service adapter.
 */
public interface SelfcareConnector {

	/**
	 * Retrieves the MDC onboarding status of the given institution.
	 * An ACTIVE status takes precedence; otherwise the first one found is returned
	 * ("UNKNOWN" if the status is null).
	 *
	 * @param entityId tax code of the institution
	 * @return the onboarding status, or an error signal:
	 *         {@code IllegalArgumentException} if {@code entityId} is blank,
	 *         {@code TppNotOnSelfcareException} if there is no onboarding for the product,
	 *         {@code ExternalServiceException} on an HTTP error response, empty body
	 *         or missing institutions
	 */
	Mono<SelfcareStatusDTO> getTppOnSelfcareByEntityId(String entityId);
}
