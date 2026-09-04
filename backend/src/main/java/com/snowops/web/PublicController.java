package com.snowops.web;

import com.snowops.common.ClientAddressResolver;
import com.snowops.service.PublicViewService;
import com.snowops.service.RateLimitService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import java.time.Duration;
import com.snowops.web.ApiModels.PublicSettlementView;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/public")
public class PublicController {
    private final PublicViewService service;
    private final RateLimitService rateLimitService;
    private final int publicRateLimitPerMinute;
    private final ClientAddressResolver clientAddressResolver;

    public PublicController(PublicViewService service,
                            RateLimitService rateLimitService,
                            ClientAddressResolver clientAddressResolver,
                            @Value("${snowops.rate-limit.public-per-minute:120}") int publicRateLimitPerMinute) {
        this.service = service;
        this.rateLimitService = rateLimitService;
        this.clientAddressResolver = clientAddressResolver;
        this.publicRateLimitPerMinute = publicRateLimitPerMinute;
    }

    @GetMapping("/{publicSlug}")
    public ResponseEntity<PublicSettlementView> settlement(@PathVariable String publicSlug, HttpServletRequest request) {
        checkPublicRate(publicSlug, request);
        return publicResponse(service.settlement(publicSlug));
    }

    @GetMapping("/{publicSlug}/sessions/{sessionId}")
    public ResponseEntity<PublicSettlementView> session(@PathVariable String publicSlug, @PathVariable UUID sessionId, HttpServletRequest request) {
        checkPublicRate(publicSlug, request);
        return publicResponse(service.settlement(publicSlug, sessionId));
    }

    private ResponseEntity<PublicSettlementView> publicResponse(PublicSettlementView view) {
        boolean live = view.currentSession() != null
            && (view.currentSession().status() == com.snowops.common.DomainEnums.WorkSessionStatus.ACTIVE
                || view.currentSession().status() == com.snowops.common.DomainEnums.WorkSessionStatus.PAUSED);
        Duration maxAge = live ? Duration.ofSeconds(8) : Duration.ofSeconds(30);
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(maxAge).cachePublic())
            .body(view);
    }

    private void checkPublicRate(String resource, HttpServletRequest request) {
        String ip = clientAddressResolver.resolve(request);
        rateLimitService.checkOperational("public-ip", ip, publicRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkOperational("public-resource", ip + ':' + resource, publicRateLimitPerMinute, Duration.ofMinutes(1));
    }

}
