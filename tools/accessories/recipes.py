"""Writes assets/killer560smod/accessories/recipes.json: how every accessory is crafted, forged or bought for coins.

python -X utf8 -I recipes.py <Hypixel items.json> <item recipe folder> <output file>

{"ID": [["Craft" | "Forge" | "Shop", {"INPUT": count}, makes, "what it needs" or ""]]}. Rows paid in anything that has no
coin price (bits, copper, medals, motes, ...) are left out. Run it again after a SkyBlock update that adds accessories.
"""
import json
import os
import sys

items_file, folder, out_file = sys.argv[1:4]
ids = {i["id"] for i in json.load(open(items_file, encoding="utf8"))["items"] if i.get("category") == "ACCESSORY"}
out = {}


def add(target, kind, parts, makes, needs):
    if target not in ids:
        return
    inputs = {}
    for part in parts:
        if isinstance(part, str) and part:
            name, _, n = part.partition(":")
            name = name.replace("-", ":")
            inputs[name] = inputs.get(name, 0) + int(float(n or 1))
    if not inputs or any(k.startswith("SKYBLOCK_") and k != "SKYBLOCK_COIN" for k in inputs):
        return
    row = [kind, inputs, int(float(makes or 1)), needs]
    rows = out.setdefault(target, [])
    if row not in rows:
        rows.append(row)


GRID = [a + b for a in "ABC" for b in "123"]
for name in sorted(os.listdir(folder)):
    j = json.load(open(os.path.join(folder, name), encoding="utf8"))
    needs = (j.get("crafttext") or "").replace("Requires: ", "").strip()
    own = j["internalname"]
    if isinstance(j.get("recipe"), dict):
        add(own, "Craft", [j["recipe"].get(c) for c in GRID], j["recipe"].get("count", 1), needs)
    for r in j.get("recipes", []):
        made = r.get("overrideOutputId") or own
        if r.get("type") == "crafting":
            add(made, "Craft", [r.get(c) for c in GRID], r.get("count", 1), needs)
        elif r.get("type") == "forge":
            add(made, "Forge", r["inputs"], r.get("count", 1), needs)
        elif r.get("type") == "npc_shop":
            add(str(r["result"]).split(":")[0], "Shop", r["cost"], 1, "")

os.makedirs(os.path.dirname(out_file), exist_ok=True)
with open(out_file, "w", encoding="utf8", newline="\n") as f:
    f.write(json.dumps(dict(sorted(out.items())), separators=(",", ":"), ensure_ascii=False))
print(len(out), "accessories,", os.path.getsize(out_file), "bytes")
