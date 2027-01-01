package com.app.identity.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Says no to the wrong role before the request body is read.
 *
 * <p>Method security runs after Spring has already parsed and validated the body, so a role that may not touch an
 * endpoint at all was answered with "400 the data is wrong" whenever it sent a body that did not parse. A refusal is a
 * refusal: the role is checked here, in front of the dispatcher, and the body is never looked at.
 *
 * <p>This is a door in front of the door, not a replacement: the {@code @PreAuthorize} on the endpoint stays the
 * authority, and only the areas that are somebody's alone are listed here.
 */
class EarlyRoleGuard extends OncePerRequestFilter {

    private record Rule(String pattern, Set<String> roles) {}

    private static final AntPathMatcher PATHS = new AntPathMatcher();

    private static final Set<String> ADMIN = Set.of("COMPANY_ADMIN", "SUPER_ADMIN");
    private static final Set<String> ADMIN_OR_FINANCE = Set.of("COMPANY_ADMIN", "SUPER_ADMIN", "FINANCE_ADMIN");
    private static final Set<String> COORDINATION = Set.of("COMPANY_ADMIN", "SUPER_ADMIN", "SERVICE_COORDINATOR");
    /** Office stock bought from a supplier: the coordinator records it, or the supplier says what he delivered. */
    private static final Set<String> SUPPLIES = Set.of("COMPANY_ADMIN", "SUPER_ADMIN", "SERVICE_COORDINATOR", "VENDOR_MANAGER");
    /** Catering also lets the office boy confirm what arrived, so he stays at this door too. */
    private static final Set<String> COORDINATION_OR_RECEIVER = Set.of("COMPANY_ADMIN", "SUPER_ADMIN", "SERVICE_COORDINATOR", "OFFICE_PROVIDER");

    /** Write calls only: a body is what gets parsed before the role is checked, so a read has nothing to leak early. */
    private static final List<Rule> RULES = List.of(
            // Creating a supplier is an administrator's act: the refusal must come before the body is parsed, otherwise an
            // employee with a sloppy body is told his JSON is wrong instead of being told the door is not his.
            new Rule("/api/v1/vendors", ADMIN),
            new Rule("/api/v1/admin/**", ADMIN),
            // The money desk pays the subscription invoices: it is the one who holds the money, so it is let in at this
            // door too, before the broader office-admin rule below shuts it out.
            new Rule("/api/v1/office/admin/subscriptions/invoices/*/pay", ADMIN_OR_FINANCE),
            // A refund is the money desk's work too: the refund service lets finance in, so this door must not shut it out.
            new Rule("/api/v1/office/admin/orders/*/refund", ADMIN_OR_FINANCE),
            new Rule("/api/v1/office/admin/requests/*/refund", ADMIN_OR_FINANCE),
            new Rule("/api/v1/office/admin/**", ADMIN),
            new Rule("/api/v1/employees/**", ADMIN),
            new Rule("/api/v1/reports/**", ADMIN_OR_FINANCE),
            new Rule("/api/v1/dues/**", ADMIN_OR_FINANCE),
            new Rule("/api/v1/settlements/**", ADMIN_OR_FINANCE),
            new Rule("/api/v1/audit/**", ADMIN),
            new Rule("/api/v1/catering/**", COORDINATION_OR_RECEIVER),
            new Rule("/api/v1/supplies/**", SUPPLIES));

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String method = request.getMethod();
        boolean writes = "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method) || "DELETE".equals(method);
        if (!writes) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        for (Rule rule : RULES) {
            if (!PATHS.match(rule.pattern(), path)) continue;
            if (allowed(rule.roles())) {
                chain.doFilter(request, response);
                return;
            }
            refuse(response);
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean allowed(Set<String> roles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) return false;
        for (GrantedAuthority authority : auth.getAuthorities()) {
            String name = authority.getAuthority();
            if (name.startsWith("ROLE_") && roles.contains(name.substring(5))) return true;
        }
        return false;
    }

    private static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/problem+json;charset=UTF-8");
        response.getWriter().write("{\"status\":403,\"title\":\"Forbidden\",\"code\":\"FORBIDDEN\",\"detail\":\"Your role is not allowed to do this\"}");
    }
}
