package com.killer560.hub.dungeonextras.mixin;

import com.killer560.hub.dungeonextras.ForeignBreakerProbe;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * READ-ONLY tap on everything this client sends, so {@link ForeignBreakerProbe} can describe another mod's breaker aura.
 * Targets {@code ClientCommonPacketListenerImpl.send(Packet<?>)}, which {@code ClientPacketListener} inherits, so every
 * {@code player.connection.send(...)} passes through. The target is verified: a hook on a guessed signature fails SILENTLY
 * under {@code defaultRequire: 0}, and a probe that counts nothing reads as a finding. Nothing is canceled or copied; any
 * throw is swallowed, since this sits on the send path of every packet.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class OutboundBreakMixin {

    @Inject(method = "send", at = @At("HEAD"), require = 0)
    private void killer560smod$tapOutbound(Packet<?> packet, CallbackInfo ci) {
        try {
            if (packet instanceof ServerboundPlayerActionPacket a
                    && a.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
                var level = net.minecraft.client.Minecraft.getInstance().level;
                if (level != null) {
                    com.killer560.hub.dungeonbreaker.BreakerCharges.onDigSent(a.getPos(), level.getBlockState(a.getPos()));
                }
            }
            if (!ForeignBreakerProbe.active()) {
                return;
            }
            if (packet instanceof ServerboundPlayerActionPacket action) {
                switch (action.getAction()) {
                    case START_DESTROY_BLOCK ->
                            ForeignBreakerProbe.onStartDestroy(action.getPos(), action.getDirection(),
                                    action.getSequence());
                    case ABORT_DESTROY_BLOCK -> ForeignBreakerProbe.onAbortDestroy(action.getPos(),
                            action.getSequence());
                    case STOP_DESTROY_BLOCK -> ForeignBreakerProbe.onStopDestroy(action.getPos(),
                            action.getSequence());
                    default -> {
                        // every other action (drops, offhand swap, STAB) is not a break - ignore it
                    }
                }
            } else if (packet instanceof ServerboundPunchPacket) {
                ForeignBreakerProbe.onSwing();
            } else if (packet instanceof ServerboundSetCarriedItemPacket) {
                ForeignBreakerProbe.onHotbarSwap();
            }
        } catch (Throwable t) {
            killer560smod$outbound$threw(t);
        }
    }

    @Unique
    private static void killer560smod$outbound$threw(Throwable t) {
        ModLog.get("killer560smod-dungeonextras")
                .error("[DungeonExtras] outbound packet probe threw - it is read-only, so the packet still went", t);
    }
}
