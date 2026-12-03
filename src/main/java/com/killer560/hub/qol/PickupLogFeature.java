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
    record Entry(String name, int count, long atMs) {
    }

    private static Map<String, int[]> baseline;
    private static final Map<String, String> NAMES = new HashMap<>();
    private static final LinkedHashMap<String, Entry> LOG = new LinkedHashMap<>();
    private static volatile List<String> lines = List.of();
    private static int changesLogged;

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
            lines = List.of();
            return;
        }
        Map<String, int[]> now = snapshot(client);
        boolean menu = McCompat.screen(client) instanceof AbstractContainerScreen<?>;
        long t = System.currentTimeMillis();
        if (baseline != null && (!menu || cfg.isCountMenuMoves())) {
            diff(baseline, now, t);
        }
        baseline = now;
        expire(cfg, t);
        lines = build(cfg);
    }

    /** Item key -> {count}, and the display name of each key remembered in {@link #NAMES}. */
    private static Map<String, int[]> snapshot(Minecraft client) {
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
        LOG.put(k, new Entry(name, count, now)); // re-inserted last: the newest line goes to the top
        changesLogged++;
    }

    private static void expire(PickupLogConfig cfg, long now) {
        long keep = cfg.getShowForSec() * 1000L;
        for (Iterator<Entry> it = LOG.values().iterator(); it.hasNext(); ) {
            if (now - it.next().atMs() > keep) {
                it.remove();
            }
        }
        if (NAMES.size() > 512) {
            NAMES.clear();
        }
    }

    private static List<String> build(PickupLogConfig cfg) {
        if (LOG.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        List<Map.Entry<String, Entry>> all = new ArrayList<>(LOG.entrySet());
        for (int i = all.size() - 1; i >= 0 && out.size() < cfg.getMaxLines(); i--) {
            Map.Entry<String, Entry> e = all.get(i);
            boolean gained = e.getKey().charAt(0) == '+';
            if (!gained && !cfg.isShowRemoved()) {
                continue;
            }
            out.add((gained ? "§a+" : "§c-") + String.format(java.util.Locale.US, "%,d", e.getValue().count()) + " §r" + e.getValue().name());
        }
        return out;
    }

    /** Clears the log and looks at the inventory afresh. */
    public static void reset() {
        LOG.clear();
        baseline = null;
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
        private List<String> sizedFor;
        private int sizedWidth;

        private List<String> shown() {
            return lines.isEmpty() ? SAMPLE : lines;
        }

        @Override
        public int width() {
            List<String> l = shown();
            if (l != sizedFor) {
                sizedFor = l;
                sizedWidth = Math.max(20, HudText.width(l));
            }
            return sizedWidth;
        }

        @Override
        public int height() {
            return shown().size() * (HudText.ROW + 1);
        }

        @Override
        public boolean isEnabledInSettings() {
            return PickupLogConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            List<String> l = lines;
            if (!isEnabledInSettings() || HudVisibility.hidesHud() || l.isEmpty()) {
                drawn = List.of();
                return;
            }
            HudSeen.markDrawn(id());
            drawn = l;
            Minecraft mc = Minecraft.getInstance();
            int color = PickupLogConfig.getInstance().getTextColor();
            boolean shadow = HudTextStyle.shadow(id(), false);
            for (int i = 0; i < l.size(); i++) {
                graphics.text(mc.font, l.get(i), x, y + i * (HudText.ROW + 1), color, shadow);
            }
        }
    };

    private static volatile List<String> drawn = List.of();

    /** Testkit: the lines the last frame drew (empty when it drew nothing). */
    public static List<String> drawn() {
        return drawn;
    }
}
