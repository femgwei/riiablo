import json
import unittest
from pathlib import Path
from unittest.mock import patch

import bone_armor_background as capture
from animation_compare import expected_capture_skill_mode
from orchestrator import validate_job


class NecromancerCaptureRouteTest(unittest.TestCase):
    def test_weaken_entry_reaches_skill72_capture_file(self):
        entry = json.loads((capture.ROOT / 'jobs/necromancer-weaken-private-desktop.json').read_text())
        validate_job(entry, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        self.assertEqual('weaken-d2gfx', entry['background_probe'])
        with patch.object(capture, 'run_isolated') as isolated:
            capture.run_private(Path('unused'), Path('unused'), weaken=True)
            args = isolated.call_args.kwargs
        self.assertEqual(('--weaken',), args['worker_arguments'])
        self.assertEqual('weaken-d2gfx', args['probe'])
        self.assertEqual('riiablo_weaken_', args['desktop_prefix'])
        batch = capture.capture_job(weaken=True)['batches'][0]
        self.assertEqual('weaken-d2gfx-minimized', batch['name'])
        self.assertEqual(72, batch['scenario']['skill'])
        self.assertTrue(batch['scenario']['prepare_teeth_target'])
        self.assertEqual(10, expected_capture_skill_mode(batch['scenario']))

    def test_iron_maiden_entry_reaches_skill76_capture_file(self):
        entry = json.loads((capture.ROOT / 'jobs/necromancer-iron-maiden-private-desktop.json').read_text())
        validate_job(entry, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        self.assertEqual('iron-maiden-d2gfx', entry['background_probe'])
        with patch.object(capture, 'run_isolated') as isolated:
            capture.run_private(Path('unused'), Path('unused'), iron_maiden=True)
            args = isolated.call_args.kwargs
        self.assertEqual(('--iron-maiden',), args['worker_arguments'])
        self.assertEqual('iron-maiden-d2gfx', args['probe'])
        self.assertEqual('riiablo_ironmaiden_', args['desktop_prefix'])
        batch = capture.capture_job(iron_maiden=True)['batches'][0]
        self.assertEqual('iron-maiden-d2gfx-minimized', batch['name'])
        self.assertEqual(76, batch['scenario']['skill'])
        self.assertTrue(batch['scenario']['target_nearby_monster'])
        self.assertNotIn('prepare_teeth_target', batch['scenario'])
        self.assertEqual(10, expected_capture_skill_mode(batch['scenario']))

    def test_other_routes_keep_their_skill_and_ambiguous_flags_are_rejected(self):
        for flags, skill in [({}, 68), ({'teeth': True}, 67),
                             ({'amplify': True}, 66), ({'bone_wall': True}, 78),
                             ({'iron_maiden': True}, 76)]:
            with self.subTest(skill=skill):
                self.assertEqual(skill, capture.capture_job(**flags)['batches'][0]['scenario']['skill'])
        with self.assertRaises(ValueError):
            capture.capture_job(amplify=True, weaken=True)
        with self.assertRaises(ValueError):
            capture.capture_job(iron_maiden=True, weaken=True)

    def test_wrong_skill_in_capture_file_fails_before_launch(self):
        wrong = json.dumps({'batches': [{'scenario': {'skill': 66}}]})
        with patch.object(Path, 'read_text', return_value=wrong), self.assertRaises(ValueError):
            capture.capture_job(weaken=True)
        with patch.object(Path, 'read_text', return_value=wrong), self.assertRaises(ValueError):
            capture.capture_job(iron_maiden=True)


if __name__ == '__main__':
    unittest.main()
