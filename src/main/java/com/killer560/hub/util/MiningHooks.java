package com.killer560.hub.util;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.entity.Entity;

/** Where core and other features ask the Mining module without naming it; the module sets them, a jar without it keeps the no-ops. */
public final class MiningHooks {

    /** Powder Chest Triggerbot sees a dig or a block use that Auto Routes sent. */
    public static volatile Consumer<BlockPos> treasureDig = p -> { };
    public static volatile Consumer<BlockPos> treasureUse = p -> { };
    /** Commission Mobs' Glow style: the outline color (null = none) and whether the entity glows. */
    public static volatile Function<Entity, Integer> glowColor = e -> null;
    public static volatile Predicate<Entity> shouldGlow = e -> false;
    /** The Wishing Compass Solver reads the same particle packets (packet, now in ms). */
    public static volatile ParticleReader compassParticle = (packet, now) -> { };
    /** Powder Break Sounds: the sound to play instead, or the one given. */
    public static volatile Function<net.minecraft.client.resources.sounds.SoundInstance, net.minecraft.client.resources.sounds.SoundInstance> powderSound = s -> s;
    /** Chat Tidy's Hide Treasure Uncovered switch. */
    public static volatile BooleanSupplier hideTreasureUncovered = () -> false;
    /** The Crystal Hollows Map's sharing needs a lobby room on the relay. */
    public static volatile BooleanSupplier wantsLobbyRoom = () -> false;
    /** One action-bar line (the Metal Detector). */
    public static volatile Consumer<String> actionBar = s -> { };
    /** Drill Fuel Bar: whether it takes the drill fuel segment out of the action bar, and the line without it. */
    public static volatile BooleanSupplier hideDrillFuel = () -> false;
    public static volatile java.util.function.UnaryOperator<String> stripDrillFuel = s -> s;

    @FunctionalInterface
    public interface ParticleReader {
        void read(ClientboundLevelParticlesPacket packet, long now);
    }

    private MiningHooks() {
    }
}
