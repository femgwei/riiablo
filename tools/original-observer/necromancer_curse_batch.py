"""Fixed hotkey and read-back contract for the private Necromancer curse batch."""
import struct
import time


CURSE_SKILL_ORDER = (71, 76, 77, 81, 82, 91, 87, 86)
CURSE_SKILL_HOTKEYS = {
    skill: (0x70 + index, 0x3B + index)
    for index, skill in enumerate(CURSE_SKILL_ORDER)
}
GOLEM_SKILL_ORDER = (75, 85, 94)
GOLEM_SKILL_HOTKEYS = {
    skill: (0x70 + index, 0x3B + index)
    for index, skill in enumerate(GOLEM_SKILL_ORDER)
}


def is_golem_skill_sequence(skills):
    if not isinstance(skills, (list, tuple)) or not skills:
        return False
    if any(isinstance(skill, bool) or not isinstance(skill, int)
           or skill not in GOLEM_SKILL_HOTKEYS for skill in skills):
        return False
    if len(set(skills)) != len(skills):
        return False
    selected = set(skills)
    return list(skills) == [skill for skill in GOLEM_SKILL_ORDER if skill in selected]


def configure_curse_save(data, skill_offset):
    if data[skill_offset:skill_offset + 2] != b"if":
        raise ValueError("Missing Necromancer fixture skill section")
    data[skill_offset + 2:skill_offset + 32] = bytes(30)
    data[56:120] = b"\xff" * 64
    for index, skill in enumerate(CURSE_SKILL_ORDER):
        virtual_key, _ = CURSE_SKILL_HOTKEYS[skill]
        data[skill_offset + 2 + (skill - 66)] = 20
        struct.pack_into("<HH", data, 56 + index * 4, skill, virtual_key)
    struct.pack_into("<4I", data, 120, *((CURSE_SKILL_ORDER[0],) * 4))
    return [{"skill": skill, "level": 20,
             "virtual_key": CURSE_SKILL_HOTKEYS[skill][0]}
            for skill in CURSE_SKILL_ORDER]


def configure_golem_save(data, skill_offset):
    if data[skill_offset:skill_offset + 2] != b"if":
        raise ValueError("Missing Necromancer fixture skill section")
    data[skill_offset + 2:skill_offset + 32] = bytes(30)
    data[56:120] = b"\xff" * 64
    for index, skill in enumerate(GOLEM_SKILL_ORDER):
        virtual_key, _ = GOLEM_SKILL_HOTKEYS[skill]
        data[skill_offset + 2 + (skill - 66)] = 20
        struct.pack_into("<HH", data, 56 + index * 4, skill, virtual_key)
    struct.pack_into("<4I", data, 120, *((GOLEM_SKILL_ORDER[0],) * 4))
    return [{"skill": skill, "level": 20,
             "virtual_key": GOLEM_SKILL_HOTKEYS[skill][0]}
            for skill in GOLEM_SKILL_ORDER]


def read_selected_skill(win, process, player):
    skills = win.u32(process, player + 0xA8)
    selected = win.u32(process, skills + 0x0C)
    skill = win.u32(process, selected)
    skill_id = struct.unpack("<H", win.read(process, skill, 2))[0]
    level = win.u32(process, selected + 0x28)
    return skill_id, level


def _select_skill(win, process, hwnd, player, skill_id, level,
                  post_message, hotkeys, skill_group, timeout=3.0):
    if skill_id not in hotkeys:
        raise ValueError("skill is not in the fixed Necromancer " + skill_group + " batch")
    if isinstance(level, bool) or not isinstance(level, int) or not 1 <= level <= 20:
        raise ValueError("Necromancer skill level must be in 1..20")

    virtual_key, scan_code = hotkeys[skill_id]
    key_down = (scan_code << 16) | 1
    key_up = (scan_code << 16) | 0xC0000001
    if not post_message(hwnd, 0x0100, virtual_key, key_down):
        raise OSError("private-HWND WM_KEYDOWN failed")
    if not post_message(hwnd, 0x0101, virtual_key, key_up):
        raise OSError("private-HWND WM_KEYUP failed")

    deadline = time.monotonic() + timeout
    observed = None
    while True:
        observed = read_selected_skill(win, process, player)
        if observed == (skill_id, level):
            return dict(skill_id=skill_id, level=level,
                        virtual_key=virtual_key, scan_code=scan_code,
                        delivery="PostMessageW", hwnd=hwnd,
                        selected_readback=list(observed), global_input=False)
        if time.monotonic() >= deadline:
            raise ValueError("hotkey selection mismatch: expected (%d, %d), observed %r" %
                             (skill_id, level, observed))
        time.sleep(0.02)


def read_selected_skill(win, process, player):
    skills = win.u32(process, player + 0xA8)
    selected = win.u32(process, skills + 0x0C)
    skill = win.u32(process, selected)
    skill_id = struct.unpack("<H", win.read(process, skill, 2))[0]
    level = win.u32(process, selected + 0x28)
    return skill_id, level


def select_curse_skill(win, process, hwnd, player, skill_id, level,
                       post_message, timeout=3.0):
    return _select_skill(win, process, hwnd, player, skill_id, level,
                         post_message, CURSE_SKILL_HOTKEYS, "curse", timeout)


def select_golem_skill(win, process, hwnd, player, skill_id, level,
                       post_message, timeout=3.0):
    return _select_skill(win, process, hwnd, player, skill_id, level,
                         post_message, GOLEM_SKILL_HOTKEYS, "golem", timeout)
