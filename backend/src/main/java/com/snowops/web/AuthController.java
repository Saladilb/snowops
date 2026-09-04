package com.snowops.web;

import com.snowops.web.ApiModels.LoginRequest;
import com.snowops.common.ClientAddressResolver;
import com.snowops.web.ApiModels.UserView;
import com.snowops.web.ApiModels.UserMembershipView;
import com.snowops.data.UserAccessRepository;
import com.snowops.web.ApiModels.CsrfView;
import com.snowops.service.RateLimitService;
import com.snowops.service.UserManagementService;
import com.snowops.service.LoginProtectionService;
import com.snowops.web.ApiModels.OwnPasswordChangeRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository;
    private final UserAccessRepository repository;
    private final RateLimitService rateLimitService;
    private final UserManagementService userManagementService;
    private final int loginRateLimitPerMinute;
    private final int loginIpRateLimitPerMinute;
    private final int loginUsernameRateLimitPerMinute;
    private final LoginProtectionService loginProtection;
    private final ClientAddressResolver clientAddressResolver;

    public AuthController(AuthenticationManager authenticationManager,
                          SecurityContextRepository securityContextRepository,
                          UserAccessRepository repository,
                          RateLimitService rateLimitService,
                          UserManagementService userManagementService,
                          LoginProtectionService loginProtection,
                          ClientAddressResolver clientAddressResolver,
                          @Value("${snowops.rate-limit.login-per-minute:12}") int loginRateLimitPerMinute,
                          @Value("${snowops.rate-limit.login-ip-per-minute:30}") int loginIpRateLimitPerMinute,
                          @Value("${snowops.rate-limit.login-username-per-minute:12}") int loginUsernameRateLimitPerMinute) {
        this.authenticationManager = authenticationManager;
        this.securityContextRepository = securityContextRepository;
        this.repository = repository;
        this.rateLimitService = rateLimitService;
        this.userManagementService = userManagementService;
        this.loginProtection = loginProtection;
        this.clientAddressResolver = clientAddressResolver;
        this.loginRateLimitPerMinute = loginRateLimitPerMinute;
        this.loginIpRateLimitPerMinute = loginIpRateLimitPerMinute;
        this.loginUsernameRateLimitPerMinute = loginUsernameRateLimitPerMinute;
    }

    @PostMapping("/login")
    public UserView login(@Valid @RequestBody LoginRequest request,
                          HttpServletRequest servletRequest,
                          HttpServletResponse servletResponse) {
        String ip = clientAddressResolver.resolve(servletRequest);
        String username = request.username().trim().toLowerCase(Locale.ROOT);
        rateLimitService.checkStrict("login-ip", ip, loginIpRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkStrict("login-username", username, loginUsernameRateLimitPerMinute, Duration.ofMinutes(1));
        rateLimitService.checkStrict("login-combined", ip + ':' + username, loginRateLimitPerMinute, Duration.ofMinutes(1));
        loginProtection.assertAllowed(username);
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(username, request.password()));
        } catch (AuthenticationException exception) {
            loginProtection.recordFailure(username);
            LockSupport.parkNanos(Duration.ofMillis(250).toNanos());
            throw exception;
        }
        loginProtection.recordSuccess(username);
        var previousSession = servletRequest.getSession(false);
        if (previousSession != null) previousSession.invalidate();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, servletRequest, servletResponse);
        return view(authentication);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        if (request.getSession(false) != null) {
            request.getSession(false).invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    @GetMapping("/me")
    public UserView me(Authentication authentication) {
        return view(authentication);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeOwnPassword(@Valid @RequestBody OwnPasswordChangeRequest request,
                                  Authentication authentication) {
        userManagementService.changeOwnPassword(authentication.getName(), request.currentPassword(), request.newPassword());
    }

    @GetMapping("/csrf")
    public CsrfView csrf(CsrfToken csrfToken) {
        return new CsrfView(csrfToken.getToken());
    }


    private UserView view(Authentication authentication) {
        var memberships = repository.userMemberships(authentication.getName());
        return new UserView(
            authentication.getName(),
            memberships.stream().map(membership -> membership.getRole().name()).distinct().toList(),
            memberships.stream()
                .map(membership -> new UserMembershipView(
                    membership.getId(),
                    membership.getOrganization() == null ? null : membership.getOrganization().getId(),
                    membership.getSettlement() == null ? null : membership.getSettlement().getId(),
                    membership.getContractor() == null ? null : membership.getContractor().getId(),
                    membership.getRole(), membership.isActive()))
                .toList());
    }
}
