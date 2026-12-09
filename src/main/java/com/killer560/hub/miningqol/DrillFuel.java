package com.killer560.hub.miningqol;

import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.util.MiningHooks;
import com.killer560.hub.util.ReaderHooks;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drill Fuel Bar (Mining): the "1,650/3k Drill Fuel" segment Hypixel puts on the action bar while a drill is held, as a bar,
 * and an option to take that segment off the action bar. Registered only by the Mining module.
 */
public final class DrillFuel {

    public static final String HUD_ID = "mining_drillfuel";
    private static final int W = 100;
    private static final int H = 10;
    /** The segment counts as gone this long after the line that carried it. */
    private static final long STALE_MS = 3000L;
    private static final String CODES = "(?:§.)*";
    private static final Pattern READ = Pattern.compile(
            "(?<![§\\d,])" + CODES + "([\\d,.]+[kKmM]?)/([\\d,.]+[kKmM]?)" + CODES + " Drill Fuel");
    private static final Pattern STRIP =
            Pattern.compile(CODES + "[\\d,.]+[kKmM]?/[\\d,.]+[kKmM]?" + CODES + " Drill Fuel");

    private static long cur = -1;
    private static long max = -1;
    private static long seenAtMs;
    private static String label = "";

    private DrillFuel() {
    }

    public static void register() {
        ReaderHooks.ACTION_BAR.add(DrillFuel::onActionBar);
        MiningHooks.hideDrillFuel = () -> MiningQolConfig.getInstance().isDrillFuelHideText();
        MiningHooks.stripDrillFuel = line -> STRIP.matcher(line).replaceAll("");
        com.killer560.hub.hud.HudElementRegistry.register(new Bar());
    }

    private static void onActionBar(String raw) {
        Matcher m = READ.matcher(raw);
        if (!m.find()) return;
        long c = amount(m.group(1));
        long x = amount(m.group(2));
        if (c < 0 || x <= 0) return;
        if (c != cur || x != max) {
            cur = c;
            max = x;
            label = String.format(Locale.US, "%,d/%,d", c, x);
        }
        seenAtMs = System.currentTimeMillis();
    }

    /** "1,650" to 1650, "3k" to 3000, "1.5m" to 1500000; -1 on anything unparsable. Never throws (packet path). */
    static long amount(String s) {
        try {
            char last = Character.toLowerCase(s.charAt(s.length() - 1));
            double mul = last == 'k' ? 1e3 : last == 'm' ? 1e6 : 1;
            String n = mul == 1 ? s : s.substring(0, s.length() - 1);
            return Math.round(Double.parseDouble(n.replace(",", "")) * mul);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static final class Bar extends BasicHud {

        Bar() {
            super(HUD_ID, "Drill Fuel Bar", 10, 60);
        }

        @Override
        public int width() { return W; }

        @Override
        public int height() { return H; }

        @Override
        public boolean isEnabledInSettings() { return MiningQolConfig.getInstance().isDrillFuel(); }

        @Override
        public void render(GuiGraphicsExtractor g, int x, int y) {
            MiningQolConfig cfg = MiningQolConfig.getInstance();
            if (!cfg.isDrillFuel() || HudVisibility.hidesHud()) return;
            boolean preview = HudVisibility.editorOpen();
            boolean live = cur >= 0 && System.currentTimeMillis() - seenAtMs < STALE_MS;
            if (!live && !preview) return;
            if (!preview && !SkyblockGate.allows()) return;
            long c = live ? cur : 1650;
            long m = live ? max : 3000;
            String text = live ? label : "1,650/3,000";
            int fill = (int) Math.round(W * Math.max(0.0, Math.min(1.0, (double) c / m)));
            g.fill(x, y, x + W, y + H, 0xAA000000);
            g.fill(x, y, x + fill, y + H, cfg.getDrillFuelColor());
            var font = Minecraft.getInstance().font;
            g.text(font, text, x + (W - font.width(text)) / 2, y + (H - 8) / 2 + 1, 0xFFFFFFFF, true);
            HudSeen.markDrawn(HUD_ID);
        }
    }
}
