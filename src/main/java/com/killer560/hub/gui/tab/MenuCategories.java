package com.killer560.hub.gui.tab;

import com.killer560.hub.util.RemoveFor20;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Option A menu's categories: Home, Dungeons, Mining, Foraging, HUD, Chat, Items, Social, Cosmetics, Misc, then Profiles.
 * Favorites sits after Home in the sidebar but is not a category.
 *
 * <p>The feature tabs are still made by the old category folders ({@link DungeonTab}, {@link HudElementsTab}, ...), which keep every
 * {@code CHEAT_FEATURES_ENABLED} gate; this class only regroups them. Each leaf remembers its old category ({@link #legacyCategory})
 * because category-scoped tooltip keys ("dungeon/mode", "hud elements/scale") use those names.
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

    /** The top-level list: Home, the eight categories, Profiles. */
    public static List<BaseTab> build() {
        LEGACY.clear();
        HomeTab home = new HomeTab();
        ProfilesTab profiles = new ProfilesTab();
        FolderTab general = new GeneralTab();
        FolderTab display = new DisplayTab();
        FolderTab chat = new ChatTab();
        FolderTab social = new SocialTab();
        FolderTab cosmetics = new CosmeticsCategoryTab();
        FolderTab items = new ItemsTab();
        FolderTab hud = new HudElementsTab();
        FolderTab helpers = new HelpersTab();
        FolderTab dungeon = new DungeonTab();
        // Not in a testing jar (RemoveFor20): no Mining or Foraging category, no card.
        List<FolderTab> folders = new ArrayList<>(List.of(general, display, chat, social, cosmetics, items, hud, helpers, dungeon));
        FolderTab mining = RemoveFor20.ACTIVE ? new MiningQolTab() : null;
        FolderTab foraging = RemoveFor20.ACTIVE ? new ForagingTab() : null;
        if (RemoveFor20.ACTIVE) {
            folders.add(mining);
            folders.add(foraging);
        }
        remember(home, home.name);
        remember(profiles, profiles.name);
        for (FolderTab t : folders) {
            remember(t, t.name);
        }

        Map<Class<?>, BaseTab> pool = new LinkedHashMap<>();
        for (FolderTab f : folders) {
            for (BaseTab sub : f.subTabs()) {
                pool.put(sub.getClass(), sub);
            }
        }

        List<BaseTab> dungeons = take(pool, dungeon.subTabs());
        List<BaseTab> miningList = RemoveFor20.ACTIVE ? take(pool, mining.subTabs()) : List.of();
        List<BaseTab> foragingList = RemoveFor20.ACTIVE ? take(pool, foraging.subTabs()) : List.of();
        List<BaseTab> hudList = new ArrayList<>();
        // Gather the HUD tabs; the order they are shown in is the alphabetical one cheatLast gives every category.
        for (Class<?> c : List.of(HealthAndManaBarsTab.class, CustomScoreboardTab.class, StorageOverlayTab.class,
                AbilityCooldownTab.class, QuiverDisplayTab.class, SpringBootsTab.class, LagDisplayTab.class,
                PositionTab.class, RealTimeTab.class, CrosshairTab.class, HidePlayersTab.class, ObjectHiderTab.class,
                GifPlayerTab.class, DvdTab.class)) {
            BaseTab t = pool.remove(c);
            if (t != null) {
                hudList.add(t);
            }
        }
        hudList.addAll(take(pool, hud.subTabs()));
        List<BaseTab> chatList = take(pool, chat.subTabs());
        List<BaseTab> itemsList = take(pool, items.subTabs());
        BaseTab rarity = pool.remove(ItemRarityTab.class);
        if (rarity != null) {
            itemsList.add(rarity);
        }
        List<BaseTab> socialList = take(pool, social.subTabs());
        List<BaseTab> cosmeticsList = take(pool, cosmetics.subTabs());
        List<BaseTab> misc = new ArrayList<>();
        misc.addAll(take(pool, general.subTabs()));
        misc.addAll(take(pool, display.subTabs()));
        misc.addAll(take(pool, helpers.subTabs()));

        List<BaseTab> top = new ArrayList<>();
        top.add(home);
        top.add(new CategoryTab("Dungeons", "⚔", cheatLast(withModules(dungeons, "Dungeons"))));
        if (RemoveFor20.ACTIVE) {
            top.add(new CategoryTab("Mining", "⛏", cheatLast(withModules(miningList, "Mining"))));
            top.add(new CategoryTab("Foraging", "☘", cheatLast(withModules(foragingList, "Foraging"))));
        }
        top.add(new CategoryTab("HUD", "▣", cheatLast(withModules(hudList, "HUD"))));
        top.add(new CategoryTab("Chat", "✉", cheatLast(withModules(chatList, "Chat"))));
        top.add(new CategoryTab("Items", "◆", cheatLast(withModules(itemsList, "Items"))));
        top.add(new CategoryTab("Social", "☺", cheatLast(withModules(socialList, "Social"))));
        top.add(new CategoryTab("Cosmetics", "✦", cheatLast(withModules(cosmeticsList, "Cosmetics"))));
        top.add(new CategoryTab("Misc", "⚙", cheatLast(withModules(misc, "Misc"))));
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

    /** The category name the tab had before the regroup ("Dungeon", "Hud Elements", ...), for category-scoped tooltip keys;
     *  its current category's name for anything newer. */
    public static String legacyCategory(BaseTab tab) {
        String s = LEGACY.get(tab);
        return s != null ? s : category(tab).name;
    }

    private static void remember(BaseTab tab, String category) {
        LEGACY.putIfAbsent(tab, category);
        if (tab instanceof FolderTab f) {
            for (BaseTab sub : f.subTabs()) {
                remember(sub, category);
            }
        }
    }

    private static List<BaseTab> take(Map<Class<?>, BaseTab> pool, List<BaseTab> order) {
        List<BaseTab> out = new ArrayList<>();
        for (BaseTab t : order) {
            if (pool.remove(t.getClass()) != null) {
                out.add(t);
            }
        }
        return out;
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
