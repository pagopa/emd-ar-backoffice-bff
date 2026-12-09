package it.gov.pagopa.emd.ar.backoffice.domain.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Same constraint as emd-message-core {@code NotBlankUnicode}. */
@Constraint(validatedBy = NotBlankUnicodeValidator.class)
@Target( { ElementType.FIELD })
@Retention(RetentionPolicy.RUNTIME)
public @interface NotBlankUnicode {
    String message() default "field is required";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
