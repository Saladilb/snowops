package com.snowops.service;

import com.snowops.data.TrackingRepository;
import com.snowops.model.WorkSession;
import com.snowops.common.DomainEnums.WorkSessionStatus;
import com.snowops.common.DomainException;
import org.springframework.stereotype.Service;

import java.time.Instant;

/** Recalculates all derived session results and atomically consumes the GPS generation used. */
@Service
public class CoverageFinalizationService {
    private final CoverageService coverageService;
    private final CostCalculationService costCalculationService;
    private final ReportService reportService;
    private final TrackingRepository trackingRepository;

    public CoverageFinalizationService(CoverageService coverageService,
                                       CostCalculationService costCalculationService,
                                       ReportService reportService,
                                       TrackingRepository trackingRepository) {
        this.coverageService = coverageService;
        this.costCalculationService = costCalculationService;
        this.reportService = reportService;
        this.trackingRepository = trackingRepository;
    }

    public void synchronize(WorkSession session) {
        var state = trackingRepository.coverageRecalculationState(session.getId());
        if (!state.pending()) return;
        coverageService.calculate(session);
        costCalculationService.calculate(session);
        reportService.generateDrafts(session);
        Instant recalculatedAt = Instant.now();
        trackingRepository.markImmediateCoverageRecalculated(session.getId(), state.generation(), recalculatedAt);
        session.setCoverageRecalcRequestedAt(null);
        session.setCoverageRecalculatedAt(recalculatedAt);
    }


    public void synchronizeForFinancialDecision(WorkSession session) {
        var state = trackingRepository.coverageRecalculationState(session.getId());
        if (!state.pending()) return;
        if (session.getStatus() != WorkSessionStatus.COMPLETED) {
            throw DomainException.conflict("COVERAGE_RECALCULATION_PENDING",
                "Нельзя изменить финансовое решение: после заморозки выезда появились необработанные GPS-данные.");
        }
        synchronize(session);
    }

    public void calculateNow(WorkSession session) {
        var state = trackingRepository.coverageRecalculationState(session.getId());
        coverageService.calculate(session);
        costCalculationService.calculate(session);
        reportService.generateDrafts(session);
        Instant recalculatedAt = Instant.now();
        trackingRepository.markImmediateCoverageRecalculated(session.getId(), state.generation(), recalculatedAt);
        session.setCoverageRecalcRequestedAt(null);
        session.setCoverageRecalculatedAt(recalculatedAt);
    }
}
