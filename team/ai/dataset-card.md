---
license: mit
language:
- en
- vi
task_categories:
- question-answering
tags:
- synthetic
- extractive-qa
- bilingual
size_categories:
- 1K<n<10K
configs:
- config_name: default
  data_files:
  - split: train
    path: train.jsonl
  - split: validation
    path: validation.jsonl
  - split: test
    path: test.jsonl
---

# Orbit Project QA

A bilingual collection of short, fictional project notes for testing whether an assistant can answer a question and point to a supporting passage. Orbit is a self-hosted Spring Boot project workspace. Its [generator and checks](https://github.com/braces157/doc2tex/tree/main/team/ai) use a fixed seed.

| Split | English | Vietnamese | Total |
|---|---:|---:|---:|
| Train | 1,600 | 1,600 | 3,200 |
| Validation | 64 | 64 | 128 |
| Test | 160 | 160 | 320 |

Each line has an `id`, `lang`, `kind`, `prompt` and `target`. Parse the last two strings as JSON. The prompt contains a question and numbered passages. The target contains a list of claims. Each claim identifies a source number, an exact quote and an answer copied from it.

The eight categories cover owners, locations, deadlines, times, budgets, cancellation notice periods, decisions and unsupported questions. One in eight examples expects an empty list. Up to two distractor notes accompany a source. The test split uses separate question wording and separate pools of names and venues. Training and validation questions share phrasing. Answer sentence structures are templated across all splits.

All records are programmatically generated from authored patterns. The tests enforce unique prompts, matching source numbers and verbatim evidence. The examples have not been individually reviewed by humans. They contain no user workspace data. Performance on these templates does not establish reliability on real agreements, long documents, noisy OCR or conversations.
