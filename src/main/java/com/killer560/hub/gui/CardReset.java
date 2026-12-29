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

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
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
 * <p>A card's tab classes are read once, off the render thread. A {@code *Config} only one card refers to is that card's whole.
 * Of a config several cards share, a card owns the fields written by the methods its own rows call (getters write none), so a
 * reset never reaches another card's setting; lists a player fills are only added to, never written, and stay.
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

    /** {@code fields}: what a shared config gives this card; null when the card owns it whole. */
    private record Cfg(Class<?> type, List<Path> files, List<Field> fields) {
    }

    /** Tab -> the configs and fields it resets; null until the scan thread is done. */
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
        for (Cfg c : cfgs) {
            try {
                call(c.type, "save");
                SharedWriter.drainSettings(3000); // a queued write would land after the reload and bring the old values back
                synchronized (ProfileManager.LIVE_FILES) {
                    if (c.fields == null) {
                        startOver(c);
                    } else {
                        resetFields(c);
                    }
                }
                if (c.fields == null && com.killer560.hub.modules.Modules.installed("leapmenu") && c.type == LeapMenuConfig.class) {
                    LeapMenuConfig.getInstance().resetSettings();
                }
            } catch (Throwable t) {
                LOGGER.warn("[CardReset] {} could not be reset", c.type.getSimpleName(), t);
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

    /** Puts a shared config's {@code fields} back: their defaults are read off a fresh start, then everything else returns. */
    private static void resetFields(Cfg c) throws ReflectiveOperationException, IOException {
        Map<Path, byte[]> was = new LinkedHashMap<>();
        for (Path p : c.files) {
            if (Files.isRegularFile(p)) {
                was.put(p, Files.readAllBytes(p));
            }
        }
        Object[] defaults = new Object[c.fields.size()];
        try {
            startOver(c);
            Object fresh = call(c.type, "getInstance");
            for (int i = 0; i < defaults.length; i++) {
                defaults[i] = c.fields.get(i).get(fresh);
            }
        } finally {
            for (Map.Entry<Path, byte[]> e : was.entrySet()) {
                Files.write(e.getKey(), e.getValue());
            }
            call(c.type, "load");
        }
        Object cfg = call(c.type, "getInstance");
        for (int i = 0; i < defaults.length; i++) {
            c.fields.get(i).set(cfg, defaults[i]);
        }
        call(c.type, "save");
        SharedWriter.drain(3000);
    }

    /** The configs a card resets whole, by class name (tests). */
    public static List<String> configsOf(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        List<String> out = new ArrayList<>();
        if (m != null && m.get(tab) != null) {
            for (Cfg c : m.get(tab)) {
                if (c.fields == null) {
                    out.add(c.type.getName());
                }
            }
        }
        return out;
    }

    /** The settings a card resets in configs it shares, as {@code class#field} (tests). */
    public static List<String> sharedFieldsOf(BaseTab tab) {
        Map<BaseTab, List<Cfg>> m = owned;
        List<String> out = new ArrayList<>();
        if (m != null && m.get(tab) != null) {
            for (Cfg c : m.get(tab)) {
                if (c.fields != null) {
                    c.fields.forEach(f -> out.add(c.type.getName() + "#" + f.getName()));
                }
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
        Map<BaseTab, Map<String, Set<String>>> uses = new IdentityHashMap<>();
        Map<String, Integer> users = new HashMap<>();
        Map<Class<?>, Refs> byClass = new HashMap<>();
        Set<Class<?>> cards = new java.util.HashSet<>();
        leaves.forEach(t -> cards.add(t.getClass()));
        for (BaseTab t : leaves) {
            if (t.isMenuThemePage() || t.getClass().getName().startsWith("com.killer560.hub.testing.")) {
                continue;
            }
            Map<String, Set<String>> refs = new java.util.TreeMap<>();
            gather(t.getClass(), cards, known, byClass, new java.util.HashSet<>(), refs);
            for (BaseTab s : t.sections()) {
                gather(s.getClass(), cards, known, byClass, new java.util.HashSet<>(), refs);
            }
            uses.put(t, refs);
            for (String r : refs.keySet()) {
                users.merge(r, 1, Integer::sum);
            }
        }
        Map<String, Map<String, Set<String>>> writes = new HashMap<>();
        Map<BaseTab, List<Cfg>> out = new IdentityHashMap<>();
        for (Map.Entry<BaseTab, Map<String, Set<String>>> e : uses.entrySet()) {
            List<Cfg> list = new ArrayList<>();
            e.getValue().forEach((name, called) -> {
                Cfg whole = describe(name);
                if (whole == null) {
                    return;
                }
                Cfg c = whole;
                if (users.get(name) > 1) {
                    List<Field> fields = fieldsWritten(c.type, called, writes.computeIfAbsent(name, k -> writeMap(whole.type)));
                    c = fields.isEmpty() ? null : new Cfg(c.type, c.files, fields);
                }
                if (c != null) {
                    list.add(c);
                }
            });
            if (!list.isEmpty()) {
                out.put(e.getKey(), list);
            }
        }
        return out;
    }

    /** What one class refers to: each known config with the methods it calls on it, and the row helpers beside it. */
    private record Refs(Map<String, Set<String>> configs, Set<String> helpers) {
    }

    /** Adds the configs of a tab class, its nested classes and the row helpers of the tab package to {@code out}. */
    private static void gather(Class<?> cls, Set<Class<?>> cards, Set<String> known, Map<Class<?>, Refs> byClass, Set<Class<?>> seen,
            Map<String, Set<String>> out) {
        if (!seen.add(cls)) {
            return;
        }
        Refs r = byClass.computeIfAbsent(cls, k -> refs(k, known));
        r.configs.forEach((k, v) -> out.computeIfAbsent(k, x -> new java.util.HashSet<>()).addAll(v));
        for (String name : r.helpers) {
            try {
                Class<?> h = Class.forName(name, false, CardReset.class.getClassLoader());
                // Not another card (even as the outer class of a helper); a tab folded into this card is no card of its own.
                if (!cards.contains(h) && h != BaseTab.class) {
                    gather(h, cards, known, byClass, seen, out);
                }
            } catch (ClassNotFoundException | LinkageError e) {
                LOGGER.warn("[CardReset] {} not scanned", name, e);
            }
        }
    }

    private static final String TAB_PACKAGE = BaseTab.class.getPackageName() + ".";

    private static ClassModel parse(Class<?> cls) throws IOException {
        String res = "/" + cls.getName().replace('.', '/') + ".class";
        try (InputStream in = cls.getResourceAsStream(res)) {
            return ClassFile.of().parse(in.readAllBytes());
        }
    }

    private static Refs refs(Class<?> cls, Set<String> known) {
        Refs out = new Refs(new HashMap<>(), new java.util.HashSet<>());
        try {
            ClassModel model = parse(cls);
            // A public field a row assigns itself, without a setter: "=name".
            for (MethodModel m : model.methods()) {
                for (CodeElement el : m.code().map(k -> k.elementList()).orElse(List.of())) {
                    if (el instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD) {
                        String name = f.owner().asInternalName().replace('/', '.');
                        if (known.contains(name)) {
                            out.configs.computeIfAbsent(name, k -> new java.util.HashSet<>()).add("=" + f.name().stringValue());
                        }
                    }
                }
            }
            for (PoolEntry p : model.constantPool()) {
                if (p instanceof ClassEntry c) {
                    String name = c.asInternalName().replace('/', '.');
                    if (known.contains(name)) {
                        out.configs.computeIfAbsent(name, k -> new java.util.HashSet<>());
                    } else if (name.startsWith(TAB_PACKAGE)) {
                        out.helpers.add(name);
                    }
                } else if (p instanceof MemberRefEntry m) {
                    String name = m.owner().asInternalName().replace('/', '.');
                    if (known.contains(name)) {
                        out.configs.computeIfAbsent(name, k -> new java.util.HashSet<>()).add(m.name().stringValue());
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[CardReset] {} not scanned", cls.getName(), e);
        }
        return out;
    }

    /** Method name -> the instance fields it writes, itself or through the config's own methods. */
    private static Map<String, Set<String>> writeMap(Class<?> type) {
        Map<String, Set<String>> direct = new HashMap<>();
        Map<String, Set<String>> calls = new HashMap<>();
        String self = type.getName().replace('.', '/');
        try {
            for (MethodModel m : parse(type).methods()) {
                String name = m.methodName().stringValue();
                if (name.startsWith("<") || name.equals("load") || name.equals("save") || name.equals("getInstance")
                        || name.equals("reload") || m.code().isEmpty()) {
                    continue;
                }
                for (CodeElement el : m.code().get()) {
                    if (el instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD
                            && f.owner().asInternalName().equals(self)) {
                        direct.computeIfAbsent(name, k -> new java.util.HashSet<>()).add(f.name().stringValue());
                    } else if (el instanceof InvokeInstruction i && i.owner().asInternalName().equals(self)) {
                        calls.computeIfAbsent(name, k -> new java.util.HashSet<>()).add(i.name().stringValue());
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[CardReset] {} not scanned", type.getName(), e);
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, Set<String>> c : calls.entrySet()) {
                for (String callee : c.getValue()) {
                    Set<String> more = direct.get(callee);
                    if (more != null && !callee.equals(c.getKey())) {
                        grew |= direct.computeIfAbsent(c.getKey(), k -> new java.util.HashSet<>()).addAll(List.copyOf(more));
                    }
                }
            }
        }
        return direct;
    }

    private static List<Field> fieldsWritten(Class<?> type, Set<String> called, Map<String, Set<String>> writes) {
        Set<String> names = new java.util.TreeSet<>();
        for (String m : called) {
            names.addAll(m.startsWith("=") ? Set.of(m.substring(1)) : writes.getOrDefault(m, Set.of()));
        }
        List<Field> out = new ArrayList<>();
        for (String n : names) {
            try {
                Field f = type.getDeclaredField(n);
                if (!Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())) {
                    f.setAccessible(true);
                    out.add(f);
                }
            } catch (NoSuchFieldException e) {
                LOGGER.warn("[CardReset] {} has no field {}", type.getSimpleName(), n);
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
            return files.isEmpty() ? null : new Cfg(type, files, null);
        } catch (Throwable t) {
            return null;
        }
    }
}
