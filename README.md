# Orbit

Plan a project, assign work and track spending with your team. Ask [local AI](#local-ai) a question about your files and open the source behind the answer.

[![A campus hackathon in Orbit, from the first plan and guest registration to a reviewed invoice and updated budget](docs/assets/orbit-demo.png)](docs/orbit.md)

[Walk through the demo](docs/orbit.md) · [Mobile view](docs/assets/orbit-mobile.jpg) · [Architecture](docs/orbit.md#how-the-pieces-connect) · [Integration tests](https://github.com/braces157/doc2tex/actions/workflows/team.yml)

## Quick start

Install Docker with Compose v2 and Node.js 24 or newer.

```sh
git clone https://github.com/braces157/doc2tex.git
cd doc2tex
node team/start.mjs
```

Open [Orbit](http://127.0.0.1:8090), select **Create account** and create a workspace. You become its **Owner**. There’s no default admin password.

## Local AI

To turn on AI, follow the [quick start](#quick-start) and use this command to start Orbit.

```sh
node team/start.mjs --ai
```

The first run downloads a small model (Qwen 2.5 1.5B) through Ollama. It runs on your computer. You don’t need an API key or a subscription.

To try [Orbit’s fine-tuned assistant](team/ai/README.md), install [uv](https://docs.astral.sh/uv/) and run `node team/start.mjs --tuned`. This optional mode uses Qwen 3.5 for plans and invoices and a version trained on synthetic project notes for questions. Use `--ai` to switch back.

**Try asking about a venue.** In a project, open **Knowledge → New note**, name it *Venue agreement* and save this text.

> The robotics finals will take place in Cedar Hall. Doors open at noon.

In **Assistant**, check **Use local AI** and ask “Where will the robotics finals take place?” In this demo, Orbit answered **Cedar Hall**. Select **1** to open the note and check the answer.

![Orbit answers “Cedar Hall” and shows the matching passage from the venue agreement](docs/assets/orbit-local-ai.png)

- **Draft a plan.** Choose **Hackathon**, leave **Use local AI for tasks and risks** checked and select **Preview plan**. Edit the suggested tasks before creating the project.
- **Check a bill.** Upload [this sample invoice](team/examples/supplier.txt) in **Invoice inbox**. AI can suggest a missing supplier or invoice number. Look for `+AI` and compare the fields with the original. A teammate still reviews the bill.

If the model is unavailable, Orbit uses built-in plans and shows matching passages from your project.

## Try the hackathon demo

Choose **Hackathon → Preview plan** to organize a three-day event for 200 students on a $5,000 budget. Adjust the dates and assignments, then create the project.

1. **Register a guest.** Share the registration form and submit a test response. Open the follow-up task on the board to see the original response.
2. **Find a decision.** Write a note saying “Meet in Cedar Hall. Bring two projectors.” Search for Cedar Hall in **Assistant**, open the citation and turn the equipment request into a task.
3. **Check the budget.** Record an $850.75 deposit. Have a teammate [review a linked invoice](docs/team.md) for $1,265. Approval brings the remaining budget to **$2,884.25**.

## How it works

Orbit runs on Spring Boot, PostgreSQL and RabbitMQ.

- Spring Security checks the session and workspace membership on each project request. Removing a member blocks their next request.
- PostgreSQL commits a project and its initial tasks, dates, forms and budget together. A unique invoice reference prevents double counting.
- The [integration suite](team/verify.mjs) stops RabbitMQ during an upload and checks that OCR resumes when the broker returns. It also drives two browser sessions through the [project workflow](team/orbit-browser.mjs).

The default setup listens on loopback. Registration is open and email addresses are unverified. Use synthetic data and review the [security notes](SECURITY.md) before sharing access.

[Original doc2TeX tools and setup](docs/private-workspace.md) · [MIT license](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
