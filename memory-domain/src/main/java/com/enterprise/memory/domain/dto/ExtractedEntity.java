package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/** Сущность, извлечённая LLM. Поле kind нормализуется и проверяется в Java. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ExtractedEntity(
        @JsonProperty("name") @NotBlank @Size(max = 300) String name,
        @JsonProperty("kind") String kind,
        @JsonProperty("aliases") List<String> aliases,
        @JsonProperty("attributes") Map<String, String> attributes,
        @JsonProperty("confidence") @DecimalMin("0.0") @DecimalMax("1.0") Double confidence,
        @JsonProperty("quote") @Size(max = 2000) String quote) {

    public ExtractedEntity {
        aliases = aliases == null ? List.of() : List.copyOf(aliases);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }
}
