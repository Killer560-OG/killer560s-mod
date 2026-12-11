package com.killer560.hub.witherdragons;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Public bridge from {@code WitherDragonsPacketMixin} (client thread) into the package. Every call is guarded so
 *  a feature bug can never break vanilla packet handling; Skyblock Only is honored through each feature's
 *  gated config getters.
 *  <p>The handlers are passed as non-capturing method references with their arguments, not capturing lambdas: these
 *  run for every particle, sound, equipment and ping packet in every world. */
public final class WitherDragonsPackets {

    private static final org.slf4j.Logger LOGGER =
            com.killer560.hub.util.ModLog.get("killer560smod-witherdragons");

    private WitherDragonsPackets() {
    }

    public static void onParticles(ClientboundLevelParticlesPacket packet) {
        if (!com.killer560.hub.modules.Modules.installed("witherdragons")) {
            return;
        }
        guard("particles", WitherDragonsFeature::onParticles, packet);
    }

    public static void onEquipment(ClientboundSetEquipmentPacket packet, ClientLevel level) {
        if (!com.killer560.hub.modules.Modules.installed("witherdragons")) {
            return;
        }
        guard("equipment/spray", WitherDragonsFeature::onEquipment, packet, level);
        guard("equipment/relic", KingRelicsFeature::onEquipment, packet);
    }

    public static void onSound(ClientboundSoundPacket packet) {
        if (!com.killer560.hub.modules.Modules.installed("witherdragons")) {
            return;
        }
        guard("sound", WitherDragonsFeature::onSound, packet);
    }

    public static void onTabList(ClientboundTabListPacket packet) {
        guard("tablist/blessings", WitherDragonsPackets::blessingsTabFooter, packet);
    }

    public static void onAddEntity(ClientboundAddEntityPacket packet, ClientLevel level) {
        // Maxor's Crystals: the next set's first crystal resets the Active counter on the packet that adds it, not at the
        // end of the tick (it returns at once unless a laser line is pending). On the packet path, so it must not throw.
        if (level != null && com.killer560.hub.modules.Modules.installed("maxor")
                && com.killer560.hub.maxor.MaxorCrystalsFeature.awaitingNextSet()) {
            guard("maxorCrystal", (ClientboundAddEntityPacket p, ClientLevel l) ->
                    com.killer560.hub.maxor.MaxorCrystalsFeature.onEntityAdded(l.getEntity(p.getId())), packet, level);
        }
        // Asking first spares every entity packet in every world an entity lookup.
        if (level == null || !com.killer560.hub.modules.Modules.installed("witherdragons") || !WitherDragonsFeature.trackingActive()) return;
        guard("addEntity", WitherDragonsPackets::addEntity, packet, level);
    }

    public static void onEntityData(ClientboundSetEntityDataPacket packet, ClientLevel level) {
        if (level == null || !com.killer560.hub.modules.Modules.installed("witherdragons") || !WitherDragonsFeature.trackingActive()) return;
        guard("entityData", WitherDragonsPackets::entityData, packet, level);
    }

    public static void onPing(int id) {
        try {
            ServerTickClock.onPing(id);
        } catch (RuntimeException e) {
            LOGGER.error("[WitherDragons] {} handler threw", "ping", e);
        }
    }

    private static void blessingsTabFooter(ClientboundTabListPacket packet) {
        if (com.killer560.hub.modules.Modules.installed("blessings")) {
            com.killer560.hub.blessings.BlessingTracker.onTabFooter(packet.footer());
        }
    }

    private static void addEntity(ClientboundAddEntityPacket packet, ClientLevel level) {
        WitherDragonsFeature.onAddEntity(level.getEntity(packet.getId()));
    }

    private static void entityData(ClientboundSetEntityDataPacket packet, ClientLevel level) {
        WitherDragonsFeature.onEntityData(level.getEntity(packet.id()));
    }

    private static <T> void guard(String what, Consumer<T> action, T arg) {
        try {
            action.accept(arg);
        } catch (RuntimeException e) {
            LOGGER.error("[WitherDragons] {} handler threw", what, e);
        }
    }

    private static <A, B> void guard(String what, BiConsumer<A, B> action, A a, B b) {
        try {
            action.accept(a, b);
        } catch (RuntimeException e) {
            LOGGER.error("[WitherDragons] {} handler threw", what, e);
        }
    }
}
