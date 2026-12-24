package com.enterprise.memory.app.service;

import com.enterprise.memory.domain.error.MemoryException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Настройки температуры ответов LLM.
 *
 * <p>Приоритет: температура из конкретного запроса → общая настройка
 * {@code memory.ai.answer.temperature} (env {@code MEMORY_AI_ANSWER_TEMPERATURE}) →
 * значение из шаблона промпта. Пустая общая настройка означает использование
 * значения промпта.</p>
 */
@Component
public class AnswerTemperatureSettings {

    public static final double MIN = 0.0;
    public static final double MAX = 2.0;

    private final Double configured;

    @Autowired
    public AnswerTemperatureSettings(@Value("${memory.ai.answer.temperature:}") String raw,
                                     @Value("${memory.ai.answer.fallback-temperature:}") String fallbackRaw) {
        this.configured = parse(raw != null && !raw.isBlank() ? raw : fallbackRaw);
    }

    public AnswerTemperatureSettings(String raw) {
        this(raw, null);
    }

    public AnswerTemperatureSettings(Double configured) {
        this.configured = validateConfigured(configured);
    }

    /** Явно заданная серверная температура или {@code null}, если действует значение промпта. */
    public Double configured() {
        return configured;
    }

    public boolean configuredExplicitly() {
        return configured != null;
    }

    public void validateRequested(Double requested) {
        if (requested != null && !inRange(requested)) {
            throw invalidRequested();
        }
    }

    /** Возвращает температуру для запроса к LLM по цепочке приоритетов. */
    public double resolve(Double requested, double promptDefault) {
        validateRequested(requested);
        if (requested != null) {
            return requested;
        }
        return configured != null ? configured : promptDefault;
    }

    private static Double parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        double parsed;
        try {
            parsed = Double.parseDouble(raw.strip().replace(',', '.'));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "memory.ai.answer.temperature должна быть числом от 0.0 до 2.0", e);
        }
        return validateConfigured(parsed);
    }

    private static Double validateConfigured(Double value) {
        if (value != null && !inRange(value)) {
            throw new IllegalArgumentException(
                    "memory.ai.answer.temperature должна быть числом от 0.0 до 2.0");
        }
        return value;
    }

    private static boolean inRange(double value) {
        return Double.isFinite(value) && value >= MIN && value <= MAX;
    }

    private static MemoryException invalidRequested() {
        return new MemoryException("VALIDATION_FAILED",
                "Температура LLM должна быть числом от 0.0 до 2.0.");
    }
}
