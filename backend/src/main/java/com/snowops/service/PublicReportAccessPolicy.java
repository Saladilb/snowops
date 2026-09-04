package com.snowops.service;

import com.snowops.common.DomainEnums.WorkSessionMode;
import com.snowops.data.SnowOpsRepository;
import com.snowops.model.WorkSession;
import org.springframework.stereotype.Service;

@Service
public class PublicReportAccessPolicy {
    private final SnowOpsRepository repository;

    public PublicReportAccessPolicy(SnowOpsRepository repository) {
        this.repository = repository;
    }

    public boolean allowsPublicSessionUrl(WorkSession session) {
        if (session == null || session.getSettlement() == null) return false;
        if (session.getSessionMode() == WorkSessionMode.REAL) return true;
        return session.getSessionMode() == WorkSessionMode.TEST
            && repository.isActivationFirstSession(session.getSettlement().getId(), session.getId());
    }
}
