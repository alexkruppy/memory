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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Normalizes incoming content (text/document/audio) into {@link NormalizedContent}.
 * Uses source-aware chunking for better retrieval and entity extraction:
 * - text/documents: paragraph/sentence-aware chunks with overlap;
 * - audio/video transcripts: merged time windows preserving timestamps.
 */
public class IngestionService {

    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            "wav", "mp3", "ogg", "oga", "opus", "m4a", "aac", "flac", "webm", "amr");

    private final SpeechToTextPort stt;
    private final DocumentTextExtractor documentExtractor;
    private final ChunkingSettings chunking;

    public IngestionService(SpeechToTextPort stt, DocumentTextExtractor documentExtractor) {
        this(stt, documentExtractor, ChunkingSettings.defaults());
    }

    public IngestionService(SpeechToTextPort stt, DocumentTextExtractor documentExtractor,
                            ChunkingSettings chunking) {
        this.stt = stt;
        this.documentExtractor = documentExtractor;
        this.chunking = chunking == null ? ChunkingSettings.defaults() : chunking;
    }

    public NormalizedContent ingestText(String tenantId, String sourceId, String title, String text,
                                        String language, Map<String, String> metadata) {
        String contentId = contentId(tenantId, sourceId);
        String clean = text == null ? "" : text;
        return new NormalizedContent(contentId, required(tenantId, "tenantId"), required(sourceId, "sourceId"),
                SourceType.TEXT, title, TextSupport.normalizeWhitespace(clean), language, Instant.now(),
                sanitize(metadata), chunkText(clean));
    }

    public NormalizedContent ingestBytes(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] data, String title, String languageHint,
                                         Map<String, String> metadata, Map<String, String> options) {
        SourceType type = detectType(filename, contentType);
        return switch (type) {
            case AUDIO -> ingestAudio(tenantId, sourceId, filename, contentType, data, title, languageHint, options);
            case DOCUMENT -> ingestDocument(tenantId, sourceId, filename, data, title, metadata);
            default -> ingestText(tenantId, sourceId, title == null ? filename : title,
                    decodeText(data, filename), languageHint, metadata);
        };
    }

    public NormalizedContent ingestAudio(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] audio, String languageHint, Map<String, String> options) {
        return ingestAudio(tenantId, sourceId, filename, contentType, audio, null, languageHint, options);
    }

    public NormalizedContent ingestAudio(String tenantId, String sourceId, String filename, String contentType,
                                         byte[] audio, String title, String languageHint,
                                         Map<String, String> options) {
        String contentId = contentId(tenantId, sourceId);
        SpeechToTextPort.TranscriptionRequest request = new SpeechToTextPort.TranscriptionRequest(
                audio == null ? new byte[0] : audio, filename, contentType, languageHint,
                options == null ? Map.of() : Map.copyOf(options));
        TranscriptionResult transcript = stt.transcribe(request);
        if (transcript == null || transcript.text().isBlank()) {
            throw new IngestionException("Transcription returned empty text (provider: "
                    + (stt == null ? "?" : stt.providerId()) + ")");
        }
        Map<String, String> merged = new LinkedHashMap<>();
        merged.putAll(transcript.metadata());
        merged.putAll(sanitize(options));
        merged.put("sttProvider", transcript.provider());
        merged.put("confidence", Double.toString(transcript.confidence()));
        merged.putIfAbsent("filename", filename == null ? "" : filename);
        List<Segment> segments = chunkAudioSegments(transcript.segments(), transcript.text());
        String effectiveTitle = title == null || title.isBlank()
                ? (filename == null || filename.isBlank() ? "Audio " + sourceId : filename)
                : title;
        return new NormalizedContent(contentId, required(tenantId, "tenantId"), required(sourceId, "sourceId"),
                SourceType.AUDIO, effectiveTitle,
                transcript.text(), transcript.language(), Instant.now(), merged, segments);
    }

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
                chunkText(extracted.text()));
    }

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

    List<Segment> chunkText(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        int maxChars = chunking.textMaxChars();
        int minChars = chunking.textMinChars();
        int overlapChars = chunking.textOverlapChars();
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n').strip();
        if (normalized.isBlank()) {
            return List.of();
        }
        List<String> blocks = splitParagraphBlocks(normalized);
        List<String> units = new ArrayList<>();
        for (String block : blocks) {
            if (block.length() <= maxChars) {
                units.add(block);
            } else {
                units.addAll(splitLongBlock(block, maxChars));
            }
        }

        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : units) {
            String u = unit.strip();
            if (u.isBlank()) {
                continue;
            }
            if (current.length() == 0) {
                current.append(u);
                continue;
            }
            if (current.length() + 2 + u.length() <= maxChars) {
                current.append("\n\n").append(u);
            } else {
                chunks.add(current.toString().strip());
                String overlap = tailOverlap(current.toString(), overlapChars);
                current.setLength(0);
                if (!overlap.isBlank() && overlap.length() + 2 + u.length() <= maxChars) {
                    current.append(overlap).append("\n\n");
                }
                current.append(u);
            }
        }
        if (current.length() > 0) {
            chunks.add(current.toString().strip());
        }

        // Merge tiny trailing chunk into previous to avoid noisy micro-chunks.
        if (chunks.size() > 1) {
            String last = chunks.get(chunks.size() - 1);
            if (last.length() < minChars) {
                String prev = chunks.get(chunks.size() - 2);
                chunks.set(chunks.size() - 2, (prev + "\n\n" + last).strip());
                chunks.remove(chunks.size() - 1);
            }
        }

        List<Segment> segments = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            segments.add(Segment.text(i, chunks.get(i)));
        }
        return segments;
    }

    List<Segment> chunkAudioSegments(List<Segment> sourceSegments, String fullText) {
        long maxSeconds = chunking.audioMaxSeconds();
        int maxChars = chunking.audioMaxChars();
        List<Segment> cleaned = sourceSegments == null ? List.of() : sourceSegments.stream()
                .filter(s -> s != null && s.text() != null && !s.text().isBlank())
                .toList();
        if (cleaned.isEmpty()) {
            return chunkText(fullText);
        }

        List<Segment> windows = new ArrayList<>();
        List<Segment> current = new ArrayList<>();
        int windowChars = 0;
        for (Segment seg : cleaned) {
            String text = seg.text().strip();
            long segSeconds = durationSeconds(seg.start(), seg.end());
            long currentSeconds = windowSeconds(current);
            boolean wouldExceed = !current.isEmpty()
                    && ((currentSeconds + segSeconds > maxSeconds && currentSeconds > 0)
                    || (windowChars + 1 + text.length() > maxChars && windowChars > 0));
            if (wouldExceed) {
                windows.add(mergeAudioWindow(windows.size(), current));
                List<Segment> overlap = overlapTail(current);
                current = new ArrayList<>(overlap);
                windowChars = current.stream().mapToInt(s -> s.text().strip().length()).sum() + Math.max(0, current.size() - 1);
            }
            current.add(seg);
            windowChars += (windowChars == 0 ? 0 : 1) + text.length();
            // Flush very long single segments by themselves (already bounded by merge above).
            if (current.size() == 1 && windowChars >= maxChars && segSeconds >= maxSeconds) {
                windows.add(mergeAudioWindow(windows.size(), current));
                current = new ArrayList<>();
                windowChars = 0;
            }
        }
        if (!current.isEmpty()) {
            windows.add(mergeAudioWindow(windows.size(), current));
        }
        return windows;
    }

    private List<Segment> overlapTail(List<Segment> current) {
        if (current.isEmpty()) {
            return List.of();
        }
        // Keep last segment as overlap when it is short enough.
        Segment last = current.get(current.size() - 1);
        long seconds = durationSeconds(last.start(), last.end());
        int chars = last.text() == null ? 0 : last.text().strip().length();
        if (seconds <= chunking.audioOverlapSeconds() || chars <= 200) {
            return List.of(last);
        }
        return List.of();
    }

    private static Segment mergeAudioWindow(int index, List<Segment> segments) {
        String text = segments.stream()
                .map(Segment::text)
                .filter(t -> t != null && !t.isBlank())
                .map(String::strip)
                .reduce((a, b) -> a + " " + b)
                .orElse("");
        Duration start = segments.get(0).start();
        Duration end = segments.get(segments.size() - 1).end();
        String speaker = uniformSpeaker(segments);
        return Segment.audio(index, TextSupport.normalizeWhitespace(text), start, end, speaker);
    }

    private static String uniformSpeaker(List<Segment> segments) {
        String speaker = null;
        for (Segment segment : segments) {
            String s = segment.speaker();
            if (s == null || s.isBlank()) {
                continue;
            }
            if (speaker == null) {
                speaker = s;
            } else if (!speaker.equals(s)) {
                return null; // mixed speakers
            }
        }
        return speaker;
    }

    private static long windowSeconds(List<Segment> segments) {
        if (segments.isEmpty()) {
            return 0;
        }
        return durationSeconds(segments.get(0).start(), segments.get(segments.size() - 1).end());
    }

    private static long durationSeconds(Duration start, Duration end) {
        if (start == null || end == null) {
            return 0;
        }
        long seconds = end.minus(start).getSeconds();
        return Math.max(0, seconds);
    }

    private static List<String> splitParagraphBlocks(String text) {
        String[] raw = text.split("\\n\\s*\\n+");
        List<String> blocks = new ArrayList<>();
        for (String part : raw) {
            String clean = part.strip();
            if (!clean.isBlank()) {
                blocks.add(clean);
            }
        }
        if (blocks.isEmpty() && !text.isBlank()) {
            blocks.add(text.strip());
        }
        return blocks;
    }

    private static List<String> splitLongBlock(String block, int maxChars) {
        List<String> sentences = splitSentences(block);
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String sentence : sentences) {
            String s = sentence.strip();
            if (s.isBlank()) {
                continue;
            }
            if (s.length() > maxChars) {
                if (current.length() > 0) {
                    parts.add(current.toString().strip());
                    current.setLength(0);
                }
                parts.addAll(hardSplit(s, maxChars));
                continue;
            }
            if (current.length() == 0) {
                current.append(s);
            } else if (current.length() + 1 + s.length() <= maxChars) {
                current.append(' ').append(s);
            } else {
                parts.add(current.toString().strip());
                current.setLength(0);
                current.append(s);
            }
        }
        if (current.length() > 0) {
            parts.add(current.toString().strip());
        }
        return parts.isEmpty() ? List.of(block) : parts;
    }

    private static List<String> splitSentences(String text) {
        // Simple sentence split (keeps delimiters attached). Good enough for RU/EN corporate texts.
        String[] parts = text.split("(?<=[.!?\\n])\\s+");
        List<String> out = new ArrayList<>();
        for (String part : parts) {
            String clean = part.strip();
            if (!clean.isBlank()) {
                out.add(clean);
            }
        }
        if (out.isEmpty()) {
            out.add(text.strip());
        }
        return out;
    }

    private static List<String> hardSplit(String text, int maxChars) {
        List<String> parts = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            int end = Math.min(text.length(), i + maxChars);
            if (end < text.length()) {
                int ws = text.lastIndexOf(' ', end);
                if (ws > i + maxChars / 2) {
                    end = ws;
                }
            }
            String part = text.substring(i, end).strip();
            if (!part.isBlank()) {
                parts.add(part);
            }
            int next = end;
            if (next < text.length() && Character.isWhitespace(text.charAt(next))) {
                next++;
            }
            if (next <= i) {
                next = Math.min(text.length(), i + maxChars);
            }
            i = next;
        }
        return parts;
    }

    private static String tailOverlap(String text, int overlapChars) {
        String clean = text == null ? "" : text.strip();
        if (clean.length() <= overlapChars) {
            return clean;
        }
        int start = Math.max(0, clean.length() - overlapChars);
        // try to start at sentence/word boundary
        int nl = clean.indexOf('\n', start);
        if (nl > 0 && nl < clean.length() - 20) {
            start = nl + 1;
        } else {
            int ws = clean.indexOf(' ', start);
            if (ws > 0 && ws < clean.length() - 20) {
                start = ws + 1;
            }
        }
        return clean.substring(start).strip();
    }

    private static String decodeText(byte[] data, String filename) {
        if (data == null || data.length == 0) {
            return "";
        }
        return new String(data, StandardCharsets.UTF_8);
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
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
