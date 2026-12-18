package it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SelfcareInstitutionsResponse {

    private List<SelfcareInstitution> institutions;

}
