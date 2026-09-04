package com.snowops.service;

import com.snowops.common.DomainEnums.PublicVisibilityProfile;
import com.snowops.model.Settlement;
import com.snowops.web.ApiModels.PublicMetrics;
import com.snowops.web.ApiModels.PublicSessionView;
import com.snowops.web.ApiModels.RoadSegmentView;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class PublicVisibilityService {
    public RoadSegmentView road(Settlement settlement, RoadSegmentView source) {
        boolean showEvidence = evidenceVisible(settlement.getPublicVisibilityProfile());
        return new RoadSegmentView(source.id(), source.name(), source.coordinates(), source.lengthMeters(),
            source.priority(), source.winterActive(), null, source.publicStatus(),
            showEvidence ? source.coveragePercent() : null,
            showEvidence ? source.evidenceScore() : null);
    }

    public PublicSessionView session(Settlement settlement, PublicSessionView source) {
        if (source == null) return null;
        PublicVisibilityProfile profile = settlement.getPublicVisibilityProfile();
        boolean showEvidence = evidenceVisible(profile);
        boolean showFinance = financeVisible(profile);
        PublicMetrics metrics = source.metrics() == null ? null : new PublicMetrics(
            source.metrics().priorityCoveragePercent(), source.metrics().residentialCoveragePercent(),
            source.metrics().disputedSegments(),
            showFinance ? source.metrics().calculatedAmountRub() : null,
            showFinance ? source.metrics().approvedAmountRub() : null,
            showFinance ? source.metrics().costPerHomeRub() : null);
        return new PublicSessionView(source.id(), source.status(), source.sessionMode(), source.reason(),
            source.weatherEventType(), source.startedAt(), source.endedAt(), source.publicComment(),
            showFinance ? source.cost() : null, metrics, showEvidence ? source.evidence() : List.of());
    }

    public boolean evidenceVisible(PublicVisibilityProfile profile) {
        return profile == PublicVisibilityProfile.STATUS_EVIDENCE || profile == PublicVisibilityProfile.FULL;
    }

    public boolean financeVisible(PublicVisibilityProfile profile) {
        return profile == PublicVisibilityProfile.STATUS_FINANCE || profile == PublicVisibilityProfile.FULL;
    }
}
