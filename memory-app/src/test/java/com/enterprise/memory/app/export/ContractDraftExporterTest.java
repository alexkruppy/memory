package com.enterprise.memory.app.export;

import com.enterprise.memory.app.export.ContractDraftExporter.Format;
import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.error.MemoryException;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Экспорт черновика договора в DOCX/PDF/Markdown/текст: корректность форматов и приложения с источниками. */
class ContractDraftExporterTest {

    private final ContractDraftExporter exporter = new ContractDraftExporter();

    private static ContractDraft draft() {
        return new ContractDraft(
                "Договор поставки № 45",
                "поставка",
                List.of("ООО «Вектор»", "ООО «Ромашка»"),
                List.of(new ContractDraft.ContractSection(
                        "Цена и порядок расчётов",
                        "ООО «Вектор» оплачивает 150 000 рублей.",
                        List.of(new ContractDraft.Citation("f1", "src-45", "стр. 2", "стоимость 150 000 рублей")),
                        List.of("f1"))),
                List.of(new ContractDraft.SourceReference("src-45", "c-1", "DOCUMENT", "Договор поставки.pdf")),
                "DRAFT",
                "gigachat:GigaChat-2",
                Instant.parse("2026-01-02T03:04:05Z"),
                List.of("Раздел «Сроки» не сформирован: недостаточно фактов"));
    }

    @Test
    @DisplayName("Markdown содержит заголовок, разделы и приложение с цитатами")
    void markdownContainsEverything() {
        String md = new String(exporter.export(draft(), Format.MD), StandardCharsets.UTF_8);

        assertThat(md).contains("# Договор поставки № 45");
        assertThat(md).contains("## Цена и порядок расчётов");
        assertThat(md).contains("150 000");
        assertThat(md).contains("## " + "Приложение. Источники и цитаты");
        assertThat(md).contains("src-45");
        assertThat(md).contains("Договор поставки.pdf");
        assertThat(md).contains("Предупреждения");
    }

    @Test
    @DisplayName("Текст содержит разделы и приложение без markdown-разметки")
    void plainTextContainsEverything() {
        String txt = new String(exporter.export(draft(), Format.TXT), StandardCharsets.UTF_8);

        assertThat(txt).contains("Договор поставки № 45");
        assertThat(txt).contains("Цена и порядок расчётов".toUpperCase());
        assertThat(txt).contains("150 000");
        assertThat(txt).contains("Приложение. Источники и цитаты".toUpperCase());
        assertThat(txt).doesNotContain("# ");
    }

    @Test
    @DisplayName("DOCX — валидный zip-документ с кириллицей в тексте")
    void docxIsValidDocument() throws Exception {
        byte[] bytes = exporter.export(draft(), Format.DOCX);

        assertThat(bytes).isNotEmpty();
        assertThat(bytes[0]).isEqualTo((byte) 'P');
        assertThat(bytes[1]).isEqualTo((byte) 'K');
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            String text = doc.getParagraphs().stream()
                    .map(p -> p.getText() == null ? "" : p.getText())
                    .reduce("", (a, b) -> a + "\n" + b);
            assertThat(text).contains("Договор поставки № 45");
            assertThat(text).contains("Цена и порядок расчётов");
            assertThat(text).contains("150 000");
            assertThat(text).contains("Приложение. Источники и цитаты");
        }
    }

    @Test
    @DisplayName("PDF начинается с заголовка формата и непустой")
    void pdfHasValidHeader() {
        byte[] bytes = exporter.export(draft(), Format.PDF);

        assertThat(bytes.length).isGreaterThan(1000);
        assertThat(new String(bytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
    }

    @Test
    @DisplayName("Кириллица в PDF извлекается обратно как текст")
    void pdfTextIsExtractable() throws Exception {
        byte[] bytes = exporter.export(draft(), Format.PDF);

        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertThat(text).contains("Договор поставки");
            assertThat(text).contains("150 000");
            assertThat(text).contains("Приложение. Источники и цитаты");
        }
    }

    @Test
    @DisplayName("Неизвестный формат отклоняется")
    void unknownFormatRejected() {
        assertThatThrownBy(() -> Format.from("xls")).isInstanceOf(MemoryException.class);
        assertThat(Format.from("WORD")).isEqualTo(Format.DOCX);
        assertThat(Format.from(null)).isEqualTo(Format.DOCX);
    }

    @Test
    @DisplayName("Имя файла очищается от недопустимых символов")
    void safeFileNameSanitized() {
        assertThat(ContractDraftExporter.safeFileName(draft())).isEqualTo("Договор поставки № 45");
        ContractDraft weird = new ContractDraft("Поставка / 2026 * черновик",
                "поставка", List.of(), List.of(), List.of(), "DRAFT", null, Instant.now(), List.of());
        assertThat(ContractDraftExporter.safeFileName(weird)).isEqualTo("Поставка 2026 черновик");
    }
}
