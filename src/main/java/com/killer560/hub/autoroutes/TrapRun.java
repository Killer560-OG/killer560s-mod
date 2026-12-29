package com.killer560.hub.autoroutes;

import com.killer560.hub.cheatutils.CheatUtilsConfig;
import com.killer560.hub.util.BlockHits;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Keeps him running through a trap room while the route's nodes act: W, A, S, D and sprint toward a point, picked each tick
 * for whatever way his body faces, so a boom, a chest click or a dig needs no stop. {@link RouteExecutor} starts it, plays
 * its keys and falls back to its own walks when it gets nowhere.
 */
final class TrapRun {
    /** Old Trap, room coordinates: the opened crypt's end toward the chest, the chest, and the way round the corner and out. */
    private static final Vec3 OLD_IN = new Vec3(7.62, 69, 5.45);
    private static final BlockPos OLD_CHEST = new BlockPos(4, 71, 9);
    private static final Vec3[] OLD_OUT = {new Vec3(13.7, 69, 3.3), new Vec3(14.9, 69, 0.5), new Vec3(14.9, 69, -4)};
    /** New Trap: past the corner of the shaft he drops into, whose two walls stop him over it, and the chest beside it. */
    private static final Vec3 NEW_SHAFT = new Vec3(28.2, 90, 13.8);
    private static final BlockPos NEW_CHEST = new BlockPos(26, 90, 14);
    /** Part of his speed he still glides once he pushes the other way. */
    private static final double GLIDE = 0.4;
    private static final int STALL_TICKS = 12;
    private static final int LONGEST_TICKS = 80;

    record Keys(int forward, int left, float yaw, float pitch) {
        boolean sprint() {
            return forward > 0;
        }
    }

    private static Vec3 to;
    private static BlockPos chest;
    private static double floor;
    private static Vec3[] out;
    private static int outAt;
    private static Vec3 legFrom;
    private static Vec3 last;
    private static boolean turned;
    /** How much farther than the reach's edge he runs in: more after each turn that came too soon. */
    private static double deeper;
    private static int still;
    private static int ticks;

    private TrapRun() {
    }

    static void clear() {
        to = null;
        chest = null;
        out = null;
        last = null;
        turned = false;
        deeper = 0.2;
    }

    static boolean active() {
        return to != null;
    }

    private static void start(RouteCoords.Frame f, Vec3 point, BlockPos chestAt) {
        clear();
        to = RouteCoords.toReal(f, point);
        chest = RouteCoords.toRealBlock(f, chestAt);
        still = ticks = 0;
    }

    /** New Trap's chest is in reach on his way to {@code node}, the breaker over the shaft: on into the shaft's corner. */
    static boolean beginNew(RouteCoords.Frame f, RouteNode node, LocalPlayer player) {
        if (Math.hypot(node.x - 27.5, node.z - 14.4) > 0.6) {
            return false;
        }
        start(f, NEW_SHAFT, NEW_CHEST);
        floor = player.getY();
        return true;
    }

    /** From Old Trap's boom to the chest and out, when {@code boom} and {@code dest} are the room's own two spots. */
    static boolean beginOld(RouteCoords.Frame f, RouteNode boom, RouteNode dest) {
        if (Math.hypot(boom.x - 12.5, boom.z - 4.5) > 0.6 || Math.abs(boom.y - 69) > 0.6
                || Math.hypot(dest.x - 7.5, dest.z - 5.5) > 0.6) {
            return false;
        }
        start(f, OLD_IN, OLD_CHEST);
        out = new Vec3[OLD_OUT.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = RouteCoords.toReal(f, OLD_OUT[i]);
        }
        outAt = -1;
        return true;
    }

    /** On the way to the chest of Old Trap. */
    static boolean toChest() {
        return out != null && outAt < 0;
    }

    /** The chest click is out: the rest of the run leads out of the room. */
    static void leave(LocalPlayer player) {
        outAt = 0;
        legFrom = player.position();
        still = ticks = 0;
    }

    static boolean leaving() {
        return to != null && outAt >= 0 && out != null;
    }

    static boolean reachesChest(Vec3 eye) {
        double r = CheatUtilsConfig.clickRange(CheatUtilsConfig.getInstance().getAuraRange());
        return BlockHits.boxDistanceSq(eye, chest) <= (r - deeper) * (r - deeper);
    }

    static boolean stuck() {
        return still > STALL_TICKS || ticks > LONGEST_TICKS;
    }

    /** This tick's keys and body look; {@code looks} false: the body keeps its look. Null: he fell into New Trap's shaft. */
    static Keys keys(LocalPlayer player, boolean looks) {
        Vec3 pos = player.position();
        Vec3 v = player.getDeltaMovement();
        Vec3 flat = new Vec3(v.x, 0, v.z);
        // where the packet that carries this look has him: as far on as the last tick took him
        Vec3 next = last == null ? pos : pos.add(pos.x - last.x, 0, pos.z - last.z);
        still = last != null && Mth.square(pos.x - last.x) + Mth.square(pos.z - last.z) < 0.03 * 0.03 ? still + 1 : 0;
        last = pos;
        ticks++;
        Vec3 goal = to;
        Vec3 eye = player.getEyePosition();
        if (leaving()) {
            while (outAt < out.length - 1 && passed(pos, flat.length())) {
                legFrom = out[outAt++];
            }
            goal = out[outAt];
        } else if (toChest() && (reachesChest(eye) || reachesChest(eye.add(flat.scale(GLIDE))))) {
            goal = out[0];
            turned = true;
        } else if (turned) {
            turned = false; // turned back a tick too soon for the click: in farther this time
            deeper += 0.3;
        } else if (out == null && pos.y < floor - 0.3) {
            return null;
        }
        float dir = (float) Math.toDegrees(Math.atan2(pos.x - goal.x, goal.z - pos.z));
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        if (looks) {
            float at = dir;
            if (!leaving()) {
                // the near side of the chest, not its middle: a look that strikes it beyond the reach is no click
                Vec3 from = next.add(0, player.getEyeHeight(), 0);
                Vec3 look = new Vec3(Mth.clamp(from.x, chest.getX() + 0.15, chest.getX() + 0.85),
                        Mth.clamp(from.y, chest.getY() + 0.2, chest.getY() + 0.7),
                        Mth.clamp(from.z, chest.getZ() + 0.15, chest.getZ() + 0.85)).subtract(from);
                at = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
                pitch = (float) -Math.toDegrees(Math.atan2(look.y, Math.hypot(look.x, look.z)));
            }
            yaw += Mth.wrapDegrees(at - yaw);
        }
        double turn = Math.toRadians(dir - yaw);
        return new Keys(press(Math.cos(turn)), press(-Math.sin(turn)), yaw, pitch);
    }

    private static int press(double part) {
        return part > 0.38 ? 1 : part < -0.38 ? -1 : 0;
    }

    /** Near enough the leg's end, along the leg, that the turn into the next one starts now. */
    private static boolean passed(Vec3 pos, double speed) {
        Vec3 end = out[outAt];
        double lx = end.x - legFrom.x;
        double lz = end.z - legFrom.z;
        double len = Math.max(1e-6, Math.hypot(lx, lz));
        return ((end.x - pos.x) * lx + (end.z - pos.z) * lz) / len <= Math.max(0.35, speed * 1.2);
    }
}
