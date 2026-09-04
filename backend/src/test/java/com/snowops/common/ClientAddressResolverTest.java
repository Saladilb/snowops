package com.snowops.common;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientAddressResolverTest {
    @Test
    void ignoresSpoofedForwardedHeaderByDefault() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.7");
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");

        assertThat(new ClientAddressResolver(false, "").resolve(request)).isEqualTo("127.0.0.1");
    }

    @Test
    void resolvesFirstUntrustedAddressFromRightWhenProxyChainIsConfigured() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("X-Forwarded-For")).thenReturn("203.0.113.7, 10.0.0.2");
        when(request.getRemoteAddr()).thenReturn("10.0.0.1");

        assertThat(new ClientAddressResolver(true, "10.0.0.0/8").resolve(request)).isEqualTo("203.0.113.7");
    }
}
