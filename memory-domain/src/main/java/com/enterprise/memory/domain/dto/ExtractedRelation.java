package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Связь между сущностями, извлечённая LLM. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ExtractedRelation(
        @JsonProperty("from") @NotBlank @Size(max = 300) String from,
        @JsonProperty("to") @NotBlank @Size(max = 300) String to,
        @JsonProperty("kind") String kind,
        @JsonProperty("confidence") @DecimalMin("0.0") @DecimalMax("1.0") Double confidence,
        @JsonProperty("quote") @Size(max = 2000) String quote) {
}
