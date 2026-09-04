package com.snowops.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import com.snowops.security.SecurityVersionFilter;
import com.snowops.security.DriverRequestGuardFilter;
import com.snowops.security.MetricsTokenFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import java.util.ArrayList;

@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            CorsConfigurationSource corsConfigurationSource,
                                            SecurityContextRepository securityContextRepository,
                                            SecurityVersionFilter securityVersionFilter,
                                            DriverRequestGuardFilter driverRequestGuardFilter,
                                            MetricsTokenFilter metricsTokenFilter) throws Exception {
        return http
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .ignoringRequestMatchers("/api/auth/login", "/api/driver/**", "/api/integrations/telegram/webhook",
                    "/public/settlements/*/issues"))
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .securityContext(context -> context
                .securityContextRepository(securityContextRepository)
                .requireExplicitSave(true))
            .addFilterBefore(driverRequestGuardFilter, SecurityContextHolderFilter.class)
            .addFilterBefore(metricsTokenFilter, AuthorizationFilter.class)
            .addFilterBefore(securityVersionFilter, AuthorizationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").hasRole("SYSTEM_ADMIN")
                .requestMatchers(
                    "/actuator/health/**",
                    "/actuator/prometheus",
                    "/api/auth/login",
                    "/api/auth/csrf",
                    "/api/driver/**",
                    "/api/integrations/telegram/webhook",
                    "/public/**"
                ).permitAll()
                .anyRequest().authenticated())
            .headers(headers -> headers
                .referrerPolicy(policy -> policy.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; img-src 'self' data: blob:; media-src 'self' blob:; style-src 'self' 'unsafe-inline'; script-src 'self'; connect-src 'self'"))
                .frameOptions(frame -> frame.deny()))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint(restAuthenticationEntryPoint())
                .accessDeniedHandler(restAccessDeniedHandler()))
            .build();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    AuthenticationEntryPoint restAuthenticationEntryPoint() {
        return (request, response, exception) -> {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"urn:snowops:problem:authentication-required\",\"title\":\"Требуется авторизация\",\"status\":401,\"detail\":\"Войдите в SnowOps и повторите операцию.\",\"code\":\"AUTHENTICATION_REQUIRED\"}");
        };
    }

    @Bean
    AccessDeniedHandler restAccessDeniedHandler() {
        return (request, response, exception) -> {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setCharacterEncoding("UTF-8");
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"urn:snowops:problem:access-denied\",\"title\":\"Доступ запрещён\",\"status\":403,\"detail\":\"У вас нет доступа к этой операции SnowOps.\",\"code\":\"ACCESS_DENIED\"}");
        };
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value("${snowops.frontend-origin}") String frontendOrigin) {
        CorsConfiguration config = new CorsConfiguration();
        List<String> allowedOrigins = new ArrayList<>();
        allowedOrigins.add(frontendOrigin);
        if (frontendOrigin.startsWith("http://localhost:") || frontendOrigin.startsWith("http://127.0.0.1:")) {
            allowedOrigins.add("http://localhost:*");
            allowedOrigins.add("http://127.0.0.1:*");
        }
        config.setAllowedOriginPatterns(allowedOrigins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Content-Type", "Accept", "X-Requested-With", "X-XSRF-TOKEN", "X-CSRF-TOKEN", "X-SnowOps-Driver-Request", "Idempotency-Key"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
