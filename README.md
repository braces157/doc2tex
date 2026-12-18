# Orbit

Turn meeting notes into assigned work, catch deadlines in agreements and see which tasks or expenses put a project at risk. Ask [Orbit QA v3](#local-ai) a question in English or Vietnamese and open the source behind its answer. Orbit also works with AI turned off.

[![A campus hackathon in Orbit, from the first plan and guest registration to a reviewed invoice and updated budget](docs/assets/orbit-demo.png)](docs/orbit.md)

[Walk through the demo](docs/orbit.md) · [Mobile view](docs/assets/orbit-mobile.jpg) · [AI training and results](#how-we-trained-and-tested-v3) · [Architecture](docs/orbit.md#how-the-pieces-connect) · [Integration tests](https://github.com/braces157/doc2tex/actions/workflows/team.yml)

## Quick start

Install Docker with Compose v2 and Node.js 24 or newer.

```sh
git clone https://github.com/braces157/doc2tex.git
cd doc2tex
node team/start.mjs
```

Open [Orbit](http://127.0.0.1:8090), select **Create account** and create a workspace. You become its **Owner**. There’s no default admin password.

### Use the published image

To skip the local Spring Boot and frontend build, pull the [Orbit image](https://github.com/braces157/doc2tex/pkgs/container/doc2tex-orbit) and set `TEAM_IMAGE` in the same terminal. Run these commands from the cloned repository. If you don’t have package access, use the quick start above.

```sh
export TEAM_IMAGE=ghcr.io/braces157/doc2tex-orbit:latest
docker pull "$TEAM_IMAGE"
node team/start.mjs
```

In PowerShell, use `$env:TEAM_IMAGE = 'ghcr.io/braces157/doc2tex-orbit:latest'` and `docker pull $env:TEAM_IMAGE`. For a reproducible deployment, replace `latest` with `sha-<full commit SHA>` from a successful [Orbit run](https://github.com/braces157/doc2tex/actions/workflows/team.yml). The same [AI options](#local-ai) work with this image. Models download separately.

## From meeting to calendar

Open **Assistant → Review actions** and paste these minutes.

```text
Decision: Use the north entrance.
Jordan will prepare name badges by 2027-01-09.
Camille sẽ gửi lịch trình trước ngày 2027-01-08.
```

Select **Preview actions**. Orbit separates the decision from the two commitments. Check each quote, choose owners from your team and apply just the tasks you want. The board and calendar update together. You can copy a team update without sending anything.

- **Check a renewal.** In **Document obligations**, try “Cancel in writing 30 days before renewal on 2027-06-15.” Verify the proposed May 16 deadline against the agreement.
- **Cover an absence.** In **Reschedule tasks**, try “Move Jordan’s unfinished tasks to next week.” Use a teammate’s exact name. Check the seven-day shifts and any affected prerequisites before applying.
- **Spot a risk.** Open **Overview** to find overdue work, scheduling conflicts and overspending. Follow a warning to the task or budget it came from.

[See the review screen](docs/assets/orbit-actions.jpg) · [Try the full workflow](docs/orbit.md#review-a-change)

## Local AI

**How much do we still owe Lakeside Arts?** The agreement lists a $950 deposit and a $1,420 balance. In our [document test](team/ai/v3/results/documents-v3.jsonl), Orbit QA v3 answered **$1,420** and cited the agreement. When asked for the loading gate code, Orbit showed the passage saying the venue would issue it on arrival.

We fine-tuned **Qwen3.5 0.8B** to answer questions about project records in English and Vietnamese. To try v3, follow the [quick start](#quick-start), install [uv](https://docs.astral.sh/uv/) and run this from the repository root.

```sh
node team/start.mjs --tuned
```

[Model on Hugging Face](https://huggingface.co/braces157/orbit-qa-v3) · [Browse the bilingual dataset](https://huggingface.co/datasets/braces157/orbit-project-qa-v3) · [Benchmark files](https://huggingface.co/braces157/orbit-qa-v3/tree/main/evaluation)

The first launch downloads the base model and Qwen3 Embedding 0.6B, then installs our [11 MB adapter](team/ai/v3/adapter/) as a separate Ollama model. Allow several gigabytes of disk space. Inference runs on the machine hosting Orbit. You don’t need a Kaggle account, API key or subscription.

| Start command | Project questions | Plans and invoice suggestions |
|---|---|---|
| `node team/start.mjs` | Keyword search | Templates and rules |
| `node team/start.mjs --ai` | Qwen 2.5 1.5B | Qwen 2.5 1.5B |
| `node team/start.mjs --tuned` | Orbit QA v3 | Stock Qwen3.5 0.8B |
| `node team/start.mjs --tuned-v2` | Orbit QA v2 | Stock Qwen3.5 0.8B |

### Try it in a project

Open **Knowledge → New note**, name it *Venue agreement* and save this text.

> The robotics finals will take place in Cedar Hall. Doors open at noon.

In **Assistant**, check **Use local AI** and ask “Where will the robotics finals take place?” Select **1** beside the answer to open the note and verify it.

![Orbit answers “Cedar Hall” and shows the matching passage from the venue agreement](docs/assets/orbit-local-ai.png)

- **Search across languages.** Save “Ngọc Anh phụ trách đăng ký.” in another note. Ask “Who is responsible for registration?” and open the citation to check the name.
- **Review commitments.** Paste the [sample minutes](#from-meeting-to-calendar) into **Review actions** and check **Use local AI for actions**. Compare each proposed task with its source before applying it.
- **Draft a plan.** Choose **Hackathon**, check **Use local AI for tasks and risks** and select **Preview plan**. Edit the suggested tasks before creating the project.
- **Check a bill.** Upload [this sample invoice](team/examples/supplier.txt) in **Invoice inbox**. AI can suggest a missing supplier or invoice number. Look for `+AI` and compare the fields with the original. A teammate still reviews the bill.

### How Spring Boot checks an answer

1. **Find evidence.** Spring checks workspace membership and limits [search](team/src/main/java/dev/doc2tex/team/OrbitSearch.java) to the current project. With local AI selected, it combines keyword matches with [semantic search](team/src/main/java/dev/doc2tex/team/OrbitEmbeddings.java) over up to 48 sampled excerpts from notes, files, tasks, events, costs, budgets and linked invoices.
2. **Check the citation.** The [assistant](team/src/main/java/dev/doc2tex/team/OrbitAssistant.java) sends up to six numbered passages to Ollama. It asks for a short answer, a quote and a source number. Spring checks that the quote appears in the cited passage. If the model is unavailable or the evidence fails validation, Orbit falls back to search.
3. **Review changes.** The model can suggest passages for review. Spring calculates dates and checks permissions and revisions when you [apply selected changes](team/src/main/java/dev/doc2tex/team/OrbitActionController.java). The model cannot approve invoices or send team messages.

### How we trained and tested v3

We wrote a [dataset generator](team/ai/v3/data.py) for fictional business records, including corrected schedules, conflicting quotes and missing facts. Training used **30,000 examples**, evenly split between English and Vietnamese. No workspace records went into training.

We used QLoRA to train 2.8 million parameters across all 24 transformer blocks on a Kaggle Tesla T4. One pass took about 4½ hours. The [installer](team/ai/install.py) verifies the model files and merges the trained updates into a separate 8-bit copy for local use.

| What we checked | v2 | v3 |
|---|---:|---:|
| [Uploaded files](team/ai/v3/README.md#uploaded-documents) · correct fact and file citation | 9/12 | 11/12 |
| [Uploaded files](team/ai/v3/README.md#uploaded-documents) · fell back to search when the fact was missing | 3/4 | 4/4 |
| [Model given the passages](team/ai/v3/README.md#free-generation-after-q8-export) · exact answer with evidence or correctly declined | 20/60 | 56/60 |

**Where it still struggles.** Both versions missed an English question about a printing budget recorded in Vietnamese. A genuine quote can also refer to an outdated decision. Check the source before acting on a deadline or amount. We used these fictional documents to improve the app’s checks, so the results describe these cases only.

The [2,000-case benchmark](team/ai/v3/README.md#paired-results-before-quantization) measures a different skill. Given the correct preceding tokens at each step, v3 matched 1,667 complete JSON targets. Meeting commitments were the weakest category at 46/200. The live checks above let the model generate the answer on its own.

[Reproduce the Kaggle run](team/ai/v3/README.md#reproduce-training-on-kaggle) · [Training code](team/ai/v3/fit.py) · [Training log](team/ai/v3/results/metrics-from-000000.jsonl) · [Per-category results](team/ai/v3/results/comparison.json)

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
