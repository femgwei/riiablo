import importlib.util
from pathlib import Path
import unittest


spec = importlib.util.spec_from_file_location(
    "menu_driver", Path(__file__).with_name("menu-driver.py"))
menu_driver = importlib.util.module_from_spec(spec)
spec.loader.exec_module(menu_driver)


class MouseWheelMessageTest(unittest.TestCase):
    def test_scroll_down_encodes_signed_delta_and_screen_point(self):
        wparam, lparam = menu_driver.mouse_wheel_params(-120, 145, 282)
        self.assertEqual(0xFF880000, wparam)
        self.assertEqual(145 | (282 << 16), lparam)

    def test_scroll_up_encodes_positive_delta(self):
        wparam, lparam = menu_driver.mouse_wheel_params(120, -1, 20)
        self.assertEqual(0x00780000, wparam)
        self.assertEqual(0x0014FFFF, lparam)

    def test_rejects_out_of_range_message_fields(self):
        with self.assertRaises(ValueError):
            menu_driver.mouse_wheel_params(32768, 0, 0)
        with self.assertRaises(ValueError):
            menu_driver.mouse_wheel_params(120, 32768, 0)


if __name__ == "__main__":
    unittest.main()
