"""Merge only Orbit's trained projections into a new copy of the pinned Q8_0 model."""
import argparse
import hashlib
from pathlib import Path
import shutil

import gguf
import numpy as np
from safetensors import safe_open

BASE_SHA = '889ea3b9143cdc32146c7d530ce5f3d452ec18069086f6f4167ce9ae72a9691f'
TARGET = 'blk.23.ffn_down.weight'
SHAPES = {"attn_output": (1024, 2048), "ffn_down": (1024, 3584),
          "ffn_gate": (3584, 1024), "ffn_up": (3584, 1024)}


def deltas(adapter):
    with safe_open(adapter, framework="np") as weights:
        target = weights.metadata()["target"]
        if target == TARGET:
            yield TARGET, weights.get_tensor("lora_B") @ weights.get_tensor("lora_A")
            return
        if target != "orbit-bilingual-v2":
            raise ValueError("Unknown adapter target")
        for name, (rows, columns) in SHAPES.items():
            a, b = weights.get_tensor(name+".A"), weights.get_tensor(name+".B")
            if a.shape != (8, columns) or b.shape != (rows, 8):
                raise ValueError("Incorrect dimensions for "+name)
            # A fixed reduction order avoids platform-specific BLAS rounding during installation.
            update = np.zeros((rows, columns), dtype=np.float32)
            for index in range(8):
                update += b[:, index:index+1] * a[index]
            yield f"blk.23.{name}.weight", update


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
