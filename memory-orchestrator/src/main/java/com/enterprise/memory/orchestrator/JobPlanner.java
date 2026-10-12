package com.enterprise.memory.orchestrator;

import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PlanStep;
import com.enterprise.memory.domain.orchestration.StepType;

import java.util.ArrayList;
import java.util.List;

/**
 * Планировщик сквозного сценария. Всегда выполняются шаги приёма, интерпретации,
 * сохранения и индексации; поиск и черновик договора планируются только когда
 * запрос просит подготовить договор (иначе конвейер ограничивается «принять и запомнить»).
 */
public class JobPlanner {

    public List<PlanStep> plan(PipelineRequest request) {
        List<PlanStep> steps = new ArrayList<>();
        steps.add(PlanStep.of(0, StepType.INGEST, "Приём и нормализация контента"));
        steps.add(PlanStep.of(1, StepType.INTERPRET, "Извлечение и валидация знаний"));
        steps.add(PlanStep.of(2, StepType.PERSIST, "Сохранение сущностей, фактов и связей"));
        steps.add(PlanStep.of(3, StepType.INDEX, "Векторная индексация знаний"));
        if (request.buildContract() && request.contractRequest() != null) {
            steps.add(PlanStep.of(4, StepType.RETRIEVE,
                    "Гибридный поиск фактов по запросу договора"));
            steps.add(PlanStep.of(5, StepType.DRAFT, "Подготовка черновика договора"));
        }
        return steps;
    }
}