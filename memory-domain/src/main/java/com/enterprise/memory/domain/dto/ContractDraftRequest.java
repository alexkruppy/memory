package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Запрос на подготовку черновика договора. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record ContractDraftRequest(
        @JsonProperty("title") @Size(max = 300) String title,
        @JsonProperty("contractType") @NotBlank @Size(max = 100) String contractType,
        @JsonProperty("counterparty") @Size(max = 300) String counterparty,
        @JsonProperty("instructions") @Size(max = 4000) String instructions,
        @JsonProperty("requiredSections") List<String> requiredSections,
        @JsonProperty("topK") @Min(1) @Max(50) Integer topK) {

    public ContractDraftRequest {
        requiredSections = requiredSections == null ? List.of() : List.copyOf(requiredSections);
        topK = topK == null ? 10 : topK;
    }

    public String effectiveTitle() {
        return title == null || title.isBlank() ? "Договор (" + contractType + ")" : title;
    }
}
