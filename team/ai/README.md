# Orbit QA

Orbit QA is a small, optional fine-tune of [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B). It takes an English or Vietnamese question and numbered passages, then returns an answer, a quotation and a source number. It can also return an empty list when the answer is missing.

[Orbit QA v3 training and evaluation](v3/README.md) · [PEFT adapter](v3/adapter/) · [Run configuration](v3/results/config.json)

## Try it

Install Docker Compose, Node.js 24+ and [uv](https://docs.astral.sh/uv/). From the repository root, run

```sh
node team/start.mjs --tuned
```

Open [Orbit](http://127.0.0.1:8090), create a project and save “Ngọc Anh phụ trách đăng ký.” in a note. Open **Assistant**, check **Use local AI** and ask “Who is responsible for registration?” Open the numbered citation and compare the answer to the original.

| Start command | Planning and invoice suggestions | Project questions |
|---|---|---|
| `node team/start.mjs` | Rules and templates | Keyword search |
| `node team/start.mjs --ai` | Qwen 2.5 1.5B | Same model with hybrid search |
| `node team/start.mjs --tuned` or `--tuned-v3` | Qwen3.5 0.8B Q8_0 | Orbit QA v3 with hybrid search |
| `node team/start.mjs --tuned-v2` | Qwen3.5 0.8B Q8_0 | Orbit QA v2 with hybrid search |

The first tuned launch needs several gigabytes for the base model, temporary files, merged weights and Qwen3 Embedding 0.6B. [The installer](install.py) verifies the base, adapter and merged weights. Subsequent launches reuse the installed tag. Users do not need to train anything or create an AI account.

When you opt in, Orbit combines keyword results with local vector search over up to 48 sampled excerpts. Large documents can have gaps. The answer model receives up to six passages. The server checks source numbers and quotations and displays search results when it cannot substantiate a model response. A real quotation can still be irrelevant or outdated. Verify the original before making a decision.

In **Review actions**, a separate checkbox lets the model suggest up to six source passages for review. Rules handle dates, member matching, rescheduling and impact warnings. The model cannot approve an invoice, apply a task change or send a message.

## Earlier release · Orbit QA v2

The training details below describe v2. For v3, see the [30,000-example run](v3/README.md).

[v2 adapter](https://huggingface.co/braces157/orbit-qa-bilingual) · [v2 dataset](https://huggingface.co/datasets/braces157/orbit-project-qa) · [v2 model card](model-card.md)

[The generator](corpus.py) creates 3,200 training examples, 128 validation examples and 320 test examples. Half of each split is in Vietnamese. They cover names, locations, dates, times, amounts, notice periods, decisions and questions with missing answers. The test questions use separate wording, names and venues. The sentence patterns still overlap. All examples are fictional. Training never reads a workspace database.

[The encoder](encode.py) caches the frozen model’s attention outputs and residual states at positions predicting target tokens. [The trainer](bilingual.py) learns rank-eight updates to the final block’s attention output and feed-forward gate, up and down projections. We trained 135,168 parameters on an Intel Arc 130T GPU over three epochs. The loss uses 87,974 answer tokens per epoch and a shortlist of 8,293 tokens built without validation or test data. Full-vocabulary [validation loss](bilingual-training.json) fell from 0.25058 to 0.00993.

[The merger](merge.py) applies the four updates to a copy of the pinned Ollama text model and requantizes those tensors to Q8_0. The original model stays available. See the [upstream license](../../LICENSES/qwen3.5.txt).

## V2 evaluation

The [320-case test](bilingual-scores.jsonl) measures exact target sequences before quantization. We supplied the correct preceding tokens at each step and checked whether the model ranked the next target token first across its entire vocabulary. Every token of the JSON answer and end marker had to match.

| Checkpoint | English | Vietnamese | Total |
|---|---:|---:|---:|
| Base | 0/160 | 0/160 | 0/320 |
| First adapter | 57/160 | 25/160 | 82/320 |
| Bilingual adapter | 128/160 | 135/160 | 263/320 |

A different but valid JSON format can miss every exact match. This test gives the model its sources and correct prefix. It does not measure retrieval, free generation or real-world accuracy. See the [first-generation experiments](results.md) for the earlier model selection runs.

### What happened in the running app

We ran the packaged Spring Boot service against PostgreSQL, RabbitMQ and local Ollama on three CPUs with a 4 GiB model container. All three runs used the same adapter. The [individual responses](bilingual-live.jsonl) show how changing the application affected the result.

| Run | Note answers | Plans | Invoice suggestions |
|---|---:|---:|---:|
| Initial | 2/5 | 5/5 | 5/5 |
| Require evidence from the document body | 5/5 | 4/5 | 5/5 |
| Match embedding threads to the container CPU limit | 5/5 | 5/5 | 5/5 |

The first run sometimes returned the note heading as the answer. Orbit now keeps headings for retrieval and passes the body to the answer model. We also saw embedding timeouts when Ollama started 14 threads under a three-CPU limit. Setting three threads made cross-language retrieval work on this machine. The planner uses the stock model and its output varies. One plan omitted the requested theme.

The [separate challenge](challenge.mjs) exposed a different failure. The model quoted the old location in both corrected notes. Orbit now shows the complete excerpt for review when it detects common English or Vietnamese change phrases. On the [12-case rerun](challenge-results.jsonl), search retrieved all 12 target notes. Eight answers matched the expected fact and citation. Both corrected notes went to review and both questions with missing facts fell back to search. This rule can miss other wording. Treat dates and amounts as suggestions and check the source.

In a separate live workflow, an English question retrieved the Vietnamese registration owner. After a note edit, a Vietnamese question returned the new owner. The meeting and contract checks both used rule-based fallback when the model did not supply acceptable evidence. They still produced a reviewable task and a calculated notice date. The browser check created a plan, opened the Cedar Hall citation and extracted the sample supplier and invoice number.

### Run the app checks

**Use a disposable local database.** These commands create accounts, projects, notes and invoices and leave them in place. Replace 18126 with the port of a test instance using the tuned configuration.

```sh
node team/ai/live.mjs 18126
node team/ai/live.mjs 18126 --challenge
node team/ai/evaluate.mjs test 18126
```

- [Workflow](live.mjs) checks cross-language search, cache invalidation after editing a note, project isolation, reviewed tasks and a cancellation date.
- [Challenge cases](challenge.mjs) use separately written English and Vietnamese notes with corrections, multiple numbers, missing answers and misleading instructions. A correct answer must cite the right note, contain the expected fact and omit the misleading alternative. We track fallbacks separately. A fallback can also mean a model failure.
- [HTTP evaluation](evaluate.mjs) checks five plans, five note answers and five invoices. Plans require model output, budget, task count and a topic match. Answers require the correct note and expected fact in each claim. Invoices require accepted AI evidence and the exact supplier, identifier and total. Fallbacks count as misses. The prompts have been used during development, so treat these as regression checks.

## Reproduce the training run

The recorded run used Windows and Python 3.11. From the repository root in PowerShell, run

```powershell
uv venv --python 3.11 team/target/qa
$py = "team/target/qa/Scripts/python.exe"
uv pip install --python $py torch==2.16.0 --index-url https://download.pytorch.org/whl/xpu
uv pip install --python $py transformers==5.27.1 numpy==2.4.6 safetensors==0.8.0 gguf==0.19.0 sentencepiece
& $py team/ai/test_corpus.py
& $py team/ai/corpus.py
& $py -c "from huggingface_hub import snapshot_download; snapshot_download('Qwen/Qwen3.5-0.8B', revision='2fc06364715b967f1860aea9cf38778875588b17', local_dir='team/target/q35')"
& $py team/ai/encode.py team/target/q35 team/target/states --device xpu --batch 32
& $py team/ai/bilingual.py team/target/q35 team/target/states team/target/run --device xpu
& $py team/ai/bilingual.py team/target/q35 team/target/states team/target/run --device xpu --evaluate
```

Use the CPU wheel index and `--device cpu` for a CPU run. Use a fresh cache for each model, precision or data change. Hardware and precision can change the scores. The output folder contains `adapter.safetensors`, `training.json` and `scored.jsonl`. Keep the released adapter unchanged when experimenting.

To export your own checkpoint, run `& $py team/ai/merge.py base.gguf team/target/run/adapter.safetensors candidate.gguf`. Supply the exact text blob from the pinned Ollama model in [the installer](install.py). Keep the upstream projector and prompt settings and use a separate Ollama tag.
