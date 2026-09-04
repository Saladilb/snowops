package com.snowops.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/** Authentication snapshot. securityVersion invalidates every previously issued HTTP session. */
public record SnowOpsPrincipal(
    String username,
    String password,
    boolean enabled,
    long securityVersion,
    List<? extends GrantedAuthority> authorities
) implements UserDetails, Serializable {
    @Serial private static final long serialVersionUID = 1L;

    public SnowOpsPrincipal {
        authorities = List.copyOf(authorities);
    }

    @Override public Collection<? extends GrantedAuthority> getAuthorities() { return authorities; }
    @Override public String getPassword() { return password; }
    @Override public String getUsername() { return username; }
    @Override public boolean isAccountNonExpired() { return true; }
    @Override public boolean isAccountNonLocked() { return true; }
    @Override public boolean isCredentialsNonExpired() { return true; }
    @Override public boolean isEnabled() { return enabled; }
}
