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
    /** An imported waypoint's own look; null draws it with the tab's settings. */
    public final Look look;

    /** {@code box} is {minX, minY, minZ, maxX, maxY, maxZ} inside the block in the room's frame, null for the whole block;
     *  {@code depth} false draws through walls. */
    public record Look(int argb, boolean filled, boolean depth, float[] box) {
        /** A box no file can hold is refused here, before an import adds anything: with one such waypoint none could be saved. */
        public Look {
            if (box != null) {
                boolean ok = box.length == 6;
                for (float side : box) ok &= Float.isFinite(side);
                if (!ok) throw new IllegalArgumentException("not a box: " + java.util.Arrays.toString(box));
            }
        }
    }

    public EtherwarpWaypoint(String id, String name, String roomName, int relX, int relY, int relZ, int order) {
        this(id, name, roomName, relX, relY, relZ, order, null);
    }

    public EtherwarpWaypoint(String id, String name, String roomName, int relX, int relY, int relZ, int order, Look look) {
        this.id = id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
        this.name = name;
        this.roomName = roomName;
        this.relX = relX;
        this.relY = relY;
        this.relZ = relZ;
        this.order = order;
        this.look = look;
    }
}
