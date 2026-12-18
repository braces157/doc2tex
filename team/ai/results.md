# First-generation Orbit QA evaluation

The two stock models traded places between the selection and final runs. On the final five note questions, Orbit QA returned five supported answers, Qwen 2.5 returned four, and Qwen 3.5 returned three. Keep the tuned mode optional. The gain over the original default was one answer on a small synthetic set.

## Model selection

We ran [five scenarios](evaluate.mjs) against each stock Ollama model before training. The same Spring Boot endpoints handled project creation, question answering and invoice processing. We used the default Qwen 2.5 configuration and disabled thinking on Qwen 3.5 through a temporary local request forwarder to keep the structured response within Orbit’s generation limits.

| Stock model | Plans | Cited answers | Invoices | Total |
|---|---:|---:|---:|---:|
| Qwen 2.5 1.5B | 4/5 | 3/5 | 5/5 | 12/15 |
| Qwen 3.5 0.8B Q8_0 | 4/5 | 4/5 | 5/5 | 13/15 |

We corrected a scoring error in the moving scenario. The substring “cat” matched “application”. We rescored both original outputs with whole words. A topic match still says little about the practicality of the full plan. For example, Qwen 2.5 suggested packing a piano and cats together. Check the output yourself before using a plan.

## After training

The [adapter](orbit-qa.safetensors) was trained on 42 synthetic passages and selected using six validation examples. None of the ten evaluation scenarios were used to fit the weights or select an epoch. We then tested a different set of five scenarios, first with one model handling every task, then with the proposed routing. Those same five examples informed the routing decision, so the final run is a regression check, not an independent estimate of future accuracy.

| Run and configuration | Plans | Cited answers | Invoices | Total |
|---|---:|---:|---:|---:|
| Initial test, stock Qwen 3.5 | 5/5 | 0/5 | 5/5 | 10/15 |
| Initial test, Orbit QA everywhere | 3/5 | 5/5 | 5/5 | 13/15 |
| Final, stock Qwen 2.5 | 5/5 | 4/5 | 5/5 | 14/15 |
| Final, stock Qwen 3.5 | 5/5 | 3/5 | 5/5 | 13/15 |
| Final, Qwen 3.5 with Orbit QA for the assistant | 5/5 | 5/5 | 5/5 | 15/15 |

In the initial test, stock Qwen 3.5 triggered four search fallbacks and gave one note title as an answer. The tuned model triggered two planning fallbacks. We kept the stock model for plans and invoices, fixed the assistant’s JSON field order across JVMs and repeated the checks. The original Qwen 2.5 ran separately against the same final inputs. Every final server sent `think: false` directly to Ollama.

For example, the volunteer note listed 07:15 for volunteers and 09:30 for guests. The tuned assistant returned the volunteer time and cited the note. Stock Qwen 3.5 included the guest time instead. For the laptop count, Qwen 2.5 returned a useful search excerpt, which did not count as an AI answer.

## Evidence and limits

- [105 individual responses](runs.jsonl) include the synthetic output, stage, scenario index, response mode and verdict. All calls completed without HTTP or runner errors. A fallback is recorded as a failed check. See [scoring rules](README.md#run-the-app-checks).
- Each configuration ran once per stage. We alternated server order by scenario for paired runs. The difference between the two stock models was small and varied by input. We did not benchmark throughput or latency.
- The tests used Ollama 0.40.23 on CPU with the Compose limits of three CPUs and 4 GiB of memory, a 4,096-token context and one generation at a time. The stock model IDs were `65ec06548149` and `7c00f78aed0f`.
- The merged text weights have SHA-256 `740228d190a5a00557bea67f6522f806fa83eb9e81ae2f57f9286279182339fc`. Reinstalling from the saved adapter in a fresh model volume produced the same digest.
- The checks cover short English notes and a small range of invoice layouts. They do not establish reliability on long documents, conflicting sources, other languages or financial decisions.
