package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Структурированный вывод LLM по задаче извлечения знаний.
 * Десериализуется строго (неизвестные поля запрещены) и валидируется в Java.
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ExtractionPayload(
        @JsonProperty("language") String language,
        @JsonProperty("summary") @Size(max = 2000) String summary,
        @JsonProperty("entities") @Valid List<ExtractedEntity> entities,
        @JsonProperty("facts") @Valid List<ExtractedFact> facts,
        @JsonProperty("relations") @Valid List<ExtractedRelation> relations,
        @JsonProperty("warnings") List<String> warnings) {

    public ExtractionPayload {
        entities = entities == null ? List.of() : List.copyOf(entities);
        facts = facts == null ? List.of() : List.copyOf(facts);
        relations = relations == null ? List.of() : List.copyOf(relations);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
