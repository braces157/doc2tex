# Run a campus hackathon in Orbit

Orbit brings registration, work, documents and spending into one project. You can run the demo on one machine with two browser sessions. It uses the existing `team/` Spring Boot module. The private inbox and publishing app on port 8080 remain separate.

## Start locally

Install Docker with Compose v2 and Node.js 24 or newer. From the repository root, run one of the following.

```sh
node team/start.mjs
```

For optional local AI, use `node team/start.mjs --ai` instead. The first run downloads Ollama and Qwen 2.5 1.5B. Allow several gigabytes of disk space. Open [Orbit](http://127.0.0.1:8090). Stop with `node team/start.mjs --profile ai down` to retain your volumes. Back up the database and `.data/team.env` together.

![An editable goal, template choices and dates in the project planner](assets/orbit-planner.jpg)

## Try it with two people

1. **Create the team.** Register Camille and create **North Pier Studio**. Register Jordan in a private window. In Camille’s window, choose **Members** and add Jordan’s email as a reviewer. Jordan can now select **Refresh workspaces**.
2. **Build the plan.** In **Projects**, select **Hackathon**. The example asks for a three-day event for 200 students with a $5,000 budget. Choose **Preview plan**. Edit the proposed work, assignments, dates, allocations and registration questions. Leave **Create a task for each response** checked. You can save a reusable template without its assignees. Select **Create project**.
3. **Collect a registration.** Choose **Forms → Share link → Create private link**. Open the link in another tab and submit a sample registration. The guest sees only the questions and a confirmation. Each response creates a follow-up task. From the task, **Open form** takes a reviewer to the responses. Approve or reject a response, download CSV and revoke the link when finished.
4. **Coordinate the team.** In **Automations**, add a rule that posts to the general channel when a task completes. Have Jordan finish the follow-up task. Check **Chat** for the message. Discuss a task directly, mention a member with `@`, or turn a message into a task. The board also supports prerequisites, recurring tasks, milestones and a timeline.
5. **Find a decision.** Create a Knowledge note named *Venue agreement* with the sentence “The robotics finals will take place in Cedar Hall.” Ask **Assistant** where the robotics finals will take place. Open the citation, select the passage and create an equipment task. The task links back to the note. Assign it a date and open **Calendar** or **My agenda**.
6. **Check the money.** Record an $850.75 venue deposit in **Finance**. The dashboard shows $4,149.25 remaining. To track reimbursements, choose a payer and participants. Extra cents go to the first participants selected. Monthly expenses are reminders and stay outside actual spending. Record each payment and advance the next date manually.
7. **Review a real document.** Camille opens **Invoice inbox → Upload invoice → Upload sample scan**, changes $1,250 to $1,265 and submits it. Jordan opens **Finance → Project invoices**, links the bill and opens its title. Compare the scan, explain the changed amount and approve. Remaining funds drop to **$2,884.25**. Unlinking reverses the expense and keeps the approval history. See the [invoice walkthrough](team.md) for correction and recovery.
8. **Hand over the project.** Download the report from **Overview** and a calendar snapshot from **Calendar**. **My agenda** combines your open assignments with upcoming events and renewals from other projects in this workspace.

![Project progress, budget, workload and recent activity](assets/orbit.jpg)

[See the planner on a phone](assets/orbit-mobile.jpg) or read the [art direction and generation prompt](orbit-artwork.md).

## What members can do

| Role | Access |
|---|---|
| Workspace member | View shared projects and invoice records. Create projects, work on tasks, chat, edit notes, upload and sign files, record costs and see their own form responses. |
| Reviewer or owner | Also manage automations and guest links, review and export responses, link invoices and decide on another person’s submission. |
| Owner | Also manage membership, recover abandoned invoice drafts and confirm configured Discord posts. |
| Guest with a valid link | Read and submit one form. No project access. |

Only the creator or workspace owner can edit project details. Projects are shared with the whole workspace. Use separate workspaces for groups that need separate access. Compose binds to loopback, so guest links work on the same machine by default. Do not expose the demo to the public internet. Registration is open and email addresses are unverified. Use synthetic data and read the [security notes](../SECURITY.md).

## Files and evidence

Upload a PDF, Word document, PNG, JPEG, UTF-8 text or Markdown file up to 10 MB. PDFs can contain up to 12 pages. Extraction uses English OCR for scans, reads the main text of DOCX files and limits indexed text to 100,000 characters. Review any partial results against the original. Notes hold 50,000 characters. Select up to 3,600 characters for a task or short note.

The library exports plain text in Word or Markdown format. PDF copies can contain selected pages in a new order with a clockwise rotation. Forms, annotations and signature receipts stay with the original. Page selection is unsuitable for redaction.

**Sign file** creates a server-issued Ed25519 receipt for the account and SHA-256 digest. A new key pair is generated on application startup. Existing receipts carry the public key for verification. The signature does not establish legal identity or an independently trusted chain of custody. **Verify a copy** compares bytes locally in a secure browser context.

## AI and connections

- The planner can ask the local model for a project title, tasks and risks. Check the preview. Dates, currency and allocations follow application rules. An unavailable model falls back to built-in plans.
- The assistant searches the current project’s notes, files, tasks, events, costs, budget and linked invoices. With **Use local AI**, Ollama can add related search terms and select passages. The server checks citations against the source text. Unsupported replies fall back to search results. Exact text can still be irrelevant, so read the original. The model cannot approve invoices, publish messages or execute actions.
- GitHub imports an open public issue into a task once per project. Email and Google Calendar links open drafts. The iCal download is a snapshot. These connections do not sync later changes.
- Discord supports copying a report. To enable posting, set `ORBIT_DISCORD_WORKSPACE` to the workspace UUID and `ORBIT_DISCORD_WEBHOOK` to the channel webhook in server configuration. Only that workspace’s owner can confirm a post. Never commit the webhook.

## How the pieces connect

[Spring Security](../team/src/main/java/dev/doc2tex/team/TeamSecurity.java) checks bearer tokens. [ProjectAccess](../team/src/main/java/dev/doc2tex/team/ProjectAccess.java) checks current membership and project ownership by workspace on each request. Members use `/api/workspaces/{workspaceId}/projects`. Guest links use a separate `/api/public/forms/{token}` endpoint with a hashed secret.

| Operation | Consistency and recovery |
|---|---|
| [Create project](../team/src/main/java/dev/doc2tex/team/ProjectController.java) | Preview writes nothing. Creation uses one PostgreSQL transaction. A request UUID makes retries return the existing project. |
| [Automations](../team/src/main/resources/db/migration) | A PostgreSQL trigger processes project activity in the same transaction. Generated messages and tasks cannot start a rule loop. |
| [Edit tasks](../team/src/main/java/dev/doc2tex/team/OrbitWorkController.java) | Revisions reject stale changes. Completing a recurring task creates its successor from the prior due date. |
| [Post approved costs](../team/src/main/java/dev/doc2tex/team/ProjectInvoices.java) | The invoice row is locked during linking and approval. A unique invoice reference prevents duplicate expense entries. Project currency must match. |
| [Extract invoices](team.md#how-a-request-moves-through-the-system) | PostgreSQL stores pending jobs. RabbitMQ carries identifiers. A lease lets another worker recover interrupted work. |
| Refresh views | The active project checks for activity every four seconds, or every twenty seconds in a hidden tab. A connection failure pauses updates. |

The [packaged verification suite](../team/verify.mjs) runs against its own PostgreSQL and RabbitMQ volumes. It checks [cross-feature API behavior](../team/orbit-check.mjs) and drives [the browser workflow](../team/orbit-browser.mjs). See [verification instructions](team.md#verify-the-application). CI runs without a local model or external messaging credentials.
