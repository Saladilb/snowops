package com.snowops.security;

import com.snowops.data.UserAccessRepository;
import com.snowops.model.UserAccount;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.Set;

@Service
public class DbUserDetailsService implements UserDetailsService {
    private final UserAccessRepository repository;

    public DbUserDetailsService(UserAccessRepository repository) {
        this.repository = repository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        UserAccount user = repository.userAccountByUsername(username)
            .filter(UserAccount::isActive)
            .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        Set<SimpleGrantedAuthority> authorities = new LinkedHashSet<>();
        repository.userMemberships(user.getUsername()).forEach(membership ->
            authorities.add(new SimpleGrantedAuthority("ROLE_" + membership.getRole().name())));
        if (authorities.isEmpty()) {
            throw new UsernameNotFoundException("User has no active SnowOps role");
        }
        return new SnowOpsPrincipal(user.getUsername(), user.getPasswordHash(), user.isActive(),
            user.getSecurityVersion(), authorities.stream().toList());
    }
}
