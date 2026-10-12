package com.enterprise.memory.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** Черновик договора, подготовленный агентом, со ссылками на источники. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ContractDraft(
        @JsonProperty("title") @NotBlank String title,
        @JsonProperty("contractType") String contractType,
        @JsonProperty("parties") List<String> parties,
        @JsonProperty("sections") @Valid List<ContractSection> sections,
        @JsonProperty("sources") List<SourceReference> sources,
        @JsonProperty("status") String status,
        @JsonProperty("model") String model,
        @JsonProperty("generatedAt") Instant generatedAt,
        @JsonProperty("warnings") List<String> warnings) {

    public ContractDraft {
        parties = parties == null ? List.of() : List.copyOf(parties);
        sections = sections == null ? List.of() : List.copyOf(sections);
        sources = sources == null ? List.of() : List.copyOf(sources);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        status = status == null ? "DRAFT" : status;
        generatedAt = generatedAt == null ? Instant.now() : generatedAt;
    }

    /** Секция договора с ссылками на факты-источники. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContractSection(
            @JsonProperty("heading") @NotBlank String heading,
            @JsonProperty("body") @NotBlank String body,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("factIds") List<String> factIds) {
        public ContractSection {
            citations = citations == null ? List.of() : List.copyOf(citations);
            factIds = factIds == null ? List.of() : List.copyOf(factIds);
        }
    }

    /** Ссылка на конкретное доказательство в источнике. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Citation(
            @JsonProperty("factId") String factId,
            @JsonProperty("sourceId") @NotBlank String sourceId,
            @JsonProperty("locator") String locator,
            @JsonProperty("quote") @Size(max = 1000) String quote) {
    }

    /** Ссылка на источник верхнего уровня. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SourceReference(
            @JsonProperty("sourceId") @NotBlank String sourceId,
            @JsonProperty("contentId") String contentId,
            @JsonProperty("type") String type,
            @JsonProperty("title") String title) {
    }
}
