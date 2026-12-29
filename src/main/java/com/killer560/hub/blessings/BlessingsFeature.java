package com.killer560.hub.blessings;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McCompat;

/**
 * Dungeon Blessings tracker - the run's Power/Time/Wisdom/Stone/Life levels on a movable HUD. Default OFF
 * ({@link BlessingsConfig}). Parsing is {@link BlessingTracker}; one HUD line per enabled blessing, levels only; reset
 * on world change.
 */
public final class BlessingsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-blessings");

    public static final HudElement HUD = new BlessingsHud();

    private static Object lastLevel = null;

    private BlessingsFeature() {
    }

    public static void register() {
        BlessingsConfig.getInstance();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BlessingsFeature.tick", BlessingsFeature::tick));
        LOGGER.debug("[Blessings] Registered (HUD default OFF)");
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            BlessingTracker.reset();
        }
    }

    /** "Power: 12" / "Power XII". */
    private static String lineFor(Blessing blessing, int level, BlessingsConfig cfg) {
        return cfg.isRomanNumerals()
                ? blessing.displayName() + " " + Blessing.toRoman(level)
                : blessing.displayName() + ": " + level;
    }

    /** Movable/scalable in the HUD editor; drawn by {@code hud/HudInGameRenderer} (its id is in
     *  {@code UNDRAWN_ELEMENT_IDS}). */
    private static final class BlessingsHud extends BasicHud {
        BlessingsHud() {
            // Free row in the x=10 column: 100/140/160/180/200/220/280/300/320/340 are taken by other elements.
            super("blessings", "Blessings", 10, 360);
        }


        /** Editor preview values, the {@code getEditText} sample set. */
        private static final int[] EXAMPLE = {29, 5, 11, 10, 36};

        @Override
        public int width() {
            // The drawn lines only.
            return lines().isEmpty() ? 1 : rowsWidth;
        }

        @Override
        public int height() {
            return com.killer560.hub.hud.HudText.height(lines().size(), 9);
        }

        private record Row(String text, int color) {
        }

        private static final Blessing[] ALL = Blessing.values();
        /** What the rows show: each blessing's level (-1 hidden) and color, then Roman Numerals and the font. */
        private static final int[] NOW = new int[ALL.length * 2 + 2];
        private static int[] built;
        private static java.util.List<Row> rows;
        private static int rowsWidth;

        /** The rows render() draws; render() and the box both read it. Built again only when what they show changed. */
        private static java.util.List<Row> lines() {
            Minecraft client = Minecraft.getInstance();
            BlessingsConfig cfg = BlessingsConfig.getInstance();
            boolean editor = McCompat.screen(client) instanceof HudEditorScreen;
            if (!editor && !cfg.isHudEnabled()) {
                return java.util.List.of();
            }
            // Boss Only: the floor's boss room (any floor), latched by the map's boss detection until the next run.
            if (!editor && cfg.isBossOnly() && !com.killer560.hub.dungeon.DungeonModel.isInBoss()) {
                return java.util.List.of();
            }
            // A shown blessing keeps its line at level 0, so only draw inside a dungeon.
            if (!editor && !com.killer560.hub.secrets.DungeonState.isInDungeon()) {
                return java.util.List.of();
            }
            for (int i = 0; i < ALL.length; i++) {
                NOW[i * 2] = !cfg.isShown(ALL[i]) ? -1 : editor ? EXAMPLE[i] : BlessingTracker.level(ALL[i]);
                NOW[i * 2 + 1] = cfg.getColor(ALL[i]);
            }
            NOW[NOW.length - 2] = cfg.isRomanNumerals() ? 1 : 0;
            NOW[NOW.length - 1] = com.killer560.hub.gui.UiHooks.fontVersion.getAsInt();
            if (java.util.Arrays.equals(NOW, built)) {
                return rows;
            }
            built = NOW.clone();
            rows = new java.util.ArrayList<>();
            rowsWidth = 1;
            for (int i = 0; i < ALL.length; i++) {
                if (NOW[i * 2] >= 0) {
                    String text = lineFor(ALL[i], NOW[i * 2], cfg);
                    rows.add(new Row(text, NOW[i * 2 + 1]));
                    rowsWidth = Math.max(rowsWidth, client.font.width(text));
                }
            }
            return rows;
        }

        @Override
        public boolean isEnabledInSettings() {
            // Setting only - being in a dungeon is what the draw stamp in render() below reports.
            return BlessingsConfig.getInstance().isHudEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            Minecraft client = Minecraft.getInstance();
            int row = 0;
            for (Row line : lines()) {
                graphics.text(client.font, line.text(), x, y + row * 9, 0xFF000000 | line.color(), true);
                row++;
            }
            if (row > 0) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
