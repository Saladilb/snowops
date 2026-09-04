package com.snowops.web;

import com.snowops.common.ClientAddressResolver;
import com.snowops.common.ListLimits;
import com.snowops.common.DomainEnums.EvidenceMediaType;
import com.snowops.common.SecretBucket;
import com.snowops.service.EvidenceService;
import com.snowops.service.DriverWebSessionService;
import com.snowops.service.RateLimitService;
import com.snowops.security.AccessControlService;
import com.snowops.service.EvidenceService.MediaContent;
import com.snowops.web.ApiModels.EvidenceMediaView;
import com.snowops.web.ApiModels.EvidenceModerationRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
public class EvidenceController {
    private final EvidenceService service;
    private final AccessControlService access;
    private final DriverWebSessionService driverSessions;
    private final RateLimitService rateLimitService;
    private final int driverRateLimitPerMinute;
    private final int publicRateLimitPerMinute;
    private final ClientAddressResolver clientAddressResolver;

    public EvidenceController(EvidenceService service,
                              AccessControlService access,
                              DriverWebSessionService driverSessions,
                              RateLimitService rateLimitService,
                              ClientAddressResolver clientAddressResolver,
                              @Value("${snowops.rate-limit.driver-per-minute:180}") int driverRateLimitPerMinute,
                              @Value("${snowops.rate-limit.public-per-minute:120}") int publicRateLimitPerMinute) {
        this.service = service;
        this.access = access;
        this.driverSessions = driverSessions;
        this.rateLimitService = rateLimitService;
        this.clientAddressResolver = clientAddressResolver;
        this.driverRateLimitPerMinute = driverRateLimitPerMinute;
        this.publicRateLimitPerMinute = publicRateLimitPerMinute;
    }

    @PostMapping(value = "/api/driver/session/evidence", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public EvidenceMediaView uploadSession(
                                    @CookieValue(name = DriverWebSessionService.COOKIE_NAME, required = false) String cookie,
                                    @RequestPart("file") MultipartFile file,
                                    @RequestParam EvidenceMediaType mediaType,
                                    @RequestParam Instant capturedAt,
                                    @RequestParam(required = false) Double lat,
                                    @RequestParam(required = false) Double lon,
                                    @RequestParam(required = false) Double accuracyM,
                                    @RequestParam(required = false) Integer durationSeconds,
                                    HttpServletRequest servletRequest) {
        checkCookieRate(cookie, servletRequest);
        return service.uploadSession(driverSessions.resolveId(cookie), file, mediaType, capturedAt, lat, lon,
            accuracyM, durationSeconds, com.snowops.common.DomainEnums.EvidenceCaptureSource.PHONE_WEB);
    }


    @GetMapping("/api/work-sessions/{sessionId}/evidence")
    public List<EvidenceMediaView> list(@PathVariable UUID sessionId,
                                        @RequestParam(required = false) Integer limit,
                                        Authentication authentication) {
        access.requireCanViewWorkSession(authentication, sessionId);
        return service.list(sessionId, ListLimits.resolve(limit, 100, 500));
    }

    @PatchMapping("/api/evidence/{id}")
    public EvidenceMediaView moderate(@PathVariable UUID id, @Valid @RequestBody EvidenceModerationRequest request,
                                      Authentication authentication) {
        access.requireCanManageEvidence(authentication, id);
        return service.moderate(id, request, access.username(authentication));
    }

    @GetMapping("/api/evidence/{id}/content")
    public ResponseEntity<Resource> adminContent(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewEvidence(authentication, id);
        return response(service.adminContent(id));
    }

    @GetMapping("/public/evidence/{id}/content")
    public ResponseEntity<Resource> publicContent(@PathVariable UUID id, HttpServletRequest request) {
        String ip = clientAddressResolver.resolve(request);
        rateLimitService.checkOperational("public-ip", ip, publicRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkStrict("public-evidence", ip + ':' + id,
            publicRateLimitPerMinute, Duration.ofMinutes(1));
        return response(service.publicContent(id));
    }

    private void checkCookieRate(String cookie, HttpServletRequest request) {
        String ip = clientAddressResolver.resolve(request);
        rateLimitService.checkOperational("driver-session-ip", ip, driverRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkStrict("driver-evidence-session", ip + ':' + SecretBucket.fingerprint(cookie),
            driverRateLimitPerMinute, Duration.ofMinutes(1));
    }

    private ResponseEntity<Resource> response(MediaContent content) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(content.mimeType()))
            .contentLength(content.size())
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + content.filename() + "\"")
            .header("X-Content-Type-Options", "nosniff")
            .body(content.resource());
    }
}
