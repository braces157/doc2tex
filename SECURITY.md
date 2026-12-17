# Security policy

## Supported scope

Security fixes target the latest code on `main`. Use the private workspace and the separate Team service on trusted machines. Neither is hardened for public document processing.

## Orbit team service

The Compose configuration publishes only the application on loopback. Keep the port private. Registration is open, email addresses are self-asserted, and every workspace member can download its invoices and audit records. Confirm account ownership before adding members. Use synthetic data for demos.

Spring Security validates bearer tokens. The browser stores them in session storage for up to 30 minutes of server validity. Sign-out removes the local token. Removing a member blocks further workspace requests with existing tokens. Per-instance login limits do not replace a deployment gateway.

Protect `.data/team.env` and the database volume. Stored invoices and extracted text have no application-level encryption or automatic expiry. Treat downloaded originals as untrusted files. The optional local model receives invoice text and can suggest matching identity fields. A person must check the source. The app has no payment integration.

All workspace members have access to shared projects, their files, tasks and chat. Form responses are restricted to the author, reviewers and owners. Anyone with a live guest link can read its questions and submit responses. Treat the link as a secret and revoke it after use. The server stores its hash. Keep request paths out of access logs.

The optional local planner receives the goal. With AI enabled for a question, Orbit can send the question and up to 48 sampled project excerpts for embedding and up to six passages for answers to the configured Ollama endpoint. An in-memory cache holds up to 1,024 vectors keyed by workspace, project, source and content hash. Local action review can send up to six passages. Training uses synthetic examples only. Check every citation and deadline against the original.

Signed action previews contain source text. Treat them as private, including when sharing screenshots or logs. Approved tasks and saved decision notes are visible to workspace members. The review receipt records a selection hash and task IDs. Server-issued Ed25519 file receipts identify the account and file digest. They provide no independent proof of legal identity. Treat exported text and PDF copies as sensitive.

A public GitHub lookup sends the repository name to GitHub. Calendar links and email drafts can include project details. A Discord webhook lets the configured workspace owner send an update after confirmation. Keep webhook URLs in server configuration.

Before public use, require verified identities, HTTPS, stronger worker isolation, upload quotas, retention and deletion policies, tested backups, and monitoring. See [Orbit operations](docs/team.md#operation-and-limits).

## Report a vulnerability privately

Use [GitHub private vulnerability reporting](https://github.com/braces157/doc2tex/security/advisories/new). Describe the affected version, operating system, reproduction steps, impact, and a minimal synthetic document if relevant.

Do not open a public issue containing an exploit, private document, credential, or sensitive filesystem content. If private reporting is unavailable, open a neutral issue asking the maintainer to enable a private reporting channel; omit the vulnerability details.

Reports are reviewed on a best-effort basis. Avoid testing against other people's documents, machines, or hosted instances.

## Private workspace trust boundaries

- The default listener is `127.0.0.1`; non-local hosts and cross-site browser requests are rejected.
- The DOCX converter limits archives to 20 MB compressed, 100 MB expanded, and 2,000 ZIP entries.
- The local inbox accepts PDF, DOCX, TXT, and MD files up to 20 MB each. It stores original files, extracted text, titles, deadlines, and notes in an unencrypted local database. Protect the data directory and any backups. Demo mode and configured hosting disable the inbox.
- Archive traversal, macro payloads, and XML external entities are rejected or disabled.
- Pandoc runs with `--sandbox`; Tectonic runs with `--untrusted`. Process counts, queue length, and operation duration are bounded.
- These settings **do not provide an operating-system sandbox**. TeX engines, native image readers, and document parsers still process complex untrusted data.
- Original uploads, source, previews, and metadata are retained locally until removed. There is no encryption-at-rest or automatic retention policy.
- TeX package downloads and tool/font setup need network access. Documents are not submitted to an external conversion API by the app.

Before supporting public uploads, add authentication, isolated workers, per-user storage, network/filesystem boundaries, CPU/memory/disk limits, retention controls, rate limits, and a deployment-specific security review. Do not expose the current listener to the internet by forwarding its port.

Keep `.data/`, `.tools/`, credentials, and personal documents out of version control. Public screenshots should come from a synthetic demo workspace.
