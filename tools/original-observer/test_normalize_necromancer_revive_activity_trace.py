import json
import tempfile
import unittest
from pathlib import Path

import normalize_d2gfx_necromancer_revive_activity_trace as normalize


class ReviveActivityTraceTest(unittest.TestCase):
    def test_only_attributes_render_index_mapped_from_prepared_corpse_id(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            trace = root / "capture" / "d2gfx-call-trace.jsonl"
            trace.parent.mkdir()
            (trace.parent / "summary.json").write_text(json.dumps({
                "status": "passed", "detached": True, "cleanup_confirmed": True,
            }), encoding="utf8")
            (root / "summary.json").write_text(json.dumps({
                "status": "failed", "error": "Original exited",
            }), encoding="utf8")
            identity = root / "identity.json"
            identity.write_text(json.dumps({"corpse_id": 20, "corpse_x": 4528, "corpse_y": 5641}),
                                encoding="utf8")
            events = [
                {"type": "event", "elapsed_ms": 50, "window_state": "minimized",
                 "screen_x": 300, "screen_y": 250,
                 "cell": {"unit_type": 1, "unit_index": 0, "mode_token": "NU  ",
                          "component_token": "S1  "}},
                {"type": "event", "elapsed_ms": 60, "window_state": "minimized",
                 "screen_x": 310, "screen_y": 255,
                 "cell": {"unit_type": 1, "unit_index": 19, "mode_token": "WL  ",
                          "component_token": "S1  ", "frame": 4, "direction": 8}},
                {"type": "event", "elapsed_ms": 80, "window_state": "minimized",
                 "screen_x": 310, "screen_y": 255,
                 "cell": {"unit_type": 1, "unit_index": 19, "mode_token": "NU  ",
                          "component_token": "S1  ", "frame": 5, "direction": 8}},
                {"type": "event", "elapsed_ms": 90, "window_state": "minimized",
                 "screen_x": 310, "screen_y": 255,
                 "cell": {"unit_type": 3, "unit_index": 269, "frame": 24,
                          "direction": 20, "max_frames": 25}},
            ]
            trace.write_text("\n".join(json.dumps(event) for event in events) + "\n", encoding="utf8")

            result = normalize.normalize(trace, identity)

        activity = result["body_activity"]
        self.assertEqual(2, activity["draws"])
        self.assertEqual({"WL": 1, "NU": 1}, activity["modes"])
        self.assertEqual(19, result["identity"]["candidate_render_unit_index"])
        self.assertEqual(["minimized"], activity["window_states"])
        self.assertEqual([24], result["revive_effect"]["frame_set"])
        self.assertEqual("failed", result["outer_process"]["status"])

    def test_rejects_trace_without_corpse_attributed_body(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            trace = root / "capture" / "d2gfx-call-trace.jsonl"
            trace.parent.mkdir()
            (trace.parent / "summary.json").write_text("{}", encoding="utf8")
            (root / "summary.json").write_text("{}", encoding="utf8")
            identity = root / "identity.json"
            identity.write_text(json.dumps({"corpse_id": 20}), encoding="utf8")
            trace.write_text(json.dumps({"type": "event", "cell": {
                "unit_type": 1, "unit_index": 0,
            }}) + "\n", encoding="utf8")

            with self.assertRaisesRegex(ValueError, "no corpse-attributed body draws"):
                normalize.normalize(trace, identity)

    def test_requires_preparation_identity_before_correlating_a_body(self):
        with tempfile.TemporaryDirectory() as temporary:
            trace = Path(temporary) / "capture" / "d2gfx-call-trace.jsonl"
            trace.parent.mkdir()
            with self.assertRaisesRegex(ValueError, "identity is required"):
                normalize.normalize(trace)


if __name__ == "__main__":
    unittest.main()
