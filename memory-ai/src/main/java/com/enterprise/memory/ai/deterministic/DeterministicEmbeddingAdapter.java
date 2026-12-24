package com.enterprise.memory.ai.deterministic;

import com.enterprise.memory.domain.port.EmbeddingPort;
import com.enterprise.memory.domain.support.TextSupport;

import java.util.Locale;

/**
 * Детерминированные эмбеддинги на основе хеширования токенов и триграмм.
 * Не требует внешних сервисов, устойчивы и обеспечивают осмысленную близость
 * текстов с общими словами — достаточно для локальной работы pgvector-независимого режима.
 */
public class DeterministicEmbeddingAdapter implements EmbeddingPort {

    public static final String MODEL_ID = "deterministic-hash-embedding-v1";

    private final int dimensions;

    public DeterministicEmbeddingAdapter() {
        this(384);
    }

    public DeterministicEmbeddingAdapter(int dimensions) {
        this.dimensions = dimensions <= 0 ? 384 : dimensions;
    }

    @Override
    public String modelId() {
        return MODEL_ID;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public float[] embed(String text) {
        float[] vector = new float[dimensions];
        String normalized = text == null ? "" : text.toLowerCase(Locale.ROOT);
        for (String token : TextSupport.tokens(normalized)) {
            addFeature(vector, token, 1.0f);
            addFeature(vector, "tok:" + token, 0.5f);
        }
        String compact = normalized.replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        for (int i = 0; i + 3 <= compact.length(); i++) {
            addFeature(vector, "tri:" + compact.substring(i, i + 3), 0.25f);
        }
        l2Normalize(vector);
        return vector;
    }

    private void addFeature(float[] vector, String feature, float weight) {
        int hash = feature.hashCode();
        int index = Math.floorMod(hash, dimensions);
        float sign = (hash & 1) == 0 ? 1.0f : -1.0f;
        vector[index] += weight * sign;
        int index2 = Math.floorMod(hash * 31 + 17, dimensions);
        vector[index2] += weight * 0.5f;
    }

    private static void l2Normalize(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += (double) v * v;
        }
        double norm = Math.sqrt(sum);
        if (norm == 0) {
            return;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (float) (vector[i] / norm);
        }
    }
}
