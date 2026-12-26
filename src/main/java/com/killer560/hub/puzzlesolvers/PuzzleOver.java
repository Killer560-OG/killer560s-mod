package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.cheatutils.SecretAuraFeature;

/** Whether a room's puzzle is solved or failed, so the answer its solver still holds is not drawn. Not asked anew every frame. */
final class PuzzleOver {

    private static final long ASK_EVERY_MS = 100;
    private static String askedRoom;
    private static long askedMs;
    private static boolean over;

    private PuzzleOver() {
    }

    static boolean in(String room) {
        long now = System.currentTimeMillis();
        if (now - askedMs >= ASK_EVERY_MS || !room.equals(askedRoom)) {
            askedMs = now;
            askedRoom = room;
            over = SecretAuraFeature.puzzleDone(room);
        }
        return over;
    }
}
