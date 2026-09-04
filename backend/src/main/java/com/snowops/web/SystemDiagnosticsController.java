package com.snowops.web;

import com.snowops.operations.SnowOpsOperationalMetrics;
import com.snowops.operations.SnowOpsPilotMetrics;
import com.snowops.security.AccessControlService;
import org.springframework.boot.actuate.health.HealthComponent;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/system")
public class SystemDiagnosticsController {
    private final AccessControlService access;
    private final SnowOpsOperationalMetrics metrics;
    private final SnowOpsPilotMetrics pilotMetrics;
    private final HealthEndpoint healthEndpoint;

    public SystemDiagnosticsController(AccessControlService access,
                                       SnowOpsOperationalMetrics metrics,
                                       SnowOpsPilotMetrics pilotMetrics,
                                       HealthEndpoint healthEndpoint) {
        this.access = access;
        this.metrics = metrics;
        this.pilotMetrics = pilotMetrics;
        this.healthEndpoint = healthEndpoint;
    }

    @GetMapping("/diagnostics")
    public Map<String, Object> diagnostics(Authentication authentication) {
        access.requireSystemAdmin(authentication);
        HealthComponent health = healthEndpoint.health();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generatedAt", Instant.now());
        result.put("health", health);
        result.put("operational", metrics.snapshot());
        result.put("pilot", pilotMetrics.snapshot());
        return result;
    }
}
