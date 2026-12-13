package com.fabula.api.common;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** BR-18: at least 10 characters, including a letter and a digit. */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = StrongPassword.Validator.class)
public @interface StrongPassword {
    String message() default "Password must be at least 10 characters and contain a letter and a digit";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<StrongPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext ctx) {
            return isStrong(value);
        }

        public static boolean isStrong(String p) {
            return p != null && p.length() >= 10 && p.length() <= 200
                    && p.codePoints().anyMatch(Character::isLetter)
                    && p.codePoints().anyMatch(Character::isDigit);
        }
    }
}
