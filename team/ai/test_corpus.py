import json
import unittest
from collections import Counter
from corpus import records, SPLITS
from examples import system_instruction


class CorpusTest(unittest.TestCase):
    def test_held_out_prompts_and_grounded_targets(self):
        all_prompts = set()
        all_ids = set()
        seen_questions = set()
        for split in SPLITS:
            rows = list(records(split))
            count = {"train": 3200, "validation": 128, "test": 320}[split]
            self.assertEqual(len(rows), count)
            self.assertEqual(Counter(r["lang"] for r in rows), {"en": count//2, "vi": count//2})
            counts = Counter((r["lang"], r["kind"]) for r in rows)
            self.assertEqual(len(counts), 16)
            self.assertEqual(set(counts.values()), {count//16})
            questions = set()
            for row in rows:
                self.assertNotIn(row["id"], all_ids)
                all_ids.add(row["id"])
                self.assertNotIn(row["prompt"], all_prompts)
                all_prompts.add(row["prompt"])
                prompt = json.loads(row["prompt"])
                questions.add(prompt["question"])
                claims = json.loads(row["target"])["claims"]
                self.assertEqual(len(claims), int(row["kind"] != "absent"))
                for claim in claims:
                    quote = claim["quote"]
                    self.assertGreaterEqual(len(quote), 6)
                    self.assertIn(quote, prompt["passages"][str(claim["source"])])
                    self.assertIn(claim["text"], quote)
            if split == "test":
                self.assertFalse(questions & seen_questions)
            seen_questions.update(questions)

    def test_spring_prompt(self):
        self.assertIn('{"claims":[]}', system_instruction())


if __name__ == "__main__":
    unittest.main()
