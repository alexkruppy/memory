package com.enterprise.memory.app.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.springframework.stereotype.Component;

import com.enterprise.memory.domain.dto.ContractDraft;
import com.enterprise.memory.domain.error.MemoryException;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfWriter;

/**
 * Экспорт черновика договора в файл: DOCX (Word), PDF, Markdown или простой текст.
 * Ссылки на источники и цитаты выводятся отдельным приложением в конце документа.
 * Кириллица в PDF обеспечивается встроенным шрифтом DejaVu Sans.
 */
@Component
public class ContractDraftExporter {

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());
    private static final String APPENDIX_TITLE = "Приложение. Источники и цитаты";
    private static final String FONT_REGULAR = "/fonts/DejaVuSans.ttf";
    private static final String FONT_BOLD = "/fonts/DejaVuSans-Bold.ttf";

    private volatile BaseFont regularFont;
    private volatile BaseFont boldFont;

    /** Поддерживаемые форматы экспорта. */
    public enum Format {
        DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        PDF("pdf", "application/pdf"),
        MD("md", "text/markdown;charset=UTF-8"),
        TXT("txt", "text/plain;charset=UTF-8");

        private final String extension;
        private final String mediaType;

        Format(String extension, String mediaType) {
            this.extension = extension;
            this.mediaType = mediaType;
        }

        public String extension() {
            return extension;
        }

        public String mediaType() {
            return mediaType;
        }

        public static Format from(String raw) {
            if (raw == null || raw.isBlank()) {
                return DOCX;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "docx", "word" -> DOCX;
                case "pdf" -> PDF;
                case "md", "markdown" -> MD;
                case "txt", "text" -> TXT;
                default -> throw new MemoryException("UNSUPPORTED_EXPORT_FORMAT",
                        "Неизвестный формат экспорта: " + raw + " (доступны: docx, pdf, md, txt)");
            };
        }
    }

    public byte[] export(ContractDraft draft, Format format) {
        if (draft == null) {
            throw new MemoryException("EMPTY_DRAFT", "Нечего экспортировать: черновик пуст");
        }
        return switch (format) {
            case DOCX -> docx(draft);
            case PDF -> pdf(draft);
            case MD -> markdown(draft).getBytes(StandardCharsets.UTF_8);
            case TXT -> plainText(draft).getBytes(StandardCharsets.UTF_8);
        };
    }

    /** Безопасное имя файла из заголовка черновика. */
    public static String safeFileName(ContractDraft draft) {
        String base = draft == null || draft.title() == null || draft.title().isBlank()
                ? "contract-draft" : draft.title();
        String cleaned = base.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.length() > 80) {
            cleaned = cleaned.substring(0, 80).trim();
        }
        return cleaned.isBlank() ? "contract-draft" : cleaned;
    }

    // ---------- Общие фрагменты ----------

    private static List<String> metaLines(ContractDraft d) {
        List<String> meta = new ArrayList<>();
        if (notBlank(d.contractType())) {
            meta.add("Тип договора: " + d.contractType());
        }
        meta.add("Статус: " + nz(d.status()));
        if (notBlank(d.model())) {
            meta.add("Модель: " + d.model());
        }
        meta.add("Сформирован: " + DATE.format(d.generatedAt()));
        return meta;
    }

    private static List<ContractDraft.ContractSection> sectionsWithCitations(ContractDraft d) {
        return d.sections().stream().filter(s -> !s.citations().isEmpty()).toList();
    }

    private static String citationLabel(ContractDraft.Citation c) {
        StringBuilder sb = new StringBuilder(c.sourceId() == null ? "—" : c.sourceId());
        if (notBlank(c.locator())) {
            sb.append(" · ").append(c.locator().trim());
        }
        if (notBlank(c.quote())) {
            sb.append(": «").append(c.quote().trim()).append('»');
        }
        return sb.toString();
    }

    private static String sourceLabel(ContractDraft.SourceReference s) {
        String title = notBlank(s.title()) ? s.title().trim() : (s.sourceId() == null ? "—" : s.sourceId());
        StringBuilder sb = new StringBuilder(title);
        if (notBlank(s.sourceId()) && !s.sourceId().equals(title)) {
            sb.append(" [").append(s.sourceId()).append(']');
        }
        if (notBlank(s.type())) {
            sb.append(" (").append(s.type()).append(')');
        }
        return sb.toString();
    }

    // ---------- Markdown ----------

    private String markdown(ContractDraft d) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(nz(d.title())).append("\n\n");
        for (String line : metaLines(d)) {
            sb.append(line).append("  \n");
        }
        sb.append('\n');
        if (!d.parties().isEmpty()) {
            sb.append("## Стороны\n\n");
            for (String party : d.parties()) {
                sb.append("- ").append(party).append('\n');
            }
            sb.append('\n');
        }
        for (ContractDraft.ContractSection s : d.sections()) {
            sb.append("## ").append(nz(s.heading())).append("\n\n");
            sb.append(nz(s.body())).append("\n\n");
        }
        appendMarkdownAppendix(sb, d);
        appendMarkdownWarnings(sb, d);
        return sb.toString().stripTrailing() + "\n";
    }

    private void appendMarkdownAppendix(StringBuilder sb, ContractDraft d) {
        List<ContractDraft.ContractSection> withCitations = sectionsWithCitations(d);
        if (withCitations.isEmpty() && d.sources().isEmpty()) {
            return;
        }
        sb.append("## ").append(APPENDIX_TITLE).append("\n\n");
        for (ContractDraft.ContractSection s : withCitations) {
            sb.append("### ").append(nz(s.heading())).append("\n\n");
            for (ContractDraft.Citation c : s.citations()) {
                sb.append("- ").append(citationLabel(c)).append('\n');
            }
            sb.append('\n');
        }
        if (!d.sources().isEmpty()) {
            sb.append("### Использованные источники\n\n");
            for (ContractDraft.SourceReference src : d.sources()) {
                sb.append("- ").append(sourceLabel(src)).append('\n');
            }
            sb.append('\n');
        }
    }

    private void appendMarkdownWarnings(StringBuilder sb, ContractDraft d) {
        if (d.warnings().isEmpty()) {
            return;
        }
        sb.append("## Предупреждения\n\n");
        for (String w : d.warnings()) {
            sb.append("- ").append(w).append('\n');
        }
    }

    // ---------- Простой текст ----------

    private String plainText(ContractDraft d) {
        StringBuilder sb = new StringBuilder();
        sb.append(nz(d.title())).append('\n');
        String meta = String.join(" · ", metaLines(d));
        sb.append(meta).append('\n');
        sb.append("=".repeat(Math.max(10, Math.min(80, nz(d.title()).length())))).append("\n\n");
        if (!d.parties().isEmpty()) {
            sb.append("Стороны:\n");
            for (String party : d.parties()) {
                sb.append("  - ").append(party).append('\n');
            }
            sb.append('\n');
        }
        for (ContractDraft.ContractSection s : d.sections()) {
            sb.append(nz(s.heading()).toUpperCase(Locale.ROOT)).append('\n');
            sb.append(nz(s.body())).append("\n\n");
        }
        List<ContractDraft.ContractSection> withCitations = sectionsWithCitations(d);
        if (!withCitations.isEmpty() || !d.sources().isEmpty()) {
            sb.append(APPENDIX_TITLE.toUpperCase(Locale.ROOT)).append('\n');
            for (ContractDraft.ContractSection s : withCitations) {
                sb.append("  ").append(nz(s.heading())).append(":\n");
                for (ContractDraft.Citation c : s.citations()) {
                    sb.append("    - ").append(citationLabel(c)).append('\n');
                }
            }
            if (!d.sources().isEmpty()) {
                sb.append("  Использованные источники:\n");
                for (ContractDraft.SourceReference src : d.sources()) {
                    sb.append("    - ").append(sourceLabel(src)).append('\n');
                }
            }
            sb.append('\n');
        }
        if (!d.warnings().isEmpty()) {
            sb.append("ПРЕДУПРЕЖДЕНИЯ\n");
            for (String w : d.warnings()) {
                sb.append("  - ").append(w).append('\n');
            }
        }
        return sb.toString().stripTrailing() + "\n";
    }

    // ---------- DOCX ----------

    private byte[] docx(ContractDraft d) {
        try (XWPFDocument doc = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph title = doc.createParagraph();
            title.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun titleRun = title.createRun();
            titleRun.setBold(true);
            titleRun.setFontSize(20);
            titleRun.setText(nz(d.title()));

            XWPFParagraph meta = doc.createParagraph();
            meta.setAlignment(ParagraphAlignment.CENTER);
            XWPFRun metaRun = meta.createRun();
            metaRun.setFontSize(9);
            metaRun.setColor("666666");
            metaRun.setText(String.join(" · ", metaLines(d)));

            if (!d.parties().isEmpty()) {
                docxHeading(doc, "Стороны", 1);
                for (String party : d.parties()) {
                    docxParagraph(doc, party);
                }
            }
            for (ContractDraft.ContractSection s : d.sections()) {
                docxHeading(doc, nz(s.heading()), 1);
                for (String line : nz(s.body()).split("\n")) {
                    if (!line.isBlank()) {
                        docxParagraph(doc, line.strip());
                    }
                }
            }
            docxAppendix(doc, d);
            if (!d.warnings().isEmpty()) {
                docxHeading(doc, "Предупреждения", 1);
                for (String w : d.warnings()) {
                    docxParagraph(doc, w);
                }
            }
            doc.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void docxAppendix(XWPFDocument doc, ContractDraft d) {
        List<ContractDraft.ContractSection> withCitations = sectionsWithCitations(d);
        if (withCitations.isEmpty() && d.sources().isEmpty()) {
            return;
        }
        docxHeading(doc, APPENDIX_TITLE, 1);
        for (ContractDraft.ContractSection s : withCitations) {
            docxHeading(doc, nz(s.heading()), 2);
            for (ContractDraft.Citation c : s.citations()) {
                docxParagraph(doc, citationLabel(c));
            }
        }
        if (!d.sources().isEmpty()) {
            docxHeading(doc, "Использованные источники", 2);
            for (ContractDraft.SourceReference src : d.sources()) {
                docxParagraph(doc, sourceLabel(src));
            }
        }
    }

    private void docxHeading(XWPFDocument doc, String text, int level) {
        XWPFParagraph p = doc.createParagraph();
        XWPFRun run = p.createRun();
        run.setBold(true);
        run.setFontSize(level == 1 ? 14 : 12);
        run.setText(text);
    }

    private void docxParagraph(XWPFDocument doc, String text) {
        XWPFParagraph p = doc.createParagraph();
        XWPFRun run = p.createRun();
        run.setFontSize(11);
        run.setText(text);
    }

    // ---------- PDF ----------

    private byte[] pdf(ContractDraft d) {
        Document document = new Document(PageSize.A4, 56, 56, 56, 56);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfWriter.getInstance(document, out);
            document.open();

            Font titleFont = new Font(bold(), 18);
            Font metaFont = new Font(regular(), 9, Font.NORMAL, new java.awt.Color(110, 110, 110));
            Font h1 = new Font(bold(), 13);
            Font h2 = new Font(bold(), 11);
            Font bodyFont = new Font(regular(), 10.5f);

            Paragraph title = new Paragraph(nz(d.title()), titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            document.add(title);

            Paragraph meta = new Paragraph(String.join(" · ", metaLines(d)), metaFont);
            meta.setAlignment(Element.ALIGN_CENTER);
            meta.setSpacingAfter(12);
            document.add(meta);

            if (!d.parties().isEmpty()) {
                document.add(new Paragraph("Стороны", h1));
                for (String party : d.parties()) {
                    document.add(new Paragraph("• " + party, bodyFont));
                }
            }
            for (ContractDraft.ContractSection s : d.sections()) {
                document.add(new Paragraph(nz(s.heading()), h1));
                document.add(new Paragraph(nz(s.body()), bodyFont));
            }
            List<ContractDraft.ContractSection> withCitations = sectionsWithCitations(d);
            if (!withCitations.isEmpty() || !d.sources().isEmpty()) {
                document.add(new Paragraph(APPENDIX_TITLE, h1));
                for (ContractDraft.ContractSection s : withCitations) {
                    document.add(new Paragraph(nz(s.heading()), h2));
                    for (ContractDraft.Citation c : s.citations()) {
                        document.add(new Paragraph(citationLabel(c), bodyFont));
                    }
                }
                if (!d.sources().isEmpty()) {
                    document.add(new Paragraph("Использованные источники", h2));
                    for (ContractDraft.SourceReference src : d.sources()) {
                        document.add(new Paragraph(sourceLabel(src), bodyFont));
                    }
                }
            }
            if (!d.warnings().isEmpty()) {
                document.add(new Paragraph("Предупреждения", h1));
                for (String w : d.warnings()) {
                    document.add(new Paragraph(w, bodyFont));
                }
            }
            document.close();
            return out.toByteArray();
        } catch (DocumentException e) {
            throw new MemoryException("EXPORT_PDF_FAILED", "Не удалось сформировать PDF: " + e.getMessage());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private BaseFont regular() {
        BaseFont font = regularFont;
        if (font == null) {
            font = loadFont(FONT_REGULAR);
            regularFont = font;
        }
        return font;
    }

    private BaseFont bold() {
        BaseFont font = boldFont;
        if (font == null) {
            font = loadFont(FONT_BOLD);
            boldFont = font;
        }
        return font;
    }

    private static BaseFont loadFont(String resource) {
        try {
            byte[] bytes = readResource(resource);
            return BaseFont.createFont(resource, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, bytes, null);
        } catch (DocumentException | IOException e) {
            throw new MemoryException("EXPORT_FONT_FAILED", "Не удалось загрузить шрифт " + resource + ": " + e.getMessage());
        }
    }

    private static byte[] readResource(String path) throws IOException {
        try (InputStream in = ContractDraftExporter.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Ресурс не найден: " + path);
            }
            return in.readAllBytes();
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
