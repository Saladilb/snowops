package com.snowops.web;

import com.snowops.security.AccessControlService;
import com.snowops.service.WorkSessionQueryService;
import com.snowops.web.ApiModels.ContractorSessionView;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/contractor/work-sessions")
public class ContractorController {
    private final WorkSessionQueryService service;
    private final AccessControlService access;

    public ContractorController(WorkSessionQueryService service, AccessControlService access) {
        this.service = service;
        this.access = access;
    }

    @GetMapping
    public List<ContractorSessionView> list(Authentication authentication) {
        return service.contractorSessions(access.username(authentication));
    }

    @GetMapping("/{id}")
    public ContractorSessionView get(@PathVariable UUID id, Authentication authentication) {
        access.requireCanViewContractorWorkSession(authentication, id);
        return service.contractorSession(id);
    }
}
