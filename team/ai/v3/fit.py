"""One GPU Orbit QLoRA run, or a small unquantized CPU wiring test."""
import argparse
import gc
import hashlib
import json
import random
import shutil
import time
from importlib.metadata import version
from pathlib import Path

import torch
from filelock import FileLock, Timeout
from peft import PeftModel, LoraConfig, get_peft_model, prepare_model_for_kbit_training, set_peft_model_state_dict
from safetensors.torch import load_file
from transformers import AutoTokenizer, BitsAndBytesConfig

from score import REVISION, BASE, batch_inputs, read_data, score, sha, text_model, tokens

SEED = 157
TARGETS = ["gate_proj", "up_proj", "down_proj", "o_proj"]
BASE_SHA = "04b1c301231dd422b8860db31311ab2721511346a32cb1e079c4c4e5f1fe4696"


def make_model(folder, smoke):
    if smoke:
        model = text_model(folder, dtype=torch.float32)
    else:
        dtype = torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16
        quant = BitsAndBytesConfig(load_in_4bit=True, bnb_4bit_quant_type="nf4",
                                    bnb_4bit_use_double_quant=True, bnb_4bit_compute_dtype=dtype)
        model = text_model(folder, dtype=dtype, quantization_config=quant, device_map={"": 0})
        if not getattr(model, "is_loaded_in_4bit", False):
            raise RuntimeError("Expected a 4-bit base model")
        model = prepare_model_for_kbit_training(model, activation_checkpointing_kwargs={"use_reentrant": False})
    model.config.use_cache = False
    model = get_peft_model(model, LoraConfig(r=8, lora_alpha=16, lora_dropout=0.0, target_modules=TARGETS,
                                             bias="none", task_type="CAUSAL_LM"))
    trainable = [n for n, p in model.named_parameters() if p.requires_grad]
    if len(trainable) != 2 * (24 * 3 + 6) or any("lora_" not in n for n in trainable):
        raise ValueError("Expected only trainable low-rank matrices")
    return model


def write_json(path, obj):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(obj, indent=2, sort_keys=True) + "\n", encoding="utf8")
    tmp.replace(path)


def save(folder, step, model, optimizer, scaler, config):
    # Publish a checkpoint only after both the weights and optimizer have reached disk.
    folder.mkdir(parents=True, exist_ok=True)
    temp = folder / "pending"
    temp.mkdir(exist_ok=True)
    model.save_pretrained(temp, save_embedding_layers=False)
    torch.save({"optimizer": optimizer.state_dict(), "scaler": scaler.state_dict(),
                "cpu_rng": torch.get_rng_state(),
                "cuda_rng": None if config["smoke"] else torch.cuda.get_rng_state()}, temp / "state.pt")
    write_json(temp / "checkpoint.json", {"step": step, "config": config,
               "adapter": sha(temp / "adapter_model.safetensors"), "state": sha(temp / "state.pt")})
    temp.rename(folder / f"step-{step:06d}")
    for old in sorted(folder.glob("step-*"))[:-2]:
        marker = old / "checkpoint.json"
        if marker.is_file() and json.loads(marker.read_text())["config"] == config:
            shutil.rmtree(old)


def restore(folder, model, optimizer, scaler, config):
    meta = json.loads((folder / "checkpoint.json").read_text())
    if meta["config"] != config:
        raise ValueError("The checkpoint belongs to a different run configuration")
    if sha(folder / "adapter_model.safetensors") != meta["adapter"] or sha(folder / "state.pt") != meta["state"]:
        raise ValueError("Incomplete or damaged checkpoint")
    state = torch.load(folder / "state.pt", map_location="cpu", weights_only=True)
    result = set_peft_model_state_dict(model, load_file(folder / "adapter_model.safetensors"))
    if result.unexpected_keys or any("lora_" in k for k in result.missing_keys):
        raise ValueError("Checkpoint has incompatible projections")
    optimizer.load_state_dict(state["optimizer"])
    scaler.load_state_dict(state["scaler"])
    torch.set_rng_state(state["cpu_rng"])
    if not config["smoke"]:
        torch.cuda.set_rng_state(state["cuda_rng"])
    return meta["step"]


def loss_for_batch(base, examples, tokenizer):
    ids, (i, j), labels = batch_inputs(examples, tokenizer.pad_token_id, base.device)
    # Keep the full vocabulary but compute logits only for positions predicting answer tokens.
    h = base.model(input_ids=ids, use_cache=False).last_hidden_state[i, j]
    return torch.nn.functional.cross_entropy(base.lm_head(h).float(), labels, reduction="sum")


def run(args):
    if not args.smoke and not torch.cuda.is_available():
        raise RuntimeError("CUDA required for QLoRA. Use --smoke only to test on CPU.")
    if args.stop_after and not args.smoke:
        raise ValueError("--stop-after is reserved for smoke tests")
    torch.set_num_threads(4)
    torch.manual_seed(SEED)
    with (args.base / "model.safetensors-00001-of-00001.safetensors").open("rb") as weights:
        if hashlib.file_digest(weights, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Base weights differ from the pinned Qwen checkpoint")
    train, system = read_data(args.data, "train")
    if args.smoke:
        train = train[:2]
    micro, accumulation = (1, 1) if args.smoke else (args.batch, args.accumulate)
    batch_size = micro * accumulation
    epochs = 1 if args.smoke else args.epochs
    batches = (len(train) + batch_size - 1) // batch_size
    total = epochs * batches
    out = args.out
    if (out / "results.json").exists():
        raise ValueError("Completed run. Choose another output folder.")
    out.mkdir(exist_ok=True, parents=True)
    checkpoints = sorted((out / "checkpoints").glob("step-*"))
    if args.resume and checkpoints:
        raise ValueError("Use a new output folder to import an external checkpoint")
    resume = args.resume or (checkpoints[-1] if checkpoints else None)
    packages = ["torch", "transformers", "accelerate", "peft", "safetensors"]
    if not args.smoke:
        packages.append("bitsandbytes")
    config = dict(base=BASE, revision=REVISION, base_sha256=BASE_SHA, smoke=args.smoke, seed=SEED, epochs=epochs, micro=micro,
                  accumulation=accumulation, lr=0.0001, steps=total, examples=len(train),
                  quantization="none" if args.smoke else "NF4", rank=8, alpha=16, targets=TARGETS,
                  manifest_sha256=sha(args.data / "manifest.json"),
                  code={name: sha(Path(__file__).with_name(name)) for name in ("fit.py", "score.py")},
                  packages={p: version(p) for p in packages})
    if (out / "config.json").exists() and json.loads((out / "config.json").read_text()) != config:
        raise ValueError("Use a clean output directory after changing settings or data")
    write_json(out / "config.json", config)
    tokenizer = AutoTokenizer.from_pretrained(args.base, local_files_only=True)
    model = make_model(args.base, args.smoke)
    base = model.get_base_model()
    params = [p for p in model.parameters() if p.requires_grad]
    optimizer = torch.optim.AdamW(params, lr=config["lr"])
    fp16 = not args.smoke and not torch.cuda.is_bf16_supported()
    scaler = torch.amp.GradScaler("cuda", enabled=fp16)
    step = restore(resume, model, optimizer, scaler, config) if resume else 0
    if not 0 <= step <= total:
        raise ValueError("Unexpected checkpoint step")
    start_step = step
    log = out / f"metrics-from-{step:06d}.jsonl"
    if log.exists():
        log.rename(out / f"interrupted-{time.time_ns()}.jsonl")
    count = sum(p.numel() for p in params)
    print("Training", count, "parameters from step", step, "of", total, flush=True)
    device = "cpu" if args.smoke else torch.cuda.get_device_name(0)
    if not args.smoke:
        torch.cuda.reset_peak_memory_stats()
    start = time.monotonic()
    model.train()
    for epoch in range(step // batches, epochs):
        order = list(range(len(train)))
        random.Random(SEED + epoch).shuffle(order)
        for index in range(step % batches, batches):
            subset = order[index * batch_size:(index + 1) * batch_size]
            encoded = [tokens(tokenizer, system, train[k]) for k in subset]
            if max(len(x)+len(y) for x, y in encoded) > 1024:
                raise ValueError("Input too long. Never truncate evidence.")
            n = sum(len(y) for _, y in encoded)
            optimizer.zero_grad(set_to_none=True)
            batch_loss = 0.0
            for offset in range(0, len(encoded), micro):
                with torch.autocast("cuda", enabled=not args.smoke, dtype=torch.float16 if fp16 else torch.bfloat16):
                    loss = loss_for_batch(base, encoded[offset:offset+micro], tokenizer)
                if not torch.isfinite(loss):
                    raise ValueError("Non-finite loss")
                scaler.scale(loss/n).backward()
                batch_loss += loss.detach().item()/n
            scaler.unscale_(optimizer)
            norm = torch.nn.utils.clip_grad_norm_(params, 1.0, error_if_nonfinite=not fp16)
            scaler.step(optimizer)
            scaler.update()
            step += 1
            metrics = dict(step=step, epoch=epoch+1, loss=batch_loss, answer_tokens=n,
                           grad_norm=norm.item() if torch.isfinite(norm) else None,
                           elapsed_seconds=round(time.monotonic()-start, 3), resumed_from=start_step)
            with log.open("a", encoding="utf8") as stream:
                stream.write(json.dumps(metrics, allow_nan=False) + "\n")
            if step == 1 or step % 25 == 0 or args.smoke:
                print(metrics, flush=True)
            if step % args.save_every == 0 or step == total or step == args.stop_after:
                save(out / "checkpoints", step, model, optimizer, scaler, config)
            if step == args.stop_after:
                return
    model.save_pretrained(out / "adapter", save_embedding_layers=False)
    results = dict(device=device, trainable=count, resumed_from=start_step, steps=step,
                   training_seconds_this_session=round(time.monotonic()-start, 2),
                   peak_cuda_bytes=0 if args.smoke else torch.cuda.max_memory_allocated(),
                   adapter_sha256=sha(out / "adapter/adapter_model.safetensors"))
    # Reload the saved updates on the original weights. Comparing an NF4 run to FP16 would confound the result.
    del optimizer, params, base, model, scaler
    gc.collect()
    if not args.smoke:
        torch.cuda.empty_cache()
    model = text_model(args.base, dtype=torch.float32)
    base = PeftModel.from_pretrained(model, str(out / "adapter"), is_trainable=False).merge_and_unload(safe_merge=True)
    if not args.smoke:
        base.to(device="cuda", dtype=torch.float16)
    results["evaluation_dtype"] = str(base.dtype)
    for split in ("validation", "test"):
        results[split] = score(base, tokenizer, args.data, split, out / split, micro, 2 if args.smoke else None)
    write_json(out / "results.json", results)
    print(results)


def positive(text):
    if int(text) < 1:
        raise argparse.ArgumentTypeError("Must be positive")
    return int(text)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for name in ("base", "data", "out"):
        parser.add_argument(name, type=Path)
    parser.add_argument("--smoke", action="store_true")
    parser.add_argument("--resume", type=Path)
    parser.add_argument("--batch", type=positive, default=2)
    parser.add_argument("--accumulate", type=positive, default=8)
    parser.add_argument("--epochs", type=positive, default=1)
    parser.add_argument("--save-every", type=positive, default=100)
    parser.add_argument("--stop-after", type=positive)
    opts = parser.parse_args()
    opts.out.mkdir(parents=True, exist_ok=True)
    try:
        with FileLock(str(opts.out / ".training.lock"), timeout=0):
            run(opts)
    except Timeout as error:
        raise SystemExit("Another process is already writing this run.") from error
