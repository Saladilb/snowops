package com.snowops.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

/**
 * Protects the Prometheus endpoint inside the application boundary. The public
 * nginx denial remains defence in depth, but direct backend exposure no longer
 * makes metrics anonymous.
 */
@Component
public class MetricsTokenFilter extends OncePerRequestFilter {
    private static final String METRICS_PATH = "/actuator/prometheus";
    private static final String BEARER_PREFIX = "Bearer ";

    private final byte[] expectedToken;

    public MetricsTokenFilter(@Value("${snowops.metrics.bearer-token:}") String configuredToken,
                              @Value("${snowops.metrics.token-file:}") String tokenFile) {
        String token = configuredToken == null ? "" : configuredToken.strip();
        if (!token.isEmpty() && tokenFile != null && !tokenFile.isBlank()) {
            throw new IllegalStateException("Configure either snowops.metrics.bearer-token or snowops.metrics.token-file, not both");
        }
        if (token.isEmpty() && tokenFile != null && !tokenFile.isBlank()) {
            Path path = Path.of(tokenFile).toAbsolutePath().normalize();
            try {
                token = Files.readString(path, StandardCharsets.UTF_8).strip();
            } catch (IOException exception) {
                throw new IllegalStateException("Unable to read SnowOps metrics token file: " + path, exception);
            }
        }
        if (!token.isEmpty() && token.length() < 32) {
            throw new IllegalStateException("SnowOps metrics bearer token must contain at least 32 characters");
        }
        expectedToken = token.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !METRICS_PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        if (!configured()) {
            problem(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                "METRICS_AUTH_NOT_CONFIGURED", "Доступ к метрикам не настроен.");
            return;
        }
        String authorization = request.getHeader("Authorization");
        byte[] supplied = authorization != null && authorization.startsWith(BEARER_PREFIX)
            ? authorization.substring(BEARER_PREFIX.length()).getBytes(StandardCharsets.UTF_8)
            : new byte[0];
        if (!MessageDigest.isEqual(expectedToken, supplied)) {
            response.setHeader("WWW-Authenticate", "Bearer realm=\"snowops-metrics\"");
            problem(response, HttpServletResponse.SC_UNAUTHORIZED,
                "METRICS_AUTH_REQUIRED", "Для доступа к метрикам требуется отдельный служебный токен.");
            return;
        }
        chain.doFilter(request, response);
    }

    public boolean configured() {
        return expectedToken.length > 0;
    }

    private void problem(HttpServletResponse response, int status, String code, String detail) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"type\":\"urn:snowops:problem:" + code.toLowerCase().replace('_', '-')
            + "\",\"title\":\"Доступ к метрикам запрещён\",\"status\":" + status
            + ",\"detail\":\"" + detail + "\",\"code\":\"" + code + "\"}");
    }
}
