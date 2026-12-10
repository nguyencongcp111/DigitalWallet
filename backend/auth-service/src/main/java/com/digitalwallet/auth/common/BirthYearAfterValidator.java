package com.digitalwallet.auth.common;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.time.LocalDate;

public class BirthYearAfterValidator implements ConstraintValidator<BirthYearAfter, LocalDate> {
    private int minYear;

    @Override
    public void initialize(BirthYearAfter constraintAnnotation) {
        this.minYear = constraintAnnotation.minYear();
    }

    @Override
    public boolean isValid(LocalDate value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return !value.isBefore(LocalDate.of(minYear, 1, 1));
    }
}
