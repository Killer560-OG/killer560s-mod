package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Port of the {@code ClearNode} and its three {@code executor/nodes}: a teleport to perform when the (predicted)
 * player position is on {@link #pos}. {@link #execute} swaps to the item, raycasts the landing spot, queues the
 * rotated item use for the next tick and advances the predicted position - so a whole chain runs one hop per tick.
 */
public abstract class ClearNode {

    public final Vec3 pos;
    public final float yaw;
    public final float pitch;
    public final int colour;
    public final List<Vec3> points;

    protected ClearNode(Vec3 pos, float yaw, float pitch, int colour, List<Vec3> points) {
        this.pos = pos;
        this.yaw = yaw;
        this.pitch = pitch;
        this.colour = colour;
        this.points = points;
    }

    public int priority() {
        return 0;
    }

    /** @return true once the teleport was issued (the node is consumed). */
    public abstract boolean execute(double[] playerPos);

    public boolean inside(double[] playerPos) {
        double dx = playerPos[0] - pos.x;
        double dy = playerPos[1] - pos.y;
        double dz = playerPos[2] - pos.z;
        return dx * dx + dy * dy + dz * dz <= 0.1;
    }

    protected boolean cancel() {
        ClearExecutor.cancel();
        return false;
    }

    protected interface Raycast {
        TeleportUtils.RaycastResult cast(Vec3 from);
    }

    protected boolean doTeleport(double[] playerPos, String[] items, boolean sneak, double yOff, Raycast raycast) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return false;
        }
        if (client.player.getLastSentInput().shift() != sneak && !(sneak && ClearExecutor.goesUnheard(this, playerPos))) {
            return false; // wait until the server has seen the sneak state
        }
        if (!ClearExecutor.holdingAny(items) && !ClearExecutor.swapById(items)) {
            // A swap held a tick (his right click first, or one that would follow this tick's use: GrimAC PacketOrderE)
            // waits; only a missing item cancels.
            return ClearExecutor.swapHeldThisTick() || com.killer560.hub.util.HotbarSelect.swapWouldFlag() ? false : cancel();
        }
        Vec3 from = new Vec3(playerPos[0], playerPos[1] + TeleportUtils.eyeHeight(sneak), playerPos[2]);
        TeleportUtils.RaycastResult res = raycast.cast(from);
        if (sneak) {
            res = ClearExecutor.asPlanned(from, yaw, pitch, res);
        }
        if (!res.succeeded() || res.pos() == null) {
            ModChat.send(ClearExecutor.CHAT, ModChat.bad("Failed"), ModChat.dim(" from "), ModChat.value(fmt(from)),
                    ModChat.dim(" yaw "), ModChat.value(String.format(java.util.Locale.US, "%.1f", yaw)),
                    ModChat.dim(" pitch "), ModChat.value(String.format(java.util.Locale.US, "%.1f", pitch)));
            return cancel();
        }
        // An etherwarp hop says which block it expects, so the sim can tell a hop that landed off-plan.
        ClearExecutor.queueInteract(yaw, pitch, new Vec3(playerPos[0], playerPos[1], playerPos[2]),
                sneak ? res.pos() : null, items);
        playerPos[0] = res.pos().getX() + 0.5;
        // An etherwarp stands him on top of the block's shape: a fence or wall is a block and a half, so two up.
        playerPos[1] = sneak ? TeleportUtils.standYOn(Minecraft.getInstance().level, res.pos()) + yOff - 1.0 : res.pos().getY() + yOff;
        playerPos[2] = res.pos().getZ() + 0.5;
        return true;
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.US, "%.1f, %.1f, %.1f", v.x, v.y, v.z);
    }

    /** The reference {@code ClearEtherNode}: sneaking Aspect of the Void etherwarp. */
    /** Not final since fairy-souls-1017: Auto Fairy Souls' {@code pathfinding.EtherwarpHopper} warps with whatever
     *  etherwarp item is in the hotbar, and every "is this an etherwarp" test in {@code ClearExecutor} (the forced
     *  sneak above all) is an {@code instanceof EtherNode}. Its own node was a plain {@code ClearNode}, so the sneak was
     *  never forced and no hop of it ever went out ("the sneak never reached the server", testkit 1017-fairy-escape-ether). */
    public static class EtherNode extends ClearNode {
        /** The block the breaker takes out of this hop's line first ({@code ClearExecutor.tickExit}), null for none. */
        BlockPos dig;
        /** What is dug out of the line behind {@link #dig}, in order. */
        List<BlockPos> digNext = List.of();
        /** No other way leads out: an empty breaker's next charge is waited for. */
        boolean onlyWay;

        public EtherNode(Vec3 pos, float yaw, float pitch, int colour, List<Vec3> points) {
            super(pos, yaw, pitch, colour, points);
        }

        /** The block it lands on once {@link #dig} is gone; null when nothing is in its line. */
        BlockPos behindDig() {
            return dig == null ? null : BlockPos.containing(points.get(1));
        }

        /** The items this warp may use (Skyblock ids). */
        protected String[] items() {
            return new String[]{"ASPECT_OF_THE_VOID"};
        }

        /** The item's etherwarp range. */
        protected double range() {
            return 61.0;
        }

        @Override
        public boolean execute(double[] playerPos) {
            // The block top + 1.05, Hypixel's landing - and the sim's (SimAbilities.ETHERWARP_LANDING_OFFSET).
            return doTeleport(playerPos, items(), true, 1.05,
                    from -> TeleportUtils.getEtherPos(from, yaw, pitch, range()));
        }
    }

    /** The reference {@code ClearHypeNode}: 10-block wither-blade teleport. */
    public static final class HypeNode extends ClearNode {
        public HypeNode(Vec3 pos, float yaw, float pitch, int colour, List<Vec3> points) {
            super(pos, yaw, pitch, colour, points);
        }

        @Override
        public boolean execute(double[] playerPos) {
            return doTeleport(playerPos, new String[]{"HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE"}, false, 1.0,
                    from -> TeleportUtils.getTeleportPos(from, yaw, pitch, 10.0));
        }
    }

    /** The reference {@code TeleportPathNode.toEther}. */
    public static EtherNode toEther(EtherwarpPathfinder.Node node) {
        Vec3 from = new Vec3(node.x, node.y + TeleportUtils.eyeHeight(true), node.z);
        boolean digs = !node.dug.isEmpty();
        Vec3 target;
        if (digs) {
            target = Vec3.atLowerCornerOf(node.dug.get(node.dug.size() - 1));
        } else {
            Vec3 look = TeleportUtils.getLook(node.yaw, node.pitch).scale(60.0);
            TeleportUtils.RaycastResult hit = TeleportUtils.traverseVoxels(from.x, from.y, from.z, from.x + look.x, from.y + look.y,
                    from.z + look.z, true);
            target = hit.pos() != null ? Vec3.atLowerCornerOf(hit.pos()) : from.add(look);
        }
        EtherNode n = new EtherNode(node.vec(), node.yaw, node.pitch, 0xFFA500, List.of(from, target));
        if (digs) {
            n.dig = node.dug.get(0);
            n.digNext = node.dug.subList(1, node.dug.size() - 1);
            n.onlyWay = true;
        }
        return n;
    }
}
