package it.gov.pagopa.emd.ar.backoffice.connector.selfcare.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class SelfcareOnboarding {
  private String productId;
  private String status;
  private String institutionType;
}
