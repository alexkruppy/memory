package com.enterprise.memory.ingestion;

import com.enterprise.memory.domain.error.IngestionException;
import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Нормализация поступившего контента в единое представление {@link NormalizedContent}.
 * Три канала входа:
 * <ul>
 *   <li><b>текст</b> — строкой напрямую;</li>
 *   <li><b>документ</b> — PDF/DOCX/ODT/RTF через Apache Tika (см. {@link DocumentTextExtractor});</li>
 *   <li><b>аудио</b> — распознавание речи через {@link SpeechToTextPort}.</li>
 * </ul>
 * Идентификатор контента детерминирован от tenant и sourceId: повторная обработка того же
 * источника идемпотентна (upsert в хранилище).
 */
public class IngestionService {

    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            "wav", "mp3", "ogg", "oga", "opus", "m4a", "aac", "flac", "webm", "amr");

    private final SpeechToTextPort stt;
    private final DocumentTextExtractor documentExtractor;

    public IngestionService(SpeechToTextPort stt, DocumentTextExtractor documentExtractor) {
        this.stt = stt;
        this.documentExtractor = documentExtractor;
    }

    /** Принимает текст как есть (заметки, письма, вставки). */
    public NormalizedContent ingestText(String tenantId, String sourceId, String title, String text,
                                        String language, Map<String, String> metadata) {
        String contentId = contentId(tenantId, sourceId);
        return new NormalizedContent(contentId, required(tenantId, "tenantId"), required(sourceId, "sourceId"),
                SourceType.TEXT, title, text == null ? "" : text, language, Instant.now(),
                sanitize(metadata), segmentList(text == null ? "" : text));
    }

    /** Принимает байты файла и определяет тип по имени и content-type. */
    public NormalizedContent ingestBytes(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] data, String title, String languageHint,
                                         Map<String, String> metadata, Map<String, String> options) {
        SourceType type = detectType(filename, contentType);
        return switch (type) {
            case AUDIO -> ingestAudio(tenantId, sourceId, filename, contentType, data, languageHint, options);
            case DOCUMENT -> ingestDocument(tenantId, sourceId, filename, data, title, metadata);
            default -> ingestText(tenantId, sourceId, title == null ? filename : title,
                    decodeText(data, filename), languageHint, metadata);
        };
    }

    /** Принимает аудиофайл и распознаёт речь. */
    public NormalizedContent ingestAudio(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] audio, String languageHint, Map<String, String> options) {
        String contentId = contentId(tenantId, sourceId);
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                audio == null ? new byte[0] : audio, filename, contentType, languageHint,
                options == null ? Map.of() : Map.copyOf(options));
        TranscriptionResult transcript = stt.transcribe(request);
        if (transcript == null || transcript.text().isBlank()) {
            throw new IngestionException("Распознавание речи не вернуло текста (провайдер: "
                    + (stt == null ? "?" : stt.providerId()) + ")");
        }
        Map<String, String> merged = new LinkedHashMap<>();
        merged.putAll(transcript.metadata());
        merged.putAll(sanitize(options));
        merged.put("sttProvider", transcript.provider());
        merged.put("confidence", Double.toString(transcript.confidence()));
        merged.putIfAbsent("filename", filename == null ? "" : filename);
        return new NormalizedContent(contentId, required(tenantId, "tenantId"), required(sourceId, "sourceId"),
                SourceType.AUDIO, filename == null || filename.isBlank() ? "Аудио " + sourceId : filename,
                transcript.text(), transcript.language(), Instant.now(), merged,
                transcript.segments().isEmpty() ? segmentList(transcript.text()) : transcript.segments());
    }

    /** Принимает документ и извлекает текст через Tika. */
    public NormalizedContent ingestDocument(String tenantId, String sourceId, String filename, byte[] pdf,
                                            String title, Map<String, String> metadata) {
        String contentId = contentId(tenantId, sourceId);
        DocumentTextExtractor.DocumentText extracted = documentExtractor.extract(pdf, filename);
        Map<String, String> merged = new LinkedHashMap<>(sanitize(metadata));
        merged.putAll(extracted.metadata());
        merged.putIfAbsent("filename", filename == null ? "" : filename);
        String effectiveTitle = title == null || title.isBlank()
                ? (filename == null || filename.isBlank() ? contentId : filename) : title;
        return new NormalizedContent(contentId, required(tenantId, "tenantId"), required(sourceId, "sourceId"),
                SourceType.DOCUMENT, effectiveTitle, extracted.text(), "und", Instant.now(), merged,
                segmentList(extracted.text()));
    }

    /** Тип источника по имени файла и MIME-типу. */
    public SourceType detectType(String filename, String contentType) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        String mime = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        boolean audioByExt = AUDIO_EXTENSIONS.stream().anyMatch(ext -> name.endsWith("." + ext));
        if (mime.startsWith("audio/") || audioByExt
                || name.endsWith(".wav") || name.endsWith(".mp3") || name.endsWith(".ogg")
                || name.endsWith(".m4a") || name.endsWith(".flac") || name.endsWith(".webm")) {
            return SourceType.AUDIO;
        }
        if (mime.startsWith("text/") || mime.contains("json") || name.endsWith(".txt") || name.endsWith(".md")
                || name.endsWith(".text") || name.endsWith(".log") || name.endsWith(".csv")) {
            return SourceType.TEXT;
        }
        return SourceType.DOCUMENT;
    }

    private static String decodeText(byte[] data, String filename) {
        if (data == null || data.length == 0) {
            return "";
        }
        return new String(data, StandardCharsets.UTF_8);
    }

    private static List<Segment> segmentList(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String clean = TextSupport.normalizeWhitespace(text);
        if (clean.isBlank()) {
            return List.of();
        }
        return List.of(Segment.text(0, clean));
    }

    private static Map<String, String> sanitize(Map<String, String> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>(metadata);
        copy.values().removeIf(v -> v == null);
        return copy;
    }

    public static String contentId(String tenantId, String sourceId) {
        return Ids.deterministic("content", tenantId, sourceId);
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " не может быть пустым");
        }
        return value;
    }
}