package com.enterprise.memory.app.service;

import com.enterprise.memory.app.media.FfmpegAudioExtractor;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.orchestration.PipelineRequest;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.ingestion.IngestionService;
import com.enterprise.memory.orchestrator.PipelineOrchestrator;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Единая точка приёма контента для веб-интерфейса по всем каналам:
 * текст, документ, голос и видео. Контент нормализуется и сохраняется с корректным
 * типом источника, после чего прогоняется сквозной конвейер по извлечённому тексту.
 */
@Service
public class ChannelIngestService {

    private final IngestionService ingestion;
    private final ContentRepository contents;
    private final PipelineOrchestrator orchestrator;
    private final FfmpegAudioExtractor audioExtractor;

    public ChannelIngestService(IngestionService ingestion, ContentRepository contents,
                                PipelineOrchestrator orchestrator, FfmpegAudioExtractor audioExtractor) {
        this.ingestion = ingestion;
        this.contents = contents;
        this.orchestrator = orchestrator;
        this.audioExtractor = audioExtractor;
    }

    public PipelineResult ingestText(String tenantId, String sourceId, String title, String text, String language,
                                     Map<String, String> metadata, ContractDraftRequest contract,
                                     boolean buildContract) {
        NormalizedContent normalized = ingestion.ingestText(tenantId, sourceId, title, text, language, metadata);
        return persistAndRun(normalized, "text", contract, buildContract);
    }

    public PipelineResult ingestDocument(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] bytes, String title, String language, Map<String, String> metadata,
                                         ContractDraftRequest contract, boolean buildContract) {
        NormalizedContent normalized = ingestion.ingestBytes(tenantId, sourceId, filename, contentType, bytes,
                title, language, metadata, Map.of());
        return persistAndRun(normalized, "document", contract, buildContract);
    }

    public PipelineResult ingestVoice(String tenantId, String sourceId, String filename, String contentType,
                                      byte[] bytes, String language, Map<String, String> options,
                                      ContractDraftRequest contract, boolean buildContract) {
        return ingestVoice(tenantId, sourceId, filename, contentType, bytes, null, language, options,
                contract, buildContract);
    }

    public PipelineResult ingestVoice(String tenantId, String sourceId, String filename, String contentType,
                                      byte[] bytes, String title, String language, Map<String, String> options,
                                      ContractDraftRequest contract, boolean buildContract) {
        NormalizedContent normalized = ingestion.ingestAudio(tenantId, sourceId, filename, contentType, bytes,
                title, language, options);
        return persistAndRun(normalized, "voice", contract, buildContract);
    }

    public PipelineResult ingestVideo(String tenantId, String sourceId, String filename, String contentType,
                                      byte[] bytes, String language, Map<String, String> options,
                                      ContractDraftRequest contract, boolean buildContract) {
        return ingestVideo(tenantId, sourceId, filename, contentType, bytes, null, language, options,
                contract, buildContract);
    }

    public PipelineResult ingestVideo(String tenantId, String sourceId, String filename, String contentType,
                                      byte[] bytes, String title, String language, Map<String, String> options,
                                      ContractDraftRequest contract, boolean buildContract) {
        byte[] wav = audioExtractor.extractWavMono16k(bytes, filename);
        Map<String, String> merged = new LinkedHashMap<>();
        if (options != null) {
            merged.putAll(options);
        }
        merged.put("originalFilename", filename == null ? "" : filename);
        merged.put("sourceContentType", contentType == null ? "" : contentType);
        NormalizedContent normalized = ingestion.ingestAudio(tenantId, sourceId, wavName(filename), "audio/wav",
                wav, title, language, merged);
        return persistAndRun(normalized, "video", contract, buildContract);
    }

    public PipelineResult reprocess(String tenantId, String contentId) {
        NormalizedContent content = contents.find(tenantId, contentId)
                .orElseThrow(() -> new MemoryException("CONTENT_NOT_FOUND",
                        "Content not found: " + contentId));
        return orchestrator.run(new PipelineRequest(
                content.tenantId(), content.sourceId(), content.sourceType(), content.title(), content.text(),
                content.metadata(), null, false, true), content);
    }

    private PipelineResult persistAndRun(NormalizedContent normalized, String channel,
                                         ContractDraftRequest contract, boolean buildContract) {
        Map<String, String> metadata = new LinkedHashMap<>(normalized.metadata());
        metadata.put("channel", channel);
        NormalizedContent stored = new NormalizedContent(
                normalized.contentId(), normalized.tenantId(), normalized.sourceId(), normalized.sourceType(),
                normalized.title(), normalized.text(), normalized.language(), normalized.createdAt(),
                metadata, normalized.segments());
        contents.save(stored);
        // Run pipeline with pre-ingested content to preserve source-aware segments (text/audio/video).
        return orchestrator.run(new PipelineRequest(
                normalized.tenantId(), normalized.sourceId(), normalized.sourceType(),
                normalized.title(), normalized.text(), metadata, contract, buildContract, false), stored);
    }

    private static String wavName(String filename) {
        if (filename == null || filename.isBlank()) {
            return "video.wav";
        }
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        return base + ".wav";
    }
}
