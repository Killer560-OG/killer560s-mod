"""Builds the RNG tracker's shipped drop table from raw hypixelskyblock.minecraft.wiki wikitext (fetch.sh downloads it
into ./wiki). Usage: python -I build_table.py <out drop-table.json>

Every number comes from the wiki text; nothing is estimated here except the arithmetic noted per section."""
import json, os, re, sys
from datetime import date

HERE = os.path.dirname(os.path.abspath(__file__))
WIKI = os.path.join(HERE, "wiki")
BASE = "https://hypixelskyblock.minecraft.wiki/w/"
ROMAN = ["", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"]
ROMAN_N = {r: i for i, r in enumerate(ROMAN) if r}
BOSS = {"revenant": "Revenant Horror", "tarantula": "Tarantula Broodfather", "sven": "Sven Packmaster",
        "voidgloom": "Voidgloom Seraph", "inferno": "Inferno Demonlord", "vampire": "Riftstalker Bloodfiend"}
CHESTS = ["Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock"]

activities = {}
drops = []


def activity(key, label, group, url):
    activities.setdefault(key, {"label": label, "group": group, "url": url})


def add(**d):
    d.pop("key", None)  # derived: activity + "|" + name
    drops.append({k: v for k, v in d.items() if v is not None})


# ---------------------------------------------------------------- shared readers
def item_name(n):
    """The wiki's drop name as Hypixel prints it: "Enchanted Book &Smite VI&" -> "Enchanted Book (Smite VI)",
    "$e$ Enderman Pet" -> "Enderman Pet" (a drop line names no rarity, so a pet's rarities are one row)."""
    n = re.sub(r"\{\{[^}]*\}\}|<[^>]*>|\[\[|\]\]", "", n).strip()
    n = re.sub(r"^\$\w+\$ ", "", n)
    m = re.match(r"^Enchanted Book &(.+?)(?: (\d+))?&$", n)
    if m:
        return f"Enchanted Book ({m.group(1)}{' ' + ROMAN[int(m.group(2))] if m.group(2) else ''})"
    return n


def parse_chance(s):
    s = re.sub(r"\[\[.*", "", s or "").strip()
    out = []
    for part in s.split(","):
        part = part.strip()
        m = re.match(r"^1\s*/\s*([\d.]+)\s*([kKmM]?)$", part)
        if m:
            n = float(m.group(1)) * {"k": 1e3, "K": 1e3, "m": 1e6, "M": 1e6}.get(m.group(2), 1)
            out.append(1.0 / n)
            continue
        m = re.match(r"^([\d.]+)\s*%?$", part)
        if m:
            out.append(float(m.group(1)) / 100.0)
            continue
        return None
    return out or None


PIECES = ("Helmet", "Chestplate", "Leggings", "Boots")


def armor_sets(rows):
    """A mob's four armor pieces of one set at one chance are ONE roll for a random piece: "<set> Armor Piece" at that
    chance. Checked on killer560's drop lines of 11-28..12-02, a 2.5% weapon against all four 2.5% pieces together: Zombie
    Soldier 96/103, Zombie Knight 68/67, Super Tank Zombie 65/61, Zombie Commander 44/49 (four rolls would give 4x more)."""
    by = {r[0]: r for r in rows}
    for r in rows:
        if r[0].endswith(" Helmet"):
            base = r[0][:-7]
            full = [by.get(f"{base} {p}") for p in PIECES]
            if all(full) and len({x[1] for x in full}) == 1:
                for x in full:
                    del by[x[0]]
                by[f"{base} Armor Piece"] = (f"{base} Armor Piece",) + r[1:]
    return list(by.values())


def drop_tables(src, sets=False):
    """Every Mob Drops Table of a page: (level, variant, [(name, chance, chance text, slayer level needed)])."""
    tables = []
    for t in re.findall(r"\{\{Mob Drops Table(.*?)\n\}\}", src, re.S):
        if re.search(r"\|\s*loot_share\s*=\s*true", t):
            continue
        lvl = re.search(r"^\|\s*level\s*=\s*([\d,]+)", t, re.M)
        var = re.search(r"^\|\s*variant\s*=\s*([^\n]*)", t, re.M)
        seen = {}
        for row in re.findall(r"\{\{Mob Drops Row(.*?)\n\s*\}\}", t, re.S):
            f = dict((k, v.strip()) for k, v in re.findall(r"\|\s*(\w+)\s*=\s*([^\n]*)", row))
            name = item_name(f.get("drop", ""))
            ch = parse_chance(f.get("chance"))
            if not name or ch is None or (sum(ch) >= 1 and len(ch) == 1):
                continue  # guaranteed, never a luck item
            req = re.search(r"Slayer (\d+)", f.get("requirement", ""))
            old = seen.get(name)  # several rolls of one item, or a pet's rarities, are added
            seen[name] = (name, sum(ch) + (old[1] if old else 0), (old[2] + ", " if old else "") + f["chance"],
                          int(req.group(1)) if req else None)
        if "{{Mob Drops Row" in t:  # also one with only guaranteed drops: its level stays its own activity
            rows = list(seen.values())
            tables.append((lvl.group(1).replace(",", "") if lvl else "", var.group(1).strip() if var else "",
                           armor_sets(rows) if sets else rows))
    return tables


def add_kill(key, name, c, text, **more):
    """One kill's drop. Magic Find page (0.27.3): the drop message shows for a base chance of 5% or lower. A row above that
    is listed but not tracked: its drops arrive without a line and could not be counted."""
    if c >= 1:
        return
    text = re.sub(r"\[\[[^]]*#Quality System\|\*\]\]", " with enough Quality", text)
    told = c <= 0.05 + 1e-12
    add(name=name, activity=key, chance=round(c, 12) if told else None,
        chanceText=None if told else f"{text} (no drop message; not counted)", mf=True, **more)


mobs = json.load(open(os.path.join(WIKI, "mobs.json"), encoding="utf-8"))

# ---------------------------------------------------------------- slayers
# Since 2026/Nov 17 slayer drops are flat chances (Slayer page, History), in the same Mob Drops Table the mobs use.
for boss, title in sorted(BOSS.items()):
    for _, variant, rows in drop_tables(mobs[title]):
        tier = re.match(r"^Tier ([IVX]+)$", variant)
        if not tier:
            continue  # "Tier V (Alpha)": not on the main server
        n = ROMAN_N[tier.group(1)]
        key = f"slayer:{boss}:{n}"
        activity(key, f"{title} {ROMAN[n]}", "Slayers", BASE + title.replace(" ", "_"))
        for name, c, text, req in rows:
            add_kill(key, name, c, text, req=req, cat="dye" if name.endswith(" Dye") else "slayer")

# ---------------------------------------------------------------- dungeon reward chests
def chance_of(s):
    m = re.search(r"\{\{Chance\|([\d.]+)%", s or "")
    return float(m.group(1)) / 100 if m else None


quality = {}  # chest activity -> [quality with no bonuses, quality at S+ Max Bonuses] (Dungeon Reward Chest, Quality Formula)
for mm in (False, True):
    for n in range(1, 8):
        fname = f"loot_{'M' if mm else 'F'}_{ROMAN[n]}.wiki"
        page = f"The_Catacombs_-_Floor_{ROMAN[n]}/{'Master_Mode_Loot' if mm else 'Loot'}"
        src = open(os.path.join(WIKI, fname), encoding="utf-8").read()
        floor = ("M" if mm else "F") + str(n)
        q = None  # (No Bonuses quality, S+ Max Bonuses quality) of the table section being read
        for m in re.finditer(r"No Bonuses, \{\{Aqua\|(\d+)\}\} Quality\).*?Max Bonuses\]\], \{\{Aqua\|(\d+)\}\} Quality\)"
                             r"|\{\{Catacombs Chest Loot Table Entry(.*?)\n\}\}", src, re.S):
            if m.group(3) is None:
                q = [int(m.group(1)), int(m.group(2))]
                continue
            e = m.group(3)
            f = dict(re.findall(r"\|[ \t]*(\w+)[ \t]*=[ \t]*([^\n]*)", e))
            entry = f["entry"].strip()
            if "Essence" in entry:
                continue
            chest = f["chest"].strip()
            key = f"chest:{floor}:{chest}"
            activity(key, f"{floor} {chest} Chest", "Dungeon Chests", BASE + page)
            if q:
                quality[key] = q
            cn = chance_of(f.get("average_chance_no_bonuses"))
            cx = chance_of(f.get("average_chance_max_bonuses"))
            if cn is None and cx is None:
                continue
            name = item_name(entry)
            name = "Auto Recombobulator" if name == "Auto Recombobulator 3000" else name  # as the chest shows it
            same = next((d for d in drops if d["activity"] == key and d["name"] == name), None)
            if same:  # a pet's other rarity
                same["chance"] = round(same["chance"] + (cn or 0), 12)
                same["chanceMax"] = round(same["chanceMax"] + (cx or 0), 12)
                continue
            add(name=name, activity=key, chance=cn, chanceMax=cx, cat="dye" if name.endswith(" Dye") else "dungeon")

# ---------------------------------------------------------------- mobs and sea creatures (every Mob Drops Table page)
# fetch_mobs.py saved every page that uses Template:Mob Drops Table. One activity per page ("mob:<title>"), or per level
# when a page has several tables with different levels. Loot Sharing tables are left out (a kill is counted for the
# killer). Garden pests are farming (post-2.0, killer560) and are left out.
for title in sorted(mobs):
    src = mobs[title]
    if title in BOSS.values() or "Pest#Rare" in src or "[[Pest]]" in src[:3000] or "[[Pests]]" in src[:3000]:
        continue
    kind = ("Sea Creatures" if "{{Infobox/Sea creature" in src else
            "Dungeon Mobs" if "{{Infobox/Dungeon enemy" in src or "(Catacombs)" in title else "Mobs")
    tables = drop_tables(src, kind == "Dungeon Mobs")
    if not tables:
        continue
    multi = len(tables) > 1 and len({lv for lv, _, _ in tables}) == len(tables)
    base = re.sub(r"\s*\(.*\)$", "", title)
    for lv, _, rows in (tables if multi else tables[:1]):
        key = f"mob:{title}" + (f":L{lv}" if multi and lv else "")
        activity(key, title + (f" (Lv{lv})" if multi and lv else ""), kind, BASE + title.replace(" ", "_"))
        for name, c, text, _ in rows:
            add_kill(key, name, c, text, cat="dye" if name.endswith(" Dye") else "mob", mob=base,
                     level=int(lv) if lv else None)

# ---------------------------------------------------------------- End bosses whose loot needs Quality
# Books: the December 8th, 2026 patch notes. A kill's Quality is not read, so a book shows its odds and gives no expectation.
# The dye needs no Quality (Dyes page, its odds doubled by SkyBlock 0.28).
for boss, level, page, book, need, dye in (
        ("Superior Dragon", 367, "Ender_Dragon", "Power VII", 450, 0.00008),
        ("End Stone Protector", 310, "End_Stone_Protector", "Protection VII", 240, 0.00002)):
    key = f"mob:{boss}"
    activity(key, boss, "Mobs", BASE + page)
    add(name=f"Enchanted Book ({book})", activity=key, chanceText=f"1% per kill with {need} Quality or more", mf=True, cat="mob",
        mob=boss, level=level)
    add(name="Pearlescent Dye", activity=key, chance=dye, mf=True, cat="dye", mob=boss, level=level)

# ---------------------------------------------------------------- Kuudra paid chests (Kuudra/Loot)
# One activity per tier: one opened Paid Chest. Its two slots roll separately, so an item's chance per chest is the
# sum of its First Slot and Second Slot chances (the "Base Chance" column; Wings of Destiny is not modeled).
kl = open(os.path.join(WIKI, "Kuudra_Loot.wiki"), encoding="utf-8").read()
for block in re.split(r"\n\|-\|", "\n" + kl)[1:]:
    tier = block.split("=", 1)[0].strip()
    key = f"kuudra:{tier}"
    activity(key, f"Kuudra {tier} Paid Chest", "Kuudra", BASE + "Kuudra/Loot")
    per = {}
    for tbl in re.findall(r"\|\+\s*Paid Chest \(Slot 1 and 2\)(.*?)\n\|\}", block, re.S):
        for cell in re.split(r"\n\|-", tbl):
            it = re.search(r"\{\{Item\|([^|}]+)([^}]*)\}\}", cell)
            ch = re.search(r"\{\{Chance\|([\d.]+)%", cell)
            if not it or not ch:
                continue
            name = it.group(1).strip()
            en = re.search(r"enchant=([^|}]+)", it.group(2))
            if en:
                name = f"Enchanted Book ({en.group(1).strip()})"
            per[name] = per.get(name, 0.0) + float(ch.group(1)) / 100
    dye = re.search(r"\{\{Item\|Tentacle Dye\}\} has a \{\{Chance\|([\d.]+)%", block)
    if dye:
        per["Tentacle Dye"] = float(dye.group(1)) / 100
    for name, c in per.items():
        if c >= 1 or name in ("Kuudra Teeth", "Crimson Essence"):
            continue  # also in the guaranteed part of a paid chest: a claim always holds some
        add(key=f"{key}|{name}", name=name, activity=key, chance=round(c, 10),
            cat="dye" if name.endswith(" Dye") else "kuudra")

# ---------------------------------------------------------------- Crystal Nucleus loot bundles (Crystal_Nucleus)
# One activity: one Crystal Loot Bundle, at the wiki's first "Chance Per Bundle" column (no Mole Pet / Bigger Box).
# Gemstones that come in bulk (Rough/Flawed/Fine, and the guaranteed Fine set) and stack items with several amounts are
# left out: the loot message shows a total per item, so their count per bundle could never be compared.
cn = open(os.path.join(WIKI, "Crystal_Nucleus.wiki"), encoding="utf-8").read().split("== RNG Meter ==")[0]
activity("nucleus", "Crystal Nucleus Loot Bundle", "Mining", BASE + "Crystal_Nucleus")
rolls = re.search(r"Chance Per Bundle \(\{\{yellow\|([\d.]+)\}\} rolls\)", cn).group(1)  # no Mole Pet / Bigger Box
nuc = {}
for m in re.finditer(r"\n\|\{\{[Ii]tem\|([^|}]+)\|(\d+)\}\}\n[^\n]*\n[^\n]*\n[^\n]*\{\{Chance\|([\d.]+)%", cn):
    nuc.setdefault(m.group(1).strip(), []).append(float(m.group(3)) / 100)
for name, cs in nuc.items():
    if len(cs) > 1 or name.startswith(("Flawed ", "Fine ", "Rough ")) or name == "Enchanted Book" or sum(cs) >= 0.05:
        continue
    add(key=f"nucleus|{name}", name=name, activity="nucleus", chance=round(sum(cs), 10), cat="mining")
jd = re.search(r"\{\{Chance\|([\d.]+)%\|1\|[\d,]+\|rolls\}\} chance for each roll to be replaced with a \{\{Item\|Jade Dye\}\}", cn)
if jd:
    add(key="nucleus|Jade Dye", name="Jade Dye", activity="nucleus", chance=round(float(jd.group(1)) / 100 * float(rolls), 12),
        cat="dye")

# ---------------------------------------------------------------- Experiments (Superpairs ultra-rare rewards)
# Experiments: "Base chance from Metaphysical Experiments is 1%" for an Ultra-Rare Book or Endcap Upgrade, 34 of them since
# 0.27.3 (Template:Ultra-Rare Chance), so 1/3,400 each. Supreme and Transcendent give them at a chance the wiki gives no number for: attempts are
# counted, the rewards are recorded, with no expectation.
ultra = json.load(open(os.path.join(WIKI, "ultrarare.json"), encoding="utf-8"))
books = []
for title, src in sorted(ultra.items()):
    if title in ("Experiments", "Looting (Legacy)"):
        continue
    if title in ("End Stone Idol", "Ensnared Snail", "Nature Spirit", "Severed Hand"):
        books.append(title)  # an Endcap Upgrade, not a book
        continue
    lines = src.split("\n")
    for i, line in enumerate(lines):
        if "Ultra-Rare Chance" not in line:
            continue
        tier = None
        for j in range(i, max(-1, i - 25), -1):
            m = re.search(r"\{\{Ench\|" + re.escape(title) + r" ([IVX]+)\}\}", lines[j])
            if m:
                tier = m.group(1)
                break
        if tier is None:
            ms = re.findall(r"\{\{Ench\|" + re.escape(title) + r" ([IVX]+)\}\}", src)
            tier = max(ms, key=lambda r: ROMAN_N.get(r, 0)) if ms else None
        books.append(f"{title} {tier}" if tier else title)
        break
n_ultra = 34
for stake in ("Supreme", "Transcendent", "Metaphysical"):
    key = f"experiment:{stake}"
    activity(key, f"Superpairs ({stake})", "Experiments", BASE + "Experiments")
    for b in books:
        name = b if b in ultra else f"Enchanted Book ({b})"
        if stake == "Metaphysical":
            add(key=f"{key}|{name}", name=name, activity=key, chance=round(0.01 / n_ultra, 12), cat="experiment")
        else:
            add(key=f"{key}|{name}", name=name, activity=key, chanceText="ultra-rare; the wiki gives no chance below Metaphysical",
                cat="experiment")

# ---------------------------------------------------------------- dyes with other sources (Dyes page)
# Only rows whose attempt the mod can count today are tied to an activity; the rest are listed by name so a drop is
# still recorded (observed count, no expectation) until its attempts are tracked.
dsrc = open(os.path.join(WIKI, "Dyes.wiki"), encoding="utf-8").read().split("=== Animated Dyes")[0]
listed = {d["name"] for d in drops}
for row in dsrc.split("\n|-"):
    m = re.search(r"\{\{Item\|([^}|]+ Dye)\}\}", row)
    if not m or m.group(1) in listed:
        continue
    body = row.split('text-align:left;" |', 1)[-1]
    if "chance" not in body:
        continue  # bought, raffle or event: not a drop
    body = re.sub(r"\{\{overline\|(\d+)\}\}", r"\1", body)
    first = re.search(r"\{\{chance\|[^|}]*\|1\|([\d.,]+[kKM]?)\}\}\s*(.*?)(?:\n|\*|$)", body)
    text = first.group(2) if first else ""
    text = re.sub(r"<ref.*?(?:</ref>|/>)", "", text)
    text = re.sub(r"\[\[File:[^]]*\]\]", "", text)
    for _ in range(3):
        text = re.sub(r"\{\{Lv\|([^}]*)\}\}", lambda mm: "Lv " + re.sub(r"[^\d]+", "-", mm.group(1)), text)
        text = re.sub(r"\{\{[A-Za-z ]+\|([^{}|]*)\}\}", r"\1", text)
        text = re.sub(r"\{\{(Common|Uncommon|Rare|Epic|Legendary|Mythic)\}\}", r"\1", text)
    text = re.sub(r"\[\[(?:[^]|]*\|)?([^]]*)\]\]", r"\1", text)
    text = re.sub(r"\s+", " ", text).strip()
    add(key=f"untracked|{m.group(1)}", name=m.group(1), activity="untracked", chanceText="1/" + first.group(1) + " " + text if first else None,
        cat="dye")

activity("untracked", "Attempts not counted yet", "Other", BASE + "Dyes")
out = {
    "version": 3,
    "built": str(date.today()),
    "source": f"hypixelskyblock.minecraft.wiki raw wikitext, fetched {date.today()}",
    "notes": [
        "chest:<floor>:<chest> chance = the wiki's 'Average Chance (No Bonuses)' per opened chest; chanceMax = 'Average Chance (S+ Max Bonuses)'. Pages: The_Catacombs_-_Floor_<N>/Loot and /Master_Mode_Loot.",
        "slayer:<boss>:<tier> and mob:<page> chance = the page's Mob Drops Table: a flat chance per kill, every drop unlocked, no Magic Find (slayers are flat since 2026/Nov 17, Slayer page). Loot Sharing tables left out; several rolls of one item and a pet's rarities added. Magic Find multiplies every one by 1 + MF/100 (Magic Find page, 0.27.3).",
        "A mob or slayer row is tracked when its chance is 5% or lower: Hypixel prints a drop line only for those (Magic Find page, 0.27.3).",
        "<set> Armor Piece (dungeon mobs): the four pieces of a set are one roll for a random piece at the page's chance (checked on real drop lines, tools/rng-table/build_table.py).",
        "Drop key = activity + \"|\" + name. untracked: a dye whose attempts the mod does not count yet; drops are still recorded.",
        "kuudra:<tier> chance = Kuudra/Loot's Base Chance, First Slot plus Second Slot, per opened Paid Chest.",
        "nucleus chance = Crystal_Nucleus 'Chance Per Bundle' without Mole Pet or Bigger Box; bulk gemstones and multi-amount stacks left out.",
        "experiment:Metaphysical chance = 1% for an Ultra-Rare Book / 34 ultra-rare rewards (Experiments, Template:Ultra-Rare Chance).",
    ],
    "quality": quality,
    "activities": activities,
    "drops": drops,
}
os.makedirs(os.path.dirname(os.path.abspath(sys.argv[1])), exist_ok=True)
json.dump(out, open(sys.argv[1], "w", encoding="utf-8", newline="\n"), ensure_ascii=False, separators=(",", ":"))
from collections import Counter
print(len(activities), "activities;", Counter(d["cat"] for d in drops), "drops")
