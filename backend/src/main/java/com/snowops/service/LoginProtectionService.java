package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.data.UserAccessRepository;
import com.snowops.model.UserAccount;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

@Service
public class LoginProtectionService {
    private final UserAccessRepository users;
    private final int maxFailures;
    private final Duration window;
    private final Duration lockDuration;

    public LoginProtectionService(UserAccessRepository users,
                                  @Value("${snowops.security.login-max-failures:8}") int maxFailures,
                                  @Value("${snowops.security.login-failure-window-minutes:15}") long windowMinutes,
                                  @Value("${snowops.security.login-lock-minutes:15}") long lockMinutes) {
        this.users = users;
        this.maxFailures = Math.max(3, maxFailures);
        this.window = Duration.ofMinutes(Math.max(1, windowMinutes));
        this.lockDuration = Duration.ofMinutes(Math.max(1, lockMinutes));
    }

    @Transactional(readOnly = true)
    public void assertAllowed(String username) {
        users.userAccountByUsername(username).ifPresent(user -> {
            if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(Instant.now())) {
                throw DomainException.tooManyRequests("ACCOUNT_TEMPORARILY_LOCKED",
                    "Учётная запись временно заблокирована после неудачных попыток входа.");
            }
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String username) {
        UserAccount user = users.userAccountByUsernameForUpdate(username).orElse(null);
        if (user == null) return;
        Instant now = Instant.now();
        if (user.getFailedLoginWindowStartedAt() == null
            || user.getFailedLoginWindowStartedAt().plus(window).isBefore(now)) {
            user.setFailedLoginWindowStartedAt(now);
            user.setFailedLoginCount(1);
        } else {
            user.setFailedLoginCount(user.getFailedLoginCount() + 1);
        }
        if (user.getFailedLoginCount() >= maxFailures) {
            user.setLockedUntil(now.plus(lockDuration));
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(String username) {
        UserAccount user = users.userAccountByUsernameForUpdate(username).orElse(null);
        if (user == null) return;
        user.setFailedLoginCount(0);
        user.setFailedLoginWindowStartedAt(null);
        user.setLockedUntil(null);
        user.setLastLoginAt(Instant.now());
    }
}
