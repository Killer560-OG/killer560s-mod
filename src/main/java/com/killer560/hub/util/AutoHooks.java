package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * What core's automation plumbing (ActionGate, RightClick, HandDigAim, StillHold) asks of optional features. A feature
 * sets its field when it registers; each default is the answer of a jar without that feature.
 */
public final class AutoHooks {

    private AutoHooks() {
    }

    /** Blink Charge's state as the click and dig plumbing needs it. */
    public interface Blink {
        /** A shot is paused at a wall: no world action may make this a real tick. */
        default boolean shotPaused() {
            return false;
        }

        /** This tick's use carries its own look (No Blink), so the server traces along that look. */
        default boolean useCarriesLook() {
            return false;
        }

        /** A banked move's look has not reached the server yet. */
        default boolean lookOwed() {
            return false;
        }

        /** Held ping answers are making the server's world late, so its lateness is no lag. */
        default boolean worldHeldBack() {
            return false;
        }

        /** The look of the last move that really went on the wire, or null before one. */
        default float[] wireLook() {
            return null;
        }

        /** This tick is sent, not banked, with the look in it. */
        default void lookMustGo() {
        }
    }

    /** The etherwarp ray math (1.8 eye heights and Hypixel's block rules). */
    public interface EtherRays {
        /** Yaw and pitch from {@code eye} to {@code point}, or null. */
        float[] direction(Vec3 eye, Vec3 point);

        /** The block an etherwarp along that look lands on, or null when it lands nowhere. */
        BlockPos landing(Vec3 eye, float yaw, float pitch, double dist);

        boolean landsOn(Vec3 eye, float yaw, float pitch, double dist, BlockPos target);

        /** As {@link #landsOn}, and still so when the server reads the look a few bits off. */
        boolean holdsOn(Vec3 eye, float yaw, float pitch, double dist, BlockPos target);

        double sneakEyeHeight();
    }

    public interface UseListener {
        void used(LocalPlayer player, InteractionHand hand);
    }

    /** Terminal Aura as AP3's Term Aura node drives it, with the aura's own range and settings. */
    public interface TermAura {
        boolean clickedWithinMs(long ms);

        /** The nearest terminal stand in range, or null. */
        TermTarget nearest(Minecraft client, Player player);

        boolean turnToTerminal();

        float[] aimAt(Player player, ArmorStand stand);

        boolean clickNow(Minecraft client, Player player, ArmorStand stand);
    }

    public record TermTarget(ArmorStand stand, boolean lookHits) {
    }

    /** Null without Terminal Aura: a Term Aura node finds no terminal. */
    public static TermAura termAura;
    /** Streamer Mode's Disable Cheats: no automated action goes out at all. */
    public static BooleanSupplier cheatsDisabled = () -> false;
    /** The last input and sprint state that left the connection hold no movement. */
    public static BooleanSupplier serverStill = () -> true;
    /** Inventory Walk: a use or interact sent now would be held behind his menu packets. */
    public static BooleanSupplier usesWait = () -> false;
    public static Blink blink = new Blink() {
    };
    /** Null without an etherwarp engine: no look is re-aimed. */
    public static EtherRays etherRays;
    /** The body was turned under a walking player (a short walk re-keys its line). */
    public static Consumer<LocalPlayer> bodyTurned = player -> {
    };
    /** A use-item packet is leaving. */
    public static UseListener useSent = (player, hand) -> {
    };
}
