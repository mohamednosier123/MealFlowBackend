package com.app.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * General per-client request limit for /api/. The key is the bearer token (so users behind one office address do not share a limit)
 * or, without one, the client address. Sign-in has its own stricter limiter. Set app.rate-limit.requests-per-minute=0 to switch off.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class ApiRateLimitFilter extends OncePerRequestFilter {

    private final FixedWindowLimiter limiter;

    ApiRateLimitFilter(@Value("${app.rate-limit.requests-per-minute:600}") int perMinute) {
        this.limiter = new FixedWindowLimiter(perMinute, System::currentTimeMillis);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.startsWith("/api/v1/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        String auth = request.getHeader("Authorization");
        String key = auth != null && auth.startsWith("Bearer ") ? "t:" + Integer.toHexString(auth.hashCode()) + ":" + auth.length() : "ip:" + request.getRemoteAddr();
        int wait = limiter.tryAcquire(key);
        if (wait > 0) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(wait));
            response.setContentType("application/json");
            response.getWriter().write("{\"code\":\"RATE_LIMITED\",\"message\":\"Too many requests, try again in " + wait + " seconds\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
