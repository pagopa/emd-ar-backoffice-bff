package it.gov.pagopa.emd.ar.backoffice.domain.exception;

/**
 * Thrown when the TPP is not present on Selfcare (HTTP 404 Not Found with {@code TPP_NOT_ON_SELFCARE} error code).
 * Maps to HTTP 404 Not Found in the controller exception handler.
 */
public class TppNotOnSelfcareException extends ResourceNotFoundException {
	public TppNotOnSelfcareException(String entityId) {
		super("TPP_NOT_ON_SELFCARE", entityId);
	}
}
