# Development and API reference

This guide covers the private workspace. See the [Orbit project guide](orbit.md) and [invoice workflow](team.md) for the shared Spring Boot application, accounts, PostgreSQL, RabbitMQ and OCR. Return to the [project overview](../README.md).

The local document workspace uses Spring Boot 4.2, Java 21+, Spring JDBC, H2, React, TypeScript, and Vite. Pandoc and Tectonic power the publishing tools.

## What works

- DOCX upload and drag and drop, up to 20 MB.
- Article and report templates.
- Automatic source page size and four-margin detection, custom A4/Letter settings, literal title/author/date metadata, and separate layout copies that preserve edited projects.
- Background conversion with two workers and a bounded queue.
- Editable LaTeX source, save, copy, and `.tex` download.
- Browser-local draft recovery, active-document restoration after reload, and retryable source loading.
- ZIP export with `main.tex`, extracted images, and conversion messages.
- PDF compilation and a PDF.js canvas viewer with page navigation and PDF download, requested separately from conversion.
- Local conversion history that survives application restarts.
- All documents library with filename search, status filters, creation-date sorting, and pagination across every saved conversion.
- A built-in sample with a heading, emphasis, native Word math, a table, and an image.
- Validation, inline errors, progress states, and a responsive interface.
- Keyboard-accessible shadcn tabs, radio controls, tooltips, dialogs, toasts, and download menus.
- Conversion review with source feature counts, layout risks, tracked-change handling, and compiler warnings.
- Conditional Noto font bundling for tested multilingual scripts, including Thai, Chinese, Japanese, Arabic, Greek, and Cyrillic.
- The local workspace includes **Document inbox** for search and deadlines, **DOCX → LaTeX**, **PDF Studio** (inspect, merge/split/reorder/rotate, privacy scrub, watermarks, page numbers, content extraction, and digital PDF → Markdown/LaTeX/DOCX), **Format Hub** (universal Pandoc multi-format conversions, round-trip workspace exports, batch ZIP queue, 6 academic templates, and offline DOI/arXiv/ISBN `.bib` extractor), and **Compare & Clean** (side-by-side PDF text & visual pixel diff, saved-version line diff, and DOCX pre-flight cleaner).

## Run on Windows

Windows candidate packages contain the built frontend and a bundled Java runtime; see the included [installation, upgrade and uninstall guide](../packaging/windows/INSTALL.md). They need no developer Java/Node setup. Candidate CI smoke results and outstanding clean-machine acceptance are recorded in [R10 verification](roadmap-r10.md); a CI artifact alone is not a verified clean-VM release.

Prerequisites: JDK 21 or newer and Node.js 24 LTS (recommended). The Maven Wrapper downloads Maven 3.10.0; a system Maven installation is optional. Run commands from this project directory. Replace `./mvnw.cmd` with `./mvnw` on Linux/macOS.

```powershell
# Download project-local, checksum-verified converters and multilingual fonts.
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/setup-tools.ps1

# Install frontend dependencies, build the interface, and start Spring Boot.
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start.ps1
```

Open [http://127.0.0.1:8080](http://127.0.0.1:8080). Stop the foreground server with Ctrl+C.

Tools live in `.tools/`; no system PATH change is needed. Use `-SkipPreview` on the setup script if only LaTeX conversion is needed. Tectonic downloads and caches TeX packages on its first PDF build, which needs internet access and can take longer than later builds. Conversion and ZIP export work independently of PDF compilation.

Noto fonts are downloaded from pinned upstream commits with verified checksums. Only fonts needed by a multilingual document are included in its ZIP, along with their OFL licenses. If the export includes `fonts/`, compile it with **XeLaTeX** in Overleaf or your editor. To add fonts to an existing installation, run `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/setup-fonts.ps1`. `-SkipFonts` skips font setup when running `setup-tools.ps1`; conversion still preserves Unicode source, but previews can lack glyphs. Other scripts and unusual mixed-direction text may need manual font or language settings.

On Linux x86-64 and macOS (Intel/Apple Silicon), run `bash scripts/setup-tools.sh`, then `bash scripts/start.sh`. These scripts use curl, tar, unzip, and SHA-256 tools. Other architectures can install Pandoc and Tectonic manually. The app discovers project-local executables, then PATH, or uses `PANDOC_PATH` and `TECTONIC_PATH`.

## Development

Run these in two terminals:

```powershell
# Terminal 1, project root
./mvnw.cmd spring-boot:run

# Terminal 2
cd frontend
npm ci
npm run dev
```

Open [http://127.0.0.1:5173](http://127.0.0.1:5173). Vite proxies `/api` to Spring Boot on port 8080. Production frontend files are served by Spring Boot after a frontend build and a Maven build/restart.

## Verify and package

```powershell
cd frontend
npm run build
npm run lint
cd ..
./mvnw.cmd test
./mvnw.cmd package
java -jar target/doc2tex-0.1.0.jar
```

Windows locks the executable JAR while it runs. Stop that server before packaging, or use `./mvnw.cmd verify '-Ddoc2tex.build-directory=target/verification'` to build into a separate directory.

Tests cover input validation, archive traversal, persistence/restart recovery, actual Pandoc conversion of math/tables/images, article/report output, source edits, revision conflicts, and ZIP contents. Real conversion tests are skipped if Pandoc is not installed. PDF compilation is deliberately outside the default tests because its first run downloads TeX dependencies.

The full PDF suite compiles every corpus fixture with both Article and Report. Test-only PDFBox extraction checks explicit `pdfMustContain`/`pdfMustNotContain` checkpoints in `manifest.json`, minimum page counts, and the long register's final-page checkpoint. The entire compiler log is checked for missing glyphs. ZIP checks verify saved source, review JSON, referenced images and Noto fonts, licenses, and byte-for-byte preservation of extracted media/font assets. These are specific content checks, not a guarantee of visual fidelity or correct extraction of every Unicode script.

Generated PDFs, extracted text, and complete compiler logs are written to `target/fidelity-evidence/<template>/<fixture>/` (under the selected build directory when overridden). Windows/Linux CI uploads them as `pdf-fidelity-*` artifacts, including evidence produced before an assertion fails.

Browser workflow tests use Playwright with Chromium at desktop and mobile widths. They start their own Vite server on port 4173 and mock API responses to exercise recovery, revision conflicts, storage failures, and failed uploads deterministically; real converter coverage remains in the backend suite. Run them with:

```powershell
cd frontend
npx playwright install chromium
npm run test:e2e
```

CI runs these tests on Windows and Linux and retains traces/screenshots on failure.

Unsaved edits are copied to this browser's local storage on each edit, keyed by document ID and saved revision. Reloading the same tab reopens its active document; opening the document from history in a new tab also offers any available draft. Choose **Restore draft**, **Download draft**, or **Discard draft** before editing. A draft from a different saved revision can be downloaded for comparison, but cannot directly replace the current source. Successful saves and explicitly discarded edits remove this window's draft; they do not remove a newer copy written by another window. Drafts remain in this browser until saved/discarded or browser storage is cleared, and are separate from the server's `.data/jobs` storage. Private browsing, browser cleanup, or storage limits can make recovery unavailable; an inline message explains when saving a local draft fails.

Failed source requests show **Retry loading source** and block editing, PDF builds, and exports until source loading succeeds. A failed replacement upload keeps the existing source and draft available.

The hard-document corpus adds merged tables, fractions, radicals, a matrix, footnotes, nested lists, images, links, accepted revisions, header/footer warnings, eight language samples, and a ten-page register with a 90-row table. Enable PDF regression checks after tool and font setup:

```powershell
./mvnw.cmd test '-Ddoc2tex.test-pdf=true'
```

To repeat the HTTP checks and render page images, use Python with `pypdf` and Pillow plus Poppler on PATH:

```powershell
python scripts/check-corpus.py
```

This writes measurements, extracted text, reviews, PDFs, and contact sheets to `.data/corpus-results`. The deterministic source fixtures and manifest live in `src/test/resources/corpus`; regenerate with `scripts/create-corpus.py` using Python with `python-docx` and Pillow. See [the test report](conversion-test-results.md) for observed results and limits.

## Document inbox

The inbox stores a separate copy of each import in a file-backed H2 database under `DOC2TEX_DATA_DIR`. Spring JDBC keeps original bytes, extracted text, and task details together. A unique SHA-256 digest prevents duplicate copies, including when two uploads race. To back up the inbox and conversions together, stop the app and copy the data directory.

The local server exposes the inbox when `GET /api/system` returns `inboxEnabled: true`. Demo mode and configured hosting disable it. The UI sends one request per file so an invalid file cannot roll back other imports.

| Method | Route | Behavior |
|---|---|---|
| POST | `/api/inbox` | Accepts multipart `file` with PDF, DOCX, UTF-8 TXT, or UTF-8 MD content. Returns `item` and `duplicate`. |
| GET | `/api/inbox?query=rent&filter=OPEN&page=0&size=15` | Searches titles, filenames, notes, and extracted text. Returns `items`, matching `total`, inbox-wide `counts`, and the server date `today`. |
| PUT | `/api/inbox/{id}` | Replaces `title`, `notes`, `status`, and `dueDate` if `revision` matches. Returns the updated item. |
| GET | `/api/inbox/{id}/original` | Downloads the original bytes as an attachment. |
| GET | `/api/inbox/deadlines.ics` | Downloads up to 5,000 open deadlines as all-day calendar events. Returns 204 if none are dated or 409 if the limit is exceeded. |
| DELETE | `/api/inbox/{id}?revision=1` | Removes the inbox copy and its details if the revision matches. Returns 204. |

Use `NEW`, `IN_PROGRESS`, or `DONE` for status. Send a date as `YYYY-MM-DD` or `null` to clear it. Both edits and deletes return HTTP 409 for a stale revision. Fetch the latest record before you reapply changes.

The importer accepts up to 20 MB per file, 500 PDF pages, and two million extracted characters. It reads the text layer of a PDF and accepted body paragraphs of a DOCX. It does not run OCR. Titles and search terms allow up to 160 characters. Notes allow up to 2,000 characters. Pages start at zero and hold up to 100 items.

The `ALL` filter includes every status. `OPEN` includes new and in-progress items. `OVERDUE` includes open items due before today. `DUE_SOON` covers today and the next six days. `DONE` keeps finished items out of both deadline lists. The inbox orders open items by earliest deadline first, with undated items last.

### How the inbox handles concurrent requests

[InboxReader](../src/main/java/dev/doc2tex/InboxReader.java) validates and extracts text before [InboxStore](../src/main/java/dev/doc2tex/InboxStore.java) starts a write transaction. A slow PDF parser holds no database connection. The database enforces uniqueness even when two tabs submit identical bytes at once.

Updates and deletes match both the document ID and the revision in one SQL statement. If two tabs edit the same bill, the first save advances its revision. The second tab keeps its unsaved text and receives a conflict. Search uses a read transaction for the counts and page of results. It scans text for literal matches, so large collections can take longer to search.

[InboxTest](../src/test/java/dev/doc2tex/InboxTest.java) sends HTTP requests to a running Spring Boot server with temporary storage. [InboxIsolationTest](../src/test/java/dev/doc2tex/InboxIsolationTest.java) checks that both hosted configurations reject requests before opening the database. Run these tests without installing converters.

```sh
./mvnw test '-Dtest=*InboxTest'
npm --prefix frontend run test:e2e -- inbox.spec.ts
```

## API

| Method | Route | Purpose |
|---|---|---|
| GET | `/api/system` | Tool availability, templates, upload limit |
| POST | `/api/system/stop` | Packaged app only: graceful shutdown with the private `X-Doc2tex-Control` token read by Stop doc2TeX.cmd; development servers return 404 |
| GET | `/api/sample.docx` | Download the sample |
| POST | `/api/jobs` | Multipart `file`, `template`, optional JSON-string `layout`, and optional boolean `autoPrepare` (default `false`; UI defaults to `true`); returns 202 and a job |
| POST | `/api/jobs/{id}/layout-copy` | JSON `{ "revision": 1, "template": "report", "layout": {...} }`; creates a separate conversion from the original DOCX, returns 202 and its new job |
| GET | `/api/jobs` | Most recent 30 jobs |
| GET | `/api/library` | All stored jobs, filtered and paginated (see below) |
| GET | `/api/jobs/{id}` | Conversion and preview status |
| PATCH | `/api/jobs/{id}` | JSON `{ "displayName": "Paper draft" }`; rename without changing the original filename |
| DELETE | `/api/jobs/{id}` | Permanently remove this document's original, source, versions, media and previews; 204 on success |
| GET | `/api/jobs/{id}/review` | Detected source features, review flags, PDF compiler warnings, and plain-English `readiness` summary |
| GET | `/api/jobs/{id}/caption-repairs` | Read-only caption proposals with exact before/after source, revision, SHA-256 source hash and manual-review warnings |
| POST | `/api/jobs/{id}/caption-repairs` | JSON `{ "revision": 0, "sourceHash": "...", "proposalIds": ["..."] }`; applies selected current proposals as a normal saved version and returns `{job, source}` |
| GET | `/api/jobs/{id}/source` | UTF-8 LaTeX source |
| GET | `/api/jobs/{id}/original` | Download the original DOCX, including when saved history cannot be recovered |
| PUT | `/api/jobs/{id}/source` | JSON `{ "source": "...", "revision": 0 }`; saves and invalidates the PDF |
| GET | `/api/jobs/{id}/bibliography` | Current attachment metadata, searchable entries, unknown saved citation keys and manual-review warnings |
| POST | `/api/jobs/{id}/bibliography` | Multipart `file` and required current `revision`; validates/imports one UTF-8 `.bib` as a new saved version, returns `{job, source}` |
| GET | `/api/jobs/{id}/bibliography/setup` | Exact proposed standard BibTeX source changes, revision/hash and manual-review warnings |
| POST | `/api/jobs/{id}/bibliography/setup` | JSON `{ "revision": 1, "sourceHash": "..." }`; applies the current verified proposal as a saved version |
| GET | `/api/jobs/{id}/bibliography/file` | Download the current original bibliography bytes |
| GET | `/api/jobs/{id}/versions/{revision}/bibliography` | Download that saved version's original bibliography bytes; 404 if unattached |
| GET | `/api/jobs/{id}/versions` | Saved source history, current/baseline revision, migration state and storage limits |
| GET | `/api/jobs/{id}/versions/{revision}/source` | Immutable UTF-8 text of one saved version |
| POST | `/api/jobs/{id}/versions/{version}/restore` | JSON `{ "revision": 2 }` (required current revision); returns `{job, source}` for the new restored revision |
| GET | `/api/jobs/{id}/download` | ZIP of saved LaTeX, images, and README |
| POST | `/api/jobs/{id}/preview` | Queue PDF compilation |
| GET | `/api/jobs/{id}/preview` | Current compiled PDF |
| GET | `/api/jobs/{id}/preview/log` | Compiler output, capped at 64 KB |
| POST | `/api/pdf/inspect` | Inspect PDF version, metadata, XMP presence, outline, page geometry, counts, and warnings |
| POST | `/api/pdf/assemble` | Merge, split, reorder, rotate, scrub metadata/XMP, strip annotations, watermark, and number pages |
| POST | `/api/pdf/extract/text` | Extract bounded per-page plain text from a PDF |
| POST | `/api/pdf/extract/markdown` | Extract page-sectioned Markdown from a PDF |
| POST | `/api/pdf/extract/images` | Extract deduplicated embedded PNG images and `manifest.json` as a ZIP |
| POST | `/api/pdf/to-source` | Reconstruct editable Markdown or standalone LaTeX preview from a digital PDF (with optional PP-DocLayout-S region detection) |
| POST | `/api/pdf/to-source/download` | Download reconstructed Markdown, LaTeX + media ZIP, or DOCX from a digital PDF |
| GET | `/api/convert/formats` | Report Pandoc/LibreOffice readiness and supported input/output format catalog |
| POST | `/api/convert` | Universal sandboxed Pandoc conversion (including legacy `.doc` via LibreOffice when installed) |
| GET | `/api/jobs/{id}/export/{format}` | Export a committed conversion workspace project + media + bibliography to `docx`, `markdown`, `html`, `epub`, `typst`, or `pptx` |
| POST | `/api/diff/pdf` | Compute per-page bounded line diffs and summary counts between two PDFs |
| POST | `/api/diff/pdf/page` | Rasterize two PDF pages at 96 DPI and return base64 PNGs + pixel-highlight diff |
| POST | `/api/docx/inspect` | Audit `.docx` archive size, embedded media bloat, comments, tracked changes, external links, and metadata |
| POST | `/api/docx/clean` | Export a cleaned `.docx` with optional metadata scrubbing, comment removal, and image downscaling |
| GET | `/api/templates` | List built-in Tectonic-ready academic LaTeX template presets |
| POST | `/api/templates/generate` | Generate escaped `.tex` source from a template preset and metadata |
| POST | `/api/templates/compile` | Generate and compile an academic template preset directly into a PDF with Tectonic |
| POST | `/api/references/extract` | Offline scan of uploaded PDF/DOCX/text or pasted text for DOIs, arXiv IDs, ISBNs, and numbered citations into `.bib` |
| POST | `/api/batch/convert` | Convert up to 20 files to a target format (or merge multiple PDFs) into one ZIP with isolated per-file error reporting (`batch-report.json`) |

Conversions: `QUEUED → CONVERTING → COMPLETED / FAILED`.
Previews: `NOT_REQUESTED → QUEUED → COMPILING → READY / FAILED`.

**Setup diagnostics:** `/api/system` retains `pandoc`/`tectonic` booleans and adds bounded per-tool `diagnostics` (`name`, `state` ready/missing/unusable, `version`, `guidance`), `missingFonts`, `texGuidance`, `packaged` and a public instance ID. It performs no installs or connectivity probe, and never returns the shutdown control token. Font diagnostics check readable file presence, not font coverage/correctness. Open Setup diagnostics from the status button and retry after repair/relaunch. A first PDF build may fetch TeX packages; network/cache failures have different guidance from LaTeX source errors.

Build a Windows candidate on Windows with `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/package-windows.ps1`. It builds frontend/JAR, verifies pinned Temurin runtime/source archives, and writes a ZIP/checksum under `target/windows-package/`. Build prerequisites remain Java/Node; running the resulting package does not use them. `-SkipBuild` uses an already verified executable JAR. Existing output directories are never deleted; select a fresh `-OutputDirectory` for another build. Use `scripts/test-windows-package.ps1 -PackageDirectory <extracted-app> -EvidenceDirectory <fresh-synthetic-folder> -DownloadTools` for package lifecycle checks. This downloads tools/fonts explicitly and uses isolated storage. CI runs this after regression verification and uploads candidate/evidence artifacts; clean-VM verification remains separately required.

**All documents:** `GET /api/library?query=&status=&sort=newest&page=0&size=20` returns `{items, page, size, total}`. Original filename and display-name matching is case-insensitive and trims surrounding query whitespace; filtering happens over the whole stored collection before pagination. `query` is limited to 200 characters. `status` is empty (all), `QUEUED`, `CONVERTING`, `COMPLETED`, or `FAILED`; `sort` is `newest` or `oldest`. Pages are zero-based, size is 1–100, and invalid parameters return 400. Creation-date ties sort by ascending job ID for both directions. Pages beyond the end return empty items with the actual total. The recent-history endpoint stays capped at 30. The workspace restores the active conversion by ID even when it is absent from recent history. Library selection uses the same unsaved-edit confirmation and draft recovery as recent documents.

**Rename and delete:** Library rows expose Rename and Delete actions. `displayName` is optional persisted metadata (empty for legacy jobs); a blank name restores the original filename as the UI title. Names are trimmed, limited to 200 characters, and reject control characters. Renaming preserves source, revision, preview, job ID, and original filename. Downloads keep the original filename.

Deletion requires confirmation naming the document. It rejects queued/running conversion or PDF compilation and active source/save/review/log/PDF/ZIP operations with 409. Per-job read/write leases cover the complete file operation, including streaming downloads. Storage must be a normal local directory: UUID validation and no-follow checks reject symlinks and Windows reparse points, including linked descendants, before cleanup. A second filesystem process is outside the single-user worker-isolation model; this is not an OS sandbox.

Workers keep a shared project guard throughout tool execution and final status persistence. Source/log/review readers can proceed during compilation; mutations and deletion cannot interleave with worker output or mark a newer revision READY. HTTP file operations and metadata/source edits acquire leases without waiting and return 409 when incompatible work holds the document. Worker status snapshots use the store's short synchronized, atomic metadata write while retaining the guard, with no unlock/relock gap around final status changes.

Before cleanup, a durable metadata copy is atomically written to `.deletions/{id}.properties` inside the configured data directory. If cleanup fails, the API returns 503 and listing entries include `deletionPending: true`; opening or editing that document returns 410. Retry Delete from All documents after correcting filesystem permissions or releasing external file locks. Cleanup can already have removed some files and cannot be undone. Restart retains the retry entry even if the UUID directory is already gone. Success removes both job files and marker before removing the listing entry. An unreadable deletion marker stops startup to avoid exposing a partially removed project: back up the data directory and repair the marker before restarting; do not remove a marker while its partial UUID directory remains.

Matching browser draft keys and this tab's active-job key are removed only after a successful delete response. Other tabs confirm the deletion on a browser storage notice or window focus; missing-document responses also disable save/build/export. Loaded text stays in memory with **Download unsaved text**, and any local recovery draft has **Download draft**. Download before leaving or reloading that tab. With browser storage disabled, a tab learns about deletion on focus or its next server request.

Saving uses a revision check to prevent overwriting edits from another window. Saving is blocked while that job's preview is queued/compiling. Downloads include the latest saved source; the interface saves pending edits before exporting a ZIP or building a PDF.

**Document layout:** New conversions enable **Use original page size and margins**. The Java backend reads the DOCX section settings and applies page width, page height, and all four margins. Landscape and custom paper dimensions are supported. Font size and title, author, and date remain separate choices. The conversion review shows the detected dimensions and any limitations.

Missing or unsupported page settings fall back to the selected paper and margins with a review warning. Mirrored margins, binding gutters, book-binding settings, and tracked deletion or movement of section breaks also fall back. When section dimensions or margins differ, the first section's settings apply throughout and the review calls out later sections. This feature does not reproduce fonts, columns, headers, footers, or exact pagination. XML inspection disables external entities, rejects document types, and limits each inspected part to 8 MiB.

To choose custom settings, turn off **Use original page size and margins** or select a preset. Generic paper selects Article, A4, 11 pt, and 25 mm margins. Generic report selects Report, Letter, 12 pt, and 25.4 mm margins. Manual paper sizes are `a4` and `letter`, font sizes are exactly 10/11/12 pt, and manual margins are 10–50 mm with at most one decimal. Detected source margins can be asymmetric and use three decimal places. Detected pages must be 50–600 mm in each dimension, with at least a 20 mm text area in each dimension. Title and author allow 200 characters each; date allows 80. Control characters are rejected. Metadata is literal text, so Markdown and TeX commands are escaped. Empty date text omits the date.

The `layout` JSON object has `{ "paper": "a4", "fontSize": 11, "marginMm": 25, "title": "Paper title", "author": "Jane Doe", "date": "October 2026", "preserveSourceLayout": true, "aiLayout": true }`. With `preserveSourceLayout: true`, `paper` and `marginMm` are fallback settings. Omitting the entire upload `layout` enables source page detection and AI assistance with a 10 pt font and Letter/25.4 mm fallback. Explicit JSON without either new boolean retains that feature's legacy behavior (off). Jobs persist both flags across restart, rename, save, and restore. Existing projects retain their saved settings, source, and history.

New conversion resets the layout form and clears the previous document's title/author/date. Invalid persisted layout values fall back to legacy defaults with a server warning; saved source/history and original downloads remain available, and deletion recovery can still finish. Incoming API options remain strictly validated.

For an existing document, save pending source edits, choose options and select **Create layout copy**. The confirmation explains that the new project starts from the preserved original DOCX; edited LaTeX remains in the current project and is not carried into the copy. The parent revision is checked, a new job ID/version-0 history is created, and the parent source/versions remain unchanged. Cancel or a failed request keeps the current editor. Changing form options alone does not change saved source or job settings. To preserve manual body edits within a layout, edit the preamble manually in the existing source.

Exports include `layout-settings.json` describing the initial conversion and README compiler instructions. Automatic conversions also include `source-layout.json` with detected section dimensions and fallback warnings. Later manual source changes take precedence over these initial settings. Title/author/date script detection participates in conditional Noto font bundling, even when the original body is English. Review flags multilingual metadata and compiler missing-glyph warnings remain available; unsupported scripts may require manual font settings. Compile with Tectonic or current XeLaTeX, keeping the exported media/fonts and licenses beside `main.tex`. The layout conversion filter itself is not needed for compilation.

<a id="ai-layout-assistance"></a>

**AI layout assistance:** New conversions request local PP-DocLayout-S (~4.7 MB ONNX) analysis. Install its optional prerequisites with `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/setup-ai-layout.ps1` on Windows or `bash scripts/setup-ai-layout.sh` on Linux/macOS. The scripts verify pinned SHA-256 checksums. Windows extracts LibreOffice into `.tools/libreoffice` without a system installation. Linux/macOS require an existing LibreOffice installation. Setup diagnostics reports AI availability separately from Pandoc and Tectonic. Turning off **AI layout assistance** skips rendering and inference for that conversion. Page-size presets leave this independent choice unchanged.

For an isolated Linux renderer, start Docker Desktop and run the Windows setup script with `-DockerRenderer`, or the shell script with `--docker-renderer`. This builds `doc2tex-layout-renderer:26.2.6` from a pinned Debian image and snapshot packages plus the checksum-verified official LibreOffice archive. After a successful render probe, setup selects it in the ignored local file `.tools/layout-ai/renderer.properties`. The app imports that file at startup. Conversion never pulls an image or starts Docker automatically. Its container has networking disabled and mounts only the current job's render folder. Failed or cancelled rendering removes that job's named container. Docker mode is useful when native renderer installation or local Windows customizations prevent startup.

Java renders the original DOCX through a separate LibreOffice profile with macros, active content, and link updates disabled. PDFBox renders page images, and ONNX Runtime runs the model directly in Java on CPU. No Python service, cloud API, or model-generated transcription participates in conversion. The pinned model hash is checked before native inference. Source text, native equations, references, and media continue through Pandoc.

Visual paragraph-title regions with confidence at least 0.8 can restore section-level formatting only when their extracted PDF text matches one unique, unstyled, direct body paragraph in the DOCX. Explicit heading styles, lists, equations, fields, and duplicate text constrain these repairs. The Pandoc filter preserves the original inlines and records which headings it actually changed. It runs before Unicode font substitution. Visual reading-order scores are recorded as evidence; they never reorder the original text.

Two-column formatting applies only when all current Word sections explicitly use two equal columns with the same known gap, the source contains no tables, every inspected page has confident text regions in both columns, and every page was inspected. Explicit column breaks at unique paragraph boundaries are preserved. Breaks inside paragraph text and ambiguous targets require review. Unconfirmed cases retain structural conversion and show a review warning. The default bounds are six pages, 100 heading repairs, 90 seconds for analysis, 8 MiB per inspected Word XML part, and a 40 MiB rendered PDF. Later pages keep their Word structure. Model or renderer failures leave standard conversion available and produce a review finding.

Environment overrides are `DOC2TEX_LAYOUT_MODEL`, `SOFFICE_PATH`, `DOC2TEX_AI_LAYOUT_ENABLED`, and `DOC2TEX_AI_LAYOUT_DOCKER_IMAGE`. Spring settings under `doc2tex.ai-layout` also configure `max-pages` (1–12), `timeout-seconds` (5–300), and `docker-image` (empty for native LibreOffice). AI exports include `ai-layout.json`: model regions, source matches, applied heading decisions, and limitations. The source DOCX is unchanged. These records describe initial conversion, even after manual edits.

Run `./mvnw.cmd verify '-Ddoc2tex.test-pdf=true' '-Ddoc2tex.test-ai=true'` after AI setup to include real model and renderer checks. Tests tagged `ai` are excluded from the default suite rather than reported as skipped. Evidence is written under `target/fidelity-evidence/ai-layout/`, including original and converted PDFs, source, and the model report. The ordinary PDF corpus remains part of baseline verification.

**Saved versions:** Open Saved versions beside Save changes to preview, download or restore earlier saves. New conversions keep the original generated source as version 0. Existing projects begin with a snapshot of their current saved revision; the dialog identifies that earlier overwritten history is unavailable. Restore checks the expected current revision, creates a new increasing revision, preserves earlier snapshots, invalidates the PDF and returns its matching source and metadata together. Unsaved changes require confirmation and are only discarded after a successful restore; failed/stale restores preserve local text and recovery drafts. Restore is blocked while PDF compilation is queued/running. Build a fresh PDF afterward.

**Caption repairs and explicit references:** In Review, choose **Preview caption repairs** after saving edits. Inspect each exact source diff, deselect any unwanted proposals, then apply. Cancel leaves source untouched. Applying creates a normal saved version; use Saved versions to restore the original generated captions. Stale revision/hash/proposal checks return 409 without overwriting text, and compilation blocks repairs. Previewing does not build a PDF.

New conversions preserve supported numeric Word body REF fields attached to unique bookmarks inside actual figure/table captions as LaTeX labels and references. Repeated caption text does not establish ownership. Ordinary prose and ordinary hyperlinks retain their meaning; the app never infers references from phrases such as “see Figure 1.” PAGEREF, NOTEREF, nested/custom fields, missing or duplicated bookmarks, detached captions and fields in headers/footers/notes require manual comparison. Warnings remain in Review and the exported conversion review. Legacy conversions keep their saved source and show a field-verification warning; reconverting the original creates a separate document.

Automatic numbering proposals cover recognized English literal prefixes inside verified numbered captions. Starred/custom/optional short captions and unbalanced source require manual review. The generated identity macro preserves the original visible prefix until a repair is accepted; its definition is included in standalone source/ZIP exports. The structural conversion filter is not needed to compile the exported project.

**Bibliography:** Expand Bibliography in a completed document and import one UTF-8 `.bib` file, up to 1 MiB and 2,000 entries. Save pending edits first. Import validates structure and rejects duplicate keys with their locations; it preserves the uploaded bytes rather than reconstructing metadata. Keys must be 1–128 ASCII characters, begin with a letter, digit or underscore, and otherwise contain letters, digits, underscores, colons, periods, pluses or hyphens. Rename unsupported keys in the library before import. Search by key, title, author or year, then choose Insert to add a literal `\cite{key}` at the source selection. Insertion supports undo and preserves unsaved text. Unknown keys in the saved source appear in Bibliography and Review; save source changes to refresh that check.

Choose **Preview bibliography setup** and inspect the exact changes before applying the standard `plain` BibTeX setup. Existing custom bibliography packages/commands and source structures that cannot be verified require manual setup. Cancel changes nothing; apply creates a saved version and checks its revision/hash. Attached Noto Serif supports accented Latin, Greek and Cyrillic bibliography text; other scripts and direction settings require manual review. If the installed font is unavailable on first import, the app explains the missing font and offers basic setup. Replacements retain an already captured project font. Word citation reconstruction and plain-text reference reconstruction remain deferred.

Attachment replacement creates a new revision, keeps source unchanged and invalidates the PDF. Source saves carry the current attachment; restoring a version restores its matching attachment/font/license, including removal when the selected version had none. Current and historical `.bib` downloads retain the original bytes. ZIP exports include fixed paths under `bibliography/`, the captured font and OFL license when available, and compiler instructions. Tectonic runs its embedded BibTeX automatically; an external XeLaTeX workflow requires XeLaTeX, BibTeX, then XeLaTeX twice. First-time Tectonic package fetching still needs internet access. Bibliography compilation is verified with the pinned Tectonic 0.17.0; Biber and automatic biblatex integration are not supplied.

History retains up to **100 versions or 100 MiB of saved source plus bibliography assets per document**, including the baseline. Saves/restores beyond either limit return 507 with a storage-limit explanation. No protected history is silently pruned. Download the current source and export the project before starting a new document when history is full. Normal ZIPs contain the committed current source, bibliography assets, media, fonts and review; historical versions are available as individual source and bibliography downloads. Deleting a document removes its history too.

Source and bibliography snapshots and their byte counts/SHA-256 digests are stored outside exports in `.versions/{revision}/`. Legacy source-only snapshots remain readable. `job.properties` revision is the committed pointer. Saves atomically publish an immutable snapshot, replace the working source/asset cache, then atomically advance job metadata under the exclusive lease. File contents are forced before publication; destination directories are also forced after renames on a best-effort basis where the filesystem permits directory fsync. Canonical source reads, bibliography downloads and ZIP entries use the committed snapshot. Startup and preview preparation remove uncommitted/staged snapshots and restore `output/main.tex` and owned bibliography cache files from the committed snapshot. A project-root ownership marker prevents replacement of an unmanaged nonempty bibliography directory; unrelated files are retained. An interruption before metadata commit keeps the old revision; one after commit keeps the new one. History never comes from preview folders. Tests inject process/write interruptions; abrupt power-loss behavior has not been tested.

A history recovery failure keeps the job listed and retrievable, with original DOCX download and deletion available. Source/history/save/build/ZIP operations return an actionable conflict instead of exposing or overwriting an inconsistent revision. The source-error panel provides **Download original Word document**, and any browser-local draft remains downloadable while loading fails. Original-download errors stay inline and can be retried without navigating away. Back up the job directory, inspect the server log, repair history, then restart to revalidate it. Deletion markers take precedence so recovery never recreates partially removed jobs.

**Automatic polish and readiness verification:** When `autoPrepare=true` (enabled by default in the UI upload toggle **Auto-fix & verify PDF**), `AutoPolish` runs deterministic, prose-safe repairs after Pandoc finishes: removing duplicate literal figure/table caption numbers via `CaptionRepairs` and converting referenced BMP/GIF/TIFF images under `media/` to PNG (recording applied fixes and any skipped EMF/WMF/SVG vector images in `auto-polish.json`, included in ZIP exports). If any repairs changed `main.tex`, the raw Pandoc output stays preserved as version `0` (`origin: converted`) and the repaired source is committed as version `1` (`origin: auto-fixed`). When Tectonic is installed, conversion automatically builds the PDF and writes `pdf-verification.json` with page count and NFKC-normalized DOCX→PDF accepted-body text token coverage (excluding deleted tracked changes and RTL scripts). `GET /api/jobs/{id}/review` includes a plain-English `readiness` report (`ready`, `ready-with-notes`, or `needs-attention`) that clears resolved caption/image flags, highlights only genuine remaining blockers (such as embedded charts, OLE objects, missing glyphs, or failed builds), and summarizes automatic handling without claiming lossless visual fidelity.

**Local PDF Studio:** Switch to **PDF Studio** from the workspace sidebar (or mobile bar) to inspect, merge, split, reorder, rotate, clean, watermark, number, and extract text/Markdown/images from local PDFs or compiled workspace preview PDFs using Apache PDFBox 3.0.8 and PDF.js. Uploads are bounded to 20 MB per PDF, 50 MB combined per request, 20 source files, and 500 output pages; text extraction is capped at 2,000,000 characters, and image ZIP exports are capped at 200 deduplicated images / 80 MB uncompressed PNG bytes. Metadata scrubbing clears `PDDocumentInformation`, strips catalog XMP streams, and replaces trailer identifiers on the newly generated PDF; it relies on user inspection rather than claiming cryptographic redaction of embedded raster pixels.

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| `PORT` | `8080` | HTTP port (update the Vite proxy if changed) |
| `DOC2TEX_DATA_DIR` | `.data/jobs` | Persistent conversions and local inbox database |
| `PANDOC_PATH` | `.tools/pandoc/pandoc[.exe]`, then PATH | Pandoc executable |
| `TECTONIC_PATH` | `.tools/tectonic/tectonic[.exe]`, then PATH | Tectonic executable |
| `DOC2TEX_FONT_DIR` | `.tools/fonts` | Optional multilingual font files and OFL licenses |

Worker counts, queue capacity, and timeouts are configured in `src/main/resources/application.properties`. Pending jobs are marked failed after an app restart; upload again or rebuild the preview. Completed results remain available. Job storage has no automatic expiry; use Delete in All documents to remove unwanted originals and results safely.

## Current scope

This is a **single-user local MVP**. It binds to `127.0.0.1` and rejects non-local origins/hosts. It has no accounts or durable queue broker. The bounded executor prevents unlimited concurrent converter processes, but it is not an operating-system sandbox. Pandoc runs with `--sandbox`; Tectonic runs with `--untrusted` and process timeouts. Before offering public uploads, put workers behind OS/container isolation with filesystem, network, CPU, memory, and disk limits, and add authentication and per-user storage.

The flagship **DOCX → LaTeX** editor takes `.docx` input; **Format Hub** supports `.docx`, `.md`, `.html`, `.epub`, `.odt`, `.rtf`, `.tex`, `.rst`, `.typ`, and optional legacy `.doc` (when LibreOffice is configured), while **PDF Studio** and **Compare & Clean** process digital PDFs and `.docx` archives locally. Scanned image OCR and Google Docs links remain out of scope. Pandoc preserves document structure rather than exact Word page layout; review complex tables, references, floating objects, legacy embedded equations, and font/language support. A successful PDF build checks compilability, not content fidelity. The editor accepts source up to 2 MB; DOCX archives are limited to 2,000 entries and 100 MB expanded size.

The Review tab reports common risks; it does not certify a lossless conversion. Source counts describe the original DOCX even after source edits. Tracked changes are explicitly accepted. Headers/footers, editable charts, comments, and embedded objects can require manual reconstruction. Pre-numbered captions can acquire duplicate labels. Missing glyphs and overfull layout warnings are surfaced even if the compiler exits successfully. Old conversions keep their existing source: convert them again to apply new font handling.

## Upstream tools

- [Spring Boot](https://docs.spring.io/spring-boot/)
- [Pandoc manual and conversion limitations](https://pandoc.org/MANUAL.html)
- [Tectonic](https://tectonic-typesetting.github.io/)
- [Vite](https://vite.dev/)

The Windows setup script pins Pandoc 3.12.1 and Tectonic 0.17.0 and checks their official release SHA-256 digests. These tools retain their upstream licenses.
