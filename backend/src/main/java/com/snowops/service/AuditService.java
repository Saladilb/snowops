package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.AuditEvent;
import com.snowops.model.Settlement;
import com.snowops.model.WorkSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {
    private final SnowOpsRepository repository;

    public AuditService(SnowOpsRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public AuditEvent workSession(WorkSession session, AuditEventType type, String actor, String actorRole, String details) {
        AuditEvent event = new AuditEvent();
        event.setWorkSession(session);
        event.setSettlement(session.getSettlement());
        event.setEventType(type);
        event.setActor(normalize(actor));
        event.setActorRole(normalizeRole(actorRole));
        event.setDetails(details);
        return repository.save(event);
    }

    @Transactional
    public AuditEvent settlement(Settlement settlement, AuditEventType type, String actor, String actorRole, String details) {
        AuditEvent event = new AuditEvent();
        event.setSettlement(settlement);
        event.setEventType(type);
        event.setActor(normalize(actor));
        event.setActorRole(normalizeRole(actorRole));
        event.setDetails(details);
        return repository.save(event);
    }

    @Transactional
    public AuditEvent global(AuditEventType type, String actor, String actorRole, String details) {
        AuditEvent event = new AuditEvent();
        event.setEventType(type);
        event.setActor(normalize(actor));
        event.setActorRole(normalizeRole(actorRole));
        event.setDetails(details);
        return repository.save(event);
    }

    private String normalize(String actor) {
        return actor == null || actor.isBlank() ? "system" : actor.trim();
    }

    private String normalizeRole(String actorRole) {
        return actorRole == null || actorRole.isBlank() ? "SYSTEM" : actorRole.trim();
    }
}
