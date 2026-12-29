"""Builds assets/killer560smod/bloodrush/fallback-boxes.json: the starred spawn boxes of the rooms the shared table lacks.

Usage: python -X utf8 -I tools/bloodrush/build-fallback-boxes.py SESSIONS_DIR

SESSIONS_DIR has one entry per game session of our own packet log (a folder of text or .gz files, or one file): mob bodies as
they spawn, their name tags and the room scan. A starred mob counts where its body was first sent, still on the middle of a
block (it has not walked), in room coordinates (RouteCoords). A block is a spot once MIN_SESSIONS sessions saw a starred mob
on it, and gets the 3x2x3 box the shared table gives a one-block spot. A room is kept when its boxes hold HOLD of its first
sightings, or, when its mob spawns anywhere in a small area, with that area as its one box (AREA blocks a side at most,
AREA_SESSIONS sessions). The rest is printed and left out. Rooms already in the file and not seen here stay as they are.
The last lines check the method: boxes learned on half the sessions against the other half, both ways.
"""
import gzip
import json
import os
import re
import sys
from collections import defaultdict
from multiprocessing import Pool

MIN_SESSIONS, HOLD, AREA, AREA_SESSIONS = 3, 0.9, 7, 10
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
FOLDER = os.path.join(ROOT, 'src', 'main', 'resources', 'assets', 'killer560smod', 'bloodrush')
OUT = os.path.join(FOLDER, 'fallback-boxes.json')
FRAME = re.compile(r'\[MapScan\] rotation found: .+? main (\d+),(\d+) stored on tile (\d+),(\d+) - rotation (\d+) clay (-?\d+),(-?\d+)')
LAYOUT = re.compile(r' Map layout: \d+ rooms, \d+ cells, calibrated=\w+: (.*)$')
ROOM = re.compile(r'(.+?)\[([\d,]+)\]/\d+ ?')
SPAWN = re.compile(r'^\d+ \d+ in spawn id=(\d+) \w+ at=(-?\d+\.50),(-?[\d.]+),(-?\d+\.50)')
STAR = re.compile(r'^\d+ \d+ world hl new starred id=(\d+) ')
TAG = re.compile(r'^\d+ \d+ world census new id=(\d+) type=entity\.minecraft\.armor_stand .*? name="(.*?\u272f.*?\u2764.*?)" at ')


def turned(x, z, deg):
    return {90: (z, -x), 180: (-x, -z), 270: (-z, x)}.get(deg % 360, (x, z))


def sightings(path):
    """(room, block) of every starred mob's first sighting in one session."""
    out = []
    frames, layout, bodies, starred = {}, {}, {}, set()

    def flush():
        for i in starred & bodies.keys():
            x, y, z = bodies[i]
            name, cells = layout.get((int((x + 201) // 32) * 2, int((z + 201) // 32) * 2), ('?', ()))
            frame = next((frames[c] for c in cells if c in frames), None)
            if frame:
                rx, rz = turned(int(x // 1) - frame[1], int(z // 1) - frame[2], frame[0])
                out.append((name.replace('-', ' '), (rx, int(y // 1), rz)))
        for d in (frames, layout, bodies, starred):
            d.clear()

    for file in sorted(os.path.join(path, f) for f in os.listdir(path)) if os.path.isdir(path) else [path]:
        with (gzip.open if file.endswith('.gz') else open)(file, 'rt', encoding='utf-8', errors='replace') as f:
            for line in f:
                if ' in spawn id=' in line:
                    if m := SPAWN.match(line):
                        bodies.setdefault(int(m[1]), (float(m[2]), float(m[3]), float(m[4])))
                elif ' world hl new starred ' in line:
                    if m := STAR.match(line):
                        starred.add(int(m[1]))
                elif ' world census new ' in line:
                    if m := TAG.match(line):  # a Withermancer's tag stand has the third id after its body, any other mob's the next
                        starred.add(int(m[1]) - (3 if 'Withermancer' in m[2] else 1))
                elif 'grid reset (floor=' in line or ' in chat ' in line and 'Sending to server' in line:
                    flush()
                elif '[MapScan] rotation found' in line:
                    if m := FRAME.search(line):
                        n = [int(v) for v in m.groups()]
                        frames[(n[0], n[1])] = frames[(n[2], n[3])] = (n[4], n[5], n[6])
                elif ' Map layout: ' in line:
                    if m := LAYOUT.search(line):
                        for name, cells in ROOM.findall(m[1]):
                            at = [(int(c) % 11, int(c) // 11) for c in cells.split(',')]
                            layout.update((c, (name.strip(), at)) for c in at)
    flush()
    return out


def inside(p, boxes):
    return any(all(b[i] <= p[i] <= b[i + 3] for i in range(3)) for b in boxes)


def learn(sessions, rooms):
    """Room name -> boxes, and the rooms left out with why."""
    seen = defaultdict(lambda: defaultdict(set))
    for n, session in enumerate(sessions):
        for room, p in session:
            if room in rooms:
                seen[room][p].add(n)
    boxes, left = {}, {}
    for room, at in sorted(seen.items()):
        spots = sorted(p for p, s in at.items() if len(s) >= MIN_SESSIONS)
        mine = [[x - 1, y, z - 1, x + 1, y + 1, z + 1] for x, y, z in spots]
        every = [p for p, s in at.items() for _ in s]
        lo, hi = ([f(p[i] for p in at) for i in range(3)] for f in (min, max))
        if spots and sum(inside(p, mine) for p in every) >= HOLD * len(every):
            boxes[room] = mine
        elif len(set().union(*at.values())) >= AREA_SESSIONS and all(hi[i] - lo[i] < AREA for i in range(3)):
            boxes[room] = [[*lo, hi[0], hi[1] + 1, hi[2]]]
        else:
            left[room] = f'{len(every)} sighting(s) on {len(at)} block(s) in {len(set().union(*at.values()))} session(s)'
    return boxes, left


def main():
    paths = [os.path.join(sys.argv[1], n) for n in sorted(os.listdir(sys.argv[1]))]
    with Pool(4) as pool:
        sessions = pool.map(sightings, paths, 4)
    with open(os.path.join(FOLDER, 'br-data.json'), encoding='utf-8') as f:
        shared = json.load(f)['b']
    with open(os.path.join(ROOT, 'tools', 'bench', 'roomtypes.json'), encoding='utf-8') as f:
        rooms = {r['name'] for r in json.load(f) if r['type'] in ('NORMAL', 'RARE', 'CHAMPION')} - shared.keys()
    boxes, left = learn(sessions, rooms)
    with open(OUT, encoding='utf-8') as f:
        table = json.load(f)['b']
    table.update(boxes)
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        json.dump({'b': dict(sorted(table.items()))}, f, separators=(',', ':'))
    print(len(sessions), 'sessions;', len(boxes), 'rooms learned,', len(table), 'in the file')
    for room, why in left.items():
        print('left out:', room, '-', why)
    for a, b in ((0, 1), (1, 0)):
        half, _ = learn(sessions[a::2], rooms)
        rest = [(r, p) for s in sessions[b::2] for r, p in s if r in half]
        print(f'learned on half: {len(half)} rooms hold {sum(inside(p, half[r]) for r, p in rest)} of the {len(rest)} first'
              ' sightings there in the other half')


if __name__ == '__main__':
    main()
