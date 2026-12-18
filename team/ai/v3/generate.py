"""Free generation against the installed Ollama model. No questions go to a project database."""
import argparse
import hashlib
import json
import statistics
import subprocess
import time
from pathlib import Path


def sample(rows, per_group=3):
    # Same shuffled, balanced subset for each model. Targets never enter generation.
    counts = {}
    for row in rows:
        key = row["lang"], row["kind"]
        counts[key] = counts.get(key, 0) + 1
        if counts[key] <= per_group:
            yield row


def judge(row, response):
    gold = json.loads(row["target"])["claims"]
    passages = json.loads(row["prompt"])["passages"]
    try:
        claims = json.loads(response)["claims"]
        if not isinstance(claims, list) or len(claims) > 3:
            return "invalid"
        for c in claims:
            source, quote, text = c["source"], c["quote"], c["text"]
            if type(source) is not int or not isinstance(quote, str) or not isinstance(text, str):
                return "invalid"
            if len(quote) < 6 or quote not in passages.get(str(source), "") or not text.strip() or text not in quote:
                return "ungrounded"
    except (KeyError, TypeError, ValueError):
        return "invalid"
    if not gold:
        return "abstained" if not claims else "false_answer"
    if not claims:
        return "missed"
    if len(claims) != 1 or claims[0]["source"] != gold[0]["source"]:
        return "wrong_source"
    return "correct" if claims[0]["text"] == gold[0]["text"] else "wrong_answer"


def summary(outputs):
    from collections import Counter
    return {"count": len(outputs), "verdicts": dict(Counter(r["verdict"] for r in outputs)),
            "median_seconds": round(statistics.median(r["seconds"] for r in outputs), 3)}


def run(data, model, out, per_group):
    java = Path(__file__).resolve().parents[2] / "src/main/java/dev/doc2tex/team/OrbitAssistant.java"
    schema = java.read_text(encoding="utf8").split('CLAIMS = JSON.readTree("""')[1].split('"""')[0]
    system = (data / "system.txt").read_text(encoding="utf8")
    path = data / "test.jsonl"
    manifest = json.loads((data / "manifest.json").read_text())
    if hashlib.sha256(path.read_bytes()).hexdigest() != manifest["splits"]["test"]["sha256"] or (
            hashlib.sha256(system.encode()).hexdigest() != manifest["system_sha256"]):
        raise ValueError("Unexpected prompts")
    rows = [json.loads(line) for line in path.read_text(encoding="utf8").splitlines()]
    out.mkdir(parents=True, exist_ok=True)
    outputs = []
    compose = ["docker", "compose", "--env-file", ".data/team.env", "-f", "compose.team.yaml",
               "--profile", "ai", "exec", "-T", "app", "curl", "-fsS", "--max-time", "60",
               "-H", "Content-Type: application/json", "--data-binary", "@-", "http://ollama:11434/api/generate"]
    with (out / "predictions.jsonl").open("x", encoding="utf8", newline="\n") as stream:
        for row in sample(rows, per_group):
            payload = {"model": model, "system": system, "prompt": row["prompt"], "format": json.loads(schema),
                       "stream": False, "think": False,
                       "options": {"temperature": 0, "num_predict": 384, "num_ctx": 4096, "num_thread": 3}}
            start = time.monotonic()
            reply = json.loads(subprocess.check_output(compose, input=json.dumps(payload).encode()))
            text = reply["response"]
            result = dict(id=row["id"], seconds=round(time.monotonic()-start, 3),
                          verdict=judge(row, text), response=text)
            outputs.append(result)
            stream.write(json.dumps(result, ensure_ascii=False) + "\n")
            stream.flush()
            print(len(outputs), row["id"], result["verdict"], flush=True)
    report = dict(summary(outputs), model=model, per_group=per_group, manifest=manifest["splits"]["test"]["sha256"])
    (out / "generation.json").write_text(json.dumps(report, indent=2) + "\n")
    print(report)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("data", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--model", default="orbit-qa:bilingual")
    parser.add_argument("--per-group", default=3, type=int, choices=range(1, 101))
    options = parser.parse_args()
    run(options.data, options.model, options.out, options.per_group)
