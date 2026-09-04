package com.snowops.service;

import com.snowops.data.TrackingRecords;

import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.data.SnowOpsRepository;
import com.snowops.data.TrackingRepository;
import com.snowops.data.TrackingRecords.CoverageRecalculationClaim;
import com.snowops.model.WorkSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class CoverageRecalculationService {
    private static final Logger log = LoggerFactory.getLogger(CoverageRecalculationService.class);
    private final TrackingRepository trackingRepository;
    private final SnowOpsRepository repository;
    private final CoverageService coverageService;
    private final CostCalculationService costCalculationService;
    private final ReportService reportService;
    private final int batchSize;
    private final long debounceSeconds;
    private final TransactionTemplate transactionTemplate;
    private final String workerId = "coverage-" + UUID.randomUUID();
    private final long claimLeaseSeconds;

    public CoverageRecalculationService(TrackingRepository trackingRepository, SnowOpsRepository repository,
                                        CoverageService coverageService, CostCalculationService costCalculationService,
                                        ReportService reportService, PlatformTransactionManager transactionManager,
                                        @Value("${snowops.tracking.coverage-recalc-batch-size:25}") int batchSize,
                                        @Value("${snowops.tracking.coverage-recalc-debounce-seconds:30}") long debounceSeconds,
                                        @Value("${snowops.tracking.coverage-claim-lease-seconds:300}") long claimLeaseSeconds) {
        this.trackingRepository = trackingRepository;
        this.repository = repository;
        this.coverageService = coverageService;
        this.costCalculationService = costCalculationService;
        this.reportService = reportService;
        if (batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("Coverage recalculation batch size must be between 1 and 1000");
        }
        if (debounceSeconds < 0) {
            throw new IllegalArgumentException("Coverage recalculation debounce must not be negative");
        }
        if (claimLeaseSeconds < 30) {
            throw new IllegalArgumentException("Coverage recalculation claim lease must be at least 30 seconds");
        }
        this.batchSize = batchSize;
        this.debounceSeconds = debounceSeconds;
        this.claimLeaseSeconds = claimLeaseSeconds;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${snowops.tracking.coverage-recalc-delay-ms:15000}")
    public void processDirtySessions() {
        // Claim immediately before calculation. Reserving a large batch up front lets
        // later leases expire while earlier sessions are still being processed.
        for (int index = 0; index < batchSize; index++) {
            Instant now = Instant.now();
            java.util.List<CoverageRecalculationClaim> claimed = transactionTemplate.execute(status ->
                trackingRepository.claimDirtySessions(now.minus(debounceSeconds, ChronoUnit.SECONDS),
                    1, workerId, now.plusSeconds(claimLeaseSeconds)));
            if (claimed == null || claimed.isEmpty()) return;
            CoverageRecalculationClaim claim = claimed.get(0);
            try {
                transactionTemplate.executeWithoutResult(status -> recalculate(claim));
            } catch (RuntimeException exception) {
                transactionTemplate.executeWithoutResult(status ->
                    trackingRepository.releaseCoverageClaim(claim.sessionId(), workerId));
                log.warn("Coverage recalculation failed for {}: {}", claim.sessionId(), exception.getMessage());
            }
        }
    }

    void recalculate(CoverageRecalculationClaim claim) {
        UUID id = claim.sessionId();
        WorkSession session = repository.requireWorkSessionForUpdate(id);
        if (!trackingRepository.coverageClaimIsCurrent(id, workerId, claim.generation())) {
            trackingRepository.releaseCoverageClaim(id, workerId);
            return;
        }
        if (session.getStatus() != WorkSessionStatus.ACTIVE
            && session.getStatus() != WorkSessionStatus.PAUSED
            && session.getStatus() != WorkSessionStatus.COMPLETED) {
            trackingRepository.releaseCoverageClaim(id, workerId);
            return;
        }
        coverageService.calculate(session);
        if (session.getStatus() == WorkSessionStatus.COMPLETED && session.getEndedAt() != null) {
            costCalculationService.calculate(session);
            reportService.generateDrafts(session);
        }
        trackingRepository.markCoverageRecalculated(id, workerId, claim.generation(), Instant.now());
    }
}
