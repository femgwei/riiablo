import struct
import unittest

from necromancer_curse_batch import (
    CURSE_SKILL_HOTKEYS,
    CURSE_SKILL_ORDER,
    configure_curse_save,
    read_selected_skill,
    select_curse_skill,
)


class FakeMemory:
    def __init__(self, skill_id, level):
        self.skill_id = skill_id
        self.level = level

    def u32(self, _process, address):
        return {0x10A8: 0x2000, 0x200C: 0x3000,
                0x3000: 0x4000, 0x3028: self.level}[address]

    def read(self, _process, address, size):
        self.assert_address = (address, size)
        return struct.pack("<H", self.skill_id)


class NecromancerCurseBatchTest(unittest.TestCase):
    def test_fixed_order_reserves_attract_for_last(self):
        self.assertEqual((71, 76, 77, 81, 82, 91, 87, 86), CURSE_SKILL_ORDER)
        self.assertEqual((0x77, 0x42), CURSE_SKILL_HOTKEYS[86])

    def test_fixture_grants_only_batch_skills_and_binds_f1_through_f8(self):
        data = bytearray(220)
        data[170:172] = b"if"
        skills = configure_curse_save(data, 170)
        self.assertEqual(list(CURSE_SKILL_ORDER), [item["skill"] for item in skills])
        self.assertEqual(bytes(5), bytes(data[172:177]))
        self.assertTrue(all(data[172 + skill - 66] == 20 for skill in CURSE_SKILL_ORDER))
        for index, skill in enumerate(CURSE_SKILL_ORDER):
            self.assertEqual((skill, 0x70 + index),
                             struct.unpack_from("<HH", data, 56 + index * 4))
        self.assertEqual((71, 71, 71, 71), struct.unpack_from("<4I", data, 120))

    def test_selection_posts_only_to_target_hwnd_and_reads_back_skill(self):
        memory = FakeMemory(71, 20)
        sent = []

        def post_message(hwnd, message, key, lparam):
            sent.append((hwnd, message, key, lparam))
            if message == 0x0100:
                memory.skill_id = next(skill for skill, pair in CURSE_SKILL_HOTKEYS.items()
                                       if pair[0] == key)
            return True

        result = select_curse_skill(memory, 1, 0x5150, 0x1000, 76, 20, post_message)
        self.assertEqual((76, 20), read_selected_skill(memory, 1, 0x1000))
        self.assertEqual(0x71, result["virtual_key"])
        self.assertFalse(result["global_input"])
        self.assertEqual([0x5150, 0x5150], [item[0] for item in sent])
        self.assertEqual([0x0100, 0x0101], [item[1] for item in sent])

    def test_mismatched_selection_fails_before_cast_and_unknown_skill_is_rejected(self):
        memory = FakeMemory(66, 20)
        sent = []
        post_message = lambda *args: sent.append(args) or True
        with self.assertRaisesRegex(ValueError, "selection mismatch"):
            select_curse_skill(memory, 1, 0x5150, 0x1000, 77, 20,
                               post_message, timeout=0.01)
        self.assertEqual(2, len(sent))
        with self.assertRaisesRegex(ValueError, "not in the fixed"):
            select_curse_skill(memory, 1, 0x5150, 0x1000, 66, 20, post_message)


if __name__ == "__main__":
    unittest.main()
