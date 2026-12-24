package com.app.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * One line per API call: method, path, status, time and client address. No bodies and no query values (they can hold passwords or tokens), so the log is safe to share.
 * Switch off with app.request-log.enabled=false. A server error is logged as a warning so it stands out.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class ApiRequestLogFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger("api");

    private final boolean enabled;

    ApiRequestLogFilter(@Value("${app.request-log.enabled:true}") boolean enabled) { this.enabled = enabled; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !enabled || !path.startsWith("/api/") || path.startsWith("/api/v1/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long ms = (System.nanoTime() - start) / 1_000_000;
            int status = response.getStatus();
            String line = request.getMethod() + " " + request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + names(request.getQueryString())) + " -> " + status + " in " + ms + " ms from " + request.getRemoteAddr();
            if (status >= 500) LOG.warn(line); else LOG.info(line);
        }
    }

    /** Parameter names only, never their values. */
    private static String names(String query) {
        StringBuilder out = new StringBuilder();
        for (String part : query.split("&")) {
            if (out.length() > 0) out.append('&');
            int eq = part.indexOf('=');
            out.append(eq < 0 ? part : part.substring(0, eq + 1) + "...");
        }
        return out.toString();
    }
}
