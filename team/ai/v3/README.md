# Orbit QA v3

Orbit QA v3 is a bilingual adapter for [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B). We trained it on one Tesla T4 for about 4 hours 31 minutes using 30,000 fictional question-and-passage pairs. All 1,875 updates completed. The [run configuration](results/config.json), [training log](results/metrics-from-000000.jsonl), [evaluation](results/results.json) and [adapter](adapter/) are included.

## Try the Q8 release

Install Docker Compose, Node.js 24+ and uv. From the repository root run `node team/start.mjs --tuned-v3`. To return to v2 run `node team/start.mjs --tuned-v2`. Both commands keep project data and switch only the assistant model. Plans and invoices continue to use stock Qwen3.5. Plain `node team/start.mjs` works without any model.

Open [Orbit](http://127.0.0.1:8090), create a project and upload a text file containing “The deposit was $950. The remaining balance of $1,420 falls due on 2027-08-14.” In **Assistant**, select **Use local AI** and ask “How much do we still owe?” Open the numbered source to check the amount.

## Paired results before quantization

| Exact target sequences | v2 | v3 |
|---|---:|---:|
| English | 259/1,000 | 805/1,000 |
| Vietnamese | 351/1,000 | 862/1,000 |
| Overall | 610/2,000 | 1,667/2,000 |

The [paired comparison](results/comparison.json) shows 1,132 new matches and 75 regressions, including 52 regressions on cancellation notices. Meeting commitments remain the weakest category at 46/200. The validation result was 972/1,000. Test cases use different wording. The evaluator supplies the correct previous tokens. These scores do not measure how often a user will get a correct answer.

## Free generation after Q8 export

We gave both models the same 60 prompts with numbered passages. The [v2 responses](reference/predictions.jsonl) and [v3 responses](results/predictions.jsonl) use the Spring output schema without feeding the model any reference tokens.

| Strict outcome | v2 | v3 |
|---|---:|---:|
| Correct short answer with evidence | 18/43 | 39/43 |
| Empty claims when unsupported | 2/17 | 17/17 |
| Total | 20/60 | 56/60 |

V3’s four misses added words to an otherwise correct time or notice period, such as “09:19 sharp” for “09:19”. We kept the scoring rule unchanged. The sample is small and synthetic. Timing includes Docker overhead and other concurrent work, so these logs cannot establish a speed improvement.

## Uploaded documents

The [document runner](documents.mjs) uploads four fictional English and Vietnamese files to the same project, then asks 16 questions through the packaged Spring Boot API. Correct answers must include the expected fact, avoid misleading alternatives and cite the right file. Twelve questions have an answer. Four ask for facts that the documents omit.

| Same application version | Correct with citation | Incorrect | Missed | Unsupported answers |
|---|---:|---:|---:|---:|
| [v2](results/documents-v2.jsonl) | 9/12 | 1 | 2 | 1/4 |
| [v3](results/documents-v3.jsonl) | 11/12 | 0 | 1 | 0/4 |

For the venue agreement, v2 returned the $950 deposit and v3 gave the remaining balance of $1,420. Neither system retrieved the Vietnamese printing allocation when asked in English. An earlier run produced [two unsupported answers with v2](results/before-v2.jsonl) and [three with v3](results/before-v3.jsonl). For example, v3 gave a purchase-order number when asked who signed an invoice.

We used those errors to add the same checks to both models. Spring falls back to search for obvious mismatches such as a date in place of a duration or an identifier in place of a person. These checks can miss other wording and suppress genuine answers such as multi-word access codes. The rerun measures regression behavior on the same cases. It cannot predict accuracy on new documents. Search fallbacks include unavailable or rejected model responses.

The [12-case note challenge](results/challenge.jsonl) returned eight supported answers, two change notices for review and two search fallbacks on missing facts. A [separate API run](results/workflows.jsonl) passed five plan, five answer and five invoice checks. The [browser test](../browser.mjs) created a hackathon project, opened the cited venue note and checked the supplier, reference and total on a sample bill.

Run these checks only on disposable local instances with the respective model enabled. Each run creates accounts and records. Replace the ports with your test ports.

```sh
node team/ai/live.mjs 18202 --documents
node team/ai/live.mjs 18203 --documents
node team/ai/live.mjs 18203 --challenge
node team/ai/live.mjs 18203
node team/ai/browser.mjs 18203
node team/ai/evaluate.mjs test 18203
```

## Prepare the notebook locally

From the repository root, run these commands with Python 3.11 or newer. They use only the standard library.

```sh
python team/ai/v3/notebook.py
python team/ai/v3/test_phase.py
```

The build writes `team/target/orbit-v3/notebook/orbit-qa-v3.ipynb` and the JSONL splits in `team/target/orbit-v3/data/`. Add `--owner YOUR_KAGGLE_USERNAME` to generate optional private [Kaggle CLI metadata](https://github.com/Kaggle/kaggle-cli/blob/main/docs/kernels_metadata.md). The notebook embeds the generator, model code and current Spring prompt. It can regenerate the examples without the repository. CI rebuilds the splits, verifies source selection, checks the notebook code and recomputes verdicts from archived responses.

## Data contract

Each line includes an ID, question language, category, scenario mode and two JSON strings. The prompt contains the question and numbered excerpts. The target contains one claim with an integer source, a verbatim quote and a short answer from the quote. Missing facts and unresolved disputes have an empty claims array.

| Split | Examples | Unique question strings | English | Vietnamese |
|---|---:|---:|---:|---:|
| Train | 30,000 | 29,064 | 15,000 | 15,000 |
| Validation | 1,000 | 949 | 500 | 500 |
| Test | 2,000 | 1,845 | 1,000 | 1,000 |

[Scenarios](scenarios.py) cover owners, venues, dates, times, budgets, cancellation notices, vendors, invoice identifiers, commitments and missing payments. [The generator](data.py) mixes competing values, archived agreements, corrected notes and misleading instructions. One in five cases asks in the other language. Nineteen percent expect no answer. No project data, account details or uploaded documents enter the corpus.

All 33,000 prompts are distinct. Splits have separate topics, project names and people. Evaluation uses separate question and answer phrasing. The same generator and scenario logic shape all splits, so these are related synthetic cases. They do not establish performance on real documents. The [frozen manifest](reference/manifest.json) binds all three datasets and the production prompt. Keep it fixed when comparing candidates. Changing it requires a separate baseline.

## Where the v2 baseline failed

The frozen sample uses three cases per language and category. The model receives excerpts directly, without retrieval or application fallbacks. Twenty v2 outputs failed the evidence check, including five on unsupported questions.

For example, one question about a meeting cited the cancelled venue. A question about the final payment returned an estimate of $689 even though the transfer was unconfirmed. Prioritize source selection and declining unsupported questions. The model can still return a true sentence that answers the wrong question. Check the real application before promoting any candidate.

The [raw verdict counts](reference/generation.json) come from [the scorer](generate.py). A correct short answer must match exactly, appear in a quote from the right passage and cite that passage. The scorer accepts alternative supporting quote boundaries. It counts malformed replies, wrong citations and unsupported claims as failures. Latency includes local Docker command overhead. The CPU and GPU benchmarks may contend for resources, so the timing is descriptive.

### Two different measurements

The full 2,000-case check scores each target token with the correct preceding tokens and the full vocabulary. Exact match requires every JSON token and the end marker. This measures format and next-token predictions together. Free generation measures the model's own output and uses a different scoring rule. Do not report either figure as end-to-end app accuracy.

The [v2 reference](reference/summary.json) ran on an Intel Arc 130T before Q8 quantization. Its [individual scores](reference/scores.jsonl) include only 5 of 200 meeting commitments and 14 of 200 disputed cases. The previous 320-case corpus used different prompts and distractors, so its score is not comparable.

To repeat free generation, start the [tuned stack](../README.md) and run this from the repository root. The destination must be fresh to preserve previous runs.

```sh
python team/ai/v3/generate.py team/target/orbit-v3/data team/target/orbit-v3/recheck --model orbit-qa:v3
```

## Reproduce training on Kaggle

1. When quota is available, import the built notebook into a private notebook. Choose a CUDA GPU and allow internet access for the pinned dependencies and public Qwen weights. The notebook does not need a Hugging Face write token or a Kaggle token in its cells.
2. Run the notebook. It checks CUDA, the corpus fingerprint and the base weight digest. It trains one epoch with NF4 weights and rank-eight LoRA on the feed-forward projections of all 24 layers and the output projections of the six full-attention layers. The default effective batch is 16. The loss covers answer tokens only. See the [training loop](fit.py) and [PEFT quantization guide](https://huggingface.co/docs/peft/developer_guides/quantization).
3. Save the outputs. `orbit_run` contains configuration, package versions, hashes, per-step JSONL logs, the adapter, checkpoints and evaluation files. Each training segment records its starting step. Logs from interrupted segments are preserved. The trainer saves every 100 steps and at completion, retaining the newest two complete checkpoints.
4. Re-running in the same working directory resumes the latest complete checkpoint. For a fresh session attach the saved output, set `resume` to the desired `step-XXXXXX` folder and start with an empty run directory. Kaggle runtime storage is temporary. A checkpoint survives session loss only when the output was saved. A mismatched configuration or corrupt checkpoint is rejected.
5. The evaluator reloads the saved adapter onto the original checkpoint in FP32 and scores in FP16. Download the output and run `python team/ai/v3/compare.py PATH_TO_ORBIT_RUN`. The comparison pairs cases by ID and reports gains and losses by language, category and scenario. The script rejects smoke runs, missing cases and mismatched data. Use validation for tuning and reserve the test split for a fixed candidate.

The [PEFT config](adapter/adapter_config.json) points to the pinned upstream revision. We replaced the Kaggle cache path with the public model ID and preserved the trained weights byte for byte. [The merger](../merge.py) applies the rank-eight matrices with scale 16/8 to 72 feed-forward and six attention output tensors. It rewrites only these 78 tensors in a copy of the pinned Q8_0 base. [The installer](../install.py) checks the adapter, base and resulting model digests and keeps v2 under a separate tag. The [Apache 2.0 license](../../../LICENSES/qwen3.5.txt) applies to the adapter.

## Verify locally without Kaggle

Use the [v2 setup](../README.md#reproduce-the-training-run) to obtain the pinned checkpoint. For the CPU recovery check, install the CPU build of PyTorch, then install `transformers==5.27.1 peft==0.22.0 accelerate==1.16.0 safetensors==0.8.0`. Run the following in that environment.

```sh
python team/ai/v3/check_recovery.py team/target/q35
```

This check extracts the notebook sources, runs two CPU steps with a restart after the first, repeats the steps uninterrupted and compares adapter bytes. It uses a temporary directory and never runs a full training epoch. It cannot verify CUDA kernels, available GPU memory or Kaggle session persistence.

To repeat the full v2 baseline on an Intel GPU, use the XPU environment from the same setup. Select `--device cpu` and a smaller batch to run on CPU. Partial scores are checkpointed. Reuse the same arguments after interruption.

```sh
python team/ai/v3/score.py team/target/q35 team/target/orbit-v3/data team/target/orbit-v3/recheck-v2 --device xpu --batch 12
python team/ai/v3/compare.py team/ai/v3/results
uv run --script team/ai/test_export.py
```

`compare.py` without arguments reports the archived v2 results. An independently authored set of real, consented examples remains future work.
