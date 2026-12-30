package com.killer560.hub.util;

import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;

/** The Superboom's left click, shared by Auto Routes' boom node, AP3's and Auto Clear's King Midas altar, and the
 *  server's answer to it. */
public final class BoomTap {

    /** Hypixel refuses a Superboom that comes within 400 ms of the last one it took. A refused one does not restart that. */
    private static final int COOLDOWN_TICKS = 8;
    /** No explosion later than this after the last one taken is no cooldown refusal (client and server ticks drift). */
    private static final int REFUSED_WITHIN_TICKS = 12;

    /** The last tap: the middle of the block in front of the face it hit, the tick it went, its prediction sequence. */
    private static Vec3 front;
    private static int wentAt;
    private static int sequence = -1;
    /** The tap before it, its explosion not heard yet: losing that sound would lose the cooldown. */
    private static Vec3 earlierFront;
    private static int earlierWentAt;
    /** Whether the last tap exploded, and the tick the last one that did had gone. */
    private static boolean exploded;
    private static int explodedAt = Integer.MIN_VALUE / 2;

    private BoomTap() {
    }

    /** {@link #send} and the swing at the head of this tick's movement packet, behind his click (else GrimAC PacketOrderI). */
    public static void atMove(Minecraft client, LocalPlayer player, BlockPos target, Direction face) {
        DigWindow.reserve(target);
        note(target, face); // the last boom's answer is not this one's
        BeforeMove.atMove(() -> {
            send(client, player, target, face);
            com.killer560.hub.compat.McCompat.swingAttack(player);
        });
    }

    /**
     * Packet for packet what a vanilla tap on {@code target} sends: START through the block-prediction sequence with the
     * face the ray struck, then ABORT with face DOWN (vanilla's stopDestroyBlock always says DOWN; an ABORT carrying the
     * struck face makes GrimAC's PositionBreakB flag every later dig). The caller turns the body to the block first, so
     * GrimAC's RotationBreak sees a look that strikes it, and swings.
     */
    public static void send(Minecraft client, LocalPlayer player, BlockPos target, Direction face) {
        note(target, face);
        if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeStartPrediction(client.level, s -> {
                sequence = s;
                return new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                        target, face, s);
            });
        } else {
            player.connection.send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, target, face));
        }
        player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, target, Direction.DOWN));
    }

    /** A tap goes now: {@link #onSound} listens for its explosion. A vanilla left click calls it itself. */
    public static void note(BlockPos target, Direction face) {
        Vec3 next = Vec3.atCenterOf(target.relative(face));
        if (front != null && !exploded && !front.equals(next)) {
            earlierFront = front;
            earlierWentAt = wentAt;
        }
        front = next;
        wentAt = ClickGap.tickEndsSent();
        sequence = -1;
        exploded = false;
    }

    /** From the sound packets: a boom the server took explodes in the middle of the block in front of the face it hit. */
    public static void onSound(ClientboundSoundPacket packet) {
        if (!packet.getSound().value().location().equals(SoundEvents.GENERIC_EXPLODE.value().location())) {
            return;
        }
        if (front != null && !exploded && front.distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) < 0.01) {
            exploded = true;
            explodedAt = wentAt;
        } else if (earlierFront != null && earlierFront.distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) < 0.01) {
            explodedAt = Math.max(explodedAt, earlierWentAt);
            earlierFront = null;
        }
    }

    /** The server took the last tap, and all it blew is gone here: Hypixel sends the explosion, the blocks, then the ack. */
    public static boolean taken() {
        return exploded && ChestWindows.applied(sequence);
    }

    /** The server refused the last tap as too close behind the one before it: an ack with no explosion. */
    public static boolean refused() {
        return !exploded && ChestWindows.applied(sequence) && wentAt - explodedAt <= REFUSED_WITHIN_TICKS;
    }

    /** Ticks until a tap is far enough behind the last one the server took, 0 = now. */
    public static int cooldownLeft() {
        return Math.max(0, COOLDOWN_TICKS - (ClickGap.tickEndsSent() - explodedAt));
    }
}
