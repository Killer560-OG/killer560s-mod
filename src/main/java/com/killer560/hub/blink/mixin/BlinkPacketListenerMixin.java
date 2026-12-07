package com.killer560.hub.blink.mixin;

import com.killer560.hub.blink.BlinkFeature;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The server packets that end or interrupt a Blink hold, each right after {@code PacketUtils.ensureRunningOnSameThread}
 * (so vanilla's reply goes out after what was held): {@code handleMovePlayer} (release, honor the teleport),
 * {@code handleLogin} / {@code handleRespawn} (held moves dropped), {@code handleConfigurationStart} (release all).
 * Nothing is canceled and a throw is swallowed: an exception out of a packet handler disconnects the client.
 */
@Mixin(ClientPacketListener.class)
public abstract class BlinkPacketListenerMixin {

    @Unique
    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$blinkPosition(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null || packet == null || packet.change() == null) {
                BlinkFeature.onServerPosition(null, null);
                return;
            }
            PositionMoveRotation target = PositionMoveRotation.calculateAbsolute(
                    PositionMoveRotation.of(player), packet.change(), packet.relatives());
            BlinkFeature.onServerPosition(player.position(), target.position());
            com.killer560.hub.invwalk.InventoryWalkFeature.onServerPosition(player.position(), target.position());
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    @Inject(method = "handleLogin", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$blinkLogin(ClientboundLoginPacket packet, CallbackInfo ci) {
        try {
            BlinkFeature.onWorldChange();
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    @Inject(method = "handleRespawn", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$blinkRespawn(ClientboundRespawnPacket packet, CallbackInfo ci) {
        try {
            BlinkFeature.onWorldChange();
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    @Inject(method = "handleConfigurationStart", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD,
            shift = At.Shift.AFTER))
    private void killer560smod$blinkConfiguration(ClientboundStartConfigurationPacket packet, CallbackInfo ci) {
        try {
            BlinkFeature.onConfigurationStart();
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /** An explosion that pushes him ({@code playerKnockback()} is an Optional). */
    @Inject(method = "handleExplosion", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER))
    private void killer560smod$blinkExplosion(net.minecraft.network.protocol.game.ClientboundExplodePacket packet,
            CallbackInfo ci) {
        try {
            if (packet != null && packet.playerKnockback().isPresent()
                    && packet.playerKnockback().get().lengthSqr() > 0.01) {
                com.killer560.hub.blink.BlinkCharge.onServerPush("explosion " + packet.playerKnockback().get());
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /** A velocity for the local player. */
    @Inject(method = "handleSetEntityMotion", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD,
            shift = At.Shift.AFTER))
    private void killer560smod$blinkMotion(net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket packet,
            CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            // Under 0.1 blocks a tick (sent after a teleport; gravity is 0.08) is no more than his own physics: not a push.
            if (player != null && packet != null && packet.id() == player.getId()
                    && packet.movement().lengthSqr() > 0.01) {
                com.killer560.hub.blink.BlinkCharge.onServerPush("velocity " + packet.movement());
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /**
     * A block near him changed in a way he could bump into: GrimAC moves its world only when the ping sent before the update
     * is answered, which Charge holds a second, so the change waits for that answer (BlinkCharge.deferBlockUpdate). His own
     * break instead sends every held answer at once and is applied now (BlinkCharge.catchUpForOwnBreak).
     */
    @Inject(method = "handleBlockUpdate", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true)
    private void killer560smod$blinkBlock(net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket packet,
            CallbackInfo ci) {
        try {
            if (packet != null && !com.killer560.hub.blink.BlinkCharge.applyingDeferred()
                    && com.killer560.hub.blink.BlinkCharge.deferBlocks()
                    && (killer560smod$blink$bumps(packet.getPos(), packet.getBlockState())
                    || killer560smod$blink$ownGap(packet.getPos(), packet.getBlockState()))) {
                if (killer560smod$blink$ownBreak(packet.getPos(), packet.getBlockState())) {
                    return;
                }
                if (com.killer560.hub.blink.BlinkCharge.catchUpForAuto()) {
                    return; // Auto Charge's answers went: the change applies now
                }
                ClientPacketListener self = (ClientPacketListener) (Object) this;
                com.killer560.hub.blink.BlinkCharge.deferBlockUpdate(() -> self.handleBlockUpdate(packet));
                ci.cancel();
            } else if (packet != null && com.killer560.hub.blink.BlinkCharge.isActive()) {
                killer560smod$blink$digBack(packet.getPos(), packet.getBlockState());
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void killer560smod$blinkBlocks(net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket packet,
            CallbackInfo ci) {
        try {
            if (packet == null || !com.killer560.hub.blink.BlinkCharge.isActive()) {
                return;
            }
            boolean hold = !com.killer560.hub.blink.BlinkCharge.applyingDeferred()
                    && com.killer560.hub.blink.BlinkCharge.deferBlocks();
            boolean[] hit = {false};
            net.minecraft.core.BlockPos[] own = {null};
            packet.runUpdates((pos, state) -> {
                boolean ownGap = hold && killer560smod$blink$ownGap(pos, state);
                if (ownGap || (hold && killer560smod$blink$bumps(pos, state))) {
                    hit[0] = true;
                    if (own[0] == null && ownGap) {
                        own[0] = pos.immutable();
                        return;
                    }
                }
                killer560smod$blink$digBack(pos, state);
            });
            // Every change in the packet shares its ping, so his own break among them lets the whole packet through.
            if (hit[0] && own[0] != null && com.killer560.hub.blink.BlinkCharge.catchUpForOwnBreak(own[0])) {
                return;
            }
            if (hit[0] && !com.killer560.hub.blink.BlinkCharge.catchUpForAuto()) {
                ClientPacketListener self = (ClientPacketListener) (Object) this;
                com.killer560.hub.blink.BlinkCharge.deferBlockUpdate(() -> self.handleChunkBlocksUpdate(packet));
                ci.cancel();
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /** An entity move near him waits for its ping's answer while Charge holds them (BlinkCharge.holdEntityMove). */
    @Inject(method = "handleMoveEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true)
    private void killer560smod$blinkMove(net.minecraft.network.protocol.game.ClientboundMoveEntityPacket packet,
            CallbackInfo ci) {
        if (!com.killer560.hub.blink.BlinkCharge.isActive()) {
            return;
        }
        ClientPacketListener self = (ClientPacketListener) (Object) this;
        var level = Minecraft.getInstance().level;
        var e = packet == null || level == null ? null : packet.getEntity(level);
        if (e != null) {
            killer560smod$blink$hold(e.getId(), e, null, killer560smod$blink$live(self, () -> self.handleMoveEntity(packet)), ci);
        }
    }

    @Inject(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void killer560smod$blinkTp(net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket packet,
            CallbackInfo ci) {
        if (packet == null || !com.killer560.hub.blink.BlinkCharge.isActive()) {
            return;
        }
        ClientPacketListener self = (ClientPacketListener) (Object) this;
        killer560smod$blink$hold(packet.id(), null, packet.relatives().isEmpty() ? packet.change().position() : null,
                killer560smod$blink$live(self, () -> self.handleTeleportEntity(packet)), ci);
    }

    @Inject(method = "handleEntityPositionSync", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD,
            shift = At.Shift.AFTER), cancellable = true)
    private void killer560smod$blinkSync(net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket packet,
            CallbackInfo ci) {
        if (packet == null || !com.killer560.hub.blink.BlinkCharge.isActive()) {
            return;
        }
        ClientPacketListener self = (ClientPacketListener) (Object) this;
        killer560smod$blink$hold(packet.id(), null, com.killer560.hub.compat.McPackets.positionSyncPos(packet),
                killer560smod$blink$live(self, () -> self.handleEntityPositionSync(packet)), ci);
    }

    /** A held entity change applies only on the live connection: one held across a world change would hit a dead listener (level null). */
    @Unique
    private static Runnable killer560smod$blink$live(ClientPacketListener self, Runnable apply) {
        return () -> {
            if (Minecraft.getInstance().getConnection() == self && Minecraft.getInstance().level != null) {
                apply.run();
            }
        };
    }

    @Unique
    private static void killer560smod$blink$hold(int id, net.minecraft.world.entity.Entity e, net.minecraft.world.phys.Vec3 to,
            Runnable apply, CallbackInfo ci) {
        try {
            var level = Minecraft.getInstance().level;
            if (com.killer560.hub.blink.BlinkCharge.holdEntityMove(id, e != null || level == null ? e : level.getEntity(id),
                    to, apply)) {
                ci.cancel();
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /** A block he dug becoming walkable: the answers go at once and it applies now (BlinkCharge.catchUpForOwnBreak). */
    @Unique
    private static boolean killer560smod$blink$ownBreak(net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState next) {
        var level = Minecraft.getInstance().level;
        return level != null && next.getCollisionShape(level, pos).isEmpty()
                && com.killer560.hub.blink.BlinkCharge.catchUpForOwnBreak(pos);
    }

    /** A block he dug opening up, at any distance: a shot runs 7+ blocks, so a far break shown before GrimAC has it puts the shot into a wall GrimAC still has. */
    @Unique
    private static boolean killer560smod$blink$ownGap(net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState next) {
        var level = Minecraft.getInstance().level;
        return level != null && pos != null && next != null && next.getCollisionShape(level, pos).isEmpty()
                && !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && com.killer560.hub.blink.BlinkCharge.isOwnDig(pos);
    }

    /** A break let through without a hold: no catch-up waits for it (BlinkCharge.ownDigBack). */
    @Unique
    private static void killer560smod$blink$digBack(net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState next) {
        var level = Minecraft.getInstance().level;
        if (level != null && next.getCollisionShape(level, pos).isEmpty()) {
            com.killer560.hub.blink.BlinkCharge.ownDigBack(pos);
        }
    }

    /** Within a shot's reach of his box, and its collision changes from what the client has there now. */
    @Unique
    private static boolean killer560smod$blink$bumps(net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState next) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || pos == null || next == null || player.level() == null) {
            return false;
        }
        if (!player.getBoundingBox().inflate(com.killer560.hub.blink.BlinkCharge.shotReach(player))
                .intersects(new net.minecraft.world.phys.AABB(pos))) {
            return false;
        }
        var level = player.level();
        var now = level.getBlockState(pos);
        return now.getCollisionShape(level, pos).isEmpty() != next.getCollisionShape(level, pos).isEmpty();
    }

    @Unique
    private static void killer560smod$blink$threw(Throwable t) {
        ModLog.get("killer560smod-blink").error("[Blink] packet hook threw", t);
    }
}
