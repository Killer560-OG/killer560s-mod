package com.killer560.hub.livemap;

/**
 * The Dungeon Map's color themes. A palette is one color per {@link #SLOT_NAMES} slot. Real Map is Hypixel's own map
 * colors; NoammAddons, Odin and Devonian are those mods' default map colors; Custom is one of his saved schemes. A
 * slot holding {@link #FOLLOW} has no color of its own ({@link #effective}).
 */
public final class MapThemes {

    public static final int NORMAL = 0;
    public static final int ENTRANCE = 1;
    public static final int PUZZLE = 2;
    public static final int TRAP = 3;
    public static final int MINIBOSS = 4;
    public static final int FAIRY = 5;
    public static final int BLOOD = 6;
    public static final int RARE = 7;
    public static final int UNOPENED = 8;
    public static final int WITHER_DOOR = 9;
    public static final int NORMAL_DOOR = 10;
    public static final int BLOOD_DOOR = 11;
    public static final int FAIRY_DOOR = 12;
    public static final int UNOPENED_DOOR = 13;
    public static final int GREEN_TEXT = 14;
    public static final int CLEARED_TEXT = 15;
    public static final int FAILED_TEXT = 16;
    public static final int OTHER_TEXT = 17;
    public static final int PLAYER_NAME = 18;
    public static final int BACKGROUND = 19;
    public static final int BORDER = 20;
    public static final int COUNT = 21;

    public static final int FOLLOW = 0;

    public static final String[] SLOT_NAMES = {"Normal", "Entrance", "Puzzle", "Trap", "Miniboss", "Fairy", "Blood",
            "Rare", "Unexplored", "Wither Door", "Normal Door", "Blood Door", "Fairy Door", "Unopened Door",
            "Green Text", "Cleared Text", "Failed Text", "Other Text", "Player Name", "Background", "Border"};

    /**
     * Theme "Real Map" (saved as {@code REAL}), matching Hypixel's own map. Blood stays our #FF0000 (the reference is
     * 178,0,0). Its border follows the menu theme.
     */
    static final int[] REAL = {0xFF794600, 0xFF00FF00, 0xFF7B007B, 0xFFFF8200, 0xFFFFC800, 0xFFE39BE2, 0xFFFF0000,
            0xFFB2B2B2, 0xFF414141, 0xFF000000, FOLLOW, FOLLOW, FOLLOW, FOLLOW,
            0xFF55FF55, 0xFFFFFFFF, 0xFFFF0000, 0xFFAAAAAA, 0xFFFFFFFF, FOLLOW, FOLLOW};

    /** The room colors that style draws, blood 178,0,0 for the room and its door; the Fairy door is a plain door. */
    static final int[] NOAMM = {0xFF794600, 0xFF00FF00, 0xFF7B007B, 0xFFFF8200, 0xFFFFC800, 0xFFE39BE2, 0xFFB20000,
            0xFFB2B2B2, 0xFF414141, 0xFF101010, FOLLOW, FOLLOW, 0xFF794600, FOLLOW,
            0xFF55FF55, 0xFFFFFFFF, 0xFFFF0000, 0xFFAAAAAA, 0xFFFFFFFF, 0x32FFFFFF, 0xFFFFFFFF};

    static final int[] ODIN = {0xFF6B3A11, 0xFF148500, 0xFF750085, 0xFFD87F33, 0xFFFEDF00, 0xFFE000FF, 0xFFFF0000,
            0xFF6B3A11, 0xFF282828, 0xFF000000, 0xFF4B290C, FOLLOW, 0xFF9D00B3, 0xFF1C1C1C,
            0xFF55FF55, 0xFFFFFFFF, 0xFFFF5555, 0xFF646464, 0xFF464646, 0x19000000, 0xFF000000};

    static final int[] DEVONIAN = {0xFF6B3A11, 0xFF148500, 0xFF750085, 0xFFD87F33, 0xFFFEDF00, 0xFFE000FF, 0xFFFF0000,
            0xFFFFCB59, 0xFF414141, 0xFF000000, FOLLOW, FOLLOW, FOLLOW, FOLLOW,
            0xFF55FF55, 0xFFFFFFFF, 0xFFFF5555, 0xFFAAAAAA, 0xFFFFFFFF, 0x5E020101, 0xFF000000};

    /** The map item's own colors decoded from Hypixel's MapColor bytes. Kept for the old config migration, which tells a stock palette from a hand-picked one by comparing against it. */
    static final int[] HYPIXEL_ITEM = stock(0xFF724318, 0xFF00FF00, 0xFFB24CD8, 0xFFD87F33, 0xFFE5E533, 0xFFF27FA5,
            0xFFFF0000, 0xFFB2B2B2, 0xFF414141, 0xFF101010);

    /** {@link #REAL} with these room colors over its first slots. */
    private static int[] stock(int... rooms) {
        int[] out = REAL.clone();
        System.arraycopy(rooms, 0, out, 0, rooms.length);
        return out;
    }

    /** The Map Theme choices, in the order the setting steps through them. */
    public enum Theme {
        REAL("Real Map"),
        NOAMM("NoammAddons"),
        ODIN("Odin"),
        DEVONIAN("Devonian"),
        CUSTOM("Custom");

        public final String label;

        Theme(String label) {
            this.label = label;
        }

        /** A saved name; anything unknown (a removed theme too) is Real Map. */
        public static Theme parse(String s) {
            if (s != null) {
                for (Theme t : values()) {
                    if (t.name().equalsIgnoreCase(s.trim())) {
                        return t;
                    }
                }
            }
            return REAL;
        }
    }

    private MapThemes() {
    }

    /** A copy of Hypixel's own colors. */
    public static int[] real() {
        return REAL.clone();
    }

    /** The palette a non-Custom theme paints with. Callers must not change the array. */
    static int[] preset(Theme theme) {
        return switch (theme) {
            case NOAMM -> NOAMM;
            case ODIN -> ODIN;
            case DEVONIAN -> DEVONIAN;
            default -> REAL;
        };
    }

    /** The color a slot paints: its own, else what it follows. */
    static int effective(int[] colors, int slot) {
        if (colors[slot] != FOLLOW) {
            return colors[slot];
        }
        return switch (slot) {
            case NORMAL_DOOR -> colors[NORMAL];
            case BLOOD_DOOR -> colors[BLOOD];
            case FAIRY_DOOR -> colors[FAIRY];
            case UNOPENED_DOOR -> colors[UNOPENED];
            case BACKGROUND -> LiveMapConfig.DEFAULT_MAP_BACKGROUND;
            default -> LiveMapConfig.DEFAULT_MAP_BORDER;
        };
    }

    /** One saved Custom scheme: a name and its ten colors. */
    public static final class Scheme {
        public String name;
        public final int[] colors;

        public Scheme(String name, int[] colors) {
            this.name = name;
            this.colors = new int[COUNT];
            int[] src = colors == null ? REAL : colors;
            for (int i = 0; i < COUNT; i++) {
                this.colors[i] = i < src.length ? src[i] : REAL[i];
            }
        }
    }

    public static final int MAX_SCHEME_NAME = 24;

    static String cleanName(String s) {
        String n = s == null ? "" : s.trim();
        return n.length() > MAX_SCHEME_NAME ? n.substring(0, MAX_SCHEME_NAME) : n;
    }
}
