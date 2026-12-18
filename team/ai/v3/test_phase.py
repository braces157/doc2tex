"""Standard-library tests. These do not download weights or touch Kaggle."""
from collections import Counter
import json
from pathlib import Path
import tempfile
import unittest

from data import CASES, SPLITS, records
from generate import judge, sample, summary
from notebook import assemble, digest, system_instruction
from compare import REFERENCE, comparison, read_scores


class PhaseTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.temp.name)
        cls.path = assemble(cls.root, "test-owner")
        cls.data = cls.root / "data"
        cls.manifest = json.loads((cls.data / "manifest.json").read_text())

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def rows(self, split):
        with (self.data / (split + ".jsonl")).open(encoding="utf8") as stream:
            for line in stream:
                yield json.loads(line)

    def test_frozen_data_and_balance(self):
        pinned = Path(__file__).with_name("reference") / "manifest.json"
        self.assertEqual(self.manifest, json.loads(pinned.read_text()))
        self.assertEqual(system_instruction(), (self.data / "system.txt").read_text(encoding="utf8"))
        entity_pools = set()
        for split, size in (("train", 30000), ("validation", 1000), ("test", 2000)):
            topics, projects, people = SPLITS[split][2:]
            entities = {text for pair in topics for text in pair} | set(projects.split()) | set(people.split("|"))
            self.assertFalse(entities & entity_pools)
            entity_pools |= entities
            rows = list(self.rows(split))
            self.assertEqual(len(rows), size)
            self.assertEqual(len({r["id"] for r in rows}), size)
            counts = Counter((r["lang"], r["kind"]) for r in rows)
            self.assertEqual(len(counts), 2 * len(CASES))
            self.assertEqual(set(counts.values()), {size // 20})
            self.assertEqual(sum(r["mode"] == "cross" for r in rows), size // 5)
            for row in rows:
                prompt = json.loads(row["prompt"])
                self.assertLessEqual(len(prompt["question"]), 400)
                self.assertLessEqual(len(prompt["passages"]), 6)
                self.assertLessEqual(max(map(len, prompt["passages"].values())), 400)
                absent = row["mode"] == "conflict" or row["kind"] == "missing"
                self.assertEqual(judge(row, row["target"]), "abstained" if absent else "correct")
                if not absent:
                    claim = json.loads(row["target"])["claims"][0]
                    self.assertEqual(sum(claim["quote"] in s for s in prompt["passages"].values()), 1)

    def test_held_out_language_forms(self):
        for kind, variants in CASES.items():
            for index in range(4):
                self.assertNotIn(variants[-1][index], {v[index] for v in variants[:2]}, kind)
        self.assertEqual(len(list(sample(self.rows("test")))), 60)

    def test_scoring_rejects_claims_that_only_look_right(self):
        row = next(records("test"))
        claim = json.loads(row["target"])["claims"][0]
        def verdict(**changes):
            return judge(row, json.dumps({"claims": [{**claim, **changes}]}))
        self.assertEqual(judge(row, "bad JSON"), "invalid")
        self.assertEqual(verdict(source=True), "invalid")
        self.assertEqual(verdict(source=99), "ungrounded")
        self.assertEqual(verdict(quote="Not in this file."), "ungrounded")
        self.assertEqual(verdict(text="Ghost"), "ungrounded")
        self.assertEqual(verdict(text=claim["quote"]), "wrong_answer")
        self.assertEqual(judge(row, '{"claims":[]}'), "missed")
        self.assertEqual(judge({**row, "target": '{"claims":[]}'}, row["target"]), "false_answer")

    def test_recorded_predictions_match_the_frozen_prompts(self):
        for root in (REFERENCE, REFERENCE.parent / "results"):
            with self.subTest(model=root.name):
                self.check_predictions(root)

    def check_predictions(self, root):
        info = json.loads((root / "generation.json").read_text())
        self.assertEqual(info["manifest"], self.manifest["splits"]["test"]["sha256"])
        outputs = [json.loads(line) for line in (root / "predictions.jsonl").read_text(encoding="utf8").splitlines()]
        self.assertEqual(len(outputs), 60)
        for case, output in zip(sample(self.rows("test"), info["per_group"]), outputs, strict=True):
            self.assertEqual(case["id"], output["id"])
            self.assertEqual(judge(case, output["response"]), output["verdict"])
        for key, value in summary(outputs).items():
            self.assertEqual(info[key], value)

    def test_all_reference_scores_are_accounted_for(self):
        counts = comparison()
        self.assertEqual(counts["overall"]["cases"], 2000)
        self.assertEqual(counts["en"]["cases"], 1000)
        self.assertEqual(counts["vi"]["cases"], 1000)

    def test_release_matches_checkpoint_and_paired_data(self):
        root = REFERENCE.parent
        run = root / "results"
        config = json.loads((run / "config.json").read_text())
        result = json.loads((run / "results.json").read_text())
        self.assertEqual(result["adapter_sha256"], digest(root / "adapter/adapter_model.safetensors"))
        self.assertEqual(config["manifest_sha256"], digest(REFERENCE / "manifest.json"))
        self.assertEqual(config["examples"], self.manifest["splits"]["train"]["count"])
        self.assertEqual(config["steps"], result["steps"])
        self.assertEqual(comparison(run), json.loads((run / "comparison.json").read_text()))
        read_scores(run / "validation/scores.jsonl", result["validation"],
                    {r["id"]: r for r in self.rows("validation")}, "validation")

    def test_document_comparison_uses_the_same_inputs_and_counts_every_response(self):
        questions = None
        for stage in ("before", "documents"):
            for tag in ("v2", "v3"):
                path = REFERENCE.parent / "results" / f"{stage}-{tag}.jsonl"
                *rows, totals = map(json.loads, path.read_text(encoding="utf8").splitlines())
                inputs = [(r["filename"], r["question"]) for r in rows]
                self.assertEqual(len(set(inputs)), 16)
                self.assertEqual(inputs, questions or inputs)
                questions = inputs
                verdicts = Counter(r["verdict"] for r in rows)
                self.assertEqual(verdicts["unsupported"] + verdicts["declined"], 4)
                for key in ("correct", "wrong", "missed", "unsupported", "declined"):
                    self.assertEqual(totals[key], verdicts[key])
                for key in ("semantic", "retrieved"):
                    self.assertEqual(totals[key], sum(r[key] for r in rows))
                for row in rows:
                    if row["verdict"] == "correct":
                        self.assertTrue(row["claims"])
                        self.assertTrue(all(c["cited"] == row["filename"] and c["rightFile"] for c in row["claims"]))

    def test_packaging_is_private_and_reproduces_sources_without_credentials(self):
        meta = json.loads((self.path.parent / "kernel-metadata.json").read_text())
        self.assertTrue(meta["is_private"])
        self.assertEqual(meta["code_file"], self.path.name)
        notebook = json.loads(self.path.read_text(encoding="utf8"))
        ns = {"src": self.root / "source"}
        ns["src"].mkdir()
        for cell in notebook["cells"]:
            if cell["cell_type"] != "code":
                continue
            code = compile("".join(cell["source"]), cell["id"], "exec")
            if cell["id"] in ("scenarios", "data", "score", "fit"):
                exec(code, ns)
                filename = cell["id"] + ".py"
                self.assertEqual(digest(ns["src"] / filename), digest(Path(__file__).with_name(filename)))
        self.assertIn(digest(self.data / "manifest.json"), self.path.read_text(encoding="utf8"))
        self.assertNotIn("KAGGLE_API_TOKEN", self.path.read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
