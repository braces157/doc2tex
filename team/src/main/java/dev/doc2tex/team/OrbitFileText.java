package dev.doc2tex.team;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;

record OrbitFileText(String body, String method) {
    private static final InvoiceExtractor EXTRACTOR = new InvoiceExtractor(false, "", "");

    static OrbitFileText read(String name, byte[] bytes) throws IOException {
        if (name.toLowerCase(Locale.ROOT).endsWith(".docx")) return document(bytes);
        Extraction result = EXTRACTOR.extract(name, bytes);
        return new OrbitFileText(result.text(), result.method());
    }

    private static OrbitFileText document(byte[] bytes) throws IOException {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            int remaining = 16 * 1024 * 1024;
            byte[] buffer = new byte[8192];
            for (int i = 0; i < 512; i++) {
                ZipEntry entry = zip.getNextEntry();
                if (entry == null) break;
                if ("word/document.xml".equals(entry.getName())) {
                    byte[] xml = zip.readNBytes(4194305);
                    if (xml.length > 4194304) throw new IOException("Document XML too large");
                    return paragraphs(xml);
                }
                for (int n; (n = zip.read(buffer)) != -1;) {
                    remaining -= n;
                    if (remaining < 0) throw new IOException("Document archive too large");
                }
            }
        } catch (XMLStreamException | IllegalArgumentException e) {
            throw new IOException("Invalid DOCX", e);
        }
        throw new IOException("Missing document body");
    }

    private static OrbitFileText paragraphs(byte[] xml) throws XMLStreamException, IOException {
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        var reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
        var text = new StringBuilder();
        int depth = 0;
        try {
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.DTD) throw new IOException("DTD is forbidden");
                if (event == XMLStreamConstants.END_ELEMENT) depth--;
                if (event != XMLStreamConstants.START_ELEMENT) continue;
                if (++depth > 128) throw new IOException("Document nesting too deep");
                switch (reader.getLocalName()) {
                    case "p", "br" -> text.append('\n');
                    case "tab" -> text.append('\t');
                    case "t" -> {
                        text.append(reader.getElementText());
                        depth--;
                    }
                }
                if (text.length() > InvoiceExtractor.MAX_CHARS) {
                    int end = InvoiceExtractor.MAX_CHARS;
                    if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
                    return new OrbitFileText(text.substring(0, end), "DOCX+PARTIAL");
                }
            }
        } finally {
            reader.close();
        }
        if (text.toString().isBlank()) throw new IOException("No document text");
        return new OrbitFileText(text.toString().strip(), "DOCX");
    }
}
