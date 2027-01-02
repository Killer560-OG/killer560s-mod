package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RightClick;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link RightClick}'s source of truth: the movement packets, block clicks and item uses as they LEAVE this client,
 * in server order. Read-only, at HEAD of {@code ClientCommonPacketListenerImpl.send}, client thread only; a throw is
 * swallowed so the packet goes.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class RightClickSendMixin {

    @Inject(method = "send", at = @At("HEAD"), require = 0)
    private void killer560smod$rightClickTap(Packet<?> packet, CallbackInfo ci) {
        try {
            if (Minecraft.getInstance().isSameThread()) {
                // GrimAC PacketOrderE: what a held-item change must not follow inside one server tick (util/HotbarSelect).
                com.killer560.hub.util.HotbarSelect.onPacketSent(packet);
                // GrimAC DuplicateRotPlace: the yaw turn before each block click (util/PlaceRotationGuard).
                com.killer560.hub.util.PlaceRotationGuard.onPacketSent(packet);
                // GrimAC MultiBreak: one block dug per server tick (util/DigWindow).
                com.killer560.hub.util.DigWindow.onPacketSent(packet);
                // GrimAC Reach cancelBuffer: whether a no-look entity click would be taken (util/GrimHitBuffer).
                com.killer560.hub.util.GrimHitBuffer.onPacketSent(packet);
                if (packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerActionPacket a
                        && (a.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                        || a.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK)) {
                    com.killer560.hub.util.MiningHooks.treasureDig.accept(a.getPos());
                }
            }
            if (packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundUseItemPacket
                    || packet instanceof net.minecraft.network.protocol.game.ServerboundPlayerActionPacket
                    || packet instanceof net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
                    && !com.killer560.hub.util.HotbarSelect.telling()
                    || packet instanceof net.minecraft.network.protocol.game.ServerboundInteractPacket
                    || packet instanceof net.minecraft.network.protocol.game.ServerboundPunchPacket) {
                // Anything that acts on the world: the next node starts in the same tick only if none went.
                if (com.killer560.hub.modules.Modules.installed("autoroutes")) com.killer560.hub.autoroutes.RouteExecutor.onActionPacket();
            }
            if (packet instanceof net.minecraft.network.protocol.game.ServerboundClientTickEndPacket) {
                // Click-gap clock: the server judges a use against a click by the ticks between them.
                com.killer560.hub.util.ClickGap.onTickEndSent();
            }
            if (packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundUseItemOnPacket
                    || packet instanceof ServerboundUseItemPacket) {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player == null || !mc.isSameThread()) {
                    return;
                }
                if (packet instanceof ServerboundUseItemPacket
                        && com.killer560.hub.modules.Modules.installed("playerstats")) {
                    com.killer560.hub.playerstats.PlayerStatsFeature.onUseSent(mc.player.getMainHandItem(), mc.player.isShiftKeyDown());
                }
                if (packet instanceof ServerboundMovePlayerPacket move) {
                    RightClick.onMove(mc.player, move);
                } else if (packet instanceof ServerboundUseItemOnPacket useOn) {
                    RightClick.onUseOn(mc.player, useOn);
                    com.killer560.hub.dungeon.SecretDrops.onBlockClick(McPackets.useItemOnHitResult(useOn).getBlockPos());
                    if (com.killer560.hub.modules.Modules.installed("scorecalc")) {
                        com.killer560.hub.scorecalc.EarlyCounts.onBlockClick(McPackets.useItemOnHitResult(useOn).getBlockPos());
                    }
                    com.killer560.hub.util.MiningHooks.treasureUse.accept(McPackets.useItemOnHitResult(useOn).getBlockPos());
                    if (com.killer560.hub.modules.Modules.installed("dungeonalerts")) {
                        com.killer560.hub.dungeonalerts.SecretSound.onUseSent(McPackets.useItemOnHitResult(useOn).getBlockPos());
                    }
                    com.killer560.hub.util.ClickGap.onBlockClickSent(mc.player, McPackets.useItemOnHand(useOn),
                            McPackets.useItemOnSequence(useOn));
                } else {
                    RightClick.onUse(mc.player, (ServerboundUseItemPacket) packet);
                    com.killer560.hub.autoclear.BatLog.onUseSent(mc.player, (ServerboundUseItemPacket) packet);
                    com.killer560.hub.util.ClickGap.onItemUseSent(mc.player,
                            McPackets.useItemHand((ServerboundUseItemPacket) packet));
                }
                if (!(packet instanceof ServerboundMovePlayerPacket) && com.killer560.hub.modules.Modules.installed("autoroutes")) {
                    // A use as it leaves the client: what a sceptre BAT node counts its first downward uses by.
                    com.killer560.hub.autoroutes.AwaitEvents.onUseSent();
                    // His own right click mid-route: its teleport is not a server correction.
                    com.killer560.hub.autoroutes.RouteExecutor.onUseSent();
                }
            }
        } catch (Throwable t) {
            killer560smod$rightClickTap$threw(t);
        }
    }

    @Unique
    private static void killer560smod$rightClickTap$threw(Throwable t) {
        ModLog.get("killer560smod-rightclick").error("[RightClick] send tap threw - the packet still went", t);
    }
}
