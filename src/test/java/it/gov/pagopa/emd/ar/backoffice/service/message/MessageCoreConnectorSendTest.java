package it.gov.pagopa.emd.ar.backoffice.service.message;

import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.WorkflowTypeV1;
import it.gov.pagopa.emd.ar.backoffice.connector.message.MessageCoreConnectorImpl;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TooManyRequestsException;
import jakarta.validation.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.net.ConnectException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests per il metodo {@code sendMessage} di {@link MessageCoreConnectorImpl}.
 *
 * <p>Scenari coperti:
 * <ol>
 *   <li>POST verso {@code /emd/message-core/sendMessage} con body JSON e risposta 200 OK</li>
 *   <li>Risposta 202 NO_CHANNELS_ENABLED trattata come successo</li>
 *   <li>400 → {@link ValidationException} con il messaggio di message-core (body JSON o non JSON)</li>
 *   <li>429 → {@link TooManyRequestsException}</li>
 *   <li>5xx → {@link ExternalServiceException} senza retry (POST non idempotente)</li>
 *   <li>Errore di connessione → retry e recupero</li>
 * </ol>
 * </p>
 */
class MessageCoreConnectorSendTest {

    private static final String BASE_URL = "http://emd-message.test";

    private MessageCoreConnectorImpl connectorWith(ExchangeFunction ef) {
        return new MessageCoreConnectorImpl(WebClient.builder().exchangeFunction(ef), BASE_URL);
    }

    private static ClientResponse jsonResponse(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private static MessageDTOV1 message() {
        return MessageDTOV1.builder()
                .messageId("MSG-123")
                .recipientId("RSSMRA85T10A562S")
                .triggerDateTime("2026-12-01T10:00:00Z")
                .senderDescription("Comune di Test")
                .messageUrl("https://example.com/message")
                .originId("IUN-123")
                .title("Titolo")
                .content("Contenuto")
                .workflowType(WorkflowTypeV1.DIGITAL)
                .build();
    }

    /** Serializes the outgoing request body as the real HTTP client would. */
    private static String bodyOf(ClientRequest request) {
        MockClientHttpRequest mock = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(mock, ExchangeStrategies.withDefaults()).block();
        return mock.getBodyAsString().block();
    }

    @Test
    void sendMessage_Ok_PostsJsonToCorrectUrl() {
        ClientRequest[] captured = new ClientRequest[1];
        String[] body = new String[1];

        MessageCoreConnectorImpl connector = connectorWith(request -> {
            captured[0] = request;
            body[0] = bodyOf(request);
            return Mono.just(jsonResponse(HttpStatus.OK, "{\"outcome\":\"OK\"}"));
        });

        StepVerifier.create(connector.sendMessage(message()))
                .expectNextMatches(r -> "OK".equals(r.getOutcome()))
                .verifyComplete();

        assertThat(captured[0].method()).isEqualTo(HttpMethod.POST);
        assertThat(captured[0].url()).hasToString(BASE_URL + "/emd/message-core/sendMessage");
        assertThat(captured[0].headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(body[0])
                .contains("\"messageId\":\"MSG-123\"")
                .contains("\"recipientId\":\"RSSMRA85T10A562S\"")
                .contains("\"workflowType\":\"DIGITAL\"")
                .contains("\"associatedPayment\":false");
    }

    @Test
    void sendMessage_Accepted_ReturnsNoChannelsEnabled() {
        MessageCoreConnectorImpl connector = connectorWith(request ->
                Mono.just(jsonResponse(HttpStatus.ACCEPTED, "{\"outcome\":\"NO_CHANNELS_ENABLED\"}")));

        StepVerifier.create(connector.sendMessage(message()))
                .expectNextMatches(r -> "NO_CHANNELS_ENABLED".equals(r.getOutcome()))
                .verifyComplete();
    }

    @Test
    void sendMessage_Upstream400_ThrowsValidationExceptionWithUpstreamMessage() {
        MessageCoreConnectorImpl connector = connectorWith(request -> Mono.just(jsonResponse(HttpStatus.BAD_REQUEST,
                "{\"code\":\"INVALID_REQUEST\",\"message\":\"[title]: The title field is required\"}")));

        StepVerifier.create(connector.sendMessage(message()))
                .expectErrorMatches(ex -> ex instanceof ValidationException
                        && ex.getMessage().contains("[title]: The title field is required"))
                .verify();
    }

    @Test
    void sendMessage_Upstream400WithoutJsonBody_ThrowsGenericValidationException() {
        MessageCoreConnectorImpl connector = connectorWith(request -> Mono.just(ClientResponse.create(HttpStatus.BAD_REQUEST)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
                .body("not json")
                .build()));

        StepVerifier.create(connector.sendMessage(message()))
                .expectErrorMatches(ex -> ex instanceof ValidationException
                        && ex.getMessage().contains("Invalid request"))
                .verify();
    }

    @Test
    void sendMessage_Upstream429_ThrowsTooManyRequestsException() {
        MessageCoreConnectorImpl connector = connectorWith(request ->
                Mono.just(jsonResponse(HttpStatus.TOO_MANY_REQUESTS, "{\"message\":\"throttled\"}")));

        StepVerifier.create(connector.sendMessage(message()))
                .expectError(TooManyRequestsException.class)
                .verify();
    }

    @Test
    void sendMessage_Upstream503_ThrowsExternalServiceExceptionWithoutRetry() {
        AtomicInteger requestCount = new AtomicInteger();
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            requestCount.incrementAndGet();
            return Mono.just(jsonResponse(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable"));
        });

        StepVerifier.create(connector.sendMessage(message()))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("MESSAGE_SERVICE"))
                .verify();

        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void sendMessage_ConnectFailure_RetriesAndRecovers() {
        AtomicInteger requestCount = new AtomicInteger();
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            if (requestCount.incrementAndGet() == 1) {
                return Mono.error(new WebClientRequestException(new ConnectException("refused"),
                        HttpMethod.POST, URI.create(BASE_URL), new HttpHeaders()));
            }
            return Mono.just(jsonResponse(HttpStatus.OK, "{\"outcome\":\"OK\"}"));
        });

        StepVerifier.create(connector.sendMessage(message()))
                .expectNextMatches(r -> "OK".equals(r.getOutcome()))
                .verifyComplete();

        assertThat(requestCount.get()).isEqualTo(2);
    }
}
