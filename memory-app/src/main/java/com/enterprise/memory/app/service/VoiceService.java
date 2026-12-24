package com.enterprise.memory.app.service;

import com.enterprise.memory.app.api.dto.VoiceTranscription;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.ingestion.IngestionService;
import com.enterprise.memory.orchestrator.PipelineOrchestrator;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Голосовой сценарий: распознавание речи и связка «голос → черновик договора»
 * через сквозной конвейер. Транскрипция сохраняется в память контента,
 * тенант всегда берётся из API-ключа.
 */
@Service
public class VoiceService {

    private final IngestionService ingestion;
    private final SpeechToTextPort stt;
    private final ContentRepository contents;
    private final PipelineOrchestrator orchestrator;

    public VoiceService(IngestionService ingestion, SpeechToTextPort stt, ContentRepository contents,
                        PipelineOrchestrator orchestrator) {
        this.ingestion = ingestion;
        this.stt = stt;
        this.contents = contents;
        this.orchestrator = orchestrator;
    }

    public VoiceTranscription transcribe(String tenantId, String sourceId, byte[] audio, String filename,
                                         String contentType, String languageHint, Map<String, String> options) {
        NormalizedContent content = ingestion.ingestBytes(
                tenantId, sourceId == null ? "voice-" + System.currentTimeMillis() : sourceId,
                filename == null ? "voice-recording.webm" : filename,
                contentType == null ? "audio/webm" : contentType,
                audio == null ? new byte[0] : audio,
                "Голосовая заметка", languageHint, Map.of(),
                options == null ? Map.of() : options);
        contents.save(content);
        return new VoiceTranscription(content.text(), stt.providerId(), content.contentId());
    }

    public PipelineResult toContract(String tenantId, String sourceId, String text,
                                     ContractDraftRequest contractRequest) {
        PipelineRequest request = new PipelineRequest(
                tenantId, sourceId, SourceType.TEXT,
                contractRequest != null ? contractRequest.effectiveTitle() : "Голосовой договор",
                text == null ? "" : text, Map.of(),
                contractRequest, true, true);
        return orchestrator.run(request);
    }
}