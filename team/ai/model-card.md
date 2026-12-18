---
base_model: Qwen/Qwen3.5-0.8B
datasets:
- braces157/orbit-project-qa
language:
- en
- vi
license: apache-2.0
tags:
- lora
- extractive-qa
- bilingual
---

# Orbit QA bilingual

A small LoRA adapter for answering English and Vietnamese questions about project notes. Given a question and numbered excerpts, the model should copy a short answer, quote the supporting sentence and identify the source. Unsupported questions should return an empty list of claims. [Orbit](https://github.com/braces157/doc2tex) checks quotations against the excerpts before displaying answers.

## Use with Orbit

Install Docker Compose, Node.js 24+ and uv. In the Orbit repository run `node team/start.mjs --tuned-v2`. The repository includes the same adapter as this release. Ollama downloads the base model separately. Orbit's [installer and merger](https://github.com/braces157/doc2tex/tree/main/team/ai) apply the update to a copy of the pinned Q8_0 text weights. This custom safetensors layout requires the supplied merger. It has no PEFT configuration and cannot run alone.

## Training and evaluation

We froze Qwen3.5-0.8B at revision `2fc06364715b967f1860aea9cf38778875588b17`. We trained rank-8 updates to the attention output and feed-forward gate, up and down projections of the last transformer block. Training used 135,168 parameters, three epochs, cached activations and a reduced training vocabulary on an Intel Arc 130T GPU. Checkpoint selection used full-vocabulary loss on 128 validation examples. All 3,200 training examples are synthetic. No workspace records entered training.

| Exact target sequences | English | Vietnamese | Total |
|---|---:|---:|---:|
| Base | 0/160 | 0/160 | 0/320 |
| First adapter | 57/160 | 25/160 | 82/320 |
| Bilingual adapter | 128/160 | 135/160 | 263/320 |

Each prediction received the correct preceding tokens. Every token in the target JSON and end marker had to be the most likely choice over the full vocabulary. This strict test measures format and content together. It uses the original checkpoint before the Q8 merge. It does not measure live answer accuracy. A different valid JSON serialization can fail. Test questions use held-out wording, but the synthetic templates resemble training and supply the passages directly.

Check the [dataset](https://huggingface.co/datasets/braces157/orbit-project-qa), individual results in `bilingual-scores.jsonl` and [reproduction guide](https://github.com/braces157/doc2tex/blob/main/team/ai/README.md). The adapter may quote an irrelevant fact or miss a deadline. Check the source before acting. The adapter has no training for autonomous actions, legal interpretation or invoice approval.

Adapter SHA-256 is `c0e5df66bab12bfa9ab02a0568b801fa66db8c67549d1a38c47bcb1862c49ffa`. The adapter is released under Apache 2.0.
