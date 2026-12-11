"""Sample fixed Barbarian skill batches on a non-input desktop."""
import argparse
import ctypes as C
from ctypes import wintypes as W
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import time
import traceback
from types import SimpleNamespace
import winreg

from bone_prison_background import desktop_name, input_desktop_name, run_private as run_isolated, write_json
from necromancer_curse_batch import read_selected_skill
from observer import Win32, api
from orchestrator import ROOT, close_loader, existing_loader_pids, run

NAME = "CXBarbLeap"
PREFIX = "riiablo_leap_"
HOTKEYS = {132: (0x70, 0x3B), 143: (0x71, 0x3C)}
BUFF_NAME = "CXBarbBuff"
BUFF_PREFIX = "riiablo_barb_buff_"
BUFF_HOTKEYS = {138: (0x70, 0x3B), 149: (0x71, 0x3C), 155: (0x72, 0x3D)}
TAUNT_NAME = "CXBarbTaunt"
TAUNT_HOTKEYS = {137: (0x70, 0x3B)}
BATTLE_CRY_HOTKEYS = {146: (0x70, 0x3B)}
WAR_CRY_HOTKEYS = {154: (0x70, 0x3B)}
LEVEL = 20
FIXTURES = {
    "fist-of-heavens": ("CXPalFist", "riiablo_pal_fist_", {121: (0x70, 0x3B)}, "paladin_fist_of_heavens_fixture", 9),
    "blessed-hammer": ("CXPalHammer", "riiablo_pal_hammer_", {112: (0x70, 0x3B)}, "paladin_blessed_hammer_fixture", 9),
    "holy-bolt": ("CXPalBolt", "riiablo_pal_bolt_", {101: (0x70, 0x3B)}, "paladin_holy_bolt_fixture", 9),
    "holy-shield": ("CXPalShield", "riiablo_pal_shield_", {117: (0x70, 0x3B)}, "paladin_holy_shield_fixture", 9),
    "conversion": ("CXPalConv", "riiablo_pal_conv_", {116: (0x70, 0x3B)}, "paladin_conversion_fixture", 9),
    "vengeance": ("CXPalVeng", "riiablo_pal_veng_", {111: (0x70, 0x3B)}, "paladin_vengeance_fixture", 9),
    "sacrifice": ("CXPalSac", "riiablo_pal_sac_", {96: (0x70, 0x3B)}, "paladin_sacrifice_fixture", 9),
    "zeal": ("CXPalZeal", "riiablo_pal_zeal_", {106: (0x70, 0x3B)}, "paladin_zeal_fixture", 9),
    "smite": ("CXPalSmite", "riiablo_pal_smite_", {97: (0x70, 0x3B)}, "paladin_smite_fixture", 9),
    "charge": ("CXPalCharge", "riiablo_pal_charge_", {107: (0x70, 0x3B)}, "paladin_charge_fixture", 9),
    "whirlwind": ("CXBarbSpin", "riiablo_barb_spin_", {151: (0x70, 0x3B)}, "barbarian_whirlwind_fixture", 9),
    "frenzy": ("CXBarbFrenzy", "riiablo_barb_frenzy_", {147: (0x70, 0x3B)}, "barbarian_frenzy_fixture", 9),
    "double-throw": ("CXBarbThrow", "riiablo_barb_throw_", {140: (0x70, 0x3B)}, "barbarian_double_throw_fixture", 8),
    "double-swing": ("CXBarbSwing", "riiablo_barb_swing_", {133: (0x70, 0x3B)}, "barbarian_double_swing_fixture", 9),
    "berserk": ("CXBarbBerserk", "riiablo_barb_berserk_", {152: (0x70, 0x3B)}, "barbarian_berserk_fixture", 12),
    "concentrate": ("CXBarbConc", "riiablo_barb_conc_", {144: (0x70, 0x3B)}, "barbarian_concentrate_fixture", 8),
    "stun": ("CXBarbStun", "riiablo_barb_stun_", {139: (0x70, 0x3B)}, "barbarian_stun_fixture", 10),
    "bash": ("CXBarbBash", "riiablo_barb_bash_", {126: (0x70, 0x3B)}, "barbarian_bash_fixture", 8),
    "leap": (NAME, PREFIX, HOTKEYS, "leap_fixture", 10),
    "buffs": (BUFF_NAME, BUFF_PREFIX, BUFF_HOTKEYS, "barbarian_buff_fixture", 12),
    "taunt": (TAUNT_NAME, "riiablo_barb_taunt_", TAUNT_HOTKEYS, "barbarian_taunt_fixture", 12),
    "battle-cry": ("CXBarbCry", "riiablo_barb_cry_", BATTLE_CRY_HOTKEYS, "barbarian_battle_cry_fixture", 20),
    "war-cry": ("CXBarbWarCry", "riiablo_barb_war_cry_", WAR_CRY_HOTKEYS, "barbarian_war_cry_fixture", 12),
    "howl": ("CXBarbHowl", "riiablo_barb_howl_", {130: (0x70, 0x3B)}, "barbarian_howl_fixture", 12),
    "grim-ward": ("CXBarbWard", "riiablo_barb_ward_", {150: (0x70, 0x3B)}, "barbarian_grim_ward_fixture", 12),
    "find-potion": ("CXBarbPotion", "riiablo_barb_potion_", {131: (0x70, 0x3B)}, "barbarian_find_potion_fixture", 8),
    "find-item": ("CXBarbItem", "riiablo_barb_item_", {142: (0x70, 0x3B)}, "barbarian_find_item_fixture", 8),
}


def run_private(home, output, fixture="leap"):
    profession = "paladin" if FIXTURES[fixture][0].startswith("CXPal") else "barbarian"
    return run_isolated(home, output, worker_script=Path(__file__).resolve(),
                        desktop_prefix=FIXTURES[fixture][1], probe=f"{profession}-{fixture}-d2gfx",
                        worker_arguments=("--fixture", fixture))


def select_barbarian_skill(win, process, hwnd, player, skill, post_message, hotkeys):
    key, scan = hotkeys[skill]
    if not (post_message(hwnd, 0x100, key, (scan << 16) | 1)
            and post_message(hwnd, 0x101, key, (scan << 16) | 0xC0000001)):
        raise OSError("Failed to post Barbarian hotkey to private HWND")
    deadline = time.monotonic() + 3
    while True:
        selected = read_selected_skill(win, process, player)
        if selected == (skill, LEVEL):
            return dict(skill_id=skill, level=LEVEL, selected_readback=list(selected),
                        delivery="PostMessageW", hwnd=hwnd, global_input=False)
        if time.monotonic() >= deadline:
            raise ValueError("Barbarian selection mismatch: expected %r, found %r" % ((skill, LEVEL), selected))
        time.sleep(.02)


def prepare(output, name, hotkeys):
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Blizzard Entertainment\Diablo II",
                        0, winreg.KEY_READ | winreg.KEY_WOW64_32KEY) as key:
        save = Path(winreg.QueryValueEx(key, "Save Path")[0])
    spec = importlib.util.spec_from_file_location("leap_fixture", ROOT / "test-character.py")
    fixture = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(fixture)
    source = (save / "CXSorc.d2s").read_bytes()
    class_id = 3 if name.startswith("CXPal") else 4
    first_class_skill = fixture.CLASS_FIRST_SKILL[class_id]
    data = bytearray(fixture.create(source, name, class_id=class_id, skill_level=0))
    stats, offset = fixture.read_stats(data)
    if name == "CXBarbThrow":
        stats[0] = 50
        stats[2] = 50  # Throwing Axe requires 40 dexterity in 1.10f.
        data[765:offset] = fixture.write_stats(stats)
        _, offset = fixture.read_stats(data)
    for index, (skill, (key, _)) in enumerate(hotkeys.items()):
        data[offset + 2 + skill - first_class_skill] = LEVEL
        struct.pack_into("<HH", data, 56 + index * 4, skill, key)
    prerequisites = {107: (97,), 133: (126,), 139: (126,), 140: (126, 133), 142: (131,), 144: (126, 139), 146: (130, 137), 147: (126, 133, 140),
                     150: (131, 142), 151: (126, 132, 139, 143, 144),
                     152: (126, 139, 144), 154: (130, 137, 138, 146, 149)}
    for prerequisite in prerequisites.get(next(iter(hotkeys)), ()):
        data[offset + 2 + prerequisite - first_class_skill] = 1
    first_skill = next(iter(hotkeys))
    if first_skill == 121:
        for prerequisite in (96, 101, 106, 111, 112, 116):
            data[offset + 2 + prerequisite - first_class_skill] = 1
    if first_skill == 112:
        data[offset + 2 + 101 - first_class_skill] = 1
    if first_skill == 117:
        for prerequisite in (97, 101, 107, 112):
            data[offset + 2 + prerequisite - first_class_skill] = 1
    if first_skill == 116:
        for prerequisite in (96, 106, 111):
            data[offset + 2 + prerequisite - first_class_skill] = 1
    if first_skill == 111:
        for prerequisite in (96, 106):
            data[offset + 2 + prerequisite - first_class_skill] = 1
    if first_skill == 106:
        data[offset + 2 + 96 - first_class_skill] = 1
    struct.pack_into("<4I", data, 120, 0, first_skill, 0, first_skill)
    struct.pack_into("<I", data, 12, fixture.checksum(data))
    equipment = "empty"
    if name == "CXBarbSpin" or class_id == 3:
        from poison_dagger_fixture import EMPTY_TAIL, ITEM, ITEM_SHA256
        record = ITEM.read_bytes()
        if data[offset + 32:] != EMPTY_TAIL or hashlib.sha256(record).hexdigest() != ITEM_SHA256:
            raise ValueError("Single-axe capture requires a naked save and the validated item template")
        bits = int.from_bytes(record, "little")
        bits &= ~(((1 << 32) - 1) << 76)
        bits |= int.from_bytes(b"hax ", "little") << 76
        data[offset + 32:] = struct.pack("<2sH", b"JM", 1) + bits.to_bytes(len(record), "little") + EMPTY_TAIL[4:]
        equipment = "hax/RARM"
        if name in ("CXPalSmite", "CXPalZeal", "CXPalShield"):
            shield = int.from_bytes(record, "little")
            shield &= ~(((1 << 32) - 1) << 76 | 15 << 61)
            shield |= int.from_bytes(b"buc ", "little") << 76 | 5 << 61
            shield ^= 1 << 115
            # Armor stores an 11-bit defense value (with save add 10) before durability.
            shield = (shield & ((1 << 157) - 1)) | (14 << 157) | ((shield >> 157) << 168)
            data[offset + 32:] = (struct.pack("<2sH", b"JM", 2) + bits.to_bytes(len(record), "little")
                                  + shield.to_bytes(len(record) + 2, "little") + EMPTY_TAIL[4:])
            equipment += ", buc/LARM"
        struct.pack_into("<I", data, 16, 0)
        struct.pack_into("<I", data, 8, len(data))
        struct.pack_into("<I", data, 12, fixture.checksum(data))
    if name in ("CXBarbSwing", "CXBarbThrow", "CXBarbFrenzy"):
        from poison_dagger_fixture import EMPTY_TAIL, ITEM, ITEM_SHA256
        main = ITEM.read_bytes()
        if data[offset + 32:] != EMPTY_TAIL or hashlib.sha256(main).hexdigest() != ITEM_SHA256:
            raise ValueError("Dual-weapon capture requires a naked save and the validated dagger record")
        off = bytearray(main)
        off[7] = (off[7] & 0x1f) | (5 << 5) # LARM, low three bits of the body slot
        off[8] &= 0xfe # LARM, high bit of the body slot
        off[14] ^= 8 # Give the second dagger a distinct item fingerprint at bit 115.
        if name == "CXBarbThrow":
            def throwing_record(record, code, durability):
                # Preserve the normal equipped item's header, then encode both
                # durability fields and the throwing weapon's 9-bit quantity.
                packed = int.from_bytes(record, "little")
                packed &= (1 << 157) - 1
                packed &= ~(((1 << 32) - 1) << 76)
                packed |= int.from_bytes(code, "little") << 76
                packed |= durability << 157
                packed |= durability << 165
                packed |= 30 << 174
                packed |= 511 << 183
                return packed.to_bytes(24, "little")
            main = throwing_record(main, b"tkf ", 4)
            off = throwing_record(off, b"tax ", 6)
        data[offset + 32:] = struct.pack("<2sH", b"JM", 2) + main + off + EMPTY_TAIL[4:]
        struct.pack_into("<I", data, 16, 0)
        struct.pack_into("<I", data, 8, len(data))
        struct.pack_into("<I", data, 12, fixture.checksum(data))
        equipment = "tkf/RARM, tax/LARM" if name == "CXBarbThrow" else "dgr/RARM, dgr/LARM"
    target = save / (name + ".d2s")
    if target.exists():
        current = target.read_bytes()
        current_stats, pos = fixture.read_stats(current)
        if name == "CXBarbThrow" and current_stats.get(2, 0) < 40:
            raise ValueError("Existing Double Throw fixture cannot equip the throwing axe")
        if name in ("CXBarbSwing", "CXBarbFrenzy"):
            current_items = current[pos + 32:]
            expected_items = data[offset + 32:]
            if current_items[:4] != expected_items[:4] or current_items[4:] != expected_items[4:]:
                raise ValueError("Existing dual-weapon fixture equipment differs from the validated pair")
        if name in ("CXPalSmite", "CXPalZeal", "CXPalShield") and current[pos + 32:] != data[offset + 32:]:
            raise ValueError("Existing Paladin fixture equipment differs from the validated pair")
        if (current[20:36] != data[20:36] or current[40] != class_id
                or current[pos:pos + 36] != data[offset:offset + 36]
                or fixture.checksum(current) != struct.unpack_from("<I", current, 12)[0]
                or tuple(value & 0xffff for value in struct.unpack_from("<16I", current, 56))
                != tuple(value & 0xffff for value in struct.unpack_from("<16I", data, 56))):
            raise ValueError("Existing " + name + " does not match the dedicated fixture")
        data = current
    else:
        with target.open("xb") as stream:
            stream.write(data)
    (output / (name + "-input.d2s")).write_bytes(data)
    return dict(character=name, skills=dict.fromkeys(hotkeys, LEVEL), equipment=equipment,
                sha256=hashlib.sha256(data).hexdigest())


def worker(home, output, fixture="leap"):
    output.mkdir(parents=True, exist_ok=False)
    win = Win32()
    report = dict(status="starting", cleanup_attention_required=False,
                  switched_desktop=False, global_input=False)
    capture = output / "capture-run"
    try:
        current = win.get_thread_desktop(api(win.k, "GetCurrentThreadId", W.DWORD)())
        report["desktop"] = desktop_name(win, current)
        name, prefix, hotkeys, fixture_field, seconds = FIXTURES[fixture]
        if not report["desktop"].startswith(prefix) or report["desktop"] == input_desktop_name(win):
            raise ValueError("Barbarian capture requires its non-input desktop")
        if existing_loader_pids():
            raise ValueError("Another original game appeared")
        report["fixture"] = prepare(output, name, hotkeys)
        profession = "paladin" if name.startswith("CXPal") else "barbarian"
        batches = [dict(name="leap-pair" if fixture == "leap" else f"{profession}-{fixture}",
                        collector="native_runtime_trace",
                        scenario=dict(scope="update-target-damage", seconds=seconds,
                                      input="d2gfx_callchain", render_state="minimized",
                                      skill=next(iter(hotkeys)), level=LEVEL,
                                      **{"class": 3 if profession == "paladin" else 4, fixture_field: True}))]
        if fixture in ("grim-ward", "find-potion", "find-item"):
            batches[0]["scenario"].update(prepare_corpse=True, target_corpse=True)
        job = output / "private-capture-job.json"
        write_json(job, dict(character=name, entry_visibility="visible", batches=batches))
        write_json(output / "summary.json", report)
        report["capture_exit_code"] = run(SimpleNamespace(
            home=home, job=job, output=capture, loader_wait=1, ready_timeout=180,
            entry_seconds=240, session_seconds=180, batch_timeout=90))
        report["status"] = "passed" if report["capture_exit_code"] == 0 else "failed"
    except Exception as error:
        report.update(status="failed", error=str(error), traceback=traceback.format_exc())
    finally:
        capture_report = capture / "orchestrator.json"
        if capture_report.exists():
            report["capture"] = json.loads(capture_report.read_text(encoding="utf8"))
            report["cleanup_attention_required"] = bool(report["capture"].get("session_left_running_for_cleanup"))
            pid = report["capture"].get("loader_pid")
            if pid and not report["cleanup_attention_required"]:
                try:
                    if pid in existing_loader_pids():
                        report["owned_game_force_closed"] = close_loader(pid)
                    report["owned_game_closed"] = pid not in existing_loader_pids()
                    if not report["owned_game_closed"]:
                        raise RuntimeError("Owned Barbarian fixture remains running")
                except Exception as error:
                    report.update(status="failed", cleanup_attention_required=True, cleanup_error=str(error))
        write_json(output / "summary.json", report)
    return 0 if report["status"] == "passed" else 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worker", action="store_true", required=True)
    parser.add_argument("--home", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--fixture", choices=FIXTURES, default="leap")
    args = parser.parse_args()
    raise SystemExit(worker(args.home, args.output, args.fixture))
