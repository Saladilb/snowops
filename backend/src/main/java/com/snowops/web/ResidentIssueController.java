package com.snowops.web;

import com.snowops.common.ClientAddressResolver;
import com.snowops.common.DomainEnums.ResidentIssueType;
import com.snowops.common.ListLimits;
import com.snowops.security.AccessControlService;
import com.snowops.service.RateLimitService;
import com.snowops.service.ResidentIssueService;
import com.snowops.service.ResidentIssueService.PhotoContent;
import com.snowops.web.ResidentIssueApiModels.ResidentIssuePublicationReviewRequest;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueUpdateRequest;
import com.snowops.web.ResidentIssueApiModels.ResidentIssueView;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunPreview;
import com.snowops.web.ResidentIssueApiModels.ResidentRepeatRunRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

@RestController
public class ResidentIssueController {
    private final ResidentIssueService service;
    private final AccessControlService access;
    private final RateLimitService rateLimit;
    private final ClientAddressResolver addresses;
    private final int publicPerHour;

    public ResidentIssueController(ResidentIssueService service,
                                   AccessControlService access,
                                   RateLimitService rateLimit,
                                   ClientAddressResolver addresses,
                                   @Value("${snowops.rate-limit.resident-issues-per-hour:12}") int publicPerHour) {
        this.service = service;
        this.access = access;
        this.rateLimit = rateLimit;
        this.addresses = addresses;
        this.publicPerHour = Math.max(1, publicPerHour);
    }

    @PostMapping(value = "/public/settlements/{slug}/issues", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResidentIssueView createPublic(@PathVariable String slug,
                                          @RequestParam UUID roadSegmentId,
                                          @RequestParam ResidentIssueType type,
                                          @RequestParam String description,
                                          @RequestPart(name = "photo", required = false) MultipartFile photo,
                                          HttpServletRequest request) {
        String ip = addresses.resolve(request);
        rateLimit.checkStrict("resident-issue-create", ip + ':' + slug, publicPerHour, Duration.ofHours(1));
        return service.createPublic(slug, roadSegmentId, type, description, photo);
    }

    @GetMapping("/public/settlements/{slug}/issues/{code}")
    public ResidentIssueView publicStatus(@PathVariable String slug, @PathVariable String code,
                                          HttpServletRequest request) {
        String ip = addresses.resolve(request);
        rateLimit.checkOperational("resident-issue-status", ip, 120, Duration.ofMinutes(1));
        return service.publicStatus(slug, code);
    }

    @GetMapping("/public/issues/{code}/photo")
    public ResponseEntity<Resource> publicPhoto(@PathVariable String code, HttpServletRequest request) {
        String ip = addresses.resolve(request);
        rateLimit.checkOperational("resident-issue-photo", ip, 60, Duration.ofMinutes(1));
        return photo(service.photo(code, true));
    }

    @GetMapping("/api/settlements/{settlementId}/resident-issues")
    public List<ResidentIssueView> list(@PathVariable UUID settlementId,
                                        @RequestParam(required = false) Integer limit,
                                        Authentication authentication) {
        access.requireCanViewSettlement(authentication, settlementId);
        return service.listAdmin(settlementId, ListLimits.resolve(limit, 100, 500));
    }

    @PatchMapping("/api/resident-issues/{id}")
    public ResidentIssueView update(@PathVariable UUID id,
                                    @Valid @RequestBody ResidentIssueUpdateRequest request,
                                    Authentication authentication) {
        UUID settlementId = service.settlementId(id);
        access.requireCanManageSettlement(authentication, settlementId);
        return service.update(id, request, access.username(authentication));
    }

    @PostMapping("/api/resident-issues/{id}/repeat-run/preview")
    public ResidentRepeatRunPreview repeatRunPreview(@PathVariable UUID id,
                                                      @Valid @RequestBody(required = false) ResidentRepeatRunRequest request,
                                                      Authentication authentication) {
        UUID settlementId = service.settlementId(id);
        access.requireCanManageSettlement(authentication, settlementId);
        return service.previewRepeatRun(id, request);
    }

    @PostMapping("/api/resident-issues/{id}/repeat-run")
    public ResidentIssueView repeatRun(@PathVariable UUID id,
                                       @Valid @RequestBody(required = false) ResidentRepeatRunRequest request,
                                       Authentication authentication) {
        UUID settlementId = service.settlementId(id);
        access.requireCanManageSettlement(authentication, settlementId);
        return service.createRepeatRun(id, request, access.username(authentication));
    }

    @PatchMapping("/api/resident-issues/{id}/publication-review")
    public ResidentIssueView publicationReview(@PathVariable UUID id,
                                               @Valid @RequestBody ResidentIssuePublicationReviewRequest request,
                                               Authentication authentication) {
        UUID settlementId = service.settlementId(id);
        access.requireCanManageSettlement(authentication, settlementId);
        return service.reviewPublication(id, request, access.username(authentication));
    }

    @GetMapping("/api/resident-issues/{code}/photo")
    public ResponseEntity<Resource> adminPhoto(@PathVariable String code, Authentication authentication) {
        UUID settlementId = service.settlementIdByCode(code);
        access.requireCanViewSettlement(authentication, settlementId);
        return photo(service.photo(code, false));
    }

    private ResponseEntity<Resource> photo(PhotoContent content) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.mimeType()))
            .contentLength(content.size())
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"resident-issue-" + content.code() + "\"")
            .header("X-Content-Type-Options", "nosniff")
            .body(content.resource());
    }
}
