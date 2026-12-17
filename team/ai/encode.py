"""Cache causal, teacher-forced states before the final attention output projection."""
import argparse
from pathlib import Path
import json
import hashlib

import torch
from safetensors.torch import load_file, save_file
from transformers import AutoConfig, AutoTokenizer
from transformers.models.qwen3_5.modeling_qwen3_5 import Qwen3_5TextModel

from corpus import records, SPLITS
from examples import system_instruction


def checkpoint(folder):
    config = AutoConfig.from_pretrained(folder, local_files_only=True).text_config
    config.vocab_size, config.pad_token_id = 1, None
    prefix = "model.language_model."
    state = {k.removeprefix(prefix): v for k, v in load_file(next(folder.glob("*.safetensors"))).items()
             if k.startswith(prefix)}
    return config, state


def inputs(tokenizer, entry):
    messages = [{"role": "system", "content": system_instruction()},
                {"role": "user", "content": entry["prompt"]}]
    text = tokenizer.apply_chat_template(messages, tokenize=False, enable_thinking=False, add_generation_prompt=True)
    prompt = tokenizer.encode(text, add_special_tokens=False)
    target = tokenizer.encode(entry["target"] + "<|im_end|>", add_special_tokens=False)
    return torch.tensor(prompt + target[:-1]), torch.tensor(target)


@torch.no_grad()
def encode(folder, out, device, batch_size):
    torch.set_num_threads(6)
    dtype = torch.float32 if device == "cpu" else torch.float16
    print("Encoder:", device, dtype, flush=True)
    tokenizer = AutoTokenizer.from_pretrained(folder, local_files_only=True)
    config, state = checkpoint(folder)
    embed = state.pop("embed_tokens.weight")
    model = Qwen3_5TextModel(config).eval().requires_grad_(False)
    missing, extra = model.load_state_dict(state, strict=False)
    if missing != ["embed_tokens.weight"] or extra:
        raise ValueError("Unexpected checkpoint")
    del state
    model.to(device=device, dtype=dtype)
    layer = model.layers[-1]
    saved = {}
    layer.self_attn.o_proj.register_forward_pre_hook(lambda _, args: saved.update(attn=args[0]))
    layer.post_attention_layernorm.register_forward_pre_hook(lambda _, args: saved.update(residual=args[0]))
    out.mkdir(parents=True, exist_ok=True)
    for split in SPLITS:
        entries = list(records(split))
        digest = hashlib.sha256((system_instruction()+json.dumps(entries)).encode()).hexdigest()
        manifest = out/(split+".sha")
        if manifest.exists() and manifest.read_text() != digest:
            raise ValueError("Cached data changed. Choose a new output folder.")
        manifest.write_text(digest)
        rows = sorted([(i, *inputs(tokenizer, row)) for i,row in enumerate(entries)], key=lambda r: len(r[1]))
        for start in range(0, len(rows), 128):
            path = out/f"{split}-{start:04}.safetensors"
            if path.exists():
                continue
            shard = rows[start:start+128]
            blocks = []
            for offset in range(0, len(shard), batch_size):
                batch = shard[offset:offset+batch_size]
                ids = torch.nn.utils.rnn.pad_sequence([r[1] for r in batch], batch_first=True)
                model(inputs_embeds=embed[ids].to(device=device,dtype=dtype), use_cache=False)
                # Only positions predicting target tokens are retained. Right padding is in their future.
                feats = torch.cat([saved["attn"], saved["residual"]], dim=-1).cpu()
                for n,(i,x,y) in enumerate(batch):
                    blocks.append((feats[n,len(x)-len(y):len(x)].clone(), y, torch.full_like(y,i)))
                if start==0 and offset==0:
                    print("First batch", split, ids.shape, flush=True)
            states, labels, groups = (torch.cat(v) for v in zip(*blocks))
            if not torch.isfinite(states).all():
                raise ValueError("Non-finite hidden states")
            temp = path.with_suffix(".tmp")
            save_file({"states":states.half(),"labels":labels,"groups":groups}, temp)
            temp.replace(path)
            print(split,start+len(shard),"/",len(rows),flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--device", default="cpu", choices=["xpu","cpu","cuda"])
    parser.add_argument("--batch", default=16, type=int)
    args = parser.parse_args()
    encode(args.folder, args.out, args.device, args.batch)
