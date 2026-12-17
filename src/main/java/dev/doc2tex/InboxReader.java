package dev.doc2tex;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
class InboxReader {
    record Document(String filename, String title, byte[] bytes, String sha256, String text) {}

    private final PdfStudioService pdf;
    private final DocxValidator validator;

    InboxReader(PdfStudioService pdf, DocxValidator validator) {
        this.pdf = pdf;
        this.validator = validator;
    }

    Document read(MultipartFile file) throws IOException {
        if (file.isEmpty()) throw bad("Choose a non-empty document.");
        if (file.getSize() > PdfStudioService.MAX_FILE_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Choose a document up to 20 MB.");
        }
        String raw = file.getOriginalFilename();
        int dot = raw == null ? -1 : raw.lastIndexOf('.');
        String extension = dot < 0 ? "" : raw.substring(dot).toLowerCase(Locale.ROOT);
        if (!Set.of(".pdf", ".docx", ".txt", ".md").contains(extension)) {
            throw bad("Choose a PDF, DOCX, UTF-8 text or Markdown file.");
        }
        String name = PdfStudioService.sanitizeDownloadName(raw, "document", extension)
                .replaceAll("[\\p{Cf}\\p{Cc}]", "_");
        String title = PdfStudioService.stripExtension(name).strip();
        byte[] bytes = file.getBytes();
        String text = switch (extension) {
            case ".pdf" -> pdfText(file);
            case ".docx" -> wordText(bytes);
            default -> plainText(bytes);
        };
        if (text.length() > PdfStudioService.MAX_TEXT_CHARS) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Document text exceeds 2 million characters.");
        }
        return new Document(name, title, bytes, SourceVersionStore.digest(bytes), text.strip());
    }

    private String pdfText(MultipartFile file) throws IOException {
        var extracted = pdf.extractText(file, "");
        if (extracted.truncated()) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Choose a PDF up to 500 pages and 2 million characters.");
        }
        return extracted.pages().stream().map(PdfStudioModels.PageText::text).collect(Collectors.joining("\n"));
    }

    private String wordText(byte[] bytes) throws IOException {
        var path = Files.createTempFile("doc2tex-inbox-", ".docx");
        try {
            Files.write(path, bytes);
            validator.validate(path);
            try {
                return WordLayout.read(path).paragraphs().stream().map(WordLayout.Paragraph::text)
                        .collect(Collectors.joining("\n"));
            } catch (IOException invalid) {
                throw bad("This Word document could not be read safely.");
            }
        } finally {
            Files.deleteIfExists(path);
        }
    }

    private static String plainText(byte[] bytes) {
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.indexOf('\0') >= 0) throw bad("Choose a UTF-8 text document without binary data.");
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        } catch (CharacterCodingException invalid) {
            throw bad("Save the document as UTF-8 text and try again.");
        }
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
