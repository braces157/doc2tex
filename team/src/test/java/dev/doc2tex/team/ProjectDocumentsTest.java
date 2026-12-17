package dev.doc2tex.team;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class ProjectDocumentsTest {
    @Test
    void docxRoundTripsUnicodeAndMarkupAsPlainText() throws Exception {
        String text = "Travel & venue <w:t>\n\tเชียงใหม่ 🗺️";
        var file = OrbitFileText.read("plan.docx", ProjectDocuments.word(text));
        assertEquals(text, file.body());
    }

    @Test
    void extractsInOrderAndRotatesRelativeToOriginal() throws Exception {
        var out = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            for (int i = 1; i <= 3; i++) {
                var page = new PDPage();
                pdf.addPage(page);
                page.setRotation(i == 3 ? 270 : 0);
                try (var stream = new PDPageContentStream(pdf, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
                    stream.newLineAtOffset(100, 100);
                    stream.showText("Section" + i);
                    stream.endText();
                }
            }
            pdf.save(out);
        }
        var original = out.toByteArray();
        try (var copy = Loader.loadPDF(ProjectDocuments.pages(original, "3,1", 90))) {
            assertEquals(2, copy.getNumberOfPages());
            assertEquals(0, copy.getPage(0).getRotation());
            assertEquals(90, copy.getPage(1).getRotation());
            var text = new PDFTextStripper().getText(copy).replaceAll("\\s+", "");
            assertEquals("Section3Section1", text);
        }
        for (String invalid : new String[]{"0", "1,1", "1,", "4", "-1"}) {
            assertThrows(IllegalArgumentException.class, () -> ProjectDocuments.pages(original, invalid, 0));
        }
        assertThrows(IllegalArgumentException.class, () -> ProjectDocuments.pages(original, "", 45));
    }
}
