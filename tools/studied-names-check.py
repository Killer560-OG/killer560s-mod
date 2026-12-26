"""Fails when shipped or public text names another mod or site it should not.

usage: python -I tools/studied-names-check.py [--names FILE] [--repo DIR] [--range A..B | --text FILE] [--kept]
  no mode       every tracked text file and file name (an audit)
  --range A..B  only the lines and files B added since it left A (what a lane reads before a push; run it before filing a
                ready line)
  --text FILE   free text such as a changelog line ("-" is stdin); no kept place applies, only phrases
  --kept        also print every hit a keep row or phrase allows, with its reason
The names are not in this repo. They come from --names, $STUDIED_NAMES_FILE or
C:/Users/Hunter/km-scripts/studied-names.txt, one `kind | ...` row a line:
  strict | <label> [| <match>]   never named anywhere; no phrase or keep row excuses it
  other  | <label> [| <match>]   never in a changelog; in the repo only where a keep row allows it
  phrase | <text>                wording that is fine everywhere (a menu label of ours, game text, a license name)
  keep   | <label or *> | <path glob> | <phrase or *> | <reason>
<match> defaults to the label as a word in any case, a part of an identifier included (fooStyle, isFoo and FOO_KEY name foo,
buffoon does not); `=Word` wants that whole word with those capitals, `re:<regex>` is used as written.
Exit 0 clean, 1 with one `path:line: label: text` row a hit, 2 when the check could not run.
"""
import fnmatch
import io
import os
import re
import subprocess
import sys

DEFAULT_NAMES = "C:/Users/Hunter/km-scripts/studied-names.txt"
BINARY = (".png", ".webp", ".gif", ".jar", ".ogg", ".wav", ".ttf", ".otf", ".zip", ".gz", ".bin", ".nbt", ".ico", ".jpg",
          ".jpeg", ".mp3", ".class")
BLOB = re.compile(r"[A-Za-z0-9+/=_-]{120,}")   # base64 and hashes: a short name can turn up in one by chance
WORD = r"(?:(?<![A-Za-z0-9])|(?<=[a-z0-9])(?=[A-Z]))(?i:%s)(?![a-z0-9])(?!(?<=[A-Z])[A-Z](?![a-z]))"   # camel case splits words
HUNK = re.compile(r"@@ -\S+ \+(\d+)(?:,(\d+))? @@")


class Names:
    def __init__(self, path):
        self.names, self.phrases, self.keeps = [], [], []   # (label, regex, strict), text, (label, glob, phrase, reason)
        with io.open(path, encoding="utf-8") as f:
            rows = f.read().splitlines()
        for n, raw in enumerate(rows, 1):
            if not raw.strip() or raw.lstrip().startswith("#"):
                continue
            p = [x.strip() for x in raw.split("|")]
            if p[0] in ("strict", "other") and len(p) >= 2 and p[1]:
                m = "|".join(p[2:]) if len(p) > 2 else p[1]   # a regex may hold a bar of its own
                rx = m[3:] if m.startswith("re:") else WORD % re.escape(m) if not m.startswith("=") else \
                    r"(?<![A-Za-z0-9])" + re.escape(m[1:]) + r"(?![A-Za-z0-9])"
                self.names.append((p[1], re.compile(rx), p[0] == "strict"))
            elif p[0] == "phrase" and len(p) == 2 and p[1]:
                self.phrases.append(p[1])
            elif p[0] == "keep" and len(p) >= 5 and all(p[1:5]):
                self.keeps.append((p[1].lower(), p[2], p[3], " | ".join(p[4:])))
            else:
                raise ValueError("%s line %d is not a strict/other/phrase/keep row: %s" % (path, n, raw[:80]))
        if not self.names:
            raise ValueError("%s lists no name" % path)

    @staticmethod
    def _inside(line, phrase, a, b):
        i = line.find(phrase)
        while i >= 0:
            if i <= a and b <= i + len(phrase):
                return True
            i = line.find(phrase, i + 1)
        return False

    def live(self, text):
        """The names worth a line-by-line look at this text."""
        return [n for n in self.names if n[1].search(text)]

    def hits(self, line, path=None, names=None):
        """(label, start, reason it is kept or None) for every name in one line of text."""
        line = BLOB.sub(lambda m: " " * len(m.group(0)), line)
        out = []
        for label, rx, strict in self.names if names is None else names:
            for m in rx.finditer(line):
                why = None
                if not strict:
                    why = next(("phrase: " + p for p in self.phrases if self._inside(line, p, m.start(), m.end())), None)
                    if why is None and path is not None:
                        why = next((r for lab, glob, ph, r in self.keeps
                                    if lab in ("*", label.lower()) and fnmatch.fnmatchcase(path, glob)
                                    and (ph == "*" or self._inside(line, ph, m.start(), m.end()))), None)
                out.append((label, m.start(), why))
        return out


def git(repo, *args):
    r = subprocess.run(["git", "-C", repo, "-c", "core.quotepath=false", *args], capture_output=True, stdin=subprocess.DEVNULL)
    if r.returncode:
        raise OSError("git %s: %s" % (" ".join(args[:3]), r.stderr.decode("utf-8", "replace").strip()[:200]))
    return r.stdout


def read(full):
    with open(full, "rb") as f:
        return f.read()


def scan_path(names, path):
    """Hits in a file's own name, given as its line 0."""
    for h in names.hits(path, path):
        yield (path, 0, path) + h


def scan_file(names, path, load, only=None):
    """Hits in one file: (path, line number, line, label, column, kept reason); `only` limits it to those line numbers."""
    if path.lower().endswith(BINARY):
        return
    data = load()
    if b"\0" in data[:8000]:
        return
    text = data.decode("utf-8", "replace")
    live = names.live(text)
    if not live:
        return
    for i, line in enumerate(text.split("\n"), 1):
        if only is None or i in only:
            for h in names.hits(line, path, live):
                yield (path, i, line) + h


def scan_tree(names, repo):
    for path in git(repo, "ls-files", "-z").decode("utf-8").split("\0"):
        full = os.path.join(repo, path)
        if path and os.path.isfile(full):
            yield from scan_path(names, path)
            yield from scan_file(names, path, lambda: read(full))


def scan_range(names, repo, rng):
    a, b = rng.split("..", 1)
    b = b.lstrip(".")
    try:   # from where B left A: a plain A-to-B diff reads every line A dropped since then as added by B
        a = git(repo, "merge-base", a, b).decode().strip() or a
    except OSError:
        pass   # A is a tree, or shares no history with B: compared as it is
    added, path, at, left = {}, None, 0, 0   # left: added lines still to come in this hunk, so no content line reads as a header
    # --no-renames: a file moved out of its kept place is new text where it lands
    diff = git(repo, "diff", "-U0", "--no-color", "--no-ext-diff", "--no-renames", "--diff-filter=d", a, b).decode("utf-8", "replace")
    for raw in diff.split("\n"):
        if left and raw.startswith("+"):
            added.setdefault(path, set()).add(at)
            at, left = at + 1, left - 1
        elif raw.startswith("+++ "):
            path = raw[6:].rstrip("\t") if raw.startswith("+++ b/") else None
        elif raw.startswith("@@"):
            m = HUNK.match(raw)
            at, left = (int(m.group(1)), 1 if m.group(2) is None else int(m.group(2))) if m and path else (0, 0)
    for path in git(repo, "diff", "--name-only", "-z", "--no-renames", "--diff-filter=A", a, b).decode("utf-8").split("\0"):
        yield from scan_path(names, path)
    for path, nums in sorted(added.items()):
        yield from scan_file(names, path, lambda: git(repo, "show", "%s:%s" % (b, path)), nums)


def main(argv):
    opt = {"--names": os.environ.get("STUDIED_NAMES_FILE") or DEFAULT_NAMES,
           "--repo": os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "--range": None, "--text": None}
    kept, i = "--kept" in argv, 0
    argv = [a for a in argv if a != "--kept"]
    while i < len(argv):
        if argv[i] not in opt or i + 1 >= len(argv):
            print(__doc__)
            return 2
        opt[argv[i]] = argv[i + 1]
        i += 2
    try:
        names = Names(opt["--names"])
        if opt["--text"]:
            src = sys.stdin.buffer.read() if opt["--text"] == "-" else read(opt["--text"])
            found = [("text", n, line) + h for n, line in enumerate(src.decode("utf-8", "replace").split("\n"), 1)
                     for h in names.hits(line)]
        elif opt["--range"]:
            found = list(scan_range(names, opt["--repo"], opt["--range"]))
        else:
            found = list(scan_tree(names, opt["--repo"]))
    except Exception as e:  # noqa: BLE001  any failure is "could not run": a crash's exit 1 would read as a hit
        print("studied-names-check could not run: %s" % ascii("%s: %s" % (type(e).__name__, e)))
        return 2
    out = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8", errors="replace")
    bad = [f for f in found if f[5] is None]
    for path, line, text, label, col, why in found if kept else bad:
        out.write("%s%s:%d: %s: %s\n" % ("" if why is None else "KEPT (%s) " % why, path, line, label,
                                        text[max(0, col - 60):col + 80].strip()))
    out.write("studied-names-check: %d hits in %d files, %d more kept\n" % (len(bad), len({f[0] for f in bad}), len(found) - len(bad)))
    out.flush()
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
