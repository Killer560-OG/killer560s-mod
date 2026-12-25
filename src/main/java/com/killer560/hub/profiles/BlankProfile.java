package com.killer560.hub.profiles;

import com.killer560.hub.util.ModLog;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import com.killer560.hub.shared.SharedWriter;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * "New Blank Profile": every config class at its defaults with every boolean setting in it switched OFF. Configs are found by walking
 * the mod's own *Config classes with a static getInstance(); the values come from a new object of each, never from the live one. Left
 * out: LEFT_AT_DEFAULTS, Skyblock Only and the one-time migration markers (STATE_FIELD), which are set true instead.
 */
public final class BlankProfile {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");

    /** Config classes a blank profile does not write. HudConfig's file is carried over from the live one (his layout). */
    static final Set<String> LEFT_AT_DEFAULTS = Set.of(
            "com.killer560.hub.hud.HudConfig",
            "com.killer560.hub.proxy.config.ProxyConfig");

    /** Boolean fields that record that a one-time migration ran, not a setting: set TRUE in a blank profile, since false would re-run it and some migrations turn a feature on. */
    static final Pattern STATE_FIELD = Pattern.compile("(?i).*(migrat|defaulted|seeded).*");

    /** Setting file -> its on/off key, for a feature that keeps its switch outside a *Config class. */
    static final Map<String, String> EXTRA_SWITCHES = new java.util.LinkedHashMap<>();
    private static List<String> names;
    /** Making them all in one go is 15 ms, and 80 the first time. */
    private static final long SLICE_NS = 3_000_000L;

    /** What a blank profile holds: each file's text by its live path, and how many switches are off in them. */
    record Blank(Map<Path, String> files, int off) {
    }

    private BlankProfile() {
    }

    /** A feature switch kept outside a *Config class: a blank profile carries {@code file} over with {@code key} off. */
    public static synchronized void extraSwitch(String file, String key) {
        EXTRA_SWITCHES.put(file, key);
    }

    /** Every {@code com.killer560.hub..*Config} class with a static no-argument {@code getInstance()}, by name. Finding them reads the
     *  whole jar: done once, by the card Reset's scan when the menu first opens. */
    public static synchronized List<String> configClassNames() {
        if (names == null) names = findConfigClasses();
        return names;
    }

    private static List<String> findConfigClasses() {
        Set<String> names = new TreeSet<>();
        Optional<ModContainer> mod = FabricLoader.getInstance().getModContainer("killer560smod");
        if (mod.isEmpty()) return List.of();
        for (Path root : mod.get().getRootPaths()) {
            Path pkg = root.resolve("com/killer560/hub");
            if (!Files.isDirectory(pkg)) continue;
            try (var walk = Files.walk(pkg)) {
                walk.forEach(p -> {
                    String rel = root.relativize(p).toString().replace('\\', '/');
                    // Never load a class in a mixin package: that is an IllegalClassLoadError at best.
                    if (rel.endsWith("Config.class") && !rel.contains("$") && !rel.contains("/mixin/")) {
                        names.add(rel.substring(0, rel.length() - ".class".length()).replace('/', '.'));
                    }
                });
            } catch (Exception e) {
                LOGGER.warn("[Profiles] could not list the mod's classes under {}", pkg, e);
            }
        }
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (instanceGetter(name) != null) {
                out.add(name);
            }
        }
        return out;
    }

    private static Method instanceGetter(String className) {
        try {
            Class<?> cls = Class.forName(className, true, BlankProfile.class.getClassLoader());
            Method m = cls.getDeclaredMethod("getInstance");
            return Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0 ? m : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Every config at its defaults with its switches off. Nothing live is read or changed and nothing is written. A few saves call their
     *  feature, so {@code gameThread} runs each task on the game's thread and waits for it; one task takes about {@link #SLICE_NS}. */
    static Blank build(Consumer<Runnable> gameThread) {
        Map<Path, String> files = new java.util.LinkedHashMap<>();
        int[] off = {0};
        Iterator<String> left = configClassNames().iterator();
        while (left.hasNext()) {
            gameThread.accept(() -> {
                long end = System.nanoTime() + SLICE_NS;
                do {
                    off[0] += switchedOff(left.next(), files);
                } while (left.hasNext() && System.nanoTime() < end);
            });
        }
        return new Blank(files, off[0]);
    }

    /** Puts what a new object of one config saves with its switches off into {@code files} and returns how many there were. */
    private static int switchedOff(String name, Map<Path, String> files) {
        if (LEFT_AT_DEFAULTS.contains(name)) return 0;
        try {
            Constructor<?> make = Class.forName(name).getDeclaredConstructor();
            make.setAccessible(true);
            Object cfg = make.newInstance();
            int off = zeroBooleans(cfg);
            Map<Path, String> written = SharedWriter.capture(() -> save(cfg));
            files.putAll(written);
            return written.isEmpty() ? 0 : off;
        } catch (Throwable t) {
            LOGGER.warn("[Profiles] blank profile: could not switch {} off", name, t);
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private static int zeroBooleans(Object cfg) throws IllegalAccessException {
        int n = 0;
        for (Class<?> c = cfg.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                int mod = f.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isTransient(mod)) continue;
                f.setAccessible(true);
                if (STATE_FIELD.matcher(f.getName()).matches()) {
                    if (f.getType() == boolean.class && !Modifier.isFinal(mod)) {
                        f.setBoolean(cfg, true);
                    }
                    continue;
                }
                if (f.getType() == boolean.class && !Modifier.isFinal(mod)) {
                    f.setBoolean(cfg, false);
                    n++;
                } else if (f.getType() == Boolean.class && !Modifier.isFinal(mod)) {
                    f.set(cfg, Boolean.FALSE);
                    n++;
                } else if (Map.class.isAssignableFrom(f.getType())) {
                    Object v = f.get(cfg);
                    if (v instanceof Map<?, ?> map && !map.isEmpty()
                            && map.values().stream().allMatch(x -> x instanceof Boolean)) {
                        try {
                            ((Map<Object, Object>) map).replaceAll((k, x) -> Boolean.FALSE);
                            n += map.size();
                        } catch (UnsupportedOperationException ignored) {
                            // an immutable map is not a setting
                        }
                    }
                } else if (f.getType().getName().endsWith("Config") && f.get(cfg) != null) {
                    n += zeroBooleans(f.get(cfg)); // a config kept as a section of this one's file
                }
            }
        }
        return n;
    }

    private static void save(Object cfg) {
        try {
            Method save;
            try {
                save = cfg.getClass().getMethod("save");
            } catch (NoSuchMethodException e) {
                save = cfg.getClass().getDeclaredMethod("save");
                save.setAccessible(true);
            }
            save.invoke(cfg);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
