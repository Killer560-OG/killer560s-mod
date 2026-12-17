"""Head skins (64x64) for Pack Disabler items that never had a look of their own before Hypixel's pack (plain paper).
Original art. Every face is an 8x8 map of palette letters; tiers share a mark (ring: gold band, artifact: gold corners).

    python tools/textures/head_skins.py [contact_sheet.png]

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

# ==== Items that came onto Hypixel's pack with no older look (SkyBlock 0.28 fishing, wolf slayer, Golemforge, Galatea) ====
# Their only 1.8 look is plain paper, so each gets its own head. '.' in an overlay keeps the face under it.
RARITY = {'COMMON': '#C8C8C8', 'UNCOMMON': '#55D455', 'RARE': '#5577FF', 'EPIC': '#B050E0', 'LEGENDARY': '#FFAA22',
          'MYTHIC': '#FF55FF'}
SIZES = ('small', 'medium', 'large', 'giant', 'massive')


def F(s):
    rows = s.split()
    assert len(rows) == 8 and all(len(r) == 8 for r in rows), s
    return rows


def tex(key, letters):
    """A material's grain: 8x8 of letters picked by a hash, so every head keeps the same grain."""
    return [''.join(letters[zlib.crc32(f'{key}:{x}:{y}'.encode()) % len(letters)] for x in range(8)) for y in range(8)]


def over(face, art, x0=0, y0=0):
    return put(face, {(x0 + x, y0 + y): ch for y, row in enumerate(art) for x, ch in enumerate(row) if ch != '.'})


def pips(face, n):
    """Size mark: n gold pixels along the bottom row (small 1 .. massive 5)."""
    return put(face, {(1 + i, 7): 'YW'[i % 2] for i in range(n)})


def obj(key, pal, front, side=None, top=None, back=None, bottom=None, tier=None, keep=''):
    side = side or front
    skin(key, pal, front=front, side=side, top=top or side, back=back or side, bottom=bottom, tier=tier, keep=keep)


# ---- Bait: a speckled dough ball in its rarity's color ---------------------------------------------------------------
BALL = F("bc....cb c......c ........ ........ ........ ........ c......c bc....cb")
for name in ('COMMON', 'UNCOMMON', 'RARE', 'MYTHIC'):
    key = name.lower() + '_bait'
    face = over(tex(key, 'ccdddhd' + ('z' if name == 'MYTHIC' else 'g')), BALL)
    obj(key, {**mat('#D8C49A', 'abcde'), **mat(RARITY[name], 'fghij'), 'z': (255, 240, 255)},
        front=over(face, F(".e...... e....... ........ ........ ........ ........ ........ ........")), side=face)

# ---- Box of bait: a cardboard box, a paper label showing the bait, the open top full of it ----------------------------
BOX = F("eeeeeeee cbbbbbbc cbmmmmbc cbmmmmbc cbmmmmbc cbmmmmbc cbbbbbbc aaaaaaaa")
BOX_SIDE = F("eeeeeeee cccccccc ccbccccc cccccccc dddddddd cccccccc cccccbcc aaaaaaaa")
BALL4 = ['.kk.', 'klzk', 'kllk', '.kk.']
BOX_KINDS = {
    'basic': ('#A89A86', BALL4), 'common': (RARITY['COMMON'], BALL4), 'uncommon': (RARITY['UNCOMMON'], BALL4),
    'rare': (RARITY['RARE'], BALL4), 'epic': (RARITY['EPIC'], BALL4), 'legendary': (RARITY['LEGENDARY'], BALL4),
    'mythic': (RARITY['MYTHIC'], BALL4),
    'carrot': ('#F08A24', ['..nn', '.kn.', '.k..', 'k...']),
    'fish': ('#5AA8C8', ['....', 'k.kk', 'kkkz', 'k.kk']),
    'ice': ('#A8E0FF', ['llll', 'lzll', 'llkl', 'kkkk']),
    'spooky': ('#E87A1A', ['kkkk', 'nkkn', 'kkkk', 'knnk']),
    'whale': ('#2A4A8A', ['k..k', 'kkkk', '.kk.', '.kk.']),
}
for kind, (col, icon) in BOX_KINDS.items():
    key = 'box_of_fishing_bait_' + kind
    ramp = mat(col, '12345')
    pal = {**mat('#B98A52', 'abcde'), 'm': (232, 224, 200), 'k': ramp['3'], 'l': ramp['4'],
           'n': (60, 150, 40) if kind == 'carrot' else (30, 24, 20), 'z': (250, 250, 255)}
    top = over(F("bbbbbbbb b......b b......b b......b b......b b......b b......b bbbbbbbb"),
               [r[1:7] for r in tex(key, 'kkllz' if kind != 'carrot' else 'kkln')[1:7]], 1, 1)
    obj(key, pal, front=over(BOX, icon, 2, 2), side=BOX_SIDE, top=top, bottom=solid('a'))

# ---- Hooks: a steel hook on water tinted by its rarity; Cod Sinker: a lead weight cast as a cod ------------------------
HOOK = F("ppppeepp pppeppep ppppdepp pppppdpp pepppdpp pdeppdpp pcdddcpp ppcccppp")
for name in ('UNCOMMON', 'RARE', 'EPIC'):
    key = name.lower() + '_hook'
    water = tex(key, 'nnno')
    face = put(HOOK, {(x, y): water[y][x] for y in range(8) for x in range(8) if HOOK[y][x] == 'p'})
    line = over(tex(key + 's', 'pppq'), F("........ kkkkkkkk ........ ........ kkkkkkkk ........ ........ kkkkkkkk"))
    obj(key, {**mat('#C8D0DA', 'abcde'), **mat(RARITY[name], 'nopqr'), 'k': (232, 232, 220)},
        front=face, side=line, top=over(tex(key + 't', 'ppq'), F("........ ........ ........ ...ee... ...ee... ........ ........ ........")))
obj('cod_sinker', {**mat('#6E7178', 'abcde'), **mat('#C8A878', 'fghij'), 'k': (20, 20, 24)},
    front=over(tex('cod_sinker', 'cccd'), F("........ ...hh... .hhhhg.f hkhggg.f hhgggggf .ggggf.f ..fff... ........")),
    side=tex('cod_sinker_s', 'ccdb'), top=over(tex('cod_sinker_t', 'ccd'), F("........ ........ ...ee... ..e..e.. ..e..e.. ...ee... ........ ........")))

# ---- Dolphin charms: a dolphin's face, a dorsal fin behind; the size is the gold pips --------------------------------
DOLPHIN = F("ccdddddc cddeeddc dkdeedkd dddeeddd ddhhhhdd dhhiihhd cdhgghdc cccccccc")
for n, size in enumerate(SIZES):
    key = size + '_dolphin_charm'
    obj(key, {**mat('#6F9CC4', 'abcde'), **mat('#D8E8F0', 'fghij'), 'k': (16, 24, 36)},
        front=pips(DOLPHIN, n + 1), side=tex(key, 'cddd'),
        back=over(tex(key + 'b', 'cdd'), F("........ ...b.... ...bb... ...bbb.. ...bbbb. ........ ........ ........")),
        top=over(tex(key + 't', 'dde'), F("........ ........ ........ ...a.... ........ ........ ........ ........")))

# ---- Sloth claws: brown fur, cream claws; more and longer claws on the bigger ones ------------------------------------
for n, size in enumerate(SIZES[:4]):
    key = size + '_sloth_claw'
    xs, length = ((2, 5), (1, 3, 5), (1, 3, 5), (0, 2, 4, 6))[n], (3, 3, 4, 5)[n]
    claws = {}
    for x in xs:
        for i in range(length):
            claws[(x, 7 - i)] = 'f' if i == 0 else ('i' if i == length - 1 else 'h')
    fur = tex(key, 'bccd')
    obj(key, {**mat('#7A5A38', 'abcde'), **mat('#E8DCC0', 'fghij')}, front=put(fur, claws), side=tex(key + 's', 'bccd'))

# ---- Honey dippers: a grooved dipper head dripping honey, the wooden handle on top -----------------------------------
DIPPER = F("dedddedd bbbbbbbb deddddde bbbbbbbb dddedddd bbbbbbbb ddcddcdd cbdcbbdc")
for n, size in enumerate(SIZES[:4]):
    key = size + '_honey_dipper'
    obj(key, {**mat('#E8A020', 'abcde'), **mat('#8A5A2E', 'fghij')}, front=pips(DIPPER, n + 1), side=DIPPER,
        top=F("dddddddd dccccccd dchhhhcd dchijhcd dchjihcd dchhhhcd dccccccd dddddddd"))

# ---- Engines: a gear the size of the engine on copper or iron, pipes and bolts round it, a vent on top ---------------
def gear(r):
    import math
    rows = []
    for y in range(8):
        row = ''
        for x in range(8):
            dx, dy = x - 3.5, y - 3.5
            d = math.hypot(dx, dy)
            tooth = int((math.atan2(dy, dx) + math.pi) / (2 * math.pi) * 8) % 2 == 0
            row += 'k' if d < 0.9 else 'e' if d < 1.6 else 'a' if d <= r or d <= r + 0.9 and tooth else '.'
        rows.append(row)
    return rows


VENT = F("dddddddd daaaaaad dddddddd daaaaaad dddddddd daaaaaad dddddddd dddddddd")
for metal, col in (('copper', '#C46A34'), ('iron', '#A8ACB4')):
    for n, size in enumerate(SIZES[:4]):
        key = f'{size}_{metal}_engine'
        side = over(tex(key, 'ccd'), F(".e....e. ........ ffffffff gggggggg ffffffff ........ .e....e. ........"))
        obj(key, {**mat(col, 'abcde'), **mat('#8A8E96' if metal == 'copper' else '#C46A34', 'xfgxx'),
                  'k': (26, 22, 20)},
            front=pips(over(tex(key + 'f', 'cd'), gear((1.6, 2.2, 2.8, 3.4)[n])), n + 1), side=side, top=VENT)

# ---- Andesite chunks: rough andesite, polished flecks, cracks; the size is the gold pips -----------------------------
for n, size in enumerate(SIZES[:4]):
    key = size + '_andesite_chunk'
    rock = over(tex(key, 'bccddde'), F("........ .a...... ..a..... ..a..... ...aa... .....a.. .....a.. ........"))
    obj(key, mat('#8A8A8C', 'abcde'), front=pips(rock, n + 1), side=tex(key + 's', 'bccdde'))

# ---- Golemforge blueprints: a blue sheet with a grid, torn off at a corner, and the scrap's own mark -----------------
SHEET = F("eccecccc cdcdcdcd ecccccec cdcdcdcd ecccccec cdcdcdcd ecccccec cdcdcdcd")
TORN = F(".....kaa ......ka .......k ........ ........ ........ ........ ........")
SCRAPS = {
    'feline': ["z....z", "zz..zz", "zzzzzz", "zyzzyz", "zzzzzz", ".zzzz."],
    'fools': ["y....y", "zy..yz", ".zzzz.", "zzzzzz", "z.zz.z", "......"],
    'hearty': [".z..z.", "zzzzzz", "zzzzzz", ".zzzz.", "..zz..", "......"],
    'hidden': ["......", ".zzzz.", "zzyyzz", "zzyyzz", ".zzzz.", "......"],
    'leafy': ["...zzz", "..zzyz", ".zzyzz", "zzyzz.", "zyzz..", "y....."],
    'resonating': [".zz.zz", "z..z..", "......", ".zz.zz", "z..z..", "......"],
    'ripped': ["zz....", ".zz...", "z.zz..", ".z.zz.", "...z.z", "....z."],
    'timed': [".zzzz.", "z..y.z", "z..y.z", "z..yyz", "z....z", ".zzzz."],
    'voided': [".yyyy.", "yzzzzy", "yz..zy", "yz..zy", "yzzzzy", ".yyyy."],
}
for kind, icon in SCRAPS.items():
    key = kind + '_blueprint_scrap'
    pal = {**mat('#3060B0', 'abcde'), 'z': (240, 246, 255), 'k': (226, 214, 180), 'y': (120, 40, 170) if kind == 'voided'
           else (255, 190, 60)}
    obj(key, pal, front=over(over(SHEET, icon, 1, 1), TORN), side=SHEET, top=SHEET)
obj('gold_golem_pet_blueprint', {**mat('#3060B0', 'abcde'), 'k': (30, 24, 16)},
    front=over(F("YYYYYYYY YccccccY YccccccY YccccccY YccccccY YccccccY YccccccY YYYYYYYY"),
               ["XYYYYX", "YkYYkY", "YYXXYY", "YYZZYY", ".YYYY.", "......"], 1, 1),
    side=over(SHEET, F("YYYYYYYY ........ ........ ........ ........ ........ ........ YYYYYYYY")), top=SHEET)

# ---- Slayer fragments: a cut crystal in the slayer's colors with a vein through it ------------------------------------
SHARD = F("adddddda dzeddddb ddcccdbb ddcecbbb ddcccbbb ddccccbb dcbbbbab abbbbbba")
VEIN = {(1, 6): 'k', (2, 5): 'k', (3, 5): 'k', (4, 4): 'k', (5, 3): 'k', (5, 2): 'k', (6, 1): 'k'}
for key, col, vein in (('revenant_fragment', '#4E8A3A', (70, 40, 24)), ('sven_fragment', '#B8B8C4', (250, 250, 250)),
                       ('tarantula_fragment', '#4A3438', (200, 30, 30)), ('voidgloom_fragment', '#7A2AB0', (255, 128, 224)),
                       ('inferno_fragment', '#E0501A', (255, 214, 64))):
    obj(key, {**mat(col, 'abcde'), 'z': (255, 255, 255), 'k': vein}, front=put(SHARD, VEIN), side=put(mirror(SHARD), VEIN),
        top=SHARD, bottom=solid('a'))

# ---- Speckled set: cream cloth with brown and teal specks, each shaped as its piece ----------------------------------
SPECK = {**mat('#E6DCC2', 'abcde'), 'f': (138, 106, 74), 'g': (74, 160, 160), 'k': (70, 52, 40)}
for key, art in (
        ('speckled_belt', F("........ ........ ........ kkYYYYkk kkYkkYkk kkYYYYkk ........ ........")),
        ('speckled_cloak', F("kkkYYkkk kk.....k k.b..b.. k.b..b.. ..b..b.. ..b..b.. .b..b..b .b..b..b")),
        ('speckled_gauntlet', F("k.k.k.kk k.k.k.kk k.k.k.k. k......k k......k k......k kYYYYYYk kkkkkkkk")),
        ('speckled_necklace', F("Y......Y kY....Yk kkY..Ykk kkkYYkkk kkXggXkk kkXggXkk kkkXXkkk kkkkkkkk"))):
    cloth = tex(key, 'cdddddddfdddg')
    band = art if key in ('speckled_belt', 'speckled_cloak') else F("........ ........ ........ ........ ........ ........ ........ ........")
    obj(key, SPECK, front=over(cloth, art), side=over(tex(key + 's', 'cddddddfdddg'), band))

# ---- Vengeful Monarch Necklace: dark velvet, a gold chain, a red gem; the starred one has gold corners -------------
for key, tier in (('vengeful_monarch_gloves', None), ('starred_vengeful_monarch_gloves', 'artifact')):
    velvet = tex(key, 'bccd')
    obj(key, {**mat('#3A1A4A', 'abcde'), **mat('#D02030', 'fghij')},
        front=over(velvet, F("Y......Y .Y....Y. ..Y..Y.. ...XX... ..XhiX.. ..XghX.. ...XX... ........")),
        side=tex(key + 's', 'bccd'), top=over(velvet, F("........ .Y.YY.Y. .YYYYYY. .YYYYYY. ........ ........ ........ ........")),
        tier=tier)

# ---- Bottles: one glass shape, each with its liquid and a mark on the glass -------------------------------------------
BOTTLE = F("bdeeeedb bcdzddcb bc....cb bc....cb bc....cb bc....cb bbccccbb abbbbbba")
CORK = F("bbbbbbbb bdddddcb bdghhgcb bdhiihcb bdhjihcb bdghhgcb bccccccb bbbbbbbb")
for key, liquid, icon, marks in (
        ('blade_oil', '#D89A2A', ["...k", "..k.", ".k..", "h..."], {'k': (220, 228, 236)}),
        ('brine_tonic', '#2A8AA8', ["zzz.", "zyyz", "zyyz", ".zzz"], {'y': (200, 210, 214)}),
        ('bottled_mischief', '#4A2A6A', ["k..k", "....", "kkkk", ".kk."], {'k': (110, 230, 140)}),
        ('oxidizing_substance', '#3AA88A', ["kkkl", "kkll", "klll", "llll"], {'k': (200, 106, 52), 'l': (60, 190, 150)}),
        ('liquid_tuning', '#5A70E0', ["k..k", "k..k", ".kk.", ".kk."], {'k': (220, 228, 236)}),
        ('strong_wolf_catalyst', '#D04A2A', ["k..k", ".kk.", "kkkk", ".kk."], {'k': (50, 40, 44)}),
        ('scatha_in_a_bottle', '#A8C8D8', ["kkk.", "...k", ".kkk", "l..."], {'k': (110, 60, 50), 'l': (60, 30, 26)})):
    pal = {**mat(liquid, 'abcde'), **mat('#9C6B3C', 'fghij'), 'z': (240, 250, 255), **marks}
    obj(key, pal, front=over(BOTTLE, [r.replace('.', 'c') for r in icon], 2, 2),
        side=F("bdeeeedb bcdzddcb bccccccb bccccccb bccccccb bccccccb bbccccbb abbbbbba"), top=CORK, bottom=solid('a'))

# ---- Hearts: Ever Regenerating (red on green glow), Hydra (teal on the deep), Golemheart (stone), its Chamber (empty) -
HEART = F("gccggccg cddccddc cdeddddc cddddddc gcddddcg ggcddcgg gggccggg gggggggg")
for key, heart, bg, extra in (('ever_regenerating_heart', '#D02838', '#3AB05A', {(6, 6): 'z', (5, 6): 'z', (7, 6): 'z', (6, 5): 'z', (6, 7): 'z'}),
                              ('hydra_heart', '#3AC8B8', '#1A2A4A', {(2, 3): 'k', (3, 4): 'k', (5, 3): 'k', (4, 4): 'k', (4, 5): 'k'}),
                              ('golemheart', '#C8C8BE', '#3A4A30', {(3, 2): 'r', (4, 3): 'r', (3, 4): 'r', (4, 5): 'r'}),
                              ('golemheart_chamber', '#C08A3A', '#8A8A8C', {})):
    face = put(HEART, extra)
    if key == 'golemheart_chamber':
        face = [r.replace('d', 'k').replace('e', 'k') for r in face]
    ramp = mat(bg, '12345')
    pal = {**mat(heart, 'abcde'), 'g': ramp['4'], 'f': ramp['2'], 'z': (200, 255, 200),
           'k': (24, 20, 18) if key == 'golemheart_chamber' else (14, 40, 44), 'r': (255, 140, 40)}
    obj(key, pal, front=face, side=tex(key, 'ggggf'), top=tex(key + 't', 'gggf'))

# ---- Glowing spirits: Nature Spirit (green flame), Ghostfly Soul (a pale fly), Soul of the Omega (a ghost wolf) -------
obj('nature_spirit', {**mat('#7AF07A', 'fghij'), 'k': (20, 46, 24), 'z': (240, 255, 236)},
    front=F("kkkhkkkk kkhjhkkk khjzjhkk khjzzjhk kkhjjjhk kkkhhhkk kkkkhkkk kkkhkkkk"),
    side=F("kkkkhkkk kkkhjhkk kkhjzhkk khjzzjhk khjjjhkk kkhhhkkk kkkhkkkk kkkkhkkk"),
    top=F("kkkkkkkk kkhhhhkk khjjjjhk khjzzjhk khjzzjhk khjjjjhk kkhhhhkk kkkkkkkk"))
obj('ghostfly_soul', {**mat('#C8F0FF', 'fghij'), 'l': (30, 36, 64), 'k': (230, 60, 80), 'z': (170, 210, 230)},
    front=F("lzzllzzl zjzhhzjz lzhkkhzl llhhhhll llhiihll lllhhlll llllhlll lllllhll"),
    side=F("llllllll lzzzllll zjjzhhll lzzhhhhl llhiihhl lllhhhll llllllll llllllll"),
    top=F("llllllll lzzllzzl zjzhhzjz zzhjjhzz lzhiihzl llhhhhll lllhhlll llllllll"))
obj('soul_of_the_omega', {**mat('#C8DCFF', 'abcde'), 'w': (246, 250, 255), 'k': (30, 50, 110), 'y': (110, 230, 255)},
    front=["bccccccb", "cddccddc", "cykddkyc", "ccdwwdcc", "cdwwwwdc", "ccwkkwcc", "bcwwwwcb", "bbcwwcbb"],
    side=tex('soul_of_the_omega', 'ccdd'),
    top=over(tex('soul_of_the_omega_t', 'ccd'), F("........ ..YYYY.. .Y....Y. .Y....Y. .Y....Y. ..Y..Y.. YYY..YYY ........")))

# ---- Pet items -------------------------------------------------------------------------------------------------------
obj('contraband', {**mat('#2A5A3A', 'abcde'), 'k': (30, 30, 34), 'r': (220, 40, 40)},
    front=F("dYdYdYdd Ykkkkkkd dkrkkrkY Ykkrrkkd dkkrrkkY Ykrkkrkd dkkkkkkY ddYdYdYd"),
    side=F("dYdYdYdd cccccccc cdcccdcc cccccccc ccdccccd cccccccc cdcccdcc ddYdYdYd"))
obj('mining_off_camera', {**mat('#4A4A50', 'abcde'), **mat('#3A6AA8', 'fghij'), 'r': (230, 30, 30), 'z': (230, 240, 255)},
    front=F("ccccccrc cbbbbbbc cbghhgbc cbhjzhbc cbhjihbc cbghhgbc cbbbbbbc cccccccc"),
    side=tex('mining_off_camera', 'ccd'), top=F("cccccccc cddcccdc cddcccdc cccccccc cccccccc ccccrrcc cccccccc cccccccc"))
obj('endless_bushel', {**mat('#E0C050', 'abcde'), **mat('#A87A3A', 'fghij')},
    front=F("dedcdedc dcdedcde cdcdcdcd iiiiiiii ghgghggh hghhghhg ghgghggh ffffffff"),
    top=tex('endless_bushel', 'cdde'))
obj('ore_laser', {**mat('#3A3E46', 'abcde'), **mat('#40D070', 'fghij'), 'z': (230, 255, 236), 'q': (90, 220, 230)},
    front=F("cccccccc cbbbbbbc cbhiihbc cbijjibc cbijzibc cbhiihbc cbbbbbbc cccccccc"),
    side=over(tex('ore_laser', 'ccd'), F("........ .Y...... ....q... ........ ..q..... ......Y. ........ ........")))
obj('redstone_repulsor', {**mat('#6A6A70', 'abcde'), **mat('#C01A1A', 'fghij')},
    front=F("cccccccc cffffffc cfhhhhfc cfhjjhfc cfhjjhfc cfhhhhfc cffffffc cccccccc"),
    top=F("cccccccc chhhhhhc chcccchc chchhchc chchhchc chcccchc chhhhhhc cccccccc"), side=tex('redstone_repulsor', 'ccd'))
obj('rubber_snorkel', {**mat('#3080D0', 'abcde'), **mat('#F0C020', 'fghij'), 'z': (220, 240, 255), 'y': (160, 200, 230)},
    front=F("dddddddd dyzddyzd dzzddzzd dddeeddd ccchhccc cchiihcc cchiihcc ccchhccc"),
    side=F("ddhhdddd dyhhzddd dzhhzddd ddhhdddd cchhcccc cchhcccc cchhhhcc cccchhcc"))
obj('winding_ivy', {**mat('#7A5A3A', 'abcde'), **mat('#2A8A3A', 'fghij')},
    front=F("bbbbbhib bbbbfhhb bbbfbbbb bbfbbbbb bhfhbbbb bhhfbbbb bbbbfbhb bbbbbffh"), side=tex('winding_ivy', 'bbcbh'))
obj('trade_token', {**mat('#3AB87A', 'abcde'), 'z': (240, 255, 240)},
    front=F("XYYYYYYX YddddzdY YzzzzzzY YddddzdY YdzddddY YzzzzzzY YdzddddY XYYYYYYX"),
    side=F("XYYYYYYX YYYYYYYY XXXXXXXX YYYYYYYY XXXXXXXX YYYYYYYY XXXXXXXX XYYYYYYX"))

# ---- Reforge and power stones ------------------------------------------------------------------------------------------
obj('blooming_thorns', {**mat('#2E6A2E', 'abcde'), 'k': (216, 208, 176), 'g': (232, 112, 168), 'y': (250, 220, 80)},
    front=F("bbcbdcbb bkcdcbkb bbgdbcdb bgygdcbb bdgcdbgb kdcbcgyg dbbkbbgb bdcbdcbb"), side=tex('blooming_thorns', 'bbcdk'))
obj('crossguard_polish', {**mat('#B8BCC4', 'abcde'), **mat('#3050A0', 'fghij')},
    front=F("dddddddd cccccccc gggggggg hYYYYYYh hhhYYhhh hhhXXhhh gggggggg bbbbbbbb"),
    side=F("dddddddd cccccccc gggggggg hhhhhhhh hhhhhhhh hhhhhhhh gggggggg bbbbbbbb"),
    top=F("bccccccb cddddddc cdhhhhdc cdYYYYdc cddYYddc cddXXddc cddddddc bccccccb"))
obj('diamond_flesh', {**mat('#C86A6A', 'abcde'), **mat('#5AE0E0', 'fghij')},
    front=F("cdcddcdc dghdcdcd ghjhdcdc dhgdcddc cdcdcdgd dcdcdghj cdcddchg dcdcdcdd"),
    side=F("dcdcdcdc cdghdcdc dhjgcdcd cdcdcdcd dcdcdgdc cdcdghjd dcdcdgdc cdcdcdcd"))
obj('gordian_knot', {**mat('#C8A060', 'abcde'), 'k': (50, 36, 24)},
    front=F("kcddddck cdkkkkdc dkcddckd dkdkkdkd dcdeedcd cdkddkdc kdckkcdk kkddddkk"),
    side=F("kkcddckk kdekkedk cdkddkdc dkdkkdkd dcdkkdcd cdkeekdc kdckkcdk kkcddckk"))
obj('living_alloy', {**mat('#8A96A8', 'abcde'), **mat('#3AD06A', 'fghij')},
    front=F("cdcdhcdc dcdchdcd cdchjcdc dchcdhcd chcdcdhc hcdcdcdh dcdcdchd cdcdcdcd"), side=tex('living_alloy', 'ccddh'))
obj('marshroom', {**mat('#6A7A3A', 'abcde'), 'z': (236, 236, 210), 'k': (216, 204, 170), 'l': (186, 172, 140), 'f': (60, 70, 40)},
    front=F("ccdddddc cdzddzdc dddddddd dzddddzd bbbbbbbb ffkkkkff ffkllkff ffkkkkff"),
    top=F("ccdddddc cdzddzdc ddddzddd dzddddzd ddzdddzd dddzdddd cdddzddc ccdddddc"))
obj('morning_dew', {**mat('#4A9A3A', 'abcde'), 'z': (240, 250, 255), 'y': (150, 210, 240)},
    front=over(tex('morning_dew', 'ccdd'), F(".zy..... .yy...e. .....e.. ....e... ...e.zy. ..e..yy. .e...... e.......")))
obj('slimerald', {**mat('#70C850', 'abcde'), **mat('#20B858', 'fghij')},
    front=F("eddddddd dccccccd dccghccd dcghjgcd dcgjigcd dccghccd dccccccd dddddddb"))
obj('watermens_encyclopedia', {**mat('#2A5AA8', 'abcde'), **mat('#E6D6AE', 'mnopq'), 'z': (130, 220, 255)},
    front=put(COVER, {(2, 3): 'z', (5, 3): 'z', (1, 4): 'z', (3, 4): 'z', (4, 4): 'z', (6, 4): 'z'}), side=PAGES, back=SPINE,
    top=["".join(c) for c in zip(*PAGES)], bottom=solid('b'), tier='artifact')

# ---- Wolf slayer drops -----------------------------------------------------------------------------------------------
obj('blood_injector', {**mat('#B8BEC8', 'abcde'), **mat('#C01818', 'fghij')},
    front=F("ddeddedd bbbbbbbb hjjhhhhg hhhhhhgg ehehehgg gggggggf bbbbbbbb ddeddedd"),
    top=F("bbbbbbbb bddddddb bdhhhhdb bdhjjhdb bdhjjhdb bdhhhhdb bddddddb bbbbbbbb"))
obj('bowl_of_fresh_air', {**mat('#BFE6FF', 'abcde'), **mat('#8A5A2E', 'fghij'), 'z': (255, 255, 255)},
    front=F("ccdzzdcc cdzccdzc dzcddzcd ccdzzccc hhhhhhhh ghhhhhhg fgghhggf ffggggff"),
    top=F("hhhhhhhh hdzzddzh hzddzdzh hdzzdzdh hzdzzddh hdzddzzh hddzzddh hhhhhhhh"))
obj('guardian_spirit_stone', {**mat('#8AB8D8', 'abcde'), 'z': (255, 255, 255)},
    front=put(SHARD, {(2, 2): 'z', (5, 2): 'z', (2, 3): 'z', (3, 3): 'z', (4, 3): 'z', (5, 3): 'z', (3, 4): 'z', (4, 4): 'z'}),
    side=mirror(SHARD), top=SHARD, bottom=solid('a'))
obj('pointy_eye', {**mat('#4A3A3A', 'abcde'), 'k': (20, 16, 16), 'z': (240, 236, 226), 'f': (210, 40, 30)},
    front=F("kbkbbkbk bkkkkkkb kzzzzzzk zzfkkfzz zzfkkfzz kzzzzzzk bkkkkkkb kbkbbkbk"), side=tex('pointy_eye', 'bccd'))
obj('slayer_promotion', {**mat('#E8DCB8', 'abcde'), **mat('#C02020', 'fghij'), 'k': (160, 148, 128), 'm': (122, 84, 50)},
    front=F("mmmmmmmm deeeeeed dkkkkkkd dddddddd dkkkkddd dkkkdghd ddddghid mmmmmmmm"),
    side=F("cccccccc dddddddd dddddddd dddddddd dddddddd dddddddd dddddddd cccccccc"))
obj('unfinished_business', {**mat('#E0D0A8', 'abcde'), 'k': (90, 80, 70), 'r': (190, 20, 24)},
    front=[''.join('r' if (x + y) in (5, 8, 11) and 1 <= x <= 6 else 'k' if y in (1, 3, 5) and 1 <= x <= 5 else 'd'
                   for x in range(8)) for y in range(8)], side=tex('unfinished_business', 'cdd'))
obj('wolf_repellent', {**mat('#C8C8D0', 'abcde'), **mat('#E07020', 'fghij'), 'k': (40, 36, 34), 'r': (220, 20, 20)},
    front=F("cdkkkkdc dddddddd hhhhhhhr hkhkhhrh hhkkhrhh hkkkrhhh hhkrhhhh bbbbbbbb"),
    side=F("cdkkkkdc dddddddd hhhhhhhh hhhhhhhh hhhhhhhh hhhhhhhh hhhhhhhh bbbbbbbb"),
    top=F("cccccccc cddddddc cdkkkkdc cdkkkkdc cdkkkkdc cdkkkkdc cddddddc cccccccc"))

# ---- Fishing drops -------------------------------------------------------------------------------------------------------
obj('booger_the_fish', {**mat('#9AB840', 'abcde'), 'k': (20, 20, 20), 'z': (240, 240, 230), 'f': (120, 230, 60)},
    front=F("cddddddc ddeeeedd dzkddzkd dddddddd ddbbbbdd dbffbbbd ddfddddd cdfddddc"), side=tex('booger_the_fish', 'ccdde'))
obj('glistening_scale', {**mat('#60D0E0', 'abcde'), 'p': (255, 170, 220)},
    front=F("ecddecdd cbbbcbbb ddecddec bbcbbbcb ecddepdd cbbbcbbb ddecdpec bbcbbbcb"))
obj('walker_scute', {**mat('#6A7A3A', 'abcde')},
    front=F("aabbbbaa abddddba bddeeddb bdeddedb bddddddb bddeddeb abddddba aabbbbaa"))
obj('leech_sucker', {**mat('#7A1A2A', 'abcde'), 'f': (230, 120, 140), 'z': (240, 236, 220), 'k': (16, 6, 8)},
    front=F("bccccccb cdfzzfdc cfzkkzfc czkkkkzc czkkkkzc cfzkkzfc cdfzzfdc bccccccb"),
    side=F("cccccccc bbbbbbbb dddddddd bbbbbbbb cccccccc bbbbbbbb dddddddd bbbbbbbb"))
obj('soggy_skull', {**mat('#C8C8B0', 'abcde'), 'f': (70, 140, 60), 'k': (24, 30, 34), 'y': (110, 170, 230)},
    front=F("fddddddf dddddddd dkkddkkd dkkddkkd dddkkddd cddddddc dkdkdkdy fcyccycf"), side=tex('soggy_skull', 'cdddf'))

# ---- Galatea and foraging ------------------------------------------------------------------------------------------------
obj('bag_of_seeds', {**mat('#B8935A', 'abcde'), 'f': (122, 90, 48), 'g': (90, 138, 42), 'h': (216, 192, 64)},
    front=F("cbddddbc ccbffbcc cddddddc ddcdddcd dddgdddd ddghgddd dddgdddc bccccccb"),
    top=F("cccccccc ccbbbbcc cbghgbbc cbhgggbc cbgghgbc cbbgbbbc ccbbbbcc cccccccc"))
obj('crunchy_bug', {**mat('#7A4A1E', 'abcde'), 'k': (24, 18, 12), 'z': (250, 230, 190)},
    front=F("kbbbbbbk bkbbbbkb bcddddcb czkddkzc cddddddc bcdeedcb kbccccbk kbbbbbbk"),
    top=F("bbbaabbb cddaeddc cdeadddc cddaddec cddaddcc cddaddcc bcdaadcb kbbaabbk"),
    side=F("bbbbbbbb cdddddde cddddddc cddeddcc ccddddcc bccccccb kbkbkbkb kkkkkkkk"))
obj('isopod_husk', {**mat('#9A9080', 'abcde'), 'k': (40, 36, 32)},
    front=F("kbbbbbbk bddeeddb bbbbbbbb bddeeddb bbbbbbbb bddeeddb bbbbbbbb kbddddbk"))
obj('lazulian_brain', {**mat('#3A5AC8', 'abcde')},
    front=F("bdedbded dbbdedbd debdbbde dbdedbdb bdedbdeb dbdbdedb edbdbded bdedbdbd"),
    top=F("bdedaded dbbdabbd debdadbd dbdeadeb bdedabdb dbdbadeb edbdaded bdedabdb"))
obj('miria_prize', {**mat('#2A2A4A', 'abcde'), **mat('#8A4AD0', 'fghij')},
    front=F("hhcccchh chhcchhc cchhhhcc ccXYYXcc cXYZZYXc cXYZZYXc ccXYYXcc cccccccc"), side=tex('miria_prize', 'ccd'))
obj('refractive_paint_palette', {**mat('#C8A070', 'abcde'), 'r': (220, 40, 40), 'o': (240, 140, 30), 'y': (240, 220, 40),
                                 'g': (60, 190, 60), 'u': (50, 100, 230), 'p': (160, 60, 210), 'k': (40, 30, 24), 'z': (255, 255, 255)},
    front=F("dddddddd drrdoodk dzrdoodd dddddddd dyydggdd dyzdggdd duudppdd cccccccc"),
    side=F("dddddddd cccccccc dddddddd cccccccc dddddddd cccccccc dddddddd cccccccc"))
obj('reinforced_netting', {**mat('#1A3A4A', 'abcde'), 'n': (210, 190, 140), 'm': (150, 156, 166)},
    front=[''.join('m' if x % 3 == 1 and y % 3 == 1 else 'n' if x % 3 == 1 or y % 3 == 1 else 'c' for x in range(8))
           for y in range(8)])
obj('sublime_silk', {**mat('#F0D8F0', 'abcde'), **mat('#8A5A2E', 'fghij'), 'z': (255, 255, 255)},
    front=F("hhhhhhhh dcddcddc cddcdzcd ddcddcdd dcdzdcdd cddcddcd ddcddcdd hhhhhhhh"),
    top=F("hhhhhhhh hiiiiiih higgggih higffgih higffgih higgggih hiiiiiih hhhhhhhh"))
obj('water_hyacinth', {**mat('#2A6AA8', 'abcde'), **mat('#A860E0', 'fghij'), 'y': (250, 220, 70), 'p': (70, 150, 60),
                       'q': (50, 120, 46)},
    front=F("ddccddcd ddhhhddd cdhjhdcd dhjyjhdd dhhjhhdd ppphpppd pqpppqpp cdpppdcd"), side=tex('water_hyacinth', 'cddd'))
obj('wriggleworm', {**mat('#5A3A22', 'abcde'), **mat('#E07F96', 'fghij')},
    front=F("cdcdcdcd dchhhdcd dhcdchdc dcdcdhcd dcdhhcdc dchcdcdc dhcdcdcd chhhhcdc"))
obj('feast_burger', {**mat('#D8A050', 'abcde'), 'f': (90, 180, 60), 'g': (250, 200, 40), 'r': (210, 50, 40),
                     'h': (100, 60, 36), 'i': (130, 82, 50), 'z': (250, 240, 210)},
    front=F("cdzddzdc dddddddd ffgffgff rrrrrrrr hihhihhh hhhhhhhh dddddddd bbbbbbbb"),
    top=F("cddddddc dzddzddd ddddddzd dzdddddd ddddzddd dddzdddz dzdddddd cddddddc"))
obj('divine_gift', {**mat('#F0F0F0', 'abcde')},
    front=F("eddYXdde dddYXddd YYYYXYYY XXXXXXXX dddYXddd dddYXddd cccYXccc bbbYXbbb"),
    top=F("dddYXddd dYYYXXYd dYXZZXYd YYZZZZYY XXZZZZXX dYXZZXYd dYYXXYYd dddYXddd"))
obj('forests_favor', {**mat('#4A3A2A', 'abcde'), **mat('#4AC04A', 'fghij'), 'z': (220, 255, 220)},
    front=F("bcbbbcbz bbbbbhjb bbbhhihb bbhhihhb bhhihhcb bhihhbbb bgfbbbcb fbbzbbbb"), side=tex('forests_favor', 'bbcd'))
obj('gateway_wand', {**mat('#7A5030', 'abcde'), **mat('#8A3AE0', 'fghij'), 'l': (26, 16, 40)},
    front=F("llhhhhll lhjiijhl hjiiiijh hijjjjih hijjjjih hjiiiijh lhjiijhl llhhhhll"),
    side=F("llllllhj llllllih lllllcll llllclll lllcllll llclllll lcllllll clllllll"))
obj('soothing_incense', {**mat('#5A3A2A', 'abcde'), **mat('#B89AE0', 'fghij'), 'l': (42, 36, 64), 'k': (130, 70, 40),
                         'r': (255, 120, 40)},
    front=F("llhllhll lhlllhll lhllhlll llhlhlll lllrhlll lllkllll cccccccc bcdddcdb"))
obj('sparkling_podium', {**mat('#E8E4DC', 'abcde'), 'z': (255, 255, 255)},
    front=F("dddddddd cccccccc cdcdcdcd cdcdcdcd cdcdcdcd cdcdcdcd eeeeeeee bbbbbbbb"),
    top=F("dddddddd dYddddzd YZYddddd dYdddddd ddddzddd dddzZzdd ddddzddd dddddddd"))
obj('super_jacob_system', {**mat('#B8B8C0', 'abcde'), 'k': (36, 36, 40), 'r': (220, 40, 40), 'u': (50, 90, 220),
                           'g': (70, 170, 60), 'y': (240, 210, 40)},
    front=F("dddddddd cccccccc ckkcckkc ckkcckkc cccccccc crcccuuc cccccccc bbbbbbbb"),
    top=F("dddddddd dkkkkkkd dkggggkd dkgyygkd dkkkkkkd dddddddd drdyduud dddddddd"))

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
