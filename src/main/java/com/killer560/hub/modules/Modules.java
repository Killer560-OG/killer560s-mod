package com.killer560.hub.modules;

import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.gui.tab.FolderTab;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The registry of loaded modules and the read side of every table they contribute to. Core tables ask here next to their own
 * rows; with no module registered each read is an empty-list check. Modules can be added and removed while the game runs
 * ({@link #add}, {@link #unregister}); the menu picks the change up at its next build. Design: docs/MODULES.md.
 */
public final class Modules {

    static final Logger LOGGER = ModLog.get("killer560smod-modules");
    public static final String ENTRYPOINT = "killer560smod:module";
    /** The module that always exists. */
    private static final List<String> BUILT_IN = List.of("core");

    private static final List<ModuleContext> LOADED = new CopyOnWriteArrayList<>();
    /** Set once the boot entrypoints ran; a later register/unregister rebuilds the menu (client thread). */
    private static boolean booted;

    private Modules() {
    }

    /** Whether the module is in this jar and registered; for optional features only, never as a way to skip a hard dependency. */
    public static boolean present(String id) {
        if (BUILT_IN.contains(id)) {
            return installed(id);
        }
        for (ModuleContext c : LOADED) {
            if (c.id().equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the module's code is in this jar. A jar the assembler did not write (a dev run) holds everything. */
    public static boolean installed(String id) {
        return Installed.IDS == null || Installed.IDS.contains(id);
    }

    /** False only in a jar assembled from a pick of modules, also a pick that happens to hold every one. */
    public static boolean full() {
        return Installed.IDS == null || Installed.FULL && !Installed.JSON.has("picked");
    }

    /** The module ids in this jar; empty in a jar the assembler did not write. */
    public static java.util.Set<String> installedIds() {
        return Installed.IDS == null ? java.util.Set.of() : Installed.IDS;
    }

    /** The modules this jar was built from a pick of (what the player asked for, without what they pulled in);
     *  every module id when the list is older than picks; empty in a jar the assembler did not write. */
    public static List<String> picked() {
        if (Installed.JSON == null) {
            return List.of();
        }
        if (!(Installed.JSON.get("picked") instanceof com.google.gson.JsonArray a)) {
            return List.copyOf(Installed.IDS);
        }
        List<String> out = new java.util.ArrayList<>();
        a.forEach(e -> out.add(e.getAsString()));
        return out;
    }

    /** The assembler's module list, read on first use. */
    private static final class Installed {
        static final com.google.gson.JsonObject JSON = read();
        static final java.util.Set<String> IDS = JSON == null ? null : JSON.getAsJsonObject("modules").keySet();
        static final boolean FULL = JSON != null && JSON.has("full") && JSON.get("full").getAsBoolean();

        private static com.google.gson.JsonObject read() {
            try (java.io.InputStream in = Modules.class.getResourceAsStream("/" + com.killer560.hub.modules.pack.ModulePack.INSTALLED)) {
                if (in == null) {
                    return null;
                }
                com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(
                        new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                o.getAsJsonObject("modules").keySet();
                return o;
            } catch (java.io.IOException | RuntimeException e) {
                LOGGER.error("Could not read the installed module list; treating every module as installed", e);
                return null;
            }
        }
    }

    /** Registers every {@code killer560smod:module} entrypoint; one that throws is logged and skipped. Called once from the client entrypoint. */
    public static void loadEntrypoints() {
        entries().forEach((id, m) -> {
            if (!LOADED_HERE.contains(id)) {
                register(id, m);
            }
        });
        booted = true;
    }

    private static Map<String, ModModule> entries;

    /** Every module's entry object by id, in entrypoint order, built on first use. One whose class cannot load is logged and left out. */
    private static Map<String, ModModule> entries() {
        if (entries == null) {
            entries = new java.util.LinkedHashMap<>();
            for (EntrypointContainer<ModModule> e : FabricLoader.getInstance().getEntrypointContainers(ENTRYPOINT, ModModule.class)) {
                FeatureGuard.module(e.getDefinition(), () -> {
                    ModModule m = e.getEntrypoint();
                    entries.put(m.id(), m);
                });
            }
        }
        return entries;
    }

    /** Modules {@link #loadHere} already registered, skipped by {@link #loadEntrypoints}. */
    private static final java.util.Set<String> LOADED_HERE = new java.util.HashSet<>();

    /**
     * Registers module {@code id} now, at this point of the boot, when it is in the jar: for a module moved out of legacy
     * whose event handlers must keep their old place against the features registered after it.
     */
    public static void loadHere(String id) {
        ModModule m = entries().get(id);
        if (m != null) {
            LOADED_HERE.add(id);
            register(id, m);
        }
    }

    public static boolean register(String id, ModModule module) {
        INSTANCES.put(id, module);
        return add(id, module::register);
    }

    /** Registered entry objects by id, for {@link #at}. */
    private static final Map<String, ModModule> INSTANCES = new java.util.concurrent.ConcurrentHashMap<>();

    /** Runs module {@code id}'s {@link ModModule#at} step {@code point} when it is registered (a no-op otherwise). */
    public static void at(String id, String point) {
        ModModule m = INSTANCES.get(id);
        if (m != null && present(id)) {
            FeatureGuard.module(id + "." + point, () -> m.at(point));
        }
    }

    /** Runs {@code body} against a fresh context. Replaces an earlier registration of the same id. */
    public static boolean add(String id, Consumer<ModuleContext> body) {
        unregister(id);
        ModuleContext ctx = new ModuleContext(id);
        registering = ctx;
        boolean ok;
        try {
            ok = FeatureGuard.module(id, () -> body.accept(ctx));
        } finally {
            registering = null;
        }
        ctx.close();
        if (ok) {
            LOADED.add(ctx);
            menuChanged();
        } else {
            drop(ctx);
        }
        return ok;
    }

    /** The module whose register() is running: its config classes load there, and their paths must already resolve. */
    private static volatile ModuleContext registering;

    /** Takes a module's rows out again (a module removed in game, or a test). */
    public static void unregister(String id) {
        for (ModuleContext c : LOADED) {
            if (c.id().equals(id)) {
                LOADED.remove(c);
                drop(c);
                menuChanged();
            }
        }
    }

    private static void menuChanged() {
        if (booted) {
            com.killer560.hub.gui.ModScreen.reloadTabs();
        }
    }

    private static void drop(ModuleContext c) {
        c.activities.forEach(Activities::remove);
        c.services.forEach(Services::remove);
        c.keybinds.forEach(com.killer560.hub.gui.ModuleKeybinds::removeExtra);
    }

    // ---- reads by the core tables ------------------------------------------------------------------------------

    /** Whether module {@code id} has a card in the menu. */
    public static boolean hasCard(String id) {
        for (ModuleContext c : LOADED) {
            if (c.id().equals(id)) {
                return !c.cards.isEmpty() || !c.homeCards.isEmpty();
            }
        }
        return false;
    }

    /** Notes on {@code tab} and the tabs inside it which module they are from. */
    private static BaseTab owned(BaseTab tab, String id) {
        tab.module = id;
        tab.sections().forEach(t -> owned(t, id));
        if (tab instanceof FolderTab f) {
            f.subTabs().forEach(t -> owned(t, id));
        }
        return tab;
    }

    /** New tabs for a menu category, built now. */
    public static List<BaseTab> cards(String category) {
        if (LOADED.isEmpty()) {
            return List.of();
        }
        List<BaseTab> out = new ArrayList<>();
        for (ModuleContext c : LOADED) {
            for (var s : c.cards.getOrDefault(category, List.of())) {
                try {
                    out.add(owned(s.get(), c.id()));
                } catch (Throwable t) {
                    LOGGER.error("[{}] card for {} failed to build", c.id(), category, t);
                }
            }
        }
        return out;
    }

    /** Home's cards from modules, by position (HomeTab lists core's). */
    public static void homeCards(Map<Integer, BaseTab> out) {
        for (ModuleContext c : LOADED) {
            c.homeCards.forEach((slot, tab) -> {
                try {
                    out.put(slot, owned(tab.get(), c.id()));
                } catch (Throwable t) {
                    LOGGER.error("[{}] Home card failed to build", c.id(), t);
                }
            });
        }
    }

    /** Runs the contributed config loaders (profile apply); returns how many threw. */
    public static int runConfigLoaders() {
        return run(c -> c.configs, "config reload");
    }

    /** Runs the contributed derived-state refreshers (profile apply); returns how many threw. */
    public static int runDerived() {
        return run(c -> c.derived, "derived refresh");
    }

    private static int run(Function<ModuleContext, List<Runnable>> pick, String what) {
        int failed = 0;
        for (ModuleContext c : LOADED) {
            for (Runnable r : pick.apply(c)) {
                try {
                    r.run();
                } catch (Throwable t) {
                    failed++;
                    LOGGER.warn("[{}] {} failed after applying a profile", c.id(), what, t);
                }
            }
        }
        return failed;
    }

    public static String tooltip(String key) {
        return lookup(key, ModuleContext::tooltips);
    }

    public static String blurb(String tabClassName) {
        return lookup(tabClassName, ModuleContext::blurbs);
    }

    public static String commandOwner(String command) {
        return lookup(command, c -> c.commands);
    }

    /** The folder of the longest module prefix of {@code key} that is longer than {@code minLen} (core's own match), or null. */
    public static String folderFor(String key, int minLen) {
        Map.Entry<String, String> best = longest(registering, key, null, minLen);
        for (ModuleContext c : LOADED) {
            best = longest(c, key, best, minLen);
        }
        return best == null ? null : best.getValue();
    }

    private static Map.Entry<String, String> longest(ModuleContext c, String key, Map.Entry<String, String> best, int minLen) {
        if (c == null) return best;
        for (Map.Entry<String, String> e : c.paths.entrySet()) {
            if (e.getKey().length() > (best == null ? minLen : best.getKey().length()) && key.startsWith(e.getKey())) {
                best = e;
            }
        }
        return best;
    }

    /** Every contributed search alias (typed word -> target), in registration order. */
    public static Map<String, String> aliases() {
        if (LOADED.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> out = new java.util.LinkedHashMap<>();
        LOADED.forEach(c -> out.putAll(c.aliases));
        return out;
    }

    public static Map<String, String> commands() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        LOADED.forEach(c -> out.putAll(c.commands));
        return out;
    }

    public static Map<String, String> blurbs() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        LOADED.forEach(c -> out.putAll(c.blurbs()));
        return out;
    }

    private static String lookup(String key, Function<ModuleContext, Map<String, String>> pick) {
        for (ModuleContext c : LOADED) {
            String v = pick.apply(c).get(key);
            if (v != null) {
                return v;
            }
        }
        return null;
    }
}
