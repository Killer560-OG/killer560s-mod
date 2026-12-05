package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Sub-block-precision variants of {@link RoomDatabase#toRealCoord} / {@link RoomDatabase#toRelativeCoord}, plus yaw
 * rotation. A point inside a block must land in the SAME real block as the integer transform, so the negated axis
 * is reflected across the cell ({@code 1 - p}). Yaw results are only wrapped DELTA targets, never assigned.
 */
public final class RouteCoords {

    private RouteCoords() {
    }

    /** The current room's identity and transform, captured once per tick from the Live Map. */
    public record Frame(String roomName, int clayX, int clayZ, int rotation) {

        /** @return the room the player is standing in, or null while its identity/rotation are unknown. */
        public static Frame current() {
            if (!com.killer560.hub.secrets.DungeonState.isInDungeon()) {
                return null;
            }
            RoomEntry entry = LiveMapFeature.currentRoomEntry();
            int[] cr = LiveMapFeature.currentRoomClayAndRotation();
            if (entry == null || entry.name == null || cr == null) {
                return null;
            }
            Frame last = lastCurrent;
            if (last != null && last.roomName.equals(entry.name) && last.clayX == cr[0] && last.clayZ == cr[1]
                    && last.rotation == cr[2]) {
                return last;
            }
            Frame f = new Frame(entry.name, cr[0], cr[1], cr[2]);
            lastCurrent = f;
            return f;
        }

        private static volatile Frame lastCurrent;

        public boolean sameRoom(Frame other) {
            return other != null && roomName.equals(other.roomName) && clayX == other.clayX && clayZ == other.clayZ
                    && rotation == other.rotation;
        }
    }

    private static int normalize(int degrees) {
        return ((degrees % 360) + 360) % 360;
    }

    /** Cell-preserving rotation of a continuous point (see class doc). */
    private static double[] rotate(double x, double z, int degrees) {
        return new double[]{rotX(x, z, degrees), rotZ(x, z, degrees)};
    }

    /** {@link #rotate}'s x, without the array (runs per node per tick). */
    private static double rotX(double x, double z, int degrees) {
        return switch (normalize(degrees)) {
            case 90 -> 1.0 - z;
            case 180 -> 1.0 - x;
            case 270 -> z;
            default -> x;
        };
    }

    /** {@link #rotate}'s z, without the array. */
    private static double rotZ(double x, double z, int degrees) {
        return switch (normalize(degrees)) {
            case 90 -> x;
            case 180 -> 1.0 - z;
            case 270 -> 1.0 - x;
            default -> z;
        };
    }

    /** Height offset of the sim build (zero on Hypixel), so a stored route means the same wherever it was recorded. */
    private static int shift() {
        return com.killer560.hub.livemap.DungeonLayout.simYOffset();
    }

    public static Vec3 toReal(Frame f, double rx, double ry, double rz) {
        double[] r = rotate(rx, rz, f.rotation());
        return new Vec3(r[0] + f.clayX(), ry + shift(), r[1] + f.clayZ());
    }

    /** {@link #toReal(Frame, double, double, double)}'s three components one by one, with no Vec3 or array. */
    public static double realX(Frame f, double rx, double rz) {
        return rotX(rx, rz, f.rotation()) + f.clayX();
    }

    public static double realY(double ry) {
        return ry + shift();
    }

    public static double realZ(Frame f, double rx, double rz) {
        return rotZ(rx, rz, f.rotation()) + f.clayZ();
    }

    public static Vec3 toReal(Frame f, Vec3 relative) {
        return toReal(f, relative.x, relative.y, relative.z);
    }

    public static Vec3 toRelative(Frame f, Vec3 real) {
        return toRelative(f, real.x, real.y, real.z);
    }

    public static Vec3 toRelative(Frame f, double x, double y, double z) {
        // Negated: rotate() is not its own inverse at 90 and 270.
        double[] r = rotate(x - f.clayX(), z - f.clayZ(), -f.rotation());
        return new Vec3(r[0], y - shift(), r[1]);
    }

    /** Real block for a room-relative block - the real {@link RoomDatabase#toRealCoord}, not a re-implementation. */
    public static BlockPos toRealBlock(Frame f, BlockPos relative) {
        RoomEntry.Pos p = new RoomEntry.Pos();
        p.x = relative.getX();
        p.y = relative.getY() + shift();
        p.z = relative.getZ();
        return RoomDatabase.toRealCoord(p, f.clayX(), f.clayZ(), f.rotation());
    }

    public static BlockPos toRelativeBlock(Frame f, BlockPos real) {
        RoomEntry.Pos p = RoomDatabase.toRelativeCoord(real, f.clayX(), f.clayZ(), f.rotation());
        return new BlockPos(p.x, p.y - shift(), p.z);
    }

    /** Real-world yaw equivalent of a stored relative yaw. Wrapped, because it is only ever a TARGET that the
     *  rotation controller turns into a delta - never written to the player. */
    public static float toRealYaw(Frame f, float relativeYaw) {
        return Mth.wrapDegrees(relativeYaw + f.rotation());
    }

    /** Relative yaw for storage. Wrapped: this is file data, not the player's running yaw. */
    public static float toRelativeYaw(Frame f, float realYaw) {
        return Mth.wrapDegrees(realYaw - f.rotation());
    }
}
