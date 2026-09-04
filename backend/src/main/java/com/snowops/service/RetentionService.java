package com.snowops.service;

import com.snowops.common.DomainEnums.AuditEventType;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.RetentionRepository;
import com.snowops.model.Settlement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
public class RetentionService {
    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);
    private final SnowOpsRepository repository;
    private final RetentionRepository retentionRepository;
    private final AuditService auditService;

    public RetentionService(SnowOpsRepository repository, RetentionRepository retentionRepository, AuditService auditService) {
        this.repository = repository;
        this.retentionRepository = retentionRepository;
        this.auditService = auditService;
    }

    @Scheduled(fixedDelayString = "${snowops.retention.cleanup-delay-ms:21600000}", initialDelayString = "${snowops.retention.cleanup-initial-delay-ms:120000}")
    @Transactional
    public void cleanupExpiredGps() {
        var batches = retentionRepository.deleteExpiredGpsPoints(Instant.now(), 10_000);
        int deleted = batches.stream().mapToInt(com.snowops.data.RetentionRepository.RetentionBatch::deletedPoints).sum();
        for (var batch : batches) {
            Settlement settlement = repository.require(Settlement.class, batch.settlementId());
            auditService.settlement(settlement, AuditEventType.RETENTION_APPLIED, "retention-job", "SYSTEM",
                "Удалено raw GPS-точек по политике хранения: " + batch.deletedPoints() + ". Агрегированные покрытия и опубликованные отчёты сохранены.");
        }
        if (deleted > 0) log.info("Deleted {} expired raw GPS points after settlement retention windows", deleted);
    }
}
