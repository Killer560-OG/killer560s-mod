package com.killer560.hub.autodebuff;

import com.killer560.hub.privacy.LookDither;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * What Human Mode adds to {@link AutoDebuffFeature}: drawn anew for every dragon, where he stands, when he sets off, jumps, lets the
 * last shot go and reacts to the dragon, and after every key or click how long his fingers take to the next one. With it off each
 * is the fast value.
 */
final class DebuffHand {

    private static boolean human;
    private static Vec3 stand = Vec3.ZERO;
    private static Vec3 aimOff = Vec3.ZERO;
    private static int setsOffAt;
    private static int jumpLead;
    private static int lastRelease;
    private static int prefireFrom;
    private static int reaction;
    private static int freeAt;

    private DebuffHand() {
    }

    static void nextDragon(LocalPlayer player, BlockPos spot, boolean asHuman, int tick) {
        human = asHuman;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        setsOffAt = tick + drawn(0, 3, 8);
        // Mostly 2 to 4 ticks, now and then twice that.
        reaction = human ? Math.clamp(Math.round(3 * Math.exp(0.4 * r.nextGaussian())), 1, 8) : 0;
        // He is up when his hand is ready, not when the dragon shows: from the ground it may be out of the wand's reach by then.
        jumpLead = Math.max(1, drawn(AutoDebuffFeature.JUMP_LEAD, 5, 8) - reaction);
        lastRelease = drawn(AutoDebuffFeature.LAST_RELEASE, 5, 8);
        prefireFrom = drawn(AutoDebuffFeature.PREFIRE_FROM, 40, 48);
        freeAt = tick;
        aimOff = Vec3.ZERO;
        stand = Vec3.atBottomCenterOf(spot);
        if (!human) {
            return;
        }
        aimOff = new Vec3(r.nextDouble(-1, 1), r.nextDouble(-0.5, 0.8), r.nextDouble(-1, 1));
        for (int i = 0; i < 4; i++) {
            double way = r.nextDouble(2 * Math.PI);
            double far = r.nextDouble(0.3, 0.9);
            Vec3 at = stand.add(Math.cos(way) * far, 0, Math.sin(way) * far);
            if (open(player, at)) {
                stand = at;
                return;
            }
        }
    }

    /** Dry ground at the spot's height, under his middle and not just an edge of him, with room for him. */
    private static boolean open(LocalPlayer player, Vec3 at) {
        AABB body = player.getBoundingBox().move(at.subtract(player.position()));
        AABB ground = body.deflate(0.25, 0, 0.25).move(0, -0.2, 0);
        return player.level().noCollision(player, body) && !player.level().noCollision(player, ground)
                && !player.level().containsAnyLiquid(ground);
    }

    static void stop() { human = false; }

    /** The middle of {@code min} to {@code max} more often than its ends. */
    private static int drawn(int fast, int min, int max) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return human ? min + (int) ((r.nextDouble() + r.nextDouble()) / 2 * (max - min + 1)) : fast;
    }

    /** Degrees his hand is off when it comes back to a look, in whole mouse counts. */
    static float slip() { return (float) (LookDither.count() * ThreadLocalRandom.current().nextInt(-9, 10)); }

    static boolean human() { return human; }

    static Vec3 stand() { return stand; }

    /** The point he looks at for one at {@code middle}. */
    static Vec3 aim(Vec3 middle) { return middle.add(aimOff); }

    static boolean setsOff(int tick) { return tick >= setsOffAt; }

    /** What setting off and turning round costs him, so he leaves that much earlier. */
    static int early() { return human ? 12 : 0; }

    static int jumpLead() { return jumpLead; }
    static int lastRelease() { return lastRelease; }
    static int prefireFrom() { return prefireFrom; }
    static int reaction() { return reaction; }

    /** How far off the dragon, in degrees, he still clicks: a hand waits until it is about there. */
    static double slack() { return human ? 20 : AutoDebuffFeature.LOOK_SLACK; }

    /** Ticks a tapped key stays down. */
    static int tap() { return drawn(1, 2, 3); }

    /** Ticks to allow for between a release and the next draw. */
    static int gap() { return human ? 4 : 1; }

    static boolean free(int tick) { return tick >= freeAt; }

    /** A hotbar key went down; whether the click may go in the same tick. */
    static boolean swapped(int tick) {
        freeAt = tick + drawn(0, 1, 2);
        return !human;
    }

    static void clicked(int tick) { freeAt = tick + drawn(0, 2, 4); }

    /** {@code ticks} between two hits, or up to {@code more} longer. */
    static int pace(int ticks, int more) { return ticks + drawn(0, 0, more); }
}
