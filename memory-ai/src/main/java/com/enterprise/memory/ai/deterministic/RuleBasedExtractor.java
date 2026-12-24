package com.enterprise.memory.ai.deterministic;

import com.enterprise.memory.domain.dto.ExtractedEntity;
import com.enterprise.memory.domain.dto.ExtractedFact;
import com.enterprise.memory.domain.dto.ExtractedRelation;
import com.enterprise.memory.domain.dto.ExtractionPayload;
import com.enterprise.memory.domain.model.EntityKind;
import com.enterprise.memory.domain.model.FactKind;
import com.enterprise.memory.domain.model.RelationKind;
import com.enterprise.memory.domain.support.TextSupport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Детерминированный извлекатель знаний на основе правил. Используется, когда внешняя LLM
 * не подключена: обеспечивает полностью рабочий сценарий офлайн и служит эталоном в тестах.
 * Реализует тот же контракт, что и промпт knowledge-extraction.
 *
 * <p>Все регулярные выражения компилируются с {@link Pattern#UNICODE_CHARACTER_CLASS}, иначе
 * границы слов {@code \b} не работают для кириллицы.</p>
 */
public class RuleBasedExtractor {

    private static final int U = Pattern.UNICODE_CHARACTER_CLASS;
    private static final int UI = Pattern.UNICODE_CHARACTER_CLASS | Pattern.CASE_INSENSITIVE;

    private static final Pattern ORG_RU = Pattern.compile(
            "\\b(ООО|ОАО|ЗАО|ПАО|АО|ИП|НКО)\\s*[«\"']?([\\p{Lu}][\\p{L}\\p{N}!&\\-]*(?:\\s+[\\p{Lu}][\\p{L}\\p{N}!&\\-]*){0,4})[»\"']?",
            U);
    private static final Pattern ORG_EN = Pattern.compile(
            "\\b([A-Z][\\p{L}\\p{N}&\\-]*(?:\\s+[A-Z][\\p{L}\\p{N}&\\-]*){0,4})\\s+(LLC|Ltd\\.?|Inc\\.?|Corp\\.?|GmbH|LLP|PLC)\\b",
            U);
    private static final Pattern MONEY = Pattern.compile(
            "(\\d[\\d\\s\\u00a0]*(?:[.,]\\d+)?)\\s*(руб(?:лей|ля|\\.)?|₽|RUB|USD|EUR|\\$|€)",
            UI);
    private static final Pattern MONEY_WORDS = Pattern.compile(
            "(\\d[\\d\\s\\u00a0]*(?:[.,]\\d+)?)\\s*(тыс\\.?|тысяч[а-яё]*|млн|миллион[а-яё]*|million|thousand)\\s*(руб[а-яё\\.]*|RUB|USD|долларов)?",
            UI);
    private static final Pattern DATE_NUM = Pattern.compile("\\b(\\d{1,2}[./\\-]\\d{1,2}[./\\-]\\d{2,4})\\b", U);
    private static final Pattern DATE_RU = Pattern.compile(
            "\\b(\\d{1,2})\\.?\\s+(января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря)\\s+(\\d{4})",
            UI);
    private static final Pattern DURATION = Pattern.compile(
            "\\b(\\d{1,4})\\s+(календарн[а-яё]*|рабоч[а-яё]*|банковск[а-яё]*)?\\s*(?:дн(?:ей|я|и)|days?|недел[а-яё]*|months?|месяц[а-яё]*)",
            UI);
    private static final Pattern CONTRACT = Pattern.compile(
            "\\b(Договор|Контракт|Соглашение|Agreement|Contract)\\b(\\s*№\\s*[\\p{L}\\p{N}\\-/_]+)?",
            UI);
    private static final Pattern PERSON_RU = Pattern.compile(
            "\\b([А-ЯЁ][а-яё]{2,})\\s+([А-ЯЁ][а-яё]{2,})(?:\\s+([А-ЯЁ][а-яё]{2,}))?\\b",
            U);
    private static final Pattern ROLE = Pattern.compile(
            "\\b((?:генеральн|финансов|коммерческ|исполнительн|техническ)[а-яё]+\\s+директор[а-яё]*|"
                    + "заместител[а-яё]+\\s+директор[а-яё]*|главн[а-яё]+\\s+бухгалтер[а-яё]*|"
                    + "директор[а-яё]*|бухгалтер[а-яё]*|юрисконсульт[а-яё]*|юрист[а-яё]*|"
                    + "руководител[а-яё]*|менеджер[а-яё]*|CEO|CTO|CFO|director|manager|lawyer)\\b",
            UI);

    private static final Pattern PAYMENT = Pattern.compile(
            "(оплат[а-яё]*|стоимост[а-яё]*|цена|сумм[а-яё]*|плат[а-яё]*|вознагражд[а-яё]*|payment|fee|price|amount|cost)",
            UI);
    private static final Pattern TERM = Pattern.compile(
            "(срок[а-яё]*|в течение|не позднее|до \\d|term|deadline|within)", UI);
    private static final Pattern PARTY = Pattern.compile(
            "(сторон[а-яё]*|между|участник[а-яё]*|party|parties|between)", UI);
    private static final Pattern OBLIGATION = Pattern.compile(
            "(обязан[а-яё]*|обязуется|должен|shall|must|undertakes)", UI);
    private static final Pattern LOCATION = Pattern.compile(
            "(адрес[а-яё]*|местонахожд[а-яё]*|location|address)", UI);
    private static final Pattern REPRESENTS = Pattern.compile(
            "(представля[а-яё]*|подписал[а-яё]*|действу[а-яё]* на основании|signs|represented by)", UI);

    private static final Set<String> STOPWORDS = Set.of(
            "договор", "контракт", "соглашение", "стороны", "оплата", "срок", "цена", "сумма",
            "приложение", "протокол", "акт", "сторона", "исполнитель", "заказчик", "поставщик",
            "покупатель", "продавец", "арендодатель", "арендатор", "лицензиар", "лицензиат",
            "россия", "москва", "agreement", "contract", "payment");

    public ExtractionPayload extract(String sourceId, String text, String languageHint) {
        String source = text == null ? "" : text;
        List<Sentence> sentences = sentences(source);
        Map<String, ExtractedEntity> entities = new LinkedHashMap<>();
        List<ExtractedFact> facts = new ArrayList<>();
        List<ExtractedRelation> relations = new ArrayList<>();

        String currentSubject = null;
        for (Sentence sentence : sentences) {
            List<Found> found = new ArrayList<>();
            found.addAll(findOrganizations(sentence));
            found.addAll(findAmounts(sentence));
            found.addAll(findDates(sentence));
            found.addAll(findContracts(sentence));
            found.addAll(findRoles(sentence));
            found.addAll(findPersons(sentence, found));

            for (Found f : found) {
                registerEntity(entities, f, sentence);
            }
            String explicitSubject = found.stream()
                    .filter(f -> f.kind == EntityKind.ORGANIZATION || f.kind == EntityKind.PERSON
                            || f.kind == EntityKind.CONTRACT)
                    .map(Found::name)
                    .findFirst()
                    .orElse(null);
            if (explicitSubject != null) {
                currentSubject = explicitSubject;
            }
            buildFacts(facts, sentence, found, explicitSubject != null ? explicitSubject : currentSubject);
            buildRelations(relations, sentence, found);
        }

        String language = languageHint == null || languageHint.isBlank() ? detectLanguage(source) : languageHint;
        return new ExtractionPayload(
                language,
                summarize(sentences),
                new ArrayList<>(entities.values()),
                facts,
                relations,
                List.of());
    }

    private void registerEntity(Map<String, ExtractedEntity> entities, Found found, Sentence sentence) {
        String canonical = TextSupport.canonicalize(found.name);
        if (canonical.isBlank()) {
            return;
        }
        entities.merge(canonical, new ExtractedEntity(found.name, found.kind.name(), List.of(), Map.of(),
                        found.confidence, sentence.text),
                (a, b) -> a.confidence() >= b.confidence() ? a : b);
    }

    private void buildFacts(List<ExtractedFact> facts, Sentence sentence, List<Found> found, String subject) {
        if (subject == null) {
            return;
        }
        for (Found f : found) {
            if (f.kind == EntityKind.MONEY && PAYMENT.matcher(sentence.text).find()) {
                facts.add(new ExtractedFact(subject, "сумма", FactKind.AMOUNT.name(),
                        f.name, f.name, 0.85, sentence.text));
            } else if (f.kind == EntityKind.DATE && TERM.matcher(sentence.text).find()) {
                boolean deadline = sentence.text.toLowerCase(Locale.ROOT).contains("не позднее")
                        || sentence.text.toLowerCase(Locale.ROOT).contains("до ");
                facts.add(new ExtractedFact(subject, deadline ? "срок исполнения" : "срок",
                        (deadline ? FactKind.DEADLINE : FactKind.TERM).name(),
                        f.name, f.name, 0.8, sentence.text));
            } else if (f.kind == EntityKind.ROLE) {
                facts.add(new ExtractedFact(subject, "должность", FactKind.ROLE.name(),
                        f.name, f.name, 0.7, sentence.text));
            }
        }

        if (PARTY.matcher(sentence.text).find()) {
            String parties = found.stream()
                    .filter(f -> f.kind == EntityKind.ORGANIZATION || f.kind == EntityKind.PERSON)
                    .map(Found::name)
                    .reduce((a, b) -> a + ", " + b)
                    .orElse(subject);
            facts.add(new ExtractedFact(subject, "сторона", FactKind.PARTY.name(), parties, null, 0.75,
                    sentence.text));
        }

        Matcher obligation = OBLIGATION.matcher(sentence.text);
        if (obligation.find()) {
            String clause = sentence.text.substring(obligation.start()).strip();
            if (clause.length() > 300) {
                clause = clause.substring(0, 300);
            }
            facts.add(new ExtractedFact(subject, "обязанность", FactKind.OBLIGATION.name(),
                    clause, null, 0.7, sentence.text));
        }
        if (LOCATION.matcher(sentence.text).find()) {
            facts.add(new ExtractedFact(subject, "адрес", FactKind.LOCATION.name(),
                    sentence.text.strip(), null, 0.6, sentence.text));
        }
    }

    private void buildRelations(List<ExtractedRelation> relations, Sentence sentence, List<Found> found) {
        List<Found> orgs = found.stream().filter(f -> f.kind == EntityKind.ORGANIZATION).toList();
        List<Found> persons = found.stream().filter(f -> f.kind == EntityKind.PERSON).toList();
        List<Found> contracts = found.stream().filter(f -> f.kind == EntityKind.CONTRACT).toList();

        for (Found org : orgs) {
            for (Found contract : contracts) {
                relations.add(new ExtractedRelation(org.name, contract.name, RelationKind.PARTY_TO.name(),
                        0.8, sentence.text));
            }
        }
        for (Found person : persons) {
            for (Found org : orgs) {
                RelationKind kind = REPRESENTS.matcher(sentence.text).find()
                        ? RelationKind.REPRESENTS : RelationKind.WORKS_FOR;
                relations.add(new ExtractedRelation(person.name, org.name, kind.name(), 0.65, sentence.text));
            }
        }
        if (orgs.size() >= 2) {
            relations.add(new ExtractedRelation(orgs.get(0).name, orgs.get(1).name,
                    RelationKind.RELATED_TO.name(), 0.55, sentence.text));
        }
    }

    private List<Found> findOrganizations(Sentence sentence) {
        List<Found> found = new ArrayList<>();
        Matcher ru = ORG_RU.matcher(sentence.text);
        while (ru.find()) {
            found.add(new Found((ru.group(1) + " " + ru.group(2)).strip(), EntityKind.ORGANIZATION,
                    ru.start(), ru.end(), 0.8));
        }
        Matcher en = ORG_EN.matcher(sentence.text);
        while (en.find()) {
            found.add(new Found((en.group(1) + " " + en.group(2)).strip(), EntityKind.ORGANIZATION,
                    en.start(), en.end(), 0.8));
        }
        return found;
    }

    private List<Found> findPersons(Sentence sentence, List<Found> existing) {
        List<Found> found = new ArrayList<>();
        Matcher matcher = PERSON_RU.matcher(sentence.text);
        while (matcher.find()) {
            String first = matcher.group(1);
            String second = matcher.group(2);
            if (STOPWORDS.contains(first.toLowerCase(Locale.ROOT))
                    || STOPWORDS.contains(second.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (overlaps(existing, matcher.start(), matcher.end())) {
                continue;
            }
            String name = matcher.group(3) == null
                    ? first + " " + second
                    : first + " " + second + " " + matcher.group(3);
            found.add(new Found(name, EntityKind.PERSON, matcher.start(), matcher.end(), 0.6));
        }
        return found;
    }

    private static boolean overlaps(List<Found> existing, int start, int end) {
        return existing.stream().anyMatch(f -> f.kind == EntityKind.ORGANIZATION
                && start < f.end && end > f.start);
    }

    private List<Found> findAmounts(Sentence sentence) {
        List<Found> found = new ArrayList<>();
        Matcher matcher = MONEY.matcher(sentence.text);
        while (matcher.find()) {
            found.add(new Found((matcher.group(1).strip() + " " + matcher.group(2)).strip(),
                    EntityKind.MONEY, matcher.start(), matcher.end(), 0.85));
        }
        Matcher words = MONEY_WORDS.matcher(sentence.text);
        while (words.find()) {
            if (found.stream().noneMatch(f -> f.start == words.start())) {
                found.add(new Found(words.group().strip(), EntityKind.MONEY, words.start(), words.end(), 0.8));
            }
        }
        return found;
    }

    private List<Found> findDates(Sentence sentence) {
        List<Found> found = new ArrayList<>();
        Matcher num = DATE_NUM.matcher(sentence.text);
        while (num.find()) {
            found.add(new Found(num.group(1), EntityKind.DATE, num.start(), num.end(), 0.85));
        }
        Matcher ru = DATE_RU.matcher(sentence.text);
        while (ru.find()) {
            found.add(new Found(ru.group(), EntityKind.DATE, ru.start(), ru.end(), 0.85));
        }
        Matcher duration = DURATION.matcher(sentence.text);
        while (duration.find()) {
            found.add(new Found(duration.group().strip(), EntityKind.DATE, duration.start(), duration.end(), 0.8));
        }
        return found;
    }

    private List<Found> findContracts(Sentence sentence) {
        List<Found> found = new ArrayList<>();
        Matcher matcher = CONTRACT.matcher(sentence.text);
        while (matcher.find()) {
            found.add(new Found(matcher.group().strip(), EntityKind.CONTRACT, matcher.start(), matcher.end(), 0.7));
        }
        return found;
    }

    private List<Found> findRoles(Sentence sentence) {
        List<Found> found = new ArrayList<>();
        Matcher matcher = ROLE.matcher(sentence.text);
        while (matcher.find()) {
            found.add(new Found(matcher.group().strip(), EntityKind.ROLE, matcher.start(), matcher.end(), 0.7));
        }
        return found;
    }

    /**
     * Разбивает текст на предложения, сохраняя точные смещения. Точка внутри числа
     * (например, в дате 30.06.2024) не считается концом предложения.
     */
    public static List<Sentence> sentences(String text) {
        List<Sentence> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        int start = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (start < 0) {
                if (!Character.isWhitespace(c)) {
                    start = i;
                }
                continue;
            }
            boolean endOfSentence = false;
            if (c == '.' || c == '!' || c == '?') {
                boolean decimal = c == '.' && i > 0 && i + 1 < text.length()
                        && Character.isDigit(text.charAt(i - 1)) && Character.isDigit(text.charAt(i + 1));
                if (!decimal) {
                    endOfSentence = true;
                }
            }
            // Перенос строки внутри абзаца — мягкий перенос (документы с разбивкой по строкам),
            // он не разделяет предложение: «оплатить\n150 000 рублей» — одно предложение.
            if (endOfSentence) {
                addSentence(result, text, start, i + (c == '\n' ? 0 : 1));
                start = -1;
            }
        }
        if (start >= 0) {
            addSentence(result, text, start, text.length());
        }
        return result;
    }

    private static void addSentence(List<Sentence> out, String text, int start, int end) {
        int s = start;
        while (s < end && Character.isWhitespace(text.charAt(s))) {
            s++;
        }
        int e = end;
        while (e > s && Character.isWhitespace(text.charAt(e - 1))) {
            e--;
        }
        if (e - s < 3) {
            return;
        }
        String fragment = text.substring(s, e);
        out.add(new Sentence(fragment, s, e));
    }

    private static String summarize(List<Sentence> sentences) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (Sentence sentence : sentences) {
            if (count >= 3 || sb.length() > 600) {
                break;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(sentence.text);
            count++;
        }
        String summary = sb.toString();
        return summary.length() > 900 ? summary.substring(0, 900) : summary;
    }

    private static String detectLanguage(String text) {
        long cyrillic = text.chars()
                .filter(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC)
                .count();
        return cyrillic > text.length() / 10.0 ? "ru" : "en";
    }

    /** Предложение с точными смещениями в исходном тексте (для доказательств). */
    public record Sentence(String text, int start, int end) {
    }

    /** Найденный фрагмент-кандидат в сущность. */
    private record Found(String name, EntityKind kind, int start, int end, double confidence) {
    }

    /** Множество уникальных имён сущностей (для отладки). */
    public static Set<String> names(ExtractionPayload payload) {
        Set<String> names = new LinkedHashSet<>();
        payload.entities().forEach(e -> names.add(e.name()));
        return names;
    }
}
