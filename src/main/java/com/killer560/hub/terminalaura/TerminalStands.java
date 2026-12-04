package com.killer560.hub.terminalaura;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Finding P3's "Inactive Terminal" marker entities, shared by {@link TerminalAuraFeature} (anything in
 *  range) and {@code TerminalTriggerbotFeature} (only what the crosshair is actually on).
 *  <p>
 *  These armor stands are what a real right-click interacts with, but they don't reliably show up in
 *  {@code Minecraft#hitResult} - a marker stand has no pickable hitbox - so the triggerbot ray-traces
 *  against their bounding boxes here rather than reading the client's own crosshair target. */
public final class TerminalStands {

    /** Hypixel's nametag for a terminal that hasn't been opened yet. */
    public static final String INACTIVE_TERMINAL = "Inactive Terminal";
    /** How much the stands' boxes are grown before testing own interact inflation. */
    public static final double INFLATE = 0.1;

    private TerminalStands() {
    }

    public static boolean isInactiveTerminal(ArmorStand stand) {
        if (stand == null || stand.isRemoved() || !stand.isAlive() || stand.getDisplayName() == null) return false;
        return stand.getDisplayName().getString().contains(INACTIVE_TERMINAL);
    }

    public static List<ArmorStand> near(ClientLevel level, Player player, double range) {
        return level.getEntitiesOfClass(ArmorStand.class, player.getBoundingBox().inflate(range),
                TerminalStands::isInactiveTerminal);
    }

    /** Hypixel's nametag for a terminal that is done. */
    private static final String ACTIVE_TERMINAL = "Terminal Active";

    /** True when the terminal nearest {@code at} (within {@code range}) is a solved one; false when none is loaded there. */
    public static boolean nearestIsSolved(ClientLevel level, Vec3 at, double range) {
        double best = range * range;
        boolean solved = false;
        for (ArmorStand stand : level.getEntitiesOfClass(ArmorStand.class, AABB.ofSize(at, range * 2, range * 2, range * 2))) {
            double d = stand.distanceToSqr(at);
            if (d >= best || stand.isRemoved() || stand.getDisplayName() == null) continue;
            boolean done = stand.getDisplayName().getString().contains(ACTIVE_TERMINAL);
            if (done || isInactiveTerminal(stand)) {
                best = d;
                solved = done;
            }
        }
        return solved;
    }

    /** "#id at x,y,z" for log lines (pure read). */
    public static String describe(ArmorStand stand) {
        if (stand == null) return "none";
        return String.format(java.util.Locale.ROOT, "#%d at %.2f,%.2f,%.2f", stand.getId(), stand.getX(), stand.getY(),
                stand.getZ());
    }

    /** The center of a stand's box - what both features aim their interact at. */
    public static Vec3 center(ArmorStand stand) { return stand.position().add(0, stand.getBbHeight() / 2.0, 0); }

    /**
     * The nearest inactive terminal the player is actually looking at.
     *
     * @return the stand and the exact point on it the look vector meets, or null if none is in the way
     */
    public static Hit raycast(ClientLevel level, Player player, double range, float partialTick) {
        Vec3 eyes = player.getEyePosition(partialTick);
        Vec3 end = eyes.add(player.getViewVector(partialTick).scale(range));
        Hit best = null;
        for (ArmorStand stand : near(level, player, range)) {
            AABB box = stand.getBoundingBox().inflate(INFLATE);
            Vec3 hit = box.clip(eyes, end).orElse(null);
            if (hit == null) continue;
            double distance = eyes.distanceToSqr(hit);
            if (best == null || distance < best.distanceSqr()) {
                best = new Hit(stand, hit, distance);
            }
        }
        return best;
    }

    public record Hit(ArmorStand stand, Vec3 point, double distanceSqr) {
    }
}
