package com.killer560.hub.roomsim;

import com.killer560.hub.gui.ThemedSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;

/**
 * A whole-number slider for the generate panel, built on vanilla's slider through {@link ThemedSliderButton}, snapping
 * to integers. The far right is RANDOM: the track has ONE EXTRA STOP past {@code max}, so {@code max} stays reachable,
 * and whoever resolves {@link #RANDOM} draws inside {@code min..max}.
 */
public final class SimSlider extends ThemedSliderButton {

    /** What {@link #intValue()} reports when the handle is at the far right. */
    public static final int RANDOM = Integer.MIN_VALUE;

    private final String label;
    private final int min;
    private int max;
    private final IntConsumer onChange;

    /** The top of the TRACK, which is one past the top of the range - that last stop is {@link #RANDOM}. */
    private int track;

    public SimSlider(int x, int y, int width, String label, int min, int max, int value, IntConsumer onChange) {
        super(x, y, width, 20, Component.empty(), fraction(value, min, max + 1));
        this.label = label;
        this.min = min;
        this.max = max;
        this.track = max + 1;
        this.onChange = onChange;
        updateMessage();
    }

    /** Where the handle sits for a given value. {@link #RANDOM} is the far right. Guards against min == top. */
    private static double fraction(int value, int min, int top) {
        if (top <= min) return 0.0;
        return value == RANDOM ? 1.0 : (double) (Math.max(min, Math.min(top, value)) - min) / (top - min);
    }

    /** The top value, which can move (the designer's Puzzles slider follows Rooms to blood and the floor). */
    public int max() { return max; }

    /**
     * Moves the top to {@code newMax}: a value above it comes down to it (and is reported, so the caller's copy follows);
     * Random stays Random, now drawn from the new range.
     */
    public void setMax(int newMax) {
        int v = intValue();
        this.max = Math.max(min, newMax);
        this.track = this.max + 1;
        if (v != RANDOM && v > this.max) {
            v = this.max;
            onChange.accept(v);
        }
        this.value = fraction(v, min, track);
        updateMessage();
    }

    /** @return the chosen number, or {@link #RANDOM} when the handle is at the far right */
    public int intValue() {
        int raw = (int) Math.round(min + this.value * (track - min));
        return raw > max ? RANDOM : raw;
    }

    @Override
    protected void updateMessage() {
        int v = intValue();
        setMessage(v == RANDOM
                ? Component.literal(label + ": §6Random §7(" + min + "-" + max + ")")
                : Component.literal(label + ": §6" + v));
    }

    @Override
    protected void applyValue() {
        int v = intValue();
        // Snapped back onto the stop it reports, so the handle cannot sit between two values while the
        // label claims one of them.
        this.value = fraction(v, min, track);
        onChange.accept(v);
    }
}
