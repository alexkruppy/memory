package com.enterprise.memory.domain.port;

import java.util.List;

/** Порт вычисления эмбеддингов текста. */
public interface EmbeddingPort {

    String modelId();

    int dimensions();

    float[] embed(String text);

    default List<float[]> embedBatch(List<String> texts) {
        return texts.stream().map(this::embed).toList();
    }
}
