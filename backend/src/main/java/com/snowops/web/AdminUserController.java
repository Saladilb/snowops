package com.snowops.web;

import com.snowops.security.AccessControlService;
import com.snowops.service.UserManagementService;
import com.snowops.web.ApiModels.ChangePasswordRequest;
import com.snowops.web.ApiModels.CreateMembershipRequest;
import com.snowops.web.ApiModels.CreateUserRequest;
import com.snowops.web.ApiModels.SetUserActiveRequest;
import com.snowops.web.ApiModels.SetMembershipActiveRequest;
import com.snowops.web.ApiModels.UserAdminView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {
    private final UserManagementService service;
    private final AccessControlService access;

    public AdminUserController(UserManagementService service, AccessControlService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public List<UserAdminView> list(Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserAdminView create(@Valid @RequestBody CreateUserRequest request, Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.create(request, authentication.getName());
    }

    @PostMapping("/{id}/memberships")
    @ResponseStatus(HttpStatus.CREATED)
    public UserAdminView membership(@PathVariable UUID id,
                                    @Valid @RequestBody CreateMembershipRequest request,
                                    Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.addMembership(id, request, authentication.getName());
    }

    @PatchMapping("/{id}/memberships/{membershipId}/active")
    public UserAdminView membershipActive(@PathVariable UUID id,
                                          @PathVariable UUID membershipId,
                                          @RequestBody SetMembershipActiveRequest request,
                                          Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.setMembershipActive(id, membershipId, request.active(), authentication.getName());
    }

    @PatchMapping("/{id}/password")
    public UserAdminView password(@PathVariable UUID id,
                                  @Valid @RequestBody ChangePasswordRequest request,
                                  Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.changePassword(id, request.password(), authentication.getName());
    }

    @PatchMapping("/{id}/active")
    public UserAdminView active(@PathVariable UUID id,
                                @RequestBody SetUserActiveRequest request,
                                Authentication authentication) {
        access.requireSystemAdmin(authentication);
        return service.setActive(id, request.active(), authentication.getName());
    }
}
