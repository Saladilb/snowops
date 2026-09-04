package com.snowops.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Driver endpoints use an HttpOnly cookie but intentionally do not participate in the admin CSRF repository.
 * Requiring a non-simple custom header forces a browser cross-origin request through CORS preflight and blocks
 * classic form/image CSRF even when a deployment has a same-site sibling application.
 */
@Component
public class DriverRequestGuardFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-SnowOps-Driver-Request";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getServletPath().startsWith("/api/driver/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        boolean safeMethod = SAFE_METHODS.contains(request.getMethod().toUpperCase(java.util.Locale.ROOT));
        if (!safeMethod && !"1".equals(request.getHeader(HEADER))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/problem+json");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Pragma", "no-cache");
            response.getWriter().write("{\"type\":\"urn:snowops:problem:driver-request-guard\",\"title\":\"Запрос отклонён\",\"status\":403,\"detail\":\"Водительский запрос не прошёл защиту от подделки. Обновите страницу SnowOps.\",\"code\":\"DRIVER_REQUEST_GUARD_REQUIRED\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
