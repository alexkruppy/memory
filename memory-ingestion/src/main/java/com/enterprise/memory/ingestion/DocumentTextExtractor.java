package com.enterprise.memory.ingestion;

import com.enterprise.memory.domain.error.IngestionException;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Извлечение текста из бинарных документов (PDF, DOCX, ODT и др.) через Apache Tika.
 * Используется адаптер {@link TikaDocumentReader} из Spring AI: тот же движок, что и
 * в остальном AI-слое, без прямых зависимостей от Tika API.
 */
public class DocumentTextExtractor {

    /**
     * Извлекает текст и метаданные документа из байтов.
     *
     * @return запись {@code DocumentText} с текстом и метаданными Tika
     */
    public DocumentText extract(byte[] data, String filename) {
        if (data == null || data.length == 0) {
            throw new IngestionException("Документ пуст: нет байтов для разбора");
        }
        try {
            Resource resource = new ByteArrayResource(data, filename == null ? "document" : filename);
            TikaDocumentReader reader = new TikaDocumentReader(resource);
            List<Document> documents = reader.get();
            if (documents.isEmpty()) {
                throw new IngestionException("Документ не распознан: Tika не вернул текстового содержимого");
            }
            StringBuilder text = new StringBuilder();
            Map<String, String> metadata = new LinkedHashMap<>();
            int index = 0;
            for (Document document : documents) {
                if (index > 0) {
                    text.append('\n');
                }
                TextPage page = pageOf(document);
                text.append(page.text());
                metadata.putAll(page.metadata());
                index++;
            }
            return new DocumentText(text.toString().strip(), metadata);
        } catch (IngestionException e) {
            throw e;
        } catch (Exception e) {
            throw new IngestionException("Не удалось разобрать документ '" + filename + "': " + e.getMessage(), e);
        }
    }

    private TextPage pageOf(Document document) {
        String text = document.getText();
        Map<String, Object> raw = document.getMetadata() == null ? Map.of() : document.getMetadata();
        Map<String, String> metadata = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            Object value = entry.getValue();
            if (value != null && !value.toString().isBlank()) {
                metadata.put(entry.getKey(), value.toString());
            }
        }
        return new TextPage(text == null ? "" : text, metadata);
    }

    /** Текст документа и плоские метаданные, собранные Tika. */
    public record DocumentText(String text, Map<String, String> metadata) {

        public DocumentText {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }

    private record TextPage(String text, Map<String, String> metadata) {
    }
}