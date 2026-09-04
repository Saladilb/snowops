package com.snowops.service;

import com.snowops.common.DomainException;
import com.snowops.common.DriverTokenService;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.WorkSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;

/** Owns the lifecycle and verification of driver links. */
@Service
public class DriverLinkService {
    private final SnowOpsRepository repository;
    private final DriverTokenService tokenService;
    private final long ttlHours;

    public DriverLinkService(SnowOpsRepository repository,
                             DriverTokenService tokenService,
                             @Value("${snowops.driver-link.ttl-hours:168}") long ttlHours) {
        this.repository = repository;
        this.tokenService = tokenService;
        this.ttlHours = ttlHours;
    }

    public void issueInitial(WorkSession session, Instant issuedAt) {
        issue(session, issuedAt, false);
    }

    public void rotate(WorkSession session, Instant issuedAt) {
        issue(session, issuedAt, true);
    }

    public void revoke(WorkSession session, Instant revokedAt) {
        session.setDriverTokenRevokedAt(revokedAt);
    }

    public String token(WorkSession session) {
        if (session.getDriverTokenExpiresAt() == null) {
            throw DomainException.conflict("DRIVER_LINK_NOT_ISSUED", "Водительская ссылка ещё не выпущена.");
        }
        return tokenService.issue(session.getId(), session.getDriverTokenVersion(), session.getDriverTokenExpiresAt());
    }

    /** Validates the bootstrap token while holding the work-session row lock. */
    public WorkSession resolveForUpdate(String token) {
        DriverTokenService.ParsedDriverToken parsed = tokenService.verify(token);
        WorkSession session = repository.requireWorkSessionForUpdate(parsed.sessionId());
        validate(session, parsed);
        return session;
    }

    private void issue(WorkSession session, Instant issuedAt, boolean incrementVersion) {
        if (incrementVersion) {
            session.setDriverTokenVersion(Math.max(1, session.getDriverTokenVersion()) + 1);
        } else if (session.getDriverTokenVersion() <= 0) {
            session.setDriverTokenVersion(1);
        }
        session.setDriverTokenIssuedAt(issuedAt);
        session.setDriverTokenExpiresAt(issuedAt.plusSeconds(Math.max(1, ttlHours) * 3600));
        session.setDriverTokenRevokedAt(null);
    }

    private void validate(WorkSession session, DriverTokenService.ParsedDriverToken parsed) {
        if (session.getDriverTokenRevokedAt() != null) throw gone("Водительская ссылка отозвана");
        if (session.getDriverTokenExpiresAt() == null || !session.getDriverTokenExpiresAt().isAfter(Instant.now())) {
            throw gone("Срок действия водительской ссылки истёк");
        }
        if (session.getDriverTokenVersion() != parsed.version()) throw gone("Водительская ссылка была перевыпущена");
        if (!session.getDriverTokenExpiresAt().equals(parsed.expiresAt())) throw gone("Водительская ссылка устарела");
    }

    private DomainException gone(String message) {
        return DomainException.gone("DRIVER_LINK_UNAVAILABLE", message);
    }
}
