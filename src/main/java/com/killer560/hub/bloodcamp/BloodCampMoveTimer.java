package com.killer560.hub.bloodcamp;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Kill Popup": predicts when the Watcher moves and shows "KILL" then, so killing the remaining mobs skips his closing
 * dialogue. Since SkyBlock 0.27.2 every Watcher moves at a fixed time per floor after his greeting
 * ({@link #fastWatcherMoveTicks}, timed on {@link #elapsedSinceGreeting}); the old gap bucket table is unused.
 * <p>
 * Timed in game ticks, the one clock the Watcher and this mod share. Also owns {@link #isFirstSpawns()}: the first wave
 * settles 40 ticks slower, and that state ends on the {@link #BLOOD_MOVE} line.
 */
public final class BloodCampMoveTimer {

    private static final Logger LOGGER = ModLog.get("killer560smod-bloodcamp");

    /** The Watcher's greeting when the blood door opens (the {@code BLOOD_START_REGEX} list {@code splittimers.SplitTimersFeature} matches). */
    private static final Pattern BLOOD_OPEN = Pattern.compile(
            "^\\[BOSS] The Watcher: (Congratulations, you made it through the Entrance\\.|Ah, you've finally arrived\\.|"
                    + "Ah, we meet again\\.\\.\\.|Ah, we meet again\\. As I foresaw\\.\\.\\.|So you made it this far\\.\\.\\. interesting\\.|"
                    + "You've managed to scratch and claw your way here, eh\\?|"
                    + "I'm starting to get tired of seeing you around here\\.\\.\\.|Oh\\.\\. hello\\?|"
                    + "Things feel a little more roomy now, eh\\?)$");

    /** Any Watcher line: the first in a run counts as the blood opening, so a greeting text not in the list still starts the clock. */
    private static final Pattern WATCHER_ANY = Pattern.compile("^\\[BOSS] The Watcher: .+$");

    /** The last wave going out - the {@code BLOOD_MOVE_REGEX}. */
    private static final Pattern BLOOD_MOVE =
            Pattern.compile("^\\[BOSS] The Watcher: Let's see how you can handle this\\.$");

    /** How long "KILL" stays up once the window opens - the title length. */
    private static final int KILL_HOLD_TICKS = 30;
    /** The countdown only appears this close to the move, so the popup is not a permanent fixture. */
    private static final int COUNTDOWN_SHOW_TICKS = 200;

    private static long bloodOpenTick = -1L;
    /** {@code util.PerTickServerClock} at the greeting: every timing below counts server ticks since it, stalls left out. */
    private static long[] bloodOpenMark;
    private static long bloodOpenClock;
    /** Lag-free ticks after the greeting at which the Watcher moves, or -1 with no prediction. */
    private static long moveAtElapsed = -1L;
    private static boolean firstSpawns = true;
    /** "That will be enough for now." - the Watcher has sent his last mob. */
    private static boolean spawningDone;
    private static boolean campDone;
    /** Lag-free ticks since the greeting as of the last tick in the camp's world, and when (wall ms). */
    private static long lastElapsed = -1L;
    private static long lastAtMs;
    /** A same-run rejoin may come ({@link DungeonRun#holding()}): the greeting is kept as these ticks at {@link #heldAtMs},
     *  put back on the new world's clocks with the time away added, or dropped with the run. */
    private static long heldElapsed = -1L;
    private static long heldAtMs;

    private BloodCampMoveTimer() {
    }

    static void register() {
        // ChatObserver, not Fabric's CHAT/GAME: other implementations cancel and re-add boss lines (see ChatObserver's class doc).
        ChatObserver.subscribe(BloodCampMoveTimer::onChat);
    }

    /** True until the Watcher sends the last wave out - his first wave settles 40 ticks slower. */
    static boolean isFirstSpawns() {
        return firstSpawns;
    }

    /** Testkit: whether {@link #killTimerAllows} lets an attack through now at {@code lateTicks}. */
    public static boolean killTimerAllowsForTest(int lateTicks) {
        return killTimerAllows(lateTicks);
    }

    /** True once the Watcher said "That will be enough for now." (no more mobs come). */
    static boolean isSpawningDone() {
        return spawningDone;
    }

    /** True once the Watcher said "You have proven yourself. You may pass." (the room is cleared). */
    static boolean isCampDone() {
        return campDone;
    }

    /** Whether the greeting was seen in this level. */
    static boolean greetingSeen() {
        return bloodOpenTick >= 0 || heldElapsed >= 0;
    }

    /**
     * Server ticks since the greeting, or -1 without one: the LOWER of the per-tick ping clock and the level's game time.
     * Hypixel sends more pings than ticks in the Blood Room, so the ping clock can run ahead of the server; the game time
     * (set-time packets) does not count extra pings but runs on through a stall. Each only runs ahead, so the lower is the server.
     */
    static long elapsedSinceGreeting() {
        long now = nowTick();
        if (bloodOpenTick < 0 || now < 0) {
            return -1L;
        }
        long byClock = com.killer560.hub.util.PerTickServerClock.now() - bloodOpenClock;
        long byGameTime = now - bloodOpenTick;
        return byGameTime < 0 ? byClock : Math.min(byClock, byGameTime);
    }

    /** Game ticks since the greeting, or -1 without one (the client's game time, stalls included until corrected). */
    private static long gameTicksSinceGreeting() {
        long now = nowTick();
        return bloodOpenTick < 0 || now < bloodOpenTick ? -1L : now - bloodOpenTick;
    }

    /** The server's stall since the greeting, ms (Blood Camp Stats' camp lag). */
    static long lagMsSinceGreeting() {
        return bloodOpenTick < 0 ? 0L : com.killer560.hub.util.PerTickServerClock.stallTicksSince(bloodOpenMark) * 50L;
    }

    /** Every tick of Blood Camp's: remembers the camp's progress, and settles a held greeting once the run resumes or goes. */
    static void tick() {
        if (heldElapsed >= 0) {
            if (DungeonRun.resumed() && nowTick() >= 0) {
                long e = heldElapsed + (System.currentTimeMillis() - heldAtMs) / 50L;
                bloodOpenTick = nowTick() - e;
                bloodOpenClock = com.killer560.hub.util.PerTickServerClock.now() - e;
                heldElapsed = -1L;
                LOGGER.info("[BloodCamp] rejoined the run: greeting kept, {} ticks after it", e);
            } else if (!DungeonRun.holding()) {
                reset();
            }
            return;
        }
        if (bloodOpenTick >= 0) {
            lastElapsed = elapsedSinceGreeting();
            lastAtMs = System.currentTimeMillis();
        }
    }

    /** The world changed: keep the greeting for a same-run rejoin ({@link DungeonRun}), else forget the camp. */
    static void worldChanged() {
        boolean keep = DungeonRun.holding() || DungeonRun.resumed();
        if (keep && heldElapsed >= 0) {
            return;
        }
        if (keep && bloodOpenTick >= 0 && lastElapsed >= 0) {
            heldElapsed = lastElapsed;
            heldAtMs = lastAtMs;
            bloodOpenTick = -1L;
            LOGGER.info("[BloodCamp] world change in a held run: greeting kept at {} ticks", heldElapsed);
            return;
        }
        reset();
    }

    static void reset() {
        if (bloodOpenTick >= 0 || moveAtElapsed >= 0 || !firstSpawns) {
            LOGGER.info("[BloodCamp] move timer reset (greeting tick {}, move tick {}, firstSpawns {})", bloodOpenTick,
                    moveAtElapsed, firstSpawns);
        }
        bloodOpenTick = -1L;
        moveAtElapsed = -1L;
        firstSpawns = true;
        spawningDone = false;
        campDone = false;
        lastElapsed = -1L;
        heldElapsed = -1L;
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message).trim();
        if (plain.isEmpty() || !plain.startsWith("[BOSS] The Watcher:")) {
            return;
        }
        long now = nowTick();
        if (now < 0) {
            LOGGER.info("[BloodCamp] Watcher line ignored: no level loaded");
            return;
        }
        if (BLOOD_MOVE.matcher(plain).matches()) {
            firstSpawns = false;
            if (bloodOpenTick < 0) {
                // Joined mid-blood, or the greeting was eaten by another mod's chat rewrite.
                LOGGER.info("[BloodCamp] Watcher's last-wave line seen with no greeting - no move prediction.");
                return;
            }
            long elapsed = elapsedSinceGreeting();
            double gapSeconds = elapsed / 20.0;
            // Every Watcher moves at the floor's fixed time now, whatever the gap; the gap is logged only.
            moveAtElapsed = fastWatcherMoveTicks(com.killer560.hub.secrets.DungeonState.getFloor());
            LOGGER.info("[BloodCamp] Last wave out {} s after the greeting ({} game ticks, {} on the ping clock) on {} -> kill"
                            + " {} server ticks after the greeting ({} ticks away, {} ms of server lag left out).",
                    String.format(Locale.US, "%.2f", gapSeconds), gameTicksSinceGreeting(),
                    com.killer560.hub.util.PerTickServerClock.now() - bloodOpenClock,
                    com.killer560.hub.secrets.DungeonState.getFloor(), moveAtElapsed, moveAtElapsed - elapsed,
                    lagMsSinceGreeting());
        } else if (SPAWNING_DONE.matcher(plain).matches()) {
            spawningDone = true;
            LOGGER.info("[BloodCamp] Watcher: last mob sent (\"That will be enough for now.\") at tick {}", now);
        } else if (CAMP_DONE.matcher(plain).matches()) {
            spawningDone = true;
            campDone = true;
            LOGGER.info("[BloodCamp] Watcher: camp cleared (\"You have proven yourself.\") at tick {}", now);
            // The numbers the sim's camp estimates (docs/SIM.md, Blood camp): read these to refine them.
            LOGGER.info("[BloodCamp] camp census: floor {}, {} skull trips ({} first wave), cleared {} game ticks after the"
                            + " greeting", com.killer560.hub.secrets.DungeonState.getFloor(), censusTrips, censusFirst,
                    bloodOpenTick < 0 ? -1 : gameTicksSinceGreeting());
            BloodCampStats.onCampCleared();
        } else if (BLOOD_OPEN.matcher(plain).matches() || (bloodOpenTick < 0 && WATCHER_ANY.matcher(plain).matches())) {
            bloodOpenTick = now;
            heldElapsed = -1L;
            bloodOpenMark = com.killer560.hub.util.PerTickServerClock.mark();
            bloodOpenClock = com.killer560.hub.util.PerTickServerClock.now();
            moveAtElapsed = -1L;
            firstSpawns = true;
            spawningDone = false;
            censusTrips = censusFirst = 0;
            LOGGER.info("[BloodCamp] Watcher greeting seen at tick {} - move prediction armed.", now);
            BloodCampStats.onGreeting();
        } else {
            LOGGER.debug("[BloodCamp] other Watcher line at tick {} (greeting tick {}, move after {})", now, bloodOpenTick,
                    moveAtElapsed);
        }
    }

    /** Kill time for a floor this cannot read, in ticks after the Watcher's first line (the per-floor time applies to every run). */
    static final int FAST_WATCHER_MOVE_TICKS = 400;

    /**
     * The per-floor move times, in server ticks after the first Watcher line, indexed by floor number: Entrance 480, F1 600,
     * F2-F4 500, F5-F6 470, F7 420 (Master Mode by the same number). A floor this cannot read keeps 400.
     */
    private static final int[] FLOOR_MOVE_TICKS = {480, 600, 500, 500, 500, 470, 470, 420};

    /** Camp census: skull trips since the greeting, and how many of them were first-wave. */
    private static int censusTrips;
    private static int censusFirst;

    static void countTrip(boolean firstWave) {
        censusTrips++;
        if (firstWave) censusFirst++;
    }

    /** The floor's Watcher move, in server ticks after the greeting (also the sim's camp). */
    public static int fastWatcherMoveTicks(String floor) {
        if (floor == null || floor.isEmpty()) {
            return FAST_WATCHER_MOVE_TICKS;
        }
        char last = floor.charAt(floor.length() - 1);
        if (floor.equalsIgnoreCase("E") || floor.toUpperCase(Locale.ROOT).startsWith("E")) {
            return FLOOR_MOVE_TICKS[0];
        }
        if (last >= '1' && last <= '7') {
            return FLOOR_MOVE_TICKS[last - '0'];
        }
        return FAST_WATCHER_MOVE_TICKS;
    }

    /** "That will be enough for now." - the Watcher's last summon (the DungeonListener reads the same line). */
    private static final Pattern SPAWNING_DONE =
            Pattern.compile("^\\[BOSS] The Watcher: That will be enough for now\\.$");
    /** "You have proven yourself. You may pass." - the Blood Room is cleared. */
    private static final Pattern CAMP_DONE =
            Pattern.compile("^\\[BOSS] The Watcher: You have proven yourself\\. You may pass\\.$");

    private static long nowTick() {
        Minecraft client = Minecraft.getInstance();
        return client.level == null ? -1L : client.level.getGameTime();
    }

    /**
     * Whether Auto Blood Camp may attack yet: the kill timer (the moment this popup turns to "KILL") moved by the Trigger
     * Offset has come. With no greeting seen in this level there is no kill timer, so nothing is held back; with the greeting
     * seen and the last wave not out yet, nothing is attacked.
     */
    static boolean killTimerAllows(int lateTicks) {
        return ticksUntilKillOpen(lateTicks) <= 0;
    }

    /**
     * Lag-free ticks until {@link #killTimerAllows} opens at {@code lateTicks} (Trigger Offset, positive late): 0 or less
     * once open, 0 with no greeting (nothing to wait for), {@link Long#MAX_VALUE} / 4 while the last wave is not out.
     */
    static long ticksUntilKillOpen(int lateTicks) {
        if (heldElapsed >= 0) {
            return Long.MAX_VALUE / 4; // away from a held run: nothing is attacked and KILL waits for the rejoin
        }
        if (bloodOpenTick < 0) {
            return 0L;
        }
        if (moveAtElapsed < 0) {
            return Long.MAX_VALUE / 4;
        }
        long elapsed = elapsedSinceGreeting();
        if (elapsed < 0) {
            return 0L;
        }
        return moveAtElapsed - BloodCampConfig.getInstance().getKillPopupLeadTicks() + lateTicks - elapsed;
    }

    /** The game tick the popup turns to "KILL" (the predicted move less Kill Popup Lead, plus the server lag since the greeting), or -1 with no prediction. */
    static long killShownTick() {
        if (moveAtElapsed < 0 || bloodOpenTick < 0) {
            return -1L;
        }
        // The game ticks the server has not run yet (a stall the ping clock stood through) push KILL later by as much.
        long game = gameTicksSinceGreeting();
        long elapsed = elapsedSinceGreeting();
        long behind = game < 0 || elapsed < 0 ? 0L : Math.max(0L, game - elapsed);
        return bloodOpenTick + moveAtElapsed - BloodCampConfig.getInstance().getKillPopupLeadTicks() + behind;
    }

    /** Whether the kill timer ("KILL") has gone off: what Blood Camp Stats counts lost ticks from. */
    static boolean killReached() {
        return ticksUntilKillOpen(0) <= 0 && moveAtElapsed >= 0;
    }

    /** Ticks until the Watcher is predicted to move, or {@link Double#NaN} while there is no prediction. */
    private static double ticksUntilMove() {
        long elapsed = elapsedSinceGreeting();
        if (moveAtElapsed < 0 || elapsed < 0) {
            return Double.NaN;
        }
        return (double) (moveAtElapsed - elapsed);
    }

    private static boolean relevant() {
        BloodCampConfig cfg = BloodCampConfig.getInstance();
        return cfg.isEnabled() && cfg.isKillPopup() && DungeonState.isInDungeon();
    }

    /** "Kill in 3.4s", remembered for the last tick count: it changes 20 times a second while drawn every frame. */
    private static double lastCountdownTicks = Double.NaN;
    private static String lastCountdownText = "";

    private static String countdownText(double ticks) {
        if (ticks != lastCountdownTicks) {
            lastCountdownText = String.format(Locale.US, "Kill in %.1fs", ticks / 20.0);
            lastCountdownTicks = ticks;
        }
        return lastCountdownText;
    }

    /** Multiplies the old 76x14 footprint the centering math in {@link #render} was written for. */
    private static final float SCALE = 2.0f;
    private static final int BASE_W = 76;
    private static final int BASE_H = 14;

    /** Not restricted to F7/M7 (the Watcher's dialogue is the same on every floor). Registered into the HUD editor; drawn by {@link BloodCampFeature}'s HUD layer. */
    static final HudElement HUD = new HudElement() {
        @Override
        public String id() {
            return "blood_camp_kill";
        }

        @Override
        public String displayName() {
            return "Blood Camp Kill Popup";
        }

        @Override
        public int defaultX() {
            return Minecraft.getInstance().getWindow().getGuiScaledWidth() / 2 - width() / 2;
        }

        @Override
        public int defaultY() {
            return 12;
        }

        @Override
        public int width() {
            return Math.round(BASE_W * SCALE);
        }

        @Override
        public int height() {
            return Math.round(BASE_H * SCALE);
        }

        @Override
        public boolean isEnabledInSettings() {
            // Setting only; relevant() also tests isInDungeon(), which the draw stamp reports instead.
            BloodCampConfig cfg = BloodCampConfig.getInstance();
            return cfg.isEnabled() && cfg.isKillPopup();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            boolean preview = HudVisibility.editorOpen();
            String text;
            int color;
            if (preview) {
                text = "KILL";
                color = 0xFFFF5555;
            } else {
                if (!relevant() || HudVisibility.hidesHud()) {
                    return;
                }
                double ticks = ticksUntilMove() - BloodCampConfig.getInstance().getKillPopupLeadTicks();
                if (Double.isNaN(ticks) || ticks > COUNTDOWN_SHOW_TICKS || ticks < -KILL_HOLD_TICKS) {
                    return;
                }
                if (ticks > 0) {
                    text = countdownText(ticks);
                    color = ThemeAccent.onDark(ThemeAccent.light(0xFF000000 | ModChat.LIGHT_ORANGE));
                } else {
                    text = "KILL";
                    color = 0xFFFF5555;
                }
            }
            Minecraft client = Minecraft.getInstance();
            // The text is drawn scaled up around the box's own center in the old 76x14 coordinate space (BASE_W/BASE_H).
            HudSeen.markDrawn(id());
            graphics.pose().pushMatrix();
            graphics.pose().translate(x + width() / 2f, y + height() / 2f);
            graphics.pose().scale(SCALE, SCALE);
            graphics.centeredText(client.font, text, 0, 3 - BASE_H / 2, color);
            graphics.pose().popMatrix();
        }
    };

    /** Testkit: {@link #fastWatcherMoveTicks}. */
    public static int fastWatcherMoveTicksForTest(String floor) { return fastWatcherMoveTicks(floor); }
}
