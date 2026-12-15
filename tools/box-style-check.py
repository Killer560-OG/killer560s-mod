"""Lists every world box/outline draw call site and fails on any not mapped to a box style setting or an exemption.

Usage: python -I tools/box-style-check.py [--list]   (exit 1 on an unmapped site or a stale map entry)
Map: tools/box-style-map.txt, one line per file: `<path under hub/> style <token>` (the token, the getter or key that
picks the style, must appear in that file) , `<path> via <styled path>` (a draw helper that file calls; `via <path> <token>` when that file draws nothing itself) or `<path> exempt <reason>`.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src/main/java/com/killer560/hub"
MAP = ROOT / "tools/box-style-map.txt"
# The drawing primitives. util/ helpers that implement them are not call sites.
PRIM = re.compile(
    r"renderFilledBox|renderOutlineBox|renderFrontOutlineBox|filledBoxVertices|frontOutlineVertices|renderFilledBoxes|"
    r"renderOutlineBoxes|renderFilledFace|BlockOutline\.(?:lines|fill|renderLines|renderFill)\(|"
    r"BoxVerts\.(?:lineBox|filledBox)\(|\.drawFilled\(|\.drawOutlines\(|ShapeRenderer|EspTypes\.(?:fill|lines)\(|"
    r"StyledBoxes\.\w+\(|inCameraSpace\(|addVertex\(")
IMPL = {"util/WorldRenderUtils.java", "util/BoxBatch.java", "util/BoxVerts.java", "util/BlockOutline.java",
        "util/StyledBoxes.java", "util/EspTypes.java", "util/StreamSafeOverlay.java"}


def sites():
    out = {}
    for f in sorted(SRC.rglob("*.java")):
        rel = f.relative_to(SRC).as_posix()
        if rel in IMPL:
            continue
        for i, line in enumerate(f.read_text(encoding="utf-8").splitlines(), 1):
            s = line.strip()
            if s.startswith("//") or s.startswith("*") or "import " in s[:7]:
                continue
            if PRIM.search(line):
                out.setdefault(rel, []).append((i, s[:140]))
    return out


def load_map():
    m = {}
    for raw in MAP.read_text(encoding="utf-8").splitlines():
        if not raw.strip() or raw.startswith("#"):
            continue
        path, kind, rest = (raw.split(None, 2) + ["", ""])[:3]
        m[path] = (kind, rest.strip())
    return m


def main():
    found = sites()
    m = load_map()
    bad = []
    for rel, lines in found.items():
        entry = m.get(rel)
        if entry is None:
            bad.append(f"UNMAPPED {rel}: {len(lines)} site(s), first line {lines[0][0]}")
            continue
        kind, rest = entry
        if kind == "style":
            text = (SRC / rel).read_text(encoding="utf-8")
            if not rest or rest not in text:
                bad.append(f"STYLE TOKEN MISSING {rel}: '{rest}'")
        elif kind == "via":
            # via <caller> [token]: the caller is mapped style, or its own text holds the style token given here
            target, _, tok = rest.partition(" ")
            ttext = (SRC / target).read_text(encoding="utf-8") if (SRC / target).exists() else ""
            if m.get(target, ("",))[0] != "style" and not (tok and tok in ttext):
                bad.append(f"VIA TARGET NOT STYLED {rel}: '{rest}'")
            elif rel.rsplit("/", 1)[-1][:-5] not in ttext:
                bad.append(f"VIA TARGET DOES NOT CALL {rel}: '{rest}'")
        elif kind != "exempt" or not rest:
            bad.append(f"BAD ENTRY {rel}: {kind} {rest}")
    for rel in m:
        if rel not in found:
            bad.append(f"STALE MAP ENTRY {rel} (no draw site)")
    keys = re.findall(r"public static final Key (\w+) = key\(", (SRC / "util/BoxStyles.java").read_text(encoding="utf-8"))
    alltext = {f.relative_to(SRC).as_posix(): f.read_text(encoding="utf-8") for f in SRC.rglob("*.java")}
    for k in keys:
        users = [r for r, t in alltext.items() if r != "util/BoxStyles.java" and re.search(r"BoxStyles\." + k + r"\b", t)]
        if not any(r.startswith("gui/") or r.startswith("util/testing") or "TestHook" in r for r in users):
            bad.append(f"KEY WITHOUT A MENU ROW BoxStyles.{k}")
        if not any(not r.startswith("gui/") for r in users):
            bad.append(f"KEY NEVER DRAWN BoxStyles.{k}")
    n = sum(len(v) for v in found.values())
    styled = sum(1 for r in found if m.get(r, ("",))[0] in ("style", "via"))
    exempt = sum(1 for r in found if m.get(r, ("",))[0] == "exempt")
    if "--list" in sys.argv:
        for rel, lines in found.items():
            k = m.get(rel, ("UNMAPPED", ""))
            print(f"{rel} [{k[0]} {k[1]}]")
            for i, s in lines:
                print(f"    {i}: {s}")
    print(f"box-style-check: {n} draw calls in {len(found)} files; {styled} styled, {exempt} exempt, {len(bad)} problems")
    for b in bad:
        print("  " + b)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
