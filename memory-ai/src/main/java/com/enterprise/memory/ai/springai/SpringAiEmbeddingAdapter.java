package com.enterprise.memory.ai.springai;

import com.enterprise.memory.domain.port.EmbeddingPort;
import org.springframework.ai.embedding.EmbeddingModel;

/** Адаптер эмбеддингов через Spring AI EmbeddingModel. */
public class SpringAiEmbeddingAdapter implements EmbeddingPort {

    private final EmbeddingModel embeddingModel;
    private final String modelId;

    public SpringAiEmbeddingAdapter(EmbeddingModel embeddingModel, String modelId) {
        this.embeddingModel = embeddingModel;
        this.modelId = modelId;
    }

    @Override
    public String modelId() {
        return modelId;
    }

    @Override
    public int dimensions() {
        return embeddingModel.dimensions();
    }

    @Override
    public float[] embed(String text) {
        return embeddingModel.embed(text == null ? "" : text);
    }
}
