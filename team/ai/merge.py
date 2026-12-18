"""Merge only Orbit's trained projections into a new copy of the pinned Q8_0 model."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil

import gguf
import numpy as np
from safetensors import safe_open

BASE_SHA = '889ea3b9143cdc32146c7d530ce5f3d452ec18069086f6f4167ce9ae72a9691f'
TARGET = 'blk.23.ffn_down.weight'
SHAPES = {"attn_output": (1024, 2048), "ffn_down": (1024, 3584),
          "ffn_gate": (3584, 1024), "ffn_up": (3584, 1024)}


PROJECTIONS = {"ffn_down": "mlp.down_proj", "ffn_gate": "mlp.gate_proj",
               "ffn_up": "mlp.up_proj", "attn_output": "self_attn.o_proj"}


def update(weights, name, a_key, b_key, scale):
    rows, columns = SHAPES[name]
    a, b = weights.get_tensor(a_key), weights.get_tensor(b_key)
    if a.shape != (8, columns) or b.shape != (rows, 8):
        raise ValueError("Incorrect dimensions for " + name)
    # A fixed reduction order avoids platform-specific BLAS rounding during installation.
    delta = np.zeros((rows, columns), dtype=np.float32)
    for index in range(8):
        delta += b[:, index:index+1] * a[index]
    delta *= scale
    return delta


def v3_deltas(weights, config):
    if (config.get("peft_type") != "LORA" or config.get("r") != 8 or config.get("lora_alpha") != 16
            or config.get("base_model_name_or_path") != "Qwen/Qwen3.5-0.8B"
            or config.get("revision") != "2fc06364715b967f1860aea9cf38778875588b17"
            or any(config.get(k) for k in ("use_dora", "use_rslora", "fan_in_fan_out", "rank_pattern", "alpha_pattern"))):
        raise ValueError("Expected the Orbit QA v3 PEFT configuration")
    pairs = {}
    for layer in range(24):
        for name, module in PROJECTIONS.items():
            if name == "attn_output" and layer % 4 != 3:
                continue
            prefix = f"base_model.model.model.layers.{layer}.{module}"
            pairs[layer, name] = (prefix + ".lora_A.weight", prefix + ".lora_B.weight")
    if set(weights.keys()) != {key for pair in pairs.values() for key in pair}:
        raise ValueError("Missing or unexpected v3 projection")
    for (layer, name), (a, b) in pairs.items():
        yield f"blk.{layer}.{name}.weight", update(weights, name, a, b, config["lora_alpha"] / config["r"])


def deltas(adapter):
    with safe_open(adapter, framework="np") as weights:
        metadata = weights.metadata() or {}
        if metadata.get("format") == "pt":
            config = json.loads(adapter.with_name("adapter_config.json").read_text(encoding="utf8"))
            yield from v3_deltas(weights, config)
            return
        target = metadata.get("target")
        if target == TARGET:
            yield TARGET, weights.get_tensor("lora_B") @ weights.get_tensor("lora_A")
            return
        if target != "orbit-bilingual-v2":
            raise ValueError("Unknown adapter target")
        for name in SHAPES:
            yield f"blk.23.{name}.weight", update(weights, name, name+".A", name+".B", 1)


def merge(base, adapter, destination):
    with base.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Wrong base. Use the pinned qwen3.5:0.8b-q8_0 text weights.")
    model = gguf.GGUFReader(str(base))
    patches = {}
    for name, delta in deltas(adapter):
        tensor = next(t for t in model.tensors if t.name == name)
        if tensor.tensor_type != gguf.GGMLQuantizationType.Q8_0:
            raise ValueError("Expected Q8_0")
        original = gguf.dequantize(tensor.data, tensor.tensor_type)
        if original.shape != delta.shape or not np.isfinite(delta).all():
            raise ValueError("Invalid update for "+name)
        merged = gguf.quantize(original + delta, tensor.tensor_type)
        if merged.nbytes != tensor.n_bytes or np.array_equal(tensor.data, merged):
            raise ValueError("Missing update for "+name)
        patches[tensor.data_offset] = merged.tobytes()
    with base.open("rb") as source, destination.open("xb") as output:
        shutil.copyfileobj(source, output)
        for offset, data in patches.items():
            output.seek(offset)
            output.write(data)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for key in ("base", "adapter", "destination"):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    merge(args.base, args.adapter, args.destination)
