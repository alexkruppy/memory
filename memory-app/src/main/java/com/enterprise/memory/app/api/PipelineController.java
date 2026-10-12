package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.PipelineRequestDto;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.orchestrator.PipelineOrchestrator;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Сквозной сценарий: принять → понять → запомнить → проиндексировать → найти → черновик. */
@RestController
@RequestMapping("/api/v1/pipeline")
public class PipelineController {

    private final PipelineOrchestrator orchestrator;
    private final AuditService audit;

    public PipelineController(PipelineOrchestrator orchestrator, AuditService audit) {
        this.orchestrator = orchestrator;
        this.audit = audit;
    }

    @PostMapping
    public ResponseEntity<PipelineResult> run(@Valid @RequestBody PipelineRequestDto request) {
        String tenantId = TenantContext.tenantId();
        PipelineResult result = orchestrator.run(new PipelineRequest(
                tenantId,
                request.sourceId() == null ? "pipeline-" + System.currentTimeMillis() : request.sourceId(),
                request.sourceType(),
                request.title(),
                request.text() == null ? "" : request.text(),
                request.metadata(),
                request.contract(),
                request.buildContract(),
                request.persist()));
        audit.record("PIPELINE_RUN", "pipeline", result.jobId(), result.status().name(),
                Map.of("contentId", result.contentId(), "steps", result.steps().size()));
        return ResponseEntity.ok(result);
    }
}