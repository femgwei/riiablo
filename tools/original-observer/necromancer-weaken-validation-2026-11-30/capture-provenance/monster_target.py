"""Read-only target selection for the bounded Teeth draw probe."""
import math


def select_visible_monster(scene, origin, project, width, height, required_id=None):
    candidates = []
    for unit in scene.get("loaded_units", []):
        if (unit.get("type") != 1 or not unit.get("position")
                or unit.get("level_id") != 2 or unit.get("mode") in (None, 0, 12)):
            continue
        if required_id is not None and unit.get("unit_id") != required_id:
            continue
        point = (unit["position"]["x"], unit["position"]["y"])
        sx, sy = project(point)
        if 8 <= sx < width - 8 and 8 <= sy < height - 80:
            candidates.append((math.dist(origin, point), unit, point))
    if not candidates:
        raise ValueError("No living screen-visible Blood Moor monster; no approach/input sent")
    _, unit, point = min(candidates, key=lambda item: item[0])
    return unit, point
