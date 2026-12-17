package dev.doc2tex.team;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class InvoiceReader {
    private static final int DPI = 200;
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
    private boolean digital;
    private boolean scanned;
    private boolean partial;

    boolean partial() { return partial; }

    String method() {
        return scanned ? (digital ? "TEXT+OCR" : "OCR") : "TEXT";
    }

    String image(byte[] bytes) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("Unreadable invoice image");
            }
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!"png".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format)) {
                    throw new IOException("Expected PNG or JPEG");
                }
                reader.setInput(input, true, true);
                checkDimensions(reader.getWidth(0), reader.getHeight(0));
                return ocr(reader.read(0));
            } finally {
                reader.dispose();
            }
        }
    }

    String pdf(byte[] bytes) throws IOException {
        try (var pdf = Loader.loadPDF(bytes)) {
            if (pdf.getNumberOfPages() > 12) {
                throw new IOException("Invoice exceeds 12 pages");
            }
            var stripper = new PDFTextStripper();
            var renderer = new PDFRenderer(pdf) {
                @Override
                protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
                    return new BoundedPageDrawer(parameters);
                }
            };
            renderer.setSubsamplingAllowed(true);
            var text = new StringBuilder();
            IOException failure = null;
            for (int i = 0; i < pdf.getNumberOfPages() && text.length() <= InvoiceExtractor.MAX_CHARS; i++) {
                stripper.setStartPage(i + 1);
                stripper.setEndPage(i + 1);
                try {
                    String page = stripper.getText(pdf);
                    if (page.isBlank()) {
                        var box = pdf.getPage(i).getCropBox();
                        checkDimensions(Math.ceil(box.getWidth() * DPI / 72.0), Math.ceil(box.getHeight() * DPI / 72.0));
                        page = ocr(renderer.renderImageWithDPI(i, DPI, ImageType.GRAY));
                    } else {
                        digital = true;
                    }
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(page, 0, Math.min(page.length(), InvoiceExtractor.MAX_CHARS + 1 - text.length()));
                } catch (IOException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw e;
                    }
                    failure = e;
                    partial = true;
                }
            }
            if (!digital && !scanned && failure != null) {
                throw failure;
            }
            return text.toString();
        }
    }

    private static final class BoundedPageDrawer extends PageDrawer {
        BoundedPageDrawer(PageDrawerParameters parameters) throws IOException {
            super(parameters);
        }

        @Override
        public void drawImage(PDImage image) throws IOException {
            checkDimensions(image.getWidth(), image.getHeight());
            super.drawImage(image);
        }

        @Override
        protected void operatorException(Operator operator, List<COSBase> operands, IOException failure) throws IOException {
            // PDFBox normally skips failed image draws, which can leave a misleading partial scan.
            throw failure;
        }
    }

    private static void checkDimensions(double width, double height) throws IOException {
        if (!(width >= 1 && height >= 1 && width <= 16_384 && height <= 16_384 && width * height <= 16_000_000)) {
            throw new IOException("Invoice image exceeds size limits");
        }
    }

    private String ocr(BufferedImage image) throws IOException {
        Path input = Files.createTempFile("invoice-", ".png");
        try {
            ImageIO.write(image, "png", input.toFile());
            Path output = Files.createTempFile("invoice-", ".txt");
            try {
                runTesseract(input, output);
                try (InputStream stream = Files.newInputStream(output)) {
                    String text = new String(stream.readNBytes(4 * InvoiceExtractor.MAX_CHARS + 4), StandardCharsets.UTF_8);
                    scanned |= !text.isBlank();
                    return text;
                }
            } finally {
                Files.deleteIfExists(output);
            }
        } finally {
            Files.deleteIfExists(input);
        }
    }

    private void runTesseract(Path input, Path output) throws IOException {
        long timeout = Math.min(TimeUnit.SECONDS.toNanos(20), deadline - System.nanoTime());
        if (timeout <= 0) {
            throw new IOException("Invoice OCR timed out");
        }
        Process process = new ProcessBuilder("tesseract", input.toString(), "stdout", "--psm", "6")
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start();
        try {
            if (!process.waitFor(timeout, TimeUnit.NANOSECONDS)) {
                throw new IOException("Invoice OCR timed out");
            }
            if (process.exitValue() != 0) {
                throw new IOException("Tesseract failed to read invoice");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Invoice OCR interrupted", e);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().onExit().join();
            }
        }
    }
}
