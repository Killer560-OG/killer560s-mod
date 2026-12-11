package com.killer560.hub.util;

import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;

/** The Superboom's left click, shared by Auto Routes' boom node, AP3's and Auto Clear's King Midas altar. */
public final class BoomTap {

    private BoomTap() {
    }

    /** {@link #send} and the swing at the head of this tick's movement packet, behind his click (else GrimAC PacketOrderI). */
    public static void atMove(Minecraft client, LocalPlayer player, BlockPos target, Direction face) {
        DigWindow.reserve(target);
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
        if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeStartPrediction(client.level, sequence -> new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, target, face, sequence));
        } else {
            player.connection.send(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, target, face));
        }
        player.connection.send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, target, Direction.DOWN));
    }
}
