package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The feature set's side of the menu: its category folders regrouped into the menu's categories, its Home cards and its
 * rows in Home's Mod section. Core's {@link MenuCategories}, {@link HomeTab} and {@link HomeMainTab} ask for them through hooks.
 */
public final class LegacyMenu {

    private LegacyMenu() {
    }

    /** Each category's tabs, made by the old folders ({@link DungeonTab}, {@link HudElementsTab}, ...), which keep every
     *  {@code CHEAT_FEATURES_ENABLED} gate; this only regroups them. */
    public static void categories(Map<String, List<BaseTab>> out) {
        FolderTab general = new GeneralTab();
        FolderTab display = new DisplayTab();
        FolderTab chat = new ChatTab();
        FolderTab social = new SocialTab();
        FolderTab cosmetics = new CosmeticsCategoryTab();
        FolderTab items = new ItemsTab();
        FolderTab hud = new HudElementsTab();
        FolderTab helpers = new HelpersTab();
        FolderTab dungeon = new DungeonTab();
        List<FolderTab> folders = List.of(general, display, chat, social, cosmetics, items, hud, helpers, dungeon);
        for (FolderTab t : folders) {
            MenuCategories.remember(t, t.name);
        }

        Map<Class<?>, BaseTab> pool = new LinkedHashMap<>();
        for (FolderTab f : folders) {
            for (BaseTab sub : f.subTabs()) {
                pool.put(sub.getClass(), sub);
            }
        }

        List<BaseTab> dungeons = take(pool, dungeon.subTabs());
        List<BaseTab> hudList = new ArrayList<>();
        // Gather the HUD tabs; the order they are shown in is the alphabetical one cheatLast gives every category.
        for (Class<?> c : List.of(HealthAndManaBarsTab.class, CustomScoreboardTab.class,
                SpringBootsTab.class,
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

        out.put("Dungeons", dungeons);
        out.put("HUD", hudList);
        out.put("Chat", chatList);
        out.put("Items", itemsList);
        out.put("Social", socialList);
        out.put("Cosmetics", cosmeticsList);
        out.put("Misc", misc);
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

    /** Home's feature cards, at their places between core's own ({@link HomeTab} lists every position). */
    public static void homeCards(Map<Integer, BaseTab> cards) {
        cards.put(10, new ClickSoundsTab());
        cards.put(30, new DiscordRpcTab());
        cards.put(40, new AutoUpdateTab());
        // Built as a card, but Home shows Menu Theme as its own row.
        cards.put(50, new MenuThemeTab());
        // Discord Link: link your Discord with a one-time code; named on crash reports.
        cards.put(80, new DiscordLinkTab());
        cards.put(90, new ShareToWebsiteTab());
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            cards.put(110, new StreamerModeTab());
        }
    }

    /** The feature rows of Home's Mod section ({@link HomeMainTab.Rows}). */
    public static List<AbstractWidget> homeRows(int slot, int x, int y, int width) {
        Minecraft mc = Minecraft.getInstance();
        return switch (slot) {
            case 0 -> List.of(SettingsButtonWidget.builder(updateNotifyText(), btn -> {
                        var ucfg = com.killer560.hub.updatecheck.UpdateCheckConfig.getInstance();
                        ucfg.setNotifyOnStart(!ucfg.isNotifyOnStart());
                        ucfg.save();
                        btn.setMessage(updateNotifyText());
                    }).bounds(x, y, width, 20).build());
            // Themed Main Menu switch (also Menu Theme's Main Menu section).
            case 1 -> {
                var themed = com.killer560.hub.gui.UiHooks.mainMenu.themedSwitch(x, y, width);
                yield themed == null ? List.<AbstractWidget>of() : List.of(themed);
            }
            default -> List.of(
                    // The first-launch tour again.
                    SettingsButtonWidget.builder(Component.literal("Replay Intro"), btn ->
                                    com.killer560.hub.intro.IntroLauncher.replay(com.killer560.hub.compat.McCompat.screen(mc)))
                            .bounds(x, y, width, 20).build(),
                    // What's New also opens from here, so it is reachable with the custom title screen off.
                    SettingsButtonWidget.builder(Component.literal("What's New"), btn ->
                                    com.killer560.hub.compat.McCompat.setScreen(mc,
                                            new com.killer560.hub.whatsnew.WhatsNewScreen(com.killer560.hub.compat.McCompat.screen(mc))))
                            .bounds(x, y + 26, width, 20).build());
        };
    }

    private static Component updateNotifyText() {
        return Component.literal("Notify Me Of Updates: "
                + (com.killer560.hub.updatecheck.UpdateCheckConfig.getInstance().isNotifyOnStart() ? "§aON" : "§cOFF"));
    }
}
