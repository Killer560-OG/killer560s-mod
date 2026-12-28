// Signs a release for Auto Update: writes SHA256SUMS.txt.sig, an Ed25519 signature over SHA256SUMS.txt followed by
// "commit <40-hex>\n" (AutoUpdater.signedMessage). Run it on the owner's PC only; the key never goes to CI or a repo.
//   node tools/sign-release.mjs DIST_DIR              sign a folder made by tools/release-assets.py (attach the .sig too)
//   node tools/sign-release.mjs --release TAG [DIR]   sign a published release (Beta: dev-latest) from its public files;
//                                                     uploads the .sig when GH_TOKEN is set, else leaves it in DIR to attach
//   node tools/sign-release.mjs --blocklist FILE      sign the safety list's JSON (killswitch/BlockList): writes FILE.signed.
//                                                     Its own prefix keeps a list from passing as a release and the reverse
//   node tools/sign-release.mjs --public-key          the public key AutoUpdater.RELEASE_PUBLIC_KEY must hold
// Key: ~/.claude/secrets/autoupdate-signing-key.txt (PKCS8 DER, base64) or RELEASE_KEY_FILE.
import { readFileSync, writeFileSync, mkdirSync, existsSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { createPrivateKey, createPublicKey, sign, createHash } from "node:crypto";
import { execFileSync } from "node:child_process";

const REPO = "Killer560-OG/killer560s-mod"; // BuildInfo.REPO
const args = process.argv.slice(2);
const keyFile = process.env.RELEASE_KEY_FILE ?? join(homedir(), ".claude", "secrets", "autoupdate-signing-key.txt");
const key = createPrivateKey({ key: Buffer.from(readFileSync(keyFile, "utf8").trim(), "base64"), format: "der", type: "pkcs8" });
if (args[0] === "--public-key") {
  console.log(createPublicKey(key).export({ type: "spki", format: "der" }).toString("base64"));
  process.exit(0);
}

if (args[0] === "--blocklist") {
  const json = readFileSync(args[1], "utf8");
  const list = JSON.parse(json);
  if (!Number.isSafeInteger(list.number) || list.number < 1 || !Array.isArray(list.entries)) throw new Error("not a safety list");
  const sig = sign(null, Buffer.from("killer560smod-blocklist-v1\n" + json), key).toString("base64");
  writeFileSync(args[1] + ".signed", sig + "\n" + json);
  console.log(`signed list ${list.number} with ${list.entries.length} entries: ${args[1]}.signed`);
  process.exit(0);
}

const message = (sums, commit) => Buffer.concat([sums, Buffer.from(`commit ${commit}\n`)]);
const check = (sums, commitRaw) => {
  const commit = commitRaw.toString("utf8").trim().toLowerCase();
  if (!/^[0-9a-f]{40}$/.test(commit)) throw new Error(`commit.txt is not a 40-hex commit: ${commit}`);
  const lines = sums.toString("utf8").split("\n").filter((l) => l.trim());
  if (!lines.length || !lines.every((l) => /^[0-9a-f]{64} [ *]killer560smod-[A-Za-z0-9._+-]+\.jar$/.test(l))) {
    throw new Error("SHA256SUMS.txt is not one sha256sum line per jar");
  }
  return commit;
};

async function get(url, accept) {
  const r = await fetch(url, { headers: { accept, "user-agent": "killer560smod-sign-release" } });
  if (!r.ok) throw new Error(`${url}: HTTP ${r.status}`);
  return Buffer.from(await r.arrayBuffer());
}

let dir, tag = null, rel = null;
if (args[0] === "--release") {
  tag = args[1];
  dir = args[2] ?? join(process.cwd(), "build", `sign-${tag}`);
  mkdirSync(dir, { recursive: true });
  rel = JSON.parse((await get(`https://api.github.com/repos/${REPO}/releases/tags/${tag}`, "application/vnd.github+json")).toString());
  for (const n of ["SHA256SUMS.txt", "commit.txt"]) {
    const a = rel.assets.find((x) => x.name === n);
    if (!a) throw new Error(`${tag} has no ${n}`);
    writeFileSync(join(dir, n), await get(a.browser_download_url, "application/octet-stream"));
  }
} else if (args[0] && !args[0].startsWith("--")) {
  dir = args[0];
} else {
  console.error("usage: sign-release.mjs DIST_DIR | --release TAG [DIR] | --public-key");
  process.exit(2);
}

const sums = readFileSync(join(dir, "SHA256SUMS.txt"));
const commit = check(sums, readFileSync(join(dir, "commit.txt")));
if (tag) {
  // Only a build of a pushed commit is signed: the commit must be on origin/26.3 or origin/26.2.
  const pushed = ["origin/26.3", "origin/26.2"].some((b) => {
    try { execFileSync("git", ["merge-base", "--is-ancestor", commit, b], { stdio: "ignore" }); return true; } catch { return false; }
  });
  if (!pushed) throw new Error(`${commit} is not on origin/26.3 or origin/26.2 (git fetch first?) - not signing`);
} else {
  for (const l of sums.toString("utf8").split("\n").filter((x) => x.trim())) {
    const [h, n] = [l.slice(0, 64), l.slice(66)];
    const f = join(dir, n);
    if (!existsSync(f) || createHash("sha256").update(readFileSync(f)).digest("hex") !== h) throw new Error(`${n} does not match SHA256SUMS.txt`);
  }
}
const sig = sign(null, message(sums, commit), key).toString("base64");
writeFileSync(join(dir, "SHA256SUMS.txt.sig"), sig + "\n");
console.log(`signed ${tag ?? dir} at ${commit.slice(0, 10)}: ${join(dir, "SHA256SUMS.txt.sig")}`);
if (rel && process.env.GH_TOKEN) {
  const auth = { authorization: `Bearer ${process.env.GH_TOKEN}`, "user-agent": "killer560smod-sign-release" };
  const old = rel.assets.find((x) => x.name === "SHA256SUMS.txt.sig");
  if (old) await fetch(`https://api.github.com/repos/${REPO}/releases/assets/${old.id}`, { method: "DELETE", headers: auth });
  const up = await fetch(`https://uploads.github.com/repos/${REPO}/releases/${rel.id}/assets?name=SHA256SUMS.txt.sig`,
    { method: "POST", headers: { ...auth, "content-type": "text/plain" }, body: sig + "\n" });
  console.log("upload", up.status);
  process.exitCode = up.ok ? 0 : 1;
} else if (rel) {
  console.log(`GH_TOKEN not set: attach ${join(dir, "SHA256SUMS.txt.sig")} to release ${tag} by hand`);
}
