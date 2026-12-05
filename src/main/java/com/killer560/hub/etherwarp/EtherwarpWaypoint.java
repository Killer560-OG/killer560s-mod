package com.killer560.hub.etherwarp;

import java.util.UUID;

/**
 * One personal etherwarp/secret-location bookmark, room-relative: {@link #roomName} names the room TEMPLATE and
 * {@link #relX}/{@link #relY}/{@link #relZ} are its position in that room's unrotated frame, the same in any grid cell,
 * rotation or run. The real position comes from the room's current clay position/rotation.
 */
public final class EtherwarpWaypoint {
    public final String id;
    public String name;
    public final String roomName;
    public final int relX;
    public final int relY;
    public final int relZ;
    /** Placement order within {@link #roomName} - what "numbered in order of the room" numbers by default. */
    public final int order;

    public EtherwarpWaypoint(String id, String name, String roomName, int relX, int relY, int relZ, int order) {
        this.id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
        this.name = name;
        this.roomName = roomName;
        this.relX = relX;
        this.relY = relY;
        this.relZ = relZ;
        this.order = order;
    }
}
