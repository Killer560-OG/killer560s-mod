"""Textures for items that arrived on Hypixel's pack models with no older look: SkyBlock 0.28 fishing (bait, boxes,
hooks, charms), wolf slayer drops, Golemforge, engines and the rest. Original art."""
from art_accessories import ARTIFACT, BELT, FLAME, RING, TALISMAN, tier
from art_items import book, bottle
from canvas import Canvas
from engine import Material
from materials import palette

ITEMS = {}

RARITY = {'COMMON': '#E4E4E4', 'UNCOMMON': '#5CD65C', 'RARE': '#5A7CFF', 'EPIC': '#B04CE0',
          'LEGENDARY': '#FFB020', 'MYTHIC': '#FF6AD8'}


def item(*ids):
    def deco(fn):
        for i in ids:
            ITEMS[i] = fn
        return fn
    return deco


def outer(colour):
    return Material(colour, outer=True)


# ---- fishing bait: a speckled bait ball; its box is a small crate with the bait's mark on a paper label --------

def bait_ball(c, cx, cy, r):
    c.ellipse(cx, cy, r, r * 0.9, 'e')
    for dx, dy in ((-1, -1), (1, 0), (0, 1), (-2, 1), (2, -1)):
        x, y = int(cx + dx * r / 3), int(cy + dy * r / 3)
        if c.get(x, y) == 'e':
            c.set(x, y, 'x')
    c.set(int(cx - r / 2), int(cy - r / 2), 'E')


def bait(colour):
    def draw():
        c = Canvas()
        c.line(8, 1, 8, 4, 's')
        bait_ball(c, 8, 9.5, 5.5)
        return c.grid(), palette(e=colour, x=Material('#5A3A22', flat=True), s=outer('#D8CFBC'))
    return draw


for _r in ('COMMON', 'UNCOMMON', 'RARE', 'EPIC', 'MYTHIC'):
    ITEMS[_r + '_BAIT'] = bait(RARITY[_r])

BOX_MARKS = {
    'BASIC': (["..aa..", ".aAaa.", "aaaaaa", ".aaaa.", "..aa.."], dict(a='#9A9A9A')),
    'CARROT': (["....vv", "...vv.", "..oo..", ".ooo..", "oo...."], dict(o='#EE8A1C')),
    'FISH': ([".bb..b", "bbbbbb", "b#bbb.", "bbbbbb", ".bb..b"], dict(b='#5FA8C8')),
    'ICE': (["..qq..", ".qQqq.", "qqqqqq", ".qqqq.", "..qq.."], dict(q='#A8E4FF')),
    'SPOOKY': ([".oooo.", "o#oo#o", "oooooo", "o####o", ".oooo."], dict(o='#EE7A1C')),
    'WHALE': (["b....b", "bb..bb", ".bbbb.", "..bb..", "..bb.."], dict(b='#3C6EC8')),
}
for _r in ('COMMON', 'UNCOMMON', 'RARE', 'EPIC', 'LEGENDARY', 'MYTHIC'):
    BOX_MARKS[_r] = (["..ee..", ".eEee.", "eeeeee", ".eeee.", "..ee.."], dict(e=RARITY[_r]))


def bait_box(kind):
    mark, pal = BOX_MARKS[kind]

    def draw():
        c = Canvas()
        c.rect(1, 3, 14, 14, 'w')
        c.rect(1, 3, 14, 4, 'd')
        for x in (1, 14):
            c.rect(x, 3, x, 14, 'd')
        c.rect(1, 14, 14, 14, 'd')
        c.rect(4, 6, 11, 12, 's')
        c.stamp(mark, 5, 7)
        return c.grid(), palette(**pal)
    return draw


for _k in BOX_MARKS:
    ITEMS['BOX_OF_FISHING_BAIT_' + _k] = bait_box(_k)


def hook(colour):
    def draw():
        c = Canvas()
        c.ring(9, 2.5, 2, 2, 1, 'i')
        c.line(9, 4, 9, 11, 'i', 2)
        c.ring(6.5, 10.5, 4, 4, 1.6, 'i')
        c.rect(2, 6, 10, 10, '.')
        c.line(9, 4, 9, 10, 'i', 2)
        c.line(3, 10, 3, 7, 'i')
        c.set(4, 8, 'i')
        c.set(10, 5, 'I')
        c.ellipse(9.5, 1.5, 1, 1, '.')
        c.set(9, 1, 'e')
        return c.grid(), palette(i=outer('#C3C9D0'), e=Material(colour, flat=True))
    return draw


ITEMS['UNCOMMON_HOOK'] = hook(RARITY['UNCOMMON'])
ITEMS['RARE_HOOK'] = hook(RARITY['RARE'])
ITEMS['EPIC_HOOK'] = hook(RARITY['EPIC'])


@item('COD_SINKER')
def cod_sinker():
    c = Canvas()
    c.ring(8, 2.5, 1.8, 1.8, 0.9, 'i')
    c.ellipse(8, 9.5, 4.5, 5.5, 'a')
    c.rect(4, 9, 12, 10, 'b')
    c.set(6, 6, 'A')
    return c.grid(), palette(i=outer('#C3C9D0'), a='#6E7178', b='#B8A27A')


def dolphin_charm(r):
    def draw():
        c = Canvas()
        cy = 15.5 - r
        c.line(8, 0, 8, int(cy - r), 's')
        c.ellipse(8, cy, r, r, 'b')
        c.ring(8, cy, r, r, 1, 'g')
        x0, y0 = 8 - 3, int(cy) - 2
        c.stamp(["...aa.", ".aaaa.", "aAaaaa", "..a..a"], x0, y0)
        return c.grid(), palette(b='#3C8FD0', g='#E0AE38', a='#C8D4E0', s=outer('#D8CFBC'))
    return draw


for _n, _r in (('SMALL', 3.6), ('MEDIUM', 4.6), ('LARGE', 5.5), ('GIANT', 6.4), ('MASSIVE', 7.3)):
    ITEMS[_n + '_DOLPHIN_CHARM'] = dolphin_charm(_r)


@item('GLISTENING_SCALE')
def glistening_scale():
    c = Canvas()
    c.ellipse(8, 6.5, 6, 6, 'e')
    c.rect(1, 7, 14, 15, '.')
    c.ellipse(8, 7, 6, 7.5, 'e')
    c.rect(0, 0, 15, 6, '.')
    c.ellipse(8, 6.5, 6, 6, 'e')
    c.ring(8, 6.5, 4, 4, 1, 'x')
    c.ring(8, 6.5, 2, 2, 1, 'x')
    c.set(5, 3, 'E')
    for x, y in ((1, 2), (14, 4), (12, 14)):
        c.set(x, y, '*')
    return c.grid(), palette(e='#6ADCD0', x=Material('#3A9A98', flat=True))


@item('WALKER_SCUTE')
def walker_scute():
    c = Canvas([
        "................",
        "......aaaa......",
        "....aaaaaaaa....",
        "...aaaaaaaaaa...",
        "..aaaaaaaaaaaa..",
        "..aaaaaaaaaaaa..",
        ".aaaaaaaaaaaaaa.",
        ".aaaaaaaaaaaaaa.",
        ".aaaaaaaaaaaaaa.",
        "..aaaaaaaaaaaa..",
        "..aaaaaaaaaaaa..",
        "...aaaaaaaaaa...",
        "....aaaaaaaa....",
        "......aaaa......",
        "................",
        "................",
    ])
    c.line(8, 2, 8, 12, 'x')
    for y in (5, 9):
        c.line(3, y, 13, y, 'x')
    c.set(5, 3, 'A')
    return c.grid(), palette(a='#8A7A4A', x=Material('#5A4A2A', flat=True))


def heart():
    c = Canvas([
        "................",
        "................",
        "...rrr....rrr...",
        "..rrrrr..rrrrr..",
        ".rrRrrrrrrrrrrr.",
        ".rRrrrrrrrrrrrr.",
        ".rrrrrrrrrrrrrr.",
        ".rrrrrrrrrrrrrr.",
        "..rrrrrrrrrrrr..",
        "...rrrrrrrrrr...",
        "....rrrrrrrr....",
        ".....rrrrrr.....",
        "......rrrr......",
        ".......rr.......",
        "................",
        "................",
    ])
    return c.grid(), palette(r='#C82A3A')


def hydra_heart():
    grid, pal = heart()
    c = Canvas(grid)
    for x, y in ((5, 6), (8, 8), (11, 6), (6, 9), (10, 9)):
        c.set(x, y, 'n')
    pal['r'] = Material('#3E7A4A')
    pal['n'] = Material('#7AD07A', flat=True)
    return c.grid(), pal


def regen_heart():
    grid, pal = heart()
    c = Canvas(grid)
    c.rect(7, 4, 8, 9, 'z')
    c.rect(5, 6, 10, 7, 'z')
    pal['z'] = Material('#7CF07C', flat=True)
    return c.grid(), pal


ITEMS['HYDRA_HEART'] = hydra_heart
ITEMS['EVER_REGENERATING_HEART'] = regen_heart


@item('LEECH_SUCKER')
def leech_sucker():
    c = Canvas()
    c.ellipse(8, 8, 6.5, 6.5, 'j')
    c.ring(8, 8, 3.5, 3.5, 1.2, 'x')
    c.ellipse(8, 8, 2.3, 2.3, 'r')
    for x, y in ((8, 3), (3, 8), (13, 8), (8, 13)):
        c.set(x, y, 'x')
    return c.grid(), palette(j='#7A4A5E', x='#F0E6D8', r='#5A1020')


@item('SOGGY_SKULL')
def soggy_skull():
    c = Canvas([
        "................",
        "....zzzzzzz.....",
        "...zzzzzzzzz....",
        "..zZzzzzzzzzz...",
        "..zzzzzzzzzzz...",
        "..zz###zz###z...",
        "..zz###zz###z...",
        "..zzzzz#zzzzz...",
        "...zzzzzzzzz....",
        "....z#z#z#z.....",
        "....zzzzzzz.....",
        "................",
        "................",
        "................",
        "................",
        "................",
    ])
    for x, y0, y1 in ((3, 9, 12), (6, 11, 14), (10, 11, 13), (12, 8, 11)):
        c.line(x, y0, x, y1, 'b')
    return c.grid(), palette(z='#D8D2B8', b=Material('#5AA0E0', alpha=210))


@item('BOOGER_THE_FISH')
def booger_fish():
    c = Canvas()
    c.ellipse(7, 8, 5.5, 3.8, 'v')
    c.stamp(["e..", "ee.", "eee", "ee.", "e.."], 12, 6)
    c.set(4, 7, '#')
    c.set(2, 10, 'n')
    c.set(2, 11, 'n')
    c.set(6, 6, 'V')
    return c.grid(), palette(v='#8AC23A', e='#6A9A2A', n=Material('#B8E060', flat=True))


# ---- Golemforge: engines, andesite, hearts and blueprints ----------------------------------------------------------

def engine(metal, size):
    def draw():
        c = Canvas()
        w, h = size
        x0, y1 = (16 - w) // 2, 14
        y0 = y1 - h + 1
        c.rect(x0, y0, x0 + w - 1, y1, 'm')
        for x in range(x0 + 1, x0 + w - 1, 2):
            c.rect(x, y0 + 1, x, y0 + 1, 'x')
        c.rect(x0 + 1, y1 - 2, x0 + w - 2, y1 - 1, 'd')
        px = x0 + w // 2
        c.rect(px - 1, max(0, y0 - 3), px, y0 - 1, 'i')
        c.set(px - 1, max(0, y0 - 3), 'I')
        if w >= 10:
            c.ring(x0 + 2.5, y0 + 3.5, 2, 2, 1, 'g')
        c.set(x0, y0, 'M')
        return c.grid(), palette(m=metal, d=Material(metal).ramp['shadow'], x=Material('#2A2420', flat=True),
                                 g='#5A5A60')
    return draw


ENGINE_SIZES = (('SMALL', (6, 5)), ('MEDIUM', (8, 7)), ('LARGE', (11, 9)), ('GIANT', (14, 11)))
for _n, _s in ENGINE_SIZES:
    ITEMS[_n + '_COPPER_ENGINE'] = engine('#C8703A', _s)
    ITEMS[_n + '_IRON_ENGINE'] = engine('#B8BEC6', _s)


def chunk(r):
    def draw():
        c = Canvas()
        cy = 15.2 - r * 0.85
        c.ellipse(8, cy, r, r * 0.85, 'a')
        for dx, dy in ((-0.4, -0.3), (0.3, 0.1), (-0.1, 0.4), (0.5, -0.4)):
            x, y = int(8 + dx * r), int(cy + dy * r)
            if c.get(x, y) == 'a':
                c.set(x, y, 'z')
        c.set(int(8 - r / 2), int(cy - r / 2), 'A')
        return c.grid(), palette(a='#8C8C8E', z=Material('#B4B4B6', flat=True))
    return draw


for _n, _r in (('SMALL', 3.2), ('MEDIUM', 4.4), ('LARGE', 5.6), ('GIANT', 7.0)):
    ITEMS[_n + '_ANDESITE_CHUNK'] = chunk(_r)


@item('GOLEMHEART')
def golemheart():
    c = Canvas()
    c.ellipse(8, 8, 6.5, 6.5, 'a')
    c.line(3, 5, 6, 8, 'x')
    c.line(12, 4, 10, 7, 'x')
    c.line(5, 12, 8, 10, 'x')
    c.ellipse(8, 8.5, 2.4, 2.4, 'o')
    c.set(8, 8, '@')
    return c.grid(), palette(a='#8A8478', x=Material('#4A443C', flat=True), o='#F08A2A')


@item('GOLEMHEART_CHAMBER')
def golemheart_chamber():
    c = Canvas()
    c.rect(2, 1, 13, 2, 'i')
    c.rect(2, 13, 13, 14, 'i')
    for x in (2, 5, 10, 13):
        c.rect(x, 3, x, 12, 'i')
    c.ellipse(7.5, 8, 2.2, 2.2, 'o')
    c.set(7, 7, '@')
    return c.grid(), palette(i='#7A7E86', o='#F08A2A')


SCRAP = [
    "................",
    "..bbbbbb..bbb...",
    ".bbbbbbbbbbbbb..",
    ".bbbbbbbbbbbbbb.",
    "..bbbbbbbbbbbbb.",
    ".bbbbbbbbbbbbb..",
    ".bbbbbbbbbbbbbb.",
    "..bbbbbbbbbbbbb.",
    "..bbbbbbbbbbbbbb",
    ".bbbbbbbbbbbbbb.",
    ".bbbbbbbbbbbbb..",
    "..bbbbbbbbbbbbb.",
    "..bbbbbbbbbbbb..",
    "...bbbb..bbbbb..",
    "................",
    "................",
]
SCRAP_MARKS = {
    'HIDDEN': ["......", ".zzzz.", "zz##zz", ".zzzz.", "......", "......"],
    'FELINE': ["z....z", "zz..zz", "zzzzzz", "z#zz#z", "zzzzzz", ".zzzz."],
    'HEARTY': [".zz.zz", "zzzzzz", "zzzzzz", ".zzzz.", "..zz..", "......"],
    'LEAFY': ["...zz.", "..zzz.", ".zz#z.", "zz#...", "#.....", "......"],
    'TIMED': [".zzzz.", "z..#.z", "z..#.z", "z.##.z", "z....z", ".zzzz."],
    'RIPPED': ["z.....", ".z....", "..z...", "...z..", "....z.", ".....z"],
    'RESONATING': ["z.z.z.", ".z.z.z", "......", "z.z.z.", ".z.z.z", "......"],
    'VOIDED': [".pppp.", "pp##pp", "p####p", "p####p", "pp##pp", ".pppp."],
    'FOOLS': ["z.zz.z", ".zzzz.", "..zz..", ".zzzz.", "z#zz#z", ".zzzz."],
}


def blueprint_scrap(kind):
    def draw():
        c = Canvas(SCRAP)
        for y in (4, 10):
            for x in range(2, 15, 3):
                if c.get(x, y) == 'b':
                    c.set(x, y, 'l')
        c.stamp(SCRAP_MARKS[kind], 5, 5)
        return c.grid(), palette(b='#2E5FA8', l=Material('#6A92D0', flat=True), z=Material('#E8F0FF', flat=True),
                                 p=Material('#9257D6', flat=True))
    return draw


for _k in SCRAP_MARKS:
    ITEMS[_k + '_BLUEPRINT_SCRAP'] = blueprint_scrap(_k)


@item('GOLD_GOLEM_PET_BLUEPRINT')
def gold_golem_blueprint():
    c = Canvas()
    c.rect(1, 2, 14, 13, 'b')
    c.rect(0, 2, 1, 13, 'w')
    c.rect(14, 2, 15, 13, 'w')
    c.stamp([
        ".gggg.",
        "gggggg",
        "g#gg#g",
        "gggggg",
        ".gg#g.",
        ".gggg.",
    ], 5, 4)
    for x in range(3, 13, 2):
        c.set(x, 12, 'l')
    return c.grid(), palette(b='#2E5FA8', w='#D8CFBC', g='#F0C030', l=Material('#6A92D0', flat=True))


# ---- wolf slayer and the other slayer drops -----------------------------------------------------------------------

SHARD = [
    "................",
    "..........ee....",
    ".........eEe....",
    "........eEeee...",
    ".......eEeeee...",
    "......eEeeeeee..",
    ".....eeeeeeeee..",
    "....eeeeeeeeee..",
    "...eeeeeeeeee...",
    "...eeeeeeeeee...",
    "..eeeeeeeeee....",
    "..eeeeeeeee.....",
    "..eeeeeeee......",
    "...eeeee........",
    "....ee..........",
    "................",
]


def fragment(colour, vein):
    def draw():
        c = Canvas(SHARD)
        c.line(4, 12, 11, 4, 'x')
        return c.grid(), palette(e=colour, x=Material(vein, flat=True))
    return draw


ITEMS['INFERNO_FRAGMENT'] = fragment('#E0522A', '#FFD040')
ITEMS['REVENANT_FRAGMENT'] = fragment('#4E7A3A', '#A8E070')
ITEMS['SVEN_FRAGMENT'] = fragment('#C8C8CE', '#7A7A84')
ITEMS['TARANTULA_FRAGMENT'] = fragment('#5A2A2A', '#D03030')
ITEMS['VOIDGLOOM_FRAGMENT'] = fragment('#6A3AA8', '#E070F0')


@item('BLOOD_INJECTOR')
def blood_injector():
    c = Canvas()
    c.line(2, 13, 4, 11, 'i')
    c.line(4, 12, 11, 5, 'q', 3)
    c.line(5, 12, 9, 8, 'r', 2)
    c.line(11, 3, 14, 6, 'i')
    c.line(12, 4, 14, 2, 'i')
    return c.grid(), palette(i=outer('#C3C9D0'), q=Material('#D8F0F6', alpha=200), r='#B0182A')


@item('BOWL_OF_FRESH_AIR')
def bowl_of_fresh_air():
    c = Canvas()
    c.ellipse(8, 10, 7, 4.5, 'w')
    c.rect(0, 0, 15, 9, '.')
    c.rect(1, 9, 14, 9, 'd')
    for x, y in ((5, 7), (6, 6), (7, 6), (8, 7), (9, 5), (10, 4), (11, 4), (6, 3), (7, 2)):
        c.set(x, y, 'z')
    return c.grid(), palette(w='#9C6B3C', d='#6A4426', z=Material('#CFF4FF', alpha=200, flat=True))


PAW = ["........", "..p..p..", ".pp..pp.", "........", "..pppp..", ".pppppp.", ".pppppp.", "..p..p.."]
WOLF = ["z......z", "zz....zz", "zzzzzzzz", "z#zzzz#z", "zzzzzzzz", ".zz##zz.", "..zzzz..", "...zz..."]
SPIKES = ["...x....", "..xxx...", "x.xxx.x.", "xxxxxxx.", ".xxxxx..", "xxxxxxx.", "x.xxx.x.", "...x...."]
STAIRS = ["......aa", "......aa", "....aaaa", "....aaaa", "..aaaaaa", "..aaaaaa", "aaaaaaaa", "aaaaaaaa"]
BAIT_MARK = ["........", "...ss...", "...ss...", "..eeee..", ".eeExee.", ".eexeee.", "..eeee..", "........"]
EMERALD = ["...ee...", "..eEee..", ".eEeeee.", "eeeeeeee", ".eeeeee.", "..eeee..", "...ee...", "........"]
PICK = ["aaaaaa..", ".a..wa..", ".....aw.", "....w.a.", "...w..a.", "..w.....", ".w......", "w......."]
XP = [".eeeee..", "eeEeeee.", "eeeeeee.", "eeexeee.", "eeeeeee.", ".eeeee..", "........", "........"]


def accessory(template, face, emblem, pal, gem=None):
    def draw():
        grid = tier(template, face, emblem, gem, oy=5 if template is TALISMAN else 4)
        p = dict(pal)
        if template is RING:
            p['g'] = Material(p.get('g', '#E0AE38'), outer=True)
        return grid, palette(**p)
    return draw


ITEMS.update({
    'AUTOSTEP_TALISMAN': accessory(TALISMAN, 't', STAIRS, dict(a='#A8A8AA')),
    'BAIT_TALISMAN': accessory(TALISMAN, 'b', BAIT_MARK, dict(e='#B87A4A', s='#D8CFBC')),
    'BAIT_ARTIFACT': accessory(ARTIFACT, 'b', BAIT_MARK, dict(e='#B87A4A', s='#D8CFBC')),
    'EMERALD_TALISMAN': accessory(TALISMAN, 'k', EMERALD, dict(e='#2FCF6A', k='#1E3A2A')),
    'HASTE_TALISMAN': accessory(TALISMAN, 'y', PICK, dict(a='#7FD8E0', w='#6A4426')),
    'SMELTING_TALISMAN': accessory(TALISMAN, 'x', FLAME, dict(x='#3A3A3E')),
    'SPIKED_TALISMAN': accessory(TALISMAN, 't', SPIKES, dict(x='#E8E0D0')),
    'SPIKED_RING': accessory(RING, 't', None, dict(e='#2BB3A3', g='#C3C9D0'),
                             gem=["..x...", ".xxx..", "xxxxx.", ".xxx.."]),
    'EXPERIENCE_RING': accessory(RING, 'v', None, dict(e='#7CE040'),
                                 gem=["..ee..", ".eEee.", ".eeee.", "..ee.."]),
    'SLAYENT_RING': accessory(RING, 'r', None, dict(e='#C9342A', g='#5A5A60'),
                              gem=["r....r", ".r..r.", "..rr..", ".r..r."]),
    'ETHOLOGIST_ARTIFACT': accessory(ARTIFACT, 'f', PAW, dict(p='#6A4426')),
    'WOLF_ARTIFACT': accessory(ARTIFACT, 'k', WOLF, dict(z='#D0D0D8', k='#2E2E3A')),
})


@item('POINTY_EYE')
def pointy_eye():
    c = Canvas()
    for x0, y0, x1, y1 in ((8, 0, 8, 3), (8, 12, 8, 15), (0, 8, 3, 8), (12, 8, 15, 8),
                           (2, 2, 4, 4), (13, 2, 11, 4), (2, 13, 4, 11), (13, 13, 11, 11)):
        c.line(x0, y0, x1, y1, 'a')
    c.ellipse(8, 8, 4.5, 4.5, 'z')
    c.ellipse(8, 8, 2.2, 2.2, 'r')
    c.set(8, 8, '#')
    c.set(6, 6, 'Z')
    return c.grid(), palette(a='#B8B0A0', z='#F3F3F0', r='#C0283A')


@item('SPECKLED_BELT')
def speckled_belt():
    c = Canvas(BELT)
    for x, y in ((5, 2), (10, 3), (1, 6), (14, 7), (3, 10), (12, 10)):
        c.set(x, y, 'x')
    return c.grid(), palette(l=outer('#C8B898'), x=Material('#5A4A3A', flat=True), g='#9C6B3C', e='#E0D8C8')


@item('SPECKLED_CLOAK')
def speckled_cloak():
    c = Canvas([
        "................",
        "....gg....gg....",
        "...lllllllllll..",
        "..lllllllllllll.",
        "..lllllllllllll.",
        "..lllllllllllll.",
        ".llllllllllllll.",
        ".lllllllllllllll",
        ".lllllllllllllll",
        ".lllllllllllllll",
        "llllllllllllllll",
        "llllllllllllllll",
        "llllllllllllllll",
        "lll.llll.llll.ll",
        "................",
        "................",
    ])
    for x, y in ((4, 4), (9, 3), (12, 6), (3, 8), (7, 9), (11, 11), (5, 12), (14, 9)):
        c.set(x, y, 'x')
    return c.grid(), palette(l='#C8B898', x=Material('#5A4A3A', flat=True), g='#E0AE38')


@item('SPECKLED_GAUNTLET')
def speckled_gauntlet():
    c = Canvas([
        "................",
        "....l.l.l.......",
        "...llllllll.....",
        "...llllllll.....",
        "...lllllllll.l..",
        "...lllllllllll..",
        "...llllllllll...",
        "...lllllllll....",
        "...llllllll.....",
        "...llllllll.....",
        "..gggggggggg....",
        "..gggggggggg....",
        "..llllllllll....",
        "..llllllllll....",
        "................",
        "................",
    ])
    for x, y in ((5, 3), (9, 5), (4, 7), (7, 8), (6, 12), (10, 13)):
        c.set(x, y, 'x')
    return c.grid(), palette(l='#C8B898', x=Material('#5A4A3A', flat=True), g='#9C6B3C')


def necklace(pendant, pal):
    def draw():
        c = Canvas()
        c.line(2, 0, 6, 6, 's')
        c.line(13, 0, 9, 6, 's')
        c.stamp(pendant, 4, 6)
        p = dict(pal)
        p['s'] = outer(p.get('s', '#E0AE38'))
        return c.grid(), palette(**p)
    return draw


ITEMS['SPECKLED_NECKLACE'] = necklace([
    "..eeee..", ".eeeeee.", "eexeeeEe", "eeeeexee", "eexeeeee", ".eeeeee.", "..eeee..", "........"],
    dict(e='#C8B898', x='#5A4A3A', s='#9C6B3C'))
_CROWN = ["g.g..g.g", "gggggggg", "grggggrg", "gggggggg", ".eeeeee.", "..eEee..", "...ee...", "........"]
ITEMS['VENGEFUL_MONARCH_GLOVES'] = necklace(_CROWN, dict(g='#E0AE38', r='#C9342A', e='#7A1A2A', s='#5A5A60'))
ITEMS['STARRED_VENGEFUL_MONARCH_GLOVES'] = necklace(_CROWN, dict(g='#F6D860', r='#C9342A', e='#B0182A',
                                                                 s='#5A5A60'))


@item('GUARDIAN_SPIRIT_STONE')
def guardian_spirit_stone():
    c = Canvas()
    c.ellipse(8, 8.5, 5.5, 6.5, 'a')
    c.stamp(["..b..", ".bbb.", "b.b.b", "..b..", "..b.."], 6, 6)
    c.set(5, 4, 'A')
    return c.grid(), palette(a='#6E7178', b=Material('#6AD8F0', flat=True))


def wisp(core, glow):
    def draw():
        c = Canvas()
        c.ellipse(8, 9, 5, 5, 'e')
        c.stamp(["..e..", ".ee..", ".eee.", "eeee."], 6, 1)
        c.ellipse(8, 9.5, 2.5, 2.5, 'g')
        c.set(7, 8, '@')
        for x, y in ((2, 4), (13, 6), (3, 14), (13, 13)):
            c.set(x, y, '*')
        return c.grid(), palette(e=Material(core, alpha=220), g=glow)
    return draw


ITEMS['NATURE_SPIRIT'] = wisp('#5FC84A', '#C8F07A')
ITEMS['SOUL_OF_THE_OMEGA'] = wisp('#5A3A9A', '#C890F0')


@item('SLAYER_PROMOTION')
def slayer_promotion():
    c = Canvas()
    c.rect(3, 1, 12, 14, 's')
    for y in (3, 5, 7):
        c.line(5, y, 10, y, 'x')
    c.ellipse(10, 11.5, 2.5, 2.5, 'r')
    c.line(9, 13, 8, 15, 'r')
    c.line(11, 13, 12, 15, 'r')
    return c.grid(), palette(s='#ECE2C8', x=Material('#8A7A60', flat=True), r='#B0182A')


@item('STRONG_WOLF_CATALYST')
def strong_wolf_catalyst():
    c = Canvas()
    c.rect(3, 1, 12, 2, 'i')
    c.rect(3, 13, 12, 14, 'i')
    c.ellipse(8, 8, 3.8, 5, 'e')
    c.set(7, 5, 'E')
    for x in (3, 12):
        c.rect(x, 3, x, 12, 'i')
    return c.grid(), palette(i='#8A8E96', e='#D8D8E8')


@item('UNFINISHED_BUSINESS')
def unfinished_business():
    c = Canvas()
    c.rect(2, 3, 12, 14, 's')
    c.line(12, 3, 9, 6, '.')
    c.line(12, 4, 10, 6, '.')
    c.set(12, 5, '.')
    for y in (6, 8, 10):
        c.line(4, y, 9, y, 'x')
    c.line(9, 12, 14, 1, 'f')
    c.set(9, 12, '#')
    return c.grid(), palette(s='#ECE2C8', x=Material('#8A7A60', flat=True), f=outer('#3A3A44'))


@item('WOLF_REPELLENT')
def wolf_repellent():
    c = Canvas()
    c.rect(4, 4, 11, 14, 'r')
    c.rect(5, 1, 8, 3, 'i')
    c.rect(9, 2, 10, 2, 'i')
    c.rect(4, 8, 11, 11, 'z')
    c.stamp(["z..z", "zzzz", ".##."], 6, 8)
    for x, y in ((12, 1), (13, 3), (14, 2)):
        c.set(x, y, '*')
    return c.grid(), palette(r='#4A7A3A', i='#C3C9D0', z='#E8E0D0')


# ---- reforge and power stones -------------------------------------------------------------------------------------

@item('BLADE_OIL')
def blade_oil():
    c = bottle('o', 6)
    return c.grid(), palette(q=Material('#D8F0F6', alpha=190), o='#D8A630')


@item('CROSSGUARD_POLISH')
def crossguard_polish():
    c = Canvas()
    c.ellipse(8, 10, 6.5, 4.5, 'i')
    c.ellipse(8, 7, 6.5, 2.5, 'I')
    c.ellipse(8, 7, 4.5, 1.6, 'y')
    c.line(6, 11, 10, 11, 'r')
    return c.grid(), palette(i='#B8BEC6', y='#F0D070', r=Material('#C9342A', flat=True))


@item('GORDIAN_KNOT')
def gordian_knot():
    c = Canvas()
    c.ring(6, 7, 4, 4, 1.6, 's')
    c.ring(10, 9, 4, 4, 1.6, 's')
    c.line(2, 14, 5, 11, 's', 2)
    c.line(13, 2, 11, 5, 's', 2)
    return c.grid(), palette(s=outer('#C8A060'))


@item('LIVING_ALLOY')
def living_alloy():
    c = Canvas([
        "................",
        "................",
        "................",
        "................",
        ".....iiiiiiii...",
        "....iIiiiiiiii..",
        "...iiiiiiiiiiii.",
        "..iiiiiiiiiiiii.",
        ".iiiiiiiiiiiiii.",
        ".iiiiiiiiiiiii..",
        ".iiiiiiiiiiii...",
        "................",
        "................",
        "................",
        "................",
        "................",
    ])
    for x0, y0, x1, y1 in ((3, 8, 7, 6), (7, 6, 11, 8), (9, 9, 13, 7)):
        c.line(x0, y0, x1, y1, 'v')
    return c.grid(), palette(i='#9AA0A8', v=Material('#5AE07A', flat=True))


@item('OXIDIZING_SUBSTANCE')
def oxidizing_substance():
    c = bottle('t', 7)
    for x, y in ((6, 11), (9, 12), (8, 10)):
        c.set(x, y, 'T')
    return c.grid(), palette(q=Material('#D8F0F6', alpha=190), t='#3AB898')


@item('SLIMERALD')
def slimerald():
    c = Canvas()
    c.stamp([
        "....eeeeeeee....",
        "...eEEeeeeeee...",
        "..eEeeeeeeeeee..",
        ".eeeeeeeeeeeeee.",
        ".eeeeeeeeeeeeee.",
        "..eeeeeeeeeeee..",
        "...eeeeeeeeee...",
        "....eeeeeeee....",
        ".....eeeeee.....",
        "......eeee......",
        ".......ee.......",
    ], 0, 3)
    c.ellipse(8, 7, 3, 2.5, 'v')
    return c.grid(), palette(e=Material('#5ADA5A', alpha=230), v='#2FA03A')


@item('WATERMENS_ENCYCLOPEDIA')
def watermens_encyclopedia():
    c, pal = book('#2E6AA8', ["......", "z.z.z.", ".z.z.z", "......", "z.z.z.", ".z.z.z"])
    pal['z'] = Material('#BCE8FF', flat=True)
    return c.grid(), pal


@item('DIAMOND_FLESH')
def diamond_flesh():
    c = Canvas()
    c.ellipse(8, 9, 6.5, 5, 'j')
    for x, y in ((5, 7), (9, 6), (11, 10), (6, 11)):
        c.stamp(["e.", "Ee"], x, y)
    return c.grid(), palette(j='#C8686A', e='#6AE8F0')


# ---- gadgets and the rest -----------------------------------------------------------------------------------------

def laser(beam):
    def draw():
        c = Canvas()
        c.rect(2, 6, 11, 9, 'i')
        c.rect(11, 7, 13, 8, 'a')
        c.rect(3, 10, 5, 13, 'd')
        c.rect(5, 5, 8, 5, 'a')
        c.line(14, 7, 15, 7, 'e')
        c.set(4, 7, 'e')
        c.set(3, 6, 'I')
        return c.grid(), palette(i='#B8BEC6', a='#6E7178', d='#5A4030', e=Material(beam, flat=True))
    return draw


ITEMS['ORE_LASER'] = laser('#6AE8F0')
ITEMS['REDSTONE_REPULSOR'] = laser('#FF3030')


@item('LIQUID_TUNING')
def liquid_tuning():
    c = bottle('p', 6)
    c.stamp(["..zz", "..z.", "zzz.", "zz.."], 6, 9)
    return c.grid(), palette(q=Material('#D8F0F6', alpha=190), p='#9257D6', z=Material('#F3F3F0', flat=True))


@item('LAZULIAN_BRAIN')
def lazulian_brain():
    c = Canvas()
    c.ellipse(8, 8.5, 6.5, 5.5, 'b')
    for x0, y0, x1, y1 in ((8, 4, 8, 13), (4, 6, 6, 8), (11, 6, 10, 9), (4, 11, 6, 10), (12, 11, 10, 11)):
        c.line(x0, y0, x1, y1, 'x')
    c.set(5, 5, 'B')
    return c.grid(), palette(b='#3A6AE0', x=Material('#1E3A90', flat=True))


@item('DIVINE_GIFT')
def divine_gift():
    c = Canvas()
    c.rect(2, 6, 13, 14, 'z')
    c.rect(1, 4, 14, 6, 'z')
    c.rect(7, 4, 8, 14, 'g')
    c.rect(1, 5, 14, 5, 'g')
    c.stamp(["gg..gg", ".gggg."], 5, 2)
    for x, y in ((1, 1), (14, 2)):
        c.set(x, y, '*')
    return c.grid(), palette(z='#F3F3F0', g='#E0AE38')


@item('ENDLESS_BUSHEL')
def endless_bushel():
    c = Canvas()
    for x in range(3, 13, 2):
        c.line(x, 1, x + (1 if x > 7 else -1), 6, 'y')
    c.rect(2, 7, 13, 14, 'w')
    for y in (9, 12):
        c.line(2, y, 13, y, 'd')
    c.ring(8, 8, 3, 3, 1, 'g')
    c.rect(4, 4, 12, 8, '.')
    for x in range(3, 13, 2):
        c.line(x, 2, x, 6, 'y')
    c.rect(2, 7, 13, 7, 'd')
    return c.grid(), palette(y='#E8C850', w='#B0804A', d='#7A5430', g='#E0AE38')


@item('TRADE_TOKEN')
def trade_token():
    c = Canvas()
    c.ellipse(8, 8, 6.5, 6.5, 'y')
    c.ring(8, 8, 6.5, 6.5, 1, 'h')
    c.stamp(["..x...", ".xxxxx", "..x...", "...x..", "xxxxx.", "...x.."], 5, 5)
    c.set(5, 4, 'Y')
    return c.grid(), palette(x=Material('#7A4A10', flat=True))


@item('FOUR_LEAF_CLOVER')
def four_leaf_clover():
    c = Canvas()
    for cx, cy in ((5.5, 5.5), (10.5, 5.5), (5.5, 10.5), (10.5, 10.5)):
        c.ellipse(cx, cy, 3, 3, 'v')
    c.line(8, 8, 13, 15, 'n')
    c.set(4, 4, 'V')
    c.line(7, 7, 8, 8, 'n')
    return c.grid(), palette()

