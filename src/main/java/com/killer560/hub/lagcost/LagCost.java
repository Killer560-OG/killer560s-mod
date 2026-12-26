package com.killer560.hub.lagcost;

import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.util.StallLag;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/**
 * Lag Cost: one chat line at the end of a run with the time lag took from it, in three parts that never count the same moment
 * twice. The server's part is {@link StallLag}. A stall that {@link StallLag} sees paid back by a burst was no server lag: the
 * ticks ran on time and reached you late, because your game was frozen (seen as a gap between two client ticks) or, when it was
 * not, because the connection held them.
 */
public final class LagCost {

    public static final IslandConfig CFG = IslandConfig.of("lagcost", "settings");

    private static final long TICK_MS = 50L;
    /** A part that adds up to less is noise and left out. */
    private static final long LEAST_MS = 150L;
    /** Hypixel's score card comes as many lines: the line goes under all of them. */
    private static final int TELL_AFTER_TICKS = 10;

    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static long serverMs, pcMs, connectionMs;
    /** This run was counted and not told yet. */
    private static boolean owed;
    private static boolean serverSeen;
    private static int tellIn;
    /** The last tick counted, so the next one is measured from it. */
    private static boolean counting;
    private static long lastMs, lastLagMs, lastPaidMs;
    /** How much of what gets paid back until {@code frozenUntilMs} was the game's own freeze. */
    private static long frozenMs, frozenUntilMs;

    private LagCost() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LagCost.tick",
                FeatureBits.register("Lag Cost", CFG::isEnabledRaw), LagCost::tick));
    }

    private static void tick(Minecraft mc) {
        boolean on = CFG.isEnabled();
        if (RUN.newRun(mc.level) || !on) {
            serverMs = pcMs = connectionMs = 0L;
            owed = serverSeen = counting = false;
            tellIn = 0;
        }
        if (tellIn > 0 && --tellIn == 0) {
            tell();
        }
        if (!on || DungeonRun.ended() || DungeonRun.holding() || !DungeonRun.underway()) {
            if (owed && DungeonRun.ended()) {
                owed = false;
                tellIn = TELL_AFTER_TICKS;
            }
            counting = false; // a gap spent elsewhere, such as loading back in, is not lag
            return;
        }
        count(PerTickServerClock.wallMs(), StallLag.lagMs(), StallLag.paidBackMs());
        serverSeen |= PerTickServerClock.trusted();
        owed = counting = true;
    }

    private static void count(long now, long lag, long paid) {
        if (counting) {
            long over = now - lastMs - TICK_MS;
            if (over > TICK_MS) {
                frozenMs = Math.max(over, now <= frozenUntilMs ? frozenMs : 0L);
                frozenUntilMs = now + StallLag.PAYBACK_MS;
            }
            if (over > StallLag.STALL_MS) {
                pcMs += over;
            }
            serverMs += lag - lastLagMs;
            long back = paid < lastPaidMs ? paid : paid - lastPaidMs; // a new connection counts from zero
            if (back > 0L) {
                long own = now <= frozenUntilMs ? Math.min(back, frozenMs) : 0L;
                frozenMs -= own;
                connectionMs += back - own;
            }
        }
        lastMs = now;
        lastLagMs = lag;
        lastPaidMs = paid;
    }

    private static void tell() {
        long server = tenths(serverMs), pc = tenths(pcMs), connection = tenths(connectionMs);
        long all = server + pc + connection;
        String parts = part("server", server) + part("your PC", pc) + part("connection", connection);
        ModChat.send("Lag Cost", ModChat.text(all == 0L ? "No time lost to lag" : "Lost "),
                ModChat.value(all == 0L ? "" : seconds(all) + " s"),
                ModChat.text(all == 0L ? "" : ": " + parts.substring(2)),
                ModChat.dim(serverSeen ? "" : " (the server's lag could not be read)"));
    }

    private static long tenths(long ms) {
        return ms < LEAST_MS ? 0L : Math.round(ms / 100.0);
    }

    private static String part(String name, long tenths) {
        return tenths == 0L ? "" : ", " + name + " " + seconds(tenths);
    }

    private static String seconds(long tenths) {
        return String.format(Locale.ROOT, "%d.%d", tenths / 10, tenths % 10);
    }
}
