package com.fabula.api.common;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Writes an {@link ErrorBody} from servlet filters, where the exception handler does not apply. */
public final class JsonErrors {
    private JsonErrors() {}

    public static void write(HttpServletResponse res, int status, ErrorBody body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json");
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write("{\"code\":\"" + escape(body.code()) + "\",\"message\":\"" + escape(body.message()) + "\"}");
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
