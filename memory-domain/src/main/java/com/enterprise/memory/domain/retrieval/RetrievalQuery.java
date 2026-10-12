package com.enterprise.memory.domain.retrieval;

import java.util.Set;

/** Параметры поиска по памяти. */
public record RetrievalQuery(
        String text,
        int topK,
        Set<RetrievalItemType> itemTypes,
        String entityId,
        boolean includeGraph,
        int graphDepth,
        Set<String> predicates) {

    public RetrievalQuery {
        text = text == null ? "" : text.strip();
        topK = topK <= 0 ? 10 : topK;
        itemTypes = itemTypes == null || itemTypes.isEmpty()
                ? Set.of(RetrievalItemType.CONTENT, RetrievalItemType.ENTITY, RetrievalItemType.FACT)
                : Set.copyOf(itemTypes);
        includeGraph = true;
        graphDepth = graphDepth <= 0 ? 2 : graphDepth;
        predicates = predicates == null ? Set.of() : Set.copyOf(predicates);
    }

    public static RetrievalQuery simple(String text, int topK) {
        return new RetrievalQuery(text, topK, Set.of(), null, true, 2, Set.of());
    }
}
