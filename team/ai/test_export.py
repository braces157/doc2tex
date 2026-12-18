# /// script
# requires-python = ">=3.11,<3.14"
# dependencies = ["gguf==0.19.0", "numpy==2.4.6", "safetensors==0.8.0"]
# ///
"""Check the actual packaged weights independently of Docker and network access."""
import hashlib
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import numpy as np
from safetensors import safe_open

import install
from merge import deltas, v3_deltas

ROOT = Path(__file__).parent
V3 = ROOT / "v3/adapter/adapter_model.safetensors"


class ExportTest(unittest.TestCase):
    def test_bundled_digests_and_reuse(self):
        for tag, (filename, digest, merged) in install.MODELS.items():
            self.assertEqual(hashlib.sha256((ROOT / filename).read_bytes()).hexdigest(), digest)
            with patch.object(install, "execute") as execute, patch.object(install, "show") as show:
                execute.return_value.stdout = f"NAME\n{install.BASE}\norbit-qa:{tag}\n".encode()
                prefix = "FROM /root/.ollama/models/blobs/sha256-"
                show.side_effect = [prefix + install.BASE_SHA, prefix + merged]
                install.install(tag)
                execute.assert_called_once()
                show.side_effect = [prefix + install.BASE_SHA, prefix + "unrelated"]
                with self.assertRaisesRegex(ValueError, "different weights"):
                    install.install(tag)
                self.assertEqual(execute.call_count, 2)

    def test_projections_and_scaling(self):
        self.assertEqual(len(list(deltas(ROOT / "orbit-qa-bilingual.safetensors"))), 4)
        names = {"attn_output": "self_attn.o_proj", "ffn_down": "mlp.down_proj",
                 "ffn_gate": "mlp.gate_proj", "ffn_up": "mlp.up_proj"}
        observed = set()
        with safe_open(V3, framework="np") as weights:
            for key, delta in deltas(V3):
                _, layer, dest, _ = key.split(".")
                observed.add((int(layer), dest))
                stem = f"base_model.model.model.layers.{layer}.{names[dest]}"
                a = weights.get_tensor(stem + ".lora_A.weight")
                b = weights.get_tensor(stem + ".lora_B.weight")
                expected = 2 * (b[::97].astype(np.float64) @ a[:, ::97].astype(np.float64))
                np.testing.assert_allclose(delta[::97, ::97], expected, atol=1e-8, rtol=1e-5)
        expected_keys = {(layer, name) for layer in range(24) for name in names
                         if name != "attn_output" or layer in (3, 7, 11, 15, 19, 23)}
        self.assertEqual(observed, expected_keys)

    def test_rejects_invalid_config_and_partial_adapter(self):
        config = json.loads(V3.with_name("adapter_config.json").read_text())
        with self.assertRaisesRegex(ValueError, "configuration"):
            list(v3_deltas({}, {**config, "lora_alpha": 8}))
        with self.assertRaisesRegex(ValueError, "unexpected v3 projection"):
            list(v3_deltas({}, config))


if __name__ == "__main__":
    unittest.main()
