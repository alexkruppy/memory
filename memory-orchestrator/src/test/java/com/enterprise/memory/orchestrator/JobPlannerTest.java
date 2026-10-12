package com.enterprise.memory.orchestrator;

import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PlanStep;
import com.enterprise.memory.domain.orchestration.StepType;
import com.enterprise.memory.domain.model.SourceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JobPlannerTest {

    private final JobPlanner planner = new JobPlanner();

    @Test
    @DisplayName("План без договора содержит шаги приёма-памяти")
    void planWithoutDraft() {
        PipelineRequest request = PipelineRequest.text("t1", "src-1", "t", "text");
        List<PlanStep> steps = planner.plan(request);
        assertThat(steps).extracting(PlanStep::type)
                .containsExactly(StepType.INGEST, StepType.INTERPRET, StepType.PERSIST, StepType.INDEX);
    }

    @Test
    @DisplayName("План с запросом договора добавляет поиск и черновик")
    void planWithDraft() {
        PipelineRequest request = new PipelineRequest("t1", "src-1", SourceType.TEXT, "t", "text", Map.of(),
                new ContractDraftRequest("Договор", "поставка", null, null, List.of(), 10), true, true);
        List<PlanStep> steps = planner.plan(request);
        assertThat(steps).extracting(PlanStep::type)
                .containsExactly(StepType.INGEST, StepType.INTERPRET, StepType.PERSIST, StepType.INDEX,
                        StepType.RETRIEVE, StepType.DRAFT);
        assertThat(steps).allSatisfy(s -> assertThat(s.description()).isNotBlank());
    }
}