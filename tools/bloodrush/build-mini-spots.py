"""Builds assets/killer560smod/bloodrush/br-minispots.json (Dungeon Map Mini Boss): room name -> room-relative [x,y,z] of
where its miniboss stood when first seen, from the shared sim-mob-looks.json recordings (room, x, y, z, miniboss only; no
names of players or accounts). A room is kept when it is big (not 1x1 by its capture size) and its only starred mobs are the
miniboss: listed in br-data.json "mini", or at most MAX_OTHERS other starred boxes in br-data "b".
Usage: python -I tools/bloodrush/build-mini-spots.py [path to sim-mob-looks.json]"""
import json, os, re, sys

MAX_OTHERS = 4
# the real player-model minibosses (MobEspFeature.MINIBOSS_NAMES); the recordings also flag Crypt Souleater, Dreadlord and Zombie Commander
# as minibosses, which are ordinary starred mobs
MINIS = {'Shadow Assassin', 'Lost Adventurer', 'Frozen Adventurer', 'Diamond Guy', 'King Midas'}
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'src', 'main', 'resources', 'assets', 'killer560smod')
looks = sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser('~/.killer560smod/shared/sim-mob-looks.json')
br = json.load(open(os.path.join(root, 'bloodrush', 'br-data.json'), encoding='utf-8'))
mobs = json.load(open(looks, encoding='utf-8'))['mobs']


def big(room):
    p = os.path.join(root, 'rooms', room.replace(' ', '_') + '.json')
    if not os.path.exists(p):
        return False
    j = json.load(open(p, encoding='utf-8'))
    return max(j['sizeX'], j['sizeZ']) > 33


# minis Auto Clear and Mob ESP leave alone get no spot: the mod's own room list, and Stairs' upper one (y 80 and up)
with open(os.path.join(root, '..', '..', '..', 'java', 'com', 'killer560', 'hub', 'mobesp', 'MobEspFeature.java'), encoding='utf-8') as f:
    IGNORED = set(re.findall(r'"([^"]+)"', re.search(r'MINIBOSS_IGNORED_ROOMS = Set\.of\((.*?)\);', f.read(), re.S).group(1)))


def ignored(room, y):
    return room in IGNORED or room == 'Stairs' and y >= 80


out = {}
for m in mobs:
    r = m['room']
    if not m.get('miniboss') or m['name'] not in MINIS or not big(r) or ignored(r, m['y']):
        continue
    if r in br['mini'] or len(br['b'].get(r, [])) <= MAX_OTHERS:
        out.setdefault(r, []).append([m['x'], m['y'], m['z']])
# spots the recordings may miss: Stairs' lower miniboss (the recording and br-data's starred box agree), Melon's (build-fallback-boxes.py)
for r, s in {"Stairs": [[12, 69, 47]], "Melon": [[48, 69, 47]]}.items():
    out.setdefault(r, []).extend(x for x in s if x not in out.get(r, []))
out = {k: sorted(v) for k, v in sorted(out.items())}
path = os.path.join(root, 'bloodrush', 'br-minispots.json')
with open(path, 'w', encoding='utf-8', newline='\n') as f:
    json.dump(out, f, separators=(',', ':'))
print(len(out), 'rooms ->', path)
