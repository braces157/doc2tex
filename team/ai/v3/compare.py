"""Pair exact sequence scores by case ID. Reject incomplete runs and smoke results."""
import argparse
import json
from collections import Counter
from pathlib import Path

from data import digest, records

REFERENCE = Path(__file__).resolve().parent / "reference"


def read_scores(path, info, expected, split="test"):
    if info["manifest_sha256"] != digest(REFERENCE / "manifest.json") or info["split"] != split:
        raise ValueError("Dataset fingerprint or split mismatch")
    by_id = {}
    for line in path.read_text(encoding="utf8").splitlines():
        row = json.loads(line)
        key = row["id"]
        if key in by_id or key not in expected:
            raise ValueError("Unexpected or duplicated case " + key)
        if any(row[k] != expected[key][k] for k in ("lang", "kind", "mode")):
            raise ValueError("Incorrect case metadata")
        if (row["tokens"] <= 0 or not 0 <= row["correct"] <= row["tokens"]
                or row["exact"] is not (row["tokens"] == row["correct"])):
            raise ValueError("Invalid token scores")
        by_id[key] = row
    if by_id.keys() != expected.keys() or info["examples"] != len(expected):
        raise ValueError("Incomplete test run")
    for name in ("exact", "tokens", "correct"):
        if sum(row[name] for row in by_id.values()) != info[name]:
            raise ValueError("Mismatch between case scores and " + name)
    return by_id


def comparison(candidate=None):
    expected = {row["id"]: row for row in records("test")}
    info = json.loads((REFERENCE / "summary.json").read_text())
    baseline = read_scores(REFERENCE / "scores.jsonl", info, expected)
    current = {}
    if candidate:
        config = json.loads((candidate / "config.json").read_text())
        results = json.loads((candidate / "results.json").read_text())
        if config["smoke"] or config["revision"] != info["revision"] or results["evaluation_dtype"] != info["dtype"]:
            raise ValueError("Not a comparable full run")
        current = read_scores(candidate / "test/scores.jsonl", results["test"], expected)
    groups = {}
    for key, row in baseline.items():
        other = current.get(key)
        if other and row["tokens"] != other["tokens"]:
            raise ValueError("Target tokenization changed")
        for label in ("overall", row["lang"], "topic/" + row["kind"], "mode/" + row["mode"]):
            group = groups.setdefault(label, Counter())
            group["cases"] += 1
            group["baseline_exact"] += row["exact"]
            if other:
                group["candidate_exact"] += other["exact"]
                group["gained"] += other["exact"] and not row["exact"]
                group["lost"] += row["exact"] and not other["exact"]
    return groups


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("candidate", nargs="?", type=Path)
    print(json.dumps(comparison(parser.parse_args().candidate), indent=2))
