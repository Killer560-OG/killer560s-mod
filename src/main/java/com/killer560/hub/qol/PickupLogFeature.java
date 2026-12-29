package com.killer560.hub.qol;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudTextStyle;
import com.killer560.hub.hud.HudVisibility;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.scoreboard.ScoreboardData;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ItemNbt;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Item Pickup Log: a HUD of what came into and went out of your inventory in the last few
 * seconds - "+5 Enchanted Coal", "-1 Aspect of the End" - read by comparing the 36 inventory slots every tick. The same
 * item gained again while its line is still up adds to that line and keeps it up.
 *
 * <p>While a menu (any container screen, your own inventory included) is open the changes are taken in silently unless
 * Count Menu Moves is on, because moving items between a chest and your inventory is not picking anything up. A world
 * change starts from a fresh look at the inventory, so a lobby's inventory reload never shows. Display only.
 */
public final class PickupLogFeature {

    /** One line of the log: the item, how many, and when it last changed. */
    record Entry(String key, String name, int count, long atMs) {
    }

    private static Map<String, int[]> baseline;
    private static final Map<String, String> NAMES = new HashMap<>();
    private static final LinkedHashMap<String, Entry> LOG = new LinkedHashMap<>();
    private static volatile List<String> lines = List.of();
    /** One stack of each item key, copied once when first seen with Show Item Icon on. */
    private static final Map<String, ItemStack> ICONS = new HashMap<>();
    /** The picture of each of {@link #lines}, in the same order; empty while Show Item Icon is off. */
    private static List<ItemStack> icons = List.of();
    private static int changesLogged;
    /** The log or a setting the lines read changed since {@link #lines} was built. */
    private static boolean stale;
    private static int builtMax;
    private static boolean builtRemoved;
    private static boolean builtIcon;
    private static boolean builtHideName;

    private PickupLogFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PickupLogFeature.tick",
                FeatureBits.register("Item Pickup Log tick", () -> PickupLogConfig.getInstance().isEnabledRaw()),
                PickupLogFeature::tick));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> baseline = null);
    }

    private static void tick(Minecraft client) {
        PickupLogConfig cfg = PickupLogConfig.getInstance();
        if (!cfg.isEnabled() || client.player == null) {
            baseline = null;
            LOG.clear();
            stale = false;
            lines = List.of();
            return;
        }
        Map<String, int[]> now = snapshot(client, cfg.isShowIcon());
        boolean menu = McCompat.screen(client) instanceof AbstractContainerScreen<?>;
        long t = System.currentTimeMillis();
        if (baseline != null && (!menu || cfg.isCountMenuMoves())) {
            diff(baseline, now, t);
        }
        baseline = now;
        expire(cfg, t);
        if (stale || builtMax != cfg.getMaxLines() || builtRemoved != cfg.isShowRemoved()
                || builtIcon != cfg.isShowIcon() || builtHideName != cfg.isHideName()) {
            stale = false;
            builtMax = cfg.getMaxLines();
            builtRemoved = cfg.isShowRemoved();
            builtIcon = cfg.isShowIcon();
            builtHideName = cfg.isHideName();
            lines = build(cfg);
        }
    }

    /** Item key -> {count}, and the display name of each key remembered in {@link #NAMES}. */
    private static Map<String, int[]> snapshot(Minecraft client, boolean withIcons) {
        Map<String, int[]> out = new HashMap<>();
        var inv = client.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            String key = key(stack);
            out.computeIfAbsent(key, k -> new int[1])[0] += stack.getCount();
            if (!NAMES.containsKey(key)) {
                NAMES.put(key, ScoreboardData.formatted(stack.getHoverName(), true));
            }
            if (withIcons && !ICONS.containsKey(key)) {
                ICONS.put(key, stack.copyWithCount(1));
            }
        }
        return out;
    }

    /** The Skyblock id when the item has one, else the vanilla item and its shown name. */
    static String key(ItemStack stack) {
        String id = ItemKeys.id(ItemNbt.view(stack));
        if (id != null) {
            return id;
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()) + "|" + stack.getHoverName().getString();
    }

    static void diff(Map<String, int[]> before, Map<String, int[]> after, long now) {
        for (Map.Entry<String, int[]> e : after.entrySet()) {
            int[] old = before.get(e.getKey());
            int d = e.getValue()[0] - (old == null ? 0 : old[0]);
            if (d != 0) {
                add(e.getKey(), d, now);
            }
        }
        for (Map.Entry<String, int[]> e : before.entrySet()) {
            if (!after.containsKey(e.getKey())) {
                add(e.getKey(), -e.getValue()[0], now);
            }
        }
    }

    /** Adds {@code delta} of {@code key} to its gained or lost line. Package-private for a harness. */
    static void add(String key, int delta, long now) {
        String k = (delta > 0 ? "+" : "-") + key;
        Entry old = LOG.remove(k);
        int count = Math.abs(delta) + (old == null ? 0 : old.count());
        String name = NAMES.getOrDefault(key, key);
        LOG.put(k, new Entry(key, name, count, now)); // re-inserted last: the newest line goes to the top
        stale = true;
        changesLogged++;
    }

    private static void expire(PickupLogConfig cfg, long now) {
        long keep = cfg.getShowForSec() * 1000L;
        for (Iterator<Entry> it = LOG.values().iterator(); it.hasNext(); ) {
            if (now - it.next().atMs() > keep) {
                it.remove();
                stale = true;
            }
        }
        if (NAMES.size() > 512) {
            NAMES.clear();
            ICONS.clear();
        }
    }

    private static List<String> build(PickupLogConfig cfg) {
        if (LOG.isEmpty()) {
            icons = List.of();
            return List.of();
        }
        List<String> out = new ArrayList<>();
        List<ItemStack> pictures = cfg.isShowIcon() ? new ArrayList<>() : null;
        boolean named = pictures == null || !cfg.isHideName();
        List<Map.Entry<String, Entry>> all = new ArrayList<>(LOG.entrySet());
        for (int i = all.size() - 1; i >= 0 && out.size() < cfg.getMaxLines(); i--) {
            Map.Entry<String, Entry> e = all.get(i);
            boolean gained = e.getKey().charAt(0) == '+';
            if (!gained && !cfg.isShowRemoved()) {
                continue;
            }
            out.add((gained ? "§a+" : "§c-") + String.format(java.util.Locale.US, "%,d", e.getValue().count())
                    + (named ? " §r" + e.getValue().name() : ""));
            if (pictures != null) {
                pictures.add(ICONS.getOrDefault(e.getValue().key(), ItemStack.EMPTY));
            }
        }
        icons = pictures == null ? List.of() : pictures;
        return out;
    }

    /** Clears the log and looks at the inventory afresh. */
    public static void reset() {
        LOG.clear();
        baseline = null;
        stale = false;
        lines = List.of();
    }

    /** Testkit: item changes logged since the game started. */
    public static int changesLogged() {
        return changesLogged;
    }

    public static List<String> lines() {
        return lines;
    }

    /** The HUD: the lines above, one per row, in the chosen text color; the HUD editor sizes it by a sample when empty. */
    public static final HudElement HUD = new BasicHud("qol_pickup_log", "Item Pickup Log", 10, 170) {
        private static final List<String> SAMPLE = List.of("§a+64 §r§aEnchanted Coal", "§c-1 §r§9Aspect of the End");
        private static final List<String> SAMPLE_COUNTS = List.of("§a+64", "§c-1");
        private static final int ICON = 16;
        private static final int ICON_ROW = ICON + 1;
        private List<ItemStack> sampleIcons;
        private List<String> sizedFor;
        private boolean sizedIcons;
        private int sizedWidth;

        private List<String> shown() {
            if (!lines.isEmpty()) {
                return lines;
            }
            PickupLogConfig cfg = PickupLogConfig.getInstance();
            return cfg.isShowIcon() && cfg.isHideName() ? SAMPLE_COUNTS : SAMPLE;
        }

        @Override
        public int width() {
            List<String> l = shown();
            boolean withIcons = PickupLogConfig.getInstance().isShowIcon();
            if (l != sizedFor || withIcons != sizedIcons) {
                sizedFor = l;
                sizedIcons = withIcons;
                sizedWidth = Math.max(20, HudText.width(l) + (withIcons ? ICON + 2 : 0));
            }
            return sizedWidth;
        }

        @Override
        public int height() {
            return shown().size() * (PickupLogConfig.getInstance().isShowIcon() ? ICON_ROW : HudText.ROW + 1);
        }

        @Override
        public boolean isEnabledInSettings() {
            return PickupLogConfig.getInstance().isEnabled();
        }

        /** The editor's two sample pictures, made on first draw (item components are not bound at boot). */
        private List<ItemStack> sample() {
            if (sampleIcons == null) {
                sampleIcons = List.of(new ItemStack(Items.COAL), new ItemStack(Items.DIAMOND_SWORD));
            }
            return sampleIcons;
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            boolean editor = HudVisibility.editorOpen();
            List<String> l = editor ? shown() : lines;
            if (!editor && (!isEnabledInSettings() || HudVisibility.hidesHud() || l.isEmpty())) {
                drawn = List.of();
                drawnIcons = List.of();
                return;
            }
            PickupLogConfig cfg = PickupLogConfig.getInstance();
            List<ItemStack> pictures = !cfg.isShowIcon() ? List.of() : lines.isEmpty() ? sample() : icons;
            if (!editor) {
                HudSeen.markDrawn(id());
                drawn = l;
                drawnIcons = pictures;
            }
            Minecraft mc = Minecraft.getInstance();
            int color = cfg.getTextColor();
            boolean shadow = HudTextStyle.shadow(id(), false);
            boolean withIcons = cfg.isShowIcon();
            int pitch = withIcons ? ICON_ROW : HudText.ROW + 1;
            int textX = withIcons ? x + ICON + 2 : x;
            int textY = withIcons ? y + (ICON - 8) / 2 : y;
            for (int i = 0; i < l.size(); i++) {
                if (i < pictures.size()) {
                    graphics.item(pictures.get(i), x, y + i * pitch);
                }
                graphics.text(mc.font, l.get(i), textX, textY + i * pitch, color, shadow);
            }
        }
    };

    private static volatile List<String> drawn = List.of();
    private static volatile List<ItemStack> drawnIcons = List.of();

    /** Testkit: the pictures the last frame drew. */
    public static List<ItemStack> drawnIcons() {
        return drawnIcons;
    }

    /** Testkit: the lines the last frame drew (empty when it drew nothing). */
    public static List<String> drawn() {
        return drawn;
    }
}
