"""Fails on a world or HUD draw that skips Stream Safe without saying why.

Usage: python -I tools/stream-safe-check.py   (exit 1)
A file that draws in the world, or a HUD file with cheat-build code that draws with graphics.* itself, must be listed in tools/stream-safe-map.txt: `<path under hub/> safe <file>` (that file,
often the same one, holds the StreamSafeOverlay key or call that covers the draw) or `<path> legit <reason>`.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src/main/java/com/killer560/hub"
MAP = ROOT / "tools/stream-safe-map.txt"
DRAW = re.compile(
    r"WorldRenderUtils\.render|StyledBoxes\.\w+\(|BlockOutline\.render|\.drawFilled\(|\.drawOutlines\(|inCameraSpace\(|"
    r"McRender\.drawText|McRender\.submitNameTag|SolverEspRender\.render|submitCustomGeometry")
HUD_DRAW = re.compile(r"graphics\.(text|fill|outline|centeredText)\(")
HUD_FILE = re.compile(r"HudElement|BasicHud")
SKIP = {"util/WorldRenderUtils.java", "util/BoxBatch.java", "util/BlockOutline.java", "util/StyledBoxes.java",
        "util/StreamSafeOverlay.java"}
OFF = ("mining/", "miningqol/", "powdermining/", "mineshaft/", "foraging/")  # Remove for 2.0


def main():
    found = set()
    for f in SRC.rglob("*.java"):
        rel = f.relative_to(SRC).as_posix()
        if rel in SKIP or rel.startswith(OFF):
            continue
        text = f.read_text(encoding="utf-8")
        draw = DRAW
        if not rel.startswith("gui/") and "CHEAT_FEATURES_ENABLED" in text and HUD_FILE.search(text):
            draw = re.compile(DRAW.pattern + "|" + HUD_DRAW.pattern)
        for line in text.splitlines():
            if not line.lstrip().startswith(("*", "//", "/*", "import ")) and draw.search(line):
                found.add(rel)
                break
    entries = {}
    for raw in MAP.read_text(encoding="utf-8").splitlines():
        if raw.strip() and not raw.startswith("#"):
            path, kind, rest = raw.split(None, 2)
            entries[path] = (kind, rest.strip())
    bad = [f"UNMAPPED {r}: a new draw; cover it with a StreamSafeOverlay key (cheat) or list it as legit"
           for r in sorted(found - set(entries))]
    bad += [f"STALE {r} (no draw site)" for r in sorted(set(entries) - found)]
    for path, (kind, rest) in entries.items():
        if kind == "safe":
            target = SRC / rest
            if not target.exists() or "StreamSafeOverlay" not in target.read_text(encoding="utf-8"):
                bad.append(f"NOT COVERED {path}: {rest} has no StreamSafeOverlay use")
        elif kind != "legit":
            bad.append(f"BAD ENTRY {path} {kind}")
    print(f"stream-safe-check: {len(found)} drawing files, {len(bad)} problems")
    for b in bad:
        print("  " + b)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
