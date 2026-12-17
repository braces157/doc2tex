package dev.doc2tex.team;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class InvoiceReaderTest {
    private final InvoiceExtractor extractor = new InvoiceExtractor(false, "", "");

    @Test
    void readsDigitalPdfAndPreservesTextWhenScannedPageIsTooLarge() throws IOException {
        try (var pdf = new PDDocument()) {
            addText(pdf);
            pdf.addPage(new PDPage(new PDRectangle(5000, 5000)));
            Extraction result = extract(pdf);
            assertThat(result.method()).isEqualTo("TEXT+PARTIAL");
            assertThat(result.vendor()).isEqualTo("Northwind Supplies");
            assertThat(result.evidence()).containsEntry("vendor", "Vendor: Northwind Supplies");
        }
    }

    @Test
    void rejectsTooManyPagesAndOversizedRenders() throws IOException {
        try (var pdf = new PDDocument()) {
            pdf.addPage(new PDPage(new PDRectangle(5000, 5000)));
            assertThatThrownBy(() -> extract(pdf)).isInstanceOf(IOException.class).hasMessageContaining("size limits");
            for (int i = 0; i < 12; i++) {
                addText(pdf);
            }
            assertThatThrownBy(() -> extract(pdf)).isInstanceOf(IOException.class).hasMessageContaining("12 pages");
        }
    }

    @Test
    void checksEmbeddedImageDimensionsEvenOnSmallPdfPages() throws IOException {
        try (var pdf = new PDDocument()) {
            var page = new PDPage(new PDRectangle(432, 108));
            pdf.addPage(page);
            var image = LosslessFactory.createFromImage(pdf, new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY));
            image.setWidth(5000);
            image.setHeight(5000);
            try (var stream = new PDPageContentStream(pdf, page)) {
                stream.drawImage(image, 0, 0, 432, 108);
            }
            assertThatThrownBy(() -> extract(pdf)).isInstanceOf(IOException.class).hasMessageContaining("size limits");
        }
    }

    @Test
    void refusesOversizedImageFromHeaderBeforeDecoding() throws IOException {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY), "png", bytes);
        byte[] png = bytes.toByteArray();
        png[18] = 16;
        png[22] = 16;
        assertThatThrownBy(() -> extractor.extract("scan.png", png)).isInstanceOf(IOException.class)
                .hasMessageContaining("size limits");
    }

    @Test
    void readsImageAndScannedAndMixedPdfsWithTesseract() throws Exception {
        assumeTrue(tesseractAvailable(), "Tesseract CLI is required for real OCR");
        var image = new BufferedImage(1200, 300, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 1200, 300);
            graphics.setColor(Color.BLACK);
            graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 64));
            graphics.drawString("Total: USD 1250.00", 60, 145);
        } finally {
            graphics.dispose();
        }
        for (String format : new String[]{"png", "jpeg"}) {
            var output = new ByteArrayOutputStream();
            ImageIO.write(image, format, output);
            checkTotal(extractor.extract("scan." + format, output.toByteArray()), "OCR");
        }
        try (var pdf = new PDDocument()) {
            var page = new PDPage(new PDRectangle(432, 108));
            pdf.addPage(page);
            try (var stream = new PDPageContentStream(pdf, page)) {
                stream.drawImage(LosslessFactory.createFromImage(pdf, image), 0, 0, 432, 108);
            }
            checkTotal(extract(pdf), "OCR");
            addText(pdf);
            Extraction mixed = extract(pdf);
            checkTotal(mixed, "TEXT+OCR");
            assertThat(mixed.vendor()).isEqualTo("Northwind Supplies");
        }
    }

    private static boolean tesseractAvailable() throws InterruptedException {
        try {
            Process process = new ProcessBuilder("tesseract", "--version").start();
            try {
                return process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0;
            } finally {
                process.destroyForcibly();
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static void checkTotal(Extraction result, String method) {
        assertThat(result.method()).isEqualTo(method);
        assertThat(result.amount()).as(result.text()).isEqualByComparingTo("1250.00");
        assertThat(result.currency()).isEqualTo("USD");
        assertThat(result.text()).contains(result.evidence().get("amount"));
    }

    private static void addText(PDDocument pdf) throws IOException {
        var page = new PDPage();
        pdf.addPage(page);
        try (var stream = new PDPageContentStream(pdf, page)) {
            stream.beginText();
            stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 14);
            stream.newLineAtOffset(30, 720);
            stream.showText("Vendor: Northwind Supplies");
            stream.endText();
        }
    }

    private Extraction extract(PDDocument pdf) throws IOException {
        var output = new ByteArrayOutputStream();
        pdf.save(output);
        return extractor.extract("invoice.pdf", output.toByteArray());
    }
}
