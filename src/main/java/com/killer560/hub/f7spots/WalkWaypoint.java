package com.killer560.hub.f7spots;

import com.google.gson.JsonObject;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.util.ConfigJson;

import java.util.Locale;

/**
 * One F7/M7 standing spot: {@link #BUILT_IN}, plus any the player adds (Add Spot Here, or the file of {@link StandingSpotsConfig}).
 * @param x     block X (a box is drawn on the block at floor(x), floor(y), floor(z))
 * @param y     block Y
 * @param z     block Z
 * @param label shown above the box (may be blank)
 * @param color 0xAARRGGBB, or 0 to use the card's Spot Color
 * @param phase "ANY" or "P1".."P5" - the F7 boss phase this spot belongs to
 * @param floor "F7", "M7" or "BOTH"
 */
public record WalkWaypoint(double x, double y, double z, String label, int color, String phase, String floor) {

    public static final String ANY_PHASE = "ANY";
    public static final String BOTH_FLOORS = "BOTH";

    /** The one built-in standing spot: the P2 stand on the nether brick slab by the purple pad. */
    public static final WalkWaypoint BUILT_IN = new WalkWaypoint(93.5, 164.5, 94.5, "", 0, "P2", BOTH_FLOORS);

    static SpotList<WalkWaypoint> list() {
        return new SpotList<>(WalkWaypoint::read, WalkWaypoint::write);
    }

    private static WalkWaypoint read(JsonObject o) {
        return new WalkWaypoint(ConfigJson.getDouble(o, "x", 0), ConfigJson.getDouble(o, "y", 0), ConfigJson.getDouble(o, "z", 0),
                ConfigJson.getString(o, "label", ""), ConfigJson.getInt(o, "color", 0),
                ConfigJson.getString(o, "phase", ANY_PHASE).toUpperCase(Locale.ROOT),
                ConfigJson.getString(o, "floor", BOTH_FLOORS).toUpperCase(Locale.ROOT));
    }

    private JsonObject write() {
        JsonObject o = new JsonObject();
        o.addProperty("x", x);
        o.addProperty("y", y);
        o.addProperty("z", z);
        o.addProperty("label", label);
        o.addProperty("phase", phase);
        o.addProperty("floor", floor);
        o.addProperty("color", color);
        return o;
    }

    /** @return the stored phase as a tracker phase, or null for "ANY" / anything unparseable. */
    public Floor7Tracker.Phase phaseEnum() {
        if (phase == null || phase.isBlank() || ANY_PHASE.equalsIgnoreCase(phase)) {
            return null;
        }
        try {
            Floor7Tracker.Phase p = Floor7Tracker.Phase.valueOf(phase.trim().toUpperCase(Locale.ROOT));
            return p == Floor7Tracker.Phase.UNKNOWN ? null : p;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * @param currentFloor  "F7" / "M7" from {@code DungeonState.getFloor()} (null = unknown)
     * @param currentPhase  the phase from {@link Floor7Tracker}
     * @param phaseFiltered whether Current Phase Only is on
     */
    public boolean appliesTo(String currentFloor, Floor7Tracker.Phase currentPhase, boolean phaseFiltered) {
        if (!floorMatches(currentFloor)) {
            return false;
        }
        if (!phaseFiltered) {
            return true;
        }
        Floor7Tracker.Phase mine = phaseEnum();
        // "ANY" spots always show; a phase-tagged one shows only once the phase is actually known.
        return mine == null || mine == currentPhase;
    }

    private boolean floorMatches(String currentFloor) {
        if (floor == null || floor.isBlank() || BOTH_FLOORS.equalsIgnoreCase(floor) || ANY_PHASE.equalsIgnoreCase(floor)) {
            return true;
        }
        return currentFloor != null && floor.equalsIgnoreCase(currentFloor);
    }
}
