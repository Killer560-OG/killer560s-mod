package com.killer560.hub.roomsim;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * The sim player's velocity, server side. Every packet the sim server sends him passes {@link #filter}
 * ({@code mixin/SimNoKnockbackMixin}): his motion packets are dropped unless sent through {@link #push} (Bonzo's Staff,
 * Jerry-chine Gun, Spring Boots, boss lava bounce), explosions lose their knockback, and the hurt tilt sent with no
 * health lost is dropped. Only on the sim's own server ({@link SimAbilities#simServer}).
 */
public final class SimLaunch {

    /** True only while {@link #push} sends, on the server thread. */
    private static boolean launching;
    private static int dropped;

    private SimLaunch() {
    }

    /** Knockback packets kept from the sim player since launch - read by the testkit. */
    public static int dropped() {
        return dropped;
    }

    /** Sets his motion on the server and sends it, as Hypixel's server does (the only motion the sim gives him). */
    public static void push(ServerPlayer sp, Vec3 v) {
        sp.setDeltaMovement(v);
        launching = true;
        try {
            sp.connection.send(new ClientboundSetEntityMotionPacket(sp.getId(), v));
        } finally {
            launching = false;
        }
    }

    /** What goes out instead of {@code packet}: itself, a copy without knockback, or null. Cheap type checks come first. */
    public static Packet<?> filter(ServerPlayer sp, Packet<?> packet) {
        boolean motion = packet instanceof ClientboundSetEntityMotionPacket;
        boolean tilt = packet instanceof ClientboundHurtAnimationPacket;
        boolean boom = packet instanceof ClientboundExplodePacket;
        if (!(motion || tilt || boom) || launching || sp == null || !SimState.isActive() || !simServer(sp)) {
            return packet;
        }
        if (motion && ((ClientboundSetEntityMotionPacket) packet).id() != sp.getId()
                || tilt && ((ClientboundHurtAnimationPacket) packet).id() != sp.getId()) {
            return packet;
        }
        if (boom) {
            ClientboundExplodePacket e = (ClientboundExplodePacket) packet;
            if (e.playerKnockback().isEmpty()) {
                return packet;
            }
            dropped++;
            return com.killer560.hub.compat.McPackets.withoutKnockback(e);
        }
        dropped++;
        return null;
    }

    private static boolean simServer(ServerPlayer sp) {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.getSingleplayerServer() == sp.level().getServer() && SimState.canAct(client);
    }
}
