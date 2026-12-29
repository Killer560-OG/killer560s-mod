package com.killer560.hub.phonelink;

/**
 * When to look for more room on the way to the phone. WebRTC looks by itself only for shared screens: after a weak moment its estimate stays far
 * too low, for good if the small picture needs little. A look is a few packets sent quickly, never a higher speed that is only hoped for.
 */
final class PhoneRoom {

    static final long STEP_MS = 500;
    private static final long LONGEST_MS = 1500, FULL_AGAIN_MS = 10_000, SETTLED_MS = 5000;
    /** From here on, in kbit/s, the full picture in motion is no coarser than what the library would shrink it for. */
    private static final double FULL = 1300, PLENTY = 2500;

    private final double most;
    private double asked, fullAt = Double.NEGATIVE_INFINITY, fullRoom, smallSince = Double.NaN;
    private long at, wait = STEP_MS;
    private boolean vain;

    /** @param most kbit/s the picture ever takes */
    PhoneRoom(double most) { this.most = most; }

    /** Whether a picture that was made smaller can have its full size again. If it had to shrink once more, that stands for a while, or until there is far more room. */
    boolean full(double room, boolean smaller, long now) {
        if (!smaller) smallSince = Double.NaN;
        else if (Double.isNaN(smallSince)) smallSince = now;
        // Just after it shrank the estimate may be an old one, and with little to spare what still waits has to go out first: else the picture stands.
        double small = now - smallSince;
        if (!(small >= (room >= PLENTY ? 1000 : SETTLED_MS)) || !(room >= FULL) || now - fullAt < FULL_AGAIN_MS && room < fullRoom * 1.8) return false;
        fullAt = now;
        fullRoom = room;
        return true;
    }

    /** @param room the estimate now, in kbit/s. @return the speed to look for, in kbit/s, or 0 for not now */
    double look(double room, long now) {
        if (!(room > 0) || room > most * 0.9) {
            asked = 0;
            wait = STEP_MS;
            return 0;
        }
        if (asked > 0) {
            if (now - at < wait) return 0;
            // Nothing found: what is there is all there is, so look less often and less far.
            vain = room < asked * 1.15;
            wait = vain ? Math.min(LONGEST_MS, wait * 2) : STEP_MS;
            if (vain && now - at < wait) return 0;
        } else {
            vain = false;
        }
        asked = room;
        at = now;
        return Math.min(most, room * (vain ? 2 : 3));
    }
}
