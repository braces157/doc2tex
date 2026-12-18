"""Shared full-vocabulary evaluation, independent of the training optimizer."""
import argparse
import hashlib
import json
import time
from pathlib import Path

import torch
from transformers import AutoTokenizer, Qwen3_5ForCausalLM

REVISION = "2fc06364715b967f1860aea9cf38778875588b17"
BASE = "Qwen/Qwen3.5-0.8B"
ADAPTER_SHA = "c0e5df66bab12bfa9ab02a0568b801fa66db8c67549d1a38c47bcb1862c49ffa"


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_data(folder, split):
    manifest = json.loads((folder / "manifest.json").read_text())
    info = manifest["splits"][split]
    path, system = folder / (split + ".jsonl"), folder / "system.txt"
    if sha(path) != info["sha256"] or sha(system) != manifest["system_sha256"]:
        raise ValueError("Data or prompt changed since generation")
    rows = [json.loads(line) for line in path.read_text(encoding="utf8").splitlines()]
    if len(rows) != info["count"]:
        raise ValueError("Incomplete split")
    return rows, system.read_text(encoding="utf8")


def tokens(tokenizer, system, row):
    messages = [{"role": "system", "content": system}, {"role": "user", "content": row["prompt"]}]
    prompt = tokenizer.apply_chat_template(messages, tokenize=False, add_generation_prompt=True, enable_thinking=False)
    prefix = tokenizer.encode(prompt, add_special_tokens=False)
    answer = tokenizer.encode(row["target"] + "<|im_end|>", add_special_tokens=False)
    return prefix, answer


def batch_inputs(rows, pad, device, multiple=1):
    # No future padding can affect an earlier target in a causal model.
    seq = [torch.tensor(x + y[:-1]) for x, y in rows]
    ids = torch.nn.utils.rnn.pad_sequence(seq, batch_first=True, padding_value=pad)
    if ids.size(1) % multiple:
        ids = torch.nn.functional.pad(ids, (0, multiple - ids.size(1) % multiple), value=pad)
    pos = [(i, len(x) - 1 + j) for i, (x, y) in enumerate(rows) for j in range(len(y))]
    labels = torch.tensor([t for _, y in rows for t in y])
    return ids.to(device), torch.tensor(pos, device=device).T, labels.to(device)


@torch.no_grad()
def apply_v2(model, path):
    from safetensors.torch import load_file
    if sha(path) != ADAPTER_SHA:
        raise ValueError("Unexpected v2 adapter")
    updates = load_file(path)
    layer = model.model.layers[-1]
    for name, projection in (("attn_output", layer.self_attn.o_proj), ("ffn_gate", layer.mlp.gate_proj),
                             ("ffn_up", layer.mlp.up_proj), ("ffn_down", layer.mlp.down_proj)):
        weight = projection.weight
        weight.copy_(weight.float() + updates[name + ".B"] @ updates[name + ".A"])


def text_model(folder, **kwargs):
    model, info = Qwen3_5ForCausalLM.from_pretrained(folder, local_files_only=True, output_loading_info=True, **kwargs)
    if info["missing_keys"] or info["mismatched_keys"] or info["unexpected_keys"]:
        raise RuntimeError("Unexpected Qwen text weights")
    return model


@torch.inference_mode()
def score(model, tokenizer, data, split, out, batch=8, limit=None, resume_key=None):
    rows, system = read_data(data, split)
    rows = rows[:limit]
    out.mkdir(parents=True, exist_ok=True)
    partial = out / "partial.json"
    key = [resume_key, sha(data / "manifest.json"), split, limit, batch, str(model.dtype), sha(Path(__file__))]
    report = []
    elapsed = 0
    if resume_key and partial.exists():
        prior = json.loads(partial.read_text())
        if prior["key"] != key:
            raise ValueError("Incompatible partial scores. Use a new output directory.")
        report, elapsed = prior["report"], prior["seconds"]
    done = {r["id"] for r in report}
    inputs = [(row, tokens(tokenizer, system, row)) for row in rows if row["id"] not in done]
    inputs.sort(key=lambda entry: sum(map(len, entry[1])))
    model.eval()
    start_time = time.monotonic()
    intel = model.device.type == "xpu"
    for start in range(0, len(inputs), batch):
        group = inputs[start:start + batch]
        ids, (i, j), labels = batch_inputs([pair for _, pair in group], tokenizer.pad_token_id, model.device,
                                           64 if intel else 1)
        hidden = model.model(input_ids=ids, use_cache=False).last_hidden_state[i, j]
        correct = []
        for states, expected in zip(hidden.split(128), labels.split(128)):
            logits = model.lm_head(states.to(model.lm_head.weight.dtype))
            if not torch.isfinite(logits.amax()).item():
                raise ValueError("Non-finite logits")
            correct.extend((logits.argmax(dim=-1) == expected).tolist())
            del logits
        offset = 0
        for row, (_, answer) in group:
            n = len(answer)
            count = sum(correct[offset:offset+n])
            offset += n
            report.append(dict(id=row["id"], lang=row["lang"], kind=row["kind"], mode=row["mode"],
                               tokens=n, correct=count, exact=count == n))
        if start % (batch * 8) == 0:
            if intel:
                torch.xpu.empty_cache()
            if resume_key:
                temp = partial.with_suffix(".tmp")
                temp.write_text(json.dumps(dict(key=key, report=report, seconds=time.monotonic()-start_time+elapsed)))
                temp.replace(partial)
            print(split, len(report), "/", len(rows), flush=True)
    if len(report) != len(rows) or {r["id"] for r in report} != {r["id"] for r in rows}:
        raise ValueError("Invalid or missing scores")
    result = {"examples": len(report), "exact": sum(r["exact"] for r in report),
              "tokens": sum(r["tokens"] for r in report), "correct": sum(r["correct"] for r in report),
              "seconds": round(time.monotonic() - start_time + elapsed, 2), "batch": batch,
              "split": split, "manifest_sha256": sha(data / "manifest.json")}
    with (out / "scores.jsonl").open("w", encoding="utf8", newline="\n") as stream:
        for row in sorted(report, key=lambda r: r["id"]):
            stream.write(json.dumps(row) + "\n")
    return result


if __name__ == "__main__":
    args = argparse.ArgumentParser()
    args.add_argument("base", type=Path)
    args.add_argument("data", type=Path)
    args.add_argument("out", type=Path)
    args.add_argument("--device", choices=["cpu", "cuda", "xpu"], default="cpu")
    args.add_argument("--batch", type=int, default=8)
    args.add_argument("--limit", type=int)
    opts = args.parse_args()
    torch.set_num_threads(6)
    tokenizer = AutoTokenizer.from_pretrained(opts.base, local_files_only=True)
    model = text_model(opts.base, dtype=torch.float32)
    apply_v2(model, Path(__file__).resolve().parents[1] / "orbit-qa-bilingual.safetensors")
    model.to(device=opts.device, dtype=torch.float32 if opts.device == "cpu" else torch.float16)
    results = score(model, tokenizer, opts.data, "test", opts.out, opts.batch, opts.limit, ADAPTER_SHA)
    results.update(model="orbit-qa:bilingual", adapter_sha256=ADAPTER_SHA, device=opts.device,
                   torch=str(torch.__version__), dtype=str(model.dtype), revision=REVISION)
    (opts.out / "summary.json").write_text(json.dumps(results, indent=2) + "\n")
    print(results)
