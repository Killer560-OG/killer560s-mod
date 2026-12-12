package com.killer560.hub.speedmeter;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;

/**
 * Speed Meter: a movable HUD with your horizontal speed in blocks per second, read from where the client says you
 * stood at the end of each tick, an optional graph of the last three seconds and an airtime counter (ticks since you
 * last stood on the ground). It only reads; it never touches movement. Everything is worked out once per tick, so a
 * frame only draws the cached text and bars.
 */
public final class SpeedMeterFeature {

    public static final String ELEMENT_ID = "speed_meter";
    static final int SAMPLES = 60;
    static final int GRAPH_H = 20;
    private static final int COL_W = 2;
    /** A move this long in one tick is a teleport (etherwarp, warp), not a speed. */
    private static final double JUMP = 5.0;
    /** The graph's top is never below this, so a walk does not fill it. */
    private static final double MIN_TOP = 10.0;

    private static final float[] samples = new float[SAMPLES];
    private static final int[] bars = new int[SAMPLES];
    private static int head;
    private static boolean havePrev;
    private static double lastX;
    private static double lastZ;
    private static Object lastLevel;
    private static double speed;
    private static int airTicks;
    private static int shownHundredths = -1;
    private static String speedText = "Speed: 0.00 b/s";
    private static int shownAir = -1;
    private static String airText = "Air: 0 ticks";

    private SpeedMeterFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SpeedMeterFeature.tick", SpeedMeterFeature::tick));
    }

    private static void tick(Minecraft client) {
        SpeedMeterConfig cfg = SpeedMeterConfig.getInstance();
        LocalPlayer p = client.player;
        if (!cfg.isEnabledRaw() || p == null) {
            havePrev = false;
            return;
        }
        double x = p.getX();
        double z = p.getZ();
        Object level = p.level();
        if (havePrev && level == lastLevel) {
            double d = Math.hypot(x - lastX, z - lastZ);
            if (d < JUMP) {
                speed = d * 20.0;
                push((float) speed);
            }
        } else {
            speed = 0.0;
        }
        havePrev = true;
        lastX = x;
        lastZ = z;
        lastLevel = level;
        airTicks = p.onGround() ? 0 : airTicks + 1;
        int h = (int) Math.round(speed * 100.0);
        if (h != shownHundredths) {
            shownHundredths = h;
            speedText = "Speed: " + h / 100 + "." + (h % 100 < 10 ? "0" : "") + h % 100 + " b/s";
        }
        if (airTicks != shownAir) {
            shownAir = airTicks;
            airText = "Air: " + airTicks + (airTicks == 1 ? " tick" : " ticks");
        }
    }

    private static void push(float v) {
        samples[head] = v;
        head = (head + 1) % SAMPLES;
        if (!SpeedMeterConfig.getInstance().isShowGraph()) {
            return;
        }
        float top = (float) MIN_TOP;
        for (float s : samples) {
            top = Math.max(top, s);
        }
        for (int i = 0; i < SAMPLES; i++) {
            bars[i] = Math.round(samples[(head + i) % SAMPLES] / top * GRAPH_H);
        }
    }

    /** Test hook: the last horizontal speed in blocks per second. */
    static double speed() {
        return speed;
    }

    static int airTicks() {
        return airTicks;
    }

    public static final class Element extends BasicHud {
        public static final Element INSTANCE = new Element();

        private Element() {
            super(ELEMENT_ID, "Speed Meter", 8, 120);
        }

        private static boolean graph() {
            return SpeedMeterConfig.getInstance().isShowGraph();
        }

        private static boolean air() {
            return SpeedMeterConfig.getInstance().isShowAirtime();
        }

        @Override
        public int width() {
            int w = HudText.width(speedText, air() ? airText : null);
            return graph() ? Math.max(w, SAMPLES * COL_W) : w;
        }

        @Override
        public int height() {
            int h = HudText.height(air() ? 2 : 1, HudText.ROW);
            return graph() ? h + 2 + GRAPH_H : h;
        }

        @Override
        public boolean isEnabledInSettings() {
            return SpeedMeterConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor g, int x, int y) {
            if (!SpeedMeterConfig.getInstance().isEnabled() || HudVisibility.hidesHud()) {
                return;
            }
            var font = Minecraft.getInstance().font;
            g.text(font, speedText, x, y, 0xFFFFFFFF, true);
            int bottom = y + HudText.ROW;
            if (air()) {
                g.text(font, airText, x, bottom, airTicks > 0 ? ThemeAccent.light(0xFFFFAA00) : 0xFFAAAAAA, true);
                bottom += HudText.ROW;
            }
            if (graph()) {
                int base = bottom + 2 + GRAPH_H;
                int color = ThemeAccent.light(0xFFFFAA00);
                g.fill(x, base - 1, x + SAMPLES * COL_W, base, ThemeAccent.dim(0xFF553311));
                for (int i = 0; i < SAMPLES; i++) {
                    if (bars[i] > 0) {
                        g.fill(x + i * COL_W, base - bars[i], x + (i + 1) * COL_W, base, color);
                    }
                }
            }
            HudSeen.markDrawn(ELEMENT_ID);
        }
    }
}
