package com.snowops.web;

import com.snowops.common.ClientAddressResolver;
import com.snowops.common.SecretBucket;
import com.snowops.service.DriverWebSessionService;
import com.snowops.service.RateLimitService;
import com.snowops.service.TrackingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/** Demo-only route generator. This bean does not exist outside the explicit demo profile. */
@RestController
@Profile("demo & !prod")
public class DemoDriverController {
    private final TrackingService trackingService;
    private final DriverWebSessionService driverSessions;
    private final RateLimitService rateLimitService;
    private final ClientAddressResolver clientAddressResolver;
    private final int driverRateLimitPerMinute;

    public DemoDriverController(TrackingService trackingService,
                                DriverWebSessionService driverSessions,
                                RateLimitService rateLimitService,
                                ClientAddressResolver clientAddressResolver,
                                @Value("${snowops.rate-limit.driver-per-minute:180}") int driverRateLimitPerMinute) {
        this.trackingService = trackingService;
        this.driverSessions = driverSessions;
        this.rateLimitService = rateLimitService;
        this.clientAddressResolver = clientAddressResolver;
        this.driverRateLimitPerMinute = driverRateLimitPerMinute;
    }

    @PostMapping("/api/driver/session/simulate-test-route")
    public Map<String, Integer> simulateTestRoute(
        @CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
        HttpServletRequest request) {
        rateLimitService.checkStrict("driver-demo-session", clientAddressResolver.resolve(request) + ':' + SecretBucket.fingerprint(cookie),
            driverRateLimitPerMinute, Duration.ofMinutes(1));
        return Map.of("accepted", trackingService.simulateTestRouteSession(driverSessions.resolveId(cookie)));
    }
}
