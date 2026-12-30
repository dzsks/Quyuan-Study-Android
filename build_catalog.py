"""Build the Android offline catalogue from W1ndys/qfnu-library-book (CC BY-NC 4.0).

Changes: merge v3.1 seat maps and the main room list, retain seat identifiers,
centres and the west library outlet preference, omit all historic statuses.
"""
import ast
import json
from decimal import Decimal, ROUND_HALF_UP
from pathlib import Path


HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "qfnu-library-book"
V31 = SOURCE / "v3.1"
OUTPUT = HERE / "app/src/main/assets/rooms.json"
ORDER = (38, 45, 39, 40, 41, 42, 21, 22, 23, 24, 16, 17, 18, 19, 20, 13, 14, 15, 12)
OUTLET_AREAS = {38, 45, 39, 40}
LIVE_ONLY = {41, 42, 21, 24}


def literal(path, name):
    """Extract constants without importing or running upstream scripts."""
    tree = ast.parse(path.read_text(encoding="utf-8-sig"))
    for node in tree.body:
        if isinstance(node, ast.Assign) and any(
            isinstance(t, ast.Name) and t.id == name for t in node.targets
        ):
            return ast.literal_eval(node.value)
    raise ValueError(f"Missing {name} in {path}")


def centre(start, size):
    """Convert an upstream seat rectangle to its centre in map percentages."""
    value = Decimal(start) + Decimal(size) / 2
    assert 0 <= value <= 100
    return float(value.quantize(Decimal("0.001"), rounding=ROUND_HALF_UP))


def build():
    rooms = literal(SOURCE / "py/get_info.py", "classroom_id_mapping")
    names = {area: name for name, area in rooms.items()}
    assert len(names) == len(rooms) == 18
    excluded = literal(V31 / "py/get_seat.py", "EXCLUDE_ID")
    assert len(excluded) == 104
    maps = {}
    ids = set()
    outlet_ids = set()
    for path in (V31 / "json/seat_info").glob("*.json"):
        rows = json.loads(path.read_text(encoding="utf-8-sig"))["data"]
        area = int(rows[0]["area"])
        assert names.setdefault(area, path.stem) == path.stem and area not in maps
        seats = []
        for row in sorted(rows, key=lambda r: int(r["no"])):
            key, no = str(row["id"]), str(row["no"])
            assert int(row["area"]) == area and key.isdecimal() and key not in ids
            assert no == row["name"] == f"{len(seats) + 1:03d}"
            ids.add(key)
            if area in OUTLET_AREAS:
                outlet_ids.add(key)
            seats.append({"no": no, "id": key, "power": area in OUTLET_AREAS and key not in excluded,
                          "x": centre(row["point_x"], row["width"]),
                          "y": centre(row["point_y"], row["height"])})
        assert len({(s["x"], s["y"]) for s in seats}) == len(seats)
        maps[area] = seats
    assert len(maps) == 15 and len(ids) == 1872
    assert set(names) == set(ORDER) and len(names) == len(ORDER) == 19
    assert set(names) - set(maps) == LIVE_ONLY
    assert excluded <= outlet_ids and len(outlet_ids - excluded) == 548
    result = []
    for area in ORDER:
        building, room = names[area].split("-", 1)
        result.append({"area": str(area), "building": building, "room": room,
                       "seats": maps.get(area, [])})
    return result


if __name__ == "__main__":
    catalog = build()
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(json.dumps(catalog, ensure_ascii=False, separators=(",", ":")) + "\n",
                      encoding="utf-8", newline="\n")
    print(f"Built {len(catalog)} rooms and {sum(len(r['seats']) for r in catalog)} seats")
