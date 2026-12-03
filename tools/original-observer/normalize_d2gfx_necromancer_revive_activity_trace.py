#!/usr/bin/env python3
"""Normalize one bounded Revive trace with corpse-attributed body activity.

The corpse preparation identity stores a client unit id, while D2Gfx exposes
an opaque render index.  This normalizer reports a candidate correlation only
when the observed render index is one less than the prepared id, and preserves
the identity limitation.  It never treats an unpaired Fallen draw as Revive
evidence.
"""

import argparse
import collections
import json
from pathlib import Path
from typing import Optional


def _summary(trace: Path) -> tuple:
    collector = json.loads((trace.parent / "summary.json").read_text(encoding="utf8"))
    process = json.loads((trace.parent.parent / "summary.json").read_text(encoding="utf8"))
    return collector, process


def _identity_for(trace: Path, explicit: Optional[Path]) -> dict:
    if explicit is not None:
        return json.loads(explicit.read_text(encoding="utf8"))
    candidate = trace.parent.with_name(trace.parent.name + "-artifacts") / "corpse-preparation" / "identity.json"
    if candidate.is_file():
        return json.loads(candidate.read_text(encoding="utf8"))
    return {}


def normalize(trace: Path, identity_path: Optional[Path] = None) -> dict:
    identity = _identity_for(trace, identity_path)
    corpse_id = identity.get("corpse_client_unit_id", identity.get("corpse_id"))
    if corpse_id is None:
        raise ValueError("corpse preparation identity is required for body attribution")
    corpse_unit_id = int(corpse_id)
    target_index = corpse_unit_id - 1
    body = []
    effect = []
    windows = set()
    with trace.open(encoding="utf8") as stream:
        for line in stream:
            event = json.loads(line)
            if event.get("type") != "event":
                continue
            cell = event.get("cell", {})
            row = {
                key: event.get(key)
                for key in ("tick", "elapsed_ms", "window_state", "screen_x", "screen_y")
            }
            row.update({
                key: cell.get(key)
                for key in ("unit_type", "unit_index", "mode", "mode_token", "token",
                            "component", "component_token", "frame", "direction",
                            "overlay", "armor", "max_frames")
            })
            if row.get("window_state"):
                windows.add(row["window_state"])
            if cell.get("unit_type") == 1 and cell.get("unit_index") == target_index:
                body.append(row)
            elif cell.get("unit_type") == 3 and cell.get("unit_index") in (268, 269, 270):
                effect.append(row)
    if not body:
        raise ValueError(f"no corpse-attributed body draws for unit index {target_index}")
    if not effect:
        raise ValueError("no Revive missile draws")

    collector, process = _summary(trace)
    mode_name = lambda row: (row.get("mode_token") or "").strip()
    component_name = lambda row: (row.get("component_token") or "").strip()
    token_name = lambda row: (row.get("token") or "").strip()
    mode_counts = collections.Counter(mode_name(row) for row in body)
    direction_counts = collections.Counter(row.get("direction") for row in body)
    component_counts = collections.Counter(component_name(row) for row in body)
    positions = {(row.get("screen_x"), row.get("screen_y")) for row in body}
    mode_windows = {}
    for mode in mode_counts:
        times = [row["elapsed_ms"] for row in body if mode_name(row) == mode]
        mode_windows[mode] = {"first_elapsed_ms": min(times), "last_elapsed_ms": max(times)}
    effect_frames = [row.get("frame") for row in effect]
    result = {
        "schema": 1,
        "skill": "Revive",
        "skill_id": 95,
        "runtime_status": "observed_minimized_d2gfx_activity_partial",
        "source_trace": trace.as_posix(),
        "identity": {
            "corpse_unit_id": corpse_unit_id,
            "candidate_render_unit_index": target_index,
            "correlation": "prepared corpse id20 minus one matches the rendered FA slot; unit_index semantics can vary by unit type",
            "identity_status": "candidate_correlation_not_pointer_verified",
            "corpse_position": [identity.get("corpse_x"), identity.get("corpse_y")],
        },
        "collector": collector,
        "outer_process": {
            key: process.get(key)
            for key in ("status", "error", "target_alive_after", "finished")
        },
        "body_activity": {
            "draws": len(body),
            "components": dict(component_counts),
            "tokens": sorted({token_name(row) for row in body}),
            "modes": dict(mode_counts),
            "mode_windows": mode_windows,
            "directions": dict(direction_counts),
            "frames": sorted({row.get("frame") for row in body}),
            "window_states": sorted(windows),
            "first_elapsed_ms": min(row["elapsed_ms"] for row in body),
            "last_elapsed_ms": max(row["elapsed_ms"] for row in body),
            "screen_positions": len(positions),
            "screen_x_range": [min(x for x, _ in positions), max(x for x, _ in positions)],
            "screen_y_range": [min(y for _, y in positions), max(y for _, y in positions)],
            "first_sample": body[0],
            "last_sample": body[-1],
            "samples_head": body[:32],
            "samples_tail": body[-32:],
        },
        "revive_effect": {
            "draws": len(effect),
            "missile_ids": sorted({row.get("unit_index") for row in effect}),
            "frames": effect_frames,
            "frame_set": sorted(set(effect_frames)),
            "directions": sorted({row.get("direction") for row in effect}),
            "screen_positions": sorted({(row.get("screen_x"), row.get("screen_y")) for row in effect}),
            "first_elapsed_ms": min(row["elapsed_ms"] for row in effect),
            "last_elapsed_ms": max(row["elapsed_ms"] for row in effect),
        },
        "static_contract": {
            "revive_state": 96,
            "state_colorshift": 73,
            "state_color_priority": 85,
            "effect_resource": "data/global/missiles/Revive.dcc",
            "effect_frames": 25,
            "effect_directions": 1,
        },
        "limitations": [
            "body attribution uses a candidate offset correlation; D2Gfx trace does not expose the corpse pointer or an explicit unit id",
            "D2Gfx samples are non-atomic across components and do not prove exact mode transition timing",
            "the body remained in NU draws through the bounded window; attack, final death/expiry and cleanup were not captured",
            "the trace exposes no final GPU palette/tint values, so gray output remains unverified at runtime",
            "collector passed and detached cleanly, while the outer process reported Original exited",
        ],
    }
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("trace", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--identity", type=Path)
    args = parser.parse_args()
    result = normalize(args.trace, args.identity)
    args.output.write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf8")
    print(json.dumps({
        "body_draws": result["body_activity"]["draws"],
        "body_modes": result["body_activity"]["modes"],
        "effect_frames": result["revive_effect"]["frame_set"],
    }, ensure_ascii=False))
