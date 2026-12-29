"""Marks What's New lines about Remove-for-2.0 features ({"text", "removed20": true}); WhatsNewData hides them while
util/RemoveFor20.ACTIVE is false, and heads each day with a phrase of its shown lines. Run by whatsnew-add.py on every
ship, or by hand: python tools/whatsnew_removed20.py
Keep NAMES in step with the CLAUDE.md "Remove for 2.0" list and docs/REMOVED-FOR-2.0.md.
"""
import json, pathlib, re

F = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/killer560smod/whatsnew.json"
DOC = pathlib.Path(__file__).resolve().parent.parent / "docs/REMOVED-FOR-2.0.md"
NOT_FOR_PLAYERS = re.compile(r"testkit\b|test-only|test fix only|internal test|none \(", re.I)

EXTRA = ["Mining", "Foraging", "Farming", "Garden", "Crystal Hollows", "Dwarven Mines", "Glacite", "Mineshaft",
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


def tidy(data):
    """One update per date, newest first, without lines about our tests or a ready line's stray " |". Over the whole file, as
    a merge that takes the other side's copy brings old ones back."""
    days = {}
    for up in data:
        for sec in up["sections"]:
            for item in sec["items"]:
                line = text(item).strip(" |")
                if NOT_FOR_PLAYERS.match(line):
                    continue
                day = days.setdefault(up["date"], {**up, "sections": []})
                into = next((s for s in day["sections"] if s["title"] == sec["title"]), None)
                if into is None:
                    into = {**sec, "items": []}
                    day["sections"].append(into)
                if line not in map(text, into["items"]):
                    into["items"].append({**item, "text": line} if isinstance(item, dict) else line)
    data[:] = sorted(days.values(), key=lambda up: up["date"], reverse=True)


def bare(line):
    """The line without its brackets, a cut-off one included."""
    return re.sub(r" ?\([^()]*\)?", "", line).strip()


def heading(lines):
    """The start of the first line that has one of 5 words to 80 characters ending at a whole phrase; "" when none has."""
    for line in lines:
        line, best = bare(line).rstrip("."), ""
        for m in re.finditer(r"(?<=\w{4})\.(?= )|[;:](?= )|, (?=(?:and|so|but|which|with|instead|even|not) )|$", line):
            start = line[:m.start()]
            in_list = m[0] == ", " and "," in start   # "a, b, and c" does not end after b
            if len(start) <= 80 and len(start.split()) >= 5 and start.count('"') % 2 == 0 and not in_list:
                best = start
        if best:
            return best
    return ""


def tag(data):
    """Tidies the file, marks matching lines in place and picks the summaries again that are the start of a line, so a line
    added or hidden later counts (one written by hand stays); returns how many were newly marked."""
    tidy(data)
    rx, n = matcher(), 0
    for up in data:
        for sec in up["sections"]:
            for i, item in enumerate(sec["items"]):
                if rx.search(text(item)) and not (isinstance(item, dict) and item.get("removed20")):
                    sec["items"][i] = dict(item, removed20=True) if isinstance(item, dict) else {"text": item, "removed20": True}
                    n += 1
        items = [i for s in up["sections"] for i in s["items"]]
        if any(bare(text(i)).startswith(bare(up["summary"])) for i in items):
            up["summary"] = heading([i for i in items if isinstance(i, str)])   # an object is hidden in some builds
    return n


if __name__ == "__main__":
    data = json.loads(F.read_text(encoding="utf-8"))
    n = tag(data)
    F.write_text(json.dumps(data, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print(f"{n} line(s) newly marked removed20")
