package com.snowops.security;

import com.snowops.data.UserAccessRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
public class SecurityVersionFilter extends OncePerRequestFilter {
    private final UserAccessRepository users;

    public SecurityVersionFilter(UserAccessRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
            || authentication instanceof AnonymousAuthenticationToken) {
            chain.doFilter(request, response);
            return;
        }
        if (!(authentication.getPrincipal() instanceof SnowOpsPrincipal principal)) {
            invalidate(request);
            unauthorized(response);
            return;
        }
        boolean current = users.userAccountByUsername(principal.username())
            .filter(user -> user.isActive() && user.getSecurityVersion() == principal.securityVersion())
            .isPresent();
        if (!current) {
            invalidate(request);
            unauthorized(response);
            return;
        }
        chain.doFilter(request, response);
    }

    private void invalidate(HttpServletRequest request) {
        if (request.getSession(false) != null) request.getSession(false).invalidate();
        SecurityContextHolder.clearContext();
    }

    private void unauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"type\":\"urn:snowops:problem:session-revoked\",\"title\":\"Сессия отозвана\",\"status\":401,\"detail\":\"Права или пароль изменились. Войдите снова.\",\"code\":\"SESSION_REVOKED\"}");
    }
}
