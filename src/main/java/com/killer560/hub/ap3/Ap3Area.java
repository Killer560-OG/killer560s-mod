package com.killer560.hub.ap3;

import java.util.Locale;

/**
 * Which set of nodes a chain belongs to. There is exactly one, the boss room, kept as an enum so the dungeon proper
 * can be another constant later.
 * <p>
 * Chains are keyed {@code "BOSS"} / {@code "BOSS:MAGE"}. Older per-section keys ({@code "S3"}, {@code "P1"},
 * {@code "P4:TANK"}) still load as this area, and chains that collide because of it are merged, see
 * {@code Ap3Store.readChain}.
 */
public enum Ap3Area {

    /** The F7/M7 boss room, end to end. */
    BOSS;

    /** Stable file / chat key. */
    public String key() {
        return "BOSS";
    }

    public String label() {
        return "Boss";
    }

    /**
     * The area a chain key names, or null when it is not one. Accepts the old {@code "S1".."S5"} and
     * {@code "P1".."P5"} keys, with or without a {@code ":CLASS"} suffix; anything else is refused.
     */
    public static Ap3Area parseKey(String key) {
        if (key == null) {
            return null;
        }
        String t = key.trim().toUpperCase(Locale.ROOT);
        int colon = t.indexOf(':');
        String s = colon < 0 ? t : t.substring(0, colon);
        if (s.equals("BOSS")) {
            return BOSS;
        }
        if (s.length() == 2 && (s.charAt(0) == 'S' || s.charAt(0) == 'P')
                && s.charAt(1) >= '1' && s.charAt(1) <= '5') {
            return BOSS;
        }
        return null;
    }

    @Override
    public String toString() {
        return key();
    }
}
