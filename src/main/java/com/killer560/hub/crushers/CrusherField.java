package com.killer560.hub.crushers;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.PerTickServerClock;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * The movers ({@link Crushers}) of this floor's rooms in real coordinates, and each one's phase, learned from the server
 * tick a slice is seen to appear or go. Everything a planner asks goes through here; on a floor with no such room the
 * answer is immediate. Render thread only.
 */
public final class CrusherField {

    private static final double HALF_WIDTH = 0.3;
    private static final double HEIGHT = 1.8;

    private static final class Live {
        final Crushers.Mover mover;
        final AABB volume;
        final AABB[] slices;
        final BlockPos[] probes;
        long t0;
        boolean known;
        long mask = -1;

        Live(Crushers.Mover m, int[] r) {
            mover = m;
            slices = new AABB[m.slices()];
            probes = new BlockPos[slices.length];
            AABB all = null;
            for (int i = 0; i < slices.length; i++) {
                int at = m.sliceAt(i);
                BlockPos a = Crushers.real(m.alongX() ? at : m.x0(), m.y0(), m.alongX() ? m.z0() : at, r[1], r[2], r[3]);
                BlockPos b = Crushers.real(m.alongX() ? at : m.x1(), m.y1(), m.alongX() ? m.z1() : at, r[1], r[2], r[3]);
                slices[i] = AABB.encapsulatingFullBlocks(a, b);
                probes[i] = BlockPos.containing(slices[i].getCenter());
                all = all == null ? slices[i] : all.minmax(slices[i]);
            }
            volume = all;
        }
    }

    private static volatile List<Live> live = List.of();
    private static String built = "";
    private static int age;

    private CrusherField() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("CrusherField.tick", CrusherField::tick));
    }

    private static void tick(Minecraft client) {
        if (client.level == null || !DungeonState.isInDungeon()) {
            replace(List.of());
            built = "";
            return;
        }
        if (age++ % 10 == 0) rebuild();
        if (live.isEmpty()) return;
        long now = PerTickServerClock.now();
        for (Live l : live) {
            long mask = 0;
            boolean loaded = true;
            for (int i = 0; loaded && i < l.probes.length; i++) {
                BlockPos p = l.probes[i];
                loaded = client.level.hasChunk(p.getX() >> 4, p.getZ() >> 4);
                if (loaded && client.level.getBlockState(p).is(l.mover.andesite() ? Blocks.POLISHED_ANDESITE : Blocks.POLISHED_GRANITE)) {
                    mask |= 1L << i;
                }
            }
            if (!loaded) {
                l.mask = -1;
                continue;
            }
            long changed = l.mask < 0 ? 0 : mask ^ l.mask;
            l.mask = mask;
            if (changed == 0) continue;
            int i = Long.numberOfTrailingZeros(changed);
            boolean appeared = (mask >> i & 1) != 0;
            l.t0 = now - (long) (appeared ? i : 2 * l.slices.length - 1 - i) * l.mover.step();
            l.known = true;
        }
    }

    private static void rebuild() {
        List<int[]> rooms = DungeonModel.identifiedRoomsWithRotation();
        StringBuilder key = new StringBuilder();
        List<int[]> found = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int[] r : rooms) {
            RoomEntry e = DungeonModel.roomEntryAt(r[0]);
            if (e == null || e.name == null || !Crushers.hasRoom(e.name)) continue;
            found.add(r);
            names.add(e.name);
            key.append(e.name).append(r[1]).append(',').append(r[2]).append(',').append(r[3]).append(';');
        }
        if (key.toString().equals(built)) return;
        built = key.toString();
        List<Live> next = new ArrayList<>();
        for (int n = 0; n < found.size(); n++) {
            for (Crushers.Mover m : Crushers.ALL) {
                if (m.room().equalsIgnoreCase(names.get(n))) next.add(new Live(m, found.get(n)));
            }
        }
        replace(next);
    }

    /** A sweep no longer read as air: the block cache reads it again. */
    public static java.util.function.Consumer<AABB> dropped = box -> {};

    private static void replace(List<Live> next) {
        for (Live l : live) dropped.accept(l.volume);
        live = next;
    }

    /** Whether a planner reads {@code pos} as air whatever it holds ({@link #planFlags}). */
    public static boolean swept(BlockPos pos) {
        return swept(pos.getX(), pos.getY(), pos.getZ());
    }

    public static boolean swept(int x, int y, int z) {
        for (Live l : live) {
            if (l.volume.contains(x, y, z)) return true;
        }
        return false;
    }

    /** Whether the line {@code a} to {@code b} passes through a sweep: what stands in it now is not what the warp meets. */
    public static boolean crosses(Vec3 a, Vec3 b) {
        for (Live l : live) {
            if (l.volume.contains(a) || l.volume.clip(a, b).isPresent()) return true;
        }
        return false;
    }

    /** Whether this floor holds any mover: callers gate on it. */
    public static boolean any() {
        return !live.isEmpty();
    }

    private static AABB body(double x, double y, double z) {
        return new AABB(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH);
    }

    /**
     * A block as a warp planner reads it: inside a sweep it is air (the executor waits for the way to open), and a floor
     * he would stand on in one is {@code blacklisted}, so a path never stops there. Read off the planner's thread.
     */
    public static int planFlags(int x, int y, int z, int flags, int air, int blacklisted) {
        for (Live l : live) {
            AABB v = l.volume;
            if (x < v.minX || x >= v.maxX || z < v.minZ || z >= v.maxZ || y >= v.maxY || y < v.minY - 2) continue;
            return y >= v.minY ? air : flags | blacklisted;
        }
        return flags;
    }

    /** A player with these feet would be inside some mover's sweep at one time or another. */
    public static boolean inSweep(double x, double y, double z) {
        if (live.isEmpty()) return false;
        AABB body = body(x, y, z);
        for (Live l : live) {
            if (l.volume.intersects(body)) return true;
        }
        return false;
    }

    /** {@link #inSweep} of the spot on top of a block. */
    public static boolean inSweepOn(BlockPos block) {
        return inSweep(block.getX() + 0.5, block.getY() + 1, block.getZ() + 0.5);
    }

    /** No slice is at these feet from {@code from} to {@code to} server ticks ahead. An unlearned mover counts as clear. */
    public static boolean clear(double x, double y, double z, int from, int to) {
        if (live.isEmpty()) return true;
        AABB body = body(x, y, z);
        long now = PerTickServerClock.now();
        for (Live l : live) {
            if (!l.known || !l.volume.intersects(body)) continue;
            for (int i = 0; i < l.slices.length; i++) {
                if (!l.slices[i].intersects(body)) continue;
                for (int d = from; d <= to; d++) {
                    if (l.mover.solid(i, now + d - l.t0)) return false;
                }
            }
        }
        return true;
    }

    /** A solid slice is, or is a tick from being, between the eye and the target (a mover not learned yet: is). */
    public static boolean sightBlocked(Vec3 eye, Vec3 target) {
        return sightBlocked(eye, target, 0);
    }

    private static boolean sightBlocked(Vec3 eye, Vec3 target, int ahead) {
        if (live.isEmpty()) return false;
        long now = PerTickServerClock.now() + ahead;
        for (Live l : live) {
            if (l.volume.clip(eye, target).isEmpty() && !l.volume.contains(eye)) continue;
            for (int i = 0; i < l.slices.length; i++) {
                if (l.slices[i].clip(eye, target).isPresent()
                        && (l.known ? l.mover.solid(i, now - l.t0) || l.mover.solid(i, now + 1 - l.t0)
                                : l.mask > 0 && (l.mask >> i & 1) != 0)) {
                    // The target's own face on a slice is not in the way.
                    if (!l.slices[i].inflate(0.01).contains(target)) return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a warp from {@code eye} to {@code feet} sent now would be met by a slice: one in the line when the server
     * reads it, or one at the landing while he stands there.
     */
    public static boolean warpBlocked(Vec3 eye, Vec3 feet) {
        return warpBlocked(eye, feet, 0);
    }

    private static boolean warpBlocked(Vec3 eye, Vec3 feet, int ahead) {
        return !clear(feet.x, feet.y, feet.z, 1 + ahead, 3 + ahead) || sightBlocked(eye, feet.add(0, -0.05, 0), ahead);
    }

    /**
     * The first tick, {@code from} or more ahead, on which a warp sent is not {@link #warpBlocked}; -1 when that cannot be
     * told (a mover in its way is not learned yet).
     */
    public static int opensIn(Vec3 eye, Vec3 feet, int from) {
        AABB body = body(feet.x, feet.y, feet.z);
        for (Live l : live) {
            if (!l.known && (l.volume.intersects(body) || l.volume.contains(eye)
                    || l.volume.clip(eye, feet.add(0, -0.05, 0)).isPresent())) return -1;
        }
        for (int d = from; d < from + 400; d++) {
            if (!warpBlocked(eye, feet, d)) return d;
        }
        return -1;
    }
}
