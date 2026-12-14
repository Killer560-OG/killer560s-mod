package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Option A menu's categories: Home, Dungeons, Mining, Foraging, HUD, Chat, Items, Social, Cosmetics, Misc, then Profiles.
 * Favorites sits after Home in the sidebar but is not a category.
 *
 * <p>This class names no feature tab but core's two: the cards come from modules ({@code ModuleContext.card}), and a
 * category nobody fills is left out. Each leaf remembers its old category ({@link #legacyCategory}) because
 * category-scoped tooltip keys ("dungeon/mode", "items/mode") use those names.
 *
 * <p>Inside a category legit sections come first, then cheat-only ones, each run alphabetical ({@link #cheatLast}).
 */
public final class MenuCategories {

    private MenuCategories() {
    }

    /** Leaf (or group) tab -> the top-level category name it had before the regroup. */
    private static final Map<BaseTab, String> LEGACY = new IdentityHashMap<>();
    /** Any tab -> the category it is in now, and the group folder (Secrets, Puzzle Solvers) holding it, if any. */
    private static final Map<BaseTab, BaseTab> PARENT = new IdentityHashMap<>();

    public static final String HOME = "Home";
    public static final String PROFILES = "Profiles";

    /** The categories after Home with their sidebar icons. One is shown only while something supplies a card for it. */
    private static final String[][] CATEGORIES = {{"Dungeons", "⚔"}, {"Mining", "⛏"}, {"Foraging", "☘"},
            {"HUD", "▣"}, {"Chat", "✉"}, {"Items", "◆"}, {"Social", "☺"}, {"Cosmetics", "✦"}, {"Misc", "⚙"}};

    /** Category-scoped hover keys still use a card's folder from before the regroup ("general/...", "helpers/mode"). */
    private static final Map<String, String> OLD_FOLDER = Map.of("SoundEffectsTab", "General", "DisplayOptionsTab", "Display",
            "ProfitTrackerTab", "Helpers", "FingerprintScrambleTab", "Helpers");

    /** The top-level list: Home, every category that has a card, Profiles. */
    public static List<BaseTab> build() {
        LEGACY.clear();
        HomeTab home = new HomeTab();
        ProfilesTab profiles = new ProfilesTab();
        remember(home, home.name);
        remember(profiles, profiles.name);
        // Core's own cards.
        Map<String, List<BaseTab>> legacy = new HashMap<>();
        legacy.put("Dungeons", com.killer560.hub.modules.Modules.installed("lib-social") ? List.of(new InteropTab()) : List.of());
        legacy.put("Misc", List.of(new FingerprintScrambleTab(), new ShareExtraDataTab()));

        List<BaseTab> top = new ArrayList<>();
        top.add(home);
        for (String[] c : CATEGORIES) {
            List<BaseTab> cards = withModules(legacy.getOrDefault(c[0], List.of()), c[0]);
            if (!cards.isEmpty()) {
                top.add(new CategoryTab(c[0], c[1], cheatLast(cards)));
            }
        }
        top.add(profiles);
        relink(top);
        return top;
    }

    /** The category's tabs plus the cards modules contribute (ModuleContext.card). */
    private static List<BaseTab> withModules(List<BaseTab> tabs, String category) {
        List<BaseTab> extra = com.killer560.hub.modules.Modules.cards(category);
        if (extra.isEmpty()) {
            return tabs;
        }
        List<BaseTab> out = new ArrayList<>(tabs);
        out.addAll(extra);
        return out;
    }

    /** Re-reads which category and group each tab sits in (after the testing build moved tabs into Untested). */
    public static void relink(List<BaseTab> top) {
        PARENT.clear();
        for (BaseTab t : top) {
            if (t instanceof FolderTab f) {
                for (BaseTab sub : f.subTabs()) {
                    PARENT.put(sub, t);
                    if (sub instanceof FolderTab g) {
                        for (BaseTab leaf : g.subTabs()) {
                            PARENT.put(leaf, sub);
                        }
                    }
                }
            }
        }
    }

    /** The folder directly holding {@code tab} (a category, or the Secrets / Puzzle Solvers group), or null at the top. */
    public static BaseTab parent(BaseTab tab) {
        return PARENT.get(tab);
    }

    /** The top-level entry holding {@code tab} (itself when it is top level). */
    public static BaseTab category(BaseTab tab) {
        BaseTab t = tab;
        BaseTab p;
        while ((p = PARENT.get(t)) != null) {
            t = p;
        }
        return t;
    }

    /** The category name the tab had before the regroup ("Dungeon", "Display", ...), for category-scoped tooltip keys;
     *  its current category's name for anything newer. */
    public static String legacyCategory(BaseTab tab) {
        String s = LEGACY.get(tab);
        if (s != null) {
            return s;
        }
        String old = OLD_FOLDER.get(tab.getClass().getSimpleName());
        if (old != null) {
            return old;
        }
        String now = category(tab).name;
        // The old name, so the "dungeon/..." hover keys answer for a card a module brings.
        return now.equals("Dungeons") ? "Dungeon" : now;
    }

    static void remember(BaseTab tab, String category) {
        LEGACY.putIfAbsent(tab, category);
        if (tab instanceof FolderTab f) {
            for (BaseTab sub : f.subTabs()) {
                remember(sub, category);
            }
        }
    }

    /** The one ordering rule: in a category legit tabs first, then cheat-only, each run alphabetical by display name ignoring case. */
    static List<BaseTab> cheatLast(List<BaseTab> in) {
        List<BaseTab> legit = new ArrayList<>();
        List<BaseTab> cheat = new ArrayList<>();
        for (BaseTab t : in) {
            if (t instanceof FolderTab f && !(t instanceof CategoryTab)) {
                f.replaceSubTabs(cheatLastGroup(f.subTabs()));
            }
            (t.isCheatOnly() ? cheat : legit).add(t);
        }
        legit.sort(BY_NAME);
        cheat.sort(BY_NAME);
        legit.addAll(cheat);
        return legit;
    }

    private static final java.util.Comparator<BaseTab> BY_NAME =
            java.util.Comparator.comparing((BaseTab t) -> t.name.toLowerCase(java.util.Locale.ROOT))
                    .thenComparing(t -> t.name);

    /** A group's sections, the same rule: legit ones alphabetical, then its cheat-only ones (Mining's Crystal Hollows). */
    private static List<BaseTab> cheatLastGroup(List<BaseTab> in) {
        List<BaseTab> out = new ArrayList<>(in);
        out.sort(java.util.Comparator.comparing(BaseTab::isCheatOnly).thenComparing(BY_NAME));
        return out;
    }
}
