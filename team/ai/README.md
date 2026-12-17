# Orbit QA

Orbit QA is a small, optional fine-tune of [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B). It learns to answer a question with a short quote and a source number. The training data contains fictional project notes. It never reads a workspace database.

## Try it

Install Docker Compose, Node.js 24+ and [uv](https://docs.astral.sh/uv/). From the repository root, run

```sh
node team/start.mjs --tuned
```

The first launch downloads the base model and installs the [saved adapter](orbit-qa.safetensors) into a separate Ollama model. Keep several gigabytes free for the base, temporary files and the merged model. You do not need to run training. Subsequent launches reuse the installed weights. The installer checks for the tested Q8_0 base and stops on an unknown revision.

Open [Orbit](http://127.0.0.1:8090). Save “Malik Chen is responsible for accessibility requests.” in a project note. Under **Assistant**, choose **Use local AI** and ask “Who handles accessibility requests?” Open the numbered citation to check the answer.

The assistant uses `orbit-qa:0.8b` for search terms and answers. Planning and invoice extraction use `qwen3.5:0.8b-q8_0`. The model cannot approve invoices. The existing `node team/start.mjs --ai` command returns to Qwen 2.5. Plain `node team/start.mjs` uses templates and search.

## What changed

The [training script](train.py) freezes the language model and caches the inputs and residuals around the final MLP projection. It trains two rank-eight matrices with 36,864 parameters in total. The loss covers answer tokens only. A fixed shortlist combines training targets with the base model’s top 32 predictions for each training position. Validation uses the full vocabulary.

[The generator](examples.py) produces 48 short examples. They include names, places, times, counts, conflicting details and questions with no supported answer. We trained on 42 and reserved six for checkpoint selection. The validation examples share templates with the training set. Their [loss curve](training.json) measures fit to those templates. Separate HTTP checks below test the exported model.

[The merger](merge.py) checks the upstream file digest, adds the trained update to the last down projection and quantizes just that tensor back to Q8_0. Ollama keeps the original weights intact. The [upstream license](../../LICENSES/qwen3.5.txt) applies to the base model.

## Evaluation

The [HTTP runner](evaluate.mjs) exercises the Spring Boot app with a new account, workspace and synthetic records on each instance. **Use disposable databases only.** The runner creates persistent records in whatever instance you point it at. It never deletes records.

Each set has five plans, five note questions and five invoices. A plan needs an AI response, the expected budget, at least four tasks and a topic match. A question needs an AI answer citing the correct note, with the expected fact in each claim. An invoice needs an accepted AI suggestion and the exact supplier, identifier and total. Search and template fallbacks count as misses. The topic check cannot certify a plan’s quality, and matching a quote does not guarantee that the answer is complete.

Use separate local test servers configured with `TEAM_AI_ENABLED=true`, `TEAM_AI_MODEL` and optionally `TEAM_AI_ASSISTANT_MODEL`. Replace the sample ports with the ports of those test servers.

```sh
node team/ai/evaluate.mjs select 18120 18121
node team/ai/evaluate.mjs test 18121 18122
```

The runner alternates the order of servers between scenarios. It logs each response and reports errors separately. Planning uses temperature 0.2, so individual plans can vary. [Recorded results](results.md) describe the model choices, limitations and observed misses.

## Reproduce the training run

Use Python 3.11 and the repository root. These commands use a CPU build of PyTorch. On Windows, replace `team/target/qa/bin/python` with `team/target/qa/Scripts/python.exe`.

```sh
uv venv --python 3.11 team/target/qa
uv pip install --python team/target/qa torch==2.16.0 --index-url https://download.pytorch.org/whl/cpu
uv pip install --python team/target/qa transformers==5.27.1 huggingface-hub==2.8.0 safetensors==0.8.0 numpy==2.4.6 gguf==0.19.0
team/target/qa/bin/python -c "from huggingface_hub import snapshot_download; snapshot_download('Qwen/Qwen3.5-0.8B', revision='2fc06364715b967f1860aea9cf38778875588b17', local_dir='team/target/q35')"
team/target/qa/bin/python team/ai/train.py team/target/q35 team/target/run
```

The run writes a separate `adapter.safetensors` and `training.json` under `team/target/run`. Keep the released adapter unchanged when experimenting. Use the merger with a new destination and your own Ollama tag to test another checkpoint.

```sh
team/target/qa/bin/python team/ai/merge.py base.gguf team/target/run/adapter.safetensors candidate.gguf
```

Here `base.gguf` is the text blob for the exact Ollama model in [the installer](install.py). Use the upstream Modelfile, replacing only its text blob path with the new file, and keep the projector and prompt settings. The tuned model is intended for short English project notes. Verify names, numbers and dates against the original.
