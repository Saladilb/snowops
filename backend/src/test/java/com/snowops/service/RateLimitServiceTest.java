package com.snowops.service;

import com.snowops.common.DomainException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimitServiceTest {
    @Test
    void localFallbackRejectsRequestsAboveLimit() {
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        RateLimitService service = new RateLimitService(provider);

        service.check("test", "client", 2, Duration.ofMinutes(1));
        service.check("test", "client", 2, Duration.ofMinutes(1));

        assertThatThrownBy(() -> service.check("test", "client", 2, Duration.ofMinutes(1)))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("RATE_LIMIT_EXCEEDED");
    }
    @Test
    void localFallbackRemainsMemoryBoundedUnderUniqueKeyFlood() {
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        RateLimitService service = new RateLimitService(provider);

        for (int index = 0; index <= 10_000; index++) {
            service.check("flood", "client-" + index, 1, Duration.ofMinutes(1));
        }

        org.assertj.core.api.Assertions.assertThat(service.localKeyCount()).isLessThanOrEqualTo(10_000);
    }

    @Test
    void failClosedModeRejectsWhenRedisIsUnavailable() {
        @SuppressWarnings("unchecked")
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        RateLimitService service = new RateLimitService(provider, "FAIL_CLOSED");

        assertThatThrownBy(() -> service.check("login", "client", 2, Duration.ofMinutes(1)))
            .isInstanceOf(DomainException.class)
            .extracting(error -> ((DomainException) error).code())
            .isEqualTo("RATE_LIMIT_BACKEND_UNAVAILABLE");
    }

}
