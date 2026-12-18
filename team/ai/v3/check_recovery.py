"""Run two local CPU steps with and without a restart. Uses a disposable output directory."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

from notebook import assemble

def check(base, work):
    book = json.loads(assemble(work).read_text(encoding="utf8"))
    src = work / "source"
    src.mkdir()
    ns = {"src": src, "root": work, "sys": sys}
    for cell in book["cells"]:
        if cell["id"] in ("scenarios", "data", "score", "fit", "data-check"):
            exec("".join(cell["source"]), ns)
    env = {**os.environ, "HF_HUB_OFFLINE": "1", "CUDA_VISIBLE_DEVICES": "", "TOKENIZERS_PARALLELISM": "false"}

    def fit(out, *args):
        subprocess.run([sys.executable, str(src / "fit.py"), str(base), str(work / "corpus"),
                        str(out), "--smoke", *args], env=env, check=True)

    first, restarted, uninterrupted = (work / name for name in ("first", "restarted", "uninterrupted"))
    fit(first, "--stop-after", "1")
    checkpoint = first / "checkpoints/step-000001"
    if not (checkpoint / "checkpoint.json").exists() or (first / "results.json").exists():
        raise AssertionError("Unexpected interruption state")
    fit(restarted, "--resume", str(checkpoint))
    fit(uninterrupted)
    a, b = [json.loads((run / "results.json").read_text()) for run in (restarted, uninterrupted)]
    if a["steps"] != 2 or a["resumed_from"] != 1 or b["resumed_from"] != 0:
        raise AssertionError("Wrong resume position")
    if a["adapter_sha256"] != b["adapter_sha256"]:
        raise AssertionError("Restarted training diverged")
    if a["adapter_sha256"] == json.loads((checkpoint / "checkpoint.json").read_text())["adapter"]:
        raise AssertionError("Training did not update the adapter")
    for split in ("validation", "test"):
        if a[split]["examples"] != 2 or a[split]["correct"] != b[split]["correct"]:
            raise AssertionError("Unexpected evaluation results")
    print("PASS. Restart and uninterrupted CPU runs produced identical adapter bytes.", a["adapter_sha256"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("base", type=Path)
    args = parser.parse_args()
    with TemporaryDirectory(prefix="orbit-resume-") as tmp:
        check(args.base.resolve(), Path(tmp))
