package com.fabula.api.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** The single error body shape returned by every endpoint (system description 4.5.1). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorBody(String code, String message, List<FieldError> fieldErrors) {
    public ErrorBody(String code, String message) {
        this(code, message, null);
    }
}
