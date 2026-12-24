package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Факт, извлечённый LLM. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ExtractedFact(
        @JsonProperty("subject") @NotBlank @Size(max = 300) String subject,
        @JsonProperty("predicate") @NotBlank @Size(max = 200) String predicate,
        @JsonProperty("kind") String kind,
        @JsonProperty("object") @Size(max = 1000) String object,
        @JsonProperty("value") @Size(max = 500) String value,
        @JsonProperty("confidence") @DecimalMin("0.0") @DecimalMax("1.0") Double confidence,
        @JsonProperty("quote") @Size(max = 2000) String quote) {
}
