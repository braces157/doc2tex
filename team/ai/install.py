# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["gguf==0.19.0", "numpy==2.4.6", "safetensors==0.8.0"]
# ///
"""Recreate the local Ollama model without distributing upstream weights."""
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from uuid import uuid4

from merge import BASE_SHA, merge

BASE = "qwen3.5:0.8b-q8_0"
NAME = "orbit-qa:0.8b"
ROOT = Path(__file__).resolve().parents[2]


def execute(*cmd, **kwargs):
    return subprocess.run(["docker", "compose", "--env-file", ".data/team.env", "-f", "compose.team.yaml",
                           "--profile", "ai", "exec", "-T", "ollama", *cmd], cwd=ROOT, check=True, **kwargs)


def show(name):
    return execute("ollama", "show", name, "--modelfile", stdout=subprocess.PIPE).stdout.decode()


def install():
    names = {line.split()[0] for line in execute("ollama", "list", stdout=subprocess.PIPE).stdout.decode().splitlines()[1:]}
    if BASE not in names:
        execute("ollama", "pull", BASE)
    original = "/root/.ollama/models/blobs/sha256-" + BASE_SHA
    config = show(BASE)
    if "FROM " + original not in config.splitlines():
        raise ValueError("Unexpected Ollama base revision. Keep the original model and use --ai.")
    if NAME in names:
        if "sha256-740228d190a5a00557bea67f6522f806fa83eb9e81ae2f57f9286279182339fc" not in show(NAME):
            raise ValueError(f"{NAME} already exists with different weights. Leaving it unchanged.")
        return
    remote = "/tmp/orbit-" + uuid4().hex
    with TemporaryDirectory() as folder:
        source, merged = Path(folder)/"base.gguf", Path(folder)/"tuned.gguf"
        with source.open("wb") as stream:
            execute("cat", original, stdout=stream)
        merge(source, Path(__file__).with_name("orbit-qa.safetensors"), merged)
        try:
            with merged.open("rb") as stream:
                execute("sh", "-c", 'cat > "$1"', "orbit", remote+".gguf", stdin=stream)
            recipe = config.replace(original, remote+".gguf")
            execute("sh", "-c", 'cat > "$1"', "orbit", remote+".model", input=recipe.encode())
            execute("ollama", "create", NAME, "-f", remote+".model")
        finally:
            execute("rm", "-f", remote+".gguf", remote+".model")


if __name__ == "__main__":
    install()
