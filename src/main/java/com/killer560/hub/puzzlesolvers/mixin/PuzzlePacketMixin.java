package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.autopuzzles.AutoBeams;
import com.killer560.hub.puzzlesolvers.TeleportMazeSolverFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only packet observation for the puzzle solvers/autos. The hooks sit right AFTER {@code ensureRunningOnSameThread}: main thread only, before vanilla applies the packet. Never cancels. {@code require = 0}.
 *  <p>
 *  Guarded: an exception out of a clientbound packet handler disconnects the client ("Network Protocol Error"), so every hook fails closed to a log line. */
@Mixin(ClientPacketListener.class)
public abstract class PuzzlePacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$puzzles$onMovePlayer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            TeleportMazeSolverFeature.onPlayerPosition(packet);
            com.killer560.hub.autopuzzles.AutoBoulder.onServerPosition();
            com.killer560.hub.autopuzzles.AutoPuzzleUtil.onServerPosition();
        } catch (RuntimeException e) {
            killer560smod$puzzles$hookThrew("movePlayer", e);
        }
    }

    @Inject(method = "handleSoundEvent", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$puzzles$onSound(ClientboundSoundPacket packet, CallbackInfo ci) {
        try {
            AutoBeams.onSound(packet);
        } catch (RuntimeException e) {
            killer560smod$puzzles$hookThrew("sound", e);
        }
    }

    // Water Board's gates (autopuzzles/WaterGates): at RETURN, so the change is in the level and it runs once, on the client thread.
    @Inject(method = "handleBlockUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$puzzles$onBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            com.killer560.hub.autopuzzles.WaterGates.onBlock(packet.getPos());
        } catch (RuntimeException e) {
            killer560smod$puzzles$hookThrew("blockUpdate", e);
        }
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$puzzles$onSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        com.killer560.hub.autopuzzles.WaterGates.onSection();
    }

    @Inject(method = "handleBlockEvent", at = @At("RETURN"), require = 0)
    private void killer560smod$puzzles$onBlockEvent(ClientboundBlockEventPacket packet, CallbackInfo ci) {
        try {
            com.killer560.hub.autopuzzles.WaterGates.onBlock(packet.getPos());
        } catch (RuntimeException e) {
            killer560smod$puzzles$hookThrew("blockEvent", e);
        }
    }

    @Unique
    private static void killer560smod$puzzles$hookThrew(String what, RuntimeException e) {
        ModLog.get("killer560smod-puzzlesolvers").error("[PuzzleSolvers] {} packet hook threw", what, e);
    }
}
