"""Assemble a self-contained Kaggle notebook. This command never uploads or starts a kernel."""
import argparse
import json
import re
import sys
from pathlib import Path

from data import build, digest

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from examples import system_instruction

FILES = ("scenarios.py", "data.py", "score.py", "fit.py")
TITLE = "Orbit QA v3"
SLUG = "orbit-qa-v3"


def cell(key, content, markdown=False):
    block = dict(id=key, cell_type="markdown" if markdown else "code",
                 metadata={}, source=content.strip().splitlines(keepends=True))
    if not markdown:
        block.update(execution_count=None, outputs=[])
    return block


def assemble(out, owner=None):
    if owner and not re.fullmatch("[a-zA-Z0-9_-]+", owner):
        raise ValueError("Invalid Kaggle username")
    system = system_instruction()
    manifest = build(out / "data", system)
    if manifest != json.loads((HERE / "reference/manifest.json").read_text()):
        raise ValueError("The generated corpus no longer matches the benchmark")
    fingerprint = digest(out / "data/manifest.json")
    bundle = out / "notebook"
    bundle.mkdir(parents=True, exist_ok=True)
    cells = [cell("intro", """# Orbit QA v3
This notebook builds synthetic project notes locally, fits a multi-layer adapter and evaluates it.
It requires a CUDA GPU, internet for packages and the public base model, and available Kaggle quota.
No credentials or project records are embedded. Running the training cell uses GPU time.
Save the notebook outputs to retain checkpoints between sessions.""", True),
             cell("settings", """
from pathlib import Path
import json, subprocess, sys
import os
os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
root = Path("/kaggle/working")
src = root / "orbit_source"
src.mkdir(exist_ok=True, parents=True)
run = root / "orbit_run"
# For a new session, point this at a saved step directory attached as a Kaggle input.
resume = None
"""),
             cell("packages", """
import torch
if not torch.cuda.is_available():
    raise RuntimeError("Select a GPU accelerator before training.")
print(torch.cuda.get_device_name(0))
subprocess.run([sys.executable, "-m", "pip", "install", "--quiet",
                "torch==" + torch.__version__.split("+")[0],
                "transformers==5.27.1", "peft==0.22.0", "accelerate==1.16.0",
                "safetensors==0.8.0", "bitsandbytes==0.51.0", "filelock"], check=True)
""")]
    for name in FILES:
        content = (HERE / name).read_text(encoding="utf8")
        if "'''" in content:
            raise ValueError(f"Cannot embed triple single quotes in {name}")
        cells.append(cell(name[:-3], f"(src / {name!r}).write_bytes(r'''{content}'''.encode('utf8'))"))
    cells.extend([cell("data-check", f"""
import hashlib
sys.path.insert(0, str(src))
from data import build
manifest = build(root / "corpus", {system!r})
expected = "{fingerprint}"
if hashlib.sha256((root / "corpus/manifest.json").read_bytes()).hexdigest() != expected:
    raise ValueError("The training data differs from the local reference")
print(manifest)
"""),
                  cell("model", """
from huggingface_hub import snapshot_download
from score import BASE, REVISION
base = Path(snapshot_download(BASE, revision=REVISION, allow_patterns=[
    "*.safetensors", "*.json", "*.jinja", "merges.txt", "LICENSE"
]))
"""),
                  cell("checkpoint-note", """## Run one training experiment
The default is one pass over 30,000 cases. Each optimizer update uses 16 examples.
The trainer automatically resumes from the newest complete checkpoint in this working directory.
If you interrupt a session, save the outputs before closing it. A fresh session only has access
to saved outputs that you attach. A successful run writes the adapter and a separate score for each test case.""", True),
                  cell("training", """
cmd = [sys.executable, "-u", str(src / "fit.py"), str(base), str(root / "corpus"), str(run)]
if resume:
    cmd.extend(["--resume", str(resume)])
subprocess.run(cmd, check=True)
"""),
                  cell("report", """
results = json.loads((run / "results.json").read_text())
print(json.dumps(results, indent=2))
print("Teacher-forced token sequences. Recheck free generation before deploying.")
print("Preserve orbit_run for the adapter, metrics and two most recent checkpoints.")
""")])
    notebook = {"cells": cells, "nbformat": 4, "nbformat_minor": 5,
                "metadata": {"kernelspec": {"display_name": "Python 3", "language": "python", "name": "python3"}}}
    path = bundle / (SLUG + ".ipynb")
    path.write_bytes((json.dumps(notebook, ensure_ascii=False, indent=1) + "\n").encode())
    if owner:
        metadata = {"id": owner + "/" + SLUG, "title": TITLE, "code_file": path.name,
                    "language": "python", "kernel_type": "notebook", "is_private": True,
                    "enable_gpu": True, "enable_internet": True,
                    "dataset_sources": [], "competition_sources": [], "kernel_sources": []}
        (bundle / "kernel-metadata.json").write_text(json.dumps(metadata, indent=2) + "\n")
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=HERE.parents[1] / "target/orbit-v3")
    parser.add_argument("--owner", help="Optionally generate private Kaggle CLI metadata for this username")
    args = parser.parse_args()
    print(assemble(args.out, args.owner))
