package com.killer560.hub.modules.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The module descriptors ({@code modules/<id>.json}) and who owns what: a class by its descriptor's {@code classes},
 * else the longest {@code packages} claim, else the {@code "*"} module; a mixin config by its package; any other file by
 * {@code assets} globs or {@code jars} name prefixes, else core. No Minecraft classes: the build runs this too.
 */
public final class ModuleSet {

    /** The menu categories a feature module can sit in (their names in MenuCategories). */
    public static final List<String> CATEGORIES = List.of("Dungeons", "Mining", "Foraging", "HUD", "Chat", "Items",
            "Social", "Cosmetics", "Misc");
    public static final String CLASS_ROOT = "com/killer560/hub/";
    public static final String CORE = "core";
    private static final List<String> KINDS = List.of("feature", "library", "system");

    public record Module(String id, String name, String kind, boolean cheat, boolean strict, String category,
                         String section, String entry, List<String> recommends, List<String> requires,
                         List<String> optional, List<String> packages, List<String> classes, List<Pattern> assets,
                         List<String> jars, List<String> omitFrom, JsonObject json) {
    }

    private final Map<String, Module> byId = new LinkedHashMap<>();
    private final Map<String, String> classClaims = new LinkedHashMap<>();
    private final Map<String, String> packageClaims = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();
    private String rest;

    /** Core first, then by file name: the order ties break in everywhere. */
    public static ModuleSet load(Path dir) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        List<JsonObject> all = new ArrayList<>();
        for (Path f : files) {
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            String id = str(o, "id");
            if (!f.getFileName().toString().equals(id + ".json")) {
                throw new IOException(f.getFileName() + ": id \"" + id + "\" must match the file name");
            }
            all.add(CORE.equals(id) ? 0 : all.size(), o);
        }
        return of(all);
    }

    public static ModuleSet of(Collection<JsonObject> descriptors) {
        ModuleSet set = new ModuleSet();
        for (JsonObject o : descriptors) {
            set.add(o);
        }
        set.validate();
        return set;
    }

    private void add(JsonObject o) {
        JsonObject owns = o.has("owns") ? o.getAsJsonObject("owns") : new JsonObject();
        List<Pattern> assets = new ArrayList<>();
        for (String g : list(o, "assets")) {
            assets.add(glob(g));
        }
        Module m = new Module(str(o, "id"), str(o, "name"), str(o, "kind"), bool(o, "cheat"), bool(o, "strict"),
                str(o, "category"), str(o, "section"), str(o, "entry"), list(o, "recommends"), list(o, "requires"),
                list(o, "optional"), list(owns, "packages"), list(owns, "classes"), assets, list(o, "jars"),
                list(o, "omitFrom"), o);
        if (m.id().isEmpty() || byId.putIfAbsent(m.id(), m) != null) {
            problems.add("module id \"" + m.id() + "\" is empty or used twice");
            return;
        }
        for (String c : m.classes()) {
            claim(classClaims, c, m.id(), "class");
        }
        for (String p : m.packages()) {
            if (p.equals("*")) {
                if (rest != null) {
                    problems.add("\"*\" is claimed by " + rest + " and " + m.id());
                }
                rest = m.id();
            } else {
                claim(packageClaims, p, m.id(), "package");
            }
        }
    }

    private void claim(Map<String, String> claims, String what, String id, String noun) {
        String old = claims.putIfAbsent(what, id);
        if (old != null) {
            problems.add(noun + " " + what + " is claimed by " + old + " and " + id);
        }
    }

    private void validate() {
        if (!byId.containsKey(CORE)) {
            problems.add("modules/core.json is missing");
        }
        for (Module m : byId.values()) {
            String at = "modules/" + m.id() + ".json: ";
            if (!KINDS.contains(m.kind())) {
                problems.add(at + "kind must be one of " + KINDS);
            }
            boolean feature = "feature".equals(m.kind());
            if (feature ? !CATEGORIES.contains(m.category()) : !m.category().isEmpty()) {
                problems.add(at + (feature ? "category must be one of " + CATEGORIES : "only a feature has a category"));
            }
            refs(at, "requires", m.requires());
            refs(at, "optional", m.optional());
            refs(at, "recommends", m.recommends());
            for (String r : m.requires()) {
                Module dep = byId.get(r);
                if (dep != null && dep.cheat() && !m.cheat()) {
                    problems.add(at + "a legit module cannot require the cheat module " + r);
                }
            }
            if (closure(m.requires(), new ArrayList<>()).contains(m.id())) {
                problems.add(at + "requires itself through a cycle");
            }
        }
    }

    private void refs(String at, String field, List<String> ids) {
        for (String id : ids) {
            if (!byId.containsKey(id)) {
                problems.add(at + field + " names the unknown module " + id);
            }
        }
    }

    /** What is wrong with the descriptors themselves; empty when they are sound. */
    public List<String> problems() {
        return problems;
    }

    public Collection<Module> modules() {
        return byId.values();
    }

    public Module get(String id) {
        return byId.get(id);
    }

    /** The ids plus everything they require, dependencies first. Unknown ids go into {@code unknown}. */
    public List<String> closure(Collection<String> ids, List<String> unknown) {
        Set<String> done = new LinkedHashSet<>();
        Set<String> open = new LinkedHashSet<>();
        for (String id : ids) {
            visit(id, done, open, unknown);
        }
        return new ArrayList<>(done);
    }

    private void visit(String id, Set<String> done, Set<String> open, List<String> unknown) {
        Module m = byId.get(id);
        if (m == null) {
            unknown.add(id);
            return;
        }
        if (done.contains(id) || !open.add(id)) {
            return;
        }
        for (String r : m.requires()) {
            visit(r, done, open, unknown);
        }
        done.add(id);
    }

    /** {@code rel} is a class under {@link #CLASS_ROOT} without ".class", nested or not; null when no module claims it. */
    public String ownerOfClass(String rel) {
        int nested = rel.indexOf('$');
        String top = nested < 0 ? rel : rel.substring(0, nested);
        String byClass = classClaims.get(top);
        int slash = top.lastIndexOf('/');
        return byClass != null ? byClass : ownerOfPackage(slash < 0 ? "" : top.substring(0, slash));
    }

    public String ownerOfPackage(String pkg) {
        for (String p = pkg; !p.isEmpty(); p = p.contains("/") ? p.substring(0, p.lastIndexOf('/')) : "") {
            String id = packageClaims.get(p);
            if (id != null) {
                return id;
            }
        }
        return rest;
    }

    /** The owner of a mixin config: the module owning the package its mixins live in. */
    public String ownerOfMixinConfig(byte[] json) {
        JsonObject o = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        String pkg = str(o, "package").replace('.', '/') + "/";
        return pkg.startsWith(CLASS_ROOT) ? ownerOfPackage(pkg.substring(CLASS_ROOT.length(), pkg.length() - 1)) : CORE;
    }

    /** The owner of a file that is neither a mod class nor a mixin config. */
    public String ownerOfFile(String name) {
        String jar = name.startsWith("META-INF/jars/") ? name.substring("META-INF/jars/".length()) : null;
        for (Module m : byId.values()) {
            if (jar != null) {
                for (String prefix : m.jars()) {
                    if (jar.startsWith(prefix + "-")) {
                        return m.id();
                    }
                }
            }
            for (Pattern p : m.assets()) {
                if (p.matcher(name).matches()) {
                    return m.id();
                }
            }
        }
        return CORE;
    }

    private static Pattern glob(String g) {
        StringBuilder re = new StringBuilder();
        String[] parts = g.split("\\*\\*", -1);
        for (int n = 0; n < parts.length; n++) {
            re.append(n > 0 ? ".*" : "");
            String[] bits = parts[n].split("\\*", -1);
            for (int i = 0; i < bits.length; i++) {
                re.append(i > 0 ? "[^/]*" : "").append(Pattern.quote(bits[i]));
            }
        }
        return Pattern.compile(re.toString());
    }

    public static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    public static boolean bool(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && !e.isJsonNull() && e.getAsBoolean();
    }

    public static List<String> list(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        if (o.get(key) instanceof JsonArray a) {
            for (JsonElement e : a) {
                out.add(e.getAsString());
            }
        }
        return out;
    }
}
