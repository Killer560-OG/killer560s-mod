package com.killer560.hub.bloodcamp.mixin;

import com.killer560.hub.bloodcamp.BloodCampFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.world.entity.Entity;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only observation of three incoming packets (see {@link BloodCampFeature}). Injected right AFTER the thread
 *  hand-off call (ensureRunningOnSameThread) but before vanilla's handler, so entity positions still read the old state;
 *  at HEAD the hook ran twice per packet. Each call is guarded like {@code WitherDragonsPackets}: an exception out of a
 *  hook disconnects the client (disconnect.packetError). Never cancels anything. */
@Mixin(ClientPacketListener.class)
public abstract class BloodCampPacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleSetEquipment", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onSetEquipment(ClientboundSetEquipmentPacket packet, CallbackInfo ci) {
        try {
            BloodCampFeature.onSetEquipment(packet, ((ClientPacketListener) (Object) this).getLevel());
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("setEquipment", e);
        }
    }

    @Inject(method = "handleMoveEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onMoveEntity(ClientboundMoveEntityPacket packet, CallbackInfo ci) {
        try {
            BloodCampFeature.onMoveEntity(packet, ((ClientPacketListener) (Object) this).getLevel());
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("moveEntity", e);
        }
    }

    /** A blood mob's skull stand moved by an absolute position. Same hook point as the move packet; targets checked on 26.3 and 26.2. */
    @Inject(method = "handleEntityPositionSync", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onPositionSync(ClientboundEntityPositionSyncPacket packet, CallbackInfo ci) {
        try {
            BloodCampFeature.onAbsoluteMove(com.killer560.hub.compat.McPackets.positionSyncId(packet),
                    com.killer560.hub.compat.McPackets.positionSyncPos(packet), ((ClientPacketListener) (Object) this).getLevel(),
                    "position sync");
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("positionSync", e);
        }
    }

    @Inject(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onTeleportEntity(ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
        try {
            // A teleport relative on any axis is a delta, not a place: left to the move model's next packet.
            if (packet.relatives().contains(net.minecraft.world.entity.Relative.X)
                    || packet.relatives().contains(net.minecraft.world.entity.Relative.Y)
                    || packet.relatives().contains(net.minecraft.world.entity.Relative.Z)) {
                return;
            }
            BloodCampFeature.onAbsoluteMove(packet.id(), packet.change().position(),
                    ((ClientPacketListener) (Object) this).getLevel(), "teleport");
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("teleportEntity", e);
        }
    }

    @Inject(method = "handleRemoveEntities", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onRemoveEntities(ClientboundRemoveEntitiesPacket packet, CallbackInfo ci) {
        try {
            BloodCampFeature.onRemoveEntities(packet, ((ClientPacketListener) (Object) this).getLevel());
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("removeEntities", e);
        }
    }

    /** A death event (id 3) for a blood mob: a player-model NPC stays alive on the client after it (see {@code BloodCampFeature.DEAD_IDS}). Same hook point as the others. */
    @Inject(method = "handleEntityEvent", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$onEntityEvent(net.minecraft.network.protocol.game.ClientboundEntityEventPacket packet, CallbackInfo ci) {
        try {
            ClientPacketListener self = (ClientPacketListener) (Object) this;
            Entity entity = packet.getEntity(self.getLevel());
            if (entity != null) {
                BloodCampFeature.onEntityEvent(entity.getId(), packet.getEventId(), self.getLevel());
            }
        } catch (RuntimeException e) {
            killer560smod$bloodCampHandlerThrew("entityEvent", e);
        }
    }

    @Unique
    private static void killer560smod$bloodCampHandlerThrew(String what, RuntimeException e) {
        ModLog.get("killer560smod-bloodcamp").error("[BloodCamp] {} handler threw", what, e);
    }
}
