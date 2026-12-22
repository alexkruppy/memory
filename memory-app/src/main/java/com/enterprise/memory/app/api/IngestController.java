package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.ChannelTextRequest;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.ChannelIngestService;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/**
 * Приём контента веб-интерфейсом по каналам: текст, документ, голос, видео.
 * Каждый канал нормализует вход и запускает сквозной конвейер, возвращая его результат.
 * Тенант всегда берётся из аутентификации (JWT или API-ключ), а не из запроса.
 */
@RestController
@RequestMapping("/api/v1/ingest")
public class IngestController {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChannelIngestService ingest;
    private final AuditService audit;

    public IngestController(ChannelIngestService ingest, AuditService audit) {
        this.ingest = ingest;
        this.audit = audit;
    }

    @PostMapping("/text")
    public ResponseEntity<PipelineResult> text(@Valid @RequestBody ChannelTextRequest request) {
        String tenantId = TenantContext.tenantId();
        String sourceId = defaultSourceId(request.sourceId(), "text");
        PipelineResult result = ingest.ingestText(tenantId, sourceId, request.title(), request.text(),
                request.language(), request.metadata(), request.contract(), request.buildContract());
        audit.record("INGEST_TEXT", "content", sourceId, result.status().name(),
                Map.of("contentId", String.valueOf(result.contentId()), "channel", "text"));
        return ResponseEntity.ok(result);
    }

    @PostMapping(value = "/document", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PipelineResult> document(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceId", required = false) String sourceId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "buildContract", required = false) Boolean buildContract,
            @RequestParam(value = "contract", required = false) String contract) throws IOException {
        String tenantId = TenantContext.tenantId();
        String sid = defaultSourceId(sourceId, "doc");
        PipelineResult result = ingest.ingestDocument(tenantId, sid, file.getOriginalFilename(),
                file.getContentType(), bytesOf(file), title, languageOr(language), Map.of(),
                parseContract(contract), Boolean.TRUE.equals(buildContract));
        audit.record("INGEST_DOCUMENT", "content", sid, result.status().name(),
                Map.of("contentId", String.valueOf(result.contentId()), "channel", "document"));
        return ResponseEntity.ok(result);
    }

    @PostMapping(value = "/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PipelineResult> voice(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceId", required = false) String sourceId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "buildContract", required = false) Boolean buildContract,
            @RequestParam(value = "contract", required = false) String contract) throws IOException {
        String tenantId = TenantContext.tenantId();
        String sid = defaultSourceId(sourceId, "voice");
        PipelineResult result = ingest.ingestVoice(tenantId, sid, file.getOriginalFilename(),
                file.getContentType(), bytesOf(file), title, languageOr(language), Map.of(),
                parseContract(contract), Boolean.TRUE.equals(buildContract));
        audit.record("INGEST_VOICE", "content", sid, result.status().name(),
                Map.of("contentId", String.valueOf(result.contentId()), "channel", "voice"));
        return ResponseEntity.ok(result);
    }

    @PostMapping(value = "/video", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PipelineResult> video(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "sourceId", required = false) String sourceId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "buildContract", required = false) Boolean buildContract,
            @RequestParam(value = "contract", required = false) String contract) throws IOException {
        String tenantId = TenantContext.tenantId();
        String sid = defaultSourceId(sourceId, "video");
        PipelineResult result = ingest.ingestVideo(tenantId, sid, file.getOriginalFilename(),
                file.getContentType(), bytesOf(file), title, languageOr(language), Map.of(),
                parseContract(contract), Boolean.TRUE.equals(buildContract));
        audit.record("INGEST_VIDEO", "content", sid, result.status().name(),
                Map.of("contentId", String.valueOf(result.contentId()), "channel", "video"));
        return ResponseEntity.ok(result);
    }

    private static byte[] bytesOf(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new MemoryException("VALIDATION_FAILED", "Файл не передан или пуст");
        }
        return file.getBytes();
    }

    private static ContractDraftRequest parseContract(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, ContractDraftRequest.class);
        } catch (IOException e) {
            throw new MemoryException("VALIDATION_FAILED", "Некорректный contract JSON: " + e.getMessage());
        }
    }

    private static String defaultSourceId(String sourceId, String prefix) {
        return sourceId == null || sourceId.isBlank() ? prefix + "-" + System.currentTimeMillis() : sourceId;
    }

    private static String languageOr(String language) {
        return language == null || language.isBlank() ? "ru" : language;
    }
}
