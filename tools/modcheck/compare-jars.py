"""Proof that the assembler changes nothing: compare-jars.py <plain jar> <assembled jar>

The plain jar is the same commit built with -PnoAssemble=true. Passes (exit 0) only when both hold the same entry
names (directories included) and every entry has the same bytes, except killer560smod/installed-modules.json and module-catalog.json, which
only the assembler writes, and fabric.mod.json, which must differ only by the assembler's `killer560smod:module` entrypoints."""
import hashlib
import json
import sys
import zipfile

INSTALLED = "killer560smod/installed-modules.json"
CATALOG = "killer560smod/module-catalog.json"


def read(path, assembled=False):
    with zipfile.ZipFile(path) as z:
        if z.testzip() is not None:
            sys.exit(f"{path}: corrupt entry {z.testzip()}")
        out = {i.filename: hashlib.sha256(z.read(i)).hexdigest() for i in z.infolist()}
        if assembled:
            mod = json.loads(z.read("fabric.mod.json"))
            mod.get("entrypoints", {}).pop("killer560smod:module", None)
            out["fabric.mod.json"] = json.dumps(mod, sort_keys=True)
        else:
            out["fabric.mod.json"] = json.dumps(json.loads(z.read("fabric.mod.json")), sort_keys=True)
        return out


plain, built = read(sys.argv[1]), read(sys.argv[2], True)
if INSTALLED not in built:
    sys.exit(f"FAIL: {sys.argv[2]} has no {INSTALLED}, so it was not assembled")
del built[INSTALLED]
built.pop(CATALOG, None)
if INSTALLED.split("/")[0] + "/" not in plain:
    built.pop(INSTALLED.split("/")[0] + "/", None)
only_plain = sorted(set(plain) - set(built))
only_built = sorted(set(built) - set(plain))
differ = sorted(n for n in plain if n in built and plain[n] != built[n])
classes = sum(1 for n in plain if n.endswith(".class"))
print(f"entries {len(plain)} vs {len(built)}; {classes} classes; only in plain {len(only_plain)}, "
      f"only in assembled {len(only_built)}, different bytes {len(differ)}")
for label, names in (("only in plain", only_plain), ("only in assembled", only_built), ("differs", differ)):
    for n in names[:20]:
        print(f"  {label}: {n}")
variant = hashlib.md5(zipfile.ZipFile(sys.argv[2]).read("com/killer560/hub/BuildVariant.class")).hexdigest()[:8]
print(f"BuildVariant md5 {variant}")
ok = not (only_plain or only_built or differ)
print("SAME" if ok else "FAIL")
sys.exit(0 if ok else 1)
