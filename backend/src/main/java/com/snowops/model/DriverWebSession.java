package com.snowops.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "driver_web_sessions")
@Getter @Setter @NoArgsConstructor
public class DriverWebSession extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "work_session_id", nullable = false) private WorkSession workSession;
    @Column(name = "token_hash", nullable = false, unique = true, length = 64) private String tokenHash;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "last_seen_at", nullable = false) private Instant lastSeenAt;
    @Column(name = "revoked_at") private Instant revokedAt;
    @Column(name = "remote_addr", length = 64) private String remoteAddr;
    @Column(name = "user_agent_hash", length = 64) private String userAgentHash;
}
