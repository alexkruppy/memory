package com.enterprise.memory.app.api;

import com.enterprise.memory.app.api.dto.IngestTextRequest;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.service.ChannelIngestService;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.ai.parse.JsonSupport;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.orchestration.PipelineResult;
import com.enterprise.memory.domain.port.ContentRepository;
import com.enterprise.memory.ingestion.IngestionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import com.fasterxml.jackson.core.type.TypeReference;

import java.util.List;
import java.util.Map;

/** Контент: приём текста и файлов (PDF/DOCX/аудио), просмотр истории. */
@RestController
@RequestMapping("/api/v1/content")
public class ContentController {

    private final IngestionService ingestion;
    private final ContentRepository contents;
    private final ChannelIngestService channelIngest;
    private final AuditService audit;

    public ContentController(IngestionService ingestion, ContentRepository contents,
                             ChannelIngestService channelIngest, AuditService audit) {
        this.ingestion = ingestion;
        this.contents = contents;
        this.channelIngest = channelIngest;
        this.audit = audit;
    }

    @GetMapping
    public List<NormalizedContent> list(@RequestParam(defaultValue = "50") int limit) {
        return contents.findAll(TenantContext.tenantId(), limit);
    }

    @GetMapping("/{contentId}")
    public NormalizedContent get(@PathVariable String contentId) {
        return contents.find(TenantContext.tenantId(), contentId)
                .orElseThrow(() -> new MemoryException("CONTENT_NOT_FOUND", "Контент не найден: " + contentId));
    }

    @PostMapping("/{contentId}/reprocess")
    public ResponseEntity<PipelineResult> reprocess(@PathVariable String contentId) {
        PipelineResult result = channelIngest.reprocess(TenantContext.tenantId(), contentId);
        audit.record("CONTENT_REPROCESS", "content", contentId, result.status().name(),
                Map.of("jobId", result.jobId()));
        return ResponseEntity.ok(result);
    }

    @PostMapping
    public ResponseEntity<NormalizedContent> ingestText(@Valid @RequestBody IngestTextRequest request) {
        NormalizedContent content = ingestion.ingestText(
                TenantContext.tenantId(), request.sourceId(), request.title(), request.text(),
                request.language(), request.metadata());
        contents.save(content);
        audit.record("CONTENT_INGEST", "content", content.contentId(), "SUCCESS",
                Map.of("sourceId", request.sourceId()));
        return ResponseEntity.status(HttpStatus.CREATED).body(content);
    }

    @PostMapping(value = "/file", consumes = "multipart/form-data")
    public ResponseEntity<NormalizedContent> ingestFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam("sourceId") String sourceId,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "metadata", required = false) String metadataJson) {
        byte[] data;
        try {
            data = file.getBytes();
        } catch (java.io.IOException e) {
            throw new MemoryException("INGESTION_ERROR", "Не удалось прочитать файл: " + file.getOriginalFilename(), e);
        }
        NormalizedContent content = ingestion.ingestBytes(
                TenantContext.tenantId(), sourceId, file.getOriginalFilename() == null ? "file" : file.getOriginalFilename(),
                file.getContentType(),
                data, title, language, parseMetadata(metadataJson), Map.of());
        contents.save(content);
        audit.record("CONTENT_INGEST", "content", content.contentId(), "SUCCESS",
                Map.of("sourceId", sourceId, "fileName", file.getOriginalFilename()));
        return ResponseEntity.status(HttpStatus.CREATED).body(content);
    }

    private Map<String, String> parseMetadata(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = JsonSupport.mapper().readValue(json, new TypeReference<Map<String, String>>() {
            });
            return parsed == null ? Map.of() : parsed;
        } catch (Exception e) {
            return Map.of();
        }
    }
}