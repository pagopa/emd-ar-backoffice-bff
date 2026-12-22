package it.gov.pagopa.emd.ar.backoffice.service.tpp;

import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.SelfcareStatusDTO;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPagopaCredentialsDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppPatchDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateIsPaymentEnabledDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppUpdateStateDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.RecipientIdOnWhitelistDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TokenSectionDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.TppConnectionResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.tpp.dto.enums.AuthenticationTypeV1;
import it.gov.pagopa.emd.ar.backoffice.connector.selfcare.SelfcareConnector;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.TppConnector;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TokenSection;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppCreateRequest;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppEntityIdResponse;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.TppPatchRequest;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.InvalidTemplateException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ResourceNotFoundException;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.TppNotOnSelfcareException;
import it.gov.pagopa.emd.ar.backoffice.service.auth.keycloak.KeycloakClientService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Unit tests for {@link TppServiceImpl}.
 *
 * <p>Keycloak Client ID resolution logic (tested exhaustively in the
 * "resolveKeycloakClientId" section at the bottom):
 * <ol>
 *   <li>If {@code TppEntityIdResponse.clientId} is non-null and non-empty → use it (legacy override).</li>
 *   <li>Otherwise → use {@code entityId} (default for all new TPPs).</li>
 * </ol>
 * The mapper (TppConnectorMapper) is NOT mocked — it is pure logic with no side effects.
 * </p>
 */
@ExtendWith(MockitoExtension.class)
public class TppServiceImplTest {

    @Mock
    private TppConnector tppConnector;

  @Mock
  private SelfcareConnector selfcareConnector;

    @Mock
    private KeycloakClientService keycloakClientService;

    @Mock
    private TemplateRendererService templateRendererService;

    private TppServiceImpl tppService;

    @BeforeEach
    void setUp() {
        tppService = new TppServiceImpl(tppConnector, selfcareConnector, keycloakClientService, templateRendererService);
    }

    // ── createTppAndKeycloakClient ─────────────────────────────────────────────

    /**
     * Happy path: TPP senza clientId legacy → Keycloak viene creato con entityId (default).
     */
    @Test
    void createTppAndKeycloakClient_Success_UsesEntityIdAsDefaultKeycloakClientId() {
        String entityId   = "12345678901";
        String savedTppId = "INTERNAL_ID_001";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Pagopa TPP");

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(savedTppId)
                .entityId(entityId)
                // clientId is null → default behaviour: use entityId
                .businessName("Pagopa TPP")
                .authenticationType(it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.AuthenticationType.OAUTH2)
                .build();

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(connectorResponse));
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq("Pagopa TPP"))).thenReturn(Mono.just(entityId));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .assertNext(response -> {
                    assertThat(response.getTppId()).isEqualTo(savedTppId);
                    assertThat(response.getBusinessName()).isEqualTo("Pagopa TPP");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).saveTpp(any(TppCreateRequest.class));
        // Keycloak MUST be called with entityId, NOT with tppId
        verify(keycloakClientService, times(1)).createKeycloakClient(eq(entityId), eq(entityId), any(), eq("Pagopa TPP"));
        verify(keycloakClientService, never()).createKeycloakClient(eq(savedTppId), any(), any(), any());
        verify(tppConnector, never()).getTppByEntityId(anyString());
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * Legacy TPP: se il connettore restituisce un clientId non-null e non-empty,
     * Keycloak viene creato con quel clientId (override legacy), NON con entityId.
     */
    @Test
    void createTppAndKeycloakClient_WithLegacyClientId_UsesClientIdForKeycloak() {
        String entityId       = "12345678901";
        String savedTppId     = "INTERNAL_ID_001";
        String legacyClientId = "random-legacy-uuid-abcdef";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Legacy TPP");

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(savedTppId)
                .entityId(entityId)
                .clientId(legacyClientId)  // legacy override present
                .businessName("Legacy TPP")
                .build();

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(connectorResponse));
        when(keycloakClientService.createKeycloakClient(eq(legacyClientId), eq(entityId), any(), eq("Legacy TPP")))
                .thenReturn(Mono.just(legacyClientId));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .assertNext(response -> assertThat(response.getTppId()).isEqualTo(savedTppId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).createKeycloakClient(eq(legacyClientId), eq(entityId), any(), eq("Legacy TPP"));
        verify(keycloakClientService, never()).createKeycloakClient(eq(entityId), any(), any(), any());
        verify(keycloakClientService, never()).createKeycloakClient(eq(savedTppId), any(), any(), any());
    }

    /**
     * clientId presente ma stringa vuota → NON è un override valido → si usa entityId.
     */
    @Test
    void createTppAndKeycloakClient_WithEmptyClientId_FallsBackToEntityId() {
        String entityId   = "12345678901";
        String savedTppId = "INTERNAL_ID_002";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Empty ClientId TPP");

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(savedTppId)
                .entityId(entityId)
                .clientId("")  // empty → not a valid override
                .businessName("Empty ClientId TPP")
                .build();

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(connectorResponse));
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq("Empty ClientId TPP")))
                .thenReturn(Mono.just(entityId));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .assertNext(r -> assertThat(r.getTppId()).isEqualTo(savedTppId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).createKeycloakClient(eq(entityId), eq(entityId), any(), eq("Empty ClientId TPP"));
        verify(keycloakClientService, never()).createKeycloakClient(eq(""), any(), any(), any());
    }

    /**
     * Input DTO is NOT mutated: the mapper creates a new object; the original stays unchanged.
     */
    @Test
    void createTppAndKeycloakClient_DoesNotMutateInputDto() {
        String entityId = "12345678901";
        TppDTOV1 original = new TppDTOV1();
        original.setBusinessName("Test TPP");

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId("tpp-id")
                .entityId(entityId)
                .businessName("Test TPP")
                .build();

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(connectorResponse));
        when(keycloakClientService.createKeycloakClient(anyString(), any(), any(), any())).thenReturn(Mono.just("tpp-id"));

        tppService.createTppAndKeycloakClient(entityId, original, false).block();

        assertThat(original.getMessageUrl()).as("Original DTO must not be mutated").isNull();
        assertThat(original.getAuthenticationUrl()).as("Original DTO must not be mutated").isNull();

    }

    /**
     * Connector failure: if TPP persistence fails, Keycloak must never be called.
     */
    @Test
    void createTppAndKeycloakClient_ErrorOnConnector_KeycloakNeverCalled() {
        String entityId = "12345678901";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Fail TPP");

        when(tppConnector.saveTpp(any(TppCreateRequest.class)))
                .thenReturn(Mono.error(new RuntimeException("Database error")));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .expectError(RuntimeException.class)
                .verify();

        verify(keycloakClientService, never()).createKeycloakClient(anyString(), any(), any(), any());
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * Keycloak failure after DB save: compensation kicks in (deleteTpp is called with tppId),
     * then the original Keycloak exception is propagated.
     * Note: compensation always uses tppId (DB identifier), regardless of the Keycloak clientId.
     */
    @Test
    void createTppAndKeycloakClient_ErrorOnKeycloak_CompensationTriggered() {
        String entityId   = "12345678901";
        String savedTppId = "tpp-123";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("KC Fail TPP");

        RuntimeException kcException = new RuntimeException("Keycloak unavailable");

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(savedTppId).entityId(entityId).build()));
        // Keycloak is called with entityId (default, no clientId in response)
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq("KC Fail TPP")))
                .thenReturn(Mono.error(kcException));
        when(tppConnector.deleteTpp(savedTppId)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .expectError(RuntimeException.class)
                .verify();

        verify(tppConnector, times(1)).saveTpp(any(TppCreateRequest.class));
        verify(keycloakClientService, times(1)).createKeycloakClient(eq(entityId), eq(entityId), any(), eq("KC Fail TPP"));
        // Compensation must use tppId (DB record identifier), not the Keycloak clientId
        verify(tppConnector, times(1)).deleteTpp(savedTppId);
    }

    /**
     * Double failure: Keycloak fails AND the compensating delete also fails.
     * The original Keycloak exception must still be propagated (not the delete exception).
     */
    @Test
    void createTppAndKeycloakClient_ErrorOnKeycloak_CompensationAlsoFails_OriginalErrorPropagated() {
        String entityId   = "12345678901";
        String savedTppId = "tpp-456";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Double Fail TPP");

        RuntimeException kcException = new RuntimeException("Keycloak unavailable");

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(savedTppId).entityId(entityId).build()));
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq("Double Fail TPP")))
                .thenReturn(Mono.error(kcException));
        when(tppConnector.deleteTpp(savedTppId))
                .thenReturn(Mono.error(new RuntimeException("DB also down")));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, false))
                .expectErrorMatches(ex -> ex.getMessage().equals("Keycloak unavailable"))
                .verify();

        verify(tppConnector, times(1)).deleteTpp(savedTppId);
    }

    /**
     * internal=true: la TPP viene salvata su emd-tpp e il client Keycloak NON viene creato.
     * La risposta è la stessa del flusso standard.
     */
    @Test
    void createTppAndKeycloakClient_Internal_SkipsKeycloakClientCreation() {
        String entityId   = "12345678901";
        String savedTppId = "INTERNAL_ID_003";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Internal TPP");

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(savedTppId)
                .entityId(entityId)
                .businessName("Internal TPP")
                .authenticationType(it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.AuthenticationType.OAUTH2)
                .build();

        when(tppConnector.saveTpp(any(TppCreateRequest.class))).thenReturn(Mono.just(connectorResponse));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, true))
                .assertNext(response -> {
                    assertThat(response.getTppId()).isEqualTo(savedTppId);
                    assertThat(response.getBusinessName()).isEqualTo("Internal TPP");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).saveTpp(any(TppCreateRequest.class));
        verifyNoInteractions(keycloakClientService);
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * internal=true con errore del connector: l'errore si propaga, nessuna chiamata a Keycloak
     * e nessuna compensazione.
     */
    @Test
    void createTppAndKeycloakClient_Internal_ErrorOnConnector_PropagatesWithoutKeycloak() {
        String entityId = "12345678901";
        TppDTOV1 dto = new TppDTOV1();
        dto.setBusinessName("Internal Fail TPP");

        when(tppConnector.saveTpp(any(TppCreateRequest.class)))
                .thenReturn(Mono.error(new RuntimeException("Database error")));

        StepVerifier.create(tppService.createTppAndKeycloakClient(entityId, dto, true))
                .expectErrorMatches(ex -> ex.getMessage().equals("Database error"))
                .verify();

        verifyNoInteractions(keycloakClientService);
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    // ── getTppByEntityId ───────────────────────────────────────────────────────

    /**
     * Happy path (detailed=false): il connector restituisce il payload completo della TPP e il service
     * lo mappa nel {@link TppResponseDTOV1} con solo i campi base (entityId e state esclusi).
     */
    @Test
    void getTppByEntityId_DetailedFalse_MapsOnlyBaseFields() {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .entityId(entityId)
                .businessName("My TPP Srl")
                .authenticationType(it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.AuthenticationType.OAUTH2)
                .state(true)
                .isPaymentEnabled(false)
                .pspDenomination("My TPP Srl")
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(connectorResponse));

        StepVerifier.create(tppService.getTppByEntityId(entityId, false))
                .assertNext(dto -> {
                    assertThat(dto.getTppId()).isEqualTo(tppId);
                    assertThat(dto.getBusinessName()).isEqualTo("My TPP Srl");
                    assertThat(dto.getAuthenticationType()).isEqualTo(AuthenticationTypeV1.OAUTH2);
                    // detailed-only fields must NOT be populated
                    assertThat(dto.getEntityId()).isNull();
                    assertThat(dto.getState()).isNull();
                    assertThat(dto.getCreationDate()).isNull();
                    assertThat(dto.getLastUpdateDate()).isNull();
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * Happy path (detailed=true): il connector restituisce il payload completo e il service
     * lo mappa nel {@link TppResponseDTOV1} con TUTTI i campi (inclusi quelli server-managed).
     * @throws Exception
     */
    @Test
    void getTppByEntityId_DetailedTrue_MapsAllFields() throws Exception {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";
        OffsetDateTime now = OffsetDateTime.of(2026, 8, 7, 10, 0, 0, 0, ZoneOffset.ofHours(2));

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .entityId(entityId)
                .businessName("My TPP Srl")
                .authenticationType(it.gov.pagopa.emd.ar.backoffice.connector.tpp.dto.AuthenticationType.OAUTH2)
                .state(true)
                .isPaymentEnabled(true)
                .pspDenomination("My TPP Srl")
                .creationDate(now)
                .lastUpdateDate(now)
                .messageTemplate("template-xyz")
                .whitelistRecipient(java.util.List.of("user@example.com"))
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(connectorResponse));
        // detailed=true con un messageTemplate presente ⇒ il service renderizza il template
        when(templateRendererService.render("template-xyz")).thenReturn("Rendered template");

        StepVerifier.create(tppService.getTppByEntityId(entityId, true))
                .assertNext(dto -> {
                    assertThat(dto.getTppId()).isEqualTo(tppId);
                    assertThat(dto.getBusinessName()).isEqualTo("My TPP Srl");
                    // detailed-only fields MUST be populated
                    assertThat(dto.getEntityId()).isEqualTo(entityId);
                    assertThat(dto.getState()).isTrue();
                    assertThat(dto.getIsPaymentEnabled()).isTrue();
                    assertThat(dto.getCreationDate()).isEqualTo(now);
                    assertThat(dto.getLastUpdateDate()).isEqualTo(now);
                    assertThat(dto.getMessageTemplate()).isEqualTo("template-xyz");
                    assertThat(dto.getMessageTemplateRendered()).isEqualTo("Rendered template");
                    assertThat(dto.getWhitelistRecipient()).containsExactly("user@example.com");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * detailed=true ma senza messageTemplate: il rendering NON viene invocato e il campo
     * {@code messageTemplateRendered} resta null.
     */
    @Test
    void getTppByEntityId_DetailedTrue_NoTemplate_DoesNotRender() throws Exception {
        String entityId = "12345678901";
        String tppId    = "tpp-no-template";

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .entityId(entityId)
                .businessName("My TPP Srl")
                .messageTemplate(null)
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(connectorResponse));

        StepVerifier.create(tppService.getTppByEntityId(entityId, true))
                .assertNext(dto -> {
                    assertThat(dto.getMessageTemplate()).isNull();
                    assertThat(dto.getMessageTemplateRendered()).isNull();
                })
                .verifyComplete();

        verify(templateRendererService, never()).render(anyString());
    }

    /**
     * detailed=true con un messageTemplate malformato: il rendering fallisce ma l'errore
     * viene assorbito — la risposta è comunque emessa con {@code messageTemplateRendered} null.
     */
    @Test
    void getTppByEntityId_DetailedTrue_RenderFails_ReturnsDtoWithoutRenderedField() throws Exception {
        String entityId = "12345678901";
        String tppId    = "tpp-bad-template";

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .entityId(entityId)
                .businessName("My TPP Srl")
                .messageTemplate("${broken")
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(connectorResponse));
        when(templateRendererService.render("${broken"))
                .thenThrow(new RuntimeException("parse error"));

        StepVerifier.create(tppService.getTppByEntityId(entityId, true))
                .assertNext(dto -> {
                    assertThat(dto.getMessageTemplate()).isEqualTo("${broken");
                    assertThat(dto.getMessageTemplateRendered()).isNull();
                })
                .verifyComplete();

        verify(templateRendererService, times(1)).render("${broken");
    }

    /**
     * detailed=false: il rendering non viene mai invocato, anche se un template è presente upstream.
     */
    @Test
    void getTppByEntityId_DetailedFalse_NeverRenders() throws Exception {
        String entityId = "12345678901";

        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId("tpp-x")
                .entityId(entityId)
                .businessName("My TPP Srl")
                .messageTemplate("template-xyz")
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(connectorResponse));

        StepVerifier.create(tppService.getTppByEntityId(entityId, false))
                .assertNext(dto -> {
                    assertThat(dto.getMessageTemplateRendered()).isNull();
                })
                .verifyComplete();

        verify(templateRendererService, never()).render(anyString());
    }

    /**
     * TPP non trovata: il connector emette {@link ResourceNotFoundException}
     * che si propaga invariata verso il chiamante (indipendente da detailed).
     */
    @Test
    void getTppByEntityId_NotFound_PropagatesResourceNotFoundException() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.getTppByEntityId(entityId, false))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
    }

    /**
     * Errore generico sul connector (es. 502): viene propagato come
     * {@link ExternalServiceException}.
     */
    @Test
    void getTppByEntityId_ConnectorFails_PropagatesExternalServiceException() {
        String entityId = "12345678901";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "getTppByEntityId", "upstream error")));

        StepVerifier.create(tppService.getTppByEntityId(entityId, false))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("TPP_SERVICE"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
    }

    // ── deleteTppAndKeycloakClient ─────────────────────────────────────────────

    /**
     * Happy path, TPP senza clientId legacy: Keycloak viene cancellato con entityId (default),
     * poi il connector elimina il record usando il tppId.
     */
    @Test
    void deleteTppAndKeycloakClient_Success_UsesEntityIdAsDefaultKeycloakClientId() {
        String entityId = "12345678901";
        String tppId    = "tpp-to-delete";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.deleteKeycloakClient(entityId)).thenReturn(Mono.empty());
        when(tppConnector.deleteTpp(tppId)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.deleteTppAndKeycloakClient(entityId))
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).deleteKeycloakClient(entityId);
        verify(keycloakClientService, never()).deleteKeycloakClient(tppId);
        verify(tppConnector, times(1)).deleteTpp(tppId);
    }

    /**
     * Legacy TPP: se clientId è presente, Keycloak viene cancellato con quello,
     * il connector elimina il record usando il tppId (invariato).
     */
    @Test
    void deleteTppAndKeycloakClient_WithLegacyClientId_UsesClientIdForKeycloak() {
        String entityId       = "12345678901";
        String tppId          = "tpp-legacy-delete";
        String legacyClientId = "random-legacy-uuid-delete";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder()
                        .tppId(tppId)
                        .entityId(entityId)
                        .clientId(legacyClientId)
                        .build()));
        when(keycloakClientService.deleteKeycloakClient(legacyClientId)).thenReturn(Mono.empty());
        when(tppConnector.deleteTpp(tppId)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.deleteTppAndKeycloakClient(entityId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).deleteKeycloakClient(legacyClientId);
        verify(keycloakClientService, never()).deleteKeycloakClient(entityId);
        verify(keycloakClientService, never()).deleteKeycloakClient(tppId);
        verify(tppConnector, times(1)).deleteTpp(tppId);
    }

    /**
     * TPP non trovata: il connector emette ResourceNotFoundException.
     * Né Keycloak né deleteTpp devono essere chiamati.
     */
    @Test
    void deleteTppAndKeycloakClient_TppNotFound_ErrorPropagated_NothingElseCalled() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.deleteTppAndKeycloakClient(entityId))
                .expectError(ResourceNotFoundException.class)
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * Il connector risolve il tppId ma la cancellazione Keycloak fallisce.
     * L'errore si propaga e il connector deleteTpp NON viene chiamato.
     */
    @Test
    void deleteTppAndKeycloakClient_KeycloakFails_ErrorPropagated_ConnectorNotCalled() {
        String entityId = "12345678901";
        String tppId    = "tpp-kc-fail";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.deleteKeycloakClient(entityId))
                .thenReturn(Mono.error(new RuntimeException("Keycloak delete failed")));

        StepVerifier.create(tppService.deleteTppAndKeycloakClient(entityId))
                .expectError(RuntimeException.class)
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).deleteKeycloakClient(entityId);
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * Keycloak ha successo ma il connector deleteTpp fallisce: l'errore si propaga.
     */
    @Test
    void deleteTppAndKeycloakClient_ConnectorFails_ErrorPropagated() {
        String entityId = "12345678901";
        String tppId    = "tpp-connector-fail";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.deleteKeycloakClient(entityId)).thenReturn(Mono.empty());
        when(tppConnector.deleteTpp(tppId))
                .thenReturn(Mono.error(new RuntimeException("TPP service unavailable")));

        StepVerifier.create(tppService.deleteTppAndKeycloakClient(entityId))
                .expectErrorMatches(ex -> ex.getMessage().equals("TPP service unavailable"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).deleteKeycloakClient(entityId);
        verify(tppConnector, times(1)).deleteTpp(tppId);
    }

    // ── createTppKeycloakClient ────────────────────────────────────────────────

    /**
     * Happy path, TPP senza clientId legacy: il client Keycloak viene creato con entityId
     * come clientId e con il businessName della TPP. Il record TPP non viene toccato.
     */
    @Test
    void createTppKeycloakClient_Success_UsesEntityIdAsDefaultKeycloakClientId() {
        String entityId     = "12345678901";
        String tppId        = "tpp-kc-create";
        String businessName = "Test TPP";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).businessName(businessName).build()));
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq(businessName)))
                .thenReturn(Mono.just(entityId));

        StepVerifier.create(tppService.createTppKeycloakClient(entityId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).createKeycloakClient(eq(entityId), eq(entityId), any(), eq(businessName));
        verify(tppConnector, never()).deleteTpp(anyString());
        verify(tppConnector, never()).saveTpp(any());
    }

    /**
     * Legacy TPP: se clientId è presente, il client Keycloak viene creato con quello;
     * il claim entityId resta l'entityId della TPP.
     */
    @Test
    void createTppKeycloakClient_WithLegacyClientId_UsesClientIdForKeycloak() {
        String entityId       = "12345678901";
        String legacyClientId = "random-legacy-uuid-create";
        String businessName   = "Legacy TPP";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder()
                        .tppId("tpp-legacy-create")
                        .entityId(entityId)
                        .clientId(legacyClientId)
                        .businessName(businessName)
                        .build()));
        when(keycloakClientService.createKeycloakClient(eq(legacyClientId), eq(entityId), any(), eq(businessName)))
                .thenReturn(Mono.just(legacyClientId));

        StepVerifier.create(tppService.createTppKeycloakClient(entityId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).createKeycloakClient(eq(legacyClientId), eq(entityId), any(), eq(businessName));
        verify(keycloakClientService, never()).createKeycloakClient(eq(entityId), anyString(), anyString(), any());
    }

    /**
     * TPP non trovata: ResourceNotFoundException si propaga e Keycloak non viene chiamato.
     */
    @Test
    void createTppKeycloakClient_TppNotFound_ErrorPropagated_KeycloakNeverCalled() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.createTppKeycloakClient(entityId))
                .expectError(ResourceNotFoundException.class)
                .verify();

        verify(keycloakClientService, never()).createKeycloakClient(anyString(), anyString(), anyString(), any());
    }

    /**
     * Keycloak fallisce: l'errore si propaga e la TPP esistente NON viene cancellata
     * (nessuna compensazione su emd-tpp, a differenza del salvataggio).
     */
    @Test
    void createTppKeycloakClient_KeycloakFails_ErrorPropagated_TppNotDeleted() {
        String entityId     = "12345678901";
        String businessName = "Test TPP";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId("tpp-kc-fail").entityId(entityId).businessName(businessName).build()));
        when(keycloakClientService.createKeycloakClient(eq(entityId), eq(entityId), any(), eq(businessName)))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "createClient", "timeout")));

        StepVerifier.create(tppService.createTppKeycloakClient(entityId))
                .expectError(ExternalServiceException.class)
                .verify();

        verify(tppConnector, never()).deleteTpp(anyString());
    }

    // ── deleteTppKeycloakClient ────────────────────────────────────────────────

    /**
     * Happy path, TPP senza clientId legacy: il client Keycloak viene cancellato con entityId
     * e il record TPP non viene cancellato.
     */
    @Test
    void deleteTppKeycloakClient_Success_UsesEntityIdAsDefaultKeycloakClientId() {
        String entityId = "12345678901";
        String tppId    = "tpp-kc-delete";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.deleteKeycloakClient(entityId)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.deleteTppKeycloakClient(entityId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).deleteKeycloakClient(entityId);
        verify(keycloakClientService, never()).deleteKeycloakClient(tppId);
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * Legacy TPP: se clientId è presente, il client Keycloak viene cancellato con quello.
     */
    @Test
    void deleteTppKeycloakClient_WithLegacyClientId_UsesClientIdForKeycloak() {
        String entityId       = "12345678901";
        String legacyClientId = "random-legacy-uuid-kc-delete";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder()
                        .tppId("tpp-legacy-kc-delete")
                        .entityId(entityId)
                        .clientId(legacyClientId)
                        .build()));
        when(keycloakClientService.deleteKeycloakClient(legacyClientId)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.deleteTppKeycloakClient(entityId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).deleteKeycloakClient(legacyClientId);
        verify(keycloakClientService, never()).deleteKeycloakClient(entityId);
        verify(tppConnector, never()).deleteTpp(anyString());
    }

    /**
     * TPP non trovata: ResourceNotFoundException si propaga e Keycloak non viene chiamato.
     */
    @Test
    void deleteTppKeycloakClient_TppNotFound_ErrorPropagated_KeycloakNeverCalled() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.deleteTppKeycloakClient(entityId))
                .expectError(ResourceNotFoundException.class)
                .verify();

        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
    }

    /**
     * Keycloak fallisce: l'errore si propaga e il record TPP non viene toccato.
     */
    @Test
    void deleteTppKeycloakClient_KeycloakFails_ErrorPropagated() {
        String entityId = "12345678901";

        when(tppConnector.getTppByEntityId(entityId)).thenReturn(Mono.just(
                TppEntityIdResponse.builder().tppId("tpp-kc-delete-fail").entityId(entityId).build()));
        when(keycloakClientService.deleteKeycloakClient(entityId))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "deleteClient", "timeout")));

        StepVerifier.create(tppService.deleteTppKeycloakClient(entityId))
                .expectError(ExternalServiceException.class)
                .verify();

        verify(tppConnector, never()).deleteTpp(anyString());
    }

    // ── getTppPagopaCredentials ────────────────────────────────────────────────

    /**
     * Happy path, TPP senza clientId legacy: le credenziali Keycloak vengono recuperate
     * usando entityId come clientId (default).
     */
    @Test
    void getTppPagopaCredentials_Success_UsesEntityIdAsDefaultKeycloakClientId() {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";
        String secret   = "xYz123AbC456DeF789GhI012JkL345Mn";
        TppPagopaCredentialsDTOV1 expected = new TppPagopaCredentialsDTOV1(entityId, secret, "client_credentials");

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.getPagopaClientCredentials(entityId))
                .thenReturn(Mono.just(expected));

        StepVerifier.create(tppService.getTppPagopaCredentials(entityId))
                .assertNext(result -> {
                    assertThat(result.getClientId()).isEqualTo(entityId);
                    assertThat(result.getClientSecret()).isEqualTo(secret);
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).getPagopaClientCredentials(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(tppId);
    }

    /**
     * Legacy TPP: se clientId è presente, le credenziali vengono recuperate con quello
     * al posto di entityId.
     */
    @Test
    void getTppPagopaCredentials_WithLegacyClientId_UsesClientIdForKeycloak() {
        String entityId       = "12345678901";
        String tppId          = "tpp-legacy-creds";
        String legacyClientId = "random-legacy-uuid-creds";
        String secret         = "super-secret-123";
        TppPagopaCredentialsDTOV1 expected = new TppPagopaCredentialsDTOV1(legacyClientId, secret, "client_credentials");

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder()
                        .tppId(tppId)
                        .entityId(entityId)
                        .clientId(legacyClientId)
                        .build()));
        when(keycloakClientService.getPagopaClientCredentials(legacyClientId))
                .thenReturn(Mono.just(expected));

        StepVerifier.create(tppService.getTppPagopaCredentials(entityId))
                .assertNext(result -> assertThat(result.getClientId()).isEqualTo(legacyClientId))
                .verifyComplete();

        verify(keycloakClientService, times(1)).getPagopaClientCredentials(legacyClientId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(tppId);
    }

    /**
     * TPP non trovata: il connector emette {@link ResourceNotFoundException}.
     * Keycloak NON deve essere chiamato.
     */
    @Test
    void getTppPagopaCredentials_TppNotFound_PropagatesResourceNotFoundException_KeycloakNeverCalled() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.getTppPagopaCredentials(entityId))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * Il connector risolve il tppId ma il client Keycloak non esiste:
     * {@link ResourceNotFoundException} deve propagarsi.
     */
    @Test
    void getTppPagopaCredentials_KeycloakClientNotFound_PropagatesResourceNotFoundException() {
        String entityId = "12345678901";
        String tppId    = "tpp-orphan";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.getPagopaClientCredentials(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("Keycloak client", entityId)));

        StepVerifier.create(tppService.getTppPagopaCredentials(entityId))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).getPagopaClientCredentials(entityId);
    }

    /**
     * Keycloak non raggiungibile: {@link ExternalServiceException} deve propagarsi.
     */
    @Test
    void getTppPagopaCredentials_KeycloakUnavailable_PropagatesExternalServiceException() {
        String entityId = "12345678901";
        String tppId    = "tpp-kc-down";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.getPagopaClientCredentials(entityId))
                .thenReturn(Mono.error(new ExternalServiceException("KEYCLOAK", "fetchClientSecret", "timeout")));

        StepVerifier.create(tppService.getTppPagopaCredentials(entityId))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("KEYCLOAK"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(keycloakClientService, times(1)).getPagopaClientCredentials(entityId);
    }

    /**
     * Verifica che Keycloak venga chiamato con entityId (default), MAI con tppId.
     */
    @Test
    void getTppPagopaCredentials_AlwaysUsesEntityIdNotTppIdForKeycloak() {
        String entityId = "12345678901";
        String tppId    = "tpp-resolved";
        TppPagopaCredentialsDTOV1 credentials = new TppPagopaCredentialsDTOV1(entityId, "secret", "client_credentials");

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).entityId(entityId).build()));
        when(keycloakClientService.getPagopaClientCredentials(entityId))
                .thenReturn(Mono.just(credentials));

        tppService.getTppPagopaCredentials(entityId).block();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        // Keycloak chiamato con entityId, mai con tppId
        verify(keycloakClientService, times(1)).getPagopaClientCredentials(entityId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(tppId);
    }

    // ── getTppCredentials ──────────────────────────────────────────────────────

    /**
     * Happy path: il connector risolve il tppId dall'entityId, poi recupera il token section
     * dal servizio emd-tpp e lo mappa in {@link TokenSectionDTOV1} correttamente.
     * Keycloak non è coinvolto in questo flusso.
     */
    @Test
    void getTppCredentials_Success_ResolvesEntityIdThenFetchesTokenSection() {
        String entityId    = "12345678901";
        String tppId       = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";
        TokenSection tokenSection = new TokenSection(
                "application/json",
                Map.of("scope", "openid"),
                Map.of("client_secret", "s3cr3t"));

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.getTppToken(tppId))
                .thenReturn(Mono.just(tokenSection));

        StepVerifier.create(tppService.getTppCredentials(entityId))
                .assertNext(dto -> {
                    assertThat(dto.getContentType()).isEqualTo("application/json");
                    assertThat(dto.getPathAdditionalProperties()).containsEntry("scope", "openid");
                    assertThat(dto.getBodyAdditionalProperties()).containsEntry("client_secret", "s3cr3t");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).getTppToken(tppId);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * TPP non trovata: il connector emette {@link ResourceNotFoundException}.
     * {@code getTppToken} NON deve essere chiamato.
     */
    @Test
    void getTppCredentials_TppNotFound_PropagatesResourceNotFoundException_TokenNeverFetched() {
        String entityId = "99999999999";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.getTppCredentials(entityId))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, never()).getTppToken(anyString());
    }

    /**
     * Il connector risolve il tppId ma {@code getTppToken} emette un errore:
     * l'errore deve propagarsi correttamente.
     */
    @Test
    void getTppCredentials_GetTokenFails_PropagatesExternalServiceException() {
        String entityId = "12345678901";
        String tppId    = "tpp-token-fail";

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.getTppToken(tppId))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "getTppToken", "upstream error")));

        StepVerifier.create(tppService.getTppCredentials(entityId))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("TPP_SERVICE"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).getTppToken(tppId);
    }

    /**
     * Keycloak NON deve essere mai chiamato nel flusso {@code getTppCredentials}
     * (le credenziali vengono lette da emd-tpp, non da Keycloak).
     */
    @Test
    void getTppCredentials_NeverInteractsWithKeycloak() {
        String entityId = "12345678901";
        String tppId    = "tpp-no-kc";
        TokenSection tokenSection = new TokenSection("application/json", null, null);

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.getTppToken(tppId))
                .thenReturn(Mono.just(tokenSection));

        tppService.getTppCredentials(entityId).block();

        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
        verify(keycloakClientService, never()).createKeycloakClient(anyString(), any(), any(), any());
        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
    }

    // ── updateTppCredentials ───────────────────────────────────────────────────

    /**
     * Happy path: il connector risolve il tppId dall'entityId, poi invia l'aggiornamento
     * al servizio emd-tpp e restituisce il {@link TokenSectionDTOV1} con i campi aggiornati.
     * Keycloak non viene mai coinvolto.
     */
    @Test
    void updateTppCredentials_Success_ResolvesEntityIdThenUpdatesAndReturnsDto() {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";
        TokenSectionDTOV1 dto = new TokenSectionDTOV1(
                "application/json",
                Map.of("scope", "openid"),
                Map.of("client_secret", "nuovo-secret"));
        TokenSection updatedSection = new TokenSection(
                "application/json",
                Map.of("scope", "openid"),
                Map.of("client_secret", "nuovo-secret"));

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.updateTppToken(eq(tppId), any(TokenSection.class)))
                .thenReturn(Mono.just(updatedSection));

        StepVerifier.create(tppService.updateTppCredentials(entityId, dto))
                .assertNext(result -> {
                    assertThat(result.getContentType()).isEqualTo("application/json");
                    assertThat(result.getPathAdditionalProperties()).containsEntry("scope", "openid");
                    assertThat(result.getBodyAdditionalProperties()).containsEntry("client_secret", "nuovo-secret");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).updateTppToken(eq(tppId), any(TokenSection.class));
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * TPP non trovata: il connector emette {@link ResourceNotFoundException}.
     * {@code updateTppToken} NON deve essere chiamato.
     */
    @Test
    void updateTppCredentials_TppNotFound_PropagatesResourceNotFoundException_UpdateNeverCalled() {
        String entityId = "99999999999";
        TokenSectionDTOV1 dto = new TokenSectionDTOV1("application/json", null, null);

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.updateTppCredentials(entityId, dto))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, never()).updateTppToken(anyString(), any());
    }

    /**
     * emd-tpp non raggiungibile durante l'update: {@link ExternalServiceException} propagata.
     */
    @Test
    void updateTppCredentials_UpdateFails_PropagatesExternalServiceException() {
        String entityId = "12345678901";
        String tppId    = "tpp-update-fail";
        TokenSectionDTOV1 dto = new TokenSectionDTOV1("application/json", null, null);

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.updateTppToken(eq(tppId), any(TokenSection.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "updateTppToken", "upstream error")));

        StepVerifier.create(tppService.updateTppCredentials(entityId, dto))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("TPP_SERVICE"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).updateTppToken(eq(tppId), any(TokenSection.class));
    }

    /**
     * Verifica che i campi del DTO vengano mappati correttamente nel {@link TokenSection}
     * passato al connector: contentType, pathAdditionalProperties e bodyAdditionalProperties.
     */
    @Test
    void updateTppCredentials_MapsAllDtoFieldsToConnectorTokenSection() {
        String entityId = "12345678901";
        String tppId    = "tpp-mapping-check";
        Map<String, String> path = Map.of("tenantId", "123456");
        Map<String, String> body = Map.of("client_id", "new-id", "client_secret", "new-secret");
        TokenSectionDTOV1 dto = new TokenSectionDTOV1("application/x-www-form-urlencoded", path, body);

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.updateTppToken(eq(tppId), any(TokenSection.class)))
                .thenAnswer(inv -> {
                    TokenSection sent = inv.getArgument(1);
                    assertThat(sent.getContentType()).isEqualTo("application/x-www-form-urlencoded");
                    assertThat(sent.getPathAdditionalProperties()).containsEntry("tenantId", "123456");
                    assertThat(sent.getBodyAdditionalProperties()).containsEntry("client_id", "new-id");
                    assertThat(sent.getBodyAdditionalProperties()).containsEntry("client_secret", "new-secret");
                    return Mono.just(sent);
                });

        StepVerifier.create(tppService.updateTppCredentials(entityId, dto))
                .assertNext(result -> assertThat(result.getContentType()).isEqualTo("application/x-www-form-urlencoded"))
                .verifyComplete();
    }

    // ── patchTpp ───────────────────────────────────────────────────────────────

    /**
     * Happy path: il connector risolve il tppId dall'entityId, poi invia il PATCH
     * a emd-tpp e restituisce la TPP completa aggiornata mappata in {@link TppResponseDTOV1}.
     * Keycloak non viene mai coinvolto.
     */
    @Test
    void patchTpp_Success_ResolvesEntityIdThenPatchesAndReturnsFullDto() {
        String entityId = "12345678901";
        String tppId    = "47fc5f3c-78e6-43c7-8d0f-8627fb1e9eff-1773761623176";

        TppPatchDTOV1 patchDTO = TppPatchDTOV1.builder()
                .messageUrl("https://api.acme.com/v2/messages")
                .businessName("Acme TPP S.p.A.")
                .build();

        TppEntityIdResponse updatedConnectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .entityId(entityId)
                .businessName("Acme TPP S.p.A.")
                .messageUrl("https://api.acme.com/v2/messages")
                .state(true)
                .isPaymentEnabled(false)
                .build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.patchTpp(eq(tppId), any(TppPatchRequest.class)))
                .thenReturn(Mono.just(updatedConnectorResponse));

        StepVerifier.create(tppService.patchTpp(entityId, patchDTO))
                .assertNext(dto -> {
                    assertThat(dto.getTppId()).isEqualTo(tppId);
                    assertThat(dto.getBusinessName()).isEqualTo("Acme TPP S.p.A.");
                    assertThat(dto.getMessageUrl()).isEqualTo("https://api.acme.com/v2/messages");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).patchTpp(eq(tppId), any(TppPatchRequest.class));
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
    }

    /**
     * Il mapper trasporta correttamente i campi non-null del DTO nel {@link TppPatchRequest}
     * inviato al connector. I campi null devono restare null (semantica PATCH).
     */
    @Test
    void patchTpp_MapsOnlyNonNullFieldsToConnectorRequest() {
        String entityId = "12345678901";
        String tppId    = "tpp-patch-map";

        TppPatchDTOV1 patchDTO = TppPatchDTOV1.builder()
                .businessName("New Name")
                .messageUrl("https://new.url/messages")
                .build();

        TppEntityIdResponse updatedResponse = TppEntityIdResponse.builder()
                .tppId(tppId).entityId(entityId).businessName("New Name").build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.patchTpp(eq(tppId), any(TppPatchRequest.class)))
                .thenAnswer(inv -> {
                    TppPatchRequest req = inv.getArgument(1);
                    assertThat(req.getBusinessName()).isEqualTo("New Name");
                    assertThat(req.getMessageUrl()).isEqualTo("https://new.url/messages");
                    assertThat(req.getAuthenticationType()).isNull();
                    return Mono.just(updatedResponse);
                });

        StepVerifier.create(tppService.patchTpp(entityId, patchDTO))
                .assertNext(dto -> assertThat(dto.getBusinessName()).isEqualTo("New Name"))
                .verifyComplete();
    }

    /**
     * TPP non trovata al momento della risoluzione entityId → tppId:
     * il PATCH a emd-tpp NON deve essere chiamato.
     */
    @Test
    void patchTpp_TppNotFound_PropagatesResourceNotFoundException_PatchNeverCalled() {
        String entityId = "99999999999";
        TppPatchDTOV1 patchDTO = TppPatchDTOV1.builder().businessName("Any").build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", entityId)));

        StepVerifier.create(tppService.patchTpp(entityId, patchDTO))
                .expectErrorMatches(ex -> ex instanceof ResourceNotFoundException
                        && ex.getMessage().contains(entityId))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, never()).patchTpp(anyString(), any());
    }

    /**
     * emd-tpp non raggiungibile durante il PATCH: {@link ExternalServiceException} propagata.
     */
    @Test
    void patchTpp_ConnectorPatchFails_PropagatesExternalServiceException() {
        String entityId = "12345678901";
        String tppId    = "tpp-patch-fail";
        TppPatchDTOV1 patchDTO = TppPatchDTOV1.builder().businessName("Any").build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.patchTpp(eq(tppId), any(TppPatchRequest.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "patchTpp", "upstream error")));

        StepVerifier.create(tppService.patchTpp(entityId, patchDTO))
                .expectErrorMatches(ex -> ex instanceof ExternalServiceException
                        && ex.getMessage().contains("TPP_SERVICE"))
                .verify();

        verify(tppConnector, times(1)).getTppByEntityId(entityId);
        verify(tppConnector, times(1)).patchTpp(eq(tppId), any(TppPatchRequest.class));
    }

    /**
     * Keycloak NON deve essere mai chiamato nel flusso {@code patchTpp}.
     */
    @Test
    void patchTpp_NeverInteractsWithKeycloak() {
        String entityId = "12345678901";
        String tppId    = "tpp-patch-no-kc";
        TppPatchDTOV1 patchDTO = TppPatchDTOV1.builder().businessName("Any").build();
        TppEntityIdResponse updatedResponse = TppEntityIdResponse.builder()
                .tppId(tppId).entityId(entityId).build();

        when(tppConnector.getTppByEntityId(entityId))
                .thenReturn(Mono.just(TppEntityIdResponse.builder().tppId(tppId).build()));
        when(tppConnector.patchTpp(eq(tppId), any(TppPatchRequest.class)))
                .thenReturn(Mono.just(updatedResponse));

        tppService.patchTpp(entityId, patchDTO).block();

        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
        verify(keycloakClientService, never()).createKeycloakClient(anyString(), any(), any(), any());
        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
    }

    // ── updateTppState ────────────────────────────────────────────────────────
    /**
     * Happy path: lo stato della TPP viene aggiornato correttamente.
     * Verifica che il tppId venga iniettato nel DTO prima della chiamata al connettore.
     */
    @Test
    void updateTppState_Success_SetsIdInDtoAndCallsConnector() {
        String tppId = "tpp-123";
        TppUpdateStateDTOV1 requestDto = TppUpdateStateDTOV1.builder().state(true).build();
        TppEntityIdResponse connectorResponse = TppEntityIdResponse.builder()
                .tppId(tppId)
                .state(true)
                .build();

        when(tppConnector.updateTppState(any(TppUpdateStateDTOV1.class)))
                .thenReturn(Mono.just(connectorResponse));

        StepVerifier.create(tppService.updateTppState(tppId, requestDto))
                .assertNext(response -> {
                    assertThat(response.getTppId()).isEqualTo(tppId);
                    assertThat(response.getState()).isTrue();
                    // Verifica che il tppId sia stato settato nel DTO dal service
                    assertThat(requestDto.getTppId()).isEqualTo(tppId);
                })
                .verifyComplete();

        verify(tppConnector, times(1)).updateTppState(requestDto);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
        verify(keycloakClientService, never()).createKeycloakClient(anyString(), any(), any(), any());
        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
    }

    /**
     * Errore sul connettore durante l'aggiornamento dello stato: l'errore si propaga.
     */
    @Test
    void updateTppState_ConnectorFails_PropagatesError() {
        String tppId = "tpp-fail";
        TppUpdateStateDTOV1 requestDto = TppUpdateStateDTOV1.builder().state(false).build();

        when(tppConnector.updateTppState(any(TppUpdateStateDTOV1.class)))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", tppId)));

        StepVerifier.create(tppService.updateTppState(tppId, requestDto))
                .expectError(ResourceNotFoundException.class)
                .verify();

        verify(tppConnector, times(1)).updateTppState(any(TppUpdateStateDTOV1.class));
    }

    // ── updateTppIsPaymentEnabled ─────────────────────────────────────────────
    /**
     * Happy path: l'abilitazione al pagamento viene aggiornata con successo.
     * Restituisce Mono<Void>.
     */
    @Test
    void updateTppIsPaymentEnabled_Success_CallsConnector() {
        String tppId = "tpp-456";
        TppUpdateIsPaymentEnabledDTOV1 requestDto = TppUpdateIsPaymentEnabledDTOV1.builder()
                .isPaymentEnabled(true)
                .build();

        when(tppConnector.updateTppIsPaymentEnabled(eq(tppId), any(TppUpdateIsPaymentEnabledDTOV1.class)))
                .thenReturn(Mono.empty());

        StepVerifier.create(tppService.updateTppIsPaymentEnabled(tppId, requestDto))
                .verifyComplete();

        verify(tppConnector, times(1)).updateTppIsPaymentEnabled(tppId, requestDto);
        verify(keycloakClientService, never()).getPagopaClientCredentials(anyString());
        verify(keycloakClientService, never()).createKeycloakClient(anyString(), any(), any(), any());
        verify(keycloakClientService, never()).deleteKeycloakClient(anyString());
    }

    /**
     * Errore generico (es. 502 dal servizio TPP) durante l'update dell'abilitazione al pagamento.
     */
    @Test
    void updateTppIsPaymentEnabled_ConnectorFails_PropagatesExternalServiceException() {
        String tppId = "tpp-502";
        TppUpdateIsPaymentEnabledDTOV1 requestDto = TppUpdateIsPaymentEnabledDTOV1.builder()
                .isPaymentEnabled(false)
                .build();

        when(tppConnector.updateTppIsPaymentEnabled(eq(tppId), any(TppUpdateIsPaymentEnabledDTOV1.class)))
                .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "updatePayment", "error")));

        StepVerifier.create(tppService.updateTppIsPaymentEnabled(tppId, requestDto))
                .expectError(ExternalServiceException.class)
                .verify();

        verify(tppConnector, times(1)).updateTppIsPaymentEnabled(eq(tppId), any(TppUpdateIsPaymentEnabledDTOV1.class));
    }

    // ── Whitelist Service Tests ────────────────────────────────────────────────

    /**
     * Test inserimento recipient: il service deve delegare correttamente al connector.
     */
    @Test
    void insertRecipientIdOnWhitelist_Success() {
        RecipientIdOnWhitelistDTOV1 dto = new RecipientIdOnWhitelistDTOV1("rec1");
        when(tppConnector.insertRecipientIdOnWhitelist("tpp1", dto)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.insertRecipientIdOnWhitelist("tpp1", dto))
                .verifyComplete();

        verify(tppConnector).insertRecipientIdOnWhitelist("tpp1", dto);
    }

    /**
     * Test inserimento recipient: errore propagato dal connector.
     */
    @Test
    void insertRecipientIdOnWhitelist_Fails_PropagatesError() {
        when(tppConnector.insertRecipientIdOnWhitelist(any(), any()))
                .thenReturn(Mono.error(new ExternalServiceException("TPP", "op", "error")));

        StepVerifier.create(tppService.insertRecipientIdOnWhitelist("tpp1", new RecipientIdOnWhitelistDTOV1("rec1")))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /**
     * Test rimozione recipient: il service deve delegare al connector.
     */
    @Test
    void removeRecipientIdOnWhitelist_Success() {
        when(tppConnector.removeRecipientIdOnWhitelist("tpp1", "rec1")).thenReturn(Mono.empty());

        StepVerifier.create(tppService.removeRecipientIdOnWhitelist("tpp1", "rec1"))
                .verifyComplete();

        verify(tppConnector).removeRecipientIdOnWhitelist("tpp1", "rec1");
    }

    /**
     * Test rimozione recipient: fallimento se il recipient non esiste.
     */
    @Test
    void removeRecipientIdOnWhitelist_NotFound_PropagatesError() {
        when(tppConnector.removeRecipientIdOnWhitelist("tpp1", "rec1"))
                .thenReturn(Mono.error(new it.gov.pagopa.emd.ar.backoffice.domain.exception.RecipientNotFoundException("Not found")));

        StepVerifier.create(tppService.removeRecipientIdOnWhitelist("tpp1", "rec1"))
                .expectError(it.gov.pagopa.emd.ar.backoffice.domain.exception.RecipientNotFoundException.class)
                .verify();
    }

    /**
     * Test aggiornamento whitelist: delegazione al connector.
     */
    @Test
    void updateRecipientIdOnWhitelist_Success() {
        List<String> recipients = List.of("rec1", "rec2");
        when(tppConnector.updateRecipientIdOnWhitelist("tpp1", recipients)).thenReturn(Mono.empty());

        StepVerifier.create(tppService.updateRecipientIdOnWhitelist("tpp1", recipients))
                .verifyComplete();

        verify(tppConnector).updateRecipientIdOnWhitelist("tpp1", recipients);
    }

    /**
     * Test aggiornamento whitelist: fallimento se il TPP non esiste.
     */
    @Test
    void updateRecipientIdOnWhitelist_TppNotFound_PropagatesError() {
        when(tppConnector.updateRecipientIdOnWhitelist(anyString(), any()))
                .thenReturn(Mono.error(new ResourceNotFoundException("TPP", "tpp1")));

        StepVerifier.create(tppService.updateRecipientIdOnWhitelist("tpp1", List.of("rec1")))
                .expectError(ResourceNotFoundException.class)
                .verify();
    }

    // ── testAuthConnection ────────────────────────────────────────────────────
    /**
     * Verifica che il service chiami correttamente il connector con il tppId fornito
     * e restituisca il DTO strutturato.
     */
    @Test
    void testAuthConnection_Success_CallsConnector() {
        String tppId = "tpp-123";

        TppConnectionResponseDTOV1 expectedDto = TppConnectionResponseDTOV1.builder()
                .status("SUCCESS")
                .httpStatus(200)
                .description("Connection test successful")
                .build();

        when(tppConnector.testAuthConnection(tppId)).thenReturn(Mono.just(expectedDto));

        StepVerifier.create(tppService.testAuthConnection(tppId))
                .assertNext(result -> {
                    assertThat(result.getStatus()).isEqualTo("SUCCESS");
                    assertThat(result.getHttpStatus()).isEqualTo(200);
                    assertThat(result.getDescription()).isEqualTo("Connection test successful");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).testAuthConnection(tppId);
    }

    /**
     * Verifica che se il connector restituisce un DTO con status FAILURE (es. gestendo un timeout),
     * il service lo tratti come un risultato valido e lo restituisca al controller.
     */
    @Test
    void testAuthConnection_LogicalFailure_ReturnsFailureDTO() {
        String tppId = "tpp-123";

        TppConnectionResponseDTOV1 failureDto = TppConnectionResponseDTOV1.builder()
                .status("FAILURE")
                .errorType("TIMEOUT")
                .description("Request timed out")
                .build();

        // Il connettore non lancia un errore, ma restituisce un DTO con status FAILURE
        when(tppConnector.testAuthConnection(tppId)).thenReturn(Mono.just(failureDto));

        StepVerifier.create(tppService.testAuthConnection(tppId))
                .assertNext(result -> {
                        assertThat(result.getStatus()).isEqualTo("FAILURE");
                        assertThat(result.getErrorType()).isEqualTo("TIMEOUT");
                })
                .verifyComplete();

        verify(tppConnector, times(1)).testAuthConnection(tppId);
    }

    /**
     * Verifica che se il connector emette un errore NON gestito (es. NullPointerException),
     * il service propaghi correttamente il segnale di errore.
     */
    @Test
    void testAuthConnection_UnexpectedError_PropagatesError() {
        String tppId = "tpp-123";

        when(tppConnector.testAuthConnection(tppId))
                .thenReturn(Mono.error(new RuntimeException("Critical failure")));

        StepVerifier.create(tppService.testAuthConnection(tppId))
                .expectError(RuntimeException.class)
                .verify();

        verify(tppConnector, times(1)).testAuthConnection(tppId);
    }

    // ── validateAndRenderTemplate ─────────────────────────────────────────────

    /**
     * Happy path: la sorgente template fornita viene renderizzata senza lookup della TPP.
     */
    @Test
    void validateAndRenderTemplate_Success_ReturnsRenderedPreview() throws Exception {
        String source = "Benvenuto ${title}";
        when(templateRendererService.render(source)).thenReturn("Benvenuto Titolo di Prova");

        StepVerifier.create(tppService.validateAndRenderTemplate(source))
                .assertNext(dto -> {
                    assertThat(dto.getRawTemplate()).isEqualTo(source);
                    assertThat(dto.getRenderedMessage()).isEqualTo("Benvenuto Titolo di Prova");
                })
                .verifyComplete();

        verify(templateRendererService, times(1)).render(source);
    }

    /**
     * Errore di sintassi FreeMarker ({@link freemarker.core.ParseException}) →
     * il service lo riavvolge in {@link InvalidTemplateException}.
     */
    @Test
    void validateAndRenderTemplate_ParseError_WrapsInInvalidTemplateException() throws Exception {
        String source = "${unclosed";
        when(templateRendererService.render(source))
                .thenThrow(mock(freemarker.core.ParseException.class));

        StepVerifier.create(tppService.validateAndRenderTemplate(source))
                .expectErrorMatches(ex -> ex instanceof InvalidTemplateException
                        && ex.getMessage().contains("sintassi"))
                .verify();

        verify(templateRendererService, times(1)).render(source);
    }

    /**
     * Errore generico durante il rendering → il service lo riavvolge in {@link InvalidTemplateException}.
     */
    @Test
    void validateAndRenderTemplate_GenericError_WrapsInInvalidTemplateException() throws Exception {
        String source = "Ciao ${missingVar}";
        when(templateRendererService.render(source))
                .thenThrow(new RuntimeException("variable not found"));

        StepVerifier.create(tppService.validateAndRenderTemplate(source))
                .expectErrorMatches(ex -> ex instanceof InvalidTemplateException
                        && ex.getMessage().contains("rendering"))
                .verify();

        verify(templateRendererService, times(1)).render(source);
    }

    // ── getTppStatusOnSelfcare ────────────────────────────────────────────────

    @Test
    void getTppStatusOnSelfcare_Success_ReturnsStatus() {
        String entityId = "12345678901";
        when(selfcareConnector.getTppOnSelfcareByEntityId(entityId))
            .thenReturn(Mono.just(new SelfcareStatusDTO("PENDING")));

        StepVerifier.create(tppService.getTppStatusOnSelfcare(entityId))
            .assertNext(response -> assertThat(response.getStatus()).isEqualTo("PENDING"))
            .verifyComplete();

    verify(selfcareConnector, times(1)).getTppOnSelfcareByEntityId(entityId);
   }

    @Test
    void getTppStatusOnSelfcare_NotOnSelfcare_PropagatesTppNotOnSelfcareException() {
        String entityId = "11111111111";
        when(selfcareConnector.getTppOnSelfcareByEntityId(entityId))
            .thenReturn(Mono.error(new TppNotOnSelfcareException(entityId)));

        StepVerifier.create(tppService.getTppStatusOnSelfcare(entityId))
            .expectErrorMatches(ex -> ex instanceof TppNotOnSelfcareException
                && ex.getMessage().contains(entityId))
            .verify();
    }

    @Test
    void getTppStatusOnSelfcare_ConnectorFails_PropagatesExternalServiceException() {
        String entityId = "12345678901";
        when(selfcareConnector.getTppOnSelfcareByEntityId(entityId))
            .thenReturn(Mono.error(new ExternalServiceException("TPP_SERVICE", "getTppOnSelfcare", "upstream error")));

        StepVerifier.create(tppService.getTppStatusOnSelfcare(entityId))
            .expectError(ExternalServiceException.class)
            .verify();
    }
}
