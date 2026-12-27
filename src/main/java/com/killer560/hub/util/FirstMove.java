package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * GrimAC refuses a step up in the first position packet after any teleport, however many ticks later that goes out (at rest
 * none does), and sets him back for it again and again. Until one has gone ({@link RightClick#firstMoveOwed}), a walk's keys
 * that would step up give way to the nearest ones that move him without a step.
 */
public final class FirstMove {

    private static final int[] WAYS = {0, 1, -1};
    /** Less than this (blocks, squared) in a tick is not sent as a move. */
    private static final double MOVED_SQ = 1.0E-4;

    private FirstMove() {
    }

    /**
     * The {ahead, left} (1, -1 or 0 each) to press instead of these, or null to keep them: they step onto nothing, or no
     * other keys move him. Replacement keys never jump.
     */
    public static int[] instead(LocalPlayer player, int ahead, int left, boolean jump, boolean sneak) {
        if (clear(player, ahead, left, jump, sneak) != null) {
            return null;
        }
        Vec3 toward = push(player, ahead, left);
        double best = -Double.MAX_VALUE;
        int[] keys = null;
        for (int a : WAYS) {
            for (int l : WAYS) {
                Vec3 move = a == 0 && l == 0 ? null : clear(player, a, l, false, sneak);
                if (move != null && move.horizontalDistanceSqr() > MOVED_SQ && move.dot(toward) > best + 1.0E-9) {
                    best = move.dot(toward);
                    keys = new int[] {a, l};
                }
            }
        }
        return keys != null ? keys : new int[] {0, 0};
    }

    /** Where these keys move him this tick; null when he would step up onto something. */
    private static Vec3 clear(LocalPlayer player, int ahead, int left, boolean jump, boolean sneak) {
        Vec3 speed = player.getDeltaMovement();
        double rise = jump && player.onGround() ? player.getAttributeValue(Attributes.JUMP_STRENGTH) : 0.0;
        Vec3 move = push(player, ahead, left).scale(sneak ? player.getAttributeValue(Attributes.SNEAKING_SPEED) : 1.0)
                .add(speed.x, rise, speed.z);
        AABB box = player.getBoundingBox();
        Vec3 flat = Entity.collideBoundingBox(player, move, box, player.level(), List.of());
        if (flat.equals(move)) {
            return flat;
        }
        Vec3 raised = Entity.collideBoundingBox(player, move, box.move(0.0, player.maxUpStep() - rise, 0.0),
                player.level(), List.of());
        return raised.horizontalDistanceSqr() > flat.horizontalDistanceSqr() + 1.0E-9 ? null : flat;
    }

    /** What these keys add to his speed this tick, along the floor. */
    public static Vec3 push(LocalPlayer player, int ahead, int left) {
        double walk = player.getAttributeValue(Attributes.MOVEMENT_SPEED) / (player.isSprinting() ? 1.3 : 1.0);
        double yaw = Math.toRadians(player.getYRot());
        double push = (player.onGround() ? walk * (ahead > 0 ? 1.3 : 1.0) : ahead > 0 ? 0.026 : 0.02)
                * (ahead == 0 || left == 0 ? 0.98 : Math.sqrt(0.5));
        return new Vec3(push * (left * Math.cos(yaw) - ahead * Math.sin(yaw)), 0.0,
                push * (ahead * Math.cos(yaw) + left * Math.sin(yaw)));
    }
}
