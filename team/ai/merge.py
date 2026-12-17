"""Apply Orbit's final-layer LoRA to a new copy of the exact Ollama Q8_0 weights."""
import argparse
import hashlib
from pathlib import Path
import shutil

import gguf
import numpy as np
from safetensors import safe_open

BASE_SHA = '889ea3b9143cdc32146c7d530ce5f3d452ec18069086f6f4167ce9ae72a9691f'
TARGET = 'blk.23.ffn_down.weight'


def merge(base, adapter, destination):
    with base.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != BASE_SHA:
            raise ValueError("Wrong base. Use the pinned qwen3.5:0.8b-q8_0 text weights.")
    with safe_open(adapter, framework="np") as weights:
        if weights.metadata()["target"] != TARGET:
            raise ValueError("Adapter targets another layer.")
        a, b = weights.get_tensor("lora_A"), weights.get_tensor("lora_B")
        if a.shape != (8, 3584) or b.shape != (1024, 8):
            raise ValueError("Incorrect adapter dimensions.")
        delta = b @ a
    model = gguf.GGUFReader(str(base))
    tensor = next(t for t in model.tensors if t.name == TARGET)
    if tensor.tensor_type != gguf.GGMLQuantizationType.Q8_0:
        raise ValueError("Expected Q8_0")
    original = gguf.dequantize(tensor.data, tensor.tensor_type)
    merged = gguf.quantize(original + delta, tensor.tensor_type)
    if not np.isfinite(delta).all() or merged.nbytes != tensor.n_bytes or np.array_equal(tensor.data, merged):
        raise ValueError("Invalid or empty update")
    with base.open("rb") as source, destination.open("xb") as output:
        shutil.copyfileobj(source, output)
        output.seek(tensor.data_offset)
        output.write(merged.tobytes())


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    for key in ("base", "adapter", "destination"):
        parser.add_argument(key, type=Path)
    args = parser.parse_args()
    merge(args.base, args.adapter, args.destination)
