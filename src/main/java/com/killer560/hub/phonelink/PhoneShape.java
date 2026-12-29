package com.killer560.hub.phonelink;

/**
 * How large the picture is and how many a second go out, by what the line carries for it. The library alone would keep 60 a second and shrink
 * the picture down to 240 lines. At equal bits the full size looks better than every smaller one, menus and text most of all, until the encoder
 * cannot make it any coarser and sends more than the line takes; before that point half the pictures save more than a smaller size does.
 */
final class PhoneShape {

    /** @param down how many times smaller than the game's picture. @param h265 @param h264 kbit/s it needs, by what it is sent as */
    record Step(double down, int fps, double h265, double h264) { }

    static final Step[] STEPS = {new Step(1, 60, 650, 1100), new Step(1, 30, 330, 750), new Step(4 / 3.0, 30, 230, 450), new Step(2, 30, 0, 0)};
    private static final double SPARE = 1.2;
    private static final long BETTER_MS = 1500, LARGER_MS = 3000;

    private int step;
    private double carried = Double.NaN;
    private long enoughSince = Long.MIN_VALUE;

    /** @param kbit what the line leaves for the picture now, looked at every {@link PhoneRoom#STEP_MS}. @param h265 whether it goes out as H.265 */
    Step look(double kbit, boolean h265, long now) {
        if (!(kbit > 0)) return STEPS[step];
        // One loss takes the picture's share away for a moment: resends come first.
        carried = Double.isNaN(carried) ? kbit : (carried + kbit) / 2;
        int before = step;
        while (step < STEPS.length - 1 && carried < needs(step, h265)) step++;
        if (step != before || step == 0 || carried < needs(step - 1, h265) * SPARE) {
            enoughSince = Long.MIN_VALUE;
        } else if (enoughSince == Long.MIN_VALUE) {
            enoughSince = now;
        } else if (now - enoughSince >= (STEPS[step].down == STEPS[step - 1].down ? BETTER_MS : LARGER_MS)) {
            step--;
            enoughSince = Long.MIN_VALUE;
        }
        return STEPS[step];
    }

    private static double needs(int step, boolean h265) { return h265 ? STEPS[step].h265 : STEPS[step].h264; }
}
