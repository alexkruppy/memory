package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.AskRequest;
import com.enterprise.memory.app.api.dto.AskResponse;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.AskService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Ответы на вопросы сотрудников по корпоративной памяти с цитатами. */
@RestController
@RequestMapping("/api/v1/ask")
public class AskController {

    private final AskService askService;

    public AskController(AskService askService) {
        this.askService = askService;
    }

    @PostMapping
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        return askService.ask(TenantContext.tenantId(), request.question(),
                request.topK() == null ? 8 : request.topK(), request.freeStyleEnabled());
    }
}
