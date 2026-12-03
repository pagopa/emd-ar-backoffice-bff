package it.gov.pagopa.emd.ar.backoffice.service.auth.keycloak;

import com.fasterxml.jackson.databind.ObjectMapper;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests per la gestione del client già esistente in {@code createKeycloakClient}
 * di {@link KeycloakClientServiceImpl}.
 *
 * <p>Scenari coperti:
 * <ol>
 *   <li>POST /clients → 409: il client esistente viene risolto e il metodo completa
 *       senza ripetere il setup (gruppo, mapper, scope)</li>
 *   <li>POST /clients → 500: {@link ExternalServiceException} propagata</li>
 * </ol>
 * </p>
 */
class KeycloakClientServiceCreateTest {

    private static final String BASE_URL      = "https://keycloak.test";
    private static final String REALM         = "test-realm";
    private static final String TPP_GROUP     = "tpp-group";
    private static final String ADMIN_TOKEN   = "admin-token";
    private static final String CLIENT_ID     = "12345678901";
    private static final String ENTITY_ID     = "12345678901";
    private static final String BUSINESS_NAME = "Test TPP";
    private static final String INTERNAL_ID   = "kc-internal-uuid-001";

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ClientResponse ok(String json) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build();
    }

    private ClientResponse error(HttpStatus status, String json) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(json)
                .build();
    }

    private KeycloakClientServiceImpl serviceWith(ExchangeFunction exchangeFunction) {
        WebClient webClient = WebClient.builder()
                .exchangeFunction(exchangeFunction)
                .build();
        KeycloakTokenService tokenService = mock(KeycloakTokenService.class);
        when(tokenService.getManagerToken()).thenReturn(Mono.just(ADMIN_TOKEN));
        return new KeycloakClientServiceImpl(webClient, new ObjectMapper(), tokenService,
                BASE_URL, REALM, TPP_GROUP);
    }

    private ExchangeFunction queuedExchange(Queue<ClientResponse> responses,
                                             List<String> recordedRequests) {
        return request -> {
            recordedRequests.add(request.method().name() + " " + request.url().getPath());
            ClientResponse next = responses.poll();
            if (next == null) {
                throw new IllegalStateException("Risposta non attesa: "
                        + request.method() + " " + request.url());
            }
            return Mono.just(next);
        };
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Client già esistente:
     *   1. POST /clients → 409 Conflict
     *   2. GET /clients?clientId=...&exact=true → 200 [{id: INTERNAL_ID}]
     * Atteso: completa emettendo il clientId, senza ulteriori chiamate di setup.
     */
    @Test
    void createKeycloakClient_ClientAlreadyExists_CompletesWithoutSetup() {
        String clientsJson = "[{\"id\":\"" + INTERNAL_ID + "\",\"clientId\":\"" + CLIENT_ID + "\"}]";

        Queue<ClientResponse> responses = new LinkedList<>(List.of(
                error(HttpStatus.CONFLICT, "{\"errorMessage\":\"Client " + CLIENT_ID + " already exists\"}"),
                ok(clientsJson)
        ));
        List<String> calls = new CopyOnWriteArrayList<>();

        StepVerifier.create(serviceWith(queuedExchange(responses, calls))
                        .createKeycloakClient(CLIENT_ID, ENTITY_ID, "tpp-id-1", BUSINESS_NAME))
                .expectNext(CLIENT_ID)
                .verifyComplete();

        assertThat(calls).containsExactly(
                "POST /admin/realms/" + REALM + "/clients",
                "GET /admin/realms/" + REALM + "/clients");
    }

    /**
     * Errore Keycloak diverso dal 409 sulla creazione → {@link ExternalServiceException}.
     */
    @Test
    void createKeycloakClient_ServerError_PropagatesExternalServiceException() {
        Queue<ClientResponse> responses = new LinkedList<>(List.of(
                error(HttpStatus.INTERNAL_SERVER_ERROR,
                        "{\"error\":\"server_error\",\"error_description\":\"Internal error\"}")
        ));
        List<String> calls = new CopyOnWriteArrayList<>();

        StepVerifier.create(serviceWith(queuedExchange(responses, calls))
                        .createKeycloakClient(CLIENT_ID, ENTITY_ID, "tpp-id-1", BUSINESS_NAME))
                .expectError(ExternalServiceException.class)
                .verify();

        assertThat(calls).containsExactly("POST /admin/realms/" + REALM + "/clients");
    }
}
