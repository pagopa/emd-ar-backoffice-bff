package it.gov.pagopa.emd.ar.backoffice.connector.selfcare;

import reactor.core.publisher.Mono;

/**
 * Abstraction for the outbound selfcare service adapter.
 */
public interface SelfcareConnector {

	/**
	 * Retrieves the TPP data from the selfcare service by its {@code entityId} (CF or P.IVA).
	 *
	 * @param entityId    the identifier of the TPP
	 * @return {@code Mono<Void>} on success, or an error if the upstream call fails
	 */
	Mono<Void> getTppOnSelfcareByEntityId(String entityId);

}
