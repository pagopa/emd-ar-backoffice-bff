package it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto;

import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;


/**
 * DTO representing the response after sending a message.
 *
 * <p>Mirrors {@code SendResponseDTO} of emd-message-core.</p>
 */
@Data
@NoArgsConstructor
@Builder
public class SendResponseDTOV1 {

    /** Outcome of the send operation */
    private String outcome;

    public SendResponseDTOV1(String outcome){
        this.outcome = outcome;
    }
}
