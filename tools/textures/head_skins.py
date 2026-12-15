"""Head skins (64x64) for accessories that only had our flat 16x16 drawing, so they read as SkyBlock talisman heads.
Original art. Every face is an 8x8 map of palette letters; tiers share a mark (ring: gold band, artifact: gold corners).

    python -I tools/textures/head_skins.py [contact_sheet.png]

Writes src/main/resources/assets/killer560smod/textures/entity/packdisabler/<key>.png; run oxipng on them after.
"""
import colorsys
import os
import sys
import zlib

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, 'src/main/resources/assets/killer560smod/textures/entity/packdisabler')
LEVELS = (0.52, 0.68, 0.84, 1.0, 1.14)  # dark to light: every material shades the same way
GOLD = '#E0AE38'


def mat(base, letters):
    """Five letters, darkest first, for one material's ramp."""
    r, g, b = (int(base[i:i + 2], 16) / 255 for i in (1, 3, 5))
    h, l, s = colorsys.rgb_to_hls(r, g, b)
    out = {}
    for ch, f in zip(letters, LEVELS):
        rr, gg, bb = colorsys.hls_to_rgb(h, min(0.96, l * f), min(1.0, s * (1.08 if f < 1 else 0.94)))
        out[ch] = (round(rr * 255), round(gg * 255), round(bb * 255))
    return out


def solid(ch, rows=8):
    return [ch * 8] * rows


def mirror(face):
    return [r[::-1] for r in face]


def put(face, pixels):
    """face with {(x, y): letter} drawn over it."""
    rows = [list(r) for r in face]
    for (x, y), ch in pixels.items():
        rows[y][x] = ch
    return [''.join(r) for r in rows]


SKINS = {}


def skin(key, pal, front, side, top, bottom=None, back=None, tier=None, keep=''):
    SKINS[key] = dict(pal=pal, front=front, side=side, top=top, bottom=bottom or solid(min(pal)), back=back or side,
                      tier=tier, keep=keep)


def tiered(face, tier, keep, is_top=False):
    if tier == 'artifact':
        corners = {(0, 0): 'Y', (1, 0): 'Y', (0, 1): 'Y', (7, 0): 'X', (6, 0): 'Y', (7, 1): 'X',
                   (0, 7): 'X', (1, 7): 'X', (0, 6): 'X', (7, 7): 'W', (6, 7): 'W', (7, 6): 'W'}
        return put(face, corners)
    if tier == 'ring' and not is_top:
        band = {}
        for x in range(8):
            if face[3][x] not in keep:
                band[(x, 3)] = 'Y'
            if face[4][x] not in keep:
                band[(x, 4)] = 'X'
        return put(face, band)
    return face


# ---- Autostep Talisman: stone stairs climbing every side, a step pyramid seen from above, an up arrow --------------
STONE = mat('#A4A4AA', 'abcde')
STAIRS = ["ppppppee",
          "pqppppdc",
          "ppppeedc",
          "pppqdcdb",
          "ppeedcdb",
          "pqdcdbcb",
          "eedcdbcb",
          "dcbcbaba"]
skin('autostep_talisman', {**STONE, **mat('#2E6A70', 'opqrs'), **mat('#6EDC5A', 'fghij')},
     front=put(STAIRS, {(1, 0): 'i', (0, 1): 'i', (1, 1): 'j', (2, 1): 'i', (1, 2): 'g', (1, 3): 'g'}),
     side=STAIRS, back=mirror(STAIRS),
     top=["bbbbbbbb",
          "bccccccb",
          "bcddddcb",
          "bcdhidcb",
          "bcdghdcb",
          "bcddddcb",
          "bccccccb",
          "bbbbbbbb"],
     bottom=solid('a'))

# ---- Bait Talisman / Artifact: a wooden bait crate with a worm; the artifact is darker wood with gold corners ------
CRATE = ["dddeddde",
         "cccccccc",
         "aabaaaba",
         "deddddde",
         "cccccccc",
         "abaaabaa",
         "dddddedd",
         "bbbbbbbb"]
WORM = {(1, 2): 'u', (2, 1): 'v', (3, 1): 'w', (4, 2): 'v', (4, 3): 'v', (5, 4): 'v', (6, 4): 'w', (6, 5): 'u'}
SOIL_TOP = ["bbbbbbbb",
            "bkklkjkb",
            "bjwvkklb",
            "bkkuvjkb",
            "blkkvwkb",
            "bkjkkukb",
            "bkklkjkb",
            "bbbbbbbb"]
for key, wood, tier in (('bait_talisman', '#A87444', None), ('bait_artifact', '#7A3E2A', 'artifact')):
    skin(key, {**mat(wood, 'abcde'), **mat('#E07F96', 'stuvw'), **mat('#5A3A22', 'hijkl')},
         front=put(CRATE, WORM), side=CRATE, top=SOIL_TOP, bottom=solid('a'), tier=tier)

# ---- Emerald Talisman: a cut emerald --------------------------------------------------------------------------------
EMERALD = ["adddddda",
           "dzeddddb",
           "ddcccdbb",
           "ddcecbbb",
           "ddcccbbb",
           "ddccccbb",
           "dcbbbbab",
           "abbbbbba"]
skin('emerald_talisman', {**mat('#2FCF6A', 'abcde'), 'z': (240, 255, 245)},
     front=EMERALD, side=EMERALD, back=EMERALD, top=EMERALD, bottom=solid('a'))

# ---- Ethologist Artifact: a field journal with a paw print; the gold corners are its corner guards -----------------
COVER = ["cccccccc",
         "cdddddcc",
         "cdccccbc",
         "cdccccbc",
         "cdccccbc",
         "cdccccbc",
         "cbbbbbbc",
         "cccccccc"]
PAW = {(2, 2): 'q', (5, 2): 'q', (1, 3): 'q', (6, 3): 'q', (3, 4): 'r', (4, 4): 'r',
       (2, 5): 'q', (3, 5): 'r', (4, 5): 'r', (5, 5): 'q'}
PAGES = ["cccccccc",
         "ponoonop",
         "oooooooo",
         "pononoop",
         "oooooooo",
         "poonoonp",
         "oooooooo",
         "cccccccc"]
SPINE = ["cccccccc", "bbbbbbbb", "YYYYYYYY", "cccccccc", "cccccccc", "YYYYYYYY", "bbbbbbbb", "cccccccc"]
skin('ethologist_artifact', {**mat('#4E6B3A', 'abcde'), **mat('#E6D6AE', 'mnopq'), 'r': (238, 226, 196)},
     front=put(COVER, PAW), side=PAGES, back=SPINE, top=["".join(c) for c in zip(*PAGES)], bottom=solid('b'), tier='artifact')

# ---- Experience Ring: a glowing experience orb with a gold band and a green gem -----------------------------------
ORB = ["bccddccb",
       "cddeeddc",
       "cdezeedc",
       "ddeeeedd",
       "ddeeeedd",
       "cdeeeedc",
       "cddeeddc",
       "bccddccb"]
skin('experience_ring', {**mat('#86E048', 'abcde'), **mat('#3FD07A', 'fghij'), 'z': (255, 255, 210)},
     front=put(ORB, {(3, 2): 'h', (4, 2): 'i', (2, 3): 'h', (3, 3): 'j', (4, 3): 'i', (5, 3): 'g',
                     (2, 4): 'g', (3, 4): 'i', (4, 4): 'h', (5, 4): 'f', (3, 5): 'g', (4, 5): 'f'}),
     side=ORB, top=ORB, bottom=solid('b'), tier='ring', keep='fghij')

# ---- Four-leaf Clover: four heart leaves round a dark center, on every face ---------------------------------------
CLOVER = ["nbbnnbbn",
          "bedbbdeb",
          "bddbbddb",
          "nbbssbbn",
          "nbbssbbn",
          "bddbbddb",
          "bedbbdeb",
          "nbbnnbbn"]
skin('four_leaf_clover', {**mat('#3E9A3A', 'abcde'), **mat('#D6EEC0', 'klmno'), 's': (40, 74, 30), 'z': (255, 236, 120)},
     front=put(CLOVER, {(3, 3): 'z'}), side=CLOVER, top=CLOVER, bottom=solid('m'))

# ---- Haste Talisman: a diamond pickaxe over amber with speed streaks ----------------------------------------------
PICK = ["cqppppcc",
        "ccqqqppc",
        "ccccdhpp",
        "cccdhcqp",
        "ddchdccp",
        "cchdcccq",
        "eheeeccc",
        "hbbbbbbb"]
STREAKS = ["ccccdddd", "cddddccc", "ccccccdd", "deeeeccc", "cccccccc", "cccdeeee", "ccdddccc", "bbbbbbbb"]
skin('haste_talisman', {**mat('#F2B632', 'abcde'), **mat('#5ED8E6', 'opqrs'), **mat('#7A4A26', 'fghij')},
     front=PICK, side=STREAKS, back=mirror(STREAKS),
     top=["cddddddc", "deeeeeed", "deccccdd", "decqqced", "decqqced", "deccccdd", "deeeeedd",
          "cddddddc"], bottom=solid('a'))

# ---- InfiniPot: a purple potion with a gold infinity loop and a cork -----------------------------------------------
GLASS = ["bdeeeedb",
         "bcdzddcb",
         "bccddccb",
         "bccccccb",
         "bccccccb",
         "bbccccbb",
         "bbbccbbb",
         "abbbbbba"]
INF = {(1, 3): 'Y', (2, 3): 'Y', (5, 3): 'Y', (6, 3): 'Y', (0, 4): 'X', (3, 4): 'Y', (4, 4): 'Y', (7, 4): 'X',
       (1, 5): 'X', (2, 5): 'X', (5, 5): 'X', (6, 5): 'X'}
skin('infinipot', {**mat('#8E3FD0', 'abcde'), **mat('#9C6B3C', 'fghij'), 'z': (240, 220, 255)},
     front=put(GLASS, INF), side=GLASS,
     top=["bbbbbbbb", "bdddddcb", "bdghhgcb", "bdhiihcb", "bdhjihcb", "bdghhgcb", "bccccccb", "bbbbbbbb"],
     bottom=solid('a'))

# ---- Slayen't Ring: dark iron, gold band, a red gem crossed out -----------------------------------------------------
IRON = ["bbcbbcbb",
        "bccbcccb",
        "cbbcbbcb",
        "bccbbccb",
        "bccbbccb",
        "cbbcbcbb",
        "bcbbccbc",
        "abbbbbba"]
skin('slayent_ring', {**mat('#55555E', 'abcde'), **mat('#D0352B', 'fghij'), 'k': (30, 16, 16)},
     front=put(IRON, {(2, 2): 'i', (3, 2): 'h', (4, 2): 'h', (5, 2): 'g', (2, 3): 'k', (3, 3): 'j', (4, 3): 'i',
                      (5, 3): 'k', (2, 4): 'h', (3, 4): 'k', (4, 4): 'k', (5, 4): 'f', (2, 5): 'k', (3, 5): 'g',
                      (4, 5): 'f', (5, 5): 'k'}),
     side=IRON, top=IRON, bottom=solid('a'), tier='ring', keep='fghijk')

# ---- Smelting Talisman: a stone furnace, fire in its mouth and a glowing chimney ----------------------------------
BRICK = ["dddadddd",
         "cccacccc",
         "aaaaaaaa",
         "dadddddd",
         "cacccccc",
         "aaaaaaaa",
         "ddddadda",
         "bbbbabbb"]
skin('smelting_talisman', {**mat('#8E8A86', 'abcde'), **mat('#F2862A', 'fghij'), 'z': (255, 244, 170)},
     front=["dddddddd", "cccccccc", "cbbbbbbc", "cbaaaabc", "cbahiabc", "cbgjzhbc", "cbffgfbc", "bbbbbbbb"],
     side=BRICK, back=mirror(BRICK),
     top=["dddddddd", "dccccccd", "dcbbbbcd", "dcbhgbcd", "dcbghbcd", "dcbbbbcd", "dccccccd", "dddddddd"],
     bottom=solid('a'))

# ---- Spiked Talisman / Ring: bone spikes on dark iron; the ring is steel with a gold band and a teal gem ------------
SPIKES = ["bbebbbeb",
          "bdcdbdcd",
          "dccccccc",
          "aaaaaaaa",
          "ebbbebbb",
          "cdbdcdbd",
          "cccdcccc",
          "aaaaaaaa"]
skin('spiked_talisman', {**mat('#3C3C44', 'ab'), 'c': (196, 186, 166), 'd': (226, 218, 200), 'e': (250, 246, 236)},
     front=SPIKES, side=SPIKES, back=SPIKES,
     top=["bbbbbbbb", "bebbbbeb", "bbbbebbb", "bebbbbbb", "bbbebbeb", "bbbbbbbb", "bebbbebb", "bbbbbbbb"],
     bottom=solid('a'))
STEEL = ["cdecdecd",
         "bcdbcdbc",
         "cccccccc",
         "cccccccc",
         "cccccccc",
         "cccccccc",
         "bbbbbbbb",
         "abababab"]
skin('spiked_ring', {**mat('#9AA2AC', 'abcde'), **mat('#2BB3A3', 'fghij')},
     front=put(STEEL, {(3, 2): 'j', (4, 2): 'i', (2, 3): 'i', (3, 3): 'j', (4, 3): 'h', (5, 3): 'g',
                       (2, 4): 'h', (3, 4): 'h', (4, 4): 'g', (5, 4): 'f', (3, 5): 'g', (4, 5): 'f'}),
     side=STEEL, top=["bcdbcdbc", "cdecdecd", "bcbbbbcc", "cdbaabdc", "cdbaabdc", "bcbbbbcb", "cdecdecd",
                      "bcdbcdbc"], bottom=solid('a'), tier='ring', keep='fghij')

# ---- Wolf Artifact: a gray wolf's face, ears on top, gold artifact corners ----------------------------------------
FUR = ["bccdccdb",
       "ccdccdcc",
       "cdccdccc",
       "ccccdcdc",
       "cdcccccc",
       "ccdcdccd",
       "cccdcccc",
       "bccccccb"]
skin('wolf_artifact', {**mat('#9A9AA6', 'abcde'), 'w': (236, 236, 240), 'k': (24, 24, 28), 'y': (232, 170, 50)},
     front=["bccccccb", "cddccddc", "cykddkyc", "ccdwwdcc", "cdwwwwdc", "ccwkkwcc", "bcwwwwcb", "bbcwwcbb"],
     side=FUR, back=mirror(FUR),
     top=["baacacab", "bdacadab", "ccccdccc", "cdcccdcc", "ccdccccc", "cccdcdcc", "ccccccdc", "bccccccb"],
     bottom=solid('b'), tier='artifact')

GOLD_PAL = {**mat(GOLD, 'VWXYZ')}

# Skin layout: (x, y) of each 8x8 head face.
FACES = {'top': (8, 0), 'bottom': (16, 0), 'side': (0, 8), 'front': (8, 8), 'left': (16, 8), 'back': (24, 8)}


def noise(key, face, x, y):
    return ((zlib.crc32(f'{key}/{face}/{x}/{y}'.encode()) % 7) - 3) * 0.012


def draw(key, spec):
    img = Image.new('RGBA', (64, 64), (0, 0, 0, 0))
    pal = {**GOLD_PAL, **spec['pal']}
    faces = {'top': spec['top'], 'bottom': spec['bottom'], 'side': spec['side'], 'front': spec['front'],
             'left': mirror(spec['side']), 'back': spec['back']}
    for name, rows in faces.items():
        rows = tiered(rows, spec['tier'], spec['keep'], is_top=name in ('top', 'bottom'))
        assert len(rows) == 8 and all(len(r) == 8 for r in rows), (key, name, rows)
        ox, oy = FACES[name]
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                r, g, b = pal[ch]
                f = 1 + noise(key, name, x, y)
                img.putpixel((ox + x, oy + y), (min(255, round(r * f)), min(255, round(g * f)),
                                                min(255, round(b * f)), 255))
    return img


def iso(img, scale=6):
    """The head as an inventory icon: top, front and the side, lit like the game lights a block."""
    w = 16 * scale
    out = Image.new('RGBA', (w + 4, w + 4), (0, 0, 0, 0))
    d = ImageDraw.Draw(out)
    cx, s = w / 2 + 2, scale

    def quad(face, light, origin, ux, uy):
        ox, oy = FACES[face]
        for y in range(8):
            for x in range(8):
                r, g, b, a = img.getpixel((ox + x, oy + y))
                p0 = (origin[0] + ux[0] * x + uy[0] * y, origin[1] + ux[1] * x + uy[1] * y)
                pts = [p0, (p0[0] + ux[0], p0[1] + ux[1]), (p0[0] + ux[0] + uy[0], p0[1] + ux[1] + uy[1]),
                       (p0[0] + uy[0], p0[1] + uy[1])]
                d.polygon(pts, fill=(round(r * light), round(g * light), round(b * light), 255))

    ex, ey = 0.866 * s, 0.5 * s
    quad('top', 1.0, (cx - 8 * ex, 2 + 4 * s - 0 * ey), (ex, -ey), (ex, ey))
    quad('front', 0.8, (cx - 8 * ex, 2 + 4 * s), (ex, ey), (0, s))
    quad('left', 0.6, (cx, 2 + 8 * s), (ex, -ey), (0, s))
    return out


def contact_sheet(path, skins, per_row=7, scale=11):
    cell = 16 * scale + 30
    keys = list(skins)
    rows = (len(keys) + per_row - 1) // per_row
    sheet = Image.new('RGBA', (cell * per_row, rows * (cell + 30)), (139, 139, 139, 255))
    d = ImageDraw.Draw(sheet)
    for i, key in enumerate(keys):
        x, y = i % per_row * cell, i // per_row * (cell + 30)
        sheet.alpha_composite(iso(skins[key], scale), (x + 10, y + 5))
        sheet.alpha_composite(iso(skins[key], 2), (x + cell - 40, y + cell - 30))  # inventory size
        d.text((x + 8, y + cell + 2), key, fill=(20, 20, 20, 255))
    sheet.save(path)


def main():
    os.makedirs(OUT, exist_ok=True)
    made = {}
    for key, spec in SKINS.items():
        made[key] = draw(key, spec)
        made[key].save(os.path.join(OUT, key + '.png'))
    if len(sys.argv) > 1:
        contact_sheet(sys.argv[1], made)
    print('wrote', len(made), 'head skins')


if __name__ == '__main__':
    main()
