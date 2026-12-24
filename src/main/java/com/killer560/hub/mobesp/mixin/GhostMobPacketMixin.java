package com.killer560.hub.mobesp.mixin;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.mobesp.GhostMobs;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link GhostMobs}' packets: every one that proves the server still tracks an entity, and the sounds of deaths and blasts.
 * Each hook sits right after the thread hand-off, so it runs once, on the client thread; it never throws.
 */
@Mixin(ClientPacketListener.class)
public abstract class GhostMobPacketMixin {

    private static final String ENSURE = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
            + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
            + "Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleAddEntity", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostAdd(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.getId());
    }

    @Inject(method = "handleMoveEntity", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostMove(ClientboundMoveEntityPacket packet, CallbackInfo ci) {
        Entity e = packet.getEntity(((ClientPacketListener) (Object) this).getLevel());
        if (e != null) {
            GhostMobs.heard(e.getId());
        }
    }

    @Inject(method = "handleRotateMob", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostHead(ClientboundRotateHeadPacket packet, CallbackInfo ci) {
        Entity e = packet.getEntity(((ClientPacketListener) (Object) this).getLevel());
        if (e != null) {
            GhostMobs.heard(e.getId());
        }
    }

    @Inject(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostTeleport(ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.id());
    }

    @Inject(method = "handleEntityPositionSync", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostSync(ClientboundEntityPositionSyncPacket packet, CallbackInfo ci) {
        GhostMobs.heard(McPackets.positionSyncId(packet));
    }

    @Inject(method = "handleSetEntityData", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostData(ClientboundSetEntityDataPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.id());
    }

    @Inject(method = "handleSetEntityMotion", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostMotion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.id());
    }

    @Inject(method = "handleEntityEvent", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostEvent(ClientboundEntityEventPacket packet, CallbackInfo ci) {
        Entity e = packet.getEntity(((ClientPacketListener) (Object) this).getLevel());
        if (e != null && packet.getEventId() == EntityEvent.DEATH) {
            GhostMobs.died(e.getId());
        } else if (e != null) {
            GhostMobs.heard(e.getId());
        }
    }

    @Inject(method = "handleHurtAnimation", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostHurt(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.id());
    }

    @Inject(method = "handleDamageEvent", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostDamage(ClientboundDamageEventPacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.entityId());
    }

    @Inject(method = "handleAnimate", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostSwing(ClientboundAnimatePacket packet, CallbackInfo ci) {
        GhostMobs.heard(packet.getId());
    }

    @Inject(method = "handleSoundEvent", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostSound(ClientboundSoundPacket packet, CallbackInfo ci) {
        GhostMobs.onSound(packet);
    }

    @Inject(method = "handleRemoveEntities", at = @At(value = "INVOKE", target = ENSURE, shift = At.Shift.AFTER))
    private void killer560smod$ghostRemove(ClientboundRemoveEntitiesPacket packet, CallbackInfo ci) {
        it.unimi.dsi.fastutil.ints.IntList ids = McPackets.removedEntityIds(packet);
        for (int i = 0; i < ids.size(); i++) {
            GhostMobs.removed(ids.getInt(i));
        }
    }
}
