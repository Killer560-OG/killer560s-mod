"""Renews the layout guess from newly played floors: python tools/mapguess/refit.py [--floors FILE] [--history FILE] [--tune]

Takes the floors the mod kept (~/.killer560smod/shared/dungeon-floors.json, or --floors), adds the new ones to layouts.txt
(a fixed fifth is held out, by hash, so a floor never changes sides), counts LayoutModel's tables again on the rest and scores
old and new on the held-out floors. The new tables (not the floors) are written only when their log loss there is better in all and worse
at none of start/25/50/75% on any floor number with MIN_HELD held-out floors; the exit code is 3 when they are not. --tune also tries
each growth constant a step up and down, chosen on a fifth of the counted floors, never on the held-out ones. --history appends
one line of scores a run, to see the guess get better over months. --curve only prints the scores after 0, 50, 200... floors.
"""
import argparse
import collections
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
SRC = HERE.parents[1] / "src/main/java/com/killer560/hub/livemap/predict"
MODEL = SRC / "LayoutModel.java"
LAYOUTS = HERE / "layouts.txt"
MIN_HELD = 30
CONSTANTS = ["SHALLOW", "FOURTH_DOOR", "THREE_TILES", "FOUR_TILES", "NEARER", "WALK_ROOM", "SMALL_FIRST"]


def read(path):
    return path.read_text(encoding="utf-8")


def rooms_key(line):
    """What makes two lines the same floor: its number and rooms."""
    part = line.split("|")
    rooms = part[2] if part[1] in "HT" else part[1]
    return ("0" if part[0] == "E" else part[0][-1]) + "|" + ";".join(sorted(rooms.split(";")))


def add_floors(lines, record):
    have = {rooms_key(line) for line in lines}
    newest = 0
    out = list(lines)
    for floor in record.get("floors", []):
        newest = max(newest, floor["t"])
        number, rooms, doors = floor["f"].split("|")
        key = rooms_key(floor["f"])
        if key not in have:
            have.add(key)
            held = int(hashlib.md5(key.encode()).hexdigest(), 16) % 5 == 0
            out.append(f"{'E' if number == '0' else 'F' + number}|{'H' if held else 'T'}|{rooms}|{doors}")
    return out, newest


def shape(tiles):
    if len(tiles) == 2:
        return 0
    straight = len({t[0] for t in tiles}) == 1 or len({t[1] for t in tiles}) == 1
    return (1 if straight else 4) if len(tiles) == 3 else (2 if straight else 3)


def tables(lines, newest):
    big = [collections.Counter() for _ in range(8)]
    puzzles = [collections.Counter() for _ in range(8)]
    floors = [[0, 0, 0] for _ in range(8)]
    entrances = [collections.Counter() for _ in range(8)]
    for line in lines:
        name, split, rooms, _ = line.split("|")
        if split != "T":
            continue
        n = 0 if name == "E" else int(name[-1])
        kinds = collections.Counter()
        shapes = [0] * 5
        for room in rooms.split(";"):
            tiles = [room[i:i + 2] for i in range(1, len(room), 2)]
            kinds[room[0]] += 1
            if room[0] == "E":
                entrances[n][int(tiles[0][0]) + 6 * int(tiles[0][1])] += 1
            if len(tiles) > 1:
                shapes[shape(tiles)] += 1
            if n in (4, 5, 6):
                floors[n][2] += sum(t[0] == "5" for t in tiles)
        if max(shapes) < 3:
            big[{4: 3, 6: 5}.get(n, n)][int("".join(map(str, shapes)))] += 1
        puzzles[n][kinds["P"]] += 1
        floors[n][0] += 1
        floors[n][1] += kinds["R"] > 0

    def arr(values):
        return "{" + ", ".join(map(str, values)) + "}"

    def wrap(rows):
        out = []
        for row in rows:
            text = "            " + arr(row)
            while len(text) > 118:
                cut = text.rfind(", ", 0, 118) + 1
                out.append(text[:cut])
                text = "                    " + text[cut + 1:]
            out.append(text + ",")
        out[-1] = out[-1][:-1]
        return "{\n" + "\n".join(out) + "};"
    return (wrap([[x for kv in c.most_common() for x in kv] for c in big]),
            wrap([[c[k] for k in range(max(c, default=-1) + 1)] for c in puzzles]), wrap(floors),
            wrap([[x for kv in sorted(c.items()) for x in kv] for c in entrances]), newest)


def with_tables(source, made):
    for name, body in zip(("BIG_ROOMS", "PUZZLES", "FLOORS", "ENTRANCES"), made):
        source = re.sub(r"(int\[\]\[\] " + name + r" = )\{.*?\};", lambda m: m[1] + body, source, count=1, flags=re.S)
    return re.sub(r"(COUNTED_THROUGH = )\d+", lambda m: m[1] + str(made[4]), source)


def score(source, layouts, split, draws, extra=()):
    """Log loss of the F7 guess (rooms, doors) at the four levels, the picture's rows, and the loss of every floor number
    with enough held-out floors."""
    with tempfile.TemporaryDirectory(prefix="mapguess") as tmp:
        tmp = Path(tmp)
        (tmp / "LayoutModel.java").write_text(source, encoding="utf-8")
        (tmp / "layouts.txt").write_text("\n".join(layouts) + "\n", encoding="utf-8")
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(tmp / "o"), str(SRC / "LayoutGuesser.java"), str(SRC / "RoomDoorways.java"),
                        str(tmp / "LayoutModel.java"), str(HERE / "GuessEval.java")], check=True)
        out = subprocess.run(["java", "-Dpdraws=1200", *extra, "-cp", str(tmp / "o"), "GuessEval", str(tmp / "layouts.txt"), split, str(draws),
                              "200000"], check=True, capture_output=True, text=True).stdout
    loss = [(float(a), float(b)) for a, b in re.findall(r"^F7 .*loss room ([\d.]+) door ([\d.]+)", out, re.M)]
    shapes = [float(x) for x in re.findall(r"^F7 +(?:start|\d+%) +\| +([\d.]+)", out, re.M)]
    held = {name: int(n) for name, n in re.findall(r"^(E|F\d) +start +(\d+) ", out, re.M)}
    levels = {}
    for name, level, room, door in re.findall(r"^(E|F\d) +(start|\d+%) +fair .*loss room ([\d.]+) door ([\d.]+)", out, re.M):
        if held.get(name, 0) >= MIN_HELD:
            levels[name, level] = float(room) + float(door)
    return sum(a + b for a, b in loss), loss, shapes, levels


def verdict(old_total, old_levels, new_total, new_levels):
    """Why the new tables are not taken, empty when they are."""
    worse = [f"{name} {level} {old:.4f} -> {new_levels.get((name, level), 9):.4f}" for (name, level), old in old_levels.items()
             if new_levels.get((name, level), 9) > old + 0.0005]
    if worse:
        return "worse at " + ", ".join(worse)
    return "" if new_total < old_total - 0.001 else "no gain"


def tune(source, lines, draws):
    best = score(source, lines, "V", draws)[0]
    for name in CONSTANTS:
        for factor in (0.8, 1.25):
            tried = re.sub(r"(double " + name + r" = )([\d.]+)", lambda m: m[1] + f"{float(m[2]) * factor:.4g}", source)
            loss = score(tried, lines, "V", draws)[0]
            print(f"  {name} x {factor}: {loss:.4f} (best {best:.4f})")
            if loss < best - 0.005:
                source, best = tried, loss
                break
    return source


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--floors", type=Path, default=Path.home() / ".killer560smod/shared/dungeon-floors.json")
    ap.add_argument("--history", type=Path)
    ap.add_argument("--draws", type=int, default=2500)
    ap.add_argument("--tune", action="store_true")
    ap.add_argument("--curve", action="store_true")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()
    source = read(MODEL)
    lines = [line for line in read(LAYOUTS).splitlines() if line.strip()]
    if args.curve:
        empty = with_tables(source, tables([], 0))
        for n in (0, 25, 100, 400, 1086):
            total, _, shapes, _ = score(empty, lines, "H", args.draws, [f"-Dseen={LAYOUTS},{n}"])
            print(f"after {n} floors: log loss {total:.4f}, tiles in the right shape {shapes}", flush=True)
        return
    record = json.loads(read(args.floors)) if args.floors.is_file() else {}
    grown, newest = add_floors(lines, record)
    counted = int(re.search(r"COUNTED_THROUGH = (\d+)", source)[1])
    print(f"{len(lines)} floors logged, {len(grown) - len(lines)} new")
    new = with_tables(source, tables(grown, max(newest, counted)))
    if args.tune:
        new = tune(new, grown, args.draws)
    if new == source:
        print("nothing to renew")
        return
    old_loss, old_rows, old_shapes, old_levels = score(source, grown, "H", args.draws)
    new_loss, new_rows, new_shapes, new_levels = score(new, grown, "H", args.draws)
    why = verdict(old_loss, old_levels, new_loss, new_levels)
    better = not why
    for (name, level), old in old_levels.items():
        print(f"  {name} {level}: loss {old:.4f} -> {new_levels.get((name, level), 9):.4f}")
    row = (f"{time.strftime('%Y-%m-%d')} | floors {len(grown)} | log loss {old_loss:.4f} -> {new_loss:.4f} | right shape "
           f"{old_shapes} -> {new_shapes} | {'kept' if better else why + ', old tables stay'}")
    print(row)
    if args.dry_run:
        return
    # the floors are kept either way: the next run counts them again beside newer ones
    LAYOUTS.write_text("\n".join(grown) + "\n", encoding="utf-8", newline="\n")
    if better:
        MODEL.write_text(new, encoding="utf-8", newline="\n")
    if args.history:
        with args.history.open("a", encoding="utf-8") as out:
            out.write(row + "\n")
    if not better:
        sys.exit(3)


if __name__ == "__main__":
    main()
