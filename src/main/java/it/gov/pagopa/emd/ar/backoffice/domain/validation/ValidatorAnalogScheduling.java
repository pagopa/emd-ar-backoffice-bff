package it.gov.pagopa.emd.ar.backoffice.domain.validation;

import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.MessageDTOV1;
import it.gov.pagopa.emd.ar.backoffice.api.v1.message.dto.WorkflowTypeV1;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Same validator as emd-message-core {@code ValidatorAnalogScheduling}. */
public class ValidatorAnalogScheduling implements
    ConstraintValidator<ValidAnalogScheduling, MessageDTOV1> {

  @Override
  public boolean isValid(MessageDTOV1 messageDTO, ConstraintValidatorContext context) {

    WorkflowTypeV1 workflowType = messageDTO.getWorkflowType();
    String analogSchedulingDate = messageDTO.getAnalogSchedulingDate();

    if (WorkflowTypeV1.ANALOG == workflowType
        && (analogSchedulingDate == null || analogSchedulingDate.isEmpty())) {

      context.disableDefaultConstraintViolation();
      context.buildConstraintViolationWithTemplate(
              "analogSchedulingDate is required when workflowType is ANALOG")
          .addPropertyNode("analogSchedulingDate")
          .addConstraintViolation();
      return false;
    }

    if (WorkflowTypeV1.DIGITAL == workflowType
        && analogSchedulingDate != null
        && !analogSchedulingDate.isEmpty()) {

      context.disableDefaultConstraintViolation();
      context.buildConstraintViolationWithTemplate(
              "analogSchedulingDate must be null or empty when workflowType is DIGITAL")
          .addPropertyNode("analogSchedulingDate")
          .addConstraintViolation();
      return false;
    }

    return true;
  }
}
