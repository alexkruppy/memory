package com.enterprise.memory.ingestion;

import com.enterprise.memory.domain.model.NormalizedContent;
import com.enterprise.memory.domain.model.Segment;
import com.enterprise.memory.domain.model.SourceType;
import com.enterprise.memory.domain.model.TranscriptionResult;
import com.enterprise.memory.domain.port.SpeechToTextPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IngestionServiceTest {

    private final IngestionService service = new IngestionService(new StubStt(), new DocumentTextExtractor());

    @Test
    @DisplayName("Текст нормализуется: id детерминирован, тип TEXT, есть сегмент")
    void ingestText() {
        NormalizedContent content = service.ingestText("t1", "src-1", "Заметка",
                "  ООО «Ромашка» оплатит 150 000 рублей.  ", "ru", Map.of("author", "ivanov"));
        assertThat(content.tenantId()).isEqualTo("t1");
        assertThat(content.sourceType()).isEqualTo(SourceType.TEXT);
        assertThat(content.contentId()).isEqualTo(IngestionService.contentId("t1", "src-1"));
        assertThat(content.text()).isEqualTo("ООО «Ромашка» оплатит 150 000 рублей.");
        assertThat(content.language()).isEqualTo("ru");
        assertThat(content.metadata()).containsEntry("author", "ivanov");
        assertThat(content.segments()).hasSize(1);
        assertThat(content.segments().get(0).locator()).isEqualTo("segment:0");
    }

    @Test
    @DisplayName("Один и тот же источник даёт один и тот же contentId")
    void deterministicBySource() {
        NormalizedContent a = service.ingestText("t1", "src-1", "A", "текст один", null, Map.of());
        NormalizedContent b = service.ingestText("t1", "src-1", "A", "текст один", null, Map.of());
        assertThat(b.contentId()).isEqualTo(a.contentId());
        NormalizedContent other = service.ingestText("t2", "src-1", "A", "текст один", null, Map.of());
        assertThat(other.contentId()).isNotEqualTo(a.contentId());
    }

    @Test
    @DisplayName("Аудио распознаётся через STT-порт; сегменты и таймкоды сохраняются")
    void ingestAudio() {
        byte[] fakeAudio = "not really audio".getBytes();
        NormalizedContent content = service.ingestAudio("t1", "src-1", "meeting.m4a", "audio/mp4",
                fakeAudio, "ru", Map.of("transcript", "Итого договор на 150 000 рублей."));
        assertThat(content.sourceType()).isEqualTo(SourceType.AUDIO);
        assertThat(content.text()).isEqualTo("Итого договор на 150 000 рублей.");
        assertThat(content.metadata()).containsEntry("sttProvider", "stub-stt");
        assertThat(content.segments()).hasSize(1);
        assertThat(content.segments().get(0).start()).isEqualTo(Duration.ofSeconds(0));
    }

    @Test
    @DisplayName("Байты: аудио по content-type и расширению, текст по MIME, всё прочее — документ")
    void detectType() {
        assertThat(service.detectType("record.wav", "audio/wav")).isEqualTo(SourceType.AUDIO);
        assertThat(service.detectType("golos.mp3", null)).isEqualTo(SourceType.AUDIO);
        assertThat(service.detectType("note.txt", "text/plain")).isEqualTo(SourceType.TEXT);
        assertThat(service.detectType("data.json", "application/json")).isEqualTo(SourceType.TEXT);
        assertThat(service.detectType("contract.pdf", "application/pdf")).isEqualTo(SourceType.DOCUMENT);
        assertThat(service.detectType("contract.docx", null)).isEqualTo(SourceType.DOCUMENT);
    }

    @Test
    @DisplayName("Документ (PDF) извлекает текст и метаданные через Tika")
    void ingestDocument() {
        byte[] pdf = minimalPdf("Supply Agreement");
        NormalizedContent content = service.ingestDocument("t1", "src-1", "contract.pdf", pdf,
                "Договор поставки", Map.of("department", "legal"));
        assertThat(content.sourceType()).isEqualTo(SourceType.DOCUMENT);
        assertThat(content.text()).contains("Supply Agreement");
        assertThat(content.metadata()).containsEntry("department", "legal");
        assertThat(content.title()).isEqualTo("Договор поставки");
    }

    @Test
    @DisplayName("Пустой файл документа вызывает IngestionException")
    void emptyDocumentRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.ingestDocument("t1", "src-1", "empty.pdf", new byte[0], "x", Map.of()))
                .isInstanceOf(com.enterprise.memory.domain.error.IngestionException.class);
    }

    /** STT-стаб для тестов: расшифровка идём из опции, как у фикстуры AI-слоя. */
    private static final class StubStt implements SpeechToTextPort {
        @Override
        public String providerId() {
            return "stub-stt";
        }

        @Override
        public TranscriptionResult transcribe(TranscriptionRequest request) {
            String text = request.options().getOrDefault("transcript", "stub transcript");
            return new TranscriptionResult(text, request.languageHint() == null ? "ru" : request.languageHint(),
                    0.99, providerId(), Duration.ofSeconds(12),
                    List.of(Segment.audio(0, text, Duration.ZERO, Duration.ofSeconds(12), "speaker-1")),
                    Map.of("origin", "test"));
        }
    }

    private static byte[] minimalPdf(String text) {
        String stream = "BT /F1 12 Tf 72 720 Td (" + text + ") Tj ET\n";
        int length = stream.getBytes(java.nio.charset.StandardCharsets.US_ASCII).length;
        return ("""
                %%PDF-1.4
                1 0 obj
                << /Type /Catalog /Pages 2 0 R >>
                endobj
                2 0 obj
                << /Type /Pages /Kids [3 0 R] /Count 1 >>
                endobj
                3 0 obj
                << /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>
                endobj
                4 0 obj
                << /Length %d >>
                stream
                %s
                endstream
                endobj
                5 0 obj
                << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>
                endobj
                trailer
                << /Root 1 0 R >>
                %%EOF
                """.formatted(length, stream)).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }
}