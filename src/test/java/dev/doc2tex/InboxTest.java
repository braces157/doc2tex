package dev.doc2tex;

import static dev.doc2tex.InboxStore.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InboxTest {
    @TempDir static Path storage;
    @LocalServerPort int port;
    private RestClient client;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry properties) {
        properties.add("doc2tex.data-dir", storage::toString);
    }

    @BeforeEach void connect() {
        client = RestClient.create("http://127.0.0.1:" + port + "/api");
    }

    @AfterEach void clear() {
        for (var item : list("").items()) {
            client.delete().uri("/inbox/{id}?revision={rev}", item.id(), item.revision()).retrieve().toBodilessEntity();
        }
    }

    private Upload upload(String name, byte[] bytes) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(bytes) {
            @Override public String getFilename() { return name; }
        });
        return client.post().uri("/inbox").contentType(MediaType.MULTIPART_FORM_DATA).body(body).retrieve().body(Upload.class);
    }

    private Page list(String params) {
        return client.get().uri("/inbox" + params).retrieve().body(Page.class);
    }

    private Entry update(Entry item, Edit edit) {
        return client.put().uri("/inbox/{id}", item.id()).body(edit).retrieve().body(Entry.class);
    }

    @Test void uploadSearchEditDownloadAndDelete() {
        assertEquals(true, client.get().uri("/system").retrieve().body(Map.class).get("inboxEnabled"));
        byte[] bytes = ("Intro ".repeat(100) + "Deposit 50%_PAID").getBytes(UTF_8);
        Upload result = upload("../Rent.md", bytes);
        Entry item = result.item();
        assertFalse(result.duplicate());
        assertEquals("Rent.md", item.filename());
        assertEquals("Rent", item.title());
        assertEquals(bytes.length, item.size());
        assertEquals(Status.NEW, item.status());
        assertEquals(0, item.revision());
        assertTrue(item.hasText());
        assertNull(item.dueDate());
        assertTrue(Files.isRegularFile(storage.resolve("inbox.mv.db")));

        var edit = new Edit("Lease", "Call the landlord", Status.IN_PROGRESS, null, item.revision());
        Entry changed = update(item, edit);
        assertEquals(1, changed.revision());
        assertEquals(item.createdAt(), changed.createdAt());
        assertFalse(changed.updatedAt().isBefore(changed.createdAt()));
        assertEquals(new Upload(changed, true), upload("copy.txt", bytes));
        assertEquals(List.of(changed), list("").items());
        for (String q : List.of("rENT.md", "LEASE", "lAndlord", "50%_paid")) {
            var page = client.get().uri("/inbox?query={q}", q).retrieve().body(Page.class);
            assertEquals(1, page.total());
            assertTrue(page.items().getFirst().snippet().toLowerCase().contains(q.toLowerCase()));
        }
        assertEquals(0, list("?query=5_").total());

        String path = "/inbox/" + item.id();
        var downloaded = client.get().uri(path + "/original").retrieve().toEntity(byte[].class);
        assertTrue(downloaded.getHeaders().getContentDisposition().isAttachment());
        assertEquals("Rent.md", downloaded.getHeaders().getContentDisposition().getFilename());
        assertArrayEquals(bytes, downloaded.getBody());
        assertThrows(HttpClientErrorException.Conflict.class, () -> update(item, edit));
        assertThrows(HttpClientErrorException.Conflict.class, () ->
                client.delete().uri(path + "?revision=0").retrieve().toBodilessEntity());
        assertEquals(204, client.delete().uri(path + "?revision=1").retrieve().toBodilessEntity().getStatusCode().value());
        assertThrows(HttpClientErrorException.NotFound.class, () ->
                client.get().uri(path + "/original").retrieve().toBodilessEntity());
        assertEquals(0, list("").counts().all());
    }

    @Test void simultaneousCopiesKeepOneOriginal() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> upload("first.txt", "Receipt".getBytes(UTF_8)));
            var second = pool.submit(() -> upload("second.txt", "Receipt".getBytes(UTF_8)));
            assertNotEquals(first.get().duplicate(), second.get().duplicate());
            assertEquals(first.get().item(), second.get().item());
            assertEquals(1, list("").total());
        }
    }

    private Entry due(String name, Status status, LocalDate date) {
        var item = upload(name + ".txt", name.getBytes(UTF_8)).item();
        return update(item, new Edit(name, "", status, date, item.revision()));
    }

    @Test void datesCountsAndPaginationStayIndependentOfSearch() {
        LocalDate today = list("").today();
        Entry done = due("closed", Status.DONE, today.minusDays(2));
        Entry later = due("later", Status.NEW, today.plusDays(7));
        Entry soon = due("soon", Status.NEW, today.plusDays(6));
        Entry now = due("now", Status.IN_PROGRESS, today);
        Entry late = due("late", Status.IN_PROGRESS, today.minusDays(1));
        Entry none = due("none", Status.NEW, null);
        assertEquals(List.of(late, now, soon, later, none, done), list("").items());
        assertEquals(List.of(late), list("?filter=OVERDUE").items());
        assertEquals(List.of(now, soon), list("?filter=DUE_SOON").items());
        assertEquals(List.of(done), list("?filter=DONE").items());
        var page = list("?filter=OPEN&page=1&size=2");
        assertEquals(List.of(soon, later), page.items());
        assertEquals(5, page.total());
        var searched = list("?filter=OPEN&query=late&page=2&size=1");
        assertTrue(searched.items().isEmpty());
        assertEquals(2, searched.total());
        assertEquals(new Counts(6, 5, 1, 2, 1), searched.counts());
    }

    @Test void calendarIncludesOnlyDatedOpenItemsAndEscapesTitles() {
        var date = LocalDate.of(2027, 1, 2);
        due("Paid", Status.DONE, date);
        due("Undated", Status.NEW, null);
        assertEquals(204, client.get().uri("/inbox/deadlines.ics").retrieve().toBodilessEntity().getStatusCode().value());
        var item = due("Invoice", Status.IN_PROGRESS, date);
        var title = "Rent, space; A\\B\r\nLOCATION:elsewhere " + "支払い".repeat(20);
        update(item, new Edit(title, "private note", item.status(), date, item.revision()));
        var response = client.get().uri("/inbox/deadlines.ics").retrieve().toEntity(byte[].class);
        assertEquals("deadlines.ics", response.getHeaders().getContentDisposition().getFilename());
        assertEquals("calendar", response.getHeaders().getContentType().getSubtype());
        String calendar = new String(response.getBody(), UTF_8);
        assertTrue(calendar.startsWith("BEGIN:VCALENDAR\r\n"));
        assertTrue(calendar.endsWith("END:VCALENDAR\r\n"));
        assertTrue(calendar.lines().allMatch(line -> line.getBytes(UTF_8).length <= 75));
        assertEquals(1, calendar.lines().filter("BEGIN:VEVENT"::equals).count());
        assertTrue(calendar.contains("UID:" + item.id() + "@doc2tex.local\r\n"));
        assertTrue(calendar.contains("DTSTART;VALUE=DATE:20270102\r\n"));
        assertTrue(calendar.replace("\r\n ", "").contains("SUMMARY:Rent\\, space\\; A\\\\B\\nLOCATION:elsewhere " + "支払い".repeat(20)));
        assertFalse(calendar.contains("private note"));
    }

    @Test void rejectsInvalidFilesFieldsAndParameters() {
        for (String name : List.of("bad.docx", "bad.pdf", "bad.exe", "bad.txt", "bad.md")) {
            assertThrows(HttpClientErrorException.BadRequest.class, () -> upload(name, new byte[] {(byte) 0xff}));
        }
        assertThrows(HttpClientErrorException.BadRequest.class, () -> upload("empty.txt", new byte[0]));
        assertEquals(413, assertThrows(HttpClientErrorException.class, () ->
                upload("large.txt", "x".repeat(2_000_001).getBytes(UTF_8))).getStatusCode().value());
        assertThrows(HttpClientErrorException.BadRequest.class, () -> client.post().uri("/inbox").retrieve().toBodilessEntity());
        for (String params : List.of("?filter=UNKNOWN", "?size=0", "?size=101", "?page=-1", "?page=x")) {
            assertThrows(HttpClientErrorException.BadRequest.class, () -> list(params));
        }
        Entry item = upload("valid.txt", "Valid".getBytes(UTF_8)).item();
        for (Edit edit : List.of(new Edit(" ", "", Status.NEW, null, 0L),
                new Edit("x".repeat(161), "", Status.NEW, null, 0L),
                new Edit("x", "n".repeat(2001), Status.NEW, null, 0L),
                new Edit("x", "", null, null, 0L), new Edit("x", "", Status.NEW, null, null))) {
            assertThrows(HttpClientErrorException.BadRequest.class, () -> update(item, edit));
        }
        assertThrows(HttpClientErrorException.BadRequest.class, () ->
                client.delete().uri("/inbox/{id}", item.id()).retrieve().toBodilessEntity());
        assertEquals(List.of(item), list("").items());
    }

    @Test void extractsWordAndPdfAndRetainsImageOnlyDocuments() throws Exception {
        var word = upload("sample.DOCX", SampleDocument.create()).item();
        assertEquals(word.id(), list("?query=quiet").items().getFirst().id());
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            var page = new PDPage();
            doc.addPage(page);
            doc.save(out);
            assertFalse(upload("scan.pdf", out.toByteArray()).item().hasText());
            try (var stream = new PDPageContentStream(doc, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 700);
                stream.showText("Cancellation policy");
                stream.endText();
            }
            out.reset();
            doc.save(out);
            var pdf = upload("agreement.pdf", out.toByteArray()).item();
            assertEquals(pdf.id(), list("?query=POLICY").items().getFirst().id());
        }
    }
}
