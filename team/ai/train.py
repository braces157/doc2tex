"""Fit a rank-eight update to Qwen3.5's final MLP on CPU."""
import argparse
import json
from pathlib import Path

import torch
from torch import nn
from torch.nn import functional as F
from safetensors.torch import load_file, save_file
from transformers import AutoConfig, AutoTokenizer
from transformers.models.qwen3_5.modeling_qwen3_5 import Qwen3_5TextModel

from examples import examples, system_instruction

REVISION = "2fc06364715b967f1860aea9cf38778875588b17"
RANK = 8


@torch.no_grad()
def cache_states(folder):
    tokenizer = AutoTokenizer.from_pretrained(folder, local_files_only=True)
    config = AutoConfig.from_pretrained(folder, local_files_only=True).text_config
    # Only look up the input rows we need. Keep the tied embedding matrix memory-mapped.
    config.vocab_size, config.pad_token_id = 1, None
    model = Qwen3_5TextModel(config).eval().requires_grad_(False)
    prefix = "model.language_model."
    weights = load_file(next(folder.glob("*.safetensors")))
    state = {k.removeprefix(prefix): v for k, v in weights.items() if k.startswith(prefix)}
    embedding = state.pop("embed_tokens.weight")
    missing, extra = model.load_state_dict(state, strict=False)
    if missing != ["embed_tokens.weight"] or extra:
        raise ValueError("The checkpoint must match the Qwen3.5-0.8B text model.")
    head = model.layers[-1].mlp.down_proj
    intermediates = {}
    head.register_forward_pre_hook(lambda _, args: intermediates.update(features=args[0]))
    model.norm.register_forward_pre_hook(lambda _, args: intermediates.update(residual=args[0]))
    rows = []
    for prompt, target in examples():
        messages = [{"role": "system", "content": system_instruction()}, {"role": "user", "content": prompt}]
        text = tokenizer.apply_chat_template(messages, tokenize=False, enable_thinking=False, add_generation_prompt=True)
        inputs = tokenizer.encode(text, add_special_tokens=False)
        labels = tokenizer.encode(target + "<|im_end|>", add_special_tokens=False)
        rows.append((torch.tensor(inputs + labels[:-1]), torch.tensor(labels)))
    features, residuals, targets, groups = [], [], [], []
    for start in range(0, len(rows), 4):
        batch = rows[start:start+4]
        ids = nn.utils.rnn.pad_sequence([x for x, _ in batch], batch_first=True)
        model(inputs_embeds=embedding[ids].float(), use_cache=False)
        for n, (x, y) in enumerate(batch):
            # Right padding follows all supervised positions in this causal model.
            positions = slice(len(x)-len(y), len(x))
            features.append(intermediates["features"][n, positions].clone())
            residuals.append(intermediates["residual"][n, positions].clone())
            targets.append(y)
            groups.append(torch.full_like(y, start+n))
        print("Encoded", start+len(batch), "of", len(rows), flush=True)
    return (torch.cat(features), torch.cat(residuals), torch.cat(targets), torch.cat(groups),
            model.norm, embedding, head.weight.detach())


def train(folder, out):
    torch.manual_seed(73)
    torch.set_num_threads(6)
    out.mkdir(parents=True, exist_ok=True)
    x, hidden, y, group, norm, embedding, base = cache_states(folder)
    # Reserve the last person's six examples for checkpoint selection.
    train_idx = torch.where(group < 42)[0]
    valid_idx = torch.where(group >= 42)[0]
    # One full-vocabulary pass finds hard negatives. Reuse this fixed shortlist on CPU.
    with torch.no_grad():
        h = norm(hidden[train_idx])
        top = torch.full((len(h), 32), -torch.inf)
        ids = torch.zeros_like(top, dtype=torch.long)
        for start in range(0, len(embedding), 8192):
            scores = F.linear(h, embedding[start:start+8192].float())
            vals, indexes = scores.topk(32)
            top, order = torch.cat([top, vals], dim=1).topk(32)
            ids = torch.cat([ids, indexes+start], dim=1).gather(1, order)
        vocab = torch.unique(torch.cat([ids.flatten(), y[train_idx]]))
        classifier = embedding[vocab].float()
        labels = torch.searchsorted(vocab, y[train_idx])
    print("Training tokens", len(train_idx), "shortlist", len(vocab), flush=True)

    a = nn.Parameter(torch.randn(RANK, x.shape[-1]) / x.shape[-1]**0.5)
    b = nn.Parameter(torch.zeros(hidden.shape[-1], RANK))
    optimizer = torch.optim.AdamW([a, b], lr=0.003)

    def transformed(positions):
        return norm(hidden[positions] + F.linear(F.linear(x[positions], a), b))

    @torch.no_grad()
    def validation():
        # Validate against every token, including ones omitted from the training shortlist.
        z = transformed(valid_idx)
        true = (z * embedding[y[valid_idx]].float()).sum(dim=1)
        total = torch.full_like(true, -torch.inf)
        for start in range(0, len(embedding), 8192):
            logits = F.linear(z, embedding[start:start+8192].float())
            total = torch.logaddexp(total, logits.logsumexp(dim=1))
        return (total-true).mean().item()

    best = float("inf")
    history = []
    for epoch in range(9):
        if epoch:
            for batch in torch.randperm(len(train_idx)).split(128):
                optimizer.zero_grad()
                logits = F.linear(transformed(train_idx[batch]), classifier)
                loss = F.cross_entropy(logits, labels[batch])
                loss.backward()
                nn.utils.clip_grad_norm_([a,b], 1.0, error_if_nonfinite=True)
                optimizer.step()
        value = validation()
        record = dict(epoch=epoch, validation_nll=value, delta_ratio=((b@a).norm()/base.norm()).item())
        print(json.dumps(record), flush=True)
        history.append(record)
        if epoch and value < best:
            best = value
            save_file({"lora_A": a.detach(), "lora_B": b.detach()}, out/"adapter.safetensors",
                      metadata={"revision": REVISION, "target": "blk.23.ffn_down.weight", "epoch": str(epoch)})
    (out/"training.json").write_text(json.dumps(history, indent=2)+"\n",encoding="utf8")
    if best >= history[0]["validation_nll"]:
        raise RuntimeError("No improvement on validation data. Keep the base model.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    train(args.folder, args.out)
