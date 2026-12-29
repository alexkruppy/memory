package com.enterprise.memory.knowledge;

import com.enterprise.memory.ai.deterministic.RuleBasedExtractor;
import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.MemoryEntity;
import com.enterprise.memory.domain.port.KnowledgeRepository;
import com.enterprise.memory.domain.support.TextSupport;
import com.enterprise.memory.knowledge.ontology.Ontology;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Детерминированный fallback для простых русских предложений вида
 * «подлежащее + действие + объект/место». Включается только когда LLM
 * не вернула ни одного факта. Работает по известным сущностям памяти,
 * онтологии и подсказкам LLM; каждое извлечение подтверждается дословной
 * цитатой предложения. Связи по-прежнему выводятся из фактов в KnowledgeService.
 */
final class SimpleFactFallbackExtractor {

    private static final int MAX_ENTITIES = 5000;
    private static final Pattern WORD = Pattern.compile(
            "[\\p{L}\\p{N}]+(?:[-'][\\p{L}\\p{N}]+)*", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Set<String> PREPOSITIONS = Set.of(
            "в", "во", "на", "у", "из", "с", "со", "к", "ко", "по", "о", "об", "обо",
            "про", "для", "около", "возле", "рядом", "через", "под", "над", "за",
            "перед", "между", "внутри", "посреди", "среди", "вокруг", "вдоль",
            "мимо", "кроме", "без", "до", "от", "после", "ради", "сквозь"
    );

    private static final Set<String> CONJUNCTIONS = Set.of(
            "и", "а", "но", "да", "или", "либо", "же", "бы", "ли", "чтобы", "что", "если", "как"
    );

    private static final Set<String> PRONOUNS = Set.of(
            "я", "ты", "он", "она", "оно", "они", "мы", "вы", "это", "этот", "эта", "эти",
            "того", "этого", "той", "свой", "своя", "свои", "мой", "моя", "мои", "наш", "наша",
            "ваш", "ваша", "его", "ее", "их", "кто", "что", "который", "которая", "которые"
    );

    private static final Set<String> NON_VERBS = Set.of(
            "против", "вокруг", "около", "после", "перед", "через", "между", "вместе",
            "внутри", "среди", "возле", "рядом", "всегда", "никогда", "иногда", "обычно",
            "часто", "редко", "порой", "сейчас", "теперь", "также", "тоже", "даже", "уже",
            "еще", "как", "правило", "очень", "много", "мало", "больше", "меньше", "только",
            "именно", "почти", "сразу", "потом", "затем", "вдруг", "снова", "опять", "здесь",
            "там", "тут", "везде", "нигде", "можно", "нельзя", "нужно", "надо", "быть",
            "был", "была", "было", "были", "есть", "нет"
    );

    private static final Set<String> SUBJECT_TRAILING_MODIFIERS = Set.of(
            "иногда", "обычно", "часто", "редко", "всегда", "никогда", "порой",
            "сейчас", "теперь", "также", "тоже", "даже", "уже", "еще", "очень",
            "почти", "преимущественно", "в", "основном"
    );

    private static final Set<String> NON_SUBJECT_WORDS = union(
            NON_VERBS, PREPOSITIONS, CONJUNCTIONS, PRONOUNS,
            Set.of("большинство", "большая", "часть", "многие", "некоторые", "все", "вся",
                    "каждый", "группа", "число", "множество", "половина", "треть", "четверть")
    );

    private static final Set<String> NON_OBJECT_WORDS = union(
            NON_VERBS, CONJUNCTIONS, PRONOUNS,
            Set.of("большинство", "большая", "часть", "многие", "некоторые", "все", "вся")
    );

    private static final List<String> VERB_ENDINGS = List.of(
            "ться", "тся", "ать", "ять", "ить", "еть", "уть", "оть", "ыть", "чь", "ти", "ть",
            "ет", "ит", "ешь", "ишь", "ем", "им", "ете", "ите", "ут", "ют", "ат", "ят",
            "ал", "ял", "ил", "ел", "ул", "ол", "ыл", "ла", "ло", "ли"
    );

    private final KnowledgeRepository knowledge;
    private final Ontology ontology;

    SimpleFactFallbackExtractor(KnowledgeRepository knowledge, Ontology ontology) {
        this.knowledge = knowledge;
        this.ontology = ontology;
    }

    ExtractionPayload extract(String tenantId, String text, ExtractionPayload hints, String languageHint) {
        String source = text == null ? "" : text;
        List<Variant> lexicon = buildLexicon(tenantId, hints);
        Map<String, ExtractedEntity> entities = new LinkedHashMap<>();
        List<ExtractedFact> facts = new ArrayList<>();
        List<RuleBasedExtractor.Sentence> sentences = RuleBasedExtractor.sentences(source);

        for (RuleBasedExtractor.Sentence sentence : sentences) {
            if (facts.size() >= 50) {
                break;
            }
            List<Token> tokens = tokenize(sentence.text());
            if (tokens.size() < 3) {
                continue;
            }
            FactCandidate candidate = parseSentence(lexicon, tokens);
            if (candidate == null) {
                continue;
            }
            String quote = sentence.text().strip();
            registerEntity(entities, candidate.subject(), quote);
            registerEntity(entities, candidate.object().phrase(), quote);
            FactKind kind = inferFactKind(candidate.predicate(), candidate.object().locationPreposition());
            facts.add(new ExtractedFact(
                    candidate.subject().canonical(),
                    candidate.predicate(),
                    kind.name(),
                    candidate.object().phrase().canonical(),
                    null,
                    0.8,
                    quote));
        }

        String language = languageHint == null || languageHint.isBlank()
                ? (hints != null && hints.language() != null && !hints.language().isBlank()
                ? hints.language() : "ru")
                : languageHint;
        String summary = hints != null && hints.summary() != null && !hints.summary().isBlank()
                ? hints.summary()
                : summarize(sentences);
        return new ExtractionPayload(language, summary, new ArrayList<>(entities.values()), facts,
                List.of(), List.of());
    }

    private List<Variant> buildLexicon(String tenantId, ExtractionPayload hints) {
        Map<String, Variant> variants = new LinkedHashMap<>();
        for (MemoryEntity entity : knowledge.findEntities(tenantId, MAX_ENTITIES)) {
            addVariant(variants, entity.name(), entity.kind(), entity.name(), 3);
            addVariant(variants, entity.canonicalName(), entity.kind(), entity.name(), 3);
            for (String alias : entity.aliases()) {
                addVariant(variants, alias, entity.kind(), entity.name(), 3);
            }
        }
        for (Ontology.OntologyTerm term : ontology.terms()) {
            addVariant(variants, term.canonical(), term.kind(), term.canonical(), 2);
            for (String alias : term.aliases()) {
                addVariant(variants, alias, term.kind(), term.canonical(), 2);
            }
        }
        if (hints != null) {
            for (ExtractedEntity entity : hints.entities()) {
                if (entity == null || entity.name() == null || entity.name().isBlank()) {
                    continue;
                }
                EntityKind kind = EntityKind.fromString(entity.kind());
                addVariant(variants, entity.name(), kind, entity.name(), 1);
                for (String alias : entity.aliases()) {
                    addVariant(variants, alias, kind, entity.name(), 1);
                }
            }
        }
        return List.copyOf(variants.values());
    }

    private static void addVariant(Map<String, Variant> variants, String surface, EntityKind kind,
                                   String canonical, int priority) {
        if (surface == null || surface.isBlank() || canonical == null || canonical.isBlank()) {
            return;
        }
        List<String> tokens = LexicalStems.tokens(surface);
        if (tokens.isEmpty()) {
            return;
        }
        String key = LexicalStems.normalize(canonical) + "|" + String.join(" ", tokens);
        Variant existing = variants.get(key);
        if (existing == null || priority > existing.priority()) {
            variants.put(key, new Variant(canonical.strip(), kind == null ? EntityKind.OTHER : kind,
                    tokens, priority));
        }
    }

    private FactCandidate parseSentence(List<Variant> lexicon, List<Token> tokens) {
        for (int i = 1; i < tokens.size() - 1; i++) {
            Token token = tokens.get(i);
            if (!isVerb(token.norm())) {
                continue;
            }
            PhraseMatch subject = findSubject(lexicon, tokens, i);
            if (subject == null) {
                continue;
            }
            ObjectResult object = findObject(lexicon, tokens, i);
            if (object == null) {
                continue;
            }
            if (TextSupport.canonicalize(subject.canonical())
                    .equals(TextSupport.canonicalize(object.phrase().canonical()))) {
                continue;
            }
            return new FactCandidate(subject, object, token.norm());
        }
        return null;
    }

    private PhraseMatch findSubject(List<Variant> lexicon, List<Token> tokens, int verbIndex) {
        PhraseMatch best = null;
        int bestScore = -1;
        int bestLength = 0;
        List<String> norms = norms(tokens);

        for (int start = 0; start < verbIndex; start++) {
            List<String> prefix = norms.subList(0, start);
            if (!prefix.isEmpty() && !QuantifierNormalizer.isAllPrefix(prefix)) {
                continue;
            }
            for (int end = start + 1; end <= verbIndex; end++) {
                List<String> trailing = norms.subList(end, verbIndex);
                if (!allIn(trailing, SUBJECT_TRAILING_MODIFIERS)) {
                    continue;
                }
                Match match = matchSpan(lexicon, tokens, start, end);
                if (match == null) {
                    continue;
                }
                int length = end - start;
                if (match.score() > bestScore || (match.score() == bestScore && length > bestLength)) {
                    best = phraseMatch(match, tokens, 0, end);
                    bestScore = match.score();
                    bestLength = length;
                }
            }
        }
        if (best != null) {
            return best;
        }

        int end = verbIndex;
        while (end > 0 && SUBJECT_TRAILING_MODIFIERS.contains(norms.get(end - 1))) {
            end--;
        }
        int start = QuantifierNormalizer.consumePrefix(norms, 0, end);
        if (start >= end) {
            return null;
        }
        List<Token> core = tokens.subList(start, end);
        if (core.size() > 3 || !validPhraseTokens(core, NON_SUBJECT_WORDS, true)) {
            return null;
        }
        String canonical = canonicalUnknownSubject(core);
        if (canonical.isBlank()) {
            return null;
        }
        String rawPhrase = String.join(" ", norms.subList(0, end));
        List<String> aliases = aliasIfDifferent(canonical, rawPhrase);
        return new PhraseMatch(canonical, EntityKind.OTHER, aliases);
    }

    private ObjectResult findObject(List<Variant> lexicon, List<Token> tokens, int verbIndex) {
        int after = verbIndex + 1;
        int n = tokens.size();
        List<String> norms = norms(tokens);
        PhraseMatch best = null;
        int bestScore = -1;
        int bestLength = 0;
        boolean bestPreposition = false;

        for (int start = after; start < n; start++) {
            List<String> leading = norms.subList(after, start);
            if (!leading.isEmpty() && !allIn(leading, PREPOSITIONS)) {
                continue;
            }
            Match match = matchSpan(lexicon, tokens, start, n);
            if (match == null) {
                continue;
            }
            int length = n - start;
            if (match.score() > bestScore || (match.score() == bestScore && length > bestLength)) {
                best = phraseMatch(match, tokens, start, n);
                bestScore = match.score();
                bestLength = length;
                bestPreposition = !leading.isEmpty();
            }
        }
        if (best != null) {
            return new ObjectResult(best, bestPreposition);
        }

        int start = after;
        boolean preposition = false;
        while (start < n && PREPOSITIONS.contains(norms.get(start))) {
            start++;
            preposition = true;
        }
        if (start >= n) {
            return null;
        }
        List<Token> core = tokens.subList(start, n);
        if (core.size() > 4 || !validPhraseTokens(core, NON_OBJECT_WORDS, false)) {
            return null;
        }
        String canonical = canonicalUnknownObject(core);
        if (canonical.isBlank()) {
            return null;
        }
        String rawPhrase = String.join(" ", norms.subList(start, n));
        List<String> aliases = aliasIfDifferent(canonical, rawPhrase);
        return new ObjectResult(new PhraseMatch(canonical, EntityKind.OTHER, aliases), preposition);
    }

    private static PhraseMatch phraseMatch(Match match, List<Token> tokens, int start, int end) {
        List<String> norms = norms(tokens);
        String rawPhrase = String.join(" ", norms.subList(start, end));
        return new PhraseMatch(match.canonical(), match.kind(), aliasIfDifferent(match.canonical(), rawPhrase));
    }

    private static List<String> aliasIfDifferent(String canonical, String rawPhrase) {
        if (rawPhrase == null || rawPhrase.isBlank() || rawPhrase.length() > 200) {
            return List.of();
        }
        if (TextSupport.canonicalize(rawPhrase).equals(TextSupport.canonicalize(canonical))) {
            return List.of();
        }
        return List.of(rawPhrase);
    }

    private static Match matchSpan(List<Variant> lexicon, List<Token> tokens, int start, int end) {
        int length = end - start;
        if (length <= 0) {
            return null;
        }
        int bestScore = -1;
        Map<String, Match> bestByCanonical = new LinkedHashMap<>();
        for (Variant variant : lexicon) {
            if (variant.tokens().size() != length) {
                continue;
            }
            int exact = 0;
            boolean matches = true;
            for (int i = 0; i < length; i++) {
                String variantToken = variant.tokens().get(i);
                String sentenceToken = tokens.get(start + i).norm();
                if (!LexicalStems.stemsMatch(variantToken, sentenceToken)) {
                    matches = false;
                    break;
                }
                if (variantToken.equals(sentenceToken)) {
                    exact++;
                }
            }
            if (!matches) {
                continue;
            }
            int score = exact * 10 + Math.min(length, 9);
            String canonicalKey = LexicalStems.normalize(variant.canonical());
            Match candidate = new Match(variant.canonical(), variant.kind(), score);
            if (score > bestScore) {
                bestScore = score;
                bestByCanonical.clear();
                bestByCanonical.put(canonicalKey, candidate);
            } else if (score == bestScore) {
                bestByCanonical.putIfAbsent(canonicalKey, candidate);
            }
        }
        return bestByCanonical.size() == 1 ? bestByCanonical.values().iterator().next() : null;
    }

    private static void registerEntity(Map<String, ExtractedEntity> entities, PhraseMatch phrase, String quote) {
        String canonical = phrase.canonical() == null ? "" : phrase.canonical().strip();
        String key = TextSupport.canonicalize(canonical);
        if (key.isBlank()) {
            return;
        }
        ExtractedEntity candidate = new ExtractedEntity(canonical, phrase.kind().name(), phrase.aliases(),
                Map.of(), 0.8, quote);
        entities.merge(key, candidate, (a, b) -> {
            LinkedHashSet<String> aliases = new LinkedHashSet<>(a.aliases());
            aliases.addAll(b.aliases());
            EntityKind kind = EntityKind.fromString(a.kind());
            EntityKind otherKind = EntityKind.fromString(b.kind());
            if (kind == EntityKind.OTHER && otherKind != EntityKind.OTHER) {
                kind = otherKind;
            }
            return new ExtractedEntity(a.name(), kind.name(), List.copyOf(aliases), a.attributes(),
                    Math.max(nvl(a.confidence()), nvl(b.confidence())), a.quote() != null ? a.quote() : b.quote());
        });
    }

    private static String canonicalUnknownSubject(List<Token> core) {
        if (core.size() == 1) {
            return QuantifierNormalizer.canonicalNoun(core.get(0).norm());
        }
        return String.join(" ", core.stream().map(Token::norm).toList());
    }

    private static String canonicalUnknownObject(List<Token> core) {
        if (core.size() != 1) {
            return String.join(" ", core.stream().map(Token::norm).toList());
        }
        String token = core.get(0).norm();
        String irregular = QuantifierNormalizer.canonicalNoun(token);
        if (!irregular.equals(token)) {
            return irregular;
        }
        if (token.length() >= 4 && token.endsWith("у")) {
            return token.substring(0, token.length() - 1) + "а";
        }
        if (token.length() >= 4 && token.endsWith("ю")) {
            return token.substring(0, token.length() - 1) + "я";
        }
        return token;
    }

    private static boolean validPhraseTokens(List<Token> tokens, Set<String> forbidden, boolean subject) {
        for (Token token : tokens) {
            String norm = token.norm();
            if (norm.length() < 2 || forbidden.contains(norm) || isVerb(norm)) {
                return false;
            }
            if (subject && (PREPOSITIONS.contains(norm) || CONJUNCTIONS.contains(norm))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isVerb(String token) {
        if (token == null || token.length() < 3 || NON_VERBS.contains(token)) {
            return false;
        }
        for (String ending : VERB_ENDINGS) {
            if (token.endsWith(ending) && token.length() - ending.length() >= 2) {
                return true;
            }
        }
        return false;
    }

    private static FactKind inferFactKind(String predicate, boolean locationPreposition) {
        if (predicate.startsWith("жив") || predicate.startsWith("обита") || predicate.startsWith("наход")
                || predicate.startsWith("располож")) {
            return FactKind.LOCATION;
        }
        return locationPreposition && predicate.endsWith("ть") ? FactKind.LOCATION : FactKind.MISC;
    }

    private static List<Token> tokenize(String text) {
        List<Token> result = new ArrayList<>();
        Matcher matcher = WORD.matcher(text == null ? "" : text);
        while (matcher.find()) {
            String raw = matcher.group();
            String norm = LexicalStems.normalize(raw);
            if (!norm.isBlank()) {
                result.add(new Token(raw, norm));
            }
        }
        return result;
    }

    private static List<String> norms(List<Token> tokens) {
        List<String> result = new ArrayList<>(tokens.size());
        for (Token token : tokens) {
            result.add(token.norm());
        }
        return result;
    }

    private static boolean allIn(List<String> values, Set<String> allowed) {
        for (String value : values) {
            if (!allowed.contains(value)) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> union(Set<String>... sets) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Set<String> set : sets) {
            result.addAll(set);
        }
        return Set.copyOf(result);
    }

    private static String summarize(List<RuleBasedExtractor.Sentence> sentences) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (RuleBasedExtractor.Sentence sentence : sentences) {
            if (count >= 3 || sb.length() > 600) {
                break;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(sentence.text());
            count++;
        }
        String summary = sb.toString();
        return summary.length() > 900 ? summary.substring(0, 900) : summary;
    }

    private static double nvl(Double value) {
        return value == null ? 0.0 : value;
    }

    private record Token(String raw, String norm) {
    }

    private record Variant(String canonical, EntityKind kind, List<String> tokens, int priority) {
    }

    private record Match(String canonical, EntityKind kind, int score) {
    }

    private record PhraseMatch(String canonical, EntityKind kind, List<String> aliases) {
    }

    private record ObjectResult(PhraseMatch phrase, boolean locationPreposition) {
    }

    private record FactCandidate(PhraseMatch subject, ObjectResult object, String predicate) {
    }
}
