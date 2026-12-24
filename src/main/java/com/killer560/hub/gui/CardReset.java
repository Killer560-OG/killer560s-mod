package com.killer560.hub.gui;

import com.killer560.hub.hud.HudConfig;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.gui.tab.FolderTab;
import com.killer560.hub.leapmenu.LeapMenuConfig;
import com.killer560.hub.profiles.BlankProfile;
import com.killer560.hub.profiles.ProfileManager;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Reset to defaults" of a feature card: every setting goes back to its default, the card's on/off switches stay as they were.
 *
 * <p>A card owns the {@code *Config} classes only its own tab class and its {@link BaseTab#sections} refer to (found once, off
 * the render thread, by reading the constant pool of each tab class); a config two cards share belongs to neither, so a
 * reset never reaches another card.
 *
 * <p>Left out: folder/category tabs, Menu Theme and the Profiles/Modules pages, and every config in gui/hud/proxy/profiles/intro
 * packages; keybinds, shared routes and other data files are not touched (only profile setting files are).
 *
 * <p>A config's static paths are not a list of what it owns: some name another feature's settings file it once took its
 * values from. Only a file the config writes itself is replaced ({@link #startOver}).
 */
public final class CardReset {

    private static final Logger LOGGER = ModLog.get("killer560smod-cardreset");
    private static final String BACKUP = "killer560smod-card-reset-backup";

    private CardReset() {
    }

    private record Cfg(Class<?> type, List<Path> files) {
    }

    /** Tab -> the configs only it uses; null until the scan thread is done. */
    private static volatile Map<BaseTab, List<Cfg>> owned;
    private static boolean scanning;
    /** Starts the ownership scan for the menu's tab list (a daemon thread, once per tab list). */
    public static synchronized void scan(List<BaseTab> top) {
        owned = null;
        scanning = true;
        List<BaseTab> leaves = new ArrayList<>();
        collect(top, leaves);
        Thread t = new Thread(() -> {
            Map<BaseTab, List<Cfg>> map = ownership(leaves);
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

    /** Puts every setting of the card but its on/off switches back to its default and saves; true when something was reset. */
    public static boolean reset(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        List<Cfg> cfgs = m == null ? null : m.get(tab);
        if (cfgs == null) {
            return false;
        }
        Map<String, Boolean> switches = switches(tab);
        synchronized (ProfileManager.class) {
            for (Cfg c : cfgs) {
                try {
                    call(c.type, "save");
                    SharedWriter.drain(3000); // a queued write would land after the reload and bring the old values back
                    startOver(c);
                    if (com.killer560.hub.modules.Modules.installed("leapmenu") && c.type == LeapMenuConfig.class) {
                        LeapMenuConfig.getInstance().resetSettings();
                    }
                } catch (Throwable t) {
                    LOGGER.warn("[CardReset] {} could not be reset", c.type.getSimpleName(), t);
                }
            }
        }
        restore(tab, switches);
        for (String id : tab.hudElementIds()) {
            HudElement e = HudElementRegistry.byId(id);
            if (e != null) {
                e.resetEditorPosition();
                HudConfig.getInstance().save();
            }
        }
        ProfileManager.syncActiveProfile();
        return true;
    }

    /** The card's switch rows by label, and whether each is on. */
    private static Map<String, Boolean> switches(BaseTab tab) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        switchRows(tab).forEach(p -> out.put(p.parts().label(), p.isOn()));
        return out;
    }

    /** The switch rows of the card's sections, then its own (a section turned on can turn the card's switch on), freshly built. */
    private static List<SettingsButtonWidget> switchRows(BaseTab tab) {
        List<SettingsButtonWidget> out = new ArrayList<>();
        tab.sections().forEach(s -> out.addAll(switchRows(s)));
        MasterSwitch m = FeatureCards.masterSwitch(tab, null);
        if (m != null) {
            out.addAll(m.parts());
        }
        return out;
    }

    /** Presses each switch the reset changed, on freshly built rows: one press can change what the others read. */
    private static void restore(BaseTab tab, Map<String, Boolean> was) {
        was.forEach((label, on) -> switchRows(tab).stream().filter(p -> p.parts().label().equals(label) && p.isOn() != on)
                .findFirst().ifPresent(SettingsButtonWidget::press));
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

    /**
     * Loads and saves the config with its files out of sight, so it starts from defaults and takes nothing over from an
     * old file. A file its save wrote again is its own, and the old one becomes the backup. Any other one is a file it only
     * reads, another feature's settings: that goes back as it was.
     */
    private static void startOver(Cfg c) throws ReflectiveOperationException, IOException {
        Path dir = ModPaths.config(BACKUP);
        List<Path> held = new ArrayList<>();
        try {
            for (Path p : c.files) {
                if (Files.isRegularFile(p)) {
                    Files.createDirectories(dir);
                    Files.move(p, held(dir, p), StandardCopyOption.REPLACE_EXISTING);
                    held.add(p);
                }
            }
            call(c.type, "load");
            call(c.type, "save");
            SharedWriter.drain(3000);
        } finally {
            for (Path p : held) {
                try {
                    if (Files.exists(p)) {
                        Files.move(held(dir, p), dir.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        Files.move(held(dir, p), p);
                    }
                } catch (IOException e) {
                    LOGGER.warn("[CardReset] {} is still at {}", p.getFileName(), held(dir, p), e);
                }
            }
        }
    }

    /** Where a file waits during a reset: not under its backup name, an older backup of it may be the only copy left. */
    private static Path held(Path dir, Path file) {
        return dir.resolve(file.getFileName() + ".held");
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
            Set<String> refs = new java.util.TreeSet<>(byClass.computeIfAbsent(t.getClass(), k -> configRefs(k, known)));
            for (BaseTab s : t.sections()) {
                refs.addAll(byClass.computeIfAbsent(s.getClass(), k -> configRefs(k, known)));
            }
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

    /** The setting files a config reads or writes: its static Path fields that are profile setting files; null when it has none, or no load()/save(). */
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
