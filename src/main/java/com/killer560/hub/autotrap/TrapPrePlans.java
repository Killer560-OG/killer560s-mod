package com.killer560.hub.autotrap;

import com.killer560.hub.pathfinding.TrapWalk;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.autoroutes.RouteNode;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Bundled per-speed walks for the trap routes' PATH pairs (trap-preplan-1130, killer560 2026-11-30: "pre-plan them for
 * speeds from 100 to 700 at each increments that way if anyone falls on it they never have to load a route"). For each
 * pair of the bundled New Trap and Old Trap routes, {@code preplans.bin} holds the fewest-ticks walk from rest on the
 * first node for every Skyblock speed 100..700, planned and checked offline in all four rotations
 * ({@code tools/trap-preplans/README.md}). A pair is matched by its room and both nodes' room-relative spots, so his own
 * copy of a bundled route with those nodes unmoved uses them too. Read once, off the client thread, on the first trap
 * room tick ({@link #warm}); until it is in, and for a speed or a pair it lacks, the walk plans live as before.
 */
public final class TrapPrePlans {
    private static final Logger LOGGER = ModLog.get("killer560smod-autotrap");
    public static final String RESOURCE = "/assets/killer560smod/autotrap/preplans.bin";
    private static final int MAGIC = 0x4B545031; // "KTP1"
    private static final double SAME_SPOT = 0.01;
    private static final float SPRINT_MULTIPLIER = 1.3f;

    /** One step: fw/st in -1..1, sneak/jump/sprint, a room-relative yaw. */
    public record Step(int fw, int st, boolean sneak, boolean jump, boolean sprint, float yaw) {
    }

    /** One pair: its room, both nodes and the start (room-relative), and a plan index per speed (-1 = none). */
    public record Pair(String room, double sx, double sy, double sz, double dx, double dy, double dz,
                       double fromX, double fromY, double fromZ, int speedLo, int[] planOf, List<List<Step>> plans) {
        List<Step> plan(int speed) {
            int i = speed - speedLo;
            return i < 0 || i >= planOf.length || planOf[i] < 0 ? null : plans.get(planOf[i]);
        }
    }

    private static volatile List<Pair> pairs;
    /** Testkit hook: the table is not asked (a case about a saved or live walk on a bundled pair). */
    public static volatile boolean testOff;
    private static volatile boolean loading;

    private TrapPrePlans() {
    }

    /** Starts the one read of the table off the client thread (cheap after the first call). */
    public static void warm() {
        if (pairs != null || loading) {
            return;
        }
        loading = true;
        Thread t = new Thread(() -> {
            List<Pair> read = List.of();
            try (InputStream in = TrapPrePlans.class.getResourceAsStream(RESOURCE)) {
                if (in != null) {
                    read = decode(in.readAllBytes());
                }
            } catch (Throwable e) {
                LOGGER.warn("[AutoTrap] could not read the pre-planned trap walks", e);
            }
            pairs = read;
            LOGGER.info("[AutoTrap] pre-planned trap walks read: {} pair(s)", read.size());
        }, "killer560smod-trap-preplans");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** The table has been read; until then {@link #covers} cannot say no. */
    public static boolean loaded() {
        return pairs != null;
    }

    /** Skyblock speed as the walk model reads it: MOVEMENT_SPEED without the sprint modifier, x1000. */
    public static int speedOf(LocalPlayer player) {
        double attr = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        return (int) Math.round((player.isSprinting() ? attr / SPRINT_MULTIPLIER : attr) * 1000.0);
    }

    private static Pair find(String room, RouteNode src, RouteNode dest) {
        List<Pair> ps = pairs;
        if (ps == null || room == null || testOff) {
            return null;
        }
        for (Pair p : ps) {
            if (p.room.equals(room) && near(p.sx, src.x) && near(p.sy, src.y) && near(p.sz, src.z)
                    && near(p.dx, dest.x) && near(p.dy, dest.y) && near(p.dz, dest.z)) {
                return p;
            }
        }
        return null;
    }

    /** The pair has a bundled walk for this speed (nothing to plan ahead). */
    public static boolean covers(String room, RouteNode src, RouteNode dest, int speed) {
        Pair p = find(room, src, dest);
        return p != null && p.plan(speed) != null;
    }

    /** The bundled walk for the pair at {@code speed}, in real coordinates for {@code f}, or null. */
    public static TrapWalk.SavedWalk walk(RouteCoords.Frame f, RouteNode src, RouteNode dest, int speed) {
        return walk(f, f == null ? null : find(f.roomName(), src, dest), speed);
    }

    private static TrapWalk.SavedWalk walk(RouteCoords.Frame f, Pair p, int speed) {
        List<Step> plan = p == null ? null : p.plan(speed);
        if (plan == null) {
            return null;
        }
        Vec3 at = RouteCoords.toReal(f, p.fromX, p.fromY, p.fromZ);
        List<TrapWalk.SavedStep> steps = new ArrayList<>(plan.size());
        for (Step s : plan) {
            steps.add(new TrapWalk.SavedStep(s.fw, s.st, s.sneak, RouteCoords.toRealYaw(f, s.yaw), s.jump, s.sprint));
        }
        return new TrapWalk.SavedWalk(at.x, at.y, at.z, 0, -0.0784, 0, true, speed / 1000.0, steps);
    }

    /**
     * The crossings a pair is walked through, in order ({x, y, z, half x, half z} each, room-relative), or null: New
     * Trap's pit exit climbs the pit stairs and leaves by the room's one door, in its north wall. One search cannot find
     * that at every speed (the walk snapshot keeps one surface per column, so ground near the pit reads as the pit floor
     * 5 below), but each leg between two crossings plans quickly: the stairs top, then the doorway (Ap3TrapWalk,
     * Ap3TrapPrePlanGen). Never south: that end has no door and the walkway to it runs through the live crushers.
     */
    public static double[][] crossings(String room, double dx, double dy, double dz) {
        if (!near(dx, 15.5) || !near(dy, 69.0) || !near(dz, -4.0)) {
            return null;
        }
        return switch (room) {
            case "New Trap" -> new double[][]{{26.5, 69.0, 8.5, 2.5, 1.0}, {15.5, 69.0, 3.5, 1.0, 1.0}};
            // Between the two pillars before the doorway (13 to 18), then into the doorway itself (14 to 17), half his width off each.
            case "Old Trap" -> new double[][]{{15.5, 69.0, 3.6, 2.15, 0.25}, {15.5, 69.0, 2.1, 1.15, 0.25}};
            default -> null;
        };
    }

    /** {@link #crossings} in real coordinates for {@code f}: {x, y, z, half x, half z} each, or null. */
    public static double[][] crossingsReal(RouteCoords.Frame f, RouteNode dest) {
        return crossingsReal(f, dest.x, dest.y, dest.z);
    }

    /** {@link #crossings} in real coordinates for {@code f} and the room-relative second node {@code dx, dy, dz}. */
    public static double[][] crossingsReal(RouteCoords.Frame f, double dx, double dy, double dz) {
        double[][] c = f == null ? null : crossings(f.roomName(), dx, dy, dz);
        if (c == null) {
            return null;
        }
        double[][] out = new double[c.length][];
        for (int i = 0; i < c.length; i++) {
            double[] v = c[i];
            Vec3 at = RouteCoords.toReal(f, v[0], v[1], v[2]);
            Vec3 corner = RouteCoords.toReal(f, v[0] + v[3], v[1], v[2] + v[4]);
            out[i] = new double[]{at.x, at.y, at.z, Math.abs(corner.x - at.x), Math.abs(corner.z - at.z)};
        }
        return out;
    }

    /** A node past a 1x1 room's edge (room-relative x or z outside 0..30): a way out of the room, not a spot to stand on. */
    public static boolean isWayOut(RouteNode n) {
        return isWayOut(n.x, n.z);
    }

    private static boolean isWayOut(double x, double z) {
        return x < -0.5 || x > 31.5 || z < -0.5 || z > 31.5;
    }

    /** A bundled walk out of a room: what TrapWalk.begin takes to play it past the room's edge (real coordinates). */
    public record WayOut(TrapWalk.SavedWalk walk, Vec3 to, double halfX, double halfZ, double[][] crossings) {
    }

    /** Flat blocks between a route's node and a bundled pair's first one that still mean the same landing spot. */
    private static final double SAME_LANDING = 0.5;
    /** Half the box a bundled way out ends in, across the doorway and along it (its node's W 2.4 L 1.0). */
    private static final double DOOR_HALF_ACROSS = 1.2;
    private static final double DOOR_HALF_ALONG = 0.5;

    /**
     * The bundled walk that leaves the room from {@code src}'s spot through the doorway {@code exit} (a walk node) heads
     * for, or null. For a route of its own: its second node stands inside the room, so its pair would stop there.
     */
    public static WayOut wayOut(RouteCoords.Frame f, RouteNode src, RouteNode exit, int speed) {
        List<Pair> ps = pairs;
        if (ps == null || f == null || testOff) {
            return null;
        }
        double yaw = Math.toRadians(exit.yaw);
        for (Pair p : ps) {
            double dx = p.dx - exit.x;
            double dz = p.dz - exit.z;
            double ahead = dz * Math.cos(yaw) - dx * Math.sin(yaw);
            double aside = dx * Math.cos(yaw) + dz * Math.sin(yaw);
            if (!p.room.equals(f.roomName()) || !isWayOut(p.dx, p.dz) || !near(p.sy, src.y)
                    || Math.hypot(p.sx - src.x, p.sz - src.z) > SAME_LANDING || !near(p.dy, exit.y) || ahead <= 0
                    || Math.abs(aside) > DOOR_HALF_ACROSS) {
                continue;
            }
            TrapWalk.SavedWalk walk = walk(f, p, speed);
            if (walk == null) {
                return null;
            }
            boolean alongX = p.dx < 0 || p.dx > 31;
            Vec3 to = RouteCoords.toReal(f, p.dx, p.dy, p.dz);
            Vec3 corner = RouteCoords.toReal(f, p.dx + (alongX ? DOOR_HALF_ALONG : DOOR_HALF_ACROSS), p.dy,
                    p.dz + (alongX ? DOOR_HALF_ACROSS : DOOR_HALF_ALONG));
            return new WayOut(walk, to, Math.abs(corner.x - to.x), Math.abs(corner.z - to.z), crossingsReal(f, p.dx, p.dy, p.dz));
        }
        return null;
    }

    /** The bundled walk that leaves {@code f}'s room by its door, from wherever it starts, or null. */
    public static TrapWalk.SavedWalk leaving(RouteCoords.Frame f, int speed) {
        List<Pair> ps = pairs;
        if (ps != null && !testOff) {
            for (Pair p : ps) {
                if (p.room.equals(f.roomName()) && isWayOut(p.dx, p.dz)) {
                    return walk(f, p, speed);
                }
            }
        }
        return null;
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < SAME_SPOT;
    }

    // ---- format: deflate( "KTP1", varint pairs, per pair: room, 9 floats, speedLo, speeds, plans, plan index + 1 per speed )

    public static List<Pair> decode(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new InflaterInputStream(new java.io.ByteArrayInputStream(data)));
        if (in.readInt() != MAGIC) {
            throw new IOException("not a trap pre-plan table");
        }
        int n = varint(in);
        List<Pair> out = new ArrayList<>(n);
        for (int k = 0; k < n; k++) {
            String room = in.readUTF();
            double[] v = new double[9];
            for (int i = 0; i < 9; i++) {
                v[i] = in.readFloat();
            }
            int lo = varint(in);
            int speeds = varint(in);
            int planCount = varint(in);
            List<List<Step>> plans = new ArrayList<>(planCount);
            for (int i = 0; i < planCount; i++) {
                int len = varint(in);
                List<Step> steps = new ArrayList<>(len);
                float yaw = 0;
                for (int j = 0; j < len; j++) {
                    int b = in.readUnsignedByte();
                    if ((b & 0x80) == 0) {
                        yaw = in.readFloat();
                    }
                    steps.add(new Step((b & 3) - 1, ((b >> 2) & 3) - 1, (b & 0x10) != 0, (b & 0x20) != 0,
                            (b & 0x40) != 0, yaw));
                }
                plans.add(steps);
            }
            int[] planOf = new int[speeds];
            for (int i = 0; i < speeds; i++) {
                planOf[i] = varint(in) - 1;
            }
            out.add(new Pair(room, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], lo, planOf, plans));
        }
        return out;
    }

    /** Writes the table; identical plans are stored once (the generator dedupes them). */
    public static byte[] encode(List<Pair> ps) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Deflater d = new Deflater(Deflater.BEST_COMPRESSION);
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(bytes, d))) {
            out.writeInt(MAGIC);
            varint(out, ps.size());
            for (Pair p : ps) {
                out.writeUTF(p.room);
                for (double x : new double[]{p.sx, p.sy, p.sz, p.dx, p.dy, p.dz, p.fromX, p.fromY, p.fromZ}) {
                    out.writeFloat((float) x);
                }
                varint(out, p.speedLo);
                varint(out, p.planOf.length);
                varint(out, p.plans.size());
                for (List<Step> plan : p.plans) {
                    varint(out, plan.size());
                    float yaw = Float.NaN;
                    for (Step s : plan) {
                        boolean same = Float.floatToIntBits(s.yaw) == Float.floatToIntBits(yaw);
                        out.writeByte((s.fw + 1) | ((s.st + 1) << 2) | (s.sneak ? 0x10 : 0) | (s.jump ? 0x20 : 0)
                                | (s.sprint ? 0x40 : 0) | (same ? 0x80 : 0));
                        if (!same) {
                            out.writeFloat(s.yaw);
                            yaw = s.yaw;
                        }
                    }
                }
                for (int i : p.planOf) {
                    varint(out, i + 1);
                }
            }
        } finally {
            d.end();
        }
        return bytes.toByteArray();
    }

    private static int varint(DataInputStream in) throws IOException {
        int v = 0;
        for (int shift = 0; ; shift += 7) {
            int b = in.readUnsignedByte();
            v |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return v;
            }
        }
    }

    private static void varint(DataOutputStream out, int v) throws IOException {
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }
}
