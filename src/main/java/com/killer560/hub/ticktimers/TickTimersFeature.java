package com.killer560.hub.ticktimers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.util.TickAudit;
import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.witherdragons.ServerTickClock;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * F7/M7 boss-fight countdown timers (Maxor Start, Necron, Goldor Start/Tick, Storm), all started by Hypixel's boss dialogue
 * and counted in SERVER ticks on {@link PerTickServerClock}. Goldor's "Tick:" is {@link GoldorTick} and Storm's single
 * line is {@link StormLine}. The "Secrets" pulse is omitted on purpose: it predicts nothing real.
 */
public final class TickTimersFeature {

    private static final Pattern NECRON_REGEX =
            Pattern.compile("^\\[BOSS] Necron: You went further than any human before, congratulations\\.$");
    private static final Pattern MAXOR_START_REGEX = Pattern.compile("^\\[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!$");
    static final int MAXOR_START_TICKS = 83;
    /** Ticks from Storm's death line to Goldor's line. The one copy: Auto i4's prefire window
     *  ({@code I4SensorsFeature.inPrefireWindow}) reads it too. */
    public static final int GOLDOR_START_TICKS = 64;
    private static final Pattern GOLDOR_REGEX = Pattern.compile("^\\[BOSS] Goldor: Who dares trespass into my domain\\?$");
    private static final Pattern CORE_OPENING_REGEX = Pattern.compile("^The Core entrance is opening!$");
    private static final Pattern STORM_END_REGEX = Pattern.compile("^\\[BOSS] Storm: I should have known that I stood no chance\\.$");
    private static final Pattern STORM_START_REGEX = Pattern.compile("^\\[BOSS] Storm: Pathetic Maxor, just like expected\\.$");
    /** Storm's Giga Lightning line: the lightning has gone off. */
    private static final Pattern STORM_PY_REGEX = Pattern.compile("^\\[BOSS] Storm: (ENERGY HEED MY CALL|THUNDER LET ME BE YOUR CATALYST)!$");

    private static int necronTicks = -1;
    private static int maxorStartTime = -1;
    private static int goldorStartTime = -1;
    // Clock tick when Goldor's line landed: the baseline for "Show Total".
    private static long goldorPhaseStartTick = 0L;
    /** Clock tick each countdown above ends on (MIN = not running). The int fields are recomputed from these every server
     *  tick, so a tick where the boss-phase gate read false cannot leave a countdown behind. */
    private static long necronEnd = Long.MIN_VALUE;
    private static long maxorStartEnd = Long.MIN_VALUE;
    private static long goldorStartEnd = Long.MIN_VALUE;
    private static TimerMark necronMark;
    private static TimerMark maxorStartMark;
    private static TimerMark goldorStartMark;
    private static boolean wasInDungeon = false;
    private static Object lastLevel = null;

    private TickTimersFeature() {
    }

    public static void register() {
        // ChatObserver, not Fabric CHAT/GAME: another mod can cancel a server line and re-add its own copy, which
        // Fabric listeners never see. The anchored patterns cannot match this mod's own messages.
        ChatObserver.subscribe(TickTimersFeature::onChatMessage);
        ServerTickClock.register();
        PerTickServerClock.register();
        PerTickServerClock.subscribe(TickTimersFeature::serverTick);
        // Registered first, so its END_CLIENT_TICK listener runs before ours and a hit seen this tick reads this tick's clock.
        PerTickServerClock.register();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("TickTimersFeature", client -> tick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (!SkyblockGate.allows() || !TickTimersConfig.getInstance().isEnabled()
                    || !TickTimersConfig.getInstance().isCrushPadHighlightEnabled()) {
                return;
            }
            CrushTimer.renderPads(context);
        });
    }

    private static void onChatMessage(Component message) {
        if (!TickTimersConfig.getInstance().isEnabled()) return;
        // Boss lines can embed §-codes mid-word, so match the stripped string.
        String raw = com.killer560.hub.util.ChatObserver.strip(message);
        long now = PerTickServerClock.now();
        if (NECRON_REGEX.matcher(raw).matches()) {
            necronTicks = 60;
            necronEnd = now + 60;
            necronMark = TimerMark.now();
            TickAudit.predict("Necron drop", 60);
        } else if (MAXOR_START_REGEX.matcher(raw).matches()) {
            maxorStartTime = MAXOR_START_TICKS;
            maxorStartEnd = now + MAXOR_START_TICKS;
            maxorStartMark = TimerMark.now();
            TickAudit.predict("Maxor Start", MAXOR_START_TICKS);
        } else if (GOLDOR_REGEX.matcher(raw).matches()) {
            if (goldorStartMark != null && goldorStartEnd != Long.MIN_VALUE) {
                TimerMark.proc("Goldor Start (Goldor's line, " + (goldorStartEnd - now) + " ticks left on it)", goldorStartMark);
            }
            TickAudit.truth("Goldor Start", "Goldor's line");
            GoldorTick.start();
            goldorPhaseStartTick = now;
            // The line itself ends "Start:".
            goldorStartTime = -1;
            goldorStartEnd = Long.MIN_VALUE;
            goldorStartMark = null;
        } else if (CORE_OPENING_REGEX.matcher(raw).matches()) {
            goldorStartTime = -1;
            goldorStartEnd = Long.MIN_VALUE;
            GoldorTick.stop();
        } else if (STORM_END_REGEX.matcher(raw).matches()) {
            goldorStartTime = GOLDOR_START_TICKS;
            goldorStartEnd = now + GOLDOR_START_TICKS;
            goldorStartMark = TimerMark.now();
            TickAudit.predict("Goldor Start", GOLDOR_START_TICKS);
            GoldorTick.stormDeath();
            StormLine.stop();
        } else if (STORM_START_REGEX.matcher(raw).matches()) {
            StormLine.start();
        } else if (STORM_PY_REGEX.matcher(raw).matches()) {
            StormLine.onLightning();
        } else if (CrushTimer.CRUSH_LINES.contains(raw)) {
            StormLine.onCrush();
        } else if (GoldorTick.active() && MASK_PROC_REGEX.matcher(raw).matches()) {
            GoldorTick.onProc();
        }
    }

    /** A mask or Phoenix saving you; in P3 that is Goldor's tick. */
    private static final Pattern MASK_PROC_REGEX = Pattern.compile("^(?:Second Wind Activated! Your Spirit Mask saved your life!"
            + "|Your (?:. )?Bonzo's Mask saved your life!|Your Phoenix Pet saved you from certain death!)$");

    private static void tick() {
        Object level = Minecraft.getInstance().level;
        if (level != lastLevel) {
            if (lastLevel != null) {
                resetAll();
            }
            lastLevel = level;
        }
        boolean inDungeon = DungeonState.isInDungeon();
        if (!inDungeon && wasInDungeon) {
            resetAll();
        }
        wasInDungeon = inDungeon;

        GoldorTick.endOfTick();
        StormLine.endOfTick();
        TickTimersConfig cfg = TickTimersConfig.getInstance();
        if (cfg.isEnabled() && cfg.isGoldorTimer()) {
            GoldorTick.clientTick(Minecraft.getInstance());
        }
    }

    private static void serverTick() {
        long now = PerTickServerClock.now();
        int was = maxorStartTime;
        maxorStartTime = remainingTo(maxorStartEnd, now);
        if (was > 0 && maxorStartTime == 0) {
            TimerMark.proc("Maxor Start", maxorStartMark);
            TickAudit.predict("Maxor Start", 0);
        }
        was = necronTicks;
        necronTicks = remainingTo(necronEnd, now);
        if (was > 0 && necronTicks == 0) {
            TimerMark.proc("Necron drop", necronMark);
            TickAudit.predict("Necron drop", 0);
        }
        was = goldorStartTime;
        goldorStartTime = remainingTo(goldorStartEnd, now);
        if (was > 0 && goldorStartTime == 0) {
            TimerMark.proc("Goldor Start", goldorStartMark);
            TickAudit.predict("Goldor Start", 0);
        }
        GoldorTick.serverTick();
        StormLine.serverTick();
    }

    /** Ticks from {@code now} to {@code end}, or -1 once past it or when nothing runs (the -1 = off the HUD). */
    private static int remainingTo(long end, long now) {
        return end == Long.MIN_VALUE || now > end ? -1 : (int) Math.min(Integer.MAX_VALUE, end - now);
    }

    private static void resetAll() {
        necronTicks = -1;
        maxorStartTime = -1;
        goldorStartTime = -1;
        necronEnd = Long.MIN_VALUE;
        maxorStartEnd = Long.MIN_VALUE;
        goldorStartEnd = Long.MIN_VALUE;
        necronMark = null;
        maxorStartMark = null;
        goldorStartMark = null;
        GoldorTick.stop();
        StormLine.stop();
        goldorPhaseStartTick = 0L;
    }

    private static String format(int time, int max, String prefix) {
        TickTimersConfig cfg = TickTimersConfig.getInstance();
        String color = time >= max * 0.66 ? "§a" : time >= max * 0.33 ? "§6" : "§c";
        return (cfg.isShowPrefix() ? prefix + " " : "") + color + value(time, cfg);
    }

    /** "Show Total": an elapsed count, so a neutral color instead of the countdown ramp. */
    private static String formatElapsed(long elapsedTicks, String prefix) {
        TickTimersConfig cfg = TickTimersConfig.getInstance();
        return (cfg.isShowPrefix() ? prefix + " " : "") + "§f" + value((int) Math.min(Integer.MAX_VALUE, elapsedTicks), cfg);
    }

    private static String value(int time, TickTimersConfig cfg) {
        if (cfg.isDisplayInTicks()) return time + (cfg.isShowSymbol() ? "t" : "");
        // Cached: the HUD asks every frame and for width()/height(), and the count moves once a server tick.
        boolean symbol = cfg.isShowSymbol();
        int slot = time & (VALUE_SLOTS - 1);
        if (!Minecraft.getInstance().isSameThread()) return String.format(Locale.US, "%.1f%s", time / 20f, symbol ? "s" : "");
        if (VALUE_TEXT[slot] == null || VALUE_TIME[slot] != time || VALUE_SYMBOL[slot] != symbol) {
            VALUE_TEXT[slot] = String.format(Locale.US, "%.1f%s", time / 20f, symbol ? "s" : "");
            VALUE_TIME[slot] = time;
            VALUE_SYMBOL[slot] = symbol;
        }
        return VALUE_TEXT[slot];
    }

    private static final int VALUE_SLOTS = 64;
    private static final String[] VALUE_TEXT = new String[VALUE_SLOTS];
    private static final int[] VALUE_TIME = new int[VALUE_SLOTS];
    private static final boolean[] VALUE_SYMBOL = new boolean[VALUE_SLOTS];

    public static final class TickTimersHudElement implements HudElement {
        @Override
        public String id() { return "tick_timers"; }

        @Override
        public String displayName() { return "Tick Timers"; }

        @Override
        public int defaultX() { return com.killer560.hub.hud.F7HudSlots.x(com.killer560.hub.hud.F7HudSlots.TICK_TIMERS); }

        @Override
        public int defaultY() {
            return com.killer560.hub.hud.F7HudSlots.y(com.killer560.hub.hud.F7HudSlots.TICK_TIMERS);
        }

        @Override
        public int width() {
            // The widest drawn line; with nothing active the box keeps a grabbable 160 for the HUD editor.
            List<String> lines = activeLines();
            return lines.isEmpty() ? 160 : com.killer560.hub.hud.HudText.width(lines);
        }

        /** Anchored on its center: the saved center, else the old left edge (or default) plus half the 160 box. */
        @Override
        public int[] layoutPosition() {
            float f = com.killer560.hub.hud.AutoScale.current();
            TickTimersConfig cfg = TickTimersConfig.getInstance();
            int centre;
            if (cfg.getHudCenterX() >= 0) {
                centre = Math.round(cfg.getHudCenterX() * f);
            } else {
                int[] saved = com.killer560.hub.hud.HudConfig.getInstance().savedPosition(id());
                centre = (saved != null ? Math.round(saved[0] * f) : defaultX()) + 80;
            }
            int[] own = com.killer560.hub.hud.HudElementRegistry.ownPosition(this);
            float scale = Math.max(0.01f, com.killer560.hub.hud.HudElementRegistry.resolveScale(this));
            return new int[]{Math.round(centre - width() * scale / 2f), own[1]};
        }

        @Override
        public boolean storeEditorPosition(int x, int y, int w, int h, int screenW, int screenH) {
            int[] c = com.killer560.hub.hud.HudElementRegistry.toSaved(x + w / 2, y);
            TickTimersConfig cfg = TickTimersConfig.getInstance();
            cfg.setHudCenterX(c[0]);
            cfg.save();
            com.killer560.hub.hud.HudConfig.getInstance().setPosition(id(), c[0], c[1]);
            return true;
        }

        @Override
        public int height() { return com.killer560.hub.hud.HudText.height(activeLines().size(), 12); }

        private List<String> activeLines() {
            TickTimersConfig cfg = TickTimersConfig.getInstance();
            List<String> lines = new ArrayList<>();
            if (cfg.isMaxorStartTimer() && maxorStartTime >= 0) {
                lines.add(format(maxorStartTime, MAXOR_START_TICKS, "§aMaxor Start:"));
            }
            if (cfg.isNecronTimer() && necronTicks >= 0) {
                lines.add(format(necronTicks, 60, "§4Necron dropping in"));
            }
            if (cfg.isGoldorTimer()) {
                if (goldorStartTime >= 0 && cfg.isGoldorStartTimer()) {
                    lines.add(format(goldorStartTime, GOLDOR_START_TICKS, "§aStart:"));
                } else if (GoldorTick.active() && cfg.isGoldorShowTotal()) {
                    long elapsed = Math.max(0, PerTickServerClock.now() - goldorPhaseStartTick);
                    lines.add(formatElapsed(elapsed, "§7Frenzy total"));
                } else if (GoldorTick.active()) {
                    lines.add(format(GoldorTick.remaining(), GoldorTick.PERIOD, "§7Tick:"));
                } else if (goldorStartEnd != Long.MIN_VALUE && goldorStartTime <= 0 && !cfg.isGoldorShowTotal()
                        && PerTickServerClock.now() - goldorStartEnd < 200) {
                    // Start has run out and Goldor's line is still to come: hold the Tick at 3.0 instead of leaving a gap.
                    lines.add(format(GoldorTick.PERIOD, GoldorTick.PERIOD, "§7Tick:"));
                }
            }
            if (cfg.isStormLine() && StormLine.visible()) {
                lines.add(format(StormLine.remaining(), StormLine.max(), StormLine.prefix()));
            }
            return lines;
        }

        @Override
        public boolean isEnabledInSettings() {
            return TickTimersConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            if (!TickTimersConfig.getInstance().isEnabled() || HudVisibility.hidesHud()) return;
            int lineY = y;
            List<String> shown = activeLines();
            boolean shadow = com.killer560.hub.hud.HudTextStyle.shadow(id(), false);
            int boxW = shown.isEmpty() ? 0 : com.killer560.hub.hud.HudText.width(shown);
            for (String line : shown) {
                int dx = (boxW - com.killer560.hub.hud.HudText.width(line)) / 2;
                graphics.text(Minecraft.getInstance().font, line, x + Math.max(0, dx), lineY, 0xFFFFFFFF, shadow);
                lineY += 12;
            }
            if (lineY != y) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
