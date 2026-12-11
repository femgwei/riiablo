"""Elevated, allow-listed original-vs-riiablo test orchestrator.

The user approves elevation once when starting this program. It launches only
the pinned Diablo II loader, the repository's bounded menu driver, the bounded
process session, and explicitly allow-listed native collectors. It is not a
general shell or arbitrary command runner.
"""
import argparse
import ctypes
import json
import os
import shutil
from pathlib import Path
import subprocess
import sys
import struct
import time
from collector_specs import (
    COLLECTORS, GOLEM_SKILL_ORDER, is_curse_skill_sequence,
    is_golem_skill_sequence, validate_collector,
)
from compare_barbarian_formulas import compare as compare_barbarian
from necromancer_curse_batch import configure_curse_save


def configure_golem_save(data, skill_offset):
    if data[skill_offset:skill_offset + 2] != b"if":
        raise ValueError("Missing Necromancer fixture skill section")
    data[skill_offset + 2:skill_offset + 32] = bytes(30)
    data[56:120] = b"\xff" * 64
    for index, skill in enumerate(GOLEM_SKILL_ORDER):
        virtual_key = 0x70 + index
        data[skill_offset + 2 + (skill - 66)] = 20
        struct.pack_into("<HH", data, 56 + index * 4, skill, virtual_key)
    struct.pack_into("<4I", data, 120, *((GOLEM_SKILL_ORDER[0],) * 4))
    return [{"skill": skill, "level": 20, "virtual_key": 0x70 + index}
            for index, skill in enumerate(GOLEM_SKILL_ORDER)]

ROOT = Path(__file__).resolve().parent
PYTHON = Path(sys.executable).resolve()
LOADER_NAME = "D2v110各版本免CD全功能启动.exe"
ALLOWED_COLLECTORS = {name: validate_collector(name, {}) for name in COLLECTORS}


class PROCESSENTRY32W(ctypes.Structure):
    _fields_ = [("dwSize", ctypes.c_ulong), ("cntUsage", ctypes.c_ulong),
                ("th32ProcessID", ctypes.c_ulong), ("th32DefaultHeapID", ctypes.c_size_t),
                ("th32ModuleID", ctypes.c_ulong), ("cntThreads", ctypes.c_ulong),
                ("th32ParentProcessID", ctypes.c_ulong), ("pcPriClassBase", ctypes.c_long),
                ("dwFlags", ctypes.c_ulong), ("szExeFile", ctypes.c_wchar * 260)]


def existing_loader_pids():
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    snapshot = kernel.CreateToolhelp32Snapshot
    snapshot.restype = ctypes.c_void_p
    snapshot.argtypes = [ctypes.c_ulong, ctypes.c_ulong]
    close = kernel.CloseHandle
    close.argtypes = [ctypes.c_void_p]
    first = kernel.Process32FirstW
    first.restype = ctypes.c_bool
    first.argtypes = [ctypes.c_void_p, ctypes.POINTER(PROCESSENTRY32W)]
    nxt = kernel.Process32NextW
    nxt.restype = ctypes.c_bool
    nxt.argtypes = [ctypes.c_void_p, ctypes.POINTER(PROCESSENTRY32W)]
    handle = snapshot(0x2, 0)
    if handle == ctypes.c_void_p(-1).value:
        raise ctypes.WinError(ctypes.get_last_error())
    result = []
    try:
        item = PROCESSENTRY32W()
        item.dwSize = ctypes.sizeof(item)
        ok = first(handle, ctypes.byref(item))
        while ok:
            if item.szExeFile.casefold() == LOADER_NAME.casefold():
                result.append(int(item.th32ProcessID))
            ok = nxt(handle, ctypes.byref(item))
    finally:
        close(handle)
    return result


def atomic_json(path, value):
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(value, indent=2, ensure_ascii=False), encoding="utf8")
    tmp.replace(path)


def is_admin():
    return bool(ctypes.windll.shell32.IsUserAnAdmin())


def read_json(path):
    return json.loads(path.read_text(encoding="utf8"))


def wait_file(path, timeout):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if path.exists():
            return
        time.sleep(0.25)
    raise TimeoutError("Timed out waiting for " + str(path))


def wait_summary(path, accepted, timeout):
    deadline = time.monotonic() + timeout
    last = None
    while time.monotonic() < deadline:
        if path.exists():
            try:
                last = read_json(path)
            except (OSError, json.JSONDecodeError):
                last = None
            if last and last.get("status") in accepted:
                return last
        time.sleep(0.25)
    diagnostic = ({"status": last.get("status"), "actions": [
        {k: action.get(k) for k in ("command_file", "status", "error")}
        for action in last.get("actions", [])]} if last else None)
    raise TimeoutError("Timed out waiting for session summary: " + str(path) +
                       (" last=" + str(diagnostic) if diagnostic else ""))


def wait_loader_ready(pid, timeout=180):
    """Wait until the pinned loader has created the real game surface.

    The Onlyer loader spends a long time in its own initialization window before
    D2Client/D2Game are mapped.  A fixed sleep races that transition and makes
    menu-driver report a false failure.  Polling is read-only and gives the
    caller a useful diagnostic when the loader really did not finish.
    """
    from observer import Win32
    win = Win32()
    required = {"d2client.dll", "d2game.dll", "d2win.dll", "d2gfx.dll"}
    deadline = time.monotonic() + timeout
    last = {}
    while time.monotonic() < deadline:
        try:
            modules = win.modules(pid)
            desktop = win.get_thread_desktop(ctypes.windll.kernel32.GetCurrentThreadId())
            windows = win.windows(desktop, pid)
            classes = sorted({item.get("class", "") for item in windows})
            last = {"modules": sorted(modules), "windows": windows, "classes": classes}
            if required.issubset(modules) and any(item.get("class") == "Diablo II" for item in windows):
                return last
        except (OSError, ValueError):
            pass
        time.sleep(0.5)
    raise TimeoutError("Timed out waiting for loader readiness: " + json.dumps(last, ensure_ascii=False))


def write_command(directory, name, command):
    directory.mkdir(parents=True, exist_ok=True)
    tmp = directory / (name + ".tmp")
    dst = directory / (name + ".json")
    atomic_json(tmp, command)
    tmp.replace(dst)
    return dst


def validate_job(job, home):
    if not isinstance(job, dict):
        raise ValueError("job must be an object")
    if "background_probe" in job:
        if job not in ({"background_probe": "paladin-fist-of-heavens-d2gfx", "entry_only": True, "character": "CXPalFist"},
                       {"background_probe": "paladin-blessed-hammer-d2gfx", "entry_only": True, "character": "CXPalHammer"},
                       {"background_probe": "paladin-holy-bolt-d2gfx", "entry_only": True, "character": "CXPalBolt"},
                       {"background_probe": "paladin-charge-d2gfx", "entry_only": True, "character": "CXPalCharge"},
                       {"background_probe": "paladin-smite-d2gfx", "entry_only": True, "character": "CXPalSmite"},
                       {"background_probe": "paladin-zeal-d2gfx", "entry_only": True, "character": "CXPalZeal"},
                       {"background_probe": "paladin-sacrifice-d2gfx", "entry_only": True, "character": "CXPalSac"},
                       {"background_probe": "paladin-vengeance-d2gfx", "entry_only": True, "character": "CXPalVeng"},
                       {"background_probe": "paladin-conversion-d2gfx", "entry_only": True, "character": "CXPalConv"},
                       {"background_probe": "paladin-holy-shield-d2gfx", "entry_only": True, "character": "CXPalShield"},
                       {"background_probe": "barbarian-whirlwind-d2gfx", "entry_only": True, "character": "CXBarbSpin"},
                       {"background_probe": "barbarian-frenzy-d2gfx", "entry_only": True, "character": "CXBarbFrenzy"},
                       {"background_probe": "barbarian-double-throw-d2gfx", "entry_only": True, "character": "CXBarbThrow"},
                       {"background_probe": "barbarian-double-swing-d2gfx", "entry_only": True, "character": "CXBarbSwing"},
                       {"background_probe": "barbarian-berserk-d2gfx", "entry_only": True, "character": "CXBarbBerserk"},
                       {"background_probe": "barbarian-concentrate-d2gfx", "entry_only": True, "character": "CXBarbConc"},
                       {"background_probe": "barbarian-stun-d2gfx", "entry_only": True, "character": "CXBarbStun"},
                       {"background_probe": "barbarian-bash-d2gfx", "entry_only": True, "character": "CXBarbBash"},
                       {"background_probe": "barbarian-find-item-d2gfx", "entry_only": True, "character": "CXBarbItem"},
                       {"background_probe": "barbarian-find-potion-d2gfx", "entry_only": True, "character": "CXBarbPotion"},
                       {"background_probe": "barbarian-grim-ward-d2gfx", "entry_only": True, "character": "CXBarbWard"},
                       {"background_probe": "barbarian-howl-d2gfx", "entry_only": True, "character": "CXBarbHowl"},
                       {"background_probe": "barbarian-war-cry-d2gfx", "entry_only": True, "character": "CXBarbWarCry"},
                       {"background_probe": "barbarian-battle-cry-d2gfx", "entry_only": True, "character": "CXBarbCry"},
                       {"background_probe": "barbarian-taunt-d2gfx", "entry_only": True, "character": "CXBarbTaunt"},
                       {"background_probe": "barbarian-buffs-d2gfx", "entry_only": True, "character": "CXBarbBuff"},
                       {"background_probe": "barbarian-leap-d2gfx", "entry_only": True, "character": "CXBarbLeap"},
                       {"background_probe": "poison-dagger-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "weaken-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "iron-maiden-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "amplify-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "bone-wall-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "teeth-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "bone-armor-hit-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "bone-armor-d2gfx", "entry_only": True, "character": "CXNecro"},
                       {"background_probe": "frozen-orb", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "blaze", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "bone-prison", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "bone-spear", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "poison-javelin", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "plague-javelin", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "firestorm", "entry_only": True, "character": "CXSorc"},
                       {"background_probe": "druid-elemental-batch", "entry_only": True, "character": "CXDruBatch"},
                       {"background_probe": "druid-elemental-batch", "entry_only": True, "character": "CXDruBatch", "firestorm_callbacks": True},
                       {"background_probe": "druid-surface-batch", "entry_only": True, "character": "CXDruSurface"},
                       {"background_probe": "druid-wind-batch", "entry_only": True, "character": "CXDruWind"},
                       {"background_probe": "druid-wind-batch", "entry_only": True, "character": "CXDruWind", "wind_passive": True},
                       {"background_probe": "druid-surface-batch", "entry_only": True, "character": "CXDruSurface", "volcano_hits": True},
                       {"background_probe": "inferno", "entry_only": True, "character": "CXInferno"},
                       {"background_probe": "arctic-blast", "entry_only": True, "character": "CXArctic"},
                       {"background_probe": "druid-storm", "entry_only": True, "character": "CXDruState"},
                       {"background_probe": "druid-wolf", "entry_only": True, "character": "CXDruWolf"},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven"},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_level": 5},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_level": 5, "raven_casts": 5},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_level": 5, "raven_casts": 5, "raven_cast_spacing": 0.9},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_level": 8, "raven_casts": 5, "raven_cast_spacing": 0.9},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_level": 20, "raven_casts": 5, "raven_cast_spacing": 0.9},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_advance": True},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True, "raven_profile": "natural-life"},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True, "raven_profile": "town-orbit"},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True, "raven_seconds": 40},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True, "raven_seconds": 60, "raven_profile": "attack-natural-long"},
                       {"background_probe": "druid-raven", "entry_only": True, "character": "CXDruRaven", "raven_harness": True, "raven_level": 5, "raven_seconds": 60, "raven_profile": "attack-natural-long"},
                       {"background_probe": "arctic-blast", "entry_only": True, "character": "CXArctic", "birth_release": True},
                       {"background_probe": "arctic-blast", "entry_only": True, "character": "CXArctic", "birth_release": True, "turn_probe": True},
                       {"background_probe": "enchant", "entry_only": True, "character": "CXEnchant"},
                       {"background_probe": "molten-boulder", "entry_only": True, "character": "CXMolten"},
                       {"background_probe": "molten-boulder", "entry_only": True, "character": "CXMolten", "expiry_probe": True},
                       {"background_probe": "molten-boulder", "entry_only": True, "character": "CXMolten", "direction_batch": True},
                       {"background_probe": "poison-javelin", "entry_only": True, "character": "CXSorc", "direction_batch": True}):
            raise ValueError("background_probe accepts only the fixed registered private-desktop experiments")
    character = job.get("character", "CXSorc")
    if job.get("cleanup_only") and job != {
            "cleanup_only": True, "character": "CXNecro", "lifecycle": "restart", "entry_only": True}:
        raise ValueError("cleanup_only accepts only the pinned Necromancer loader cleanup job")
    if character not in ("CXSorc", "CXNecro", "CXArctic", "CXDruBatch", "CXDruSurface", "CXDruWind", "CXDruState", "CXDruRaven", "CXDruWolf", "CXEnchant", "CXInferno", "CXMolten", "CXPortal", "CXBarb", "CXBarbWW", "CXBarbLeap", "CXBarbBuff", "CXBarbTaunt", "CXBarbCry", "CXBarbWarCry", "CXBarbHowl", "CXBarbWard", "CXBarbPotion", "CXBarbItem", "CXBarbBash", "CXBarbStun", "CXBarbConc", "CXBarbBerserk", "CXBarbSwing", "CXBarbThrow", "CXBarbFrenzy", "CXBarbSpin", "aaa", "MapWalk", "Census", "CensusB", "CensusSorc"):
        paladin_fixture = {"CXPalCharge": "charge", "CXPalSmite": "smite",
                           "CXPalZeal": "zeal", "CXPalSac": "sacrifice", "CXPalVeng": "vengeance",
                           "CXPalConv": "conversion", "CXPalShield": "holy-shield", "CXPalBolt": "holy-bolt",
                           "CXPalHammer": "blessed-hammer", "CXPalFist": "fist-of-heavens"}.get(character)
        if not paladin_fixture or not (job.get("background_probe") == f"paladin-{paladin_fixture}-d2gfx"
                or len(job.get("batches", [])) == 1
                and job["batches"][0].get("scenario", {}).get(
                    f"paladin_{paladin_fixture.replace('-', '_')}_fixture")):
            raise ValueError("Only pinned capture fixtures are currently supported")
    lifecycle = job.get("lifecycle")
    if lifecycle not in (None, "restart"):
        raise ValueError("unsupported lifecycle: " + str(lifecycle))
    if job.get("fixture") not in (None, "fallen-survivor", "shaman-hydra", "shaman-golem", "necromancer-skeleton", "necromancer-curse-batch", "necromancer-golem-batch"):
        raise ValueError("unsupported fixture")
    if job.get("fixture") in ("fallen-survivor", "shaman-hydra", "shaman-golem") and (character != "CXSorc" or lifecycle != "restart"):
        raise ValueError("fallen-survivor requires CXSorc and restart")
    if job.get("fixture") == "necromancer-skeleton" and (character != "CXNecro" or lifecycle != "restart"):
        raise ValueError("necromancer-skeleton requires CXNecro and restart")
    if job.get("fixture") == "necromancer-curse-batch" and (character != "CXNecro" or lifecycle != "restart"):
        raise ValueError("necromancer-curse-batch requires CXNecro and restart")
    if job.get("fixture") == "necromancer-golem-batch" and (character != "CXNecro" or lifecycle != "restart"):
        raise ValueError("necromancer-golem-batch requires CXNecro and restart")
    if job.get("entry_visibility", "hidden") not in ("hidden", "visible"):
        raise ValueError("entry_visibility must be hidden or visible")
    batches = job.get("batches", [])
    entry_only = bool(job.get("entry_only", False))
    if entry_only and batches:
        raise ValueError("entry_only jobs cannot contain collector batches")
    if not entry_only and (not batches or len(batches) > 256):
        raise ValueError("job.batches must contain 1..256 entries")
    seen = set()
    for index, batch in enumerate(batches):
        if not isinstance(batch, dict):
            raise ValueError("batch %d is not an object" % index)
        name = batch.get("name", "batch-%03d" % index)
        if name in seen or not name or any(ch not in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_" for ch in name):
            raise ValueError("invalid or duplicate batch name: " + str(name))
        seen.add(name)
        collector = batch.get("collector", "native_cast")
        if collector not in ALLOWED_COLLECTORS:
            raise ValueError("collector is not allow-listed: " + str(collector))
        native = validate_collector(collector, batch.get("scenario", {}))
        if batch.get("scenario", {}).get("paladin_charge_fixture") and character != "CXPalCharge":
            raise ValueError("Charge capture requires the dedicated CXPalCharge save")
        if batch.get("scenario", {}).get("paladin_smite_fixture") and character != "CXPalSmite":
            raise ValueError("Smite capture requires the dedicated CXPalSmite save")
        if batch.get("scenario", {}).get("paladin_zeal_fixture") and character != "CXPalZeal":
            raise ValueError("Zeal capture requires the dedicated CXPalZeal save")
        if batch.get("scenario", {}).get("paladin_sacrifice_fixture") and character != "CXPalSac":
            raise ValueError("Sacrifice capture requires the dedicated CXPalSac save")
        if batch.get("scenario", {}).get("paladin_vengeance_fixture") and character != "CXPalVeng":
            raise ValueError("Vengeance capture requires the dedicated CXPalVeng save")
        if batch.get("scenario", {}).get("paladin_conversion_fixture") and character != "CXPalConv":
            raise ValueError("Conversion capture requires the dedicated CXPalConv save")
        if batch.get("scenario", {}).get("paladin_holy_shield_fixture") and character != "CXPalShield":
            raise ValueError("Holy Shield capture requires the dedicated CXPalShield save")
        if batch.get("scenario", {}).get("paladin_holy_bolt_fixture") and character != "CXPalBolt":
            raise ValueError("Holy Bolt capture requires the dedicated CXPalBolt save")
        if batch.get("scenario", {}).get("paladin_blessed_hammer_fixture") and character != "CXPalHammer":
            raise ValueError("Blessed Hammer capture requires the dedicated CXPalHammer save")
        if batch.get("scenario", {}).get("paladin_fist_of_heavens_fixture") and character != "CXPalFist":
            raise ValueError("Fist of the Heavens capture requires the dedicated CXPalFist save")
        if batch.get("scenario", {}).get("barbarian_whirlwind_fixture") and character != "CXBarbSpin":
            raise ValueError("Whirlwind capture requires the dedicated CXBarbSpin save")
        if batch.get("scenario", {}).get("barbarian_frenzy_fixture") and character != "CXBarbFrenzy":
            raise ValueError("Frenzy capture requires the dedicated CXBarbFrenzy save")
        if batch.get("scenario", {}).get("barbarian_double_throw_fixture") and character != "CXBarbThrow":
            raise ValueError("Double Throw capture requires the dedicated CXBarbThrow save")
        if batch.get("scenario", {}).get("barbarian_double_swing_fixture") and character != "CXBarbSwing":
            raise ValueError("Double Swing capture requires the dedicated CXBarbSwing save")
        if batch.get("scenario", {}).get("barbarian_berserk_fixture") and character != "CXBarbBerserk":
            raise ValueError("Berserk capture requires the dedicated CXBarbBerserk save")
        if batch.get("scenario", {}).get("barbarian_concentrate_fixture") and character != "CXBarbConc":
            raise ValueError("Concentrate capture requires the dedicated CXBarbConc save")
        if batch.get("scenario", {}).get("barbarian_stun_fixture") and character != "CXBarbStun":
            raise ValueError("Stun capture requires the dedicated CXBarbStun save")
        if batch.get("scenario", {}).get("barbarian_bash_fixture") and character != "CXBarbBash":
            raise ValueError("Bash capture requires the dedicated CXBarbBash save")
        if batch.get("scenario", {}).get("leap_fixture") and character != "CXBarbLeap":
            raise ValueError("Leap capture requires the dedicated CXBarbLeap save")
        if batch.get("scenario", {}).get("barbarian_buff_fixture") and character != "CXBarbBuff":
            raise ValueError("Buff capture requires the dedicated CXBarbBuff save")
        if batch.get("scenario", {}).get("barbarian_taunt_fixture") and character != "CXBarbTaunt":
            raise ValueError("Taunt capture requires the dedicated CXBarbTaunt save")
        if batch.get("scenario", {}).get("barbarian_battle_cry_fixture") and character != "CXBarbCry":
            raise ValueError("Battle Cry capture requires the dedicated CXBarbCry save")
        if batch.get("scenario", {}).get("barbarian_war_cry_fixture") and character != "CXBarbWarCry":
            raise ValueError("War Cry capture requires the dedicated CXBarbWarCry save")
        if batch.get("scenario", {}).get("barbarian_howl_fixture") and character != "CXBarbHowl":
            raise ValueError("Howl capture requires the dedicated CXBarbHowl save")
        if batch.get("scenario", {}).get("barbarian_grim_ward_fixture") and character != "CXBarbWard":
            raise ValueError("Grim Ward capture requires the dedicated CXBarbWard save")
        if batch.get("scenario", {}).get("barbarian_find_potion_fixture") and character != "CXBarbPotion":
            raise ValueError("Find Potion capture requires the dedicated CXBarbPotion save")
        if batch.get("scenario", {}).get("barbarian_find_item_fixture") and character != "CXBarbItem":
            raise ValueError("Find Item capture requires the dedicated CXBarbItem save")
        if not native.is_file():
            raise ValueError("build collector before launch: " + str(native))
    if job.get("fixture") == "necromancer-curse-batch":
        scenarios = [batch.get("scenario", {}) for batch in batches]
        if not is_curse_skill_sequence([scenario.get("skill") for scenario in scenarios]):
            raise ValueError("curse batch skills must follow the reviewed order without duplicates")
        for scenario in scenarios:
            if (scenario.get("select_skill") is not True or scenario.get("target_nearby_monster") is not True
                    or scenario.get("class") != 2 or scenario.get("level") != 20
                    or scenario.get("input") != "d2gfx_callchain"):
                raise ValueError("every curse batch entry requires verified level20 private-HWND selection and a visible target")
            if scenario.get("prepare_necromancer_target") is not True or scenario.get("reuse_prepared_target"):
                raise ValueError("each curse batch entry must prepare a fresh target immediately before casting")
    if job.get("fixture") == "necromancer-golem-batch":
        scenarios = [batch.get("scenario", {}) for batch in batches]
        if len(scenarios) != 1:
            raise ValueError("golem batch requires one shared native D2Gfx attach")
        scenario = scenarios[0]
        if (scenario.get("select_skill") is not True
                or scenario.get("class") != 2 or scenario.get("level") != 20
                or scenario.get("input") != "d2gfx_callchain"
                or not is_golem_skill_sequence(scenario.get("golem_sequence"))
                or scenario.get("skill") != scenario["golem_sequence"][0]):
            raise ValueError("golem batch requires ordered level20 private-HWND skill selection")
    if not (home / LOADER_NAME).is_file():
        raise ValueError("loader is missing: " + str(home / LOADER_NAME))


def close_loader(pid, timeout=20):
    """Close one pinned loader; force only after WM_CLOSE is ignored."""
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    user32.EnumWindows.argtypes = [ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p), ctypes.c_void_p]
    user32.EnumWindows.restype = ctypes.c_bool
    user32.GetWindowThreadProcessId.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_ulong)]
    user32.GetWindowThreadProcessId.restype = ctypes.c_ulong
    user32.PostMessageW.argtypes = [ctypes.c_void_p, ctypes.c_uint, ctypes.c_size_t, ctypes.c_ssize_t]
    user32.PostMessageW.restype = ctypes.c_bool
    windows = []
    callback_type = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p)
    def collect(hwnd, _):
        owner = ctypes.c_ulong()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(owner))
        if owner.value == pid:
            windows.append(hwnd)
        return True
    user32.EnumWindows(callback_type(collect), None)
    if not windows:
        raise RuntimeError("restart requested but loader has no top-level window")
    posted = any(user32.PostMessageW(hwnd, 0x0010, 0, 0) for hwnd in windows)
    if not posted:
        raise ctypes.WinError(ctypes.get_last_error())
    handle = kernel32.OpenProcess(0x00100000, False, pid)  # SYNCHRONIZE
    if not handle:
        raise ctypes.WinError(ctypes.get_last_error())
    try:
        wait = kernel32.WaitForSingleObject
        wait.argtypes = [ctypes.c_void_p, ctypes.c_uint]
        wait.restype = ctypes.c_uint
        if wait(handle, timeout * 1000) == 0:
            return False
    finally:
        kernel32.CloseHandle(handle)
    terminate = kernel32.OpenProcess(0x0001 | 0x00100000, False, pid)  # TERMINATE|SYNCHRONIZE
    if not terminate:
        raise ctypes.WinError(ctypes.get_last_error())
    try:
        kernel32.TerminateProcess.argtypes = [ctypes.c_void_p, ctypes.c_uint]
        kernel32.TerminateProcess.restype = ctypes.c_bool
        if not kernel32.TerminateProcess(terminate, 0):
            raise ctypes.WinError(ctypes.get_last_error())
        if kernel32.WaitForSingleObject(terminate, 5000) != 0:
            raise TimeoutError("forced loader termination did not complete")
    finally:
        kernel32.CloseHandle(terminate)
    return True


def run(args):
    if os.name != "nt":
        raise RuntimeError("The orchestrator requires Windows")
    if not is_admin():
        raise PermissionError("Start this orchestrator once with RunAs administrator")
    home = args.home.resolve()
    job = read_json(args.job)
    validate_job(job, home)
    if job.get("background_probe") in ("barbarian-leap-d2gfx", "barbarian-buffs-d2gfx", "barbarian-taunt-d2gfx",
                                       "barbarian-battle-cry-d2gfx", "barbarian-war-cry-d2gfx", "barbarian-howl-d2gfx",
                                       "barbarian-grim-ward-d2gfx", "barbarian-find-potion-d2gfx", "barbarian-find-item-d2gfx",
                                       "barbarian-bash-d2gfx", "barbarian-stun-d2gfx", "barbarian-concentrate-d2gfx",
                                       "barbarian-berserk-d2gfx", "barbarian-double-swing-d2gfx",
                                       "barbarian-double-throw-d2gfx", "barbarian-frenzy-d2gfx",
                                       "barbarian-whirlwind-d2gfx"):
        from barbarian_leap_background import run_private
        return run_private(home, args.output, fixture=job["background_probe"].removeprefix("barbarian-").removesuffix("-d2gfx"))
    if job.get("background_probe") in ("paladin-charge-d2gfx", "paladin-smite-d2gfx",
                                       "paladin-zeal-d2gfx", "paladin-sacrifice-d2gfx",
                                       "paladin-vengeance-d2gfx", "paladin-conversion-d2gfx",
                                       "paladin-holy-shield-d2gfx", "paladin-holy-bolt-d2gfx",
                                       "paladin-blessed-hammer-d2gfx", "paladin-fist-of-heavens-d2gfx"):
        from barbarian_leap_background import run_private
        return run_private(home, args.output, fixture=job["background_probe"].removeprefix("paladin-").removesuffix("-d2gfx"))
    if job.get("background_probe") == "poison-dagger-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, poison_dagger=True)
    if job.get("background_probe") == "weaken-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, weaken=True)
    if job.get("background_probe") == "iron-maiden-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, iron_maiden=True)
    if job.get("background_probe") == "amplify-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, amplify=True)
    if job.get("background_probe") == "bone-wall-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, bone_wall=True)
    if job.get("background_probe") == "teeth-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, teeth=True)
    if job.get("background_probe") == "bone-armor-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "bone-armor-hit-d2gfx":
        from bone_armor_background import run_private
        return run_private(home, args.output, depletion=True)
    if job.get("background_probe") == "frozen-orb":
        from frozen_orb_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "blaze":
        from blaze_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "bone-prison":
        from bone_prison_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "poison-javelin":
        from poison_javelin_background import run_private
        return run_private(home, args.output, job.get("direction_batch", False))
    if job.get("background_probe") == "plague-javelin":
        from poison_javelin_background import run_private
        return run_private(home, args.output, plague=True)
    if job.get("background_probe") == "firestorm":
        from poison_javelin_background import run_private
        return run_private(home, args.output, firestorm=True)
    if job.get("background_probe") == "arctic-blast":
        from arctic_blast_background import run_private
        return run_private(home, args.output,birth_release=job.get('birth_release',False),turn_probe=job.get('turn_probe',False))
    if job.get("background_probe") == "druid-storm":
        from druid_storm_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "druid-wolf":
        from druid_wolf_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "druid-raven":
        from druid_raven_background import run_private
        return run_private(home, args.output, job.get("raven_level", 1), job.get("raven_casts", 1), job.get("raven_cast_spacing", .18), job.get("raven_seconds", 16), job.get("raven_advance", False), job.get("raven_harness", False), job.get("raven_profile", "attack-natural"))
    if job.get("background_probe") == "inferno":
        from inferno_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "enchant":
        from enchant_background import run_private
        return run_private(home, args.output)
    if job.get("background_probe") == "molten-boulder":
        from molten_boulder_background import run_private
        return run_private(home, args.output, job.get("expiry_probe", False), job.get("direction_batch", False))
    if job.get("background_probe") == "druid-elemental-batch":
        from molten_boulder_background import run_private
        return run_private(home, args.output, class_batch=True, firestorm_callbacks=job.get("firestorm_callbacks", False))
    if job.get("background_probe") == "druid-wind-batch":
        from molten_boulder_background import run_private
        return run_private(home, args.output, wind_batch=True, wind_passive=job.get("wind_passive", False))
    if job.get("background_probe") == "druid-surface-batch":
        from molten_boulder_background import run_private
        return run_private(home, args.output, surface_batch=True, volcano_hits=job.get("volcano_hits", False))
    if job.get("background_probe") == "bone-spear":
        from bone_spear_background import run_private
        return run_private(home, args.output)
    if args.output.exists():
        raise FileExistsError("output directory already exists; choose a new run directory: " + str(args.output))
    args.output.mkdir(parents=True, exist_ok=False)
    report = {
        "status": "starting",
        "job": str(args.job.resolve()),
        "home": str(home),
        "character": job.get("character", "CXSorc"),
        "batches": [],
        "elevation": "administrator",
        "scope": "allow-listed original loader/menu/process session; no arbitrary shell",
    }
    atomic_json(args.output / "orchestrator.json", report)
    loader = None
    loader_pid = None
    session = None
    try:
        if any(batch.get("collector") == "barbarian_formulas" for batch in job.get("batches", [])):
            port_source = ROOT.parent.parent / "core" / "build" / "barbarian-batch"
            if not (port_source / "formula-values.csv").is_file():
                raise ValueError("run :core:barbarianRegression before native collection")
            # Freeze comparison input before starting the debugger.
            shutil.copytree(port_source, args.output / "riiablo-input")
        loader_path = home / LOADER_NAME
        existing = existing_loader_pids()
        if len(existing) > 1:
            raise RuntimeError("multiple matching loader processes; refusing to choose one")
        if existing and job.get("lifecycle") == "restart":
            report["loader_restarted_from"] = existing[0]
            report["loader_forced_termination"] = close_loader(existing[0])
            existing = []
        if job.get("cleanup_only"):
            report["status"] = "passed"
            report["meaning"] = "pinned original loader exited; no launch, input or capture"
            return 0
        if job.get("fixture") in ("fallen-survivor", "shaman-hydra", "shaman-golem", "necromancer-skeleton", "necromancer-curse-batch", "necromancer-golem-batch"):
            # Only the repository-owned CXSorc fixture is replaced, after the
            # old process exits so it cannot overwrite the new save on exit.
            import importlib.util
            import struct
            import winreg
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER,
                    r"Software\Blizzard Entertainment\Diablo II", 0,
                    winreg.KEY_READ | winreg.KEY_WOW64_32KEY) as key:
                save = Path(winreg.QueryValueEx(key, "Save Path")[0])
            fixture_name = "CXNecro" if job.get("fixture") in ("necromancer-skeleton", "necromancer-curse-batch", "necromancer-golem-batch") else "CXSorc"
            target = save / (fixture_name + ".d2s")
            source_target = (save / "CXSorc.d2s") if fixture_name == "CXNecro" and not target.exists() else target
            original = source_target.read_bytes()
            (args.output / (fixture_name + "-before.d2s")).write_bytes(original)
            spec = importlib.util.spec_from_file_location("fallen_fixture", ROOT / "test-character.py")
            fixture = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(fixture)
            golem = job.get("fixture") == "shaman-golem"
            necro = job.get("fixture") in ("necromancer-skeleton", "necromancer-curse-batch", "necromancer-golem-batch")
            curse_batch = job.get("fixture") == "necromancer-curse-batch"
            golem_batch = job.get("fixture") == "necromancer-golem-batch"
            necro_skill = 70
            if necro:
                scenarios = [batch.get("scenario", {}) for batch in job.get("batches", [])]
                requested = [scenario.get("skill") for scenario in scenarios
                             if scenario.get("skill") is not None]
                if requested and any(skill not in (66, 67, 68, 70, 71, 72, 73, 74, 75, 76, 77, 78, 80, 81, 82, 83, 85, 86, 87, 91, 92, 93, 94, 95) for skill in requested):
                    raise ValueError("Necromancer fixture supports Amplify Damage (66), Teeth (67), Weaken (72), Poison Dagger (73), Bone Armor (68), Iron Maiden (76), 70, 74, Clay Golem (75), Bone Wall (78), 80, 83, Blood Golem (85), Poison Nova (92), Bone Spirit (93), Fire Golem (94) and Revive (95)")
                if curse_batch and not is_curse_skill_sequence(requested):
                    raise ValueError("Necromancer curse fixture skills must follow the reviewed order")
                if golem_batch and not is_golem_skill_sequence(requested):
                    raise ValueError("Necromancer golem fixture skills must follow the reviewed order")
                if requested and not curse_batch and not golem_batch and any(skill != requested[0] for skill in requested):
                    raise ValueError("necromancer-skeleton fixture requires one summon skill per job")
                necro_skill = requested[0] if requested else 70
            data = bytearray(fixture.create(original, fixture_name, class_id=2 if (golem or necro) else 1, skill_level=20))
            stats, end = fixture.read_stats(data)
            for stat in range(6, 12): stats[stat] = 8000 << 8
            data[765:end] = fixture.write_stats(stats)
            if job.get("fixture") in ("shaman-hydra", "shaman-golem"):
                _, skill_offset = fixture.read_stats(data)
                if data[skill_offset:skill_offset+2] != b"if":
                    raise ValueError("Missing fixture skill section")
                data[skill_offset+2+(75-66 if golem else 62-36)] = 1
            if necro:
                _, skill_offset = fixture.read_stats(data)
                if data[skill_offset:skill_offset+2] != b"if":
                    raise ValueError("Missing Necromancer fixture skill section")
                if curse_batch:
                    curse_skills = configure_curse_save(data, skill_offset)
                elif golem_batch:
                    golem_skills = configure_golem_save(data, skill_offset)
                else:
                    data[skill_offset + 2 + (necro_skill - 66)] = 20
            # Fire Bolt on both active buttons and swapped slots: one
            # ordinary targeted click can kill a Blood Moor Fallen.
            struct.pack_into("<4I", data, 120, *((necro_skill,)*4 if necro else ((66,66,66,66) if golem else (36,36,36,36))))
            dagger_equipment = None
            if necro and necro_skill == 73:
                from poison_dagger_fixture import equip_fixed_dagger
                data, dagger_equipment = equip_fixed_dagger(data, fixture)
            struct.pack_into("<I", data, 8, len(data))
            struct.pack_into("<I", data, 12, fixture.checksum(data))
            target.write_bytes(data)
            report["prepared_fixture"] = {"name": fixture_name, "life": 8000,
                "mana": 8000, "firebolt_level": 20, "backup": str(args.output / (fixture_name + "-before.d2s"))}
            if job.get("fixture") == "shaman-hydra":
                report["prepared_fixture"]["hydra_level"] = 1
            if golem:
                report["prepared_fixture"]["class_id"] = 2
                report["prepared_fixture"]["clay_golem_level"] = 1
                report["prepared_fixture"].pop("firebolt_level", None)
            if necro:
                report["prepared_fixture"]["class_id"] = 2
                report["prepared_fixture"]["summon_skill"] = necro_skill
                report["prepared_fixture"]["summon_skill_level"] = 20
                if curse_batch:
                    report["prepared_fixture"]["curse_skills"] = curse_skills
                    report["prepared_fixture"].pop("summon_skill", None)
                    report["prepared_fixture"].pop("summon_skill_level", None)
                elif golem_batch:
                    report["prepared_fixture"]["golem_skills"] = golem_skills
                    report["prepared_fixture"].pop("summon_skill", None)
                    report["prepared_fixture"].pop("summon_skill_level", None)
                if dagger_equipment is not None:
                    report["prepared_fixture"]["equipment"] = dagger_equipment
                report["prepared_fixture"].pop("firebolt_level", None)
        if existing:
            loader_pid = existing[0]
            report["loader_reused"] = True
        else:
            startup = subprocess.STARTUPINFO()
            if job.get("entry_visibility", "hidden") == "hidden":
                startup.dwFlags |= subprocess.STARTF_USESHOWWINDOW
                startup.wShowWindow = 0
            loader = subprocess.Popen(
                [str(loader_path), "-w", "-res800"], cwd=str(home),
                creationflags=0,
                startupinfo=startup,
            )
            loader_pid = loader.pid
            report["loader_reused"] = False
        report["loader_pid"] = loader_pid
        atomic_json(args.output / "orchestrator.json", report)
        # The loader is itself the game process for this Onlyer build.  It can
        # take well over a minute to map the game DLLs, so wait for the actual
        # window/module readiness rather than guessing with a short sleep.
        time.sleep(args.loader_wait)
        if loader is not None and loader.poll() is not None:
            raise RuntimeError("loader exited with code %s" % loader.returncode)
        report["loader_ready"] = wait_loader_ready(loader_pid, args.ready_timeout)
        atomic_json(args.output / "orchestrator.json", report)

        entry_dir = args.output / "entry"
        entry_character = job.get("character", "CXBarb") if (
            any(batch.get("scenario", {}).get("class") == 4 for batch in job["batches"])
            or "barbarian-bash" in args.job.stem.casefold()
        ) else job.get("character", "CXSorc")
        if entry_character == "aaa" and report.get("loader_reused"):
            report["entry_exit_code"] = 0
            report["entry"] = {
                "status": "reused_existing_scene",
                "character": "aaa",
                "meaning": "menu entry skipped; room census attaches read-only to the existing scene",
            }
        else:
            entry_cmd = [str(PYTHON), str(ROOT / "menu-driver.py"),
                         "--pid", str(loader_pid), "--home", str(home),
                         "--output", str(entry_dir), "--seconds", str(args.entry_seconds),
                         "--auto-single-player", "--character", entry_character,
                         ("--visible-run" if job.get("entry_visibility", "hidden") == "visible" else "--hidden-run"),
                         "--capture-layouts"]
            if entry_character in ("MapWalk", "aaa", "Census", "CensusB", "CensusSorc"):
                entry_cmd += ["--no-walk"]
            else:
                entry_cmd += ["--walk-to-level", "2"]
            entry = subprocess.run(entry_cmd, cwd=str(ROOT.parent.parent),
                                   creationflags=subprocess.CREATE_NO_WINDOW)
            report["entry_exit_code"] = entry.returncode
            entry_summary = entry_dir / "summary.json"
            if not entry_summary.exists():
                raise RuntimeError("menu entry produced no summary")
            report["entry"] = read_json(entry_summary)
            # MapWalk fixtures may intentionally start in any already-saved
            # town/act.  Only enforce a level when the job states one;
            # defaulting to level 42 made otherwise valid entry runs fail
            # before the collector could observe them.
            first_batch = (job.get("batches") or [{}])[0]
            expected_level = (first_batch.get("scenario", {}).get("level_id")
                              if entry_character == "MapWalk" else None)
            if (entry.returncode or report["entry"].get("status") not in ("scene_observed", "player_observed")
                    or report["entry"].get("player", {}).get("name") != entry_character
                    or (expected_level is not None and report["entry"].get("scene", {}).get("level_id") != expected_level)):
                raise RuntimeError("automatic entry did not reach the test world")
        atomic_json(args.output / "orchestrator.json", report)

        if job.get("entry_only", False):
            report["status"] = "passed"
            report["meaning"] = "original fixture loaded and reached the requested scene; no native collector run"
            return 0

        session_dir = args.output / "process-session"
        session_cmd = [str(PYTHON), str(ROOT / "process-session.py"),
                       "--pid", str(loader_pid), "--home", str(home),
                       "--output", str(session_dir), "--seconds", str(args.session_seconds)]
        session = subprocess.Popen(session_cmd, cwd=str(ROOT.parent.parent),
                                   creationflags=subprocess.CREATE_NO_WINDOW)
        report["session_pid"] = session.pid
        session_summary = session_dir / "summary.json"
        ready = wait_summary(session_summary, {"ready"}, 30)
        report["session_ready"] = ready["status"]
        atomic_json(args.output / "orchestrator.json", report)
        commands_dir = session_dir / "commands"
        for index, batch in enumerate(job["batches"]):
            name = batch.get("name", "batch-%03d" % index)
            command_file = write_command(commands_dir, "%03d-%s" % (index + 1, name),
                                          {"op": batch.get("collector", "native_cast"),
                                           "scenario": batch.get("scenario", {})})
            # A bounded room walk can legitimately exceed the default
            # collector timeout. Do not send stop while it is still running.
            batch_timeout = args.batch_timeout
            if batch.get("collector") == "room_census_walk":
                batch_timeout = max(batch_timeout, batch.get("scenario", {}).get("seconds", 900) + 30)
            deadline = time.monotonic() + batch_timeout
            action = None
            while time.monotonic() < deadline:
                current = read_json(session_summary)
                action = next((item for item in current.get("actions", [])
                               if item.get("command_file") == command_file.name), None)
                if action and action.get("status") != "starting":
                    break
                time.sleep(0.5)
            if not action or action.get("status") != "completed":
                raise RuntimeError("batch failed: " + name + " result=" + str(action))
            report["batches"].append({"name": name, "command_file": command_file.name,
                                      "status": action["status"],
                                      "native_result": action.get("native_result")})
            if batch.get("collector") == "barbarian_formulas":
                comparison = compare_barbarian(session_dir / command_file.stem, args.output / "riiablo-input")
                atomic_json(args.output / "barbarian-comparison.json", comparison)
                report["batches"][-1]["formula_comparison"] = {
                    key: comparison[key] for key in ("status", "compared", "native_rows", "port_rows")
                }
            atomic_json(args.output / "orchestrator.json", report)

        stop = write_command(commands_dir, "999-stop", {"op": "stop"})
        wait_summary(session_summary, {"stopped", "stopped_with_failures"}, 30)
        report["status"] = "passed"
        report["meaning"] = "requested original collectors completed; port and visual parity require separate comparisons"
        if any(batch.get("formula_comparison", {}).get("status") == "differences" for batch in report["batches"]):
            report["status"] = "differences"
            return 1
        report["stop_command"] = stop.name
        return 0
    except Exception as error:
        report["status"] = "failed"
        report["error"] = str(error)
        return 1
    finally:
        atomic_json(args.output / "orchestrator.json", report)
        # A failed batch normally leaves the session loop alive, but a native
        # helper that reports confirmed detach/cleanup no longer needs it. Stop
        # that idle loop so the resident broker can accept the next batch. Keep
        # it alive only when the helper explicitly requests cleanup attention.
        if session and session.poll() is None and report["status"] == "failed":
            attention = False
            try:
                session_summary = args.output / "process-session" / "summary.json"
                current = read_json(session_summary)
                attention = current.get("status") == "native_cleanup_attention_required"
            except Exception:
                attention = True
            if not attention:
                try:
                    write_command(args.output / "process-session" / "commands", "999-stop-after-failure", {"op": "stop"})
                    session.wait(timeout=10)
                except Exception:
                    attention = True
            if attention and session.poll() is None:
                report["session_left_running_for_cleanup"] = True
                atomic_json(args.output / "orchestrator.json", report)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--job", type=Path, required=True)
    parser.add_argument("--home", type=Path, default=Path(r"G:\BaiduNetdiskDownload\Diablo II 1.10F"))
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--loader-wait", type=float, default=1)
    parser.add_argument("--ready-timeout", type=int, default=180)
    parser.add_argument("--entry-seconds", type=int, default=240)
    parser.add_argument("--session-seconds", type=int, default=1800)
    parser.add_argument("--batch-timeout", type=int, default=180)
    args = parser.parse_args()
    if not 1 <= args.ready_timeout <= 600 or not 1 <= args.entry_seconds <= 300 or not 1 <= args.session_seconds <= 1800:
        parser.error("invalid time bounds")
    raise SystemExit(run(args))


if __name__ == "__main__":
    main()
