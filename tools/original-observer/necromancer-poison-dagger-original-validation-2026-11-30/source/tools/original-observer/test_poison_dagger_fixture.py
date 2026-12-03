import importlib.util
import struct
import unittest
from pathlib import Path
from unittest.mock import patch

import bone_armor_background as capture
from animation_compare import expected_capture_skill_mode
from collector_specs import validate_collector
from orchestrator import validate_job
from poison_dagger_fixture import equip_fixed_dagger, ITEM, EMPTY_TAIL


class PoisonDaggerFixtureTest(unittest.TestCase):
    def setUp(self):
        spec = importlib.util.spec_from_file_location('dagger_test_save',
            Path(__file__).with_name('test-character.py'))
        self.fixture = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(self.fixture)
        self.data = bytearray(765)
        self.data[:4] = bytes.fromhex('55aa55aa')
        struct.pack_into('<I', self.data, 4, 96)
        self.data[40] = 2
        struct.pack_into('<4I', self.data, 120, *((73,) * 4))
        self.data.extend(self.fixture.write_stats({12: 99, 13: 123456}))
        skills = bytearray(30)
        skills[7] = 20
        self.data.extend(b'if' + skills + EMPTY_TAIL)

    def test_installs_one_verified_dagger_without_changing_source_header_or_skills(self):
        before = bytes(self.data)
        result, meta = equip_fixed_dagger(self.data, self.fixture)
        self.assertEqual(before, self.data)
        _, offset = self.fixture.read_stats(result)
        self.assertEqual(b'JM\1\0' + ITEM.read_bytes() + EMPTY_TAIL[4:], result[offset + 32:])
        self.assertEqual(len(result), struct.unpack_from('<I', result, 8)[0])
        self.assertEqual(self.fixture.checksum(result), struct.unpack_from('<I', result, 12)[0])
        self.assertEqual('dgr', meta['code'])
        self.assertEqual('RARM', meta['body_slot'])

    def test_nonempty_inventory_is_rejected(self):
        self.data[-1] = 1
        with self.assertRaises(ValueError):
            equip_fixed_dagger(self.data, self.fixture)

    def test_wrong_skill_or_tampered_record_is_rejected(self):
        with patch.object(Path, 'read_bytes', return_value=b'JMwrong'), self.assertRaises(ValueError):
            equip_fixed_dagger(self.data, self.fixture)
        struct.pack_into('<I', self.data, 120, 66)
        with self.assertRaises(ValueError):
            equip_fixed_dagger(self.data, self.fixture)

    def test_full_route_selects_melee_mode_and_target_preparation(self):
        import json
        entry = json.loads((capture.ROOT / 'jobs/necromancer-poison-dagger-private-desktop.json').read_text())
        validate_job(entry, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        self.assertEqual('poison-dagger-d2gfx', entry['background_probe'])
        with patch.object(capture, 'run_isolated') as isolated:
            capture.run_private(Path('unused'), Path('unused'), poison_dagger=True)
            self.assertEqual(('--poison-dagger',), isolated.call_args.kwargs['worker_arguments'])
        scenario = capture.capture_job(poison_dagger=True)['batches'][0]['scenario']
        self.assertEqual(73, scenario['skill'])
        self.assertEqual(7, expected_capture_skill_mode(scenario))
        self.assertTrue(scenario['prepare_teeth_target'])
        self.assertEqual('d2gfx_export_trace.exe', validate_collector('native_runtime_trace', scenario).name)


if __name__ == '__main__':
    unittest.main()
