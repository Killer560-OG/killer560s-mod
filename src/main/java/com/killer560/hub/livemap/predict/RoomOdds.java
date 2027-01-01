package com.killer560.hub.livemap.predict;

/**
 * How often a room is picked against the others of its kind (its size, a one-tile room's doorways, or its type), counted on
 * 1,855 logged floors (docs/SIM-FLOORS.md). Within a kind every room is as likely as the next, but for the few here.
 */
public final class RoomOdds {

    /** A room on a floor below the first it was ever logged on, where the others of its kind were logged often: rare, not ruled out. */
    private static final double TOO_EARLY = 0.03;

    private RoomOdds() {
    }

    /** @param floor 0 (entrance) to 7 */
    public static double of(String name, int floor) {
        double odds = switch (name) {
            case "Default", "New Trap" -> 2;
            case "Zodd" -> 0.65;
            default -> 1;
        };
        return floor < first(name) ? odds * TOO_EARLY : odds;
    }

    private static int first(String name) {
        return switch (name) {
            case "Deathmite", "King Midas", "Shadow Assassin", "Boulder", "Higher Blaze", "Lower Blaze", "Ice Path" -> 3;
            case "Wizard", "Lava Ravine", "Withermancer", "Buttons", "Quiz" -> 4;
            case "Ice Fill" -> 7;
            default -> 0;
        };
    }
}
