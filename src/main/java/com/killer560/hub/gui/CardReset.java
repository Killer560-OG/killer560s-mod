package com.killer560.hub.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.gui.tab.FolderTab;
import com.killer560.hub.profiles.BlankProfile;
import com.killer560.hub.profiles.ProfileManager;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

import java.io.DataInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Reset to defaults" and the "changed from default" dot of a feature card.
 *
 * <p>A card owns the {@code *Config} classes only its own tab class refers to (found once, off the render thread, by
 * reading the constant pool of each tab class); a config two cards share belongs to neither, so a reset never reaches
 * another card. A config's defaults are what its own {@code load()} yields with its setting files missing, the same
 * way a profile apply and the blank profile reach them: {@link #defaultsOf} gets them once per session by moving the
 * files aside for that moment (under ProfileManager's lock, so its poll never sees it) and putting them back.
 * The dot compares the saved file with those defaults and is recomputed only after {@link #invalidate()} (menu open,
 * a click, a key), a few configs a frame.
 *
 * <p>Left out: folder/category tabs, Menu Theme and the Profiles/Modules pages, and every config in gui/hud/proxy/profiles/intro
 * packages; keybinds, shared routes and other data files are not touched (only profile setting files are).
 */
public final class CardReset {

    private static final Logger LOGGER = ModLog.get("killer560smod-cardreset");
    private static final int PER_FRAME = 3;
    private static final String BACKUP = "killer560smod-card-reset-backup";

    private CardReset() {
    }

    private record Cfg(Class<?> type, List<Path> files) {
    }

    /** Tab -> the configs only it uses; null until the scan thread is done. */
    private static volatile Map<BaseTab, List<Cfg>> owned;
    private static boolean scanning;
    private static final Map<Class<?>, Map<Path, JsonElement>> DEFAULTS = new HashMap<>();
    private static final Map<BaseTab, Boolean> CHANGED = new IdentityHashMap<>();
    private static int budget;

    /** Starts the ownership scan for the menu's tab list (a daemon thread, once per tab list). */
    public static synchronized void scan(List<BaseTab> top) {
        owned = null;
        CHANGED.clear();
        scanning = true;
        List<BaseTab> leaves = new ArrayList<>();
        collect(top, leaves);
        Thread t = new Thread(() -> {
            Map<BaseTab, List<Cfg>> map = ownership(leaves);
            restorePending(map);
            synchronized (CardReset.class) {
                owned = map;
                scanning = false;
            }
        }, "killer560smod-cardreset-scan");
        t.setDaemon(true);
        t.start();
    }

    private static void collect(List<BaseTab> tabs, List<BaseTab> out) {
        for (BaseTab t : tabs) {
            if (t instanceof FolderTab f) {
                collect(f.subTabs(), out);
            } else {
                out.add(t);
            }
        }
    }

    /** Whether a card has settings of its own that can be reset (false while the scan runs). */
    public static boolean resettable(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        return m != null && m.containsKey(tab);
    }

    /** Forget the dots (a menu open, a click, a key): the next draws recompute them. */
    public static void invalidate() {
        CHANGED.clear();
    }

    /** Called once a frame before the cards draw: how many configs may be worked out this frame. */
    public static void newFrame() {
        budget = PER_FRAME;
    }

    /** Whether any of the card's saved settings differ from the defaults; false when not (yet) known. */
    public static boolean changed(BaseTab tab) {
        Boolean known = CHANGED.get(tab);
        if (known != null) {
            return known;
        }
        Map<BaseTab, List<Cfg>> m = owned;
        List<Cfg> cfgs = m == null ? null : m.get(tab);
        if (cfgs == null) {
            return false;
        }
        boolean differs = false;
        for (Cfg c : cfgs) {
            Map<Path, JsonElement> def = DEFAULTS.get(c.type);
            if (def == null && budget <= 0) {
                return false;
            }
            Map<Path, JsonElement> now = readFiles(c.files);
            if (now.isEmpty()) {
                continue;
            }
            if (def == null) {
                budget--;
                def = defaultsOf(c);
            }
            for (Map.Entry<Path, JsonElement> e : now.entrySet()) {
                JsonElement d = def.get(e.getKey());
                if (d != null && !withoutIds(d).equals(withoutIds(e.getValue()))) {
                    differs = true;
                }
            }
        }
        CHANGED.put(tab, differs);
        return differs;
    }

    /** Puts every setting of the card back to its default and saves; true when something was reset. */
    public static boolean reset(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        List<Cfg> cfgs = m == null ? null : m.get(tab);
        if (cfgs == null) {
            return false;
        }
        synchronized (ProfileManager.class) {
            for (Cfg c : cfgs) {
                try {
                    call(c.type, "save");
                    backup(c);
                    deleteAll(c.files);
                    call(c.type, "load");
                    call(c.type, "save");
                } catch (Throwable t) {
                    LOGGER.warn("[CardReset] {} could not be reset", c.type.getSimpleName(), t);
                }
            }
        }
        ProfileManager.syncActiveProfile();
        invalidate();
        return true;
    }

    /** The configs a card resets, by class name (tests). */
    public static List<String> configsOf(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        List<String> out = new ArrayList<>();
        if (m != null && m.get(tab) != null) {
            for (Cfg c : m.get(tab)) {
                out.add(c.type.getName());
            }
        }
        return out;
    }

    /** True once the scan finished (tests wait for it). */
    public static synchronized boolean ready() {
        return owned != null && !scanning;
    }

    private static Map<Path, JsonElement> defaultsOf(Cfg c) {
        Map<Path, JsonElement> def = new LinkedHashMap<>();
        synchronized (ProfileManager.class) {
            Map<Path, byte[]> saved = new LinkedHashMap<>();
            try {
                call(c.type, "save");
                for (Path p : c.files) {
                    if (Files.isRegularFile(p)) {
                        saved.put(p, Files.readAllBytes(p));
                        Files.createDirectories(pending(p).getParent());
                        Files.write(pending(p), saved.get(p));
                    }
                }
                deleteAll(c.files);
                call(c.type, "load");
                call(c.type, "save");
                def.putAll(readFiles(c.files));
            } catch (Throwable t) {
                LOGGER.warn("[CardReset] defaults of {} not read", c.type.getSimpleName(), t);
            } finally {
                try {
                    deleteAll(c.files);
                    for (Map.Entry<Path, byte[]> e : saved.entrySet()) {
                        Files.write(e.getKey(), e.getValue());
                    }
                    for (Path p : saved.keySet()) {
                        Files.deleteIfExists(pending(p));
                    }
                    call(c.type, "load");
                } catch (Throwable t) {
                    LOGGER.error("[CardReset] settings of {} not put back", c.type.getSimpleName(), t);
                }
            }
        }
        DEFAULTS.put(c.type, def);
        return def;
    }

    /** A copy without random UUID "id" members (a seeded default list gets new ids on every generation, which is no change of the player's). */
    private static JsonElement withoutIds(JsonElement e) {
        JsonElement c = e.deepCopy();
        dropIds(c);
        return c;
    }

    private static void dropIds(JsonElement e) {
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            JsonElement id = o.get("id");
            if (id != null && id.isJsonPrimitive() && id.getAsString().matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
                o.remove("id");
            }
            o.entrySet().forEach(m -> dropIds(m.getValue()));
        } else if (e.isJsonArray()) {
            e.getAsJsonArray().forEach(CardReset::dropIds);
        }
    }

    private static Map<Path, JsonElement> readFiles(List<Path> files) {
        Map<Path, JsonElement> out = new LinkedHashMap<>();
        for (Path p : files) {
            try {
                if (Files.isRegularFile(p)) {
                    out.put(p, JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)));
                }
            } catch (Exception ignored) {
                // an unreadable file counts as not there
            }
        }
        return out;
    }

    /** Copy of a live file kept while the defaults are read (files are moved aside then); a game killed in that window is healed by {@link #restorePending}. */
    private static Path pending(Path p) {
        return p.getParent().resolve(BACKUP).resolve("pending").resolve(p.getFileName().toString());
    }

    private static void restorePending(Map<BaseTab, List<Cfg>> map) {
        Set<Cfg> seen = new HashSet<>();
        for (List<Cfg> l : map.values()) {
            for (Cfg c : l) {
                if (!seen.add(c)) {
                    continue;
                }
                boolean any = false;
                for (Path p : c.files) {
                    try {
                        if (Files.isRegularFile(pending(p))) {
                            Files.copy(pending(p), p, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            Files.delete(pending(p));
                            any = true;
                        }
                    } catch (Throwable t) {
                        LOGGER.error("[CardReset] pending copy of {} not restored", p, t);
                    }
                }
                if (any) {
                    try {
                        call(c.type, "load");
                    } catch (Throwable t) {
                        LOGGER.warn("[CardReset] {} not reloaded after restore", c.type.getSimpleName(), t);
                    }
                }
            }
        }
    }

    private static void backup(Cfg c) throws java.io.IOException {
        for (Path p : c.files) {
            if (Files.isRegularFile(p)) {
                Path dir = p.getParent().resolve(BACKUP);
                Files.createDirectories(dir);
                Files.copy(p, dir.resolve(p.getFileName().toString()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private static void deleteAll(List<Path> files) throws java.io.IOException {
        for (Path p : files) {
            Files.deleteIfExists(p);
        }
    }

    private static Object call(Class<?> type, String name) throws ReflectiveOperationException {
        Method m = type.getDeclaredMethod(name);
        m.setAccessible(true);
        if (Modifier.isStatic(m.getModifiers())) {
            return m.invoke(null);
        }
        Method g = type.getDeclaredMethod("getInstance");
        g.setAccessible(true);
        return m.invoke(g.invoke(null));
    }

    // ---- ownership scan ----

    private static final List<String> NOT_RESETTABLE = List.of(
            "com.killer560.hub.gui.", "com.killer560.hub.hud.", "com.killer560.hub.proxy.", "com.killer560.hub.profiles.",
            "com.killer560.hub.intro.");

    private static Map<BaseTab, List<Cfg>> ownership(List<BaseTab> leaves) {
        Set<String> known = new java.util.HashSet<>(BlankProfile.configClassNames());
        known.removeIf(n -> NOT_RESETTABLE.stream().anyMatch(n::startsWith));
        Map<BaseTab, Set<String>> uses = new IdentityHashMap<>();
        Map<String, Integer> users = new HashMap<>();
        Map<Class<?>, Set<String>> byClass = new HashMap<>();
        for (BaseTab t : leaves) {
            if (t.isMenuThemePage() || t.getClass().getName().startsWith("com.killer560.hub.testing.")) {
                continue;
            }
            Set<String> refs = byClass.computeIfAbsent(t.getClass(), k -> configRefs(k, known));
            uses.put(t, refs);
            for (String r : refs) {
                users.merge(r, 1, Integer::sum);
            }
        }
        Map<BaseTab, List<Cfg>> out = new IdentityHashMap<>();
        for (Map.Entry<BaseTab, Set<String>> e : uses.entrySet()) {
            List<Cfg> list = new ArrayList<>();
            for (String name : e.getValue()) {
                if (users.get(name) == 1) {
                    Cfg c = describe(name);
                    if (c != null) {
                        list.add(c);
                    }
                }
            }
            if (!list.isEmpty()) {
                out.put(e.getKey(), list);
            }
        }
        return out;
    }

    /** The setting files a config writes: its static Path fields that are profile setting files; null when it has none, or no load()/save(). */
    private static Cfg describe(String className) {
        try {
            Class<?> type = Class.forName(className, false, CardReset.class.getClassLoader());
            type.getDeclaredMethod("load");
            type.getDeclaredMethod("save");
            type.getDeclaredMethod("getInstance");
            List<Path> files = new ArrayList<>();
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && Path.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Path p = (Path) f.get(null);
                    if (p != null && ProfileManager.isSettingFileName(p.getFileName().toString())) {
                        files.add(p);
                    }
                }
            }
            return files.isEmpty() ? null : new Cfg(type, files);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Names of the known config classes in a class's constant pool. */
    private static Set<String> configRefs(Class<?> cls, Set<String> known) {
        Set<String> out = new java.util.TreeSet<>();
        String res = "/" + cls.getName().replace('.', '/') + ".class";
        try (InputStream raw = cls.getResourceAsStream(res); DataInputStream in = new DataInputStream(raw)) {
            in.skipBytes(8);
            int n = in.readUnsignedShort();
            String[] utf = new String[n];
            int[] classIdx = new int[n];
            for (int i = 1; i < n; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf[i] = in.readUTF();
                    case 7 -> classIdx[i] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    default -> throw new java.io.IOException("constant tag " + tag);
                }
            }
            for (int i = 1; i < n; i++) {
                if (classIdx[i] != 0 && utf[classIdx[i]] != null) {
                    String name = utf[classIdx[i]].replace('/', '.');
                    if (known.contains(name)) {
                        out.add(name);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[CardReset] {} not scanned", cls.getName(), e);
        }
        return out;
    }
}
