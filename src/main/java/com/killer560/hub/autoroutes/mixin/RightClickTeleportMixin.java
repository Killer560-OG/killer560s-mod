package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RightClick;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The other half of {@link RightClickSendMixin}: vanilla answers a server teleport with packets sent on the
 * {@code Connection} directly, which the listener-level send tap never sees. At RETURN of {@code handleMovePlayer}
 * (reached once, on the client thread) {@link RightClick#onTeleportAnswered} records what it told the server.
 * Read-only; a throw is swallowed (a clientbound hook that throws disconnects him).
 */
@Mixin(ClientPacketListener.class)
public abstract class RightClickTeleportMixin {

    @Unique
    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Unique
    private static final String ANSWER = "net/minecraft/network/protocol/game/ServerboundAcceptTeleportationPacket";

    /**
     * Before vanilla applies the packet and answers it: a path hop landing may turn the body to the next hop's look
     * here, so the answer carries it ({@code RouteExecutor.beforeTeleportAnswer}). Nothing is canceled.
     */
    @Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            require = 0)
    private void killer560smod$routeBeforeAnswer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!com.killer560.hub.modules.Modules.installed("autoroutes")
                    || mc.player == null || packet == null || packet.change() == null || !mc.isSameThread()) {
                return;
            }
            net.minecraft.world.entity.PositionMoveRotation target = net.minecraft.world.entity.PositionMoveRotation
                    .calculateAbsolute(net.minecraft.world.entity.PositionMoveRotation.of(mc.player), packet.change(),
                            packet.relatives());
            com.killer560.hub.autoroutes.RouteExecutor.beforeTeleportAnswer(mc.player, target.position());
        } catch (Throwable t) {
            killer560smod$rightClickTeleport$threw(t);
        }
    }

    /**
     * The packet applied (he stands on the landing), its answer not built yet: a body turned here goes out in the answer,
     * so a click or cast that needs a look the server has heard can go on the landing's own tick. Not where the server
     * sets the look itself: its answer must carry that one.
     */
    @Inject(method = "handleMovePlayer", at = @At(value = "NEW", target = ANSWER), require = 0)
    private void killer560smod$landedBeforeAnswer(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || mc.player == null || mc.player.isPassenger()
                    || !mc.isSameThread() || !packet.relatives().containsAll(net.minecraft.world.entity.Relative.ROTATION)) {
                return;
            }
            float yaw = mc.player.getYRot();
            if (com.killer560.hub.modules.Modules.installed("autoroutes")) {
                com.killer560.hub.autoroutes.RouteExecutor.secretLookInAnswer(mc);
            }
            if (com.killer560.hub.modules.Modules.installed("autoclear")) {
                com.killer560.hub.autoclear.AutoClearFeature.castLookInAnswer(mc);
            }
            com.killer560.hub.util.PlaceRotationGuard.beforeAnswer(mc.player, yaw);
        } catch (Throwable t) {
            killer560smod$rightClickTeleport$threw(t);
        }
    }

    @Inject(method = "handleMovePlayer", at = @At("RETURN"), require = 0)
    private void killer560smod$rightClickTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.isSameThread()) {
                RightClick.onTeleportAnswered(mc.player);
            }
        } catch (Throwable t) {
            killer560smod$rightClickTeleport$threw(t);
        }
    }

    @Unique
    private static void killer560smod$rightClickTeleport$threw(Throwable t) {
        ModLog.get("killer560smod-rightclick").error("[RightClick] teleport hook threw", t);
    }
}
