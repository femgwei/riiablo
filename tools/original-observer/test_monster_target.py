import unittest

from collector_specs import validate_collector
from monster_target import select_visible_monster
from necromancer_curse_batch import CURSE_SKILL_ORDER


class MonsterTargetTest(unittest.TestCase):
    def unit(self, x=30, y=30, **fields):
        return dict(type=1, position=dict(x=x, y=y), level_id=2, mode=1, **fields)

    def select(self, units):
        return select_visible_monster(dict(loaded_units=units), (20, 20), lambda p: p, 640, 480)

    def test_nearest_visible_living_monster(self):
        near, far = self.unit(), self.unit(50, 50)
        selected, point = self.select([far, near])
        self.assertIs(selected, near)
        self.assertEqual(point, (30, 30))

    def test_prepared_identity_is_required_without_nearest_fallback(self):
        near, prepared = self.unit(unit_id=16), self.unit(50, 50, unit_id=15)
        selected, _ = select_visible_monster(dict(loaded_units=[near, prepared]),
            (20, 20), lambda p: p, 640, 480, required_id=15)
        self.assertIs(selected, prepared)
        with self.assertRaises(ValueError):
            select_visible_monster(dict(loaded_units=[near]),
                (20, 20), lambda p: p, 640, 480, required_id=15)

    def test_rejects_dead_wrong_level_missing_mode_and_offscreen(self):
        units = [self.unit() for _ in range(5)]
        units[0]['mode'] = 0
        units[1]['mode'] = 12
        units[2]['level_id'] = 1
        units[3].pop('mode')
        units[4]['position']['x'] = 700
        with self.assertRaises(ValueError):
            self.select(units)

    def test_target_contract_is_fixed_to_reviewed_necromancer_skills(self):
        for skill in (67, 72, 76):
            scenario = dict(scope='update-target-damage', seconds=15, input='d2gfx_callchain',
                            render_state='minimized', **{'class': 2, 'skill': skill, 'level': 20},
                            target_nearby_monster=True)
            with self.subTest(skill=skill):
                self.assertEqual('d2gfx_export_trace.exe',
                    validate_collector('native_runtime_trace', scenario).name)
        for field, value in [('skill', 68), ('class', 1), ('level', 1),
                             ('target_nearby_monster', False), ('target_corpse', True)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate_collector('native_runtime_trace', dict(scenario, **{field: value}))

    def test_amplify_reuses_prepared_target_with_fixed_skill_level(self):
        scenario = dict(scope='update-target-damage', seconds=15, input='d2gfx_callchain',
                        **{'class': 2, 'skill': 66, 'level': 20},
                        target_nearby_monster=True, prepare_teeth_target=True)
        self.assertEqual('d2gfx_export_trace.exe', validate_collector('native_runtime_trace', scenario).name)

    def test_iron_maiden_reuses_prepared_target_with_fixed_skill_level(self):
        scenario = dict(scope='update-target-damage', seconds=15, input='d2gfx_callchain',
                        **{'class': 2, 'skill': 76, 'level': 20},
                        target_nearby_monster=True, prepare_teeth_target=True)
        self.assertEqual('d2gfx_export_trace.exe', validate_collector('native_runtime_trace', scenario).name)

    def test_preparation_requires_validated_monster_targeting(self):
        scenario = dict(scope='update-target-damage', seconds=15, input='d2gfx_callchain',
                        **{'class': 2, 'skill': 76, 'level': 20},
                        target_nearby_monster=True, prepare_teeth_target=True)
        self.assertEqual('d2gfx_export_trace.exe', validate_collector('native_runtime_trace', scenario).name)
        for field, value in [('prepare_teeth_target', False), ('target_nearby_monster', False),
                             ('skill', 68), ('prepare_corpse', True), ('prepare_bone_armor_attacker', True)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate_collector('native_runtime_trace', dict(scenario, **{field: value}))

    def test_all_curse_skills_use_the_fixed_private_target_and_selection_contract(self):
        for index, skill in enumerate(CURSE_SKILL_ORDER):
            scenario = dict(scope='update-target-damage', seconds=6, input='d2gfx_callchain',
                            render_state='minimized', **{'class': 2, 'skill': skill, 'level': 20},
                            select_skill=True, target_nearby_monster=True)
            if index == 0:
                scenario['prepare_necromancer_target'] = True
            else:
                scenario['reuse_prepared_target'] = True
            with self.subTest(skill=skill):
                self.assertEqual('d2gfx_export_trace.exe',
                    validate_collector('native_runtime_trace', scenario).name)

        sequence = dict(scope='update-target-damage', seconds=8, input='d2gfx_callchain',
                        render_state='minimized', **{'class': 2, 'skill': 81, 'level': 20},
                        select_skill=True, target_nearby_monster=True,
                        prepare_necromancer_target=True,
                        curse_sequence=[81, 82, 91, 87, 86],
                        curse_sequence_spacing_ms=1500)
        self.assertEqual('d2gfx_export_trace.exe',
                         validate_collector('native_runtime_trace', sequence).name)
        for field, value in [('curse_sequence', [81, 91, 82, 87, 86]),
                             ('skill', 82), ('target_nearby_monster', False),
                             ('prepare_necromancer_target', False),
                             ('curse_sequence_spacing_ms', 2500)]:
            with self.subTest(sequence_field=field), self.assertRaises(ValueError):
                validate_collector('native_runtime_trace', dict(sequence, **{field: value}))

        invalid = dict(scope='update-target-damage', seconds=6, input='d2gfx_callchain',
                       render_state='minimized', **{'class': 2, 'skill': 86, 'level': 20},
                       select_skill=True)
        for field, value in [('skill', 66), ('class', 1), ('level', 1),
                             ('input', 'client_callchain'), ('select_skill', False)]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate_collector('native_runtime_trace', dict(invalid, **{field: value}))


if __name__ == '__main__':
    unittest.main()
