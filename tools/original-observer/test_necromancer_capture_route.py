import json
import unittest
from pathlib import Path
from unittest.mock import patch

import bone_armor_background as capture
from animation_compare import expected_capture_skill_mode
from collector_specs import is_curse_skill_sequence
from orchestrator import validate_job
from necromancer_curse_batch import CURSE_SKILL_ORDER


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

    def test_curse_batch_is_one_private_desktop_job_with_attract_last(self):
        job = json.loads((capture.ROOT / 'jobs/necromancer-curse-batch-private-desktop.json').read_text())
        validate_job(job, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        self.assertEqual('necromancer-curse-batch', job['fixture'])
        skills = [batch['scenario']['skill'] for batch in job['batches']]
        self.assertEqual(list(CURSE_SKILL_ORDER[2:]), skills)
        self.assertTrue(is_curse_skill_sequence(skills))
        self.assertEqual(6, len(job['batches']))
        self.assertTrue(job['batches'][0]['scenario']['prepare_necromancer_target'])
        self.assertTrue(all(batch['scenario']['select_skill'] for batch in job['batches']))
        self.assertTrue(all(batch['scenario']['prepare_necromancer_target']
                            for batch in job['batches']))
        self.assertTrue(all(expected_capture_skill_mode(batch['scenario']) == 10
                            for batch in job['batches']))

    def test_remaining_curses_share_one_attach_and_one_caster_target(self):
        job = json.loads((capture.ROOT / 'jobs/necromancer-curse-sequence-private-desktop.json').read_text())
        validate_job(job, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        scenario = job['batches'][0]['scenario']
        self.assertEqual(1, len(job['batches']))
        self.assertEqual([81, 82, 91, 87, 86], scenario['curse_sequence'])
        self.assertEqual(81, scenario['skill'])
        self.assertEqual(10, expected_capture_skill_mode(scenario))

    def test_missing_curse_target_overlays_are_grouped_in_one_attach(self):
        job = json.loads((capture.ROOT / 'jobs/necromancer-curse-overlay-followup-private-desktop.json').read_text())
        validate_job(job, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        scenario = job['batches'][0]['scenario']
        self.assertEqual([91, 87, 86], scenario['curse_sequence'])
        self.assertEqual(86, scenario['curse_sequence'][-1])
        self.assertTrue(scenario['prepare_necromancer_target'])

    def test_last_two_missing_curse_overlays_keep_attract_last(self):
        job = json.loads((capture.ROOT / 'jobs/necromancer-curse-final-overlay-followup-private-desktop.json').read_text())
        validate_job(job, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        scenario = job['batches'][0]['scenario']
        self.assertEqual([87, 86], scenario['curse_sequence'])
        self.assertEqual(1500, scenario['curse_sequence_spacing_ms'])
        self.assertEqual(10, expected_capture_skill_mode(scenario))

    def test_attract_missing_target_overlay_has_a_clean_single_skill_capture(self):
        job = json.loads((capture.ROOT / 'jobs/necromancer-attract-target-overlay-private-desktop.json').read_text())
        validate_job(job, Path('G:/BaiduNetdiskDownload/Diablo II 1.10F'))
        scenario = job['batches'][0]['scenario']
        self.assertEqual(86, scenario['skill'])
        self.assertTrue(scenario['prepare_necromancer_target'])
        self.assertEqual(10, expected_capture_skill_mode(scenario))


if __name__ == '__main__':
    unittest.main()
