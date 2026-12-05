package com.killer560.hub.ticktimers;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.util.TickAudit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Goldor's damage tick in F7/M7 Phase 3 (the "Tick:" line of Tick Timers): every {@link #PERIOD} server ticks Goldor hits
 * every player, and that hit is what pops a Spirit/Bonzo mask or a Phoenix.
 * <p>
 * The line is worked out from one remembered server tick of a Goldor hit ({@link #anchor}) and {@link PerTickServerClock}.
 * It starts at Goldor's line + {@link #FIRST_HIT}; observed hits (own health drop, a mask/Phoenix proc line, two or more
 * players hurt in one tick) resync it. On a trusted clock (Hypixel's per-tick pings) the period is exact, so a hit within
 * {@link #TRUSTED_FIT} confirms and moves nothing, and only hits a whole number of periods apart within
 * {@link #TRUSTED_PAIR} re-lock (on hypixel.net only procs and multi-player hits count, never your own health alone).
 * Untrusted clocks use the looser {@link #SNAP} rules. The line reads 0 on the hit's tick and 59 the tick after.
 */
public final class GoldorTick {

    private static final Logger LOGGER = ModLog.get("killer560smod-ticktimers");

    public static final int PERIOD = 60;
    /** A hit this close to the predicted tick is the tick: the phase moves onto it. Off Hypixel the clock wobbles by up
     *  to this much on a loaded server, and a tighter snap lost the lock. */
    static final int SNAP = 8;
    /** Hits this soon after an accepted one are the same hit (a second health packet, the proc line). */
    static final int DEBOUNCE = 5;
    /** A hit this close to the prediction, once the phase is locked, moves nothing (observation noise). */
    static final int NOISE = 1;
    /** Ticks from Goldor's line to his first hit: a full period. */
    static final int FIRST_HIT = PERIOD;
    /** Before the phase has been locked, a hit sooner than this after the line is not Goldor's first (fall damage, a mob). */
    static final int MIN_FIRST_HIT = 20;
    /** Trusted clock: a hit this close to the prediction is the predicted hit (a client tick can carry two or three server
     *  ticks' packets, and a health drop is read at the end of it). */
    static final int TRUSTED_FIT = 3;
    /** Trusted clock: two unexplained hits this close to a whole number of periods apart are in phase with each other. */
    static final int TRUSTED_PAIR = 2;

    /** What showed the hit: a mask/Phoenix proc line, two or more players hurt in one tick, or your own health only. */
    enum Kind { PROC, MULTI, SELF }

    private record Unexplained(long t, Kind kind) {
    }

    private static final List<Unexplained> UNEXPLAINED = new ArrayList<>();
    private static TimerMark lineMark;
    private static long stormDeathTick = Long.MIN_VALUE;
    private static long lastLoggedZero = Long.MIN_VALUE;

    private static boolean active;
    /** Clock tick of a Goldor hit, real or (until the first one is seen) predicted. */
    private static long anchor;
    private static long lastAccepted = Long.MIN_VALUE;
    /** Clock tick of Goldor's line, and whether a hit has fixed the phase since. */
    private static long startTick;
    private static boolean locked;
    /** The last hit that did not fit the phase, or MIN. */
    private static long unexplained = Long.MIN_VALUE;
    private static float lastHealth = Float.NaN;
    private static final Map<Integer, Integer> HURT = new HashMap<>();

    // Test hooks: signed ticks past the predicted tick at each observed hit, and the re-lock count.
    private static final List<Integer> OFFSETS_AT_HITS = new ArrayList<>();
    private static int relocks;

    private GoldorTick() {
    }

    static long now() { return PerTickServerClock.now(); }

    /** Clock read when a chat line was handled this client tick (MIN = none). Chat arrives before the clock's end-of-tick
     *  step and a health drop after it, so everything is put on the end-of-tick reading ({@link #endOfTick}). */
    private static long startReadAt = Long.MIN_VALUE;
    private static boolean procPending;

    /** Goldor's opening line: his first hit is one period later. */
    static synchronized void start() {
        active = true;
        long t = now();
        // A trusted clock moves on its pings in packet order, so its reading is exact.
        startReadAt = PerTickServerClock.trusted() ? Long.MIN_VALUE : t;
        procPending = false;
        startTick = t;
        locked = PerTickServerClock.onHypixel() && PerTickServerClock.trusted();
        anchor = t + FIRST_HIT;
        lastAccepted = Long.MIN_VALUE;
        unexplained = Long.MIN_VALUE;
        lastHealth = Float.NaN;
        HURT.clear();
        OFFSETS_AT_HITS.clear();
        UNEXPLAINED.clear();
        relocks = 0;
        lineMark = TimerMark.now();
        lastLoggedZero = Long.MIN_VALUE;
        TickAudit.predict("Goldor tick", FIRST_HIT, PERIOD);
        LOGGER.info("[TickTimers] Goldor line: {} ticks after Storm's death line, first hit predicted at line+{}, clock {}",
                stormDeathTick == Long.MIN_VALUE ? "?" : String.valueOf(t - stormDeathTick), FIRST_HIT,
                PerTickServerClock.trusted() ? "trusted" : "untrusted");
    }

    /** Storm's death line: remembered only for the log. */
    static synchronized void stormDeath() { stormDeathTick = now(); }

    /** Once per clock tick: one log line on every tick the line reads 0 (the predicted hit). */
    static synchronized void serverTick() {
        if (!active) return;
        long t = now();
        if (remaining() == 0 && t != lastLoggedZero) {
            lastLoggedZero = t;
            TickAudit.predict("Goldor tick", 0, PERIOD);
            LOGGER.info("[TickTimers] Goldor tick 0 (predicted{}): line+{} / storm+{}, {}", locked ? "" : ", not yet locked",
                    t - startTick, stormDeathTick == Long.MIN_VALUE ? "?" : String.valueOf(t - stormDeathTick),
                    lineMark == null ? "" : lineMark.since());
        }
    }

    static synchronized void stop() {
        active = false;
        UNEXPLAINED.clear();
        startReadAt = Long.MIN_VALUE;
        procPending = false;
        lastHealth = Float.NaN;
        HURT.clear();
    }

    public static boolean active() { return active; }

    public static synchronized boolean testLocked() { return locked; }

    /** Ticks until Goldor's next hit: 0 on the hit's own tick, 59 the tick after, and 60 on Goldor's line itself. */
    public static synchronized int remaining() {
        long d = anchor - now();
        return d > 0 ? (int) ((d - 1) % PERIOD) + 1 : (int) Math.floorMod(d, (long) PERIOD);
    }

    /** How far {@code t} is past the predicted hit, -30..29. */
    private static int offset(long t) { return (int) (Math.floorMod(t - anchor + PERIOD / 2, (long) PERIOD) - PERIOD / 2); }

    /** A hit seen at server tick {@code t}; {@code strong} = it landed on two or more players in the same tick. */
    static synchronized void onHit(long t, boolean strong, String why) { onHit(t, strong ? Kind.MULTI : Kind.SELF, why); }

    static synchronized void onHit(long t, Kind kind, String why) {
        if (!active) return;
        if (lastAccepted != Long.MIN_VALUE && t - lastAccepted >= 0 && t - lastAccepted <= DEBOUNCE) return;
        int off = offset(t);
        OFFSETS_AT_HITS.add(off);
        if (OFFSETS_AT_HITS.size() > 32) {
            OFFSETS_AT_HITS.remove(0);
        }
        if (locked && PerTickServerClock.trusted()) {
            String result = trustedLockedHit(t, kind, off);
            logHit(t, why, off, result);
            return;
        }
        String result = untrustedOrFirstHit(t, kind == Kind.MULTI, off, why);
        logHit(t, why, off, result);
    }

    private static void logHit(long t, String why, int off, String result) {
        TickAudit.truth("Goldor tick", why + ", " + result);
        LOGGER.info("[TickTimers] Goldor hit ({}): {} off -> {}; line+{} / storm+{}, {}", why, off, result, t - startTick,
                stormDeathTick == Long.MIN_VALUE ? "?" : String.valueOf(t - stormDeathTick),
                lineMark == null ? "" : lineMark.since());
    }

    /** Trusted clock, phase locked: confirm, or remember; re-lock only on hits in phase with each other. */
    private static String trustedLockedHit(long t, Kind kind, int off) {
        if (Math.abs(off) <= TRUSTED_FIT) {
            lastAccepted = t;
            UNEXPLAINED.clear();
            return "confirmed";
        }
        UNEXPLAINED.removeIf(u -> t - u.t() > 3L * PERIOD + TRUSTED_PAIR || t - u.t() < 0);
        List<Unexplained> inPhase = new ArrayList<>();
        for (Unexplained u : UNEXPLAINED) {
            if (inPhase(t - u.t())) {
                inPhase.add(u);
            }
        }
        boolean reliable = kind != Kind.SELF || inPhase.stream().anyMatch(u -> u.kind() != Kind.SELF);
        // hypixel.net: your health drops in P3 from more than Goldor, so only procs and multi-player hits re-lock.
        boolean relock = PerTickServerClock.onHypixel()
                ? kind != Kind.SELF && inPhase.stream().anyMatch(u -> u.kind() != Kind.SELF)
                : !inPhase.isEmpty() && (reliable || inPhase.size() >= 2);
        if (relock) {
            relocks++;
            anchor = t;
            lastAccepted = t;
            UNEXPLAINED.clear();
            return "re-locked (" + (inPhase.size() + 1) + " hits a whole number of periods apart)";
        }
        UNEXPLAINED.add(new Unexplained(t, kind));
        if (UNEXPLAINED.size() > 12) {
            UNEXPLAINED.remove(0);
        }
        return "stray (remembered)";
    }

    private static boolean inPhase(long gap) {
        if (gap < PERIOD - TRUSTED_PAIR) return false;
        return Math.floorMod(gap + TRUSTED_PAIR, (long) PERIOD) <= 2L * TRUSTED_PAIR;
    }

    /** The rules before the phase is locked, and every rule off a trusted clock. */
    private static String untrustedOrFirstHit(long t, boolean strong, int off, String why) {
        boolean fits = Math.abs(off) <= SNAP;
        // The first hit after the line is Goldor's wherever it lands; the start phase is only a prediction.
        boolean first = !locked && t - startTick >= MIN_FIRST_HIT;
        boolean pair = false;
        if (unexplained != Long.MIN_VALUE) {
            long gap = t - unexplained;
            // Within 6: off Hypixel the clock can run at the wrong rate between time packets.
            long rem = Math.floorMod(gap + 6, (long) PERIOD);
            pair = gap >= PERIOD - 6 && gap <= 3L * PERIOD + 6 && rem <= 12;
        }
        if (fits || strong || pair || first) {
            boolean wasLockedBefore = locked;
            String result = fits ? (wasLockedBefore ? "fits" : "first hit, fits the start phase") : "re-locked";
            if (!fits) {
                relocks++;
                LOGGER.info("[TickTimers] Goldor tick re-locked by {} ({} ticks off the old phase{})", why, off,
                        first ? ", the first hit" : pair ? ", a period after an earlier hit" : "");
            }
            // Once locked, a hit within NOISE ticks is the same phase seen a tick late (health is read at the end of the
            // client tick): the anchor stays, so the line never steps back up on an ordinary hit.
            boolean wasLocked = wasLockedBefore && !first;
            if (!(wasLocked && fits && Math.abs(off) <= NOISE)) {
                anchor = t;
            }
            locked = true;
            lastAccepted = t;
            unexplained = Long.MIN_VALUE;
            return result;
        }
        unexplained = t;
        return "stray";
    }

    /** Client tick: your own health dropping, and other players' hurt animations starting, are hits. */
    static void clientTick(Minecraft client) {
        if (!active || client.player == null || client.level == null) {
            lastHealth = Float.NaN;
            return;
        }
        float h = client.player.getHealth();
        boolean self = !Float.isNaN(lastHealth) && h < lastHealth - 0.01f;
        lastHealth = h;
        int others = 0;
        for (AbstractClientPlayer p : client.level.players()) {
            if (p == client.player) continue;
            Integer prev = HURT.put(p.getId(), p.hurtTime);
            if (prev != null && p.hurtTime > prev) {
                others++;
            }
        }
        int hit = (self ? 1 : 0) + others;
        // A lone teammate's hurt could be anything; your own health drop, or two players at once, is a hit.
        if (self || hit >= 2) {
            onHit(now(), hit >= 2 ? Kind.MULTI : Kind.SELF, self ? (others > 0 ? "your health and " + others
                    + " teammate(s)" : "your health") : others + " players hurt at once");
        }
    }

    /** A mask or Phoenix proc line, in P3 Goldor's tick. A trusted clock reads it now; otherwise at the end of this client tick. */
    static synchronized void onProc() {
        if (active && PerTickServerClock.trusted()) {
            onHit(now(), Kind.PROC, "a mask proc");
        } else {
            procPending = active;
        }
    }

    /** End of every client tick, before {@link #clientTick}: puts this tick's chat-time events on the end-of-tick clock. */
    public static synchronized void endOfTick() {
        if (startReadAt != Long.MIN_VALUE) {
            long shift = now() - startReadAt;
            // Anything over a few ticks is not a same-tick read and moves nothing.
            if (shift >= 0 && shift <= 3) {
                anchor += shift;
                startTick += shift;
            }
            startReadAt = Long.MIN_VALUE;
        }
        if (procPending) {
            procPending = false;
            onHit(now(), Kind.PROC, "a mask proc");
        }
    }


    public static synchronized List<Integer> testOffsetsAtHits() { return new ArrayList<>(OFFSETS_AT_HITS); }

    public static synchronized int testRelocks() { return relocks; }

    /** Testkit: a hit at the clock's current tick, as the client would observe it. */
    public static void testHitNow(boolean strong) { onHit(now(), strong, "the testkit"); }

    /** Testkit: a hit of one kind ("PROC", "MULTI", "SELF") at the clock's current tick. */
    public static void testHitKindNow(String kind) { onHit(now(), Kind.valueOf(kind), "the testkit (" + kind + ")"); }
}
