"""Append a ship's changelog lines to src/main/resources/assets/killer560smod/whatsnew.json under a date (default today).

python tools/whatsnew-add.py "line one" "line two" [--date YYYY-MM-DD] [--summary TEXT] [--section Title]
Lines go in one section (default "More") of that date's update; a new date is added at the top. Run by the merge train.
tools/whatsnew_removed20.py then goes over the whole file: lines about a Remove-for-2.0 feature are marked removed20 and stay
hidden until 2.0, a day without a summary of its own is headed by a phrase of its lines, lines about our tests are left out.
"""
import argparse, datetime, json, pathlib, sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import whatsnew_removed20

F = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/assets/killer560smod/whatsnew.json"

ap = argparse.ArgumentParser()
ap.add_argument("lines", nargs="+")
ap.add_argument("--date", default=datetime.date.today().isoformat())
ap.add_argument("--summary", default="")
ap.add_argument("--section", default="More")
a = ap.parse_args()

data = json.loads(F.read_text(encoding="utf-8"))
data.append({"date": a.date, "summary": a.summary,
             "sections": [{"title": a.section, "blurb": "Changes in this update.", "items": a.lines}]})
whatsnew_removed20.tag(data)
F.write_text(json.dumps(data, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
print(f"{a.date}: {len(a.lines)} line(s) for {a.section}")
