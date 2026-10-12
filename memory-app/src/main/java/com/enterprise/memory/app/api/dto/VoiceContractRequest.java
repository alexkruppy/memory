package com.enterprise.memory.app.api.dto;

import com.enterprise.memory.domain.dto.ContractDraftRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Голосовой ввод: расшифрованная речь + запрос черновика. */
public record VoiceContractRequest(
        @NotBlank @Size(max = 128) String sourceId,
        @NotBlank String text,
        ContractDraftRequest contract) {
}