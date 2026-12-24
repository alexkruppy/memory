package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.VoiceContractRequest;
import com.enterprise.memory.app.api.dto.VoiceTranscription;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.VoiceService;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

/** Голосовой ввод: распознавание и связка «голос → договор». */
@RestController
@RequestMapping("/api/v1/voice")
public class VoiceController {

    private final VoiceService voice;
    private final AuditService audit;

    public VoiceController(VoiceService voice, AuditService audit) {
        this.voice = voice;
        this.audit = audit;
    }

    @PostMapping(value = "/transcribe", consumes = "multipart/form-data")
    public ResponseEntity<VoiceTranscription> transcribe(@RequestParam("file") MultipartFile file,
                                                         @RequestParam(value = "sourceId", required = false) String sourceId,
                                                         @RequestParam(value = "language", required = false) String language,
                                                         @RequestParam(value = "transcript", required = false) String transcript) {
        Map<String, String> options = new LinkedHashMap<>();
        if (transcript != null && !transcript.isBlank()) {
            options.put("transcript", transcript);
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (java.io.IOException e) {
            throw new com.enterprise.memory.domain.error.MemoryException(
                    "INGESTION_ERROR", "Не удалось прочитать аудиофайл", e);
        }
        VoiceTranscription result = voice.transcribe(TenantContext.tenantId(), sourceId,
                data, file.getOriginalFilename(), file.getContentType(), language, options);
        audit.record("VOICE_TRANSCRIBE", "voice", result.contentId(), "SUCCESS", Map.of("model", result.model()));
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @PostMapping("/contract")
    public ResponseEntity<PipelineResult> contract(@Valid @RequestBody VoiceContractRequest request) {
        PipelineResult result = voice.toContract(TenantContext.tenantId(), request.sourceId(),
                request.text(), request.contract());
        audit.record("VOICE_CONTRACT", "contract", result.contentId() == null ? result.jobId() : result.contentId(),
                result.status().name(), Map.of("jobId", result.jobId()));
        return ResponseEntity.ok(result);
    }
}