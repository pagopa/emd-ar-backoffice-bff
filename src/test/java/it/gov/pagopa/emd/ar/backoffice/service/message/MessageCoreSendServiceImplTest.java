package it.gov.pagopa.emd.ar.backoffice.service.message;

import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.SendResponseDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.WorkflowTypeV1;
import it.gov.pagopa.emd.ar.backoffice.connector.message.MessageCoreConnector;
import it.gov.pagopa.emd.ar.backoffice.connector.tpp.TppConnector;
import it.gov.pagopa.emd.ar.backoffice.domain.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests per il metodo {@code sendMessage} di {@link MessageCoreServiceImpl}.
 *
 * <p>Scenari coperti:
 * <ol>
 *   <li>Outcome OK → risposta propagata, DTO inoltrato invariato al connector</li>
 *   <li>Outcome NO_CHANNELS_ENABLED → risposta propagata</li>
 *   <li>Errore upstream → eccezione propagata</li>
 *   <li>messageId con a capo (log injection) → DTO inoltrato invariato</li>
 * </ol>
 * </p>
 */
@ExtendWith(MockitoExtension.class)
class MessageCoreSendServiceImplTest {

    @Mock
    private MessageCoreConnector messageConnector;

    @Mock
    private TppConnector tppConnector;

    private MessageCoreServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new MessageCoreServiceImpl(messageConnector, tppConnector);
    }

    private static MessageDTOV1 message(String messageId) {
        return MessageDTOV1.builder()
                .messageId(messageId)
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

    @Test
    void sendMessage_OutcomeOk_DelegatesToConnector() {
        MessageDTOV1 dto = message("MSG-123");
        when(messageConnector.sendMessage(dto)).thenReturn(Mono.just(new SendResponseDTOV1("OK")));

        StepVerifier.create(service.sendMessage(dto))
                .expectNextMatches(r -> "OK".equals(r.getOutcome()))
                .verifyComplete();

        verify(messageConnector).sendMessage(dto);
        verifyNoInteractions(tppConnector);
    }

    @Test
    void sendMessage_OutcomeNoChannelsEnabled_PropagatesResponse() {
        MessageDTOV1 dto = message("MSG-123");
        when(messageConnector.sendMessage(dto))
                .thenReturn(Mono.just(new SendResponseDTOV1("NO_CHANNELS_ENABLED")));

        StepVerifier.create(service.sendMessage(dto))
                .expectNextMatches(r -> "NO_CHANNELS_ENABLED".equals(r.getOutcome()))
                .verifyComplete();
    }

    @Test
    void sendMessage_UpstreamError_PropagatesException() {
        MessageDTOV1 dto = message("MSG-123");
        when(messageConnector.sendMessage(dto))
                .thenReturn(Mono.error(new ExternalServiceException("MESSAGE_SERVICE", "sendMessage", "Bad Gateway")));

        StepVerifier.create(service.sendMessage(dto))
                .expectError(ExternalServiceException.class)
                .verify();
    }

    /** La sanitizzazione riguarda solo il log: il DTO inviato a message-core non viene modificato. */
    @Test
    void sendMessage_MessageIdWithLineBreaks_ForwardsDtoUnchanged() {
        MessageDTOV1 dto = message("MSG\n123\r");
        when(messageConnector.sendMessage(dto)).thenReturn(Mono.just(new SendResponseDTOV1("OK")));

        StepVerifier.create(service.sendMessage(dto))
                .expectNextCount(1)
                .verifyComplete();

        verify(messageConnector).sendMessage(org.mockito.ArgumentMatchers.argThat(
                sent -> "MSG\n123\r".equals(sent.getMessageId())));
    }
}
