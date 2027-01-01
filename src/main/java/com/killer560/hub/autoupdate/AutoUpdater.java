package com.killer560.hub.autoupdate;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.autoupdate.AutoUpdateConfig.Channel;
import com.killer560.hub.modules.pack.ModulePack;
import com.killer560.hub.modules.pack.ZipRaw;
import com.killer560.hub.util.Ed25519Check;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Auto Update's network half, no Minecraft in it: ask GitHub for the channel's release, pick the asset for this jar's Minecraft version and variant and stage it, only when built from a different commit, from this repository's release downloads, and the SHA-256 matches {@code SHA256SUMS.txt}.
 * A release needs {@code SHA256SUMS.txt}, its signature {@code SHA256SUMS.txt.sig} and {@code commit.txt} or it is never installed. Hosts {@code github-api} and {@code github-download} are read through {@link ModNet} so the testkit can fake them.
 */
public final class AutoUpdater {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoupdate");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final String REPO = BuildInfo.REPO;
    public static final String BETA_TAG = "dev-latest";
    public static final String SUMS_ASSET = "SHA256SUMS.txt";
    public static final String COMMIT_ASSET = "commit.txt";
    /** Ed25519 over {@link #signedMessage}: SHA256SUMS.txt plus the commit. Made only on the owner's PC
     *  (tools/sign-release.py); a release without a valid one is never installed. */
    public static final String SIG_ASSET = "SHA256SUMS.txt.sig";
    /** The release signing public key (SPKI DER, base64); the private key never leaves the owner's PC. */
    static final String RELEASE_PUBLIC_KEY = "MCowBQYDK2VwAyEA4D5fu1i1A1xOK5ZkFGNP4GnRsIlncUa910EeYb5C1xQ=";
    /** Testkit only: another public key, honored only inside a client gametest. */
    static final String TEST_KEY_PROPERTY = "killer560.autoupdate.testPubKey";
    /** Written by deploy-to-instances.py into each instance's game folder: that instance never auto-updates. A jar
     *  built from a pick of modules ignores it: the deploy never installs one, so the player's own jar updates itself. */
    public static final String MARKER_FILE = "killer560smod-no-auto-update";
    public static final String STAGED_FILE = "staged.json";
    public static final String INSTALLED_FILE = "installed.json";
    /** The verified full jar a picked jar was cut from, kept so features can be added without a second download. */
    public static final String SOURCE_FILE = "source-full.jar";
    /** A real jar is about 11 MB; anything past this is not one of ours. */
    static final long MAX_JAR_BYTES = 64L * 1024 * 1024;

    public enum Status {
        /** A gate said no before anything touched the network. */
        BLOCKED,
        /** The release was built from this jar's commit. */
        UP_TO_DATE,
        /** Downloaded and verified this run. */
        STAGED,
        /** The same release was already downloaded and verified earlier; nothing downloaded. */
        ALREADY_STAGED,
        NO_RELEASE,
        NO_ASSET,
        /** An asset URL that is not this repository's release download. */
        BAD_SOURCE,
        NO_CHECKSUM,
        /** SHA256SUMS.txt.sig missing or not made with the release key: nothing downloaded. */
        BAD_SIGNATURE,
        CHECKSUM_MISMATCH,
        ERROR
    }

    /** One check: what this jar is, and where its downloads go. {@code picks} is null for a full jar. */
    public record Request(Channel channel, boolean testingBuild, Path gameDir, String minecraft, String variant,
                          String currentCommit, Path stagingDir, Picks picks) {
        public Request(Channel channel, boolean testingBuild, Path gameDir, String minecraft, String variant,
                       String currentCommit, Path stagingDir) {
            this(channel, testingBuild, gameDir, minecraft, variant, currentCommit, stagingDir, null);
        }
    }

    /**
     * A jar built from a pick of modules: an update is the release's full jar cut down to {@code ids} again, never the
     * full jar. {@code changed}: the ids differ from this jar's own (features added or removed), so the same commit is
     * staged too. {@code skip}: module ids never offered as new features (this jar's catalog and the declined ones);
     * null offers none. {@code orBeta}: take Beta while Full Release has no jar for this Minecraft version.
     */
    public record Picks(List<String> ids, boolean changed, Set<String> skip, boolean orBeta) {
        String key() {
            return String.join(",", ids);
        }
    }

    /** The outcome in words a player understands, for a failed check or feature change. */
    public static String plain(Outcome o) {
        return switch (o.status()) {
            case UP_TO_DATE -> "already up to date";
            case STAGED, ALREADY_STAGED -> "ready, installs when you close the game";
            case BLOCKED -> o.detail();
            case NO_RELEASE, NO_ASSET -> "no release to build from right now (" + o.detail() + ")";
            case BAD_SIGNATURE -> "the newest release is not signed yet; try again in a few minutes";
            case BAD_SOURCE, NO_CHECKSUM, CHECKSUM_MISMATCH -> "the download failed its safety check (" + o.detail() + ")";
            case ERROR -> "could not reach GitHub or build the jar (" + o.detail() + ")";
        };
    }

    /** What a check found. {@code asset}, {@code remoteCommit}, {@code notes} and {@code jar} may be null.
     *  {@code newFeatures}: modules the release has that this picked jar's build did not (id to name);
     *  {@code dropped}: picked modules the release no longer has. */
    public record Outcome(Status status, String detail, String asset, String remoteCommit, String tag, String notes,
                          Path jar, Map<String, String> newFeatures, List<String> dropped) {
        Outcome(Status status, String detail, String asset, String remoteCommit, String tag, String notes, Path jar) {
            this(status, detail, asset, remoteCommit, tag, notes, jar, Map.of(), List.of());
        }

        static Outcome of(Status s, String detail) {
            return new Outcome(s, detail, null, null, null, null, null);
        }

        @Override
        public String toString() {
            return status + (detail == null ? "" : " " + detail) + (asset == null ? "" : " asset=" + asset)
                    + (remoteCommit == null ? "" : " commit=" + remoteCommit);
        }
    }

    private AutoUpdater() {
    }

    /** The jar this session put in the staging folder: checked against the signed release data, or cut from a jar that
     *  was, or from the running one. {@code source} is the SHA-256 of the full jar it comes from. */
    record Staged(Path jar, String sha256, String source, String commit, String picks, Channel channel) {
    }

    /** In memory only; staged.json is for the popup. */
    private static volatile Staged staged;

    /** The jar an exit installs from {@code dir}: the one this session staged, its file unchanged since. Otherwise null,
     *  and whatever is staged there is deleted. The kept release jar stays: it is only used with the signed checksum. */
    static Staged installable(Path dir) throws IOException {
        Staged s = staged;
        if (s != null && dir.equals(s.jar().getParent()) && s.sha256().equals(sha256(s.jar()))) {
            return s;
        }
        if (clearStaging(dir, true)) {
            LOGGER.warn("[AutoUpdate] deleted staged files this session did not check; nothing installed");
        }
        return null;
    }

    /** Records what was just staged and writes staged.json for the next launch's popup. True when it is exactly what
     *  this session had staged before. */
    private static boolean remember(Request r, Path jar, String sha, String source, String commit, String tag, String notes)
            throws IOException {
        String picks = r.picks() == null ? null : r.picks().key();
        JsonObject info = new JsonObject();
        info.addProperty("commit", commit);
        info.addProperty("asset", jar.getFileName().toString());
        info.addProperty("sha256", sha);
        if (picks != null) {
            info.addProperty("source", source);
            info.addProperty("picks", picks);
            info.addProperty("variant", r.variant());
        }
        info.addProperty("tag", tag);
        info.addProperty("channel", r.channel().name());
        info.addProperty("notes", notes);
        Files.writeString(jar.resolveSibling(STAGED_FILE), GSON.toJson(info), StandardCharsets.UTF_8);
        Staged now = new Staged(jar, sha, source, commit, picks, r.channel());
        boolean same = now.equals(staged);
        staged = now;
        return same;
    }

    /** Why this request must not touch the network at all, or {@code null} when it may. */
    public static String blockedReason(Request r) {
        if (r.testingBuild()) {
            return "testing build";
        }
        if (r.picks() == null && r.gameDir() != null && Files.exists(r.gameDir().resolve(MARKER_FILE))) {
            return "instance managed by deploy-to-instances.py (" + MARKER_FILE + ")";
        }
        if (r.channel() == null || r.channel() == Channel.OFF) {
            return "Auto Update is Off";
        }
        if (r.currentCommit() == null || !r.currentCommit().matches("[0-9a-f]{40}")) {
            return "this jar has no build commit";
        }
        return r.minecraft() == null || r.variant() == null ? "this jar has no Minecraft version or variant" : null;
    }

    static String releaseApiUrl(Channel channel) {
        String path = channel == Channel.BETA ? "/releases/tags/" + BETA_TAG : "/releases/latest";
        return ModNet.url("github-api", "https://api.github.com/repos/" + REPO + path);
    }

    /** Every download must start with this: this repository's release downloads and nothing else. */
    public static String allowedDownloadPrefix() {
        return ModNet.url("github-download", "https://github.com/" + REPO + "/releases/download/");
    }

    /** The jar asset name for a Minecraft version and variant: {@code killer560smod-<mod>-<mc>-<variant>.jar}. */
    public static boolean assetMatches(String name, String minecraft, String variant) {
        // a plain file name only: it is resolved inside the staging folder
        if (name == null || !name.matches("killer560smod-[A-Za-z0-9._+-]+") || name.contains("..") || name.contains("-testing")) {
            return false;
        }
        return name.endsWith("-" + minecraft + "-" + variant + ".jar");
    }

    static boolean sameCommit(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        a = a.trim().toLowerCase(Locale.ROOT);
        b = b.trim().toLowerCase(Locale.ROOT);
        int n = Math.min(a.length(), b.length());
        return n >= 7 && a.substring(0, n).equals(b.substring(0, n));
    }

    public static HttpClient client() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Blocking; call it off the render thread. Never throws. */
    public static Outcome check(Request r) {
        String blocked = blockedReason(r);
        if (blocked != null) {
            return Outcome.of(Status.BLOCKED, blocked);
        }
        try {
            Outcome o = checkUnguarded(r);
            // no numbered release has a jar for every Minecraft version: a picked jar then takes Beta
            if (r.channel() == Channel.FULL_RELEASE && r.picks() != null && r.picks().orBeta()
                    && (o.status() == Status.NO_RELEASE || o.status() == Status.NO_ASSET)) {
                o = checkUnguarded(new Request(Channel.BETA, r.testingBuild(), r.gameDir(), r.minecraft(),
                        r.variant(), r.currentCommit(), r.stagingDir(), r.picks()));
            }
            return o;
        } catch (Exception e) {
            LOGGER.warn("[AutoUpdate] check failed: {}", e.toString());
            return Outcome.of(Status.ERROR, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** {@link #check} with plain arguments, for the testkit's reflection. Returns {@link Outcome#toString()}. */
    public static String checkForTest(String channel, boolean testingBuild, String gameDir, String minecraft,
                                      String variant, String commit, String stagingDir) {
        Outcome o = check(new Request(Channel.parse(channel), testingBuild, gameDir == null ? null : Path.of(gameDir),
                minecraft, variant, commit, Path.of(stagingDir)));
        return o.toString();
    }

    /** {@link #checkForTest} for a picked jar: {@code picks} comma separated, {@code known} this build's module ids
     *  (comma separated, null offers no new features). Adds the new and dropped modules to the text. */
    public static String checkPicksForTest(String channel, String gameDir, String minecraft, String variant,
                                           String commit, String stagingDir, String picks, boolean changed,
                                           String known) {
        Outcome o = check(new Request(Channel.parse(channel), false, gameDir == null ? null : Path.of(gameDir),
                minecraft, variant, commit, Path.of(stagingDir), new Picks(List.of(picks.split(",")), changed,
                known == null ? null : Set.of(known.split(",")), changed)));
        return o + " new=" + String.join(",", o.newFeatures().keySet()) + " dropped=" + String.join(",", o.dropped());
    }

    /** The jar name a pick is staged under: the asset's, with {@code -picked} before the Minecraft version. */
    static String pickedName(String asset, String minecraft) {
        int at = asset.lastIndexOf("-" + minecraft + "-");
        return asset.substring(0, at) + "-picked" + asset.substring(at);
    }

    private static Outcome checkUnguarded(Request r) throws Exception {
        HttpClient http = client();
        String api = releaseApiUrl(r.channel());
        HttpResponse<String> res = ModNet.send(http, HttpRequest.newBuilder(URI.create(api))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/vnd.github+json")
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 404) {
            return Outcome.of(Status.NO_RELEASE, "no " + r.channel().label + " release");
        }
        if (res.statusCode() != 200) {
            return Outcome.of(Status.ERROR, "GitHub API returned " + res.statusCode());
        }
        JsonObject rel = JsonParser.parseString(res.body()).getAsJsonObject();
        boolean prerelease = rel.has("prerelease") && rel.get("prerelease").getAsBoolean();
        boolean draft = rel.has("draft") && rel.get("draft").getAsBoolean();
        String tag = rel.has("tag_name") ? rel.get("tag_name").getAsString() : "?";
        if (draft || (r.channel() == Channel.FULL_RELEASE && prerelease)
                || (r.channel() == Channel.BETA && !BETA_TAG.equals(tag))) {
            return Outcome.of(Status.NO_RELEASE, "release " + tag + " is not a " + r.channel().label + " release");
        }
        String notes = rel.has("body") && !rel.get("body").isJsonNull() ? rel.get("body").getAsString() : "";

        // The three assets this needs, each from this repository's own release downloads.
        String prefix = allowedDownloadPrefix();
        JsonObject jarAsset = null;
        String sumsUrl = null;
        String sigUrl = null;
        String commitUrl = null;
        JsonArray assets = rel.has("assets") ? rel.getAsJsonArray("assets") : new JsonArray();
        for (JsonElement el : assets) {
            JsonObject a = el.getAsJsonObject();
            String name = a.has("name") ? a.get("name").getAsString() : "";
            String url = a.has("browser_download_url") ? a.get("browser_download_url").getAsString() : "";
            if (assetMatches(name, r.minecraft(), r.variant())) {
                if (jarAsset != null) {
                    return Outcome.of(Status.NO_ASSET, "two assets match " + r.minecraft() + " " + r.variant());
                }
                jarAsset = a;
            } else if (SUMS_ASSET.equals(name)) {
                sumsUrl = url;
            } else if (SIG_ASSET.equals(name)) {
                sigUrl = url;
            } else if (COMMIT_ASSET.equals(name)) {
                commitUrl = url;
            }
        }
        if (jarAsset == null) {
            return Outcome.of(Status.NO_ASSET, "no " + r.minecraft() + " " + r.variant() + " jar in " + tag);
        }
        String assetName = jarAsset.get("name").getAsString();
        String jarUrl = jarAsset.has("browser_download_url") ? jarAsset.get("browser_download_url").getAsString() : "";
        for (String u : new String[]{jarUrl, sumsUrl, sigUrl, commitUrl}) {
            if (u != null && !(u.startsWith(prefix) && u.length() > prefix.length() && !u.contains(".."))) {
                LOGGER.warn("[AutoUpdate] refused {}: not under {}", u, prefix);
                return new Outcome(Status.BAD_SOURCE, "refused " + u, assetName, null, tag, null, null);
            }
        }
        if (commitUrl == null) {
            return new Outcome(Status.NO_ASSET, "no " + COMMIT_ASSET + " in " + tag, assetName, null, tag, null, null);
        }
        if (sumsUrl == null) {
            return new Outcome(Status.NO_CHECKSUM, "no " + SUMS_ASSET + " in " + tag, assetName, null, tag, null, null);
        }

        String remoteCommit = fetchSmallText(http, commitUrl).trim().toLowerCase(Locale.ROOT);
        if (!remoteCommit.matches("[0-9a-f]{7,40}")) {
            return new Outcome(Status.ERROR, COMMIT_ASSET + " is not a commit", assetName, null, tag, null, null);
        }
        if (sameCommit(remoteCommit, r.currentCommit()) && (r.picks() == null || !r.picks().changed())) {
            clearStaging(r.stagingDir(), false); // an older staged jar must not replace this one on exit
            return new Outcome(Status.UP_TO_DATE, "already on " + shortOf(remoteCommit), assetName, remoteCommit,
                    tag, null, null);
        }

        if (sigUrl == null) {
            return new Outcome(Status.BAD_SIGNATURE, "no " + SIG_ASSET + " in " + tag, assetName, remoteCommit, tag,
                    null, null);
        }
        String sums = fetchSmallText(http, sumsUrl);
        if (!Ed25519Check.verify(RELEASE_PUBLIC_KEY, TEST_KEY_PROPERTY, signedMessage(sums, remoteCommit),
                fetchSmallText(http, sigUrl))) {
            LOGGER.warn("[AutoUpdate] {} refused: {} is not signed with the release key", tag, SUMS_ASSET);
            return new Outcome(Status.BAD_SIGNATURE, SIG_ASSET + " does not verify", assetName, remoteCommit, tag,
                    null, null);
        }
        String expected = expectedSha(sums, assetName);
        if (expected == null) {
            return new Outcome(Status.NO_CHECKSUM, "no checksum for " + assetName, assetName, remoteCommit, tag,
                    null, null);
        }

        Path dir = r.stagingDir();
        Files.createDirectories(dir);
        Picks picks = r.picks();
        // The release's full jar: the one to install, or the one a pick is cut from. A file that is already there counts
        // only with the signed checksum.
        Path full = dir.resolve(picks == null ? assetName : SOURCE_FILE);
        boolean here = expected.equals(sha256(full));
        if (!here) {
            // A different release replaces whatever was staged: one staged jar at most.
            clearStaging(dir, false);
            Path part = dir.resolve(assetName + ".part");
            String actual;
            try {
                actual = download(http, jarUrl, part, MAX_JAR_BYTES, n -> downloaded = n);
            } catch (Exception e) {
                Files.deleteIfExists(part);
                throw e;
            } finally {
                downloaded = 0;
            }
            if (!expected.equals(actual)) {
                Files.deleteIfExists(part);
                LOGGER.warn("[AutoUpdate] {} rejected: SHA-256 {} but {} lists {}", assetName, actual, SUMS_ASSET, expected);
                return new Outcome(Status.CHECKSUM_MISMATCH, "got " + actual + ", expected " + expected, assetName,
                        remoteCommit, tag, null, null);
            }
            Files.move(part, full, StandardCopyOption.REPLACE_EXISTING);
        }
        if (picks != null) {
            byte[] source = Files.readAllBytes(full);
            if (!expected.equals(ModulePack.sha256(source))) {
                throw new IOException(SOURCE_FILE + " changed after it was checked");
            }
            return stagePick(r, ZipRaw.read(source), expected, remoteCommit, tag, notes, pickedName(assetName, r.minecraft()));
        }
        remember(r, full, expected, expected, remoteCommit, tag, notes);
        if (here) {
            return new Outcome(Status.ALREADY_STAGED, "already downloaded", assetName, remoteCommit, tag, notes, full);
        }
        LOGGER.info("[AutoUpdate] staged {} ({}, {}), SHA-256 verified", assetName, shortOf(remoteCommit), tag);
        return new Outcome(Status.STAGED, "verified", assetName, remoteCommit, tag, notes, full);
    }

    /**
     * Cuts the verified full jar {@code source} down to the request's picks and stages that. A picked module the
     * release no longer has is dropped and reported, never replaced by the full jar; a new module is only reported.
     */
    private static Outcome stagePick(Request r, List<ZipRaw.Entry> source, String sourceSha, String remoteCommit,
                                     String tag, String notes, String stagedName) throws IOException {
        Picks picks = r.picks();
        JsonObject catalog = jsonEntry(source, ModulePack.MODULE_CATALOG);
        if (catalog == null) {
            return new Outcome(Status.ERROR, "the release jar carries no module catalog", stagedName, remoteCommit,
                    tag, null, null);
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (JsonElement e : catalog.getAsJsonArray("modules")) {
            names.put(str(e.getAsJsonObject(), "id"), str(e.getAsJsonObject(), "name"));
        }
        List<String> keep = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (String id : picks.ids()) {
            (names.containsKey(id) ? keep : dropped).add(id);
        }
        Map<String, String> fresh = new LinkedHashMap<>();
        if (picks.skip() != null) {
            names.forEach((id, name) -> {
                if (!picks.skip().contains(id) && !keep.contains(id)) {
                    fresh.put(id, name);
                }
            });
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String summary = ModulePack.pick(source, keep, out);
        byte[] jar = out.toByteArray();
        Path dir = r.stagingDir();
        clearPicked(dir);
        Path target = dir.resolve(stagedName);
        Files.write(target, jar);
        if (remember(r, target, ModulePack.sha256(jar), sourceSha, remoteCommit, tag, notes)) {
            return new Outcome(Status.ALREADY_STAGED, "already downloaded", stagedName, remoteCommit, tag, notes, target);
        }
        LOGGER.info("[AutoUpdate] staged {} ({}, {}) from the verified release jar: {}", stagedName,
                shortOf(remoteCommit), tag, summary);
        return new Outcome(Status.STAGED, "verified, picked " + keep.size() + " modules", stagedName, remoteCommit, tag,
                notes, target, fresh, dropped);
    }

    /**
     * Stages {@code source}'s own build cut to {@code ids}, with no download: the running jar when it holds them all (a
     * removal), or the kept release jar. Returns null when {@code source} is missing, does not hold them, carries no
     * catalog, or is a kept jar this session has not checked.
     */
    public static Outcome stageLocalPick(Path source, String minecraft, String variant, Channel channel,
                                         Collection<String> ids, Path stagingDir) {
        try {
            if (!Files.isRegularFile(source)) {
                return null;
            }
            byte[] bytes = Files.readAllBytes(source);
            String sha = ModulePack.sha256(bytes);
            Staged s = staged;
            if (stagingDir.equals(source.getParent()) && (s == null || !sha.equals(s.source()))) {
                return null; // the kept release jar counts only while it is the one this session checked
            }
            List<ZipRaw.Entry> jar = ZipRaw.read(bytes);
            JsonObject installed = jsonEntry(jar, ModulePack.INSTALLED);
            String commit = str(installed, "commit");
            if (commit == null || !variant.equals(str(installed, "variant"))
                    || !installed.getAsJsonObject("modules").keySet().containsAll(ids)
                    || jsonEntry(jar, ModulePack.MODULE_CATALOG) == null) {
                return null;
            }
            String stagedName = "killer560smod-picked-" + minecraft + "-" + variant + ".jar";
            Files.createDirectories(stagingDir);
            Request r = new Request(channel, false, null, minecraft, variant, commit, stagingDir,
                    new Picks(List.copyOf(ids), true, null, false));
            return stagePick(r, jar, sha, commit, "local", "", stagedName);
        } catch (Exception e) {
            LOGGER.warn("[AutoUpdate] could not cut {}: {}", source, e.toString());
            return Outcome.of(Status.ERROR, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static JsonObject jsonEntry(List<ZipRaw.Entry> jar, String name) throws IOException {
        for (ZipRaw.Entry e : jar) {
            if (e.name().equals(name)) {
                return JsonParser.parseString(new String(e.content(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }
        return null;
    }

    /** Deletes an earlier pick (the kept full jar stays). */
    private static void clearPicked(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.filter(p -> p.getFileName().toString().contains("-picked-")).toList()) {
                ModPaths.deleteRecursive(p);
            }
        }
    }

    /** The signed bytes: SHA256SUMS.txt exactly as published, then "commit " + the 40-hex commit + "\n", so an old
     *  signed release cannot be paired with another commit.txt. tools/sign-release.py builds the same bytes. */
    static byte[] signedMessage(String sums, String commit) {
        return (sums + "commit " + commit.toLowerCase(Locale.ROOT) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    static String shortOf(String commit) {
        return commit != null && commit.length() > 7 ? commit.substring(0, 7) : commit;
    }

    /** The SHA-256 a {@code sha256sum}-format file lists for {@code name}, lower case, or {@code null}. */
    static String expectedSha(String sums, String name) {
        for (String line : sums.split("\\R")) {
            String t = line.trim();
            if (t.length() < 66) {
                continue;
            }
            String hash = t.substring(0, 64).toLowerCase(Locale.ROOT);
            String rest = t.substring(64).trim();
            if (rest.startsWith("*")) {
                rest = rest.substring(1);
            }
            if (hash.matches("[0-9a-f]{64}") && rest.equals(name)) {
                return hash;
            }
        }
        return null;
    }

    private static String fetchSmallText(HttpClient http, String url) throws IOException, InterruptedException {
        HttpResponse<String> res = ModNet.send(http, HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) {
            throw new IOException(url + " returned " + res.statusCode());
        }
        String body = res.body();
        if (body.length() > 64 * 1024) {
            throw new IOException(url + " is too large for a text asset");
        }
        return body;
    }

    /** A download gives up once no byte has arrived for this long. A slow connection that keeps sending is never cut. */
    static final long DEFAULT_STALL_MILLIS = 60_000;

    /** The stall limit: {@link #DEFAULT_STALL_MILLIS}, or {@code -Dkiller560.test.autoUpdateStallMillis} (read per download, docs/TESTING-HOOKS.md). */
    static long stallMillis() {
        long v = Long.getLong("killer560.test.autoUpdateStallMillis", DEFAULT_STALL_MILLIS);
        return v > 0 ? v : DEFAULT_STALL_MILLIS;
    }

    /** Streams {@code url} into {@code out}, returning its SHA-256; more than {@code maxBytes} fails. Blocking, off the
     *  render thread (also the main menu theme downloads, mainmenu/ThemeAssets). */
    public static String download(HttpClient http, String url, Path out, long maxBytes) throws Exception {
        return download(http, url, out, maxBytes, n -> { });
    }

    /** Bytes of the release jar that have arrived while it downloads, else 0. */
    static volatile long downloaded;

    private static String download(HttpClient http, String url, Path out, long maxBytes,
                                   java.util.function.LongConsumer progress) throws Exception {
        final long stallMs = stallMillis();
        // How often the stall watchdog looks at the download's progress.
        final long checkMs = Math.max(50, Math.min(5_000, stallMs / 4));
        // No HttpRequest.timeout here: on this JDK it also cuts the BODY of an ofInputStream response when it runs out. The header wait is bounded by the stall limit,
         // the body by the watchdog below, which closes the stream once no byte has arrived for stallMillis().
        java.util.concurrent.CompletableFuture<HttpResponse<InputStream>> pending = ModNet.sendAsync(http,
                HttpRequest.newBuilder(URI.create(url)).header("Accept-Encoding", "identity").GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> res;
        try {
            res = pending.get(stallMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            pending.cancel(true);
            throw stallError(url, 0, stallMs);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw e;
        }
        java.util.concurrent.atomic.AtomicLong lastByteNanos = new java.util.concurrent.atomic.AtomicLong(System.nanoTime());
        java.util.concurrent.atomic.AtomicBoolean stalled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.Timer watchdog = new java.util.Timer("killer560smod-auto-update-watchdog", true);
        long total = 0;
        try (InputStream in = res.body()) {
            watchdog.schedule(new java.util.TimerTask() {
                @Override
                public void run() {
                    if (System.nanoTime() - lastByteNanos.get() < stallMs * 1_000_000L) {
                        return;
                    }
                    stalled.set(true);
                    cancel();
                    try {
                        in.close();
                    } catch (IOException ignored) {
                    }
                }
            }, checkMs, checkMs);
            if (res.statusCode() != 200) {
                throw new IOException(url + " returned " + res.statusCode());
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            try (OutputStream os = Files.newOutputStream(out)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    lastByteNanos.set(System.nanoTime());
                    total += n;
                    if (total > maxBytes) {
                        throw new IOException(url + " is larger than " + maxBytes + " bytes");
                    }
                    md.update(buf, 0, n);
                    os.write(buf, 0, n);
                    progress.accept(total);
                }
            }
            if (stalled.get()) {
                throw stallError(url, total, stallMs);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException e) {
            if (stalled.get()) {
                throw stallError(url, total, stallMs);
            }
            throw e;
        } finally {
            watchdog.cancel();
        }
    }

    private static IOException stallError(String url, long bytes, long stallMillis) {
        String secs = String.format(java.util.Locale.ROOT, "%.1f", stallMillis / 1000.0);
        LOGGER.warn("[AutoUpdate] download of {} stalled: no data for {} s after {} bytes; gave up", url, secs, bytes);
        return new IOException("download stalled - no data for " + secs + " s after " + bytes
                + " bytes, gave up");
    }

    public static String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }

    /** Deletes staged jars and staged.json (never installed.json or the helper's log). True when there were any. */
    static boolean clearStaging(Path dir, boolean keepSource) throws IOException {
        staged = null;
        if (!Files.isDirectory(dir)) {
            return false;
        }
        List<Path> doomed;
        try (Stream<Path> s = Files.list(dir)) {
            doomed = s.filter(p -> {
                String n = p.getFileName().toString();
                return !(keepSource && n.equals(SOURCE_FILE))
                        && (n.endsWith(".jar") || n.endsWith(".jar.part") || n.equals(STAGED_FILE));
            }).toList();
        }
        for (Path p : doomed) {
            ModPaths.deleteRecursive(p); // a folder of that name would stop every later download
        }
        return !doomed.isEmpty();
    }

    public static JsonObject readJson(Path p) {
        try {
            if (!Files.isRegularFile(p)) {
                return null;
            }
            return JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    public static String str(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }
}
