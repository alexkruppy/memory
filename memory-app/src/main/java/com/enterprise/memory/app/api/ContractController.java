package com.enterprise.memory.app.api;

import com.enterprise.memory.app.export.ContractDraftExporter;
import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.app.support.AuditService;
import com.enterprise.memory.contract.ContractAgent;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.dto.ContractDraftRequest;
import com.enterprise.memory.domain.error.MemoryException;
import com.enterprise.memory.domain.port.DraftRepository;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Черновики договоров: подготовка на основе подтверждённых фактов памяти с цитатами. */
@RestController
@RequestMapping("/api/v1/contract")
public class ContractController {

    private final ContractAgent contractAgent;
    private final HybridRetrievalService retrieval;
    private final DraftRepository drafts;
    private final AuditService audit;
    private final ContractDraftExporter exporter;

    public ContractController(ContractAgent contractAgent, HybridRetrievalService retrieval,
                              DraftRepository drafts, AuditService audit, ContractDraftExporter exporter) {
        this.contractAgent = contractAgent;
        this.retrieval = retrieval;
        this.drafts = drafts;
        this.audit = audit;
        this.exporter = exporter;
    }

    @PostMapping("/draft")
    public ResponseEntity<ContractDraft> draft(@Valid @RequestBody ContractDraftRequest request) {
        String tenantId = TenantContext.tenantId();
        RetrievalQuery query = toQuery(request);
        RetrievalResult result = retrieval.search(tenantId, query);
        ContractDraft draft = contractAgent.draft(tenantId, request, result);
        audit.record("CONTRACT_DRAFT", "contract", draft.title(), "SUCCESS",
                Map.of("contractType", request.contractType(), "sections", draft.sections().size()));
        return ResponseEntity.ok(draft);
    }

    @GetMapping("/drafts")
    public List<ContractDraft> drafts(@RequestParam(defaultValue = "20") int limit) {
        return drafts.findAll(TenantContext.tenantId(), limit);
    }

    @GetMapping("/drafts/{draftId}")
    public ContractDraft draftById(@PathVariable String draftId) {
        return drafts.find(TenantContext.tenantId(), draftId)
                .orElseThrow(() -> new MemoryException("DRAFT_NOT_FOUND", "Черновик не найден: " + draftId));
    }

    /**
     * Экспорт черновика в файл с выбором формата (docx, pdf, md, txt).
     * Принимает тело черновика (как его вернули {@code /draft} или {@code /drafts}),
     * источники и цитаты попадают в отдельное приложение в конце документа.
     */
    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue = "docx") String format,
                                         @RequestBody ContractDraft draft) {
        ContractDraftExporter.Format fmt = ContractDraftExporter.Format.from(format);
        byte[] body = exporter.export(draft, fmt);
        String filename = ContractDraftExporter.safeFileName(draft) + "." + fmt.extension();
        audit.record("CONTRACT_EXPORT", "contract", draft.title(), "SUCCESS",
                Map.of("format", fmt.name().toLowerCase(Locale.ROOT), "bytes", body.length));
        String disposition = ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8)
                .build().toString();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .contentType(MediaType.parseMediaType(fmt.mediaType()))
                .body(body);
    }

    /** Строит поисковый запрос из параметров запроса черновика. */
    private static RetrievalQuery toQuery(ContractDraftRequest request) {
        List<String> parts = new ArrayList<>();
        addIfPresent(parts, request.contractType());
        addIfPresent(parts, request.counterparty());
        addIfPresent(parts, request.title());
        addIfPresent(parts, request.instructions());
        if (parts.isEmpty()) {
            parts.add("*");
        }
        int topK = request.topK() == null ? 10 : request.topK();
        return new RetrievalQuery(String.join(" ", parts), topK, Set.of(), null, true, 2, Set.of());
    }

    private static void addIfPresent(List<String> parts, String value) {
        if (value != null && !value.isBlank()) {
            parts.add(value);
        }
    }
}