package com.snowops.service;

import com.snowops.common.DomainEnums.CoverageStatus;
import com.snowops.common.DomainEnums.ResidentIssueStatus;
import com.snowops.common.DomainEnums.ResidentIssueType;
import com.snowops.data.ResidentIssueRepository;
import com.snowops.data.WorkResultRepository;
import com.snowops.model.SegmentCoverage;
import com.snowops.model.WorkSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Applies resident-issue state transitions at the same transactional boundary as
 * the repeat work session. Read operations never mutate issue state.
 */
@Service
public class ResidentIssueLifecycleService {
    private final ResidentIssueRepository issues;
    private final WorkResultRepository workResults;

    public ResidentIssueLifecycleService(ResidentIssueRepository issues, WorkResultRepository workResults) {
        this.issues = issues;
        this.workResults = workResults;
    }

    static ResidentIssueLifecycleService noop() {
        return new ResidentIssueLifecycleService(null, null);
    }

    @Transactional
    public void onStarted(WorkSession session) {
        if (issues == null || session == null || session.getId() == null) return;
        issues.byRepeatSessionForUpdate(session.getId()).ifPresent(issue -> {
            if (issue.getStatus() == ResidentIssueStatus.PLANNED
                || issue.getStatus() == ResidentIssueStatus.CONFIRMED) {
                issue.setStatus(ResidentIssueStatus.IN_PROGRESS);
                issue.setResolutionComment(null);
                issue.setPublicResolutionComment(null);
                issue.setResolvedAt(null);
            }
        });
    }

    @Transactional
    public void onCancelled(WorkSession session) {
        if (issues == null || session == null || session.getId() == null) return;
        issues.byRepeatSessionForUpdate(session.getId()).ifPresent(issue -> {
            if (issue.getStatus() != ResidentIssueStatus.RESOLVED
                && issue.getStatus() != ResidentIssueStatus.REJECTED) {
                issue.setStatus(ResidentIssueStatus.CONFIRMED);
                issue.setResolutionComment("Повторный выезд отменён; обращение возвращено управляющему.");
                issue.setPublicResolutionComment("Назначенный повторный выезд отменён. Обращение снова рассматривается управляющим.");
                issue.setResolvedAt(null);
                issue.setLinkedWorkSession(session);
                issue.setRepeatSession(null);
            }
        });
    }

    @Transactional
    public void onPublished(WorkSession session) {
        if (issues == null || workResults == null || session == null || session.getId() == null) return;
        issues.byRepeatSessionForUpdate(session.getId()).ifPresent(issue -> {
            if (issue.getStatus() == ResidentIssueStatus.REJECTED
                || issue.getStatus() == ResidentIssueStatus.RESOLVED) return;
            SegmentCoverage coverage = issue.getRoadSegment() == null ? null
                : workResults.coverage(session.getId(), issue.getRoadSegment().getId()).orElse(null);
            CoverageStatus finalStatus = coverage == null ? null
                : coverage.getFinalStatus() == null ? coverage.getCoverageStatus() : coverage.getFinalStatus();
            issue.setLinkedWorkSession(session);
            if (issue.getType() == ResidentIssueType.NOT_CLEANED
                && finalStatus == CoverageStatus.COVERED) {
                issue.setStatus(ResidentIssueStatus.RESOLVED);
                issue.setResolvedAt(Instant.now());
                issue.setResolutionComment("Повторный проезд опубликован; выбранная дорога подтверждена как очищенная.");
                issue.setPublicResolutionComment("Повторный проезд выполнен. Уборка выбранной улицы подтверждена.");
                return;
            }
            issue.setStatus(ResidentIssueStatus.CONFIRMED);
            issue.setResolvedAt(null);
            if (issue.getType() == ResidentIssueType.NOT_CLEANED) {
                issue.setResolutionComment("Повторный проезд опубликован, но выбранная дорога не получила итог COVERED ("
                    + (finalStatus == null ? "нет расчёта покрытия" : finalStatus)
                    + "). Требуется новое решение управляющего.");
                issue.setPublicResolutionComment("Повторный проезд завершён, но уборка улицы пока не подтверждена. Обращение остаётся открытым.");
            } else {
                issue.setResolutionComment("Повторный проезд опубликован, но тип проблемы " + issue.getType()
                    + " нельзя закрыть только по GPS-покрытию дороги. Требуется ручное подтверждение результата и доказательств.");
                issue.setPublicResolutionComment(manualConfirmationMessage(issue.getType()));
            }
            issue.setRepeatSession(null);
        });
    }

    private String manualConfirmationMessage(ResidentIssueType type) {
        return switch (type) {
            case SNOW_BANK -> "Повторный выезд завершён. Удаление снежного вала проверяет управляющий; обращение пока открыто.";
            case BLOCKED_ACCESS -> "Повторный выезд завершён. Доступность проезда требует ручного подтверждения; обращение пока открыто.";
            case SLIPPERY -> "Повторный выезд завершён. Обработка скользкого участка требует подтверждения материалами или проверкой; обращение пока открыто.";
            case PROPERTY_DAMAGE -> "Выезд завершён, но вопрос повреждения имущества закрывается только отдельным решением управляющего.";
            case OTHER -> "Выезд завершён. Для этого типа проблемы требуется отдельное подтверждение управляющего.";
            case NOT_CLEANED -> "Повторный проезд завершён, но устранение проблемы пока не подтверждено.";
        };
    }
}
