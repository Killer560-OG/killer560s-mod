package com.killer560.hub.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Every identifier translation the Cross-Mod Bridge does. Pure data (no Minecraft classes) so the codec harness loads it outside the game. */
public final class BridgeTables {

    private BridgeTables() {
    }

    /**
     * One dungeon room. {@code name} is NoammAddons' exact {@code roomsByName} key, which is also what our map scan
     * produces, so only Devonian needs translation. {@code devonianId} is Devonian's fixed per-room
     * {@code RoomData.roomID} (not a run-local index); -1 = none. Bomb Defuse has no counterpart and is absent.
     */
    public record Room(String name, int secrets, int devonianId) {
    }

    private static Room row(String name, int secrets, int devonianId) {
        return new Room(name, secrets, devonianId);
    }

    /** Devonian id shared by two of our rooms: the caller must disambiguate from its own map scan or drop the message. */
    public static final int DEVONIAN_BLAZE_ID = 10;

    private static final List<Room> ROOMS = List.of(
            row("Admin", 0, 105),
            row("Altar", 6, 134),
            row("Andesite", 2, 93),
            row("Archway", 3, 82),
            row("Arrow Trap", 1, 97),
            row("Atlas", 6, 34),
            row("Balcony", 4, 27),
            row("Banners", 1, 7),
            row("Basement", 1, 64),
            row("Beams", 2, 62),
            row("Big Red Flag", 2, 26),
            row("Black Flag", 3, 119),
            row("Blood", 0, 15),
            row("Blue Skulls", 1, 38),
            row("Boulder", 0, 83),
            row("Bridges", 6, 50),
            row("Buttons", 5, 88),
            row("Cage", 1, 32),
            row("Cages", 2, 25),
            row("Carpets", 1, 142),
            row("Cathedral", 8, 76),
            row("Catwalk", 6, 8),
            row("Cell", 1, 69),
            row("Chains", 2, 84),
            row("Chambers", 5, 121),
            row("Cobble Wall Pillar", 2, 87),
            row("Creeper Beams", 0, 51),
            row("Criss Cross", 1, 140),
            row("Crypt", 5, 78),
            row("Deathmite", 6, 37), // Devonian name has a zero-width space
            row("Default", 0, 68),
            row("Diagonal", 4, 58),
            row("Dino Site", 4, 16),
            row("Dip", 2, 63),
            row("Dome", 2, 30),
            row("Doors", 5, 122),
            row("Double Diamond", 3, 81),
            row("Dragon", 0, 35),
            row("Drop", 2, 115),
            row("Dueces", 3, 28),
            row("Duncan", 1, 9),
            row("End", 2, 99),
            row("Entrance", 0, 12),
            row("Fairy", 0, 5),
            row("Flags", 7, 23),
            row("Gold", 1, 3),
            row("Golden Oasis", 1, 118),
            row("Grand Library", 4, 91),
            row("Granite", 2, 111),
            row("Grass Ruin", 3, 110),
            row("Gravel", 6, 77),
            row("Hall", 0, 19),
            row("Hallway", 3, 61),
            row("Higher Blaze", 1, 10), // shares Devonian's single "Blaze" id
            row("Ice Fill", 0, 47),
            row("Ice Path", 0, 39),
            row("Jumping Skulls", 1, 56),
            row("King Midas", 0, 57),
            row("Knight", 3, 90),
            row("Lava Pit", 3, 125),
            row("Lava Ravine", 6, 36),
            row("Layers", 8, 103),
            row("Leaves", 1, 113),
            row("Locked Away", 1, 94),
            row("Logs", 4, 107),
            row("Long Hall", 3, 41),
            row("Lots Of Floors", 3, 71),
            row("Lower Blaze", 1, 10), // shares Devonian's single "Blaze" id
            row("Mage", 4, 112),
            row("Market", 5, 60),
            row("Melon", 7, 98),
            row("Mines", 10, 73),
            row("Mirror", 1, 70),
            row("Mossy", 4, 6),
            row("Multicolored", 1, 101), // Devonian name has a zero-width space
            row("Mural", 1, 59),
            row("Museum", 5, 53),
            row("Mushroom", 1, 48),
            row("New Trap", 3, 13),
            row("Old Trap", 4, 44),
            row("Overgrown", 3, 89), // Devonian name has a zero-width space
            row("Overgrown Chains", 2, 43),
            row("Painting", 2, 102),
            row("Pedestal", 5, 108),
            row("Perch", 2, 100),
            row("Pipes", 7, 131),
            row("Pirate", 6, 133),
            row("Pit", 5, 22),
            row("Pressure Plates", 6, 67),
            row("Prison Cell", 1, 109),
            row("Purple Flags", 5, 40),
            row("Quad Lava", 2, 54),
            row("Quartz Knight", 7, 66),
            row("Quiz", 0, 18),
            row("Raccoon", 4, 1),
            row("Rail Track", 3, 129), // matched by type+shape+secrets+crypts, Devonian name "Mini Rail Track"
            row("Rails", 9, 46),
            row("Rare Carpets", 1, 144),
            row("Rare Overgrown", 3, 49),
            row("Rare Pillars", 1, 116), // matched by type+shape+secrets+crypts, Devonian name "Pillars"
            row("Red Blue", 4, 42),
            row("Red Green", 3, 11),
            row("Redstone Crypt", 3, 143),
            row("Redstone Key", 3, 114),
            row("Redstone Warrior", 3, 21),
            row("Ritual", 3, 138),
            row("Sand Dragon", 1, 120),
            row("Sarcophagus", 3, 95), // Devonian name has a zero-width space
            row("Scaffolding", 2, 86), // Devonian name has a zero-width space
            row("Shadow Assassin", 0, 4),
            row("Silver Sword", 1, 106), // matched by type+shape+secrets+crypts, Devonian name "Silvers Sword"
            row("Skull", 2, 85),
            row("Slabs", 2, 79),
            row("Slime", 5, 135),
            row("Sloth", 1, 74),
            row("Small Stairs", 2, 55),
            row("Small Waterfall", 2, 31),
            row("Spider", 9, 2),
            row("Spikes", 3, 17),
            row("Staircase", 3, 130), // Devonian name has a zero-width space
            row("Stairs", 4, 29),
            row("Steps", 1, 33),
            row("Stone Window", 2, 123),
            row("Supertall", 6, 104),
            row("Teleport Maze", 0, 72),
            row("Temple", 3, 80),
            row("Three Floors", 1, 128),
            row("Three Weirdos", 0, 52),
            row("Tic Tac Toe", 1, 24),
            row("Tombstone", 2, 124),
            row("Tomioka", 0, 96),
            row("Trinity", 4, 126),
            row("Vinny 8 Ball", 1, 117),
            row("Water", 2, 45),
            row("Water Board", 0, 65),
            row("Waterfall", 8, 0),
            row("Well", 7, 92),
            row("Withermancer", 4, 75), // Devonian name has a zero-width space
            row("Wizard", 4, 14),
            row("Zodd", 1, 145)
    );

    private static final Map<String, Room> BY_NAME = new HashMap<>();
    private static final Map<Integer, List<Room>> BY_DEVONIAN_ID = new HashMap<>();

    static {
        for (Room room : ROOMS) {
            BY_NAME.put(room.name(), room);
            if (room.devonianId() >= 0) {
                BY_DEVONIAN_ID.computeIfAbsent(room.devonianId(), k -> new ArrayList<>()).add(room);
            }
        }
    }

    /** @return the room with this exact name (NoammAddons/our own naming), or null if unknown. */
    public static Room room(String exactName) {
        return exactName == null ? null : BY_NAME.get(exactName);
    }

    /** @return our room name(s) for a Devonian {@code roomID} - empty if unmapped, two entries for
     *  {@link #DEVONIAN_BLAZE_ID}. */
    public static List<Room> roomsForDevonianId(int devonianId) {
        List<Room> rooms = BY_DEVONIAN_ID.get(devonianId);
        return rooms == null ? List.of() : Collections.unmodifiableList(rooms);
    }

    public static int roomCount() {
        return ROOMS.size();
    }

    /** Odin {@code MelodyMessage} types: 0 forget the user, 1 clay (button row), 2 purple (target column), 5 lime (moving column); 3 and 4 do nothing. */
    public static final int MELODY_TYPE_REMOVE = 0;
    public static final int MELODY_TYPE_CLAY = 1;
    public static final int MELODY_TYPE_PURPLE = 2;
    public static final int MELODY_TYPE_PANE = 5;
    /** Our relay only: the sender finished their Melody. Older builds ignore an unknown type. */
    public static final int MELODY_TYPE_DONE = 9;

    /** Panes (types 2 and 5) are a column 0-4 within their row; clay (type 1) is the button row, 1-4 (1-3 on the 3-row board). */
    public static final int MELODY_MIN_COLUMN = 0;
    public static final int MELODY_MAX_COLUMN = 4;
    public static final int MELODY_MIN_CLAY_ROW = 1;
    public static final int MELODY_MAX_CLAY_ROW = 4;

    /** Percent of the Melody finished from the clay row, -1 if out of range. The row count (3 or 4) is the local board's, never below the reported row. */
    public static int melodyPercentForClayRow(int clayRow) {
        if (clayRow < MELODY_MIN_CLAY_ROW || clayRow > MELODY_MAX_CLAY_ROW) {
            return -1;
        }
        int rows = Math.max(com.killer560.hub.terminals.TerminalLayouts.melodyRows(), clayRow);
        return Math.round((clayRow - 1) * 100f / rows);
    }
}
