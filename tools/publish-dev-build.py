#!/usr/bin/env python3
"""The dev-latest pre-release for dev-build.yml, swapped so a failed or canceled run never leaves no download.
    publish TITLE   uploads dist/ and notes.md as a hidden draft, checks it, then swaps it in for the old release
    heal            puts a release back under dev-latest when a run stopped in the middle of a swap
"""
import json, os, re, shutil, subprocess, sys, time

API = "repos/" + os.environ.get("GITHUB_REPOSITORY", "")
SHA = os.environ.get("GITHUB_SHA", "")
TAG, NEXT = "dev-latest", "dev-next"
WAIT = float(os.environ.get("RETRY_WAIT", "5"))


class Failed(Exception):
    pass


def run(*cmd):
    r = subprocess.run([shutil.which(cmd[0]), *cmd[1:]], capture_output=True, text=True)
    if r.returncode:
        print(f"{' '.join(cmd[:4])}: {r.stderr.strip()}", flush=True)
        raise Failed(cmd[0])
    return r.stdout


def retry(f):
    for i in range(1, 4):
        try:
            return f()
        except Failed:
            time.sleep(WAIT * i)
    return f()


def releases():
    return retry(lambda: json.loads(run("gh", "api", f"{API}/releases?per_page=100")))


def live(rels):
    return next((r for r in rels if r["tag_name"] == TAG and not r["draft"]), None)


def drafts(rels, tag):
    return sorted((r for r in rels if r["tag_name"] == tag and r["draft"]), key=lambda r: -r["id"])


def delete(release):
    retry(lambda: run("gh", "api", "-X", "DELETE", f"{API}/releases/{release['id']}"))


def set_tag(sha):
    def once():
        try:
            run("gh", "api", "-X", "PATCH", f"{API}/git/refs/tags/{TAG}", "-f", f"sha={sha}", "-F", "force=true")
        except Failed:  # no such tag yet
            run("gh", "api", "-X", "POST", f"{API}/git/refs", "-f", f"ref=refs/tags/{TAG}", "-f", f"sha={sha}")
    if re.fullmatch("[0-9a-f]{40}", sha):
        retry(once)


def edit(release, *fields):
    retry(lambda: run("gh", "api", "-X", "PATCH", f"{API}/releases/{release['id']}", *fields))


def show(release):
    edit(release, "-f", f"tag_name={TAG}", "-F", "draft=false", "-F", "prerelease=true", "-f", "make_latest=false")


def uploaded(release):
    return {a["name"]: a["size"] for a in release["assets"] if a["state"] == "uploaded"}


def heal():
    rels = releases()
    now = live(rels)
    if now:
        set_tag(now["target_commitish"])
        return
    # The hidden old release first: it is signed. A new one is taken only with all six files.
    back = drafts(rels, TAG) or [r for r in drafts(rels, NEXT) if len(uploaded(r)) == 6]
    if back:
        print(f"putting release {back[0]['id']} back under {TAG}")
        set_tag(back[0]["target_commitish"])
        show(back[0])


def upload(title):
    files = [f"dist/{n}" for n in sorted(os.listdir("dist")) if n.endswith((".jar", ".txt"))]
    want = {os.path.basename(f): os.path.getsize(f) for f in files}

    def once():
        for r in drafts(releases(), NEXT):
            delete(r)
        run("gh", "release", "create", NEXT, *files, "--draft", "--prerelease", "--target", SHA,
            "--title", title, "--notes-file", "notes.md")
        new = next((r for r in drafts(releases(), NEXT) if uploaded(r) == want), None)
        if not new:
            print("the draft does not hold every file")
            raise Failed("verify")
        return new
    return retry(once)


def publish(title):
    heal()
    rels = releases()
    for r in drafts(rels, TAG) + drafts(rels, NEXT):  # leftovers of earlier runs
        delete(r)
    new = upload(title)
    old = live(releases())
    set_tag(SHA)
    if old:
        edit(old, "-F", "draft=true")
    show(new)
    if old:
        try:
            delete(old)
        except Failed:
            print("the old release stays as a hidden draft until the next run")


if __name__ == "__main__":
    try:
        if sys.argv[1] == "heal":
            heal()
        else:
            publish(sys.argv[2])
    except Failed:
        if sys.argv[1] != "heal":
            try:
                heal()
            except Failed:
                print("could not put a release back; the next run does")
        sys.exit(1)
