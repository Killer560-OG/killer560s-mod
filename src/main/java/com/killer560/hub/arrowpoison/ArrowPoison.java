package com.killer560.hub.arrowpoison;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BowItem;
import org.slf4j.Logger;

/**
 * Arrow Poison: the Twilight and Toxic Arrow Poisons you carry as a HUD line, and a warning when you take out a bow with few
 * or none left. Hypixel says nothing when they run out, so the stacks are counted.
 */
public final class ArrowPoison {

    public static final String[] KINDS = {"Twilight and Toxic", "Twilight", "Toxic"};
    private static final int BOTH = 0, TWILIGHT = 1, TOXIC = 2;

    public static final IslandConfig CFG = IslandConfig.of("arrowpoison", "settings")
            .flag("dungeonsOnly", true)
            .num("kind", BOTH, BOTH, TOXIC)
            .flag("warn", true)
            .num("warnBelow", 32, 1, 256)
            .flag("sound", true)
            .num("color", 0, Integer.MIN_VALUE, Integer.MAX_VALUE);

    private static final Logger LOGGER = ModLog.get("killer560smod-arrowpoison");
    private static final int COUNT_EVERY_TICKS = 10;
    private static final int FINE = 0, LOW = 1, NONE = 2;

    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static int ticks, twilight = -1, toxic = -1;
    /** The HUD line, "" while nothing is counted. */
    private static String text = "";
    private static boolean bowOut;
    private static int slot;
    /** The worst state warned about since there was enough: each is said once a run. */
    private static int warned;

    private ArrowPoison() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ArrowPoison.tick",
                FeatureBits.register("Arrow Poison", CFG::isEnabledRaw), ArrowPoison::tick));
        HudElementRegistry.register(new Hud());
    }

    private static void tick(Minecraft mc) {
        if (mc.player == null || !CFG.isEnabled() || !SkyblockGate.isOnSkyblock()
                || CFG.on("dungeonsOnly") && !DungeonState.isInDungeon()) {
            text = "";
            twilight = toxic = -1;
            bowOut = false;
            return;
        }
        if (RUN.newRun(mc.level)) {
            warned = FINE;
        }
        Inventory inv = mc.player.getInventory();
        boolean bow = mc.player.getMainHandItem().getItem() instanceof BowItem;
        boolean takenOut = bow && (!bowOut || slot != inv.getSelectedSlot());
        bowOut = bow;
        slot = inv.getSelectedSlot();
        if (takenOut || text.isEmpty() || ++ticks % COUNT_EVERY_TICKS == 0) {
            count(inv, takenOut);
        }
    }

    private static void count(Inventory inv, boolean takenOut) {
        int kind = CFG.num("kind");
        int tw = kind == TOXIC ? -1 : ItemNbt.count(inv, "TWILIGHT_ARROW_POISON");
        int tx = kind == TWILIGHT ? -1 : ItemNbt.count(inv, "TOXIC_ARROW_POISON");
        if (tw != twilight || tx != toxic) {
            twilight = tw;
            toxic = tx;
            text = kind == TWILIGHT ? "Twilight " + tw : kind == TOXIC ? "Toxic " + tx : "Twilight " + tw + "  Toxic " + tx;
        }
        int left = Math.max(0, tw) + Math.max(0, tx);
        int state = left == 0 ? NONE : left < CFG.num("warnBelow") ? LOW : FINE;
        if (state < warned) {
            warned = state;
        } else if (state > warned && takenOut && CFG.on("warn")) {
            warned = state;
            LOGGER.info("[ArrowPoison] bow taken out with {}", text);
            Alerts.showTitle(ModChat.bad(state == NONE ? "No Arrow Poison!" : "Low Arrow Poison!"), ModChat.text(text), 0, 40, 10);
            if (CFG.on("sound")) {
                Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.0f);
            }
        }
    }

    /** The color the HUD line is drawn in: the one picked, else the theme's. */
    public static int color() {
        int picked = CFG.num("color");
        return picked == 0 ? ThemeAccent.light(0xFF000000 | ModChat.LIGHT_ORANGE) : picked;
    }

    /** What the HUD shows now (for the testkit). */
    public static String shown() {
        return text;
    }

    private static final class Hud extends BasicHud {

        Hud() {
            super("arrow_poison", "Arrow Poison", 10, 430);
        }

        private static String line() {
            return text.isEmpty() && HudVisibility.editorOpen() ? "Twilight 64  Toxic 64" : text;
        }

        @Override
        public int width() {
            return Math.max(1, Minecraft.getInstance().font.width(line()));
        }

        @Override
        public int height() {
            return HudText.ROW;
        }

        @Override
        public boolean isEnabledInSettings() {
            return CFG.isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            String s = line();
            if (!s.isEmpty()) {
                graphics.text(Minecraft.getInstance().font, s, x, y, color(), true);
                HudSeen.markDrawn(id());
            }
        }
    }
}
