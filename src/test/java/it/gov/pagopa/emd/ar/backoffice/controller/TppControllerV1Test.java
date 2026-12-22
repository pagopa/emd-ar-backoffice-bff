package it.gov.pagopa.emd.ar.backoffice.controller;

import it.gov.pagopa.common.utils.Utilities;
import it.gov.pagopa.emd.ar.backoffice.api.handler.ControllerExceptionHandler;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.controller.TppControllerImplV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOWithoutTokenSectionV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPagopaCredentialsDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPatchDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppSearchResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateIsPaymentEnabledDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateStateDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.RecipientIdOnWhitelistDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TokenSectionDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppConnectionResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppTemplatePreviewDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppTemplateValidationRequestDTOV1;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidTemplateException;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.enums.AuthenticationTypeV1;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TppNotOnSelfcareException;
import it.gov.pagopa.emd.ar.backoffice.service.tpp.TppService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TppControllerImplV1}.
 * <p>
 * This class tests the REST controller layer in isolation using {@link WebTestClient}.
 * By using the {@code bindToController} approach, the Spring application context is not loaded,
 * resulting in faster test execution while still verifying routing and JSON serialization.
 * </p>
 */
class TppControllerV1Test {

    private static final String ENTITY_ID = "12345678901";

    private TppService tppService;
    private WebTestClient webTestClient;


    /**
     * Set up the test environment before each test case.
     * Mocks the service layer and manually binds the controller to the WebTestClient.
     */
    @BeforeEach
    void setUp() {
        tppService = mock(TppService.class);
        Utilities utilities = mock(Utilities.class);

        TppControllerImplV1 tppController = new TppControllerImplV1(tppService);
        webTestClient = WebTestClient
            .bindToController(tppController)
            .controllerAdvice(new ControllerExceptionHandler(utilities))
            .build();
    }


    @Test
    void saveTpp_ShouldReturnTppId() {
        String entityId = "12345678901";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Test Tpp Name");
        dto.setAuthenticationType(AuthenticationTypeV1.OAUTH2);
        dto.setAgentLinks(new HashMap<>());

        TppResponseDTOV1 expectedResponse = TppResponseDTOV1.builder()
                .tppId("TPP_CREATED_ID_123")
                .businessName("Test Tpp Name")
                .authenticationType(AuthenticationTypeV1.OAUTH2)
                .build();

        when(tppService.createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(false)))
                .thenReturn(Mono.just(expectedResponse));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("TPP_CREATED_ID_123")
                .jsonPath("$.businessName").isEqualTo("Test Tpp Name")
                .jsonPath("$.authenticationType").isEqualTo("OAUTH2");

        Mockito.verify(tppService).createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(false));
    }

    /**
     * POST .../tpp/{entityId}?internal=true — il flag arriva al service come {@code true}
     * (nessun client Keycloak da creare).
     */
    @Test
    void saveTpp_WithInternalTrue_PassesFlagToService() {
        String entityId = "12345678901";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Internal Tpp");
        dto.setAuthenticationType(AuthenticationTypeV1.OAUTH2);
        dto.setAgentLinks(new HashMap<>());

        when(tppService.createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(true)))
                .thenReturn(Mono.just(TppResponseDTOV1.builder().tppId("INTERNAL_TPP_ID").build()));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "?internal=true")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("INTERNAL_TPP_ID");

        Mockito.verify(tppService).createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(true));
    }

    /**
     * POST .../tpp/{entityId}?internal=false — esplicito, equivale al default: il service
     * riceve {@code false}.
     */
    @Test
    void saveTpp_WithInternalFalse_PassesFlagToService() {
        String entityId = "12345678901";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Standard Tpp");
        dto.setAuthenticationType(AuthenticationTypeV1.OAUTH2);
        dto.setAgentLinks(new HashMap<>());

        when(tppService.createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(false)))
                .thenReturn(Mono.just(TppResponseDTOV1.builder().tppId("STANDARD_TPP_ID").build()));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "?internal=false")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isOk();

        Mockito.verify(tppService).createTppAndKeycloakClient(eq(entityId), any(TppDTOV1.class), eq(false));
    }

    /**
     * POST .../tpp/{entityId}?internal=abc — valore non booleano → 400 e service mai invocato.
     */
    @Test
    void saveTpp_WithInvalidInternalValue_Returns400AndSkipsService() {
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Bad Flag Tpp");
        dto.setAuthenticationType(AuthenticationTypeV1.OAUTH2);
        dto.setAgentLinks(new HashMap<>());

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/12345678901?internal=abc")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isBadRequest();

        verifyNoInteractions(tppService);
    }

    /**
     * GET /emd/backoffice/api/v1/tpp/{entityId} — TPP trovata senza detailed → 200 con campi base.
     */
    @Test
    void getTppByEntityId_Found_Returns200WithBaseDto() {
        String entityId = "12345678901";

        TppResponseDTOV1 response = TppResponseDTOV1.builder()
                .tppId("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .businessName("My TPP Srl")
                .authenticationType(AuthenticationTypeV1.OAUTH2)
                .build();

        when(tppService.getTppByEntityId(eq(entityId), eq(false)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .jsonPath("$.businessName").isEqualTo("My TPP Srl")
                .jsonPath("$.authenticationType").isEqualTo("OAUTH2")
                // detailed-only fields must be absent from JSON
                .jsonPath("$.entityId").doesNotExist()
                .jsonPath("$.state").doesNotExist();
    }

    /**
     * GET /emd/backoffice/api/v1/tpp/{entityId}?detailed=true — TPP trovata con tutti i campi → 200.
     */
    @Test
    void getTppByEntityId_DetailedTrue_Returns200WithAllFields() {
        String entityId = "12345678901";

        TppResponseDTOV1 response = TppResponseDTOV1.builder()
                .tppId("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .businessName("My TPP Srl")
                .authenticationType(AuthenticationTypeV1.OAUTH2)
                .entityId(entityId)
                .state(true)
                .isPaymentEnabled(false)
                .build();

        when(tppService.getTppByEntityId(eq(entityId), eq(true)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "?detailed=true")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .jsonPath("$.businessName").isEqualTo("My TPP Srl")
                .jsonPath("$.entityId").isEqualTo(entityId)
                .jsonPath("$.state").isEqualTo(true);
    }

    /**
     * GET /emd/backoffice/api/v1/tpp/{entityId} — TPP non trovata → il service
     * emette ResourceNotFoundException che il global handler mappa a 404.
     * Il controller non intercetta l'errore — si propaga verso l'alto.
     */
    @Test
    void getTppByEntityId_NotFound_PropagatesError() {
        String entityId = "99999999999";

        when(tppService.getTppByEntityId(eq(entityId), eq(false)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * DELETE /emd/backoffice/api/v1/tpp/{tppId} — cancellazione riuscita → 204 No Content.
     */
    @Test
    void deleteTpp_Success_Returns204() {
        String tppId = "tpp-id-to-delete";

        when(tppService.deleteTppAndKeycloakClient(eq(tppId)))
                .thenReturn(Mono.empty());

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId)
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();
    }

    /**
     * DELETE /emd/backoffice/api/v1/tpp/{tppId} — il service emette un errore → si propaga.
     */
    @Test
    void deleteTpp_ServiceError_PropagatesError() {
        String tppId = "tpp-id-failing";

        when(tppService.deleteTppAndKeycloakClient(eq(tppId)))
                .thenReturn(Mono.error(new RuntimeException("Deletion failed")));

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId)
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── getTppPagopaCredentials ───────────────────────────────────────────────

    /**
     * GET /emd/backoffice/api/v1/tpp/{entityId}/credentials/pagopa — happy path → 200 con clientId e clientSecret.
     */
    @Test
    void getTppPagopaCredentials_Found_Returns200WithCredentials() {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";
        String secret   = "xYz123AbC456DeF789GhI012JkL345Mn";

        when(tppService.getTppPagopaCredentials(eq(entityId)))
                .thenReturn(Mono.just(new TppPagopaCredentialsDTOV1(tppId, secret, "client_credentials")));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.clientId").isEqualTo(tppId)
                .jsonPath("$.clientSecret").isEqualTo(secret);
    }

    /**
     * GET .../credentials/pagopa — TPP non trovata su emd-tpp.
     * Il service emette {@link ResourceNotFoundException} che si propaga.
     */
    @Test
    void getTppPagopaCredentials_NotFound_PropagatesError() {
        String entityId = "99999999999";

        when(tppService.getTppPagopaCredentials(eq(entityId)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * GET .../credentials/pagopa — Keycloak non raggiungibile.
     * Il service emette {@link ExternalServiceException} (502) che si propaga.
     */
    @Test
    void getTppPagopaCredentials_KeycloakUnavailable_PropagatesError() {
        String entityId = "12345678901";

        when(tppService.getTppPagopaCredentials(eq(entityId)))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "fetchClientSecret", "timeout")));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── createTppPagopaCredentials ────────────────────────────────────────────

    /**
     * POST .../tpp/{entityId}/credentials/pagopa — client creato -> 204 No Content senza body.
     */
    @Test
    void createTppPagopaCredentials_Success_Returns204() {
        String entityId = "12345678901";

        when(tppService.createTppKeycloakClient(eq(entityId))).thenReturn(Mono.empty());

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();

        Mockito.verify(tppService).createTppKeycloakClient(entityId);
    }

    /**
     * POST .../credentials/pagopa — il service emette un errore -> si propaga.
     */
    @Test
    void createTppPagopaCredentials_ServiceError_PropagatesError() {
        String entityId = "12345678901";

        when(tppService.createTppKeycloakClient(eq(entityId)))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "createClient", "timeout")));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── deleteTppPagopaCredentials ────────────────────────────────────────────

    /**
     * DELETE .../tpp/{entityId}/credentials/pagopa — client cancellato → 204 No Content senza body.
     */
    @Test
    void deleteTppPagopaCredentials_Success_Returns204() {
        String entityId = "12345678901";

        when(tppService.deleteTppKeycloakClient(eq(entityId))).thenReturn(Mono.empty());

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();

        Mockito.verify(tppService).deleteTppKeycloakClient(entityId);
        // La TPP non deve essere cancellata
        Mockito.verify(tppService, Mockito.never()).deleteTppAndKeycloakClient(any());
    }

    /**
     * DELETE .../credentials/pagopa — il service emette un errore -> si propaga.
     */
    @Test
    void deleteTppPagopaCredentials_ServiceError_PropagatesError() {
        String entityId = "12345678901";

        when(tppService.deleteTppKeycloakClient(eq(entityId)))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "deleteClient", "timeout")));

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials/pagopa")
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── getTppCredentials ─────────────────────────────────────────────────────

    /**
     * GET /emd/backoffice/api/v1/tpp/{entityId}/credentials — happy path →
     * 200 con il token-section completo serializzato in JSON.
     */
    @Test
    void getTppCredentials_Found_Returns200WithTokenSection() {
        String entityId = "12345678901";
        TokenSectionDTOV1 response = new TokenSectionDTOV1(
                "application/json",
                java.util.Map.of("scope", "openid"),
                java.util.Map.of("client_id", "my-client", "client_secret", "s3cr3t"));

        when(tppService.getTppCredentials(eq(entityId)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.contentType").isEqualTo("application/json")
                .jsonPath("$.pathAdditionalProperties.scope").isEqualTo("openid")
                .jsonPath("$.bodyAdditionalProperties.client_secret").isEqualTo("s3cr3t");
    }

    /**
     * GET .../credentials — TPP non trovata su emd-tpp → errore propagato.
     */
    @Test
    void getTppCredentials_NotFound_PropagatesError() {
        String entityId = "99999999999";

        when(tppService.getTppCredentials(eq(entityId)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * GET .../credentials — emd-tpp non raggiungibile → {@link ExternalServiceException} propagata.
     */
    @Test
    void getTppCredentials_ServiceUnavailable_PropagatesError() {
        String entityId = "12345678901";

        when(tppService.getTppCredentials(eq(entityId)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "getTppToken", "timeout")));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── updateTppCredentials ──────────────────────────────────────────────────

    /**
     * PUT /emd/backoffice/api/v1/tpp/{entityId}/credentials — happy path → 200 OK con body.
     */
    @Test
    void updateTppCredentials_Success_Returns200WithBody() {
        String entityId = "12345678901";
        TokenSectionDTOV1 body = new TokenSectionDTOV1(
                "application/x-www-form-urlencoded",
                Map.of("tenantId", "123456"),
                Map.of("client_id", "nuovo-client", "client_secret", "nuovo-secret"));

        when(tppService.updateTppCredentials(eq(entityId), any(TokenSectionDTOV1.class)))
                .thenReturn(Mono.just(body));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.contentType").isEqualTo("application/x-www-form-urlencoded");
    }

    /**
     * PUT .../credentials — TPP non trovata su emd-tpp → errore 404 propagato.
     */
    @Test
    void updateTppCredentials_TppNotFound_PropagatesError() {
        String entityId = "99999999999";
        TokenSectionDTOV1 body = new TokenSectionDTOV1("application/json", null, null);

        when(tppService.updateTppCredentials(eq(entityId), any(TokenSectionDTOV1.class)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * PUT .../credentials — emd-tpp non raggiungibile → {@link ExternalServiceException} propagata.
     */
    @Test
    void updateTppCredentials_ServiceUnavailable_PropagatesError() {
        String entityId = "12345678901";
        TokenSectionDTOV1 body = new TokenSectionDTOV1("application/json", null, null);

        when(tppService.updateTppCredentials(eq(entityId), any(TokenSectionDTOV1.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "updateTppToken", "timeout")));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId + "/credentials")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    // ── patchTpp ──────────────────────────────────────────────────────────────

    /**
     * PATCH /emd/backoffice/api/v1/tpp/{entityId} — happy path → 200 OK con
     * la rappresentazione completa della TPP aggiornata.
     */
    @Test
    void patchTpp_Success_Returns200WithUpdatedTpp() {
        String entityId = "12345678901";

        TppPatchDTOV1 patchBody = TppPatchDTOV1.builder()
                .messageUrl("https://api.acme.com/v2/messages")
                .build();

        TppResponseDTOV1 updatedResponse = TppResponseDTOV1.builder()
                .tppId("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .businessName("Acme TPP S.p.A.")
                .messageUrl("https://api.acme.com/v2/messages")
                .build();

        when(tppService.patchTpp(eq(entityId), any(TppPatchDTOV1.class)))
                .thenReturn(Mono.just(updatedResponse));

        webTestClient.patch()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patchBody)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176")
                .jsonPath("$.businessName").isEqualTo("Acme TPP S.p.A.")
                .jsonPath("$.messageUrl").isEqualTo("https://api.acme.com/v2/messages");
    }

    /**
     * PATCH .../tpp/{entityId} — TPP non trovata su emd-tpp → errore propagato.
     */
    @Test
    void patchTpp_TppNotFound_PropagatesError() {
        String entityId = "99999999999";
        TppPatchDTOV1 patchBody = TppPatchDTOV1.builder().businessName("New Name").build();

        when(tppService.patchTpp(eq(entityId), any(TppPatchDTOV1.class)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        webTestClient.patch()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patchBody)
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * PATCH .../tpp/{entityId} — emd-tpp non raggiungibile → {@link ExternalServiceException} propagata.
     */
    @Test
    void patchTpp_ServiceUnavailable_PropagatesError() {
        String entityId = "12345678901";
        TppPatchDTOV1 patchBody = TppPatchDTOV1.builder().businessName("New Name").build();

        when(tppService.patchTpp(eq(entityId), any(TppPatchDTOV1.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "patchTpp", "timeout")));

        webTestClient.patch()
                .uri("/emd/backoffice/api/v1/tpp/" + entityId)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patchBody)
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── agentLinks versions key validation ────────────────────────────────────

    private static String tppJsonWithVersionKey(String versionKey) {
        return """
                {
                  "businessName": "businessName",
                  "authenticationType": "OAUTH2",
                  "agentLinks": {
                    "ios": {
                      "fallBackLink": "https://www.fallback.it",
                      "versions": {
                        "%s": { "link": "https://www.versionlink.it" }
                      }
                    }
                  }
                }
                """.formatted(versionKey);
    }

    private static String patchJsonWithVersionKey(String versionKey) {
        return """
                {
                  "agentLinks": {
                    "ios": {
                      "fallBackLink": "https://www.fallback.it",
                      "versions": {
                        "%s": { "link": "https://www.versionlink.it" }
                      }
                    }
                  }
                }
                """.formatted(versionKey);
    }

    /**
     * POST .../tpp/{entityId} — a {@code versions} key containing a dot (e.g. "v1.1") is rejected
     * with 400 and the service is never invoked.
     */
    @ParameterizedTest
    @ValueSource(strings = {"v1.1", "v1.0.0", "1.0", ".v1", "v1."})
    void saveTpp_WithDottedVersionKey_Returns400AndSkipsService(String versionKey) {
        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/12345678901")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(tppJsonWithVersionKey(versionKey))
                .exchange()
                .expectStatus().isBadRequest();

        verifyNoInteractions(tppService);
    }

    /**
     * POST .../tpp/{entityId} — a dot-free {@code versions} key (e.g. "v1") is accepted and the
     * request reaches the service.
     */
    @Test
    void saveTpp_WithDotFreeVersionKey_Returns200() {
        when(tppService.createTppAndKeycloakClient(eq("12345678901"), any(TppDTOV1.class), eq(false)))
                .thenReturn(Mono.just(TppResponseDTOV1.builder().tppId("TPP_ID").build()));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/12345678901")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(tppJsonWithVersionKey("v1"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("TPP_ID");

        Mockito.verify(tppService).createTppAndKeycloakClient(eq("12345678901"), any(TppDTOV1.class), eq(false));
    }

    /**
     * PATCH .../tpp/{entityId} — a {@code versions} key containing a dot (e.g. "v1.1") is rejected
     * with 400 and the service is never invoked.
     */
    @ParameterizedTest
    @ValueSource(strings = {"v1.1", "v1.0.0", "1.0", ".v1", "v1."})
    void patchTpp_WithDottedVersionKey_Returns400AndSkipsService(String versionKey) {
        webTestClient.patch()
                .uri("/emd/backoffice/api/v1/tpp/12345678901")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patchJsonWithVersionKey(versionKey))
                .exchange()
                .expectStatus().isBadRequest();

        verifyNoInteractions(tppService);
    }

    /**
     * PATCH .../tpp/{entityId} — a dot-free {@code versions} key (e.g. "v1") is accepted and the
     * request reaches the service.
     */
    @Test
    void patchTpp_WithDotFreeVersionKey_Returns200() {
        when(tppService.patchTpp(eq("12345678901"), any(TppPatchDTOV1.class)))
                .thenReturn(Mono.just(TppResponseDTOV1.builder().tppId("TPP_ID").build()));

        webTestClient.patch()
                .uri("/emd/backoffice/api/v1/tpp/12345678901")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(patchJsonWithVersionKey("v1"))
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tppId").isEqualTo("TPP_ID");

        Mockito.verify(tppService).patchTpp(eq("12345678901"), any(TppPatchDTOV1.class));
    }

    // ── searchTpp ─────────────────────────────────────────────────────────────

    /**
     * GET /emd/backoffice/api/v1/tpp/search?entityId=... — happy path → 200 con lista e paginazione.
     */
    @Test
    void searchTpp_ByEntityId_Returns200WithPagedResult() {
        TppDTOWithoutTokenSectionV1 item = TppDTOWithoutTokenSectionV1.builder()
                .tppId("tpp-001")
                .entityId("04256050875")
                .businessName("Acme TPP S.r.l.")
                .state(true)
                .build();

        TppSearchResponseDTOV1 response = TppSearchResponseDTOV1.builder()
                .content(java.util.List.of(item))
                .page(0)
                .size(10)
                .totalElements(1)
                .totalPages(1)
                .build();

        when(tppService.searchTpp(eq("04256050875"), eq(null), eq(0), eq(10), eq(null)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?entityId=04256050875&page=0&size=10")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(1)
                .jsonPath("$.totalPages").isEqualTo(1)
                .jsonPath("$.page").isEqualTo(0)
                .jsonPath("$.size").isEqualTo(10)
                .jsonPath("$.content[0].tppId").isEqualTo("tpp-001")
                .jsonPath("$.content[0].businessName").isEqualTo("Acme TPP S.r.l.")
                .jsonPath("$.content[0].entityId").isEqualTo("04256050875");
    }

    /**
     * GET .../tpp/search?businessName=MDC — happy path → 200 con lista.
     */
    @Test
    void searchTpp_ByBusinessName_Returns200WithPagedResult() {
        TppDTOWithoutTokenSectionV1 item = TppDTOWithoutTokenSectionV1.builder()
                .tppId("tpp-002")
                .businessName("MDC Finance Srl")
                .build();

        TppSearchResponseDTOV1 response = TppSearchResponseDTOV1.builder()
                .content(java.util.List.of(item))
                .page(0)
                .size(10)
                .totalElements(1)
                .totalPages(1)
                .build();

        when(tppService.searchTpp(eq(null), eq("MDC"), eq(0), eq(10), eq(null)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?businessName=MDC")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].businessName").isEqualTo("MDC Finance Srl");
    }

    /**
     * GET .../tpp/search — risposta con pagina vuota → 200 con content:[].
     */
    @Test
    void searchTpp_EmptyResult_Returns200WithEmptyContent() {
        TppSearchResponseDTOV1 response = TppSearchResponseDTOV1.builder()
                .content(java.util.List.of())
                .page(0)
                .size(10)
                .totalElements(0)
                .totalPages(0)
                .build();

        when(tppService.searchTpp(eq("99999999999"), eq(null), eq(0), eq(10), eq(null)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?entityId=99999999999")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.totalElements").isEqualTo(0)
                .jsonPath("$.content").isArray();
    }

    /**
     * GET .../tpp/search — errore upstream → {@link ExternalServiceException} propagata
     */
    @Test
    void searchTpp_UpstreamError_PropagatesError() {
        when(tppService.searchTpp(eq(null), eq("ACME"), eq(0), eq(10), eq(null)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "searchTpp", "500 upstream")));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?businessName=ACME")
                .exchange()
                .expectStatus().is5xxServerError();
    }

    /**
     * GET .../tpp/search — paginazione custom → i parametri page e size vengono inoltrati al service.
     */
    @Test
    void searchTpp_CustomPagination_PassesParamsToService() {
        TppSearchResponseDTOV1 response = TppSearchResponseDTOV1.builder()
                .content(java.util.List.of())
                .page(2)
                .size(5)
                .totalElements(11)
                .totalPages(3)
                .build();

        when(tppService.searchTpp(eq(null), eq("Test"), eq(2), eq(5), eq(null)))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?businessName=Test&page=2&size=5")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.page").isEqualTo(2)
                .jsonPath("$.size").isEqualTo(5)
                .jsonPath("$.totalPages").isEqualTo(3);
    }

    /**
     * GET .../tpp/search?fields=businessName&fields=tppId — i fields vengono inoltrati al service.
     */
    @Test
    void searchTpp_WithFields_PassesFieldsToService() {
        TppDTOWithoutTokenSectionV1 item = TppDTOWithoutTokenSectionV1.builder()
                .tppId("tpp-003")
                .businessName("Gamma S.r.l.")
                .build();

        TppSearchResponseDTOV1 response = TppSearchResponseDTOV1.builder()
                .content(java.util.List.of(item))
                .page(0).size(10).totalElements(1).totalPages(1)
                .build();

        when(tppService.searchTpp(eq(null), eq("Gamma"), eq(0), eq(10),
                eq(java.util.List.of("businessName", "tppId"))))
                .thenReturn(Mono.just(response));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?businessName=Gamma&fields=businessName&fields=tppId")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.content[0].tppId").isEqualTo("tpp-003")
                .jsonPath("$.content[0].businessName").isEqualTo("Gamma S.r.l.");
    }

    /**
     * GET .../tpp/search?fields=invalidField — campo non valido → 400 propagato
     */
    @Test
    void searchTpp_InvalidField_PropagatesError() {
        when(tppService.searchTpp(eq(null), eq("ACME"), eq(0), eq(10),
                eq(java.util.List.of("invalidField"))))
                .thenReturn(Mono.error(
                        new it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidSearchFieldException(
                                "invalidField", "{\"code\":\"INVALID_SEARCH_FIELD\"}")));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/search?businessName=ACME&fields=invalidField")
                .exchange()
                .expectStatus().isBadRequest();
    }
    
    // ── updateTppState ────────────────────────────────────────────────────────
    /**
     * PUT /emd/backoffice/api/v1/tpp/{tppId}/state — happy path → 200 OK con i dettagli della TPP.
     */
    @Test
    void updateTppState_Success_Returns200WithBody() {
        String tppId = "tpp-internal-id-123";
        TppUpdateStateDTOV1 requestBody = TppUpdateStateDTOV1.builder()
                .state(true)
                .build();

        TppDTOWithoutTokenSectionV1 expectedResponse = new TppDTOWithoutTokenSectionV1();
        expectedResponse.setTppId(tppId);
        expectedResponse.setState(true);

        when(tppService.updateTppState(eq(tppId), any(TppUpdateStateDTOV1.class)))
                .thenReturn(Mono.just(expectedResponse));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/state")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.tppId").isEqualTo(tppId)
                .jsonPath("$.state").isEqualTo(true);
    }

    /**
     * PUT .../state — TPP non trovata → errore 404 propagato.
     */
    @Test
    void updateTppState_NotFound_PropagatesError() {
        String tppId = "non-existent-id";
        TppUpdateStateDTOV1 requestBody = TppUpdateStateDTOV1.builder().state(false).build();

        when(tppService.updateTppState(eq(tppId), any(TppUpdateStateDTOV1.class)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", tppId)));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/state")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().isNotFound();
    }

    // ── updateTppIsPaymentEnabled ─────────────────────────────────────────────
    /**
     * PUT /emd/backoffice/api/v1/tpp/{tppId}/payment-enabled — happy path → 204 No Content.
     */
    @Test
    void updateTppIsPaymentEnabled_Success_Returns204() {
        String tppId = "tpp-internal-id-123";
        TppUpdateIsPaymentEnabledDTOV1 requestBody = TppUpdateIsPaymentEnabledDTOV1.builder()
                .isPaymentEnabled(true)
                .build();

        when(tppService.updateTppIsPaymentEnabled(eq(tppId), any(TppUpdateIsPaymentEnabledDTOV1.class)))
                .thenReturn(Mono.empty());

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/payment-enabled")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().isNoContent()
                .expectBody().isEmpty();
    }

    /**
     * PUT .../payment-enabled — Errore del servizio → si propaga.
     */
    @Test
    void updateTppIsPaymentEnabled_ServiceError_PropagatesError() {
        String tppId = "tpp-failing-id";
        TppUpdateIsPaymentEnabledDTOV1 requestBody = TppUpdateIsPaymentEnabledDTOV1.builder()
                .isPaymentEnabled(false)
                .build();

        when(tppService.updateTppIsPaymentEnabled(eq(tppId), any(TppUpdateIsPaymentEnabledDTOV1.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "updatePayment", "error")));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/payment-enabled")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().is5xxServerError();
    }

    // ── Whitelist Tests ───────────────────────────────────────────────────────

    /**
     * POST /tpp/{tppId}/whitelist — happy path → 201 Created.
     */
    @Test
    void insertRecipientIdOnWhitelist_Success_Returns201() {
        String tppId = "tpp-123";
        RecipientIdOnWhitelistDTOV1 dto = new RecipientIdOnWhitelistDTOV1("recipient-999");
        when(tppService.insertRecipientIdOnWhitelist(eq(tppId), any(RecipientIdOnWhitelistDTOV1.class)))
                .thenReturn(Mono.empty());

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isCreated();
    }

    /**
     * POST /emd/backoffice/api/v1/tpp/{tppId}/whitelist — TPP non trovato non trovata → errore 404 propagato.
     */
    @Test
    void insertRecipientIdOnWhitelist_TppNotFound_PropagatesError() {
        String tppId = "unknown-tpp-id";
        RecipientIdOnWhitelistDTOV1 dto = new RecipientIdOnWhitelistDTOV1("recipient-123");

        when(tppService.insertRecipientIdOnWhitelist(eq(tppId), any(RecipientIdOnWhitelistDTOV1.class)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", tppId)));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * POST /tpp/{tppId}/whitelist — Recipient già presente → errore 409 propagato.
     */
    @Test
    void insertRecipientIdOnWhitelist_AlreadyPresent_PropagatesError() {
        String tppId = "tpp-123";
        RecipientIdOnWhitelistDTOV1 dto = new RecipientIdOnWhitelistDTOV1("rec-999");
        when(tppService.insertRecipientIdOnWhitelist(eq(tppId), any()))
                .thenReturn(Mono.error(new it.gov.pagopa.emd.ar.backoffice.domain.exception.RecipientAlreadyPresentException("Already present")));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(dto)
                .exchange()
                .expectStatus().is4xxClientError();
    }

    /**
     * DELETE /tpp/{tppId}/whitelist/{recipientId} — happy path → 204 No Content.
     */
    @Test
    void removeRecipientIdOnWhitelist_Success_Returns204() {
        String tppId = "tpp-123";
        String recipientId = "recipient-999";
        when(tppService.removeRecipientIdOnWhitelist(eq(tppId), eq(recipientId)))
                .thenReturn(Mono.empty());

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist/" + recipientId)
                .exchange()
                .expectStatus().isNoContent();
    }

    /**
     * DELETE /tpp/{tppId}/whitelist/{recipientId} — Recipient non trovato → errore propagato.
     */
    @Test
    void removeRecipientIdOnWhitelist_NotFound_PropagatesError() {
        String tppId = "tpp-123";
        String recId = "not-found";
        when(tppService.removeRecipientIdOnWhitelist(eq(tppId), eq(recId)))
                .thenReturn(Mono.error(new it.gov.pagopa.emd.ar.backoffice.domain.exception.RecipientNotFoundException("Not found")));

        webTestClient.delete()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist/" + recId)
                .exchange()
                .expectStatus().isNotFound();
    }

    /**
     * PUT /tpp/{tppId}/whitelist — happy path → 204 No Content.
     */
    @Test
    void updateRecipientIdOnWhitelist_Success_Returns204() {
        String tppId = "tpp-123";
        List<String> recipients = List.of("rec-1", "rec-2");
        when(tppService.updateRecipientIdOnWhitelist(eq(tppId), any()))
                .thenReturn(Mono.empty());

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(recipients)
                .exchange()
                .expectStatus().isNoContent();
    }

    /**
     * PUT /tpp/{tppId}/whitelist — TPP non trovato → errore propagato.
     */
    @Test
    void updateRecipientIdOnWhitelist_TppNotFound_PropagatesError() {
        String tppId = "unknown-tpp";
        when(tppService.updateRecipientIdOnWhitelist(eq(tppId), any()))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", tppId)));

        webTestClient.put()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/whitelist")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(List.of("rec1"))
                .exchange()
                .expectStatus().isNotFound();
    }

    // ── testAuthConnection ────────────────────────────────────────────────────
    /**
     * GET /emd/backoffice/api/v1/tpp/{tppId}/network/connection/test — happy path -> 200 OK
     */
    @Test
    void testAuthConnection_Success_Returns200WithDTO() {
        String tppId = "tpp-test-123";
        
        // Prepariamo il DTO strutturato invece della Map
        TppConnectionResponseDTOV1 result = TppConnectionResponseDTOV1.builder()
                .status("SUCCESS")
                .httpStatus(200)
                .description("Connection established")
                .build();

        when(tppService.testAuthConnection(eq(tppId)))
                .thenReturn(Mono.just(result));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/network/connection/test")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.status").isEqualTo("SUCCESS")
                .jsonPath("$.httpStatus").isEqualTo(200)
                .jsonPath("$.description").isEqualTo("Connection established");
    }

    /**
     * GET .../network/connection/test — la TPP non risponde in tempo -> 504 Gateway Timeout
     * con il dettaglio dell'esito nel body.
     */
    @Test
    void testAuthConnection_Timeout_Returns504WithFailureDTO() {
        String tppId = "tpp-test-fail";

        TppConnectionResponseDTOV1 failureResult = TppConnectionResponseDTOV1.builder()
                .status("FAILURE")
                .errorType("TIMEOUT")
                .description("Request timed out")
                .build();

        when(tppService.testAuthConnection(eq(tppId)))
                .thenReturn(Mono.just(failureResult));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/network/connection/test")
                .exchange()
                .expectStatus().isEqualTo(504)
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.status").isEqualTo("FAILURE")
                .jsonPath("$.errorType").isEqualTo("TIMEOUT")
                .jsonPath("$.description").isEqualTo("Request timed out");
    }

    /**
     * GET .../network/connection/test — la TPP risponde con errore o non è raggiungibile
     * -> 502 Bad Gateway con il dettaglio dell'esito nel body.
     */
    @ParameterizedTest
    @ValueSource(strings = {"HTTP_ERROR", "NETWORK_ERROR"})
    void testAuthConnection_TppError_Returns502WithFailureDTO(String errorType) {
        String tppId = "tpp-test-fail";

        TppConnectionResponseDTOV1 failureResult = TppConnectionResponseDTOV1.builder()
                .status("FAILURE")
                .errorType(errorType)
                .httpStatus("HTTP_ERROR".equals(errorType) ? 401 : null)
                .description("TPP error")
                .build();

        when(tppService.testAuthConnection(eq(tppId)))
                .thenReturn(Mono.just(failureResult));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/network/connection/test")
                .exchange()
                .expectStatus().isEqualTo(502)
                .expectBody()
                .jsonPath("$.status").isEqualTo("FAILURE")
                .jsonPath("$.errorType").isEqualTo(errorType);
    }

    /**
     * GET .../network/connection/test — configurazione di autenticazione della TPP incompleta
     * -> 409 Conflict con il dettaglio dell'esito nel body.
     */
    @Test
    void testAuthConnection_ConfigError_Returns409WithFailureDTO() {
        String tppId = "tpp-test-config";

        TppConnectionResponseDTOV1 failureResult = TppConnectionResponseDTOV1.builder()
                .status("FAILURE")
                .errorType("CONFIG_ERROR")
                .description("TPP authentication configuration is incomplete.")
                .build();

        when(tppService.testAuthConnection(eq(tppId)))
                .thenReturn(Mono.just(failureResult));

        webTestClient.get()
                .uri("/emd/backoffice/api/v1/tpp/" + tppId + "/network/connection/test")
                .exchange()
                .expectStatus().isEqualTo(409)
                .expectBody()
                .jsonPath("$.status").isEqualTo("FAILURE")
                .jsonPath("$.errorType").isEqualTo("CONFIG_ERROR");
    }

    // ── validateTemplate ──────────────────────────────────────────────────────

    /**
     * POST /emd/backoffice/api/v1/tpp/template/validate — happy path →
     * 200 OK con il template renderizzato.
     */
    @Test
    void validateTemplate_Success_Returns200WithRenderedTemplate() {
        TppTemplateValidationRequestDTOV1 requestBody = new TppTemplateValidationRequestDTOV1("Benvenuto ${title}");

        TppTemplatePreviewDTOV1 response = TppTemplatePreviewDTOV1.builder()
                .rawTemplate("Benvenuto ${title}")
                .renderedMessage("Benvenuto Titolo di Prova")
                .build();

        when(tppService.validateAndRenderTemplate(eq("Benvenuto ${title}")))
                .thenReturn(Mono.just(response));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/template/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType(MediaType.APPLICATION_JSON_VALUE)
                .expectBody()
                .jsonPath("$.rawTemplate").isEqualTo("Benvenuto ${title}")
                .jsonPath("$.renderedMessage").isEqualTo("Benvenuto Titolo di Prova");
    }

    /**
     * POST .../template/validate — template con sintassi non valida →
     * il service emette {@link InvalidTemplateException} che si propaga.
     */
    @Test
    void validateTemplate_InvalidTemplate_PropagatesError() {
        TppTemplateValidationRequestDTOV1 requestBody = new TppTemplateValidationRequestDTOV1("${unclosed");

        when(tppService.validateAndRenderTemplate(eq("${unclosed")))
                .thenReturn(Mono.error(new InvalidTemplateException("Errore di sintassi nel template")));

        webTestClient.post()
                .uri("/emd/backoffice/api/v1/tpp/template/validate")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(requestBody)
                .exchange()
                .expectStatus().isBadRequest();
    }

    // ── selfcare ──────────────────────────────────────────────────────

    /**
     * GET /tpp/selfcare/{entityId} — onboarding found → 200 with status.
     */
    @Test
    void getTppStatusOnSelfcare_Found_Returns200WithStatus() {
        when(tppService.getTppStatusOnSelfcare(ENTITY_ID))
            .thenReturn(Mono.just(new SelfcareStatusDTO("PENDING")));

        webTestClient.get().uri("/emd/backoffice/api/v1/tpp/selfcare/{entityId}", ENTITY_ID)
            .exchange()
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.status").isEqualTo("PENDING");
    }

    /**
     * GET /tpp/selfcare/{entityId} — no MDC onboarding → 404 with dedicated code.
     */
    @Test
    void getTppStatusOnSelfcare_NotOnSelfcare_Returns404WithDedicatedCode() {
        when(tppService.getTppStatusOnSelfcare(ENTITY_ID))
            .thenReturn(Mono.error(new TppNotOnSelfcareException(ENTITY_ID)));

        webTestClient.get().uri("/emd/backoffice/api/v1/tpp/selfcare/{entityId}", ENTITY_ID)
            .exchange()
            .expectStatus().isNotFound()
            .expectBody()
            .jsonPath("$.code").isEqualTo("TPP_NOT_ON_SELFCARE");
    }

    @Test
    void getTppStatusOnSelfcare_blankEntityId_returns400() {
        webTestClient.get().uri("/emd/backoffice/api/v1/tpp/selfcare/{entityId}", " ")
            .exchange()
            .expectStatus().isBadRequest();

        verifyNoInteractions(tppService);
    }

}
