# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["gguf==0.19.0", "numpy==2.4.6", "safetensors==0.8.0"]
# ///
"""Recreate the local Ollama model without distributing upstream weights."""
import argparse
import hashlib
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from uuid import uuid4

from merge import BASE_SHA, merge

BASE = "qwen3.5:0.8b-q8_0"
MODELS = {
    "bilingual": ("orbit-qa-bilingual.safetensors", "c0e5df66bab12bfa9ab02a0568b801fa66db8c67549d1a38c47bcb1862c49ffa",
                  "3ff72490740e3a35a2803dc30144500a2c2e21da028544493bb399fa915fa8c6"),
    "v3": ("v3/adapter/adapter_model.safetensors", "6f3a3f2a28652c3011ebb7fc088eb946e57a462fb161fb110c16e1991c696dbf",
           "def4de2384127417742a416b01a1012415a6bec8c5fa10b4d69a079aaef5374a"),
}
ROOT = Path(__file__).resolve().parents[2]


def execute(*cmd, **kwargs):
    return subprocess.run(["docker", "compose", "--env-file", ".data/team.env", "-f", "compose.team.yaml",
                           "--profile", "ai", "exec", "-T", "ollama", *cmd], cwd=ROOT, check=True, **kwargs)


def show(name):
    return execute("ollama", "show", name, "--modelfile", stdout=subprocess.PIPE).stdout.decode()


def install(tag):
    name = "orbit-qa:" + tag
    filename, adapter_sha, model_sha = MODELS[tag]
    adapter = Path(__file__).parent / filename
    if hashlib.sha256(adapter.read_bytes()).hexdigest() != adapter_sha:
        raise ValueError("Unexpected Orbit adapter digest")
    names = {line.split()[0] for line in execute("ollama", "list", stdout=subprocess.PIPE).stdout.decode().splitlines()[1:]}
    if BASE not in names:
        execute("ollama", "pull", BASE)
    original = "/root/.ollama/models/blobs/sha256-" + BASE_SHA
    config = show(BASE)
    if "FROM " + original not in config.splitlines():
        raise ValueError("Unexpected Ollama base revision. Keep the original model and use --ai.")
    installed = "FROM /root/.ollama/models/blobs/sha256-" + model_sha
    if name in names:
        if installed not in show(name).splitlines():
            raise ValueError(f"{name} already exists with different weights. Leaving it unchanged.")
        return
    remote = "/tmp/orbit-" + uuid4().hex
    with TemporaryDirectory() as folder:
        source, merged = Path(folder)/"base.gguf", Path(folder)/"tuned.gguf"
        with source.open("wb") as stream:
            execute("cat", original, stdout=stream)
        merge(source, adapter, merged)
        with merged.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != model_sha:
                raise ValueError("Merged weights differ from the verified model")
        try:
            with merged.open("rb") as stream:
                execute("sh", "-c", 'cat > "$1"', "orbit", remote+".gguf", stdin=stream)
            recipe = config.replace(original, remote+".gguf")
            execute("sh", "-c", 'cat > "$1"', "orbit", remote+".model", input=recipe.encode())
            execute("ollama", "create", name, "-f", remote+".model")
            if installed not in show(name).splitlines():
                raise ValueError("Ollama installed unexpected weights")
        finally:
            execute("rm", "-f", remote+".gguf", remote+".model")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--tag", choices=MODELS, default="v3")
    install(parser.parse_args().tag)
