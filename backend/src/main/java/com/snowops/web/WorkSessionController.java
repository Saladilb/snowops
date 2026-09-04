package com.snowops.web;

import com.snowops.common.DomainException;
import com.snowops.common.ListLimits;
import com.snowops.common.DomainEnums.ReportType;
import com.snowops.service.WorkSessionService;
import com.snowops.service.IdempotencyService;
import com.snowops.service.WorkSessionQueryService;
import com.snowops.service.WorkSessionReviewService;
import com.snowops.service.ReportService;
import com.snowops.service.PublishedReportSnapshot;
import com.snowops.security.AccessControlService;
import com.snowops.web.ApiModels.AdminStartRequest;
import com.snowops.web.ApiModels.CoverageOverrideRequest;
import com.snowops.web.ApiModels.CoverageView;
import com.snowops.web.ApiModels.ReportView;
import com.snowops.web.ApiModels.ReportCorrectionRequest;
import com.snowops.web.ApiModels.ReportRevokeRequest;
import com.snowops.web.ApiModels.SessionReviewRequest;
import com.snowops.web.ApiModels.WorkSessionRequest;
import com.snowops.web.ApiModels.WorkSessionView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.util.List;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class WorkSessionController {
    private final WorkSessionService service;
    private final WorkSessionQueryService queries;
    private final WorkSessionReviewService reviews;
    private final ReportService reportService;
    private final AccessControlService access;
    private final IdempotencyService idempotency;

    public WorkSessionController(WorkSessionService service,
                                 WorkSessionQueryService queries,
                                 WorkSessionReviewService reviews,
                                 ReportService reportService,
                                 AccessControlService access,
                                 IdempotencyService idempotency) {
        this.service = service;
        this.queries = queries;
        this.reviews = reviews;
        this.reportService = reportService;
        this.access = access;
        this.idempotency = idempotency;
    }

    @GetMapping("/settlements/{settlementId}/work-sessions")
    public List<WorkSessionView> sessions(@PathVariable UUID settlementId,
                                          @RequestParam(required = false) Integer limit,
                                          Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return queries.list(settlementId, ListLimits.resolve(limit, 200, 500));
    }

    @PostMapping("/settlements/{settlementId}/work-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkSessionView create(@PathVariable UUID settlementId,
                                  @Valid @RequestBody WorkSessionRequest request,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                  Authentication authentication) {
        if (!settlementId.equals(request.settlementId())) {
            throw DomainException.badRequest("SETTLEMENT_PATH_MISMATCH", "Посёлок в адресе запроса не совпадает с посёлком в данных выезда.");
        }
        access.requireCanManageSettlement(authentication, settlementId);
        return idempotency.execute(authentication.getName(), "work-session:create:" + settlementId,
            idempotencyKey, request, WorkSessionView.class, () -> service.create(request, authentication.getName()));
    }

    @PostMapping("/work-sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkSessionView create(@Valid @RequestBody WorkSessionRequest request,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                  Authentication authentication) {
        access.requireCanManageSettlement(authentication, request.settlementId());
        return idempotency.execute(authentication.getName(), "work-session:create:" + request.settlementId(),
            idempotencyKey, request, WorkSessionView.class, () -> service.create(request, authentication.getName()));
    }

    @GetMapping("/work-sessions/{id}")
    public WorkSessionView get(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewWorkSession(authentication, id);
        return queries.get(id, access.canManageWorkSession(access.username(authentication), id));
    }

    @PostMapping("/work-sessions/{id}/start")
    public WorkSessionView start(@PathVariable UUID id,
                                 @RequestBody(required = false) AdminStartRequest request,
                                 @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                 Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:start:" + id, idempotencyKey, request,
            WorkSessionView.class,
            () -> service.start(id, authentication.getName(), request == null ? null : request.forceReason()));
    }

    @PostMapping("/work-sessions/{id}/pause")
    public WorkSessionView pause(@PathVariable UUID id,
                                 @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                 Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:pause:" + id, idempotencyKey, null,
            WorkSessionView.class, () -> service.pause(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/complete")
    public WorkSessionView complete(@PathVariable UUID id,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                    Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:complete:" + id, idempotencyKey, null,
            WorkSessionView.class, () -> service.complete(id, null, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/cancel")
    public WorkSessionView cancel(@PathVariable UUID id,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                  Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:cancel:" + id, idempotencyKey, null,
            WorkSessionView.class, () -> service.cancel(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/driver-link/rotate")
    public WorkSessionView rotateDriverLink(@PathVariable UUID id,
                                            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                            Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:driver-link:rotate:" + id,
            idempotencyKey, null, WorkSessionView.class,
            () -> service.rotateDriverLink(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/driver-link/revoke")
    public WorkSessionView revokeDriverLink(@PathVariable UUID id,
                                            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                            Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:driver-link:revoke:" + id,
            idempotencyKey, null, WorkSessionView.class,
            () -> service.revokeDriverLink(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/recalculate")
    public WorkSessionView recalculate(@PathVariable UUID id,
                                       @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                       Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:recalculate:" + id, idempotencyKey, null,
            WorkSessionView.class, () -> service.recalculate(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/review")
    public WorkSessionView review(@PathVariable UUID id, @Valid @RequestBody SessionReviewRequest request,
                                  @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                  Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:review:" + id, idempotencyKey, request,
            WorkSessionView.class, () -> reviews.review(id, request, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/publish")
    public WorkSessionView publish(@PathVariable UUID id,
                                   @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                   Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:publish:" + id, idempotencyKey, null,
            WorkSessionView.class, () -> reviews.publish(id, authentication.getName()));
    }

    @PostMapping("/work-sessions/{id}/report/corrections")
    public ReportView correctReport(@PathVariable UUID id,
                                    @Valid @RequestBody ReportCorrectionRequest request,
                                    @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                    Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        return idempotency.execute(authentication.getName(), "work-session:report:correct:" + id,
            idempotencyKey, request, ReportView.class, () -> {
                reportService.correct(id, request, authentication.getName());
                return queries.report(id, ReportType.PUBLIC);
            });
    }

    @PostMapping("/work-sessions/{id}/report/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeReport(@PathVariable UUID id,
                             @Valid @RequestBody ReportRevokeRequest request,
                             @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                             Authentication authentication) {
        access.requireCanManageWorkSession(authentication, id);
        idempotency.executeVoid(authentication.getName(), "work-session:report:revoke:" + id,
            idempotencyKey, request, () -> reportService.revoke(id, request.reason(), authentication.getName()));
    }

    @PatchMapping("/work-sessions/{sessionId}/coverage/{roadId}")
    public CoverageView overrideCoverage(@PathVariable UUID sessionId,
                                         @PathVariable UUID roadId,
                                         @Valid @RequestBody CoverageOverrideRequest request,
                                         @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                                         Authentication authentication) {
        access.requireCanManageWorkSession(authentication, sessionId);
        return idempotency.execute(authentication.getName(),
            "work-session:coverage:override:" + sessionId + ":" + roadId, idempotencyKey, request,
            CoverageView.class, () -> reviews.overrideCoverage(sessionId, roadId, request, authentication.getName()));
    }

    @GetMapping("/work-sessions/{id}/reports")
    public List<ReportView> reportHistory(@PathVariable UUID id,
                                          @RequestParam(required = false) Integer limit,
                                          Authentication authentication) {
        access.requireCanViewWorkSession(authentication, id);
        return queries.reportHistory(id, ListLimits.resolve(limit, 100, 500));
    }

    @GetMapping("/work-sessions/{id}/report/admin")
    public ReportView adminReport(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewWorkSession(authentication, id);
        return queries.report(id, ReportType.ADMIN);
    }

    @GetMapping("/work-sessions/{id}/report/public")
    public ReportView publicReport(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewWorkSession(authentication, id);
        return queries.report(id, ReportType.PUBLIC);
    }

    @GetMapping(value = "/work-sessions/{id}/report/print", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> printableReport(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewWorkSession(authentication, id);
        WorkSessionView session = queries.get(id, false);
        PublishedReportSnapshot snapshot = reportService.publishedSnapshot(id, ReportType.PUBLIC).orElse(null);
        if (snapshot != null) return printableResponse(printableSnapshot(snapshot));
        String amount = session.cost() == null ? "—" : session.cost().calculatedAmountRub() + " ₽";
        String approvedAmount = session.cost() == null || session.cost().approvedAmountRub() == null
            ? "—" : session.cost().approvedAmountRub() + " ₽";
        String reportHeading = session.sessionMode() == com.snowops.common.DomainEnums.WorkSessionMode.TEST ? "Отчёт о тестовом проезде" : "Отчёт о зимней уборке";
        return printableResponse("""
            <!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="referrer" content="no-referrer"><title>SnowOps — отчёт</title>
            <style>body{font-family:Arial,sans-serif;max-width:820px;margin:40px auto;color:#17201d;line-height:1.5}
            h1{font-size:28px}dl{display:grid;grid-template-columns:220px 1fr;gap:8px 20px}dt{color:#60706a}dd{margin:0}
            table{width:100%%;border-collapse:collapse;margin-top:24px}th,td{border-bottom:1px solid #dce4df;padding:10px;text-align:left}
            .note{margin-top:28px;padding:14px;background:#f1f6f3;border-radius:8px}@media print{button{display:none}}</style></head><body>
            <button id="snowops-print-report" type="button">Печать / PDF</button><h1>%s</h1>
            <dl><dt>Посёлок</dt><dd>%s</dd><dt>Причина</dt><dd>%s</dd><dt>Статус</dt><dd>%s</dd>
            <dt>Начало</dt><dd>%s</dd><dt>Завершение</dt><dd>%s</dd><dt>Расчётная стоимость</dt><dd>%s</dd>
            <dt>Утверждено ответственным</dt><dd>%s</dd></dl>
            <table><thead><tr><th>Улица</th><th>Приоритет</th><th>Статус</th><th>Покрытие</th></tr></thead><tbody>%s</tbody></table>
            <div class="note">%s</div><script src="/print-report.js" defer></script></body></html>
            """.formatted(
            escape(reportHeading), escape(session.settlementName()), escape(session.reason()), session.status(),
            formatInstant(session.startedAt(), session.settlementTimezone()), formatInstant(session.endedAt(), session.settlementTimezone()), amount, approvedAmount,
            session.coverage().stream().map(item -> "<tr><td>" + escape(item.roadName()) + "</td><td>" + item.priority()
                + "</td><td>" + item.status() + "</td><td>" + item.coveragePercent() + "%</td></tr>").reduce("", String::concat),
            session.cost() == null
                ? "Расчётная стоимость появится после завершения выезда. Итоговая сумма утверждается ответственным лицом."
                : escape(session.cost().disclaimer())));
    }

    private String printableSnapshot(PublishedReportSnapshot snapshot) {
        var session = snapshot.session();
        var cost = snapshot.cost();
        String amount = cost == null ? "—" : com.snowops.common.MoneySupport.kopecksToRubles(cost.calculatedAmountKopecks()) + " ₽";
        String approved = cost == null || cost.approvedAmountKopecks() == null ? "—"
            : com.snowops.common.MoneySupport.kopecksToRubles(cost.approvedAmountKopecks()) + " ₽";
        String weather = session.weather() == null ? "—" : session.weather().type() + (session.weather().factText() == null ? "" : ": " + session.weather().factText());
        var snapshotMode = session.sessionMode() == null
            ? com.snowops.common.SessionMarkers.fromLegacyReason(session.reason())
            : session.sessionMode();
        String snapshotHeading = snapshotMode == com.snowops.common.DomainEnums.WorkSessionMode.TEST
            ? "Опубликованный отчёт о тестовом проезде"
            : "Опубликованный отчёт SnowOps";
        String rows = snapshot.roads().stream().map(item -> "<tr><td>" + escape(item.name()) + "</td><td>" + item.priority()
            + "</td><td>" + item.publicStatus() + "</td><td>" + item.coveragePercent() + "%</td></tr>").reduce("", String::concat);
        return """
            <!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="referrer" content="no-referrer"><title>SnowOps — опубликованный отчёт</title>
            <style>body{font-family:Arial,sans-serif;max-width:820px;margin:40px auto;color:#17201d;line-height:1.5}h1{font-size:28px}
            dl{display:grid;grid-template-columns:220px 1fr;gap:8px 20px}dt{color:#60706a}dd{margin:0}table{width:100%%;border-collapse:collapse;margin-top:24px}
            th,td{border-bottom:1px solid #dce4df;padding:10px;text-align:left}.note{margin-top:28px;padding:14px;background:#f1f6f3;border-radius:8px}@media print{button{display:none}}</style></head><body>
            <button id="snowops-print-report" type="button">Печать / PDF</button><h1>%s</h1>
            <dl><dt>Посёлок</dt><dd>%s</dd><dt>Причина</dt><dd>%s</dd><dt>Погодное основание</dt><dd>%s</dd>
            <dt>Начало</dt><dd>%s</dd><dt>Завершение</dt><dd>%s</dd><dt>Расчётная стоимость</dt><dd>%s</dd>
            <dt>Утверждено ответственным</dt><dd>%s</dd><dt>Опубликовано</dt><dd>%s</dd><dt>Контрольная сумма</dt><dd><code>%s</code></dd></dl>
            <table><thead><tr><th>Улица</th><th>Приоритет</th><th>Публичный статус</th><th>Покрытие</th></tr></thead><tbody>%s</tbody></table>
            <div class="note">Отчёт сформирован из неизменяемого снимка версии %s. Последующие изменения карты, тарифов и количества домов не меняют этот документ.</div><script src="/print-report.js" defer></script></body></html>
            """.formatted(escape(snapshotHeading), escape(snapshot.settlement().name()), escape(session.reason()), escape(weather),
            formatInstant(session.startedAt(), snapshot.settlement().timezone()), formatInstant(session.endedAt(), snapshot.settlement().timezone()),
            amount, approved, formatInstant(snapshot.publishedAt(), snapshot.settlement().timezone()),
            escape(reportService.publishedReportHash(session.id(), ReportType.PUBLIC).orElse("—")), rows, snapshot.version());
    }

    private ResponseEntity<String> printableResponse(String html) {
        return ResponseEntity.ok()
            .contentType(MediaType.TEXT_HTML)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.PRAGMA, "no-cache")
            .header("X-Content-Type-Options", "nosniff")
            .header("Referrer-Policy", "no-referrer")
            .body(html);
    }

    private String escape(String value) {
        return HtmlUtils.htmlEscape(value == null ? "—" : value);
    }

    private String formatInstant(java.time.Instant value, String timezone) {
        if (value == null) return "—";
        return DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", Locale.forLanguageTag("ru"))
            .withZone(ZoneId.of(timezone))
            .format(value);
    }
}
