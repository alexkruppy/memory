package com.enterprise.memory.ai.prompt;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Шаблон промпта, загруженный из Markdown-файла. Содержит системную и пользовательскую
 * части, версию, ссылку на JSON Schema и рекомендованные параметры генерации.
 */
public record PromptTemplate(
        String id,
        String version,
        String schema,
        double temperature,
        int maxTokens,
        String description,
        String system,
        String user) {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_.]+)\\s*}}");

    /** Подставляет значения в плейсхолдеры вида {{name}}. Отсутствующие переменные заменяются пустой строкой. */
    public static String render(String template, Map<String, ?> variables) {
        if (template == null) {
            return "";
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object value = variables.get(key);
            String replacement = value == null ? "" : String.valueOf(value);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    public RenderedPrompt format(Map<String, ?> variables) {
        Map<String, Object> vars = new LinkedHashMap<>(variables);
        String renderedSystem = render(system, vars);
        String renderedUser = render(user, vars);
        return new RenderedPrompt(id, version, schema, temperature, maxTokens, renderedSystem, renderedUser);
    }

    /** Готовый к вызову LLM промпт. */
    public record RenderedPrompt(
            String id,
            String version,
            String schema,
            double temperature,
            int maxTokens,
            String system,
            String user) {
    }
}
