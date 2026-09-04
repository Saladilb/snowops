package com.snowops.web;

import com.snowops.common.ClientAddressResolver;
import com.snowops.common.DomainException;
import com.snowops.common.SecretBucket;
import com.snowops.common.DomainEnums.GpsPointSource;
import com.snowops.service.DriverWebSessionService;
import com.snowops.service.RateLimitService;
import com.snowops.service.TrackingService;
import com.snowops.service.WorkSessionQueryService;
import com.snowops.service.WorkSessionService;
import com.snowops.web.ApiModels.DriverCompleteRequest;
import com.snowops.web.ApiModels.DriverPauseRequest;
import com.snowops.web.ApiModels.DriverConsentRequest;
import com.snowops.web.ApiModels.DriverExchangeRequest;
import com.snowops.web.ApiModels.DriverExchangeView;
import com.snowops.web.ApiModels.DriverHeartbeatView;
import com.snowops.web.ApiModels.DriverSessionView;
import com.snowops.web.ApiModels.DriverSyncStatusRequest;
import com.snowops.web.ApiModels.GpsBatchRequest;
import com.snowops.web.ApiModels.GpsBatchResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@RestController
public class DriverController {
    private final WorkSessionService workSessionService;
    private final WorkSessionQueryService workSessionQueries;
    private final TrackingService trackingService;
    private final DriverWebSessionService driverSessions;
    private final RateLimitService rateLimitService;
    private final int driverRateLimitPerMinute;
    private final ClientAddressResolver clientAddressResolver;
    private final boolean secureCookie;

    public DriverController(WorkSessionService workSessionService,
                            WorkSessionQueryService workSessionQueries,
                            TrackingService trackingService,
                            DriverWebSessionService driverSessions,
                            RateLimitService rateLimitService,
                            ClientAddressResolver clientAddressResolver,
                            @Value("${snowops.rate-limit.driver-per-minute:180}") int driverRateLimitPerMinute,
                            @Value("${snowops.driver-session.secure-cookie:true}") boolean secureCookie) {
        this.workSessionService = workSessionService;
        this.workSessionQueries = workSessionQueries;
        this.trackingService = trackingService;
        this.driverSessions = driverSessions;
        this.rateLimitService = rateLimitService;
        this.clientAddressResolver = clientAddressResolver;
        this.driverRateLimitPerMinute = driverRateLimitPerMinute;
        this.secureCookie = secureCookie;
    }

    /** One-time bootstrap exchange. The credential is sent in the POST body, never in an API path. */
    @PostMapping("/api/driver/exchange")
    public DriverExchangeView exchange(@Valid @RequestBody DriverExchangeRequest body,
                                       HttpServletRequest request,
                                       HttpServletResponse response) {
        String token = body.token().trim();
        checkDriverRate(token, request);
        var exchange = driverSessions.exchange(token, clientAddressResolver.resolve(request), request.getHeader("User-Agent"));
        long maxAge = Math.max(1, Duration.between(Instant.now(), exchange.expiresAt()).getSeconds());
        ResponseCookie cookie = ResponseCookie.from(DriverWebSessionService.COOKIE_NAME, exchange.token())
            .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/api/driver").maxAge(maxAge).build();
        response.addHeader("Set-Cookie", cookie.toString());
        return new DriverExchangeView(workSessionQueries.driverView(exchange.workSessionId()), exchange.expiresAt());
    }

    @GetMapping("/api/driver/session")
    public DriverSessionView session(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                     HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionQueries.driverView(resolveId(cookie));
    }

    @PostMapping("/api/driver/session/consent")
    public DriverSessionView consent(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                     @Valid @RequestBody DriverConsentRequest body,
                                     HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionService.driverConsentSession(resolveId(cookie), body, clientAddressResolver.resolve(request));
    }

    @PostMapping("/api/driver/session/start")
    public DriverSessionView start(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                   HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionService.driverStartSession(resolveId(cookie));
    }

    @PostMapping("/api/driver/session/gps")
    public GpsBatchResult gps(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                              @Valid @RequestBody GpsBatchRequest body,
                              HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return trackingService.appendSession(resolveId(cookie), body,
            clientAddressResolver.resolve(request), GpsPointSource.BROWSER);
    }

    @PostMapping("/api/driver/session/sync-status")
    public DriverSessionView syncStatus(
        @CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
        @Valid @RequestBody DriverSyncStatusRequest body,
        HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionService.driverReportSyncStatus(resolveId(cookie), body);
    }

    @PostMapping("/api/driver/session/heartbeat")
    public DriverHeartbeatView heartbeat(
        @CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
        HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionQueries.driverHeartbeat(resolveId(cookie));
    }

    @PostMapping("/api/driver/session/pause")
    public DriverSessionView pause(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                   @Valid @RequestBody(required = false) DriverPauseRequest body,
                                   HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionService.driverPauseSession(resolveId(cookie), body == null ? null : body.pausedAt());
    }

    @PostMapping("/api/driver/session/complete")
    public DriverSessionView complete(@CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                      @Valid @RequestBody(required = false) DriverCompleteRequest body,
                                      HttpServletRequest request) {
        checkCookieRate(cookie, request);
        return workSessionService.driverCompleteSession(resolveId(cookie), body == null ? null : body.comment(),
            body == null ? null : body.completedAt());
    }


    private UUID resolveId(String cookie) {
        if (cookie == null || cookie.isBlank()) {
            throw DomainException.gone("DRIVER_SESSION_REQUIRED", "Откройте актуальную водительскую ссылку заново.");
        }
        return driverSessions.resolveId(cookie);
    }

    private void checkDriverRate(String token, HttpServletRequest request) {
        String ip = clientAddressResolver.resolve(request);
        rateLimitService.checkStrict("driver-bootstrap-ip", ip, driverRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkStrict("driver-bootstrap", ip + ':' + SecretBucket.fingerprint(token),
            driverRateLimitPerMinute, Duration.ofMinutes(1));
    }

    private void checkCookieRate(String cookie, HttpServletRequest request) {
        String ip = clientAddressResolver.resolve(request);
        rateLimitService.checkOperational("driver-session-ip", ip, driverRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkOperational("driver-session", ip + ':' + SecretBucket.fingerprint(cookie),
            driverRateLimitPerMinute, Duration.ofMinutes(1));
    }
}
