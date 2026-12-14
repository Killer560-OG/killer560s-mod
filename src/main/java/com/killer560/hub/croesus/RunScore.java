package com.killer560.hub.croesus;

import com.killer560.hub.runsummary.RunHistoryStore;
import com.killer560.hub.runsummary.RunRecord;

/**
 * The score of the run a Croesus run view stands for, read from the run history: the finished run of that floor whose end
 * lies at the run's completion time (Croesus gives it as "Completed: N minutes ago" or the chests' expiry), within the
 * page's own rounding. Hypixel's real "Team Score", never the mod's estimate; -1 when no single run fits, never a guess
 * (how-lucky-seen-1203: How Lucky Are You gives a chest its odds from this).
 */
final class RunScore {
    private static final long SLACK_MS = 90_000L;

    private RunScore() {
    }

    static int of(String floor, CroesusRunMemory.Run run) {
        return run == null ? -1 : of(floor, CroesusRunMemory.completedAt(run), run.tolMs);
    }

    static int of(String floor, long completedAtMs, long tolMs) {
        int found = -1;
        int fits = 0;
        for (RunRecord r : RunHistoryStore.runs()) {
            if (r.hypixelScore() >= 0 && RunHistoryStore.floorKey(r).equals(floor)
                    && Math.abs(r.endedAtMs() - completedAtMs) <= tolMs + SLACK_MS) {
                fits++;
                found = r.hypixelScore();
            }
        }
        return fits == 1 ? found : -1;
    }
}
