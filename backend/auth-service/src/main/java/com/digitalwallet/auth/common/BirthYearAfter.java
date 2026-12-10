package com.digitalwallet.auth.common;

import jakarta.persistence.Table;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.*;

@Documented
@Constraint(validatedBy = BirthYearAfterValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER })
@Retention(RetentionPolicy.RUNTIME)
public @interface BirthYearAfter {
    int minYear();
    String message() default "Năm sinh phải từ năm {minYear} trở đi";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
