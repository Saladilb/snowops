package com.snowops.web;

import com.snowops.common.DomainEnums.RecoveryPackageStatus;
import com.snowops.common.ListLimits;
import com.snowops.security.AccessControlService;
import com.snowops.service.RecoveryPackageService;
import com.snowops.service.RecoveryPackageService.RecoveryContent;
import com.snowops.web.OperationalApiModels.RecoveryDecisionRequest;
import com.snowops.web.OperationalApiModels.RecoveryPackageView;
import com.snowops.web.OperationalApiModels.RecoveryRetentionRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class RecoveryPackageController {
    private final RecoveryPackageService service;
    private final AccessControlService access;

    public RecoveryPackageController(RecoveryPackageService service, AccessControlService access) {
        this.service = service;
        this.access = access;
    }

    @PostMapping(value = "/work-sessions/{sessionId}/recovery-packages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RecoveryPackageView importPackage(@PathVariable UUID sessionId, @RequestPart("file") MultipartFile file,
                                             Authentication authentication) {
        access.requireCanManageWorkSession(authentication, sessionId);
        return service.importPackage(sessionId, file, authentication.getName());
    }

    @GetMapping("/settlements/{settlementId}/recovery-packages")
    public List<RecoveryPackageView> list(@PathVariable UUID settlementId,
                                          @RequestParam(required = false) RecoveryPackageStatus status,
                                          @RequestParam(required = false) Integer limit,
                                          Authentication authentication) {
        access.requireCanManageSettlement(authentication, settlementId);
        return service.list(settlementId, status, ListLimits.resolve(limit, 100, 500));
    }

    @GetMapping("/recovery-packages/{id}/content")
    public ResponseEntity<StreamingResponseBody> content(@PathVariable UUID id, Authentication authentication) {
        access.requireCanManageRecoveryPackage(authentication, id);
        RecoveryContent content = service.content(id, authentication.getName());
        StreamingResponseBody body = output -> {
            try (var input = content.opener().open()) { input.transferTo(output); }
        };
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
            .contentLength(content.size()).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + content.filename() + "\"")
            .header("X-SnowOps-Payload-SHA256", content.sha256())
            .header("X-Content-Type-Options", "nosniff")
            .body(body);
    }

    @PostMapping("/recovery-packages/{id}/decision")
    public RecoveryPackageView decide(@PathVariable UUID id, @Valid @RequestBody RecoveryDecisionRequest request,
                                      Authentication authentication) {
        access.requireCanManageRecoveryPackage(authentication, id);
        return service.decide(id, request, authentication.getName());
    }

    @PostMapping("/recovery-packages/{id}/retention")
    public RecoveryPackageView retention(@PathVariable UUID id, @Valid @RequestBody RecoveryRetentionRequest request,
                                         Authentication authentication) {
        access.requireCanManageRecoveryPackage(authentication, id);
        return service.retention(id, request, authentication.getName());
    }
}
