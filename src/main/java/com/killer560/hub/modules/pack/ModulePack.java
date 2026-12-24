package com.killer560.hub.modules.pack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Cuts a built jar into one zip per module ({@link #split}) and stitches chosen modules back into a jar
 * ({@link #assemble}), writing the merged fabric.mod.json and {@value #INSTALLED}. Entries are copied as stored, never
 * recompressed. The build's jar task, and later the site and Auto Update, all go through the same {@code assemble}.
 */
public final class ModulePack {

    public static final String INSTALLED = "killer560smod/installed-modules.json";
    public static final String CATALOG = "catalog.json";
    /** The whole catalog of the build a jar was cut from, ownership included, so the jar can be cut again in game. */
    public static final String MODULE_CATALOG = "killer560smod/module-catalog.json";
    private static final String MOD_JSON = "fabric.mod.json";
    private static final String BUILD_INFO = "killer560smod-build.properties";
    private static final String MANIFEST = "META-INF/MANIFEST.MF";
    private static final String NESTED_JARS = "META-INF/jars/";
    private static final String ENTRYPOINT = "killer560smod:module";
    /** Descriptor fields only modcheck needs; the rest of a descriptor is copied into the catalog. */
    private static final List<String> BUILD_ONLY = List.of("strict");
    /** What a legit catalog says about a module only a cheat jar can hold (its "needsCheat" list), for the feature page. */
    private static final List<String> NEEDS_CHEAT_FIELDS = List.of("id", "name", "blurb", "cheatParts", "kind", "category", "requires");

    private ModulePack() {
    }

    /** {@code build <jar> <descriptor dir> <out dir> <all|id,id>}: split the jar, then replace it with the assembled one. */
    public static void main(String[] args) throws IOException {
        if (args.length != 5 || !args[0].equals("build")) {
            throw new IllegalArgumentException("usage: build <jar> <descriptor dir> <out dir> <all|id,id,...>");
        }
        Path jar = Path.of(args[1]);
        Path out = Path.of(args[3]);
        split(jar, Path.of(args[2]), out);
        Path tmp = jar.resolveSibling(jar.getFileName() + ".asm");
        String done = assemble(out, args[4].equals("all") ? null : Arrays.asList(args[4].split(",")), tmp);
        Files.move(tmp, jar, StandardCopyOption.REPLACE_EXISTING);
        System.out.println("Module assembler: " + done);
    }

    /** Writes {@code <id>.zip} for every module and {@value #CATALOG} into {@code outDir}. */
    public static void split(Path jar, Path descriptors, Path outDir) throws IOException {
        ModuleSet set = ModuleSet.load(descriptors);
        if (!set.problems().isEmpty()) {
            throw new IOException("module descriptors: " + String.join("; ", set.problems()));
        }
        Map<String, JsonArray> mixins = new LinkedHashMap<>();
        Properties build = new Properties();
        Map<String, List<ZipRaw.Entry>> entries = cut(ZipRaw.read(jar), set, mixins, build);
        boolean legit = "legit".equals(build.getProperty("variant"));
        Files.createDirectories(outDir);
        try (Stream<Path> old = Files.list(outDir)) {
            for (Path p : old.filter(p -> p.getFileName().toString().endsWith(".zip")).toList()) {
                Files.delete(p);
            }
        }
        JsonObject catalog = new JsonObject();
        for (String key : List.of("commit", "minecraft", "variant")) {
            catalog.addProperty(key, build.getProperty(key, "unknown"));
        }
        catalog.addProperty("testing", Boolean.parseBoolean(build.getProperty("testing")));
        catalog.addProperty("release", Boolean.parseBoolean(build.getProperty("release")));
        JsonArray modules = new JsonArray();
        JsonArray needsCheat = new JsonArray();
        for (ModuleSet.Module m : set.modules()) {
            if (m.cheat() && legit) {
                JsonObject stub = new JsonObject();
                NEEDS_CHEAT_FIELDS.stream().filter(m.json()::has).forEach(k -> stub.add(k, m.json().get(k)));
                needsCheat.add(stub);
                continue;
            }
            List<ZipRaw.Entry> own = entries.get(m.id());
            own.sort((a, b) -> a.name().compareTo(b.name()));
            Path zip = outDir.resolve(m.id() + ".zip");
            ZipRaw.write(zip, own);
            JsonObject row = m.json().deepCopy();
            BUILD_ONLY.forEach(row::remove);
            row.add("mixins", mixins.get(m.id()));
            row.addProperty("size", Files.size(zip));
            row.addProperty("sha256", sha256(Files.readAllBytes(zip)));
            row.addProperty("hash", contentHash(own));
            modules.add(row);
        }
        catalog.add("modules", modules);
        if (!needsCheat.isEmpty()) {
            catalog.add("needsCheat", needsCheat);
        }
        Files.writeString(outDir.resolve(CATALOG), new GsonBuilder().setPrettyPrinting().create().toJson(catalog) + "\n",
                StandardCharsets.UTF_8);
    }

    /** Each entry of a jar by the module that owns it; the assembler's own two files are left out. */
    private static Map<String, List<ZipRaw.Entry>> cut(List<ZipRaw.Entry> all, ModuleSet set, Map<String, JsonArray> mixins,
                                                      Properties build) throws IOException {
        Map<String, List<ZipRaw.Entry>> entries = new LinkedHashMap<>();
        for (ModuleSet.Module m : set.modules()) {
            entries.put(m.id(), new ArrayList<>());
            mixins.put(m.id(), new JsonArray());
        }
        for (ZipRaw.Entry e : all) {
            String name = e.name();
            if (name.endsWith("/") || name.equals(INSTALLED) || name.equals(MODULE_CATALOG)) {
                continue;
            }
            String owner;
            if (name.startsWith(ModuleSet.CLASS_ROOT) && name.endsWith(".class")) {
                owner = set.ownerOfClass(name.substring(ModuleSet.CLASS_ROOT.length(), name.length() - 6));
            } else if (!name.contains("/") && name.endsWith(".mixins.json")) {
                owner = set.ownerOfMixinConfig(e.content());
                if (owner != null) {
                    mixins.get(owner).add(name);
                }
            } else {
                owner = set.ownerOfFile(name);
            }
            if (owner == null) {
                throw new IOException(name + " has no module: add a modules/<id>.json that claims its package");
            }
            if (name.equals(BUILD_INFO)) {
                build.load(new ByteArrayInputStream(e.content()));
            }
            entries.get(owner).add(e);
        }
        return entries;
    }

    /** Where {@link #assemble} gets a chosen module's entries. */
    private interface Entries {
        List<ZipRaw.Entry> of(String id, JsonObject row) throws IOException;
    }

    /**
     * Builds a jar from the module zips in {@code dir}. {@code ids} null means every module of the catalog (a testing
     * catalog leaves out those marked {@code omitFrom: testing}); otherwise the ids, every module marked
     * {@code always} (Player Cosmetics) and what they require.
     * Returns a one-line summary.
     */
    public static String assemble(Path dir, Collection<String> ids, Path outJar) throws IOException {
        JsonObject catalog = JsonParser.parseString(Files.readString(dir.resolve(CATALOG), StandardCharsets.UTF_8)).getAsJsonObject();
        ByteArrayOutputStream jar = new ByteArrayOutputStream();
        String summary = assemble(catalog, (id, row) -> {
            byte[] zip = Files.readAllBytes(dir.resolve(id + ".zip"));
            if (!sha256(zip).equals(ModuleSet.str(row, "sha256"))) {
                throw new IOException(id + ".zip does not match the catalog's sha256");
            }
            return ZipRaw.read(zip);
        }, ids, jar);
        Files.write(outJar, jar.toByteArray());
        return summary;
    }

    /**
     * Builds a jar of {@code ids} (as {@link #assemble(Path, Collection, Path)}) out of an assembled jar, cut by the
     * catalog that jar carries: a full jar gives any pick, a picked jar any part of its own pick. In game this is how
     * Auto Update keeps a player's pick and how features are added or removed. Returns a one-line summary.
     */
    public static String pick(List<ZipRaw.Entry> sourceJar, Collection<String> ids, OutputStream out) throws IOException {
        JsonObject catalog = null;
        JsonObject installed = null;
        for (ZipRaw.Entry e : sourceJar) {
            if (e.name().equals(MODULE_CATALOG)) {
                catalog = JsonParser.parseString(new String(e.content(), StandardCharsets.UTF_8)).getAsJsonObject();
            } else if (e.name().equals(INSTALLED)) {
                installed = JsonParser.parseString(new String(e.content(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }
        if (catalog == null || installed == null) {
            throw new IOException("the source jar carries no module catalog");
        }
        List<JsonObject> rows = new ArrayList<>();
        catalog.getAsJsonArray("modules").forEach(e -> rows.add(e.getAsJsonObject()));
        Map<String, List<ZipRaw.Entry>> byModule = cut(sourceJar, ModuleSet.of(rows), new LinkedHashMap<>(), new Properties());
        java.util.Set<String> inJar = installed.getAsJsonObject("modules").keySet();
        return assemble(catalog, (id, row) -> {
            if (!inJar.contains(id)) {
                throw new IOException(id + " is not in the source jar");
            }
            return byModule.get(id);
        }, ids, out);
    }

    private static String assemble(JsonObject catalog, Entries source, Collection<String> ids, OutputStream out)
            throws IOException {
        Map<String, JsonObject> rows = new LinkedHashMap<>();
        for (JsonElement e : catalog.getAsJsonArray("modules")) {
            rows.put(ModuleSet.str(e.getAsJsonObject(), "id"), e.getAsJsonObject());
        }
        boolean testing = ModuleSet.bool(catalog, "testing");
        List<String> everything = rows.values().stream()
                .filter(r -> !(testing && ModuleSet.list(r, "omitFrom").contains("testing")))
                .map(r -> ModuleSet.str(r, "id")).toList();
        List<String> wanted = new ArrayList<>(ids == null ? everything : ids);
        if (ids != null) {
            rows.forEach((id, row) -> {
                if (ModuleSet.bool(row, "always")) {
                    wanted.add(id);
                }
            });
        }
        List<String> unknown = new ArrayList<>();
        List<String> chosen = ModuleSet.of(rows.values()).closure(wanted, unknown);
        if (!unknown.isEmpty() || !chosen.contains(ModuleSet.CORE)) {
            throw new IOException(unknown.isEmpty() ? "a jar needs the core module" : "unknown modules " + unknown);
        }

        TreeMap<String, ZipRaw.Entry> files = new TreeMap<>();
        JsonArray entrypoints = new JsonArray();
        JsonObject hashes = new JsonObject();
        for (String id : chosen) {
            JsonObject row = rows.get(id);
            for (ZipRaw.Entry e : source.of(id, row)) {
                if (files.put(e.name(), e) != null) {
                    throw new IOException(e.name() + " is in two modules (second: " + id + ")");
                }
            }
            if (!ModuleSet.str(row, "entry").isEmpty()) {
                entrypoints.add(ModuleSet.str(row, "entry"));
            }
            hashes.addProperty(id, ModuleSet.str(row, "hash"));
        }

        ZipRaw.Entry template = files.get(MOD_JSON);
        if (template == null) {
            throw new IOException("core.zip has no " + MOD_JSON);
        }
        JsonObject mod = JsonParser.parseString(new String(template.content(), StandardCharsets.UTF_8)).getAsJsonObject();
        keep(mod, "mixins", e -> files.containsKey(e.getAsString()));
        keep(mod, "jars", e -> files.containsKey(ModuleSet.str(e.getAsJsonObject(), "file")));
        mod.getAsJsonObject("entrypoints").remove(ENTRYPOINT); // a picked jar cut again carries its old list
        if (!entrypoints.isEmpty()) {
            mod.getAsJsonObject("entrypoints").add(ENTRYPOINT, entrypoints);
        }
        // Loom writes this file with a default Gson too, so a jar holding every module keeps it byte for byte.
        files.put(MOD_JSON, ZipRaw.deflated(MOD_JSON, new Gson().toJson(mod).getBytes(StandardCharsets.UTF_8)));

        JsonObject installed = new JsonObject();
        for (String key : List.of("commit", "minecraft", "variant")) {
            installed.add(key, catalog.get(key));
        }
        boolean full = chosen.containsAll(everything);
        installed.addProperty("full", full);
        if (ids != null) {
            JsonArray picked = new JsonArray();
            new java.util.LinkedHashSet<>(ids).forEach(picked::add);
            installed.add("picked", picked);
        }
        installed.add("modules", hashes);
        files.put(INSTALLED, ZipRaw.deflated(INSTALLED, new Gson().toJson(installed).getBytes(StandardCharsets.UTF_8)));
        files.put(MODULE_CATALOG, ZipRaw.deflated(MODULE_CATALOG, new Gson().toJson(catalog).getBytes(StandardCharsets.UTF_8)));

        TreeSet<String> dirs = new TreeSet<>();
        for (String name : files.keySet()) {
            if (name.startsWith(NESTED_JARS)) {
                continue; // Loom adds the nested jars without a directory entry
            }
            for (int slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                dirs.add(name.substring(0, slash + 1));
            }
        }
        for (String d : dirs) {
            files.put(d, new ZipRaw.Entry(d, 0, 0, 0, new byte[0]));
        }
        // The manifest leads, as in any jar a JarInputStream must be able to read.
        List<ZipRaw.Entry> ordered = new ArrayList<>(files.size());
        for (String first : List.of("META-INF/", MANIFEST)) {
            ZipRaw.Entry e = files.remove(first);
            if (e != null) {
                ordered.add(e);
            }
        }
        ordered.addAll(files.values());
        long size = ZipRaw.write(out, ordered);
        return String.join(" + ", chosen) + (full ? " (full jar), " : " (partial jar), ") + (ordered.size() - dirs.size())
                + " files, " + size + " bytes";
    }

    private static void keep(JsonObject mod, String key, Predicate<JsonElement> present) {
        if (mod.get(key) instanceof JsonArray all) {
            JsonArray kept = new JsonArray();
            for (JsonElement e : all) {
                if (present.test(e)) {
                    kept.add(e);
                }
            }
            mod.add(key, kept);
        }
    }

    /** One hash over a module's entry names and contents (by crc and size), independent of how they were compressed. */
    private static String contentHash(List<ZipRaw.Entry> sorted) {
        StringBuilder sb = new StringBuilder();
        for (ZipRaw.Entry e : sorted) {
            sb.append(e.name()).append('\0').append(e.crc()).append('\0').append(e.usize()).append('\n');
        }
        return sha256(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
