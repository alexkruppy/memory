package com.enterprise.memory.app.api;

import com.enterprise.memory.app.security.TenantContext;
import com.enterprise.memory.domain.retrieval.RetrievalItemType;
import com.enterprise.memory.domain.retrieval.RetrievalQuery;
import com.enterprise.memory.domain.retrieval.RetrievalResult;
import com.enterprise.memory.retrieval.HybridRetrievalService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Гибридный поиск по памяти: вектор + ключевые слова + граф (RRF). */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    private final HybridRetrievalService retrieval;

    public SearchController(HybridRetrievalService retrieval) {
        this.retrieval = retrieval;
    }

    @GetMapping
    public RetrievalResult search(@RequestParam("q") String query,
                                  @RequestParam(defaultValue = "10") int topK,
                                  @RequestParam(required = false) String entityId,
                                  @RequestParam(required = false) Integer graphDepth,
                                  @RequestParam(required = false) String types,
                                  @RequestParam(required = false) String predicates) {
        RetrievalQuery retrievalQuery = new RetrievalQuery(query, topK,
                parseTypes(types), entityId, true,
                graphDepth == null ? 2 : graphDepth,
                parseSet(predicates));
        return retrieval.search(TenantContext.tenantId(), retrievalQuery);
    }

    private static Set<RetrievalItemType> parseTypes(String types) {
        if (types == null || types.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(types.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(RetrievalItemType::fromName)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<String> parseSet(String value) {
        if (value == null || value.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(value.split(",")).map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}