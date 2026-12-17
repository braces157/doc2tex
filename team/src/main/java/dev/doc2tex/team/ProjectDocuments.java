package dev.doc2tex.team;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;

final class ProjectDocuments {
    static byte[] pages(byte[] bytes, String selection, int rotation) throws IOException {
        if (rotation < 0 || rotation >= 360 || rotation % 90 != 0 ||
                (!selection.isEmpty() && !selection.matches("[1-9][0-9]?(,[1-9][0-9]?){0,11}"))) {
            throw new IllegalArgumentException("Invalid pages or rotation");
        }
        try (var original = Loader.loadPDF(bytes); var copy = new PDDocument()) {
            int count = original.getNumberOfPages();
            if (count < 1 || count > 12) throw new IOException("Unsupported page count");
            var numbers = new LinkedHashSet<Integer>();
            if (selection.isEmpty()) {
                for (int page = 1; page <= count; page++) numbers.add(page);
            } else {
                for (String part : selection.split(",")) {
                    int page = Integer.parseInt(part);
                    if (page > count || !numbers.add(page)) throw new IllegalArgumentException("Invalid page");
                }
            }
            for (int number : numbers) {
                var source = original.getPage(number - 1);
                var page = new PDPage(source.getMediaBox());
                page.setCropBox(source.getCropBox());
                page.setRotation((source.getRotation() + rotation) % 360);
                page.setResources(source.getResources());
                page.getCOSObject().setItem(COSName.CONTENTS, source.getCOSObject().getDictionaryObject(COSName.CONTENTS));
                copy.addPage(page);
            }
            var output = new ByteArrayOutputStream();
            copy.save(output);
            return output.toByteArray();
        }
    }

    static byte[] word(String text) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            entry(zip, "[Content_Types].xml", """
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                      <Override PartName="/word/document.xml"
                        ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                    </Types>""");
            entry(zip, "_rels/.rels", """
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Target="word/document.xml"
                        Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"/>
                    </Relationships>""");
            String escaped = text.replaceAll("[^\\x09\\x0a\\x0d\\x20-\\x{d7ff}\\x{e000}-\\x{fffd}\\x{10000}-\\x{10ffff}]", "")
                    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    .replaceAll("\\R", "</w:t><w:br/><w:t xml:space=\"preserve\">")
                    .replace("\t", "</w:t><w:tab/><w:t xml:space=\"preserve\">");
            entry(zip, "word/document.xml", """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body><w:p><w:r><w:t xml:space="preserve">%s</w:t></w:r></w:p></w:body>
                    </w:document>""".formatted(escaped));
        }
        return output.toByteArray();
    }

    private static void entry(ZipOutputStream zip, String name, String data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
