package it.gov.pagopa.emd.ar.backoffice.service.message;

import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageSearchParameterV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageStateV1;
import it.gov.pagopa.emd.ar.backoffice.connector.message.MessageCoreConnectorImpl;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TooManyRequestsException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests per il metodo {@code searchMessages} di {@link MessageCoreConnectorImpl}.
 *
 * <p>Usa {@link ExchangeFunction} per intercettare le chiamate HTTP ed eseguire asserzioni
 * sull'URL costruito (query parameters) e sulla deserializzazione della risposta.</p>
 *
 * <p>Scenari coperti:
 * <ol>
 *   <li>Happy path con ID filtri (messageId, recipientId, originId)</li>
 *   <li>Happy path con range temporale (startDate, endDate)</li>
 *   <li>Paginazione e campi (fields) come parametri multi-valore</li>
 *   <li>Gestione errori upstream: 400 (InvalidSearchField) e 5xx (ExternalService)</li>
 *   <li>Verifica filtri assenti (parametri non aggiunti all'URI)</li>
 * </ol>
 * </p>
 */
class MessageCoreConnectorSearchTest {

    private static final String BASE_URL = "http://emd-message.test";

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ClientResponse okJson(String json) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build();
    }

    private ClientResponse errorJson(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build();
    }

    private MessageCoreConnectorImpl connectorWith(ExchangeFunction ef) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(ef);
        return new MessageCoreConnectorImpl(builder, BASE_URL);
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Happy path: ricerca con filtri ID. Verifica che l'URL contenga i parametri corretti.
     */
    @Test
    void searchMessages_WithIdFilters_ReturnsPagedResponse() {
        String json = """
                {
                    "content": [],
                    "nextCursor": "cursor-0",
                    "hasNext": false,
                    "size": 10,
                    "totalElements": 0,
                    "totalPages": 0
                }
                """;
        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setMessageId("MSG-1");
        params.setRecipientId("REC-1");
        params.setOriginId("ORG-1");
        params.setState(MessageStateV1.ERROR);
        params.setCursor("cursor-0");
        params.setSize(10);
        
        String[] capturedUrl = new String[1];
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            capturedUrl[0] = request.url().toString();
            return Mono.just(okJson(json));
        });

        StepVerifier.create(connector.searchMessages(params))
                .expectNextCount(1)
                .verifyComplete();

        assertThat(capturedUrl[0]).contains("/emd/message-core/search");
        assertThat(capturedUrl[0]).contains("messageId=MSG-1");
        assertThat(capturedUrl[0]).contains("recipientId=REC-1");
        assertThat(capturedUrl[0]).contains("state=ERROR");
        assertThat(capturedUrl[0]).contains("originId=ORG-1");
        assertThat(capturedUrl[0]).contains("cursor=cursor-0");
        assertThat(capturedUrl[0]).contains("size=10");
    }

    /**
     * Verifica il corretto inserimento delle date nell'URL.
     */
    @Test
    void searchMessages_WithDates_SendsDatesInUrl() {
        LocalDateTime start = LocalDateTime.of(2026, 10, 1, 10, 0);
        LocalDateTime end = LocalDateTime.of(2026, 10, 31, 18, 0);

        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setStartDate(start);
        params.setEndDate(end);
        params.setSize(10);
        
        String json = """
                {
                "content": [],
                "hasNext": false,
                "size": 10,
                "totalElements": 0,
                "totalPages": 0
                }
                """;
        
        String[] capturedUrl = new String[1];
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            capturedUrl[0] = request.url().toString();
            return Mono.just(okJson(json));
        });

        // When
        StepVerifier.create(connector.searchMessages(params))
                .expectNextCount(1)
                .verifyComplete();

        // Then
        assertThat(capturedUrl[0]).contains("/emd/message-core/search");
        
        assertThat(capturedUrl[0]).contains("startDate=2026-10-01T10:00");
        assertThat(capturedUrl[0]).contains("endDate=2026-10-31T18:00");
        
        assertThat(capturedUrl[0]).contains("size=10");
    }

    /**
     * Verifica che i campi richiesti appaiano come parametri multi-valore (fields=A&fields=B).
     */
    @Test
    void searchMessages_WithFields_SendsMultiValueFields() {
        List<String> fields = List.of("id", "status");

    MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setFields(fields);
        params.setSize(10);
        
        String json = """
                {
                "content": [],
                "hasNext": false,
                "size": 10,
                "totalElements": 0,
                "totalPages": 0
                }
                """;
                
        String[] capturedUrl = new String[1];
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            capturedUrl[0] = request.url().toString();
            return Mono.just(okJson(json));
        });

        // When
        StepVerifier.create(connector.searchMessages(params))
                .expectNextCount(1)
                .verifyComplete();

        // Then
        assertThat(capturedUrl[0]).contains("/emd/message-core/search");

        assertThat(capturedUrl[0]).contains("fields=id");
        assertThat(capturedUrl[0]).contains("fields=status");
        
        assertThat(capturedUrl[0]).contains("size=10");
    }

    /**
     * Verifica che i parametri null o vuoti non vengano aggiunti all'URI.
     */
    @Test
    void searchMessages_NoFilters_SendsOnlyPagination() {
        String json = """
                {
                "content": [],
                "nextCursor": "cursor-5",
                "hasNext": true,
                "size": 50,
                "totalElements": 0,
                "totalPages": 0
                }
                """;
        
        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setMessageId("");
        params.setRecipientId("  ");
        params.setOriginId(null);
        params.setCursor("cursor-5");
        params.setSize(50);

        String[] capturedUrl = new String[1];
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            capturedUrl[0] = request.url().toString();
            return Mono.just(okJson(json));
        });

        // When
        StepVerifier.create(connector.searchMessages(params))
                .expectNextCount(1)
                .verifyComplete();

        // Then
        assertThat(capturedUrl[0]).contains("/emd/message-core/search");

        assertThat(capturedUrl[0]).doesNotContain("messageId=");
        assertThat(capturedUrl[0]).doesNotContain("recipientId=");
        assertThat(capturedUrl[0]).doesNotContain("originId=");

        assertThat(capturedUrl[0]).contains("cursor=cursor-5");
        assertThat(capturedUrl[0]).contains("size=50");
    }

    /**
     * Verifica che i valori a testo libero con caratteri speciali vengano codificati in modo
     * rigoroso verso message-core: {@code +} non deve diventare uno spazio e {@code {...}} non
     * deve essere interpretato come variabile del template URI.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "test_1521123&$%/&)=! | test_1521123%26%24%25%2F%26%29%3D%21",
            "test+1               | test%2B1",
            "test{1}              | test%7B1%7D",
            "a b?c#d              | a%20b%3Fc%23d"
    })
    void searchMessages_SpecialCharacters_AreStrictlyEncoded(String rawValue, String expectedEncoded) {
        String json = """
                {
                "content": [],
                "hasNext": false,
                "size": 10,
                "totalElements": 0,
                "totalPages": 0
                }
                """;

        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setMessageId(rawValue);
        params.setRecipientId(rawValue);
        params.setOriginId(rawValue);
        params.setCursor(rawValue);
        params.setSize(10);

        String[] capturedQuery = new String[1];
        MessageCoreConnectorImpl connector = connectorWith(request -> {
            capturedQuery[0] = request.url().getRawQuery();
            return Mono.just(okJson(json));
        });

        StepVerifier.create(connector.searchMessages(params))
                .expectNextCount(1)
                .verifyComplete();

        assertThat(capturedQuery[0]).contains("messageId=" + expectedEncoded);
        assertThat(capturedQuery[0]).contains("recipientId=" + expectedEncoded);
        assertThat(capturedQuery[0]).contains("originId=" + expectedEncoded);
        assertThat(capturedQuery[0]).contains("cursor=" + expectedEncoded);
        assertThat(capturedQuery[0]).contains("size=10");

        // Il server upstream deve poter ricostruire esattamente il valore originale
        String messageIdParam = java.util.Arrays.stream(capturedQuery[0].split("&"))
                .filter(p -> p.startsWith("messageId="))
                .findFirst()
                .orElseThrow()
                .substring("messageId=".length());
        assertThat(URLDecoder.decode(messageIdParam, StandardCharsets.UTF_8)).isEqualTo(rawValue);
    }

    /**
     * Upstream 400 -> Mappatura verso InvalidSearchFieldException.
     */
    @Test
    void searchMessages_Upstream400_ThrowsInvalidSearchFieldException() {
        // Given
        List<String> invalidFields = List.of("dummy");

        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setFields(invalidFields);
        params.setSize(10);

        String errorBody = "{\"code\":\"INVALID_SEARCH_FIELD\",\"description\":\"Invalid field 'dummy'\"}";

        MessageCoreConnectorImpl connector = connectorWith(request ->
                Mono.just(errorJson(org.springframework.http.HttpStatus.BAD_REQUEST, errorBody)));

        // When & Then
        StepVerifier.create(connector.searchMessages(params))
                .expectErrorMatches(ex -> ex instanceof InvalidSearchFieldException &&
                                    ex.getMessage().contains("dummy"))
                .verify();
    }

    /**
     * Upstream 500 -> Mappatura verso ExternalServiceException.
     */
    @Test
    void searchMessages_Upstream500_ThrowsExternalServiceException() {
        // Given
        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setSize(10);
        MessageCoreConnectorImpl connector = connectorWith(request ->
                Mono.just(errorJson(HttpStatus.INTERNAL_SERVER_ERROR, "Server Error")));

        // When & Then
        StepVerifier.create(connector.searchMessages(params))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * Upstream 429 -> Mappatura verso TooManyRequestsException.
     */
    @Test
    void searchMessages_Upstream429_ThrowsTooManyRequestsException() {
        // Given
        MessageSearchParameterV1 params = new MessageSearchParameterV1();
        params.setSize(10);

        MessageCoreConnectorImpl connector = connectorWith(request ->
                Mono.just(errorJson(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests")));

        // When & Then
        StepVerifier.create(connector.searchMessages(params))
                .expectErrorMatches(ex -> ex instanceof TooManyRequestsException && ex.getMessage().contains("Too Many Requests"))
                .verify();
    }
}