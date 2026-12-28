"""Writes livemap/room-piece-points.json: for every tile of every room of two or more tiles, a few blocks near its center
that tell which way the room is turned (livemap/RoomPieces reads them once a tile is identified).

    python tools/room-piece-points.py            write the resource, then print how many pieces one tile settles
    python tools/room-piece-points.py DIR        only check the resource against the room captures in DIR

A point is [dx, y, dz, block] from the tile's center with the room unturned (its clay corner's frame). Its block differs from
what stands there in each of the tile's other turns and, when two pieces share a core, in every turn of the other piece.
Blocks players or Hypixel move are left out. All points lie in the center column's own chunk, so they are loaded with it.
"""
import array, base64, glob, gzip, json, os, random, sys

ASSETS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources", "assets", "killer560smod")
OUT = os.path.join(ASSETS, "livemap", "room-piece-points.json")
POINTS = 16
MATCH, OTHER = 0.6, 0.25   # as in RoomPieces
VOLATILE = ("chest", "skull", "head", "lever", "button", "door", "piston", "water", "lava", "fire", "torch", "cracked",
            "redstone", "sign", "banner", "slime_block", "cobweb", "vine", "carpet", "armor", "spawner", "hopper", "lamp",
            "barrier", "_planks", "infested", "tnt", "pressure_plate", "tripwire", "rail", "flower", "grass", "fern",
            "mushroom", "lichen")
CORE_AIR = {"minecraft:" + n for n in ("chest", "trapped_chest", "piston_head", "moving_piston", "water", "lava", "fire",
                                       "soul_fire", "void_air")}
TURNS = (0, 90, 180, 270)


def turn(r, x, z):
    return {0: (x, z), 90: (-z, x), 180: (-x, -z), 270: (z, -x)}[r]


class Capture:
    def __init__(self, path):
        o = json.load(open(path, encoding="utf-8"))
        self.name, self.sx, self.sz = o["name"], o["sizeX"], o["sizeZ"]
        self.y0, self.y1 = o.get("minY", 60), o.get("maxY", 140)
        self.blocks = array.array("h")
        if "blocksZ" in o:
            self.blocks.frombytes(gzip.decompress(base64.b64decode(o["blocksZ"])))
            self.blocks.byteswap()
        else:
            self.blocks.extend(o["blocks"])
        self.margin = o.get("margin", 1 if self.sx % 31 == 2 else 0)
        self.palette = [p.split("[")[0] for p in o["palette"]]
        self.hashes = []
        for b in self.palette:
            h = 0
            for c in "minecraft:air" if b in CORE_AIR or b.endswith("_planks") else b:
                h = (h * 31 + ord(c)) & 0xffffffff
            self.hashes.append(h)
        self.air = 0
        for c in "minecraft:air":
            self.air = (self.air * 31 + ord(c)) & 0xffffffff

    def index(self, x, y, z):
        if not (self.y0 <= y <= self.y1 and 0 <= x < self.sx and 0 <= z < self.sz):
            return -1
        i = (y - self.y0) * self.sx * self.sz + z * self.sx + x
        return self.blocks[i] if i < len(self.blocks) else -1

    def block(self, x, y, z):
        i = self.index(x, y, z)
        return None if i < 0 else self.palette[i]

    def core(self, x, z):
        h = 1
        for y in range(140, 11, -1):
            i = self.index(x, y, z)
            h = (h * 31 + (self.air if i < 0 else self.hashes[i])) & 0xffffffff
        return h - (1 << 32) if h >> 31 else h

    def pose(self, shape):
        """(turn, piece centers) that explains the most cores, or None below two."""
        cores = {}
        for ix in range((self.sx - 1) // 32):
            for iz in range((self.sz - 1) // 32):
                x, z = self.margin + 15 + 32 * ix, self.margin + 15 + 32 * iz
                cores[x, z] = self.core(x, z)
        best = (0, None, None)
        for r in TURNS:
            for x, z in cores:
                for p in shape["tiles"]:
                    d = turn(r, *p)
                    at = [(x - d[0] + turn(r, *q)[0], z - d[1] + turn(r, *q)[1]) for q in shape["tiles"]]
                    if all(a in cores for a in at):
                        hit = sum(i in shape["cores"].get(str(cores[a]), []) for i, a in enumerate(at))
                        if hit > best[0]:
                            best = (hit, r, at)
        return best[1:] if best[0] > 1 else None   # one core alone does not say the turn

    def patch(self, r, at):
        """Blocks round one piece's center, turned back into the room's own frame."""
        out = {}
        for y in range(self.y0, self.y1 + 1):
            for dx in range(-7, 8):
                for dz in range(-7, 8):
                    d = turn(r, dx, dz)
                    b = self.block(at[0] + d[0], y, at[1] + d[1])
                    if b is not None:
                        out[dx, y, dz] = b
        return out


def seen(patch, r, p):
    """The block a room turned by r shows at offset p from this piece's center."""
    x, z = turn((360 - r) % 360, p[0], p[2])
    return patch.get((x, p[1], z))


def pick(patches, i, rivals):
    good = []
    for p, b in patches[i].items():
        if b == "minecraft:air" or any(v in b for v in VOLATILE):
            continue
        other = [seen(patches[j], r, p) for j in [i] + rivals for r in TURNS if (j, r) != (i, 0)]
        if not any(o is None or o == b or any(v in o for v in VOLATILE) for o in other):
            good.append(p)
    random.Random(1).shuffle(good)
    out = good[:1]
    far = dict.fromkeys(good, 1 << 30)
    while out and len(out) < min(POINTS, len(good)):
        for p in good:
            far[p] = min(far[p], sum((a - b) ** 2 for a, b in zip(p, out[-1])))
        out.append(max(good, key=far.get))
    return sorted(out)


def main():
    table = json.load(open(os.path.join(ASSETS, "autopilot", "door-table.json")))
    folder = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ASSETS, "rooms")
    rooms = {}
    for f in sorted(glob.glob(os.path.join(folder, "*.json"))):
        c = Capture(f)
        shape = table.get(c.name)
        if shape is None or len(shape["tiles"]) < 2:
            continue
        pose = c.pose(shape)
        if pose is None:
            print("no pose:", c.name)
            continue
        rooms[c.name] = [c.patch(pose[0], at) for at in pose[1]]
    if len(sys.argv) == 1:
        names, data = [], {}
        for name, patches in sorted(rooms.items()):
            data[name] = []
            for i in range(len(patches)):
                rivals = sorted({j for of in table[name]["cores"].values() if i in of for j in of} - {i})
                flat = []
                for p in pick(patches, i, rivals):
                    b = patches[i][p][len("minecraft:"):]
                    if b not in names:
                        names.append(b)
                    flat += [*p, names.index(b)]
                data[name].append(flat)
        os.makedirs(os.path.dirname(OUT), exist_ok=True)
        with open(OUT, "w", encoding="utf-8", newline="\n") as o:
            o.write('{"blocks":' + json.dumps(names, separators=(",", ":")) + ',"rooms":{\n')
            o.write(",\n".join(json.dumps(k) + ":" + json.dumps(v, separators=(",", ":")) for k, v in data.items()))
            o.write("\n}}\n")
    data = json.load(open(OUT, encoding="utf-8"))
    settled, total = 0, 0
    for name, patches in sorted(rooms.items()):
        for i, patch in enumerate(patches):
            total += 1
            may = {j for of in table[name]["cores"].values() if i in of for j in of} or {i}
            score = {}
            for j in may:
                flat = data["rooms"][name][j]
                pts = [flat[k:k + 4] for k in range(0, len(flat), 4)]
                for r in TURNS:
                    hit = sum(patch.get((turn(r, x, z)[0], y, turn(r, x, z)[1])) == "minecraft:" + data["blocks"][b]
                              for x, y, z, b in pts)
                    score[j, r] = hit / len(pts) if len(pts) >= 8 else 0
            order = sorted(score, key=score.get, reverse=True)
            ok = score[order[0]] >= MATCH and score[order[1]] <= OTHER
            settled += ok and order[0] == (i, 0)
            if not ok or order[0] != (i, 0) or score[order[0]] < 1:
                print("%-20s piece %d: %s %.2f, next %.2f%s" % (name, i, order[0], score[order[0]], score[order[1]],
                      "" if ok and order[0] == (i, 0) else "  UNDECIDED" if not ok else "  WRONG"))
    print(settled, "of", total, "pieces settle from one tile")


if __name__ == "__main__":
    main()
