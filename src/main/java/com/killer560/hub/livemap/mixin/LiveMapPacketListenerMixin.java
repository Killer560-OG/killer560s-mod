package com.killer560.hub.livemap.mixin;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.livemap.InteractiveMapFeature;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import com.killer560.hub.livemap.autoclear.LevelEtherGrid;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Interactive Map packet hooks: "Keep chunks loaded" cancels {@code ClientboundForgetLevelChunkPacket} so far rooms stay
 * scannable, and {@code ClientboundPlayerPositionPacket} tells the executor the server synced the last teleport.
 * Both inject after {@code ensureRunningOnSameThread}, so they run once, on the client thread.
 */
@Mixin(ClientPacketListener.class)
public abstract class LiveMapPacketListenerMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleForgetLevelChunk", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$liveMapKeepChunks(ClientboundForgetLevelChunkPacket packet, CallbackInfo ci) {
        try {
            if (!com.killer560.hub.chunkcache.ChunkCacheManager.takeSimForget(packet.pos())
                    && LiveMapConfig.getInstance().isKeepChunksLoaded()) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            killer560smod$liveMap$hookThrew("forgetChunk", e);
        }
    }

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            require = 0)
    private void killer560smod$liveMapPositionSync(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            if (InteractiveMapFeature.ENGINE) {
                ClearExecutor.onServerPositionPacket();
            }
            // Auto Routes' landing check: a teleport really happened (see RouteExecutor#landed).
            if (com.killer560.hub.modules.Modules.installed("autoroutes")) {
                com.killer560.hub.autoroutes.RouteExecutor.onServerPositionPacket();
            }
            // Auto Clear: tells its own hops' landings from a server correction (which it never stops on).
            if (InteractiveMapFeature.ENGINE) {
                com.killer560.hub.autoclear.ClearHooks.onServerPosition.run();
            }
            // A walk does not start its keys in the tick that answers this teleport.
            com.killer560.hub.pathfinding.ShortWalk.onServerPositionPacket(net.minecraft.client.Minecraft.getInstance().player);
            // Insta-clear recorder: the next room entry came by teleport (etherwarp, AOTV, leap), not on foot.
            if (InteractiveMapFeature.ENGINE) {
                com.killer560.hub.autosecret.InstaClearTracker.onServerPositionPacket();
            }
        } catch (RuntimeException e) {
            killer560smod$liveMap$hookThrew("movePlayer", e);
        }
    }

    // Invalidates the pathfinder's block cache (LevelEtherGrid) when a block changes. At RETURN, not before: invalidating
    // before vanilla applies the change would let the planner thread refill the section from the old blocks.

    @Inject(method = "handleBlockUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$etherGridBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            LevelEtherGrid.invalidate(packet.getPos(), packet.getBlockState());
        } catch (RuntimeException e) {
            killer560smod$liveMap$hookThrew("blockUpdate", e);
        }
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$etherGridSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        try {
            LevelEtherGrid.invalidate(packet);
        } catch (RuntimeException e) {
            killer560smod$liveMap$hookThrew("sectionUpdate", e);
        }
    }

    @Inject(method = "handleLevelChunkWithLight", at = @At("RETURN"), require = 0)
    private void killer560smod$etherGridChunk(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
        try {
            LevelEtherGrid.invalidateColumn(McPackets.chunkX(packet), McPackets.chunkZ(packet));
        } catch (RuntimeException e) {
            killer560smod$liveMap$hookThrew("levelChunk", e);
        }
    }

    // An exception out of a packet hook disconnects the client ("Network Protocol Error"), so fail closed to a log line
    // and let vanilla handle the packet.
    @Unique
    private static void killer560smod$liveMap$hookThrew(String what, RuntimeException e) {
        ModLog.get("killer560smod-livemap").error("[LiveMap] {} packet hook threw", what, e);
    }
}
