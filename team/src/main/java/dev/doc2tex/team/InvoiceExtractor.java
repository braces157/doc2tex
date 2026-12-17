package dev.doc2tex.team;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Component
public class InvoiceExtractor {
    static final int MAX_CHARS = 100_000;
    private final InvoiceOllama ollama;

    public InvoiceExtractor(@Value("${team.ollama.enabled:false}") boolean enabled,
                            @Value("${team.ollama.base-url:http://127.0.0.1:11434}") String baseUrl,
                            @Value("${team.ollama.model:qwen2.5:3b}") String model) {
        ollama = enabled ? new InvoiceOllama(baseUrl, model) : null;
    }

    public Extraction extract(String filename, byte[] bytes) throws IOException {
        var reader = new InvoiceReader();
        String source = switch (filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT)) {
            case "txt", "md" -> {
                String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                if (text.indexOf('\0') >= 0) {
                    throw new IOException("Invalid text document");
                }
                yield text.startsWith("\uFEFF") ? text.substring(1) : text;
            }
            case "pdf" -> reader.pdf(bytes);
            case "png", "jpg", "jpeg" -> reader.image(bytes);
            default -> throw new IOException("Unsupported invoice format");
        };
        int end = Math.min(source.length(), MAX_CHARS);
        if (end > 0 && Character.isHighSurrogate(source.charAt(end - 1))) {
            end--;
        }
        String text = source.substring(0, end).replace('\0', ' ');
        if (text.isBlank()) {
            throw new IOException("No readable invoice text");
        }
        String complete = end == source.length() ? text : text.substring(0, text.lastIndexOf('\n') + 1);
        InvoiceFields fields = new InvoiceFields();
        complete.lines().forEach(fields::read);
        boolean enriched = ollama != null && ollama.enrich(complete, fields);
        String method = reader.method() + (enriched ? "+AI" : "");
        return fields.result(text, method + (reader.partial() || end < source.length() ? "+PARTIAL" : ""));
    }
}
