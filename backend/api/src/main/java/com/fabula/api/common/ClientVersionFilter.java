package com.fabula.api.common;

import com.fabula.api.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Mobile clients send X-Client-Version. If it is below the minimum supported version
 * the server answers 426 Upgrade Required (system description 4.5.2).
 * Requests without the header (the web client) are not affected.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ClientVersionFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Client-Version";
    private final AppProperties props;

    public ClientVersionFilter(AppProperties props) {
        this.props = props;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String version = req.getHeader(HEADER);
        if (version != null && !version.isBlank() && compareVersions(version, props.minClientVersion()) < 0) {
            JsonErrors.write(res, 426, new ErrorBody("CLIENT_UPGRADE_REQUIRED",
                    "Client version is no longer supported, please update the app"));
            return;
        }
        chain.doFilter(req, res);
    }

    /** Compares dotted numeric versions ("1.2.10" > "1.2.9"). */
    public static int compareVersions(String a, String b) {
        String[] pa = a.trim().split("\\.");
        String[] pb = b.trim().split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int x = i < pa.length ? parse(pa[i]) : 0;
            int y = i < pb.length ? parse(pb[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D.*$", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
