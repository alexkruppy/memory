package com.enterprise.memory.ai.prompt;

import com.enterprise.memory.domain.error.MemoryException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Библиотека промптов. Загружает Markdown-файлы из classpath:prompts/*.md,
 * разбирает front-matter и секции System/User. Промпты версионируются вместе с кодом.
 */
public class PromptLibrary {

    private static final String LOCATION = "classpath*:prompts/*.md";

    private final Map<String, PromptTemplate> templates;

    public PromptLibrary() {
        this(new PathMatchingResourcePatternResolver());
    }

    public PromptLibrary(ResourcePatternResolver resolver) {
        this.templates = load(resolver);
    }

    public PromptTemplate get(String id) {
        PromptTemplate template = templates.get(id);
        if (template == null) {
            throw new MemoryException("PROMPT_NOT_FOUND", "Промпт не найден: " + id
                    + "; доступные: " + templates.keySet());
        }
        return template;
    }

    public boolean contains(String id) {
        return templates.containsKey(id);
    }

    public List<String> ids() {
        return List.copyOf(templates.keySet());
    }

    private Map<String, PromptTemplate> load(ResourcePatternResolver resolver) {
        Map<String, PromptTemplate> result = new LinkedHashMap<>();
        try {
            Resource[] resources = resolver.getResources(LOCATION);
            for (Resource resource : resources) {
                String raw = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                PromptTemplate template = parse(raw, resource.getFilename());
                result.put(template.id(), template);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Не удалось загрузить промпты из " + LOCATION, e);
        }
        if (result.isEmpty()) {
            throw new MemoryException("PROMPT_LIBRARY_EMPTY", "Не найдено ни одного промпта в " + LOCATION);
        }
        return result;
    }

    /** Разбирает Markdown: front-matter между ---, затем секции "# System" и "# User". */
    public static PromptTemplate parse(String raw, String filename) {
        String text = raw.replace("\r\n", "\n").replace("\r", "\n");
        Map<String, String> meta = new HashMap<>();
        String body = text;

        if (text.startsWith("---")) {
            int end = text.indexOf("\n---", 3);
            if (end > 0) {
                String front = text.substring(text.indexOf('\n') + 1, end);
                body = text.substring(text.indexOf('\n', end + 1) + 1);
                for (String line : front.split("\n")) {
                    int colon = line.indexOf(':');
                    if (colon > 0) {
                        meta.put(line.substring(0, colon).strip(), line.substring(colon + 1).strip());
                    }
                }
            }
        }

        List<String> systemParts = new ArrayList<>();
        List<String> userParts = new ArrayList<>();
        List<String> current = null;
        for (String line : body.split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.matches("^#{1,3}\\s*(?i)system\\s*$")) {
                current = systemParts;
            } else if (trimmed.matches("^#{1,3}\\s*(?i)user\\s*$")) {
                current = userParts;
            } else if (current != null) {
                current.add(line);
            }
        }

        String id = meta.getOrDefault("id", stripExtension(filename));
        return new PromptTemplate(
                id,
                meta.getOrDefault("version", "0.0.0"),
                meta.get("schema"),
                parseDouble(meta.get("temperature"), 0.1),
                parseInt(meta.get("maxTokens"), 1600),
                meta.getOrDefault("description", ""),
                String.join("\n", systemParts).strip(),
                String.join("\n", userParts).strip());
    }

    private static String stripExtension(String filename) {
        if (filename == null) {
            return "unknown";
        }
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot) : filename;
    }

    private static double parseDouble(String value, double fallback) {
        try {
            return value == null ? fallback : Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return value == null ? fallback : Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
