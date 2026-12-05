package com.killer560.hub.roomsim;

import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;

import java.util.List;
import java.util.Locale;

/**
 * Which sim rooms already have an Auto Route, for the room filters' "Your routes" row ({@link SimRoomFilter}) and All
 * Rooms' route sets ({@link SimRoomCycle}). Eligible: the room database's entry ({@link RoomDatabase#lookupByName}) is
 * not PUZZLE, BLOOD, ENTRANCE or FAIRY and has secrets (an unknown room is not eligible). Has a route: at least one
 * NODE in {@link RouteStore#forRoom}, which is keyed by room name and room-relative, so one entry covers every rotation.
 */
public final class SimRoomRoutes {

    /** The "Your routes" row: any room, rooms with a route, rooms worth routing without one. */
    public enum Filter { ALL, NONE, HAS }

    private SimRoomRoutes() {
    }


    /**
     * Whether a room belongs in the routes view at all: a non-puzzle, non-Blood, non-Entrance, non-Fairy room with
     * at least one secret, by the room database. False while the database is still loading.
     */
    public static boolean isEligible(String roomName) {
        RoomEntry entry = RoomDatabase.lookupByName(roomName);
        if (entry == null || entry.secrets <= 0) return false;
        String type = entry.type == null ? "" : entry.type.toUpperCase(Locale.ROOT);
        return switch (type) {
            case "PUZZLE", "BLOOD", "ENTRANCE", "FAIRY" -> false;
            default -> true;
        };
    }

    /** Auto Routes nodes saved for this room, 0 when it has none. */
    public static int routeNodes(String roomName) {
        Route route = RouteStore.getInstance().forRoom(roomName);
        return route == null ? 0 : route.nodes().size();
    }

    public static boolean matches(String roomName, Filter f) {
        return switch (f) {
            case ALL -> true;
            case NONE -> isEligible(roomName) && routeNodes(roomName) == 0;
            case HAS -> isEligible(roomName) && routeNodes(roomName) > 0;
        };
    }

    /** The room loaded on its own right now, or null when what is loaded is a generated floor or nothing yet. */
    public static String currentSoloRoom() {
        if (SimState.isGeneratedFloor()) return null;
        List<SimRoomIndex.Placed> placed = SimRoomIndex.placed();
        return placed.size() == 1 ? placed.get(0).name() : null;
    }
}
