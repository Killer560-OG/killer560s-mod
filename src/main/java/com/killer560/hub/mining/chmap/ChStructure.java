package com.killer560.hub.mining.chmap;

import java.util.Locale;

/**
 * The named structures of the Crystal Hollows. Nothing here carries a position: Hypixel places them differently in
 * every lobby, so a structure's extent is LEARNED per lobby (legit: by standing inside it; cheat: by scanning) and
 * thrown away on a lobby change. The Crystal Nucleus is the exception (fixed coordinate in every lobby): listed for
 * naming and colour, never discovered.
 */
public enum ChStructure {

    CRYSTAL_NUCLEUS("Crystal Nucleus", 0xFFB44DFF),
    JUNGLE_TEMPLE("Jungle Temple", 0xFF4CAF50),
    MINES_OF_DIVAN("Mines of Divan", 0xFF4DD0E1),
    GOBLIN_QUEENS_DEN("Goblin Queen's Den", 0xFFFFB300),
    LOST_PRECURSOR_CITY("Lost Precursor City", 0xFF7E57C2),
    KHAZAD_DUM("Khazad-dûm", 0xFFEF5350),
    FAIRY_GROTTO("Fairy Grotto", 0xFFF06292),
    DRAGONS_LAIR("Dragon's Lair", 0xFF8D6E63),
    CORLEONE("Corleone", 0xFFE0E0E0),
    // Spots only the cheat Structure Scanner finds (no sidebar area names them), so its every find reaches the map.
    GOBLIN_KING("Goblin King", 0xFFC62828),
    KEY_GUARDIAN("Key Guardian Spiral", 0xFF9CCC65),
    ODAWA("Odawa", 0xFFFFEE58);

    public final String displayName;

    /** Border colour on the map. Distinct enough to tell apart at map scale, not a theme choice. */
    public final int colour;

    ChStructure(String displayName, int colour) {
        this.displayName = displayName;
        this.colour = colour;
    }

    /**
     * The structure a sidebar/area string names, or null. Matched loosely (the wording is Hypixel's) but only on each
     * name's distinctive part, so the Jungle biome never matches the Jungle Temple.
     */
    public static ChStructure fromAreaName(String area) {
        if (area == null || area.isBlank()) {
            return null;
        }
        String s = area.toLowerCase(Locale.ROOT);
        if (s.contains("nucleus")) {
            return CRYSTAL_NUCLEUS;
        }
        if (s.contains("jungle temple")) {
            return JUNGLE_TEMPLE;
        }
        if (s.contains("divan")) {
            return MINES_OF_DIVAN;
        }
        if (s.contains("goblin queen") || s.contains("queen's den")) {
            return GOBLIN_QUEENS_DEN;
        }
        if (s.contains("precursor city")) {
            return LOST_PRECURSOR_CITY;
        }
        if (s.contains("khazad")) {
            return KHAZAD_DUM;
        }
        if (s.contains("fairy grotto")) {
            return FAIRY_GROTTO;
        }
        if (s.contains("dragon's lair") || s.contains("dragons lair")) {
            return DRAGONS_LAIR;
        }
        return null;
    }

    /** The enum constant for a saved name, or null - tolerant of a name that no longer exists. */
    public static ChStructure byName(String name) {
        if (name == null) {
            return null;
        }
        for (ChStructure s : values()) {
            if (s.name().equals(name)) {
                return s;
            }
        }
        return null;
    }

    /** The zone this structure lies in, from its fixed home or (Fairy Grotto, Dragon's Lair, anywhere) its position. */
    public com.killer560.hub.miningqol.CrystalHollowsWalls.Zone zone(double x, double y, double z) {
        var Z = com.killer560.hub.miningqol.CrystalHollowsWalls.Zone.class;
        return switch (this) {
            case JUNGLE_TEMPLE, KEY_GUARDIAN, ODAWA -> Z.getEnumConstants()[0];
            case MINES_OF_DIVAN, CORLEONE -> Z.getEnumConstants()[1];
            case GOBLIN_QUEENS_DEN, GOBLIN_KING -> Z.getEnumConstants()[2];
            case LOST_PRECURSOR_CITY -> Z.getEnumConstants()[3];
            case KHAZAD_DUM -> Z.getEnumConstants()[4];
            default -> y < 80 ? Z.getEnumConstants()[4]
                    : x <= 576 && z <= 576 ? Z.getEnumConstants()[0]
                    : x > 448 && z <= 576 ? Z.getEnumConstants()[1]
                    : x <= 576 ? Z.getEnumConstants()[2] : Z.getEnumConstants()[3];
        };
    }

    /** ARGB of this structure's waypoint at (x, y, z): its zone's Crystal Hollows Walls color. */
    public int zoneColor(double x, double y, double z) {
        return 0xFF000000 | com.killer560.hub.miningqol.MiningQolConfig.getInstance().getChWallColor(zone(x, y, z));
    }
}
