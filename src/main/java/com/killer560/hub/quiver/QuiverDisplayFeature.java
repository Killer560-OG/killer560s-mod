package com.killer560.hub.quiver;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.compat.McCompat;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Quiver arrow-count display: scans the player's hotbar, inventory and off hand each tick for a Feather- or Arrow-type item carrying the
 * "Arrows Remaining: N" lore line.
 */
public final class QuiverDisplayFeature {

    private static final Pattern ARROWS_REMAINING = Pattern.compile("^Arrows Remaining: ([\\d,]+)$");

    private static String cachedName = null;
    private static String cachedCount = null;
    /** The last count a quiver stack showed, or -1: Hypixel shows that stack only while a bow is held. */
    private static int lastSeen = -1;
    /** True once the low-arrow alert fired for this dip; re-armed when the count is back at or above the threshold. */
    private static boolean alertLatched = false;
    /** Alerts fired since launch, and the last title shown - read by the testkit. */
    private static int alertsFired = 0;
    private static String lastAlertTitle = null;

    private QuiverDisplayFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("QuiverDisplayFeature.tick", com.killer560.hub.util.FeatureBits.register("Quiver Display tick", () -> QuiverDisplayConfig.getInstance().isEnabledRaw()), QuiverDisplayFeature::tick));
    }

    private static void tick(Minecraft client) {
        if (!QuiverDisplayConfig.getInstance().isEnabled() || client.player == null) return;
        Player player = client.player;
        ItemStack found = null;
        String count = null;
        // 36-slot hotbar+main-inventory bound; the first feather/arrow that carries the "Arrows Remaining" line wins, so a plain Feather earlier in the bag does not hide the quiver.
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (isQuiverItem(stack)) {
                count = readArrowsRemaining(stack);
                if (count != null) {
                    found = stack;
                    break;
                }
            }
        }
        if (found == null && isQuiverItem(player.getOffhandItem())) {
            count = readArrowsRemaining(player.getOffhandItem());
            if (count != null) {
                found = player.getOffhandItem();
            }
        }
        if (found == null) {
            cachedName = null;
            cachedCount = null;
            return;
        }
        // Only rebuild the name string when the count moved; the HUD text is cached on these two references.
        if (cachedName == null || !count.equals(cachedCount)) {
            cachedName = found.getHoverName().getString();
        }
        if (!count.equals(cachedCount)) {
            cachedCount = count;
            lastSeen = parse(count);
        }
        checkLowAlert(client, count);
    }

    /** Fires the low-arrow alert once each time the count drops below the threshold. */
    static void checkLowAlert(Minecraft client, String countText) {
        QuiverDisplayConfig cfg = QuiverDisplayConfig.getInstance();
        int count = parse(countText);
        if (count < 0 || count >= cfg.getAlertThreshold()) {
            alertLatched = false;
            return;
        }
        if (!cfg.isAlertEnabled() || alertLatched) return;
        alertLatched = true;
        alertsFired++;
        String text = cfg.getAlertText().replace("{count}", countText).replace('&', '§');
        lastAlertTitle = text;
        if (client.gui != null && !text.isBlank()) {
            McCompat.setTimes(client, 0, 40, 10);
            McCompat.setTitle(client, Component.literal(text));
        }
        if (cfg.isAlertSound()) {
            // forUI(SoundEvent, float pitch, float volume) - the call Leap Counter's alert makes.
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.0f));
        }
    }

    public static int alertsFired() { return alertsFired; }

    public static String lastAlertTitle() { return lastAlertTitle; }

    /** The arrows your quiver stack says it holds, else the last count one showed, or -1 when none was ever seen. */
    public static int arrowCount(Player player) {
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            String text = isQuiverItem(stack) ? readArrowsRemaining(stack) : null;
            if (text != null) {
                lastSeen = parse(text);
                break;
            }
        }
        return lastSeen;
    }

    /** The lore's count, or -1 past int range (the regex bounds only the digits). */
    private static int parse(String text) {
        try {
            return Integer.parseInt(text.replace(",", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void resetForTest() {
        lastSeen = -1;
    }

    private static boolean isQuiverItem(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(Items.FEATHER) || stack.is(Items.ARROW));
    }

    private static String readArrowsRemaining(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) return null;
        for (Component line : lore.lines()) {
            Matcher matcher = ARROWS_REMAINING.matcher(line.getString());
            if (matcher.matches()) return matcher.group(1);
        }
        return null;
    }

    public static final class QuiverHudElement extends BasicHud {
        public QuiverHudElement() {
            super("quiver_display", "Quiver Display", 10, 420);
        }

        @Override
        public int width() {
            // The drawn text's width; 150 before the quiver has been read.
            String text = text();
            if (text == null) return 150;
            if (text != widthText) {
                widthText = text;
                widthPx = Minecraft.getInstance().font.width(text);
            }
            return widthPx;
        }

        private static String widthText = null;
        private static int widthPx = 0;
        private static String builtText = null;
        private static String builtName = null;
        private static String builtCount = null;
        private static boolean builtShowName = false;

        @Override
        public int height() { return com.killer560.hub.hud.HudText.ROW; }

        /** What render() draws, or null before the quiver count is known. */
        private static String text() {
            if (cachedCount == null) return null;
            // Plain text, drawn in the Text Color setting (formatting codes would override it). Rebuilt only
            // when the name, count or Show Item Name changed, so the per-frame path allocates nothing.
            boolean showName = QuiverDisplayConfig.getInstance().isShowName();
            String name = cachedName;
            String count = cachedCount;
            if (builtText == null || name != builtName || count != builtCount || showName != builtShowName) {
                builtText = (showName && name != null
                        ? net.minecraft.ChatFormatting.stripFormatting(name) + " x" : "x") + count;
                builtName = name;
                builtCount = count;
                builtShowName = showName;
            }
            return builtText;
        }

        @Override
        public boolean isEnabledInSettings() { return QuiverDisplayConfig.getInstance().isEnabled(); }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            if (!QuiverDisplayConfig.getInstance().isEnabled() || HudVisibility.hidesHud()
                    || cachedCount == null) {
                return;
            }
            String text = text();
            HudSeen.markDrawn(id());
            graphics.text(Minecraft.getInstance().font, text, x, y, QuiverDisplayConfig.getInstance().getTextColor(), false);
        }
    }
}
