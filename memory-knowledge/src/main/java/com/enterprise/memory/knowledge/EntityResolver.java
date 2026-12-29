package com.enterprise.memory.knowledge;

import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.model.EntityAlias;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.EntityMergeCandidate;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.Ids;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.knowledge.ontology.Ontology;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Сопоставляет новые сущности с существующими: онтология, алиасы, нечёткое сравнение
 * с учётом типа и иерархии классов. Решения детерминированы и разделены на три уровня:
 * точное/автоматическое объединение, кандидат на ручную проверку и создание новой сущности.
 */
public class EntityResolver {

    private static final int MAX_CANDIDATES = 5000;
    private static final double REVIEW_THRESHOLD = 0.72;
    private static final double AUTO_MARGIN = 0.05;

    private final KnowledgeRepository knowledge;
    private final Ontology ontology;

    public EntityResolver(KnowledgeRepository knowledge, Ontology ontology) {
        this.knowledge = knowledge;
        this.ontology = ontology;
    }

    public Ontology ontology() {
        return ontology;
    }

    public Resolution resolve(String tenantId, ExtractedEntity extracted, String sourceId, String contentText) {
        if (extracted == null || extracted.name() == null || extracted.name().isBlank()) {
            throw new IllegalArgumentException("Нельзя разрешить сущность без имени");
        }
        String rawName = extracted.name().strip();
        String normalizedRaw = Ontology.normalize(rawName);
        String rawCanonical = TextSupport.canonicalize(rawName);
        EntityKind rawKind = EntityKind.fromString(extracted.kind());
        double confidence = clamp(extracted.confidence());
        List<MemoryEntity> existingEntities = knowledge.findEntities(tenantId, MAX_CANDIDATES);

        Optional<String> quantifiedCore = QuantifierNormalizer.corePhrase(rawName);
        if (quantifiedCore.isPresent()) {
            String core = quantifiedCore.get();
            Optional<Ontology.OntologyTerm> coreTermOpt = ontology.findTerm(core);
            EntityKind coreKind = coreTermOpt.map(Ontology.OntologyTerm::kind).orElse(rawKind);
            String coreClass = coreTermOpt.map(Ontology.OntologyTerm::classId).orElse(null);
            MemoryEntity quantifiedMatch = findUniqueByStem(existingEntities, core, coreKind, coreClass);
            if (quantifiedMatch != null) {
                EntityKind ontologyKind = coreTermOpt.map(Ontology.OntologyTerm::kind)
                        .orElse(quantifiedMatch.kind());
                Map<String, String> ontologyAttributes = coreTermOpt
                        .map(term -> ontology.metadata(term.classId(), term.canonical()))
                        .orElse(quantifiedMatch.attributes());
                return existingResolution(tenantId, sourceId, rawName, rawCanonical, quantifiedMatch,
                        ontologyKind, ontologyAttributes, extracted, false, 0.95,
                        "нормализация количественной группы: «" + rawName + "» → «"
                                + quantifiedMatch.name() + "»", null);
            }
            if (coreTermOpt.isPresent()) {
                Ontology.OntologyTerm term = coreTermOpt.get();
                String canonicalName = term.canonical();
                String canonicalKey = TextSupport.canonicalize(canonicalName);
                Map<String, String> ontologyAttributes = ontology.metadata(term.classId(), canonicalName);
                Optional<MemoryEntity> exactCore = existingEntities.stream()
                        .filter(e -> (canonicalKey.equals(e.canonicalName())
                                || Ontology.normalize(canonicalName).equals(Ontology.normalize(e.name())))
                                && compatible(e, term.kind(), term.classId()))
                        .findFirst();
                if (exactCore.isPresent()) {
                    return existingResolution(tenantId, sourceId, rawName, rawCanonical, exactCore.get(),
                            term.kind(), ontologyAttributes, extracted, false, 0.95,
                            "нормализация количественной группы: «" + rawName + "» → «"
                                    + exactCore.get().name() + "»", null);
                }
                return newResolution(tenantId, sourceId, rawName, rawCanonical,
                        Ids.deterministic(tenantId, "entity", canonicalKey), canonicalName, canonicalKey,
                        term.kind(), ontologyAttributes, null, true, confidence, extracted, 0.95,
                        "нормализация количественной группы: «" + rawName + "» → «"
                                + canonicalName + "»", null, true);
            }
            String canonicalCore = QuantifierNormalizer.canonicalizeCore(core);
            if (!canonicalCore.isBlank()) {
                String canonicalKey = TextSupport.canonicalize(canonicalCore);
                Optional<MemoryEntity> exactCore = existingEntities.stream()
                        .filter(e -> canonicalKey.equals(e.canonicalName())
                                && compatible(e, rawKind, ontology.classForKind(rawKind).id()))
                        .findFirst();
                if (exactCore.isPresent()) {
                    return existingResolution(tenantId, sourceId, rawName, rawCanonical, exactCore.get(),
                            rawKind, exactCore.get().attributes(), extracted, false, 0.95,
                            "нормализация количественной группы: «" + rawName + "» → «"
                                    + exactCore.get().name() + "»", null);
                }
                Ontology.OntologyClass ontologyClass = ontology.classForKind(rawKind);
                return newResolution(tenantId, sourceId, rawName, rawCanonical,
                        Ids.deterministic(tenantId, "entity", canonicalKey), canonicalCore, canonicalKey,
                        rawKind, ontology.metadata(ontologyClass.id(), null), null, true,
                        confidence, extracted, 0.9,
                        "нормализация количественной группы: «" + rawName + "» → «"
                                + canonicalCore + "»", null, true);
            }
        }

        Optional<Ontology.OntologyTerm> termOpt = ontology.findTerm(rawName);
        String canonicalDisplay;
        String canonicalKey;
        EntityKind kind;
        Map<String, String> ontologyAttributes;
        boolean ontologyCorrected;
        String ontologyClassId;

        if (termOpt.isPresent()) {
            Ontology.OntologyTerm term = termOpt.get();
            canonicalDisplay = term.canonical();
            canonicalKey = TextSupport.canonicalize(canonicalDisplay);
            kind = term.kind();
            ontologyClassId = term.classId();
            ontologyAttributes = ontology.metadata(term.classId(), canonicalDisplay);
            ontologyCorrected = !Ontology.normalize(rawName).equals(Ontology.normalize(canonicalDisplay));
        } else {
            canonicalDisplay = rawName;
            canonicalKey = rawCanonical;
            kind = rawKind;
            Ontology.OntologyClass cls = ontology.classForKind(kind);
            ontologyClassId = cls.id();
            ontologyAttributes = ontology.metadata(cls.id(), null);
            ontologyCorrected = false;
        }

        // 1. Точный алиас или точное каноническое имя.
        Optional<MemoryEntity> exact = findExactMatch(tenantId, existingEntities, normalizedRaw, canonicalKey,
                rawCanonical, kind, ontologyClassId);
        if (exact.isPresent()) {
            MemoryEntity existing = exact.get();
            return existingResolution(tenantId, sourceId, rawName, rawCanonical, existing, kind,
                    ontologyAttributes, extracted, ontologyCorrected, 1.0,
                    ontologyCorrected ? "онтология: «" + rawName + "» → «" + existing.name() + "»"
                            : "точное совпадение с существующей сущностью", null);
        }

        // 2. Нечёткое сравнение: автоматическое объединение или очередь проверки.
        Candidate best = bestFuzzyCandidate(existingEntities, normalizedRaw, canonicalKey, rawCanonical,
                kind, ontologyClassId);
        boolean conflictSameCanonical = existingEntities.stream()
                .anyMatch(e -> canonicalKey.equals(e.canonicalName()) && e.kind() != kind);

        if (best != null && best.auto()) {
            return existingResolution(tenantId, sourceId, rawName, rawCanonical, best.entity(), kind,
                    ontologyAttributes, extracted, ontologyCorrected, best.score(),
                    "автообъединение по опечатке: «" + rawName + "» ↔ «" + best.entity().name() + "» ("
                            + best.reason() + ")", null);
        }

        // 3. Новая сущность; при среднем сходстве создаём кандидата на проверку.
        String entityId = conflictSameCanonical
                ? Ids.deterministic(tenantId, "entity", canonicalKey, ontologyClassId)
                : Ids.deterministic(tenantId, "entity", canonicalKey);
        EntityMergeCandidate candidate = null;
        if (best != null && best.review()) {
            String pair = sourceEntityIdFirst(entityId, best.entity().id());
            candidate = new EntityMergeCandidate(
                    Ids.deterministic(tenantId, "merge-candidate", pair),
                    tenantId, entityId, canonicalDisplay, kind.name(),
                    best.entity().id(), best.entity().name(), best.entity().kind().name(),
                    round(best.score()),
                    "Возможная опечатка: «" + rawName + "» ↔ «" + best.entity().name() + "» ("
                            + best.reason() + ")",
                    EntityMergeCandidate.PENDING, Instant.now(), null);
        }
        return newResolution(tenantId, sourceId, rawName, rawCanonical, entityId, canonicalDisplay,
                canonicalKey, kind, ontologyAttributes, null, ontologyCorrected, confidence, extracted,
                best == null ? 0.0 : best.score(), best == null ? "новая сущность" : "похожая сущность, создана отдельно",
                candidate, true);
    }

    /** Разрешение для неявного имени из факта/связи, отсутствующего в списке сущностей. */
    public Resolution resolveName(String tenantId, String rawName, String sourceId) {
        ExtractedEntity extracted = new ExtractedEntity(rawName == null ? "" : rawName.strip(),
                EntityKind.OTHER.name(), List.of(), Map.of(), 0.4, null);
        return resolve(tenantId, extracted, sourceId, "");
    }

    private MemoryEntity findUniqueByStem(List<MemoryEntity> existingEntities, String corePhrase,
                                          EntityKind kind, String ontologyClassId) {
        List<String> coreTokens = LexicalStems.tokens(corePhrase);
        if (coreTokens.isEmpty()) {
            return null;
        }
        List<String> coreStems = coreTokens.stream().map(LexicalStems::stem).toList();
        if (coreStems.stream().anyMatch(stem -> stem.length() < 2)) {
            return null;
        }
        Map<String, MemoryEntity> matches = new LinkedHashMap<>();
        for (MemoryEntity entity : existingEntities) {
            List<String> keys = new ArrayList<>();
            keys.add(entity.name());
            keys.add(entity.canonicalName());
            keys.addAll(entity.aliases());
            for (String key : keys) {
                List<String> keyTokens = LexicalStems.tokens(key);
                if (keyTokens.size() != coreTokens.size()) {
                    continue;
                }
                boolean same = true;
                for (int i = 0; i < coreTokens.size(); i++) {
                    if (!LexicalStems.stem(keyTokens.get(i)).equals(coreStems.get(i))) {
                        same = false;
                        break;
                    }
                }
                if (same) {
                    matches.putIfAbsent(entity.id(), entity);
                    break;
                }
            }
        }
        if (matches.size() == 1) {
            return matches.values().iterator().next();
        }
        if (matches.size() > 1) {
            List<MemoryEntity> compatibleMatches = matches.values().stream()
                    .filter(entity -> compatible(entity, kind, ontologyClassId))
                    .toList();
            if (compatibleMatches.size() == 1) {
                return compatibleMatches.get(0);
            }
        }
        return null;
    }

    private Optional<MemoryEntity> findExactMatch(String tenantId, List<MemoryEntity> existingEntities,
                                                   String normalizedRaw, String canonicalKey, String rawCanonical,
                                                   EntityKind kind, String ontologyClassId) {
        List<EntityAlias> aliases = knowledge.findEntityAliases(tenantId, normalizedRaw);
        for (EntityAlias alias : aliases) {
            Optional<MemoryEntity> entity = existingEntities.stream()
                    .filter(e -> e.id().equals(alias.entityId()))
                    .findFirst();
            if (entity.isPresent() && compatibleForExactName(entity.get(), kind, ontologyClassId)) {
                return entity;
            }
        }
        for (MemoryEntity entity : existingEntities) {
            if ((canonicalKey.equals(entity.canonicalName()) || rawCanonical.equals(entity.canonicalName())
                    || normalizedRaw.equals(Ontology.normalize(entity.name())))
                    && compatibleForExactName(entity, kind, ontologyClassId)) {
                return Optional.of(entity);
            }
        }
        return Optional.empty();
    }

    /**
     * Точное совпадение полного имени PERSON ↔ ROLE считается достаточным основанием,
     * чтобы не плодить дубли «люди»/«люди» из-за разметки LLM. Для нечётких совпадений
     * и разных веток онтологии (например, организация и место) правило не применяется.
     */
    private boolean compatibleForExactName(MemoryEntity entity, EntityKind kind, String ontologyClassId) {
        if (compatible(entity, kind, ontologyClassId)) {
            return true;
        }
        return (entity.kind() == EntityKind.PERSON && kind == EntityKind.ROLE)
                || (entity.kind() == EntityKind.ROLE && kind == EntityKind.PERSON);
    }

    private Candidate bestFuzzyCandidate(List<MemoryEntity> existingEntities, String normalizedRaw,
                                         String canonicalKey, String rawCanonical, EntityKind kind,
                                         String ontologyClassId) {
        List<String> newKeys = List.of(normalizedRaw, Ontology.normalize(canonicalKey));
        List<Candidate> scored = new ArrayList<>();
        for (MemoryEntity entity : existingEntities) {
            if (!compatible(entity, kind, ontologyClassId)) {
                continue;
            }
            List<String> existingKeys = new ArrayList<>();
            existingKeys.add(Ontology.normalize(entity.name()));
            existingKeys.add(Ontology.normalize(entity.canonicalName()));
            for (String alias : entity.aliases()) {
                existingKeys.add(Ontology.normalize(alias));
            }
            Match match = bestMatch(newKeys, existingKeys);
            if (match == null || match.score() < REVIEW_THRESHOLD) {
                continue;
            }
            boolean auto = match.distance() == 1
                    && match.maxLength() >= 5
                    && match.minLength() >= 4
                    && match.sameFirstChar()
                    && match.score() >= 0.78;
            boolean review = match.distance() <= 2 && match.score() >= REVIEW_THRESHOLD;
            if (auto || review) {
                scored.add(new Candidate(entity, round(match.score()), match.distance(), match.autoReason(),
                        auto, review));
            }
        }
        if (scored.isEmpty()) {
            return null;
        }
        scored.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparing(c -> c.entity().name()));
        Candidate top = scored.get(0);
        if (top.auto() && scored.size() > 1 && top.score() - scored.get(1).score() < AUTO_MARGIN) {
            top = new Candidate(top.entity(), top.score(), top.distance(), top.reason(), false, true);
        }
        return top;
    }

    private static Match bestMatch(List<String> left, List<String> right) {
        Match best = null;
        for (String a : left) {
            if (a == null || a.isBlank()) {
                continue;
            }
            for (String b : right) {
                if (b == null || b.isBlank()) {
                    continue;
                }
                int maxLen = Math.max(a.length(), b.length());
                int minLen = Math.min(a.length(), b.length());
                if (minLen < 3) {
                    continue;
                }
                int distance = damerauLevenshtein(a, b);
                double score = 1.0 - (double) distance / maxLen;
                boolean sameFirst = a.charAt(0) == b.charAt(0);
                if (best == null || score > best.score()) {
                    String reason = "Левенштейн " + distance + ", сходство " + Math.round(score * 100) + "%";
                    best = new Match(score, distance, maxLen, minLen, sameFirst, reason);
                }
            }
        }
        return best;
    }

    private Resolution existingResolution(String tenantId, String sourceId, String rawName, String rawCanonical,
                                          MemoryEntity existing, EntityKind ontologyKind,
                                          Map<String, String> ontologyAttributes, ExtractedEntity extracted,
                                          boolean ontologyCorrected, double score, String reason,
                                          EntityMergeCandidate candidate) {
        EntityKind effectiveKind = existing.kind() == EntityKind.OTHER && ontologyKind != EntityKind.OTHER
                ? ontologyKind : existing.kind();
        Map<String, String> effectiveAttributes = ontologyAttributes;
        if (existing.kind() != EntityKind.OTHER && effectiveKind != ontologyKind) {
            String existingClass = existing.attributes().get(Ontology.ATTR_CLASS);
            boolean metadataMatchesKind = existingClass != null
                    && ontology.classById(existingClass)
                    .map(cls -> cls.kind() == effectiveKind)
                    .orElse(false);
            effectiveAttributes = metadataMatchesKind
                    ? existing.attributes()
                    : ontology.metadata(ontology.classForKind(effectiveKind).id(),
                    existing.attributes().get(Ontology.ATTR_TERM));
        }
        return newResolution(tenantId, sourceId, rawName, rawCanonical, existing.id(), existing.name(),
                existing.canonicalName(), effectiveKind, effectiveAttributes, existing, ontologyCorrected,
                clamp(extracted.confidence()), extracted, score, reason, candidate, false);
    }

    private Resolution newResolution(String tenantId, String sourceId, String rawName, String rawCanonical,
                                     String entityId, String name, String canonicalName, EntityKind kind,
                                     Map<String, String> ontologyAttributes, MemoryEntity existing,
                                     boolean ontologyCorrected, double confidence, ExtractedEntity extracted,
                                     double score, String reason, EntityMergeCandidate candidate, boolean created) {
        Set<String> aliases = new LinkedHashSet<>();
        if (!Ontology.normalize(rawName).equals(Ontology.normalize(name))
                || !Ontology.normalize(rawName).equals(Ontology.normalize(canonicalName))) {
            aliases.add(rawName);
        }
        if (extracted.aliases() != null) {
            for (String alias : extracted.aliases()) {
                if (alias != null && !alias.isBlank()
                        && !Ontology.normalize(alias).equals(Ontology.normalize(name))
                        && !Ontology.normalize(alias).equals(Ontology.normalize(canonicalName))) {
                    aliases.add(alias.strip());
                }
            }
        }
        List<EntityAlias> aliasRecords = new ArrayList<>();
        Instant now = Instant.now();
        for (String alias : aliases) {
            String normalized = Ontology.normalize(alias);
            if (normalized.isBlank()) {
                continue;
            }
            aliasRecords.add(new EntityAlias(
                    Ids.deterministic(tenantId, "entity-alias", entityId, normalized),
                    tenantId, entityId, alias, normalized, sourceId, confidence, now));
        }
        return new Resolution(rawName, rawCanonical, entityId, name, canonicalName, kind, Set.copyOf(aliases),
                Map.copyOf(ontologyAttributes), existing, ontologyCorrected, confidence, round(score), reason,
                List.copyOf(aliasRecords), candidate, created);
    }

    private boolean compatible(MemoryEntity entity, EntityKind kind, String ontologyClassId) {
        if (entity.kind() == kind || entity.kind() == EntityKind.OTHER || kind == EntityKind.OTHER) {
            return true;
        }
        String existingClass = entity.attributes().get(Ontology.ATTR_CLASS);
        return existingClass != null && ontology.compatible(kind, ontologyClassId, entity.kind(), existingClass);
    }

    private static String sourceEntityIdFirst(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    private static double clamp(Double value) {
        if (value == null) {
            return 0.6;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /** Расстояние Дамерау — Левенштейна (учитывает перестановку соседних букв). */
    static int damerauLevenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        int[][] dp = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) {
            dp[i][0] = i;
        }
        for (int j = 0; j <= m; j++) {
            dp[0][j] = j;
        }
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int value = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2)
                        && a.charAt(i - 2) == b.charAt(j - 1)) {
                    value = Math.min(value, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = value;
            }
        }
        return dp[n][m];
    }

    public record Resolution(
            String rawName,
            String rawCanonical,
            String entityId,
            String name,
            String canonicalName,
            EntityKind kind,
            Set<String> newAliases,
            Map<String, String> ontologyAttributes,
            MemoryEntity existing,
            boolean ontologyCorrected,
            double confidence,
            double matchScore,
            String matchReason,
            List<EntityAlias> aliasesToSave,
            EntityMergeCandidate mergeCandidate,
            boolean created) {
    }

    private record Candidate(MemoryEntity entity, double score, int distance, String reason,
                             boolean auto, boolean review) {
    }

    private record Match(double score, int distance, int maxLength, int minLength,
                         boolean sameFirstChar, String autoReason) {
    }
}
