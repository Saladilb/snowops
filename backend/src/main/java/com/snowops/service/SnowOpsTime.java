package com.snowops.service;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Single UTC-oriented source of application time for lifecycle and integration boundaries. */
@Component
public class SnowOpsTime {
    private final Clock clock;

    public SnowOpsTime() {
        this(Clock.systemUTC());
    }

    SnowOpsTime(Clock clock) {
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today(ZoneId zoneId) {
        return LocalDate.now(clock.withZone(zoneId));
    }
}
