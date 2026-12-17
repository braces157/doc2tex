<p align="center">
  <img src="docs/assets/logo.svg" width="360" alt="doc2TeX" />
</p>

<p align="center"><strong>Orbit by doc2TeX</strong><br />Turn a goal into a shared plan, run the work and trace spending back to the original documents.</p>

<p align="center">
  <a href="https://github.com/braces157/doc2tex/actions/workflows/ci.yml"><img src="https://github.com/braces157/doc2tex/actions/workflows/ci.yml/badge.svg" alt="Windows and Linux CI" /></a>
  <a href="https://github.com/braces157/doc2tex/actions/workflows/team.yml"><img src="https://github.com/braces157/doc2tex/actions/workflows/team.yml/badge.svg" alt="Orbit integration tests" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-66785f" alt="MIT license" /></a>
  <img src="https://img.shields.io/badge/Java-21%2B-b78b59" alt="Java 21 or newer" />
  <img src="https://img.shields.io/badge/Spring_Boot-4.2-6c875b" alt="Spring Boot 4.2" />
  <img src="https://img.shields.io/badge/React-19-7891a0" alt="React 19" />
</p>

<p align="center"><a href="docs/orbit.md">Orbit demo & architecture</a> · <a href="docs/team.md">Invoice review</a> · <a href="#quick-start">Private workspace</a> · <a href="docs/development.md">Development & API</a></p>

## Run a project with Orbit

![Orbit demo showing a hackathon plan, guest registration, automated follow-up, a cited venue note and a reviewed invoice updating the budget](docs/assets/orbit-demo.gif)

[Read the demo step by step](docs/orbit.md) · [Desktop planner](docs/assets/orbit-planner.jpg) · [Mobile planner](docs/assets/orbit-mobile.jpg)

**Organize a three-day hackathon for 200 students with a $5,000 budget.** Orbit proposes a schedule, assignments, a registration form and a budget you can edit. A guest signs up and a follow-up task appears on the team board. A reviewer can open the original response from that task. When a reviewer approves a linked invoice, the project budget updates once.

With Docker Compose and Node.js 24+ installed, run this command at the repository root.

```sh
node team/start.mjs
```

Open [Orbit](http://127.0.0.1:8090) and choose **Create account**. Create a workspace to become its **Owner**. There is no default admin password. Choose **Hackathon → Preview plan** to try the demo. You can also start with a study group, trip, product launch, personal project or blank plan.

Orbit is MIT-licensed and self-hosted. The demo runs without a paid account or hosted AI provider.

Run `node team/start.mjs --ai` to enable local Ollama suggestions. Ask a question about a venue agreement, open the cited passage and turn it into an assigned task. The [walkthrough](docs/orbit.md) covers shared files, guest access, expense splits, rules and the limits of each integration.

![The project dashboard after a registration, a venue decision and a deposit](docs/assets/orbit.jpg)

## Catch a changed invoice total

A supplier sends a scan for $1,250. Someone enters $1,265. Orbit shows the reviewer both values alongside the original scan. A different person must approve the invoice and explain the discrepancy. An audit download preserves each revision and decision.

![A reviewer compares the extracted amount with a changed total and the original invoice](docs/assets/team-review.jpg)

Try the [two-person invoice demo](docs/team.md). Spring Security checks workspace membership. PostgreSQL enforces duplicate protection even when requests race. RabbitMQ delivers jobs to the extraction worker. The [integration test](team/verify.mjs) stops the broker during an upload and checks that processing recovers.

Orbit runs separately from the private document and publishing workspace on port 8080. Private files stay there until you choose to upload a copy to Orbit.

![The local inbox with an overdue invoice, a lease due today, and a completed reimbursement](docs/assets/inbox.jpg)

## Track a bill in the document inbox

1. Open **Document inbox** and drop in a PDF bill. You can also add a Word document, plain text, or Markdown.
2. Set the due date and enter the next step in **Notes**. Select **Save changes**.
3. Search for the supplier or invoice number. Select **Next 7 days** to find upcoming bills or **Overdue** to find missed deadlines.
4. Select **Export all open deadlines (.ics)** to import the dates into your calendar. The file contains document titles and dates. Later edits stay in the inbox.
5. After you pay, click the circle beside the bill. **Done** keeps the original available for download.

Importing identical bytes again opens the existing record with its notes intact. Use **From conversions** to copy an original Word document or saved PDF from a recent conversion. Deleting that copy leaves the conversion intact.

The inbox runs locally without Pandoc or Tectonic. Image-only files need a searchable title or notes. The inbox is unavailable in hosted and demo modes. See the [Spring Boot API and storage model](docs/development.md#document-inbox).

## From DOCX to a draft you can own

![The doc2TeX workspace with a converted research document and PDF preview](docs/assets/workspace.jpg)

Upload a document, choose Article or Report, and get a verified PDF preview right away—or inspect and edit the LaTeX source when you want full control, then take the source, images, and required fonts with you in one ZIP.

- **Auto-fix & verify PDF (default).** New uploads automatically clean up duplicate figure/table caption numbers (keeping the raw conversion as version 0 and committing fixes as version 1), convert BMP/GIF/TIFF images to PNG, compile the PDF with Tectonic when installed, check accepted body text coverage in the PDF, and open the Preview tab with a plain-English readiness summary (*Ready to use*, *Ready — quick look suggested*, or *Needs attention before use*). Uncheck **Auto-fix & verify PDF** if you only want raw LaTeX first.
- **Structure that stays useful.** Headings, lists, tables, links, footnotes, images, and native Word equations convert through Pandoc.
- **Original page settings.** New conversions detect page size, landscape orientation, and all four margins. Choose custom settings when needed; the review explains unsupported layouts and fallbacks.
- **Optional local AI layout.** PP-DocLayout-S (~4.7 MB ONNX) helps recover unstyled headings and supported two-column layouts while keeping the original text and equations editable. The review records applied changes and fallbacks. See [AI setup and limits](docs/development.md#ai-layout-assistance).
- **An editor and PDF viewer together.** Format selected text, insert headings/lists/equations, complete common commands, and navigate a document outline. Expand the editor and build a PDF from the source toolbar. See the [source editing guide](docs/source-editor.md).
- **Pick up unfinished edits.** Recover browser-local drafts after reopening a document, and retry source loading without risking a blank overwrite.
- **Guided review when you need details.** The Review tab remains available for source feature counts, side-by-side original text comparisons, per-finding review decisions, manual caption repair previews, and compiler logs.
- **Multilingual exports.** Conditional Noto fonts cover the tested Latin, Vietnamese, Greek, Cyrillic, Thai, Chinese, Japanese, and Arabic samples. Font licenses travel with the export.
- **A quiet local workspace.** Documents and conversion history stay on disk. A bounded queue handles conversions in the background, with history restored after restart.
- **Local PDF Studio.** Switch to **PDF Studio** in the sidebar to inspect PDF metadata/bookmarks, merge, split, reorder, rotate, scrub hidden metadata/annotations, add watermarks or page numbers, extract plain text/Markdown/embedded PNGs, and convert digital PDFs to editable Markdown, LaTeX + media ZIP, or DOCX without leaving your machine.
- **Format Hub & Academic Suite.** Switch to **Format Hub** for universal offline Pandoc conversions (Markdown, HTML, EPUB, ODT, RTF, LaTeX, Beamer, PowerPoint, Typst, and optional legacy `.doc`), round-trip workspace exports (`LaTeX → DOCX / MD / HTML / EPUB / Typst / PPTX`), batch ZIP processing with isolated per-file errors, 6 Tectonic-ready academic templates, and offline DOI/arXiv/ISBN `.bib` extraction.
- **Compare & Clean.** Switch to **Compare & Clean** for side-by-side PDF text & pixel-highlight visual diffs, line-level saved-version diffs inside Saved versions, and `.docx` pre-flight cleaning (scrub metadata, remove comments, downscale oversized media).
- **A considered interface.** React, TypeScript, shadcn/Radix, keyboard controls, responsive layouts, and a PDF.js canvas viewer.

<details>
<summary><strong>See the conversion review</strong></summary>

![Review panel showing source features and explicit conversion findings](docs/assets/review.jpg)

Screenshots use synthetic documents.
</details>

## Quick start

Install **JDK 21+**, **Node.js 24 LTS**, and Git. The Maven Wrapper is included. Allow internet access for dependency setup and the first PDF compilation.

```sh
git clone https://github.com/braces157/doc2tex.git
cd doc2tex
```

For the inbox alone, skip the `setup-tools` command. The `start` script for your system builds the interface and starts Spring Boot. The embedded database needs no separate installation.

**Windows / PowerShell**

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/setup-tools.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start.ps1
```

**Linux x86-64 / macOS Intel or Apple Silicon**

```sh
bash scripts/setup-tools.sh
bash scripts/start.sh
```

Open **[127.0.0.1:8080](http://127.0.0.1:8080)** and select **Document inbox**. For Word conversion, select **Try it with a sample document** or upload a `.docx` up to 20 MB. Stop the server with Ctrl+C.

Setup downloads checksum-verified Pandoc 3.12.1, Tectonic 0.17.0, and pinned Noto fonts into `.tools/`. Tectonic fetches TeX packages on the first PDF build; later builds use its cache. Conversion does not require a PDF build. macOS setup is provided, while automated CI covers Windows and Linux.

If your ZIP contains `fonts/`, select **XeLaTeX** when opening it in Overleaf or another LaTeX editor.

## Tested on difficult documents

The regression corpus includes real DOCX files with native math, merged tables, multilingual text, revisions, and long tables. CI installs the actual converters and runs the PDF suite on Java 21 on both Windows and Linux; it fails if any tests are skipped.

| Fixture | What it exercises |
|---|---|
| Research methods | Fraction, radical, matrix, footnote, nested lists, merged cells, embedded image |
| Multilingual notes | Eight language samples, Unicode source, conditional fonts, missing-glyph checks |
| Edited operations | Accepted/deleted revisions, headers/footers, text box, chart, comments |
| Observation register | 40 sections, 90-row table, repeated headers, final-page checkpoint |

See the [measured results, visual verification, and remaining limits](docs/conversion-test-results.md). PDF compilation alone does not prove a faithful conversion.

## Scope and limits

**The private workspace** runs locally for one user without accounts. **Team** has separate accounts and a database. Both default to loopback. Use test documents on a trusted machine. See the [security model](SECURITY.md) before changing deployment assumptions.

The publishing editor starts with a Word document. **Format Hub** also supports Markdown, HTML, EPUB, ODT, RTF, LaTeX, reStructuredText, Typst, and legacy Word files with LibreOffice. **PDF Studio** and **Compare & Clean** process digital PDFs and DOCX archives locally. Team handles OCR for scanned invoices. The private workspace does not import Google Docs links or run OCR.

Word pagination, editable charts, headers, footers, comments, complex tables, and bidirectional layout can require manual work. Conversion accepts tracked changes. Review the generated source and PDF before sharing them.

## Build and develop

```sh
npm --prefix frontend ci
npm --prefix frontend run lint
npm --prefix frontend run build
./mvnw verify -Ddoc2tex.test-pdf=true
java -jar target/doc2tex-0.1.0.jar
```

On Windows use `./mvnw.cmd verify '-Ddoc2tex.test-pdf=true'`. The full suite needs the setup tools and fonts. For a fast backend run without PDF compilation, omit the property.

The packaged JAR serves the built frontend. For hot reload, run `./mvnw spring-boot:run` and `npm --prefix frontend run dev` in separate terminals, then open port 5173.

```text
frontend/                         React workspace and shadcn components
src/main/java/dev/doc2tex/         API, queue, validation, converter workers
src/test/resources/corpus/         Synthetic DOCX regression fixtures
scripts/                          Tool setup and corpus verification
logs and originals live in .data/ (Git-ignored)
downloaded tools live in .tools/  (Git-ignored)
```

Read the [development guide](docs/development.md) for API routes, settings, persistence, and verification commands. Contributions are welcome; start with [CONTRIBUTING.md](CONTRIBUTING.md).

For proposed features, priorities, and implementation tasks for future agents, see the [customer-focused roadmap](docs/roadmap.md) and the [docs & PDF ecosystem roadmap](docs/ecosystem-roadmap.md).

## License

Original project code is [MIT licensed](LICENSE). Dependencies, external converters, and fonts retain their own licenses; see [third-party notices](THIRD_PARTY_NOTICES.md).
