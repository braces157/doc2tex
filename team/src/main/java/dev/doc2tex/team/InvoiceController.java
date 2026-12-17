package dev.doc2tex.team;

import static dev.doc2tex.team.Invoice.*;

import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/invoices")
class InvoiceController {
    private final InvoiceStore store;
    private final WorkspaceAccess access;

    InvoiceController(InvoiceStore store, WorkspaceAccess access) {
        this.store = store;
        this.access = access;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<Upload> upload(@PathVariable UUID workspaceId, @RequestPart MultipartFile file) throws IOException {
        Member actor = access.require(workspaceId);
        String name = file.getOriginalFilename();
        if (name == null || file.isEmpty() || file.getSize() > 10 * 1024 * 1024 ||
                name.length() > 200 || !name.matches("(?i)[^/\\\\:\\p{Cc}\\p{Cf}\"<>|?*]+\\.(pdf|png|jpe?g|txt|md)")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a PDF, PNG, JPEG, TXT or MD file up to 10 MB.");
        }
        Upload result = store.create(workspaceId, actor, name, file.getBytes());
        return ResponseEntity.status(result.duplicate() ? HttpStatus.OK : HttpStatus.ACCEPTED).body(result);
    }

    @GetMapping
    Page list(@PathVariable UUID workspaceId, @RequestParam(defaultValue = "") String query,
              @RequestParam(defaultValue = "ALL") String status, @RequestParam(defaultValue = "0") int page,
              @RequestParam(defaultValue = "20") int size) {
        access.require(workspaceId);
        if (query.length() > 160 || page < 0 || size < 1 || size > 100 ||
                (!status.equals("ALL") && Arrays.stream(Status.values()).noneMatch(value -> value.name().equals(status)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check the search, status and page size.");
        }
        return store.list(workspaceId, query, status, page, size);
    }

    @GetMapping("/{id}")
    Detail detail(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        access.require(workspaceId);
        return store.detail(workspaceId, id);
    }

    @GetMapping("/{id}/original")
    ResponseEntity<byte[]> download(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        access.require(workspaceId);
        var file = store.original(workspaceId, id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8).build().toString()).body(file.bytes());
    }

    @GetMapping("/{id}/audit.json")
    ResponseEntity<InvoiceStore.Audit> audit(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        access.require(workspaceId);
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=audit-" + id + ".json")
                .body(store.audit(workspaceId, id));
    }

    @GetMapping("/approved.csv")
    ResponseEntity<byte[]> export(@PathVariable UUID workspaceId) {
        access.require(workspaceId);
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=approved.csv").body(store.approved(workspaceId));
    }

    @PutMapping("/{id}")
    Detail edit(@PathVariable UUID workspaceId, @PathVariable UUID id, @Valid @RequestBody Edit edit) {
        return store.edit(workspaceId, id, access.require(workspaceId), edit);
    }

    @PostMapping("/{id}/claim")
    Detail claim(@PathVariable UUID workspaceId, @PathVariable UUID id, @RequestBody @Valid Decision decision) {
        return store.claim(workspaceId, id, access.require(workspaceId), decision);
    }

    @PostMapping("/{id}/{action:submit|approve|reject|retry}")
    Detail decide(@PathVariable UUID workspaceId, @PathVariable UUID id, @PathVariable String action,
                  @RequestBody @Valid Decision decision) {
        return store.decide(workspaceId, id, access.require(workspaceId),
                Action.valueOf(action.toUpperCase(java.util.Locale.ROOT)), decision);
    }
}
