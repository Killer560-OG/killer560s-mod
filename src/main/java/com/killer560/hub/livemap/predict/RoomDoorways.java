package com.killer560.hub.livemap.predict;

/** The doorways each one-tile normal room is built with. Whatever floor it is on, all of them hold a door: no logged room
 *  ever had another set. Bigger rooms, and the Fairy Room, take doors anywhere. */
public final class RoomDoorways {

    /** Two doorways facing each other. */
    public static final int STRAIGHT = 2;
    /** One doorway on each of three sides, or of all four. */
    public static final int THREE = 3;
    public static final int FOUR = 4;
    /** Two doorways side by side. */
    public static final int CORNER = 5;

    private RoomDoorways() {
    }

    /** How many doors a room of these doorways has. */
    public static int count(int doorways) {
        return doorways == CORNER ? 2 : doorways;
    }

    /** The doorways of the room of this name, 0 when the name does not tell. */
    public static int of(String name) {
        return switch (name == null ? "" : name) {
            case "Admin", "Arrow Trap", "Cages", "Cell", "Criss Cross", "Drop", "Dueces", "End", "Granite", "Hall",
                 "Jumping Skulls", "Mirror", "Overgrown Chains", "Redstone Key", "Ritual", "Sarcophagus", "Silver Sword",
                 "Slabs", "Small Stairs", "Spikes", "Steps", "Water" -> STRAIGHT;
            case "Andesite", "Basement", "Big Red Flag", "Blue Skulls", "Chains", "Double Diamond", "Locked Away",
                 "Long Hall", "Mural", "Mushroom", "Painting", "Perch", "Prison Cell", "Raccoon", "Redstone Crypt",
                 "Scaffolding", "Small Waterfall", "Staircase", "Tomioka", "Zodd" -> CORNER;
            case "Banners", "Beams", "Cage", "Dip", "Dome", "Duncan", "Leaves", "Lots Of Floors", "Overgrown", "Red Green",
                 "Sloth", "Temple" -> THREE;
            case "Black Flag", "Carpets", "Cobble Wall Pillar", "Golden Oasis", "Knight", "Logs", "Multicolored",
                 "Quad Lava" -> FOUR;
            default -> 0;
        };
    }
}
