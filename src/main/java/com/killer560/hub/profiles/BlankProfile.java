package com.killer560.hub.profiles;

import com.killer560.hub.util.ModLog;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * "New Blank Profile": every config class at its defaults with every boolean setting in it switched OFF. Configs are found by walking
 * the mod's own *Config classes with a static getInstance(); the values come from a new object of each, never from the live one. Left
 * out: LEFT_AT_DEFAULTS, Skyblock Only and the one-time migration markers (STATE_FIELD), which are set true instead.
 */
public final class BlankProfile {

    private static final Logger LOGGER = ModLog.get("killer560smod-profiles");

    /** Config classes not switched off. HudConfig's file is carried over from the live one (his layout). */
    static final Set<String> LEFT_AT_DEFAULTS = Set.of(
            "com.killer560.hub.hud.HudConfig",
            "com.killer560.hub.proxy.config.ProxyConfig");

    /** Boolean fields that record that a one-time migration ran, not a setting: set TRUE in a blank profile, since false would re-run it and some migrations turn a feature on. */
    static final Pattern STATE_FIELD = Pattern.compile("(?i).*(migrat|defaulted|seeded).*");

    /** Setting file -> its on/off key, for a feature that keeps its switch outside a *Config class. */
    static final Map<String, String> EXTRA_SWITCHES = new java.util.LinkedHashMap<>();

    private BlankProfile() {
    }

    /** A feature switch kept outside a *Config class: a blank profile carries {@code file} over with {@code key} off. */
    public static synchronized void extraSwitch(String file, String key) {
        EXTRA_SWITCHES.put(file, key);
    }

    /** Every {@code com.killer560.hub..*Config} class with a static no-argument {@code getInstance()}, by name. */
    public static List<String> configClassNames() {
        Set<String> names = new TreeSet<>();
        Optional<ModContainer> mod = FabricLoader.getInstance().getModContainer("killer560smod");
        if (mod.isEmpty()) return new ArrayList<>(names);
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

    /** Saves a new object of every config with its switches off: the live objects stay as they are, their files are the caller's to put
     *  back. Client thread (a few saves call their feature). Returns the number of switches written. */
    static int switchEverythingOff() {
        int off = 0;
        for (String name : configClassNames()) {
            if (LEFT_AT_DEFAULTS.contains(name)) continue;
            try {
                Constructor<?> make = Class.forName(name).getDeclaredConstructor();
                make.setAccessible(true);
                Object cfg = make.newInstance();
                off += zeroBooleans(cfg);
                save(cfg);
            } catch (Throwable t) {
                LOGGER.warn("[Profiles] blank profile: could not switch {} off", name, t);
            }
        }
        return off;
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

    private static void save(Object cfg) throws ReflectiveOperationException {
        Method save;
        try {
            save = cfg.getClass().getMethod("save");
        } catch (NoSuchMethodException e) {
            save = cfg.getClass().getDeclaredMethod("save");
            save.setAccessible(true);
        }
        save.invoke(cfg);
    }
}
