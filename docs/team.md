# Review supplier invoices in Orbit

[Orbit](orbit.md) runs as a separate Spring Boot application on port 8090. It has its own accounts, files, database, and queue. The private workspace on port 8080 never sends files to it.

## Run the two-person demo

Use Docker Compose v2 or later and Node.js 24 or later. Run commands at the repository root.

```sh
node team/start.mjs
```

The launcher generates random credentials in `.data/team.env` on first use, builds the React UI and Java 21 application, and waits for readiness. Open [doc2TeX Team](http://127.0.0.1:8090). Each browser tab holds its own access token.

1. In a regular browser window, create an account for the uploader. Create a workspace named **North Pier Studio**.
2. In a private window, create a second account. Leave the **Create a workspace** screen open.
3. In the first window, select **Members**. Add the second email as a **Reviewer**. In the private window, select **Refresh workspaces**.
4. In the first window, choose **Invoice inbox**, **Upload invoice**, then **Upload sample scan**. The browser generates a PNG. Wait for Tesseract to extract the text.
5. Compare the scan with the fields. Change the sample amount from 1250 to 1265, then submit it for review.
6. In the private window, select **Invoice inbox** and open **Northwind Supplies**. The warning compares the submitted amount with the original. Try approving without a reason. The server refuses the change.
7. Choose **Reject** with a correction request, or explain your decision and choose **Approve**. A rejected invoice returns to the uploader for correction and resubmission.
8. Download the **Audit record**. It includes the original file's SHA-256 digest, extraction evidence, dated decisions, and field values at each revision. **Approved CSV** includes only approved invoices.

For a duplicate check, upload the sample again. Identical bytes reopen the existing row. Upload [a differently formatted copy](../team/examples/duplicate.txt) after submitting the sample. The matching vendor and reference block a second submission, even if the total differs.

Approval records an internal decision. The app never pays a bill or connects to a bank.

## Try local AI

```sh
node team/start.mjs --ai
```

This downloads the Ollama container and Qwen 2.5 1.5B model. Allow several gigabytes of disk space. The optional model runs inside the Docker network. Upload [supplier.txt](../team/examples/supplier.txt) to try an unlabeled supplier and a bill reference. When a suggestion passes validation, the method includes `+AI`. The sample PNG uses labeled fields and needs no model.

The worker sends up to 12,000 characters to Ollama only when a vendor or reference is missing. It accepts a suggestion only if the server finds a unique matching source line with a supported label or an exact company name. A model timeout, malformed reply, or ambiguous match leaves that field for the uploader. Monetary values, currency, and ISO dates come from the parser or a human. The model has no tools or access to the decision routes.

## How a request moves through the system

```mermaid
sequenceDiagram
    actor U as Uploader
    participant A as Spring Boot
    participant D as PostgreSQL
    participant R as RabbitMQ
    participant W as Extraction worker
    actor V as Reviewer
    U->>A: Upload with bearer token
    A->>D: Check membership, write original and queued event
    A-->>U: 202 and invoice ID
    A->>R: Publish due invoice ID
    R->>W: Deliver ID
    W->>D: Claim revision and read original
    W->>W: PDFBox, Tesseract, optional Ollama
    W->>D: Save draft, source evidence and activity
    U->>A: Correct and submit revision
    A->>D: Reserve vendor and invoice number
    V->>A: Approve or reject with revision and reason
    A->>D: Check role, lock invoice and append decision
```

The scheduler and listeners run inside the same Spring Boot process. [Flyway migrations](../team/src/main/resources/db/migration) define the schema. [InvoiceStore](../team/src/main/java/dev/doc2tex/team/InvoiceStore.java) uses Spring JDBC and transactions. List queries return metadata and counts without loading file bytes. A PostgreSQL GIN index supports extracted-text search.

### Invariants and failure recovery

| Situation | Server behavior |
|---|---|
| Two users upload the same bytes | A unique workspace and digest constraint keeps one original. |
| Two files have the same vendor and reference | A partial unique index admits only one normalized pair in review or approved per workspace. Punctuation and case differences collapse. Vendor aliases and OCR errors can still miss a match. |
| Two tabs submit the same revision | A row lock and revision check allow one change. The other receives HTTP 409. |
| A user approves their own invoice | HTTP 403 applies to every role, including the owner. |
| A reviewer loses access | Membership is checked against PostgreSQL on every request. An existing token grants no workspace access after removal. |
| RabbitMQ stops | The upload and dispatch timestamp commit together. The scheduler retries due rows after 30 seconds. RabbitMQ messages contain only UUIDs. |
| A worker stops mid-job | A five-minute lease expires. The next worker claims a new revision. Late writes cannot replace its result. After three interrupted attempts the job fails. |
| A file cannot be read | The uploader can retry. Partial results carry a warning. Review the original before deciding. |

### API

Register or sign in with `POST /api/auth/register` or `POST /api/auth/login`. Send JSON with `email` and `password`. Registration also needs `name`. Use the returned `token` as a bearer token. Sessions expire after 30 minutes. Passwords require at least eight characters and at most 72 UTF-8 bytes. Signing out clears this tab's token.

Use `GET /api/me` to read the active account. List and create workspaces with `GET` and `POST /api/workspaces`. The creator becomes the owner. List members at `/api/workspaces/{workspaceId}/members`. Owners can add existing users by email with the role `REVIEWER` or `SUBMITTER` and remove members with `DELETE .../members/{userId}`.

All paths below are relative to `/api/workspaces/{workspaceId}/invoices`.

| Method and suffix | Purpose |
|---|---|
| `POST` | Upload multipart `file`. Returns `item` and `duplicate`. |
| `GET ?query=&status=ALL&page=0&size=20` | Search references, vendors, filenames and text. The maximum page size is 100. |
| `GET /{id}` | Fetch details, evidence, source text and activity. |
| `PUT /{id}` | Save `revision`, `vendor`, `invoiceNumber`, `amount`, `currency`, and `dueDate`. Amounts travel as decimal strings so the browser preserves cents. |
| `POST /{id}/claim` | The owner can take over a draft, failed or rejected invoice after its uploader leaves. The original uploader remains ineligible to review it. |
| `POST /{id}/submit` | Uploader submits a complete draft or rejected invoice. |
| `POST /{id}/approve` or `POST /{id}/reject` | A different reviewer or owner decides. A comment is mandatory for rejection or approval of a changed payment amount or currency. |
| `POST /{id}/retry` | Uploader requeues a failed extraction. |
| `GET /{id}/original` or `GET /{id}/audit.json` | Download the original bytes or decision history. |
| `GET /approved.csv` | Download up to 10,000 approved records. |

Send `{"revision":4,"comment":"Checked against the corrected invoice"}` for a decision. Submit and retry need only the current revision. The server rejects missing fields and stale revisions.

## Operation and limits

- Upload PDF, PNG, JPEG, UTF-8 TXT or Markdown files up to 10 MB. The worker accepts up to 12 PDF pages, 16 million pixels per image and 100,000 extracted characters. The image includes English Tesseract data. The parser handles two-decimal totals and ISO dates. Uncertain fields require review.
- The app binds to loopback in Compose. PostgreSQL, RabbitMQ and Ollama have no published ports. Check [readiness](http://127.0.0.1:8090/actuator/health/readiness) for the app and database. [Aggregate health](http://127.0.0.1:8090/actuator/health) also checks RabbitMQ.
- Set `TEAM_PORT` to change the host port. Set `TEAM_AI_MODEL` to choose another local model before starting with `--ai`. The local inbox shortcut uses the default port.
- Run `node team/start.mjs --profile ai down` to stop Team and keep its volumes. Preserve the PostgreSQL volume and the generated credentials. Removing an account from a workspace leaves its invoice history intact. There is no automatic file expiry.
- Use synthetic invoices on a trusted machine. Registration is open and email ownership is unverified. All members can read all workspace invoices. Audit rows are unsigned database records. A database administrator can modify them. See the [security notes](../SECURITY.md) before considering any deployment.

## Verify the application

```sh
npm --prefix frontend ci
cd frontend
npx playwright install chromium
cd ..
node team/start.mjs build app
node team/verify.mjs
```

The [integration check](../team/verify.mjs) creates an isolated Compose project with temporary credentials and a random loopback port. It races uploads and submissions, revokes access, interrupts RabbitMQ, checks recovery, and drives [two browser sessions](../team/browser-check.mjs). It removes only its own test project and volumes. Screenshots stay in `team/target/screenshots/`.

For the Java suite, run `./mvnw -f team/pom.xml verify` or use `./mvnw.cmd` on Windows. The OCR tests need Tesseract on PATH. The identity tests need a fresh disposable PostgreSQL database configured with `TEAM_TEST_DATABASE_URL`, `TEAM_TEST_DATABASE_USER` and `TEAM_TEST_DATABASE_PASSWORD`. The [Team CI workflow](../.github/workflows/team.yml) supplies both dependencies and checks for skipped tests.
