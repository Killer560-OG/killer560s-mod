package com.killer560.hub.f7spots;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.witherdragons.WitherDragon;

import java.util.Locale;

/**
 * Which part of the F7/M7 fight an aim spot belongs to; the phase gate reuses {@link Floor7Tracker}. Dragons: Red = Power, Orange = Flame, Green = Apex, Blue = Ice, Purple = Soul.
 */
public enum AimSituation {
    ANY("Any"),
    P1_MAXOR("P1 Maxor"),
    P2_STORM("P2 Storm"),
    P3_TERMS("P3 Goldor"),
    P4_NECRON("P4 Necron"),
    P5_RED("P5 Red (Power)"),
    P5_ORANGE("P5 Orange (Flame)"),
    P5_GREEN("P5 Green (Apex)"),
    P5_BLUE("P5 Blue (Ice)"),
    P5_PURPLE("P5 Purple (Soul)");

    private static final WitherDragon[] DRAGONS = WitherDragon.values();

    public final String label;

    AimSituation(String label) {
        this.label = label;
    }

    /** The wither fought in {@code phase}, else {@link #ANY} (the dragons, or no known phase). */
    public static AimSituation of(Floor7Tracker.Phase phase) {
        return switch (phase) {
            case P1 -> P1_MAXOR;
            case P2 -> P2_STORM;
            case P3 -> P3_TERMS;
            case P4 -> P4_NECRON;
            default -> ANY;
        };
    }

    /** @return whether this situation is "live" for the given tracker phase (ANY is always live). */
    public boolean activeIn(Floor7Tracker.Phase phase) {
        return this == ANY || (dragon() != null ? phase == Floor7Tracker.Phase.P5 : this == of(phase));
    }

    /** The dragon a P5 situation is for (both enums list them in the same order), else null. */
    public WitherDragon dragon() {
        int i = ordinal() - P5_RED.ordinal();
        return i < 0 ? null : DRAGONS[i];
    }

    /** Never throws - an unknown / hand-typo'd value in the JSON falls back to {@link #ANY}. */
    public static AimSituation parse(String s) {
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ANY;
        }
    }
}
