package it.gov.pagopa.emd.ar.backoffice.service.tpp;

import it.gov.pagopa.emd.ar.backoffice.connector.tpp.TppConnectorImpl;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;

import io.netty.handler.timeout.ReadTimeoutException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.net.URI;

/**
 * Unit tests per il metodo testAuthConnection di {@link TppConnectorImpl}.
 *
 * <p>Distingue l'esito del test verso la TPP (restituito come DTO) dagli errori
 * di emd-tpp stesso (propagati come eccezioni).</p>
 */
class TppConnectorAuthTest {

    private static final String BASE_URL = "http://emd-tpp.test";
    private static final String TPP_ID = "tpp-123";

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ClientResponse responseWithBody(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private TppConnectorImpl connectorWith(ExchangeFunction ef) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(ef);
        return new TppConnectorImpl(builder, BASE_URL);
    }

    // ── Esito del test (DTO) ─────────────────────────────────────────────────

    /**
     * Test di successo: verifica URL, metodo GET e corretto mapping del DTO di risposta.
     */
    @Test
    void testAuthConnection_Success() {
        String[] capturedMethod = new String[1];
        String[] capturedUrl = new String[1];

        String jsonResponse = "{"
                + "\"status\": \"SUCCESS\","
                + "\"httpStatus\": 200,"
                + "\"description\": \"Test connection successful\""
                + "}";

        TppConnectorImpl connector = connectorWith(request -> {
            capturedMethod[0] = request.method().name();
            capturedUrl[0] = request.url().toString();
            return Mono.just(responseWithBody(HttpStatus.OK, jsonResponse));
        });

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("SUCCESS");
                    assertThat(result.getHttpStatus()).isEqualTo(200);
                    assertThat(result.getDescription()).contains("successful");
                })
                .verifyComplete();

        assertThat(capturedMethod[0]).isEqualTo("GET");
        assertThat(capturedUrl[0]).contains("/emd/tpp/" + TPP_ID + "/network/connection/test");
    }

    /**
     * emd-tpp risponde 200 con l'esito FAILURE della chiamata alla TPP: il DTO viene restituito invariato.
     */
    @Test
    void testAuthConnection_TppFailureInBody_ReturnsFailureDTO() {
        String jsonResponse = "{"
                + "\"status\": \"FAILURE\","
                + "\"errorType\": \"HTTP_ERROR\","
                + "\"httpStatus\": 401,"
                + "\"description\": \"External server returned an error: Unauthorized\""
                + "}";

        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.OK, jsonResponse)));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("FAILURE");
                    assertThat(result.getErrorType()).isEqualTo("HTTP_ERROR");
                    assertThat(result.getHttpStatus()).isEqualTo(401);
                })
                .verifyComplete();
    }

    /**
     * emd-tpp risponde 400 TPP_AUTH_CONFIG_MISSING: DTO FAILURE con errorType CONFIG_ERROR.
     */
    @Test
    void testAuthConnection_400_AuthConfigMissing_ReturnsConfigErrorDTO() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.BAD_REQUEST,
                    "{\"code\":\"TPP_AUTH_CONFIG_MISSING\",\"message\":\"Authentication data missing\"}")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("FAILURE");
                    assertThat(result.getErrorType()).isEqualTo("CONFIG_ERROR");
                    assertThat(result.getHttpStatus()).isNull();
                })
                .verifyComplete();
    }

    /**
     * Test Timeout: la ReadTimeoutException viene mappata in un DTO con errorType TIMEOUT.
     */
    @Test
    void testAuthConnection_ReadTimeout_ReturnsTimeoutDTO() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.error(new ReadTimeoutException()));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("FAILURE");
                    assertThat(result.getErrorType()).isEqualTo("TIMEOUT");
                    assertThat(result.getHttpStatus()).isNull();
                })
                .verifyComplete();
    }

    /**
     * Test WebClientRequestException con causa ReadTimeoutException.
     */
    @Test
    void testAuthConnection_WebClientRequestException_WithTimeoutCause() {
        WebClientRequestException wrappedEx = new WebClientRequestException(
                ReadTimeoutException.INSTANCE, HttpMethod.GET, URI.create(BASE_URL),
                new HttpHeaders());

        TppConnectorImpl connector = connectorWith(request -> Mono.error(wrappedEx));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("FAILURE");
                    assertThat(result.getErrorType()).isEqualTo("TIMEOUT");
                })
                .verifyComplete();
    }

    /**
     * Simula l'eccezione lanciata dall'operatore .timeout() di Reactor.
     */
    @Test
    void testAuthConnection_ReactorTimeout_ReturnsTimeoutDTO() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.error(new java.util.concurrent.TimeoutException("Did not observe any item...")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("FAILURE");
                    assertThat(result.getErrorType()).isEqualTo("TIMEOUT");
                })
                .verifyComplete();
    }

    // ── Errori di emd-tpp (eccezioni) ────────────────────────────────────────

    /**
     * emd-tpp risponde 404 (TPP non censita): ResourceNotFoundException.
     */
    @Test
    void testAuthConnection_404_NotFound_ThrowsResourceNotFound() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.NOT_FOUND, "{\"code\":\"TPP_NOT_ONBOARDED\"}")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ResourceNotFoundException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 500: ExternalServiceException (→ 502 ErrorDTO).
     */
    @Test
    void testAuthConnection_500_ServerError_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.INTERNAL_SERVER_ERROR, "Server Error")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 400 con un codice diverso da TPP_AUTH_CONFIG_MISSING: ExternalServiceException.
     */
    @Test
    void testAuthConnection_400_OtherError_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.BAD_REQUEST, "{\"code\":\"INVALID_REQUEST\"}")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 400 con un codice diverso, ma TPP_AUTH_CONFIG_MISSING compare nel messaggio:
     * conta solo il campo code, quindi ExternalServiceException e non CONFIG_ERROR.
     */
    @Test
    void testAuthConnection_400_OtherCodeMentioningConfigMissing_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.BAD_REQUEST,
                    "{\"code\":\"INVALID_REQUEST\",\"message\":\"TPP_AUTH_CONFIG_MISSING is not applicable\"}")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 400 con body non JSON: ExternalServiceException.
     */
    @Test
    void testAuthConnection_400_NonJsonBody_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.BAD_REQUEST, "TPP_AUTH_CONFIG_MISSING")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 400 senza body: ExternalServiceException.
     */
    @Test
    void testAuthConnection_400_EmptyBody_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(ClientResponse.create(HttpStatus.BAD_REQUEST).build()));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 200 con JSON malformato: ExternalServiceException (→ 502), non DecodingException (→ 500).
     */
    @Test
    void testAuthConnection_200_MalformedJson_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(responseWithBody(HttpStatus.OK, "{\"status\": \"SUCCESS\", ")));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp non raggiungibile (connessione rifiutata): ExternalServiceException.
     */
    @Test
    void testAuthConnection_EmdTppUnreachable_ThrowsExternalServiceException() {
        WebClientRequestException connectEx = new WebClientRequestException(
                new ConnectException("Connection refused"), HttpMethod.GET, URI.create(BASE_URL),
                new HttpHeaders());

        TppConnectorImpl connector = connectorWith(request -> Mono.error(connectEx));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * emd-tpp risponde 200 senza body: ExternalServiceException.
     */
    @Test
    void testAuthConnection_EmptyBody_ThrowsExternalServiceException() {
        TppConnectorImpl connector = connectorWith(request ->
            Mono.just(ClientResponse.create(HttpStatus.OK).build()));

        StepVerifier.create(connector.testAuthConnection(TPP_ID))
                .expectError(ExternalServiceException.class)
                .verify();
    }
}
