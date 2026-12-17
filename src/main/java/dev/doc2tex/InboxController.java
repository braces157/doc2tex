package dev.doc2tex;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/inbox")
class InboxController {
    private final InboxStore store;
    private final InboxReader reader;
    private final HostingProperties hosting;

    InboxController(@Lazy InboxStore store, InboxReader reader, HostingProperties hosting) {
        this.store = store;
        this.reader = reader;
        this.hosting = hosting;
    }

    @ModelAttribute
    void requireLocalInbox(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        if (!hosting.inboxEnabled()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The document inbox is available only in local mode.");
        }
    }

    @PostMapping
    InboxStore.Upload upload(@RequestPart MultipartFile file) throws IOException {
        return store.add(reader.read(file));
    }

    @GetMapping
    InboxStore.Page list(@RequestParam(defaultValue = "") String query,
                         @RequestParam(defaultValue = "ALL") InboxStore.Filter filter,
                         @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "15") int size) {
        if (page < 0 || size < 1 || size > 100 || query.length() > 160) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Use a nonnegative page, size 1 to 100 and up to 160 search characters.");
        }
        return store.list(query.strip(), filter, page, size);
    }

    @PutMapping("/{id}")
    InboxStore.Entry update(@PathVariable String id, @Valid @RequestBody InboxStore.Edit edit) {
        return store.update(id, edit);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id, @RequestParam long revision) {
        if (revision < 0) throw new ApiException(HttpStatus.BAD_REQUEST, "Revision must be nonnegative.");
        store.delete(id, revision);
    }

    @GetMapping("/deadlines.ics")
    ResponseEntity<byte[]> calendar() {
        var deadlines = store.deadlines();
        if (deadlines.isEmpty()) return ResponseEntity.noContent().build();
        return ResponseEntity.ok().contentType(new MediaType("text", "calendar", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=deadlines.ics")
                .body(DeadlineCalendar.export(deadlines));
    }

    @GetMapping("/{id}/original")
    ResponseEntity<byte[]> original(@PathVariable String id) {
        var original = store.original(id);
        var attachment = ContentDisposition.attachment().filename(original.filename(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment.toString()).body(original.bytes());
    }
}
