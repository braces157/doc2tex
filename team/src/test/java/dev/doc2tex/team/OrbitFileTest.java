package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitFileSignature.*;
import static org.assertj.core.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class OrbitFileTest {
    @Test
    void receiptBindsExactBytesMemberAndProjectEvenAfterKeyRotation() throws GeneralSecurityException {
        var member = new Member(UUID.randomUUID(), "Maya", "maya@example.org", "SUBMITTER");
        var original = Original.of(UUID.randomUUID(), UUID.randomUUID(), "agenda.md", new byte[] {1, 2, 3});
        var receipt = new OrbitFileSignature().sign(original, member);
        assertThat(receipt.verify(original).valid()).isTrue();
        assertThat(receipt.digest()).isEqualTo("039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81");
        var changed = Original.of(original.projectId(), original.fileId(), "agenda.md", new byte[] {1, 2, 0});
        assertThat(receipt.verify(changed).valid()).isFalse();
        var moved = new Original(UUID.randomUUID(), original.fileId(), original.filename(), original.digest());
        assertThat(receipt.verify(moved).valid()).isFalse();
        var forged = new Receipt(UUID.randomUUID(), member.name(), receipt.signedAt(), receipt.digest(),
                receipt.publicKey(), receipt.signature());
        assertThat(forged.verify(original).valid()).isFalse();
        receipt.signature()[0] ^= 1;
        assertThat(receipt.verify(original).valid()).isFalse();
    }

    @Test
    void indexesMarkdownAndMainDocumentTextOnly() throws IOException {
        var markdown = OrbitFileText.read("agenda.md", "# Café".getBytes(StandardCharsets.UTF_8));
        assertThat(markdown.body()).isEqualTo("# Café");
        var word = OrbitFileText.read("agenda.docx", docx("""
                <w:document xmlns:w="urn:word"><w:body>
                <w:p><w:r><w:t>Alpha</w:t><w:tab/><w:t>Beta</w:t></w:r></w:p>
                <w:p><w:r><w:t>Gamma</w:t></w:r></w:p></w:body></w:document>
                """));
        assertThat(word.body()).isEqualTo("Alpha\tBeta\nGamma");
    }

    @Test
    void rejectsEntitiesAndOversizedDocumentParts() throws IOException {
        byte[] entities = docx("<!DOCTYPE t [<!ENTITY data SYSTEM 'file:///invalid'>]><t>&data;</t>");
        assertThatThrownBy(() -> OrbitFileText.read("x.docx", entities)).isInstanceOf(IOException.class);
        byte[] large = docx("<t>" + "a".repeat(4194304) + "</t>");
        assertThatThrownBy(() -> OrbitFileText.read("x.docx", large)).isInstanceOf(IOException.class);
    }

    private byte[] docx(String xml) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(xml.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}
