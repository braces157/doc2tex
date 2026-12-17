# Orbit

Plan a project, assign work and track spending with your team. Orbit runs on your own machine with Spring Boot, PostgreSQL and RabbitMQ.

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

For local AI, start with `node team/start.mjs --ai`. This downloads Qwen through Ollama. The demo also works with built-in templates and project search.

## Try the hackathon demo

Choose **Hackathon → Preview plan** to organize a three-day event for 200 students on a $5,000 budget. Adjust the dates and assignments, then create the project.

1. **Register a guest.** Share the registration form and submit a test response. Open the follow-up task on the board to see the original response.
2. **Find a decision.** Write a note saying “Meet in Cedar Hall. Bring two projectors.” Search for Cedar Hall in **Assistant**, open the citation and turn the equipment request into a task.
3. **Check the budget.** Record an $850.75 deposit. Have a teammate [review a linked invoice](docs/team.md) for $1,265. Approval brings the remaining budget to **$2,884.25**.

## How it holds up

- Spring Security checks the session and workspace membership on each project request. Removing a member blocks their next request.
- PostgreSQL commits a project and its initial tasks, dates, forms and budget together. A unique invoice reference prevents double counting.
- The [integration suite](team/verify.mjs) stops RabbitMQ during an upload and checks that OCR resumes when the broker returns. It also drives two browser sessions through the [project workflow](team/orbit-browser.mjs).

The default setup listens on loopback. Registration is open and email addresses are unverified. Use synthetic data and review the [security notes](SECURITY.md) before sharing access.

[Original doc2TeX tools and setup](docs/private-workspace.md) · [MIT license](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
