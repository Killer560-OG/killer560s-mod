package com.killer560.hub.modules;

import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.util.ModPaths;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What a module may add to core's tables. Each method puts one row where the old central table keeps its own, and core
 * reads both. Only valid while {@link ModModule#register} runs (or {@link Modules#add}); later calls are ignored.
 */
public final class ModuleContext {

    /** The menu categories a card can join (their names in MenuCategories). */
    public static final List<String> CATEGORIES = com.killer560.hub.modules.pack.ModuleSet.CATEGORIES;

    private final String id;
    private boolean open = true;
    final Map<String, List<Supplier<BaseTab>>> cards = new LinkedHashMap<>();
    final Map<Integer, Supplier<BaseTab>> homeCards = new LinkedHashMap<>();
    final List<Runnable> configs = new ArrayList<>();
    final List<Runnable> derived = new ArrayList<>();
    private final Map<String, String> tooltips = new LinkedHashMap<>();
    private final Map<String, String> blurbs = new LinkedHashMap<>();
    final Map<String, String> aliases = new LinkedHashMap<>();
    final Map<String, String> commands = new LinkedHashMap<>();
    final Map<String, String> paths = new LinkedHashMap<>();
    final List<String> activities = new ArrayList<>();
    final List<Class<?>> services = new ArrayList<>();
    final List<String> keybinds = new ArrayList<>();

    private boolean menuFile;

    /** The module has {@code assets/killer560smod/modules/<id>/menu.json} ({"tooltips": {key: text}, "blurbs": {TabClass: text}}); read on first lookup, never at boot. */
    public void menuFile() {
        menuFile = true;
    }

    synchronized Map<String, String> tooltips() {
        readMenuFile();
        return tooltips;
    }

    synchronized Map<String, String> blurbs() {
        readMenuFile();
        return blurbs;
    }

    private void readMenuFile() {
        if (!menuFile) {
            return;
        }
        menuFile = false;
        try (java.io.InputStream in = ModuleContext.class.getResourceAsStream("/assets/killer560smod/modules/" + id + "/menu.json")) {
            if (in == null) {
                throw new java.io.IOException("missing");
            }
            com.google.gson.JsonObject o = com.google.gson.JsonParser.parseReader(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            o.getAsJsonObject("tooltips").entrySet().forEach(e -> tooltips.putIfAbsent(e.getKey(), e.getValue().getAsString()));
            o.getAsJsonObject("blurbs").entrySet().forEach(e -> blurbs.putIfAbsent(e.getKey(), e.getValue().getAsString()));
        } catch (Exception e) {
            Modules.LOGGER.warn("[{}] menu.json unreadable: {}", id, e.toString());
        }
    }

    ModuleContext(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    void close() {
        open = false;
    }

    private boolean ok() {
        if (!open) {
            Modules.LOGGER.warn("[{}] ModuleContext used after register() returned; ignored", id);
        }
        return open;
    }

    /** A card in a menu category; {@code tab} is called on every menu build. Cheat-only cards go in the cheat block by themselves. */
    public void card(String category, Supplier<BaseTab> tab) {
        if (!ok()) {
            return;
        }
        if (!CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("unknown menu category " + category);
        }
        cards.computeIfAbsent(category, k -> new ArrayList<>()).add(tab);
    }

    /** A card on Home at {@code slot} (HomeTab lists every position). */
    public void homeCard(int slot, Supplier<BaseTab> tab) {
        if (ok()) {
            homeCards.put(slot, tab);
        }
    }

    /** A config's {@code load()}, run when a profile is applied (what ProfileManager.reloadConfigsOnly does for core's list). */
    public void config(Runnable load) {
        if (ok()) {
            configs.add(load);
        }
    }

    /** State derived from config that a profile apply must rebuild (ProfileManager.refreshDerivedState). */
    public void derived(Runnable refresh) {
        if (ok()) {
            derived.add(refresh);
        }
    }

    /** A hover text for the row label (same keys as SettingTooltipsData: the label, or "tab/label"). */
    public void tooltip(String key, String text) {
        if (ok()) {
            tooltips.put(key.trim().toLowerCase(java.util.Locale.ROOT), text);
        }
    }

    /** The card blurb for the tab class's simple name (CardBlurbsData). */
    public void blurb(String tabClassName, String text) {
        if (ok()) {
            blurbs.put(tabClassName, text);
        }
    }

    /** A word players type that should find {@code target} (SearchAliases). */
    public void searchAlias(String typed, String target) {
        if (ok()) {
            aliases.put(typed.toLowerCase(java.util.Locale.ROOT), target.toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** The owner card (tab class simple name) of a root command (SearchCommands.BY_COMMAND), or of every command whose handler is in package {@code command} (BY_PACKAGE). */
    public void searchCommand(String command, String ownerTab) {
        if (ok()) {
            commands.put(command, ownerTab);
        }
    }

    /** A config file prefix (with or without "killer560smod-") and its folder under config/killer560 (ModPaths.TABLE); register before the module's config class loads. */
    public void path(String prefix, String folder) {
        if (ok()) {
            paths.put(prefix.startsWith(ModPaths.PREFIX) ? prefix.substring(ModPaths.PREFIX.length()) : prefix, folder);
        }
    }

    /** A feature folded into another tab that keeps a toggle key of its own (ModuleKeybinds.EXTRAS). */
    public void keybindExtra(String tabId, String name, String label, BooleanSupplier on, Consumer<Boolean> set, Runnable save) {
        if (ok()) {
            com.killer560.hub.gui.ModuleKeybinds.addExtra(id, tabId, name, label, on, set, save);
            keybinds.add(tabId);
        }
    }

    /** Answers {@link Activities#isRunning(String)} and {@link Activities#stop(String)} for {@code activityId}. */
    public void activity(String activityId, BooleanSupplier busy, Runnable stop) {
        if (ok()) {
            Activities.register(activityId, busy, stop);
            activities.add(activityId);
        }
    }

    /** The same for one that also holds his movement keys and has a name for chat lines. */
    public void activity(String activityId, BooleanSupplier busy, BooleanSupplier driving,
                         java.util.function.Supplier<String> label, Consumer<String> stop) {
        if (ok()) {
            Activities.register(activityId, busy, driving, label, stop);
            activities.add(activityId);
        }
    }

    /** Provides {@code impl} for {@link Services#get(Class)}. */
    public <T> void service(Class<T> type, T impl) {
        if (ok()) {
            Services.put(type, impl);
            services.add(type);
        }
    }
}
