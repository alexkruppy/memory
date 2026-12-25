package com.enterprise.memory.knowledge.ontology;

import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.support.TextSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Машиночитаемая онтология предметной области. Загружается из classpath
 * ({@code ontology/default-ontology.json}) и при необходимости дополняется внешним JSON-файлом.
 * Названия классов, терминов и синонимов нормализуются детерминированно.
 */
public final class Ontology {

    public static final String BUILTIN_RESOURCE = "ontology/default-ontology.json";
    public static final String ATTR_VERSION = "ontologyVersion";
    public static final String ATTR_CLASS = "ontologyClass";
    public static final String ATTR_LABEL = "ontologyLabel";
    public static final String ATTR_PATH = "ontologyPath";
    public static final String ATTR_TERM = "ontologyTerm";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String version;
    private final String language;
    private final String description;
    private final Map<String, OntologyClass> classes;
    private final Map<String, OntologyTerm> termsByNormalized;
    private final List<OntologyTerm> terms;
    private final List<RelationSpec> relations;

    public Ontology() {
        this("");
    }

    public Ontology(String externalPath) {
        RawData raw = new RawData();
        applyRoot(readResource(BUILTIN_RESOURCE), raw);
        if (externalPath != null && !externalPath.isBlank()) {
            applyRoot(readExternal(externalPath.strip()), raw);
        }
        this.version = raw.version;
        this.language = raw.language;
        this.description = raw.description;

        Map<String, OntologyClass> builtClasses = buildClasses(raw.classes);
        this.classes = Collections.unmodifiableMap(builtClasses);
        this.relations = List.copyOf(raw.relations.values());
        this.terms = buildTerms(raw.terms, builtClasses);
        Map<String, OntologyTerm> lookup = new LinkedHashMap<>();
        for (OntologyTerm term : terms) {
            lookup.putIfAbsent(normalize(term.canonical()), term);
        }
        // Канонические названия имеют приоритет над чужими алиасами.
        for (OntologyTerm term : terms) {
            for (String alias : term.aliases()) {
                String key = normalize(alias);
                if (!key.isBlank()) {
                    lookup.putIfAbsent(key, term);
                }
            }
        }
        this.termsByNormalized = Collections.unmodifiableMap(lookup);
    }

    public String version() {
        return version;
    }

    public String language() {
        return language;
    }

    public String description() {
        return description;
    }

    public Collection<OntologyClass> classes() {
        return classes.values();
    }

    public Collection<OntologyTerm> terms() {
        return terms;
    }

    public List<RelationSpec> relations() {
        return relations;
    }

    public Optional<OntologyClass> classById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(classes.get(id.strip().toUpperCase(Locale.ROOT)));
    }

    /** Ищет термин по каноническому названию или алиасу/синониму. */
    public Optional<OntologyTerm> findTerm(String name) {
        String key = normalize(name);
        if (key.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(termsByNormalized.get(key));
    }

    /** Класс по умолчанию для типа сущности, если термин не найден в словаре. */
    public OntologyClass classForKind(EntityKind kind) {
        EntityKind safe = kind == null ? EntityKind.OTHER : kind;
        String id = switch (safe) {
            case PERSON -> "PERSON";
            case ORGANIZATION -> "ORGANIZATION";
            case CONTRACT -> "CONTRACT";
            case DATE -> "DATE";
            case MONEY -> "MONEY";
            case LOCATION -> "PLACE";
            case PRODUCT -> "PRODUCT";
            case ROLE -> "ROLE";
            case DOCUMENT -> "DOCUMENT";
            case OTHER -> "ENTITY";
        };
        OntologyClass value = classes.get(id);
        return value == null ? classes.get("ENTITY") : value;
    }

    /** Проверяет совместимость типов с учётом иерархии онтологии. */
    public boolean compatible(EntityKind left, EntityKind right) {
        if (left == null || right == null || left == right || left == EntityKind.OTHER || right == EntityKind.OTHER) {
            return true;
        }
        return false;
    }

    public boolean compatible(EntityKind leftKind, String leftClass, EntityKind rightKind, String rightClass) {
        if (leftKind == rightKind || leftKind == EntityKind.OTHER || rightKind == EntityKind.OTHER) {
            return true;
        }
        if (leftClass == null || rightClass == null) {
            return false;
        }
        return isAncestor(leftClass, rightClass) || isAncestor(rightClass, leftClass);
    }

    public Map<String, Object> describe() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", version);
        result.put("language", language);
        result.put("description", description);
        result.put("classes", classes.values());
        result.put("terms", terms);
        result.put("relations", relations);
        return result;
    }

    public Map<String, String> metadata(String classId, String termCanonical) {
        OntologyClass cls = classById(classId).orElse(classForKind(EntityKind.OTHER));
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put(ATTR_VERSION, version);
        attrs.put(ATTR_CLASS, cls.id());
        attrs.put(ATTR_LABEL, cls.label());
        attrs.put(ATTR_PATH, cls.path());
        if (termCanonical != null && !termCanonical.isBlank()) {
            attrs.put(ATTR_TERM, termCanonical);
        }
        return attrs;
    }

    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return TextSupport.foldYo(TextSupport.canonicalize(value))
                .replace('ё', 'е')
                .replaceAll("\\s+", " ")
                .strip();
    }

    private boolean isAncestor(String ancestorId, String childId) {
        String current = childId;
        Set<String> seen = new LinkedHashSet<>();
        while (current != null && seen.add(current)) {
            if (current.equals(ancestorId)) {
                return true;
            }
            OntologyClass cls = classes.get(current);
            current = cls == null ? null : cls.parent();
        }
        return false;
    }

    private static Map<String, OntologyClass> buildClasses(Map<String, RawClass> raw) {
        Map<String, OntologyClass> resolved = new LinkedHashMap<>();
        for (String id : raw.keySet()) {
            resolveClass(id, raw, resolved, new LinkedHashSet<>());
        }
        return resolved;
    }

    private static OntologyClass resolveClass(String id, Map<String, RawClass> raw,
                                              Map<String, OntologyClass> resolved, Set<String> stack) {
        OntologyClass cached = resolved.get(id);
        if (cached != null) {
            return cached;
        }
        String normalizedId = id == null ? null : id.strip().toUpperCase(Locale.ROOT);
        RawClass rawClass = normalizedId == null ? null : raw.get(normalizedId);
        if (rawClass == null) {
            return new OntologyClass("ENTITY", "Сущность", null, EntityKind.OTHER, "", "ENTITY");
        }
        if (!stack.add(normalizedId)) {
            return new OntologyClass(normalizedId, rawClass.label == null ? normalizedId : rawClass.label,
                    rawClass.parent, EntityKind.OTHER, rawClass.description == null ? "" : rawClass.description,
                    normalizedId);
        }
        String parentId = rawClass.parent == null || rawClass.parent.isBlank()
                ? null : rawClass.parent.strip().toUpperCase(Locale.ROOT);
        OntologyClass parent = parentId == null ? null : resolveClass(parentId, raw, resolved, stack);
        boolean explicitKind = rawClass.entityKind != null && !rawClass.entityKind.isBlank();
        EntityKind kind = explicitKind ? EntityKind.fromString(rawClass.entityKind)
                : (parent == null ? EntityKind.OTHER : parent.kind());
        String path = parent == null ? normalizedId : parent.path() + "/" + normalizedId;
        OntologyClass result = new OntologyClass(normalizedId,
                rawClass.label == null ? normalizedId : rawClass.label, parentId, kind,
                rawClass.description == null ? "" : rawClass.description, path);
        resolved.put(normalizedId, result);
        return result;
    }

    private static List<OntologyTerm> buildTerms(Map<String, RawTerm> raw, Map<String, OntologyClass> classes) {
        List<OntologyTerm> result = new ArrayList<>();
        for (RawTerm term : raw.values()) {
            String canonical = term.canonical == null ? "" : term.canonical.strip();
            if (canonical.isBlank()) {
                continue;
            }
            String classId = term.classId == null ? "ENTITY" : term.classId.strip().toUpperCase(Locale.ROOT);
            OntologyClass cls = classes.getOrDefault(classId, classes.get("ENTITY"));
            EntityKind kind = term.entityKind == null || term.entityKind.isBlank()
                    ? (cls == null ? EntityKind.OTHER : cls.kind())
                    : EntityKind.fromString(term.entityKind);
            LinkedHashSet<String> aliases = new LinkedHashSet<>();
            for (String alias : term.aliases) {
                if (alias != null && !alias.isBlank() && !normalize(alias).equals(normalize(canonical))) {
                    aliases.add(alias.strip());
                }
            }
            result.add(new OntologyTerm(canonical, cls == null ? "ENTITY" : cls.id(), kind, List.copyOf(aliases)));
        }
        return List.copyOf(result);
    }

    private static JsonNode readResource(String location) {
        try (InputStream stream = Ontology.class.getClassLoader().getResourceAsStream(location)) {
            if (stream == null) {
                throw new IllegalStateException("Онтология не найдена в classpath: " + location);
            }
            return MAPPER.readTree(stream);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось загрузить онтологию " + location + ": " + e.getMessage(), e);
        }
    }

    private static JsonNode readExternal(String location) {
        try {
            if (location.startsWith("classpath:")) {
                return readResource(location.substring("classpath:".length()));
            }
            return MAPPER.readTree(Files.readString(Path.of(location), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось загрузить внешнюю онтологию " + location + ": " + e.getMessage(), e);
        }
    }

    private static void applyRoot(JsonNode root, RawData raw) {
        if (root == null || !root.isObject()) {
            throw new IllegalStateException("Онтология должна быть JSON-объектом");
        }
        if (root.hasNonNull("version")) {
            raw.version = root.get("version").asText();
        }
        if (root.hasNonNull("language")) {
            raw.language = root.get("language").asText();
        }
        if (root.hasNonNull("description")) {
            raw.description = root.get("description").asText();
        }
        JsonNode classesNode = root.get("classes");
        if (classesNode != null && classesNode.isArray()) {
            for (JsonNode node : classesNode) {
                RawClass cls = new RawClass();
                cls.id = text(node, "id");
                cls.label = text(node, "label");
                cls.parent = text(node, "parent");
                cls.entityKind = text(node, "entityKind");
                cls.description = text(node, "description");
                if (cls.id != null && !cls.id.isBlank()) {
                    raw.classes.put(cls.id.strip().toUpperCase(Locale.ROOT), cls);
                }
            }
        }
        JsonNode termsNode = root.get("terms");
        if (termsNode != null && termsNode.isArray()) {
            for (JsonNode node : termsNode) {
                RawTerm term = new RawTerm();
                term.canonical = text(node, "canonical");
                term.classId = text(node, "class");
                term.entityKind = text(node, "entityKind");
                term.aliases = textList(node.get("aliases"));
                if (term.canonical != null && !term.canonical.isBlank()) {
                    raw.terms.put(normalize(term.canonical), term);
                }
            }
        }
        JsonNode relationsNode = root.get("relations");
        if (relationsNode != null && relationsNode.isArray()) {
            for (JsonNode node : relationsNode) {
                String id = text(node, "id");
                if (id == null || id.isBlank()) {
                    continue;
                }
                raw.relations.put(id.strip().toUpperCase(Locale.ROOT), new RelationSpec(
                        id.strip().toUpperCase(Locale.ROOT),
                        text(node, "label"),
                        text(node, "kind"),
                        textList(node.get("domains")),
                        textList(node.get("ranges"))));
            }
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static List<String> textList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && !item.isNull()) {
                String value = item.asText();
                if (value != null && !value.isBlank()) {
                    values.add(value.strip());
                }
            }
        }
        return List.copyOf(values);
    }

    public record OntologyClass(String id, String label, String parent, EntityKind kind,
                                String description, String path) {
    }

    public record OntologyTerm(String canonical, String classId, EntityKind kind, List<String> aliases) {
    }

    public record RelationSpec(String id, String label, String kind, List<String> domains, List<String> ranges) {
    }

    private static final class RawData {
        String version = "0.0.0";
        String language = "ru";
        String description = "";
        final Map<String, RawClass> classes = new LinkedHashMap<>();
        final Map<String, RawTerm> terms = new LinkedHashMap<>();
        final Map<String, RelationSpec> relations = new LinkedHashMap<>();
    }

    private static final class RawClass {
        String id;
        String label;
        String parent;
        String entityKind;
        String description;
    }

    private static final class RawTerm {
        String canonical;
        String classId;
        String entityKind;
        List<String> aliases = List.of();
    }
}
