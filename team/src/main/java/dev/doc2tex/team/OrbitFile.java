package dev.doc2tex.team;

import static dev.doc2tex.team.OrbitFileSignature.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}/files")
class OrbitFile {
    private final ProjectAccess access;
    private final JdbcClient db;
    private final TransactionTemplate transaction;
    private final OrbitFileSignature signatures;
    private final Semaphore readers = new Semaphore(2);

    OrbitFile(ProjectAccess access, JdbcClient db, TransactionTemplate transaction, OrbitFileSignature signatures) {
        this.access = access;
        this.db = db;
        this.transaction = transaction;
        this.signatures = signatures;
    }

    record Detail(UUID id, String title, String body, String author, OffsetDateTime updatedAt,
                  String method, int size, String digest, List<Proof> signatures) {}
    record Stored(String filename, byte[] content, String body, String method, String author, OffsetDateTime createdAt) {}
    record Confirmation(String digest) {}

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    OrbitKnowledge.Id upload(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                             @RequestPart MultipartFile file) {
        access.require(workspaceId, projectId);
        String name = file.getOriginalFilename();
        if (name == null || file.isEmpty() || file.getSize() > 10485760 || name.length() > 200 ||
                !name.matches("(?i)[^/\\\\:\\p{Cc}\\p{Cf}\"<>|?*]+\\.(pdf|png|jpe?g|txt|md|docx)")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a supported file up to 10 MB.");
        }
        if (!readers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "File readers are busy. Try again shortly.");
        }
        byte[] bytes;
        OrbitFileText text;
        try {
            bytes = file.getBytes();
            text = OrbitFileText.read(name, bytes);
        } catch (IOException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No readable text. Check the format, scan quality and size. PDFs can have up to 12 pages.");
        } finally {
            readers.release();
        }
        UUID id = UUID.randomUUID();
        transaction.executeWithoutResult(status -> {
            Member actor = access.require(workspaceId, projectId);
            db.sql("INSERT INTO orbit_file(id,project_id,filename,content,body,method,author_id) VALUES (?,?,?,?,?,?,?)")
                    .params(id, projectId, name, bytes, text.body(), text.method(), actor.id()).update();
            access.activity(projectId, actor.id(), "FILE_ADDED", "Uploaded " + name);
        });
        return new OrbitKnowledge.Id(id);
    }

    @GetMapping("/{id}")
    Detail read(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        access.require(workspaceId, projectId);
        Stored file = file(projectId, id);
        var original = Original.of(projectId, id, file.filename(), file.content());
        var proofs = db.sql("""
                SELECT signer_id, signer_name, signed_at, digest, public_key, signature
                FROM orbit_file_signature s JOIN orbit_file f ON s.file_id=f.id
                WHERE f.project_id=? AND f.id=? ORDER BY signed_at
                """).params(projectId, id).query(Receipt.class).list().stream().map(r -> r.verify(original)).toList();
        return new Detail(id, file.filename(), file.body(), file.author(), file.createdAt(), file.method(),
                file.content().length, original.digest(), proofs);
    }

    @GetMapping("/{id}/pages.pdf")
    ResponseEntity<byte[]> pages(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
                                 @RequestParam(defaultValue = "") String pages, @RequestParam(defaultValue = "0") int rotate) {
        access.require(workspaceId, projectId);
        if (!readers.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "File readers are busy. Try again shortly.");
        }
        try {
            Stored file = file(projectId, id);
            if (!file.filename().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a PDF.");
            }
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=pages.pdf")
                    .body(ProjectDocuments.pages(file.content(), pages, rotate));
        } catch (IllegalArgumentException | IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check your rotation and list each available page once.");
        } finally {
            readers.release();
        }
    }

    @GetMapping("/{id}/original")
    ResponseEntity<byte[]> download(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id) {
        access.require(workspaceId, projectId);
        Stored file = file(projectId, id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8).build().toString()).body(file.content());
    }

    @PostMapping("/{id}/signatures")
    @Transactional
    Proof sign(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @PathVariable UUID id,
               @RequestBody Confirmation confirmation) {
        Member actor = access.require(workspaceId, projectId);
        Stored file = file(projectId, id);
        var original = Original.of(projectId, id, file.filename(), file.content());
        if (!original.digest().equals(confirmation.digest())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The file digest changed. Review the original again.");
        }
        Receipt receipt = signatures.sign(original, actor);
        int count = db.sql("""
                INSERT INTO orbit_file_signature(file_id,signer_id,signer_name,signed_at,digest,public_key,signature)
                VALUES (?,?,?,?,?,?,?) ON CONFLICT (file_id, signer_id) DO NOTHING
                """).params(id, actor.id(), actor.name(), receipt.signedAt(), receipt.digest(),
                receipt.publicKey(), receipt.signature()).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "You already signed this file.");
        access.activity(projectId, actor.id(), "FILE_SIGNED", "Signed " + file.filename());
        return receipt.verify(original);
    }

    private Stored file(UUID projectId, UUID id) {
        return db.sql("""
                SELECT filename, content, body, method, u.name AS author, f.created_at
                FROM orbit_file f JOIN team_user u ON u.id=f.author_id WHERE project_id=? AND f.id=?
                """).params(projectId, id).query(Stored.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found."));
    }
}
