import json
import unittest
from pathlib import Path

from collector_specs import is_golem_skill_sequence, validate_collector
from necromancer_curse_batch import (
    GOLEM_SKILL_HOTKEYS,
    GOLEM_SKILL_ORDER,
    configure_golem_save,
)
from orchestrator import validate_job


class NecromancerGolemBatchTest(unittest.TestCase):
    def test_fixed_order_and_hotkeys(self):
        self.assertEqual((75, 85, 94), GOLEM_SKILL_ORDER)
        self.assertEqual((0x70, 0x3B), GOLEM_SKILL_HOTKEYS[75])
        self.assertTrue(is_golem_skill_sequence([75, 85, 94]))
        self.assertFalse(is_golem_skill_sequence([85, 75, 94]))

    def test_fixture_grants_all_three_golems_and_binds_f1_to_f3(self):
        data = bytearray(220)
        data[170:172] = b"if"
        skills = configure_golem_save(data, 170)
        self.assertEqual([75, 85, 94], [item["skill"] for item in skills])
        self.assertTrue(all(data[172 + skill - 66] == 20 for skill in GOLEM_SKILL_ORDER))
        for index, skill in enumerate(GOLEM_SKILL_ORDER):
            self.assertEqual((skill, 0x70 + index),
                             __import__("struct").unpack_from("<HH", data, 56 + index * 4))

    def test_sequence_contract_uses_one_d2gfx_attach(self):
        scenario = dict(scope="update-target-damage", seconds=20,
                        input="d2gfx_callchain", render_state="minimized",
                        **{"class": 2, "skill": 75, "level": 20},
                        select_skill=True, golem_sequence=[75, 85, 94],
                        golem_sequence_spacing_ms=1500)
        self.assertEqual("d2gfx_export_trace.exe",
                         validate_collector("native_runtime_trace", scenario).name)
        self.assertEqual(12000,
                         int(__import__("re").search(
                             r"MAX_TEXTURE_CALLS\s*=\s*(\d+)",
                             Path("native-harness/d2gfx_export_trace.cpp").read_text(encoding="utf8")).group(1)))
        for field, value in (("golem_sequence", [75, 94, 85]),
                             ("skill", 85), ("golem_sequence_spacing_ms", 3500),
                             ("select_skill", False)):
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate_collector("native_runtime_trace", dict(scenario, **{field: value}))

    def test_job_is_valid_and_has_all_three_golems(self):
        path = Path("jobs/necromancer-golem-batch-private-desktop.json")
        job = json.loads(path.read_text(encoding="utf8"))
        validate_job(job, Path("G:/BaiduNetdiskDownload/Diablo II 1.10F"))
        self.assertEqual("necromancer-golem-batch", job["fixture"])
        self.assertEqual([75, 85, 94], job["batches"][0]["scenario"]["golem_sequence"])


if __name__ == "__main__":
    unittest.main()
