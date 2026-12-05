package com.killer560.hub.roomdatabase;

import java.util.List;

/** One room of {@code rooms-modern.json}; field names match the file so Gson reads it directly (see {@link RoomDatabase}). */
public final class RoomEntry {
    public String name;
    public String type;
    public String shape;
    public int[] cores;
    public SecretDetails secretDetails;
    public SecretCoords secretCoords;
    public int trappedChests;
    public int reviveStones;
    public int secrets;
    public int crypts;

    public static final class SecretDetails {
        public int redstoneKey;
        public int wither;
        public int bat;
        public int item;
        public int chest;
    }

    public static final class SecretCoords {
        public List<Pos> redstoneKey;
        public List<Pos> wither;
        public List<Pos> bat;
        public List<Pos> item;
        public List<Pos> chest;
        public List<Pos> lever;
    }

    public static final class Pos {
        public int x;
        public int y;
        public int z;
    }
}
