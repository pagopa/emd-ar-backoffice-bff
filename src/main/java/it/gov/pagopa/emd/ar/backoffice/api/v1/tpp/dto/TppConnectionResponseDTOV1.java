package it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TppConnectionResponseDTOV1 {

    /** Value of {@link #status} when the TPP authentication test succeeded. */
    public static final String STATUS_SUCCESS = "SUCCESS";
    /** Value of {@link #status} when the TPP authentication test was executed but failed. */
    public static final String STATUS_FAILURE = "FAILURE";

    /** The TPP server answered with a non-2xx status. */
    public static final String ERROR_TYPE_HTTP_ERROR = "HTTP_ERROR";
    /** The TPP server could not be reached (DNS, TLS, connection refused). */
    public static final String ERROR_TYPE_NETWORK_ERROR = "NETWORK_ERROR";
    /** The test did not complete within the time limit. */
    public static final String ERROR_TYPE_TIMEOUT = "TIMEOUT";
    /** The TPP authentication configuration is missing or invalid, so the call could not be built. */
    public static final String ERROR_TYPE_CONFIG_ERROR = "CONFIG_ERROR";

    /**
     * High-level result of the test.
     */
    private String status;

    /**
     * Categorization of the error (populated only if status is not SUCCESS).
     */
    private String errorType;

    /**
     * HTTP status code returned by the external TPP server (e.g., 200, 404, 500).
     */
    private Integer httpStatus;

    /**
     * Human-readable description of the result or error.
     */
    private String description;
}
