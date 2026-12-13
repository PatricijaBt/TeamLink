package com.fabula.api.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limits unauthenticated authentication endpoints (login, registration, invitations, password reset)
 * per client IP and minute; excess requests get 429 TOO_MANY_REQUESTS.
 */
public class RateLimitFilter extends OncePerRequestFilter {
    private final int perMinute;
    private final Map<String, AtomicInteger> counters = new ConcurrentHashMap<>();
    private volatile long window = currentWindow();

    public RateLimitFilter(int perMinute) {
        this.perMinute = perMinute;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest req) {
        String p = req.getRequestURI();
        return !(p.startsWith("/api/v1/auth/") || p.startsWith("/api/v1/invitations/"))
                || p.equals("/api/v1/auth/session") || p.equals("/api/v1/auth/logout");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long w = currentWindow();
        if (w != window) {
            counters.clear();
            window = w;
        }
        int n = counters.computeIfAbsent(req.getRemoteAddr(), k -> new AtomicInteger()).incrementAndGet();
        if (n > perMinute) {
            res.setHeader("Retry-After", "60");
            JsonErrors.write(res, 429, new ErrorBody("TOO_MANY_REQUESTS", "Too many requests, try again in a minute"));
            return;
        }
        chain.doFilter(req, res);
    }

    private static long currentWindow() {
        return System.currentTimeMillis() / 60_000;
    }
}
