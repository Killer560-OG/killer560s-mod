"""Marks What's New lines about Remove-for-2.0 features ({"text", "removed20": true}); WhatsNewData hides them while
util/RemoveFor20.ACTIVE is false. Run by whatsnew-add.py on every ship, or by hand: python tools/whatsnew_removed20.py
Keep NAMES in step with the CLAUDE.md "Remove for 2.0" list and docs/REMOVED-FOR-2.0.md.
"""
import json, pathlib, re

F = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/killer560smod/whatsnew.json"
DOC = pathlib.Path(__file__).resolve().parent.parent / "docs/REMOVED-FOR-2.0.md"

EXTRA = ["Auto Debuff", "Mining", "Foraging", "Farming", "Garden", "Crystal Hollows", "Dwarven Mines", "Glacite", "Mineshaft",
         "Look Command", "/look", "Drill Fuel", "Powder mining", "Structure Scanner", "Corpse Locator",
         "Swap To Drill On Pigeon", "Anti Macro Check",
         "Waypoint Routes"]


def names():
    out = set(EXTRA)
    for line in DOC.read_text(encoding="utf-8").splitlines():
        m = re.match(r"\*\*(Foraging|Mining|Farming[^*]*)\*\* - (.*)", line)
        if m:
            out.update(n.split(" (")[0].strip() for n in m.group(2).split(", "))
    return sorted(out, key=len, reverse=True)


def matcher():
    """A line is about a removed feature when it starts with its name (or "New <name>"): a line about another feature
    that only mentions one (Door Keys' Powder Ghast note) stays."""
    return re.compile(r"^(?:New )?(" + "|".join(re.escape(n) for n in names()) + r")(?![a-z])")


def text(item):
    return item["text"] if isinstance(item, dict) else item


def tag(data):
    """Marks matching lines in place; returns how many were newly marked."""
    rx, n = matcher(), 0
    for up in data:
        for sec in up["sections"]:
            for i, item in enumerate(sec["items"]):
                if rx.search(text(item)) and not (isinstance(item, dict) and item.get("removed20")):
                    sec["items"][i] = dict(item, removed20=True) if isinstance(item, dict) else {"text": item, "removed20": True}
                    n += 1
        if rx.search(up["summary"]):
            shown = [text(i) for s in up["sections"] for i in s["items"] if not (isinstance(i, dict) and i.get("removed20"))]
            if shown:
                up["summary"] = shown[0][:60]
    return n


if __name__ == "__main__":
    data = json.loads(F.read_text(encoding="utf-8"))
    n = tag(data)
    F.write_text(json.dumps(data, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"{n} line(s) newly marked removed20")
