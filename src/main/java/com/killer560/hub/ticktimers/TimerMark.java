package com.killer560.hub.ticktimers;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.PerTickServerClock;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * A tick timer's start: the server-tick clock, wall clock and raw ping count then, so each proc logs how far each moved.
 * Ticks vs wall time disagreeing is lag; ticks vs pings disagreeing is the clock running off the pings.
 */
record TimerMark(long tick, long wallMs, long pings) {

    private static final Logger LOGGER = ModLog.get("killer560smod-ticktimers");

    static TimerMark now() {
        return new TimerMark(PerTickServerClock.now(), System.currentTimeMillis(), PerTickServerClock.rawPings());
    }

    /** "83 server ticks, 4160 ms (83.2 ticks of wall time), 83 pings, trusted" since this mark. */
    String since() {
        long ticks = PerTickServerClock.now() - tick;
        long wall = System.currentTimeMillis() - wallMs;
        return String.format(Locale.US, "%d server ticks, %d ms (%.1f ticks of wall time), %d pings, %s", ticks, wall,
                wall / 50.0, PerTickServerClock.rawPings() - pings, PerTickServerClock.trusted() ? "trusted" : "untrusted");
    }

    /** One compact INFO line for a timer reaching its end. */
    static void proc(String name, TimerMark from) {
        if (from != null) {
            LOGGER.info("[TickTimers] {} proc: {} since its line", name, from.since());
        }
    }
}
