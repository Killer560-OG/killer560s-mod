package com.killer560.hub.autosecret;

import com.killer560.hub.autopuzzles.AutoPuzzlesConfig;
import com.killer560.hub.puzzlesolvers.QuizState;

/** Auto Secret's run state for the Quiz. The deciding is {@code AutoSecretFeature.decideQuiz}; this holds what a run has tried. */
final class QuizPlan {

    /** Tries at starting it (a walk into the room, a wait for his first line) before it is left to the rest of the run. */
    static final int MAX_START_TRIES = 2;

    /** Trips there that may find no way, each from another stand, before it is left to the rest of the run. */
    static final int MAX_FAILED_TRIPS = 4;
    private static int startTries;
    private static int failedTrips;
    private static boolean gaveUp;

    private QuizPlan() {
    }

    static void reset() {
        startTries = 0;
        failedTrips = 0;
        gaveUp = false;
    }

    /** Quiz First is on and Auto Quiz can answer. */
    static boolean wanted() {
        return AutoSecretConfig.getInstance().isQuizFirst() && AutoPuzzlesConfig.getInstance().isAutoQuizEnabled();
    }

    /** This run has an answer to be back on time for: wanted, not given up, begun, and not only the last answer left ({@link #lastFree}). */
    static boolean running() {
        return wanted() && !gaveUp && QuizState.inProgress() && !lastFree();
    }

    /** Only the last answer is left to a Dungeon Autopilot that plans its waits: it starts no countdown, so it is one more stop of the route. */
    static boolean lastFree() {
        return QuizState.answeredCount() == 2 && AutoSecretFeature.pilotDrives() && Autopilot.plansWaits()
                && AutoSecretConfig.getInstance().leavesQuiz();
    }

    static boolean gaveUp() {
        return gaveUp;
    }

    /** {@code why} names the cause at the call site; the callers log it themselves. */
    static void giveUp(String why) {
        gaveUp = true;
    }

    /** One more try at starting it; false when the tries are used up. */
    static boolean tryStart() {
        return ++startTries <= MAX_START_TRIES;
    }

    /** A trip to the Quiz failed: {@code giveUp} after the usual retries. He never walked in, so it was no try at starting it. */
    static void tripFailed(boolean giveUpNow) {
        if (startTries > 0 && !QuizState.started()) {
            startTries--;
            giveUpNow |= ++failedTrips > MAX_FAILED_TRIPS;
        }
        if (giveUpNow) {
            giveUp("could not get to the Quiz");
        }
    }
}
