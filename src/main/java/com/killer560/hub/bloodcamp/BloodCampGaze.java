package com.killer560.hub.bloodcamp;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Where Blood Camp Aura's eyes are while there is nothing to click (killer560, 2026-11-29: "During the part before the
 * kill timer it doesnt need to exactly follow them", "if it is waiting on mobs to spawn after the kill it should
 * preimptivley go back to the middle ... that is what a human does knowing they will come out there", "if it doesnt have
 * a mob to kill it should still look around a hair and follow where watcher is doing sometimes or just sit still").
 * <p>
 * It only chooses what {@link BloodCampAim} is given: a key, a point, and whether it is followed loosely. With a mob to
 * click soon it hands the Aura's own target through untouched, so a kill is never held back by a glance.
 * <ul>
 *   <li><b>A target that cannot be clicked yet</b> is followed loosely, with a glance at the Watcher now and then, never
 *   within {@link #GLANCE_CLEAR_TICKS} of the click.</li>
 *   <li><b>No target</b>: after the last kill a short pause, then the look goes to the middle of where the mobs land;
 *   after that one of four things at random, each for a random time: still, the middle, the Watcher, a small look
 *   around. Never the same moving action twice in a row, no fixed order, nothing periodic.</li>
 * </ul>
 * All state is cleared by {@link #reset()} (world change, feature off, out of the room).
 */
final class BloodCampGaze {

    static final int STILL = 0;
    static final int MIDDLE = 1;
    static final int WATCHER = 2;
    static final int AROUND = 3;
    /** A glance never starts with the click this close, so the look is back on the mob well before the turn in. */
    static final int GLANCE_CLEAR_TICKS = 45;

    /** An idle action's key: a mob picked after one is a turn from rest (BloodCampAim's full reaction time). */
    record Idle(int kind, int n) {
    }

    static Object key;
    static Vec3 point;
    static boolean loose;

    private static int action = -1;
    private static long actionUntil;
    private static int serial;
    private static Object actionKey;
    private static Vec3 aroundPoint;
    private static boolean hadTarget;
    private static boolean afterKill;
    private static long glanceUntil;
    private static long nextGlanceAt = Long.MIN_VALUE;
    private static Object glanceKey;
    /** Testkit: how often each idle action started, the ticks each lasted in total, and glances started. */
    private static final int[] STARTS = new int[4];
    private static final long[] TICKS = new long[4];
    private static int glances;

    private BloodCampGaze() {
    }

    static int starts(int kind) {
        return STARTS[kind];
    }

    static long ticksIn(int kind) {
        return TICKS[kind];
    }

    static int glances() {
        return glances;
    }

    static int currentAction() {
        return action;
    }

    static void resetStats() {
        java.util.Arrays.fill(STARTS, 0);
        java.util.Arrays.fill(TICKS, 0L);
        glances = 0;
    }

    static void reset() {
        key = null;
        point = null;
        loose = false;
        action = -1;
        actionKey = null;
        aroundPoint = null;
        hadTarget = false;
        afterKill = false;
        glanceUntil = 0;
        nextGlanceAt = Long.MIN_VALUE;
        glanceKey = null;
    }

    /**
     * Every tick the Aura may turn. {@code ticksToClick}: ticks until the Aura's target may be clicked (0 or less = now),
     * {@code lead}: how long before that the look must be the target's alone. {@code idle}: whether the eyes may move
     * with no target. {@code watcher} / {@code middle}: where he is and where the mobs land (null = unknown).
     */
    static void pick(LocalPlayer player, long now, Object auraKey, Vec3 auraPoint, double ticksToClick, double lead,
                     boolean idle, Vec3 watcher, Vec3 middle) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (auraKey != null) {
            if (!hadTarget) {
                hadTarget = true;
                action = -1;
                actionKey = null;
                nextGlanceAt = now + 30 + r.nextInt(90);
                glanceUntil = 0;
            }
            key = auraKey;
            point = auraPoint;
            loose = ticksToClick > lead;
            if (!loose) {
                glanceUntil = 0;
                return;
            }
            if (watcher != null && now < glanceUntil && ticksToClick > lead + 8) {
                key = glanceKey;
                point = watcher;
            } else if (watcher != null && now >= nextGlanceAt && ticksToClick > lead + GLANCE_CLEAR_TICKS) {
                glanceUntil = now + 10 + r.nextInt(16);
                nextGlanceAt = glanceUntil + 60 + r.nextInt(120);
                glanceKey = "glance" + ++serial;
                glances++;
                key = glanceKey;
                point = watcher;
            }
            return;
        }
        if (hadTarget) {
            hadTarget = false;
            afterKill = true;
            action = STILL; // the moment after a kill: nothing moves
            actionUntil = now + 4 + r.nextInt(7);
            actionKey = null;
        }
        if (!idle) {
            key = null;
            point = null;
            loose = false;
            action = -1;
            return;
        }
        if (action < 0 || now >= actionUntil) {
            int last = action;
            int next;
            if (afterKill && middle != null) {
                afterKill = false;
                next = MIDDLE; // back to where the next ones come out
            } else {
                afterKill = false;
                int roll = r.nextInt(100);
                next = roll < 35 ? STILL : roll < 60 ? MIDDLE : roll < 80 ? WATCHER : AROUND;
                if (next == last && next != STILL) {
                    next = STILL;
                }
                if (next == MIDDLE && middle == null || next == WATCHER && watcher == null) {
                    next = AROUND;
                }
            }
            action = next;
            STARTS[next]++;
            actionUntil = now + (next == STILL ? 30 + r.nextInt(111) : next == AROUND ? 15 + r.nextInt(31) : 40 + r.nextInt(101));
            actionKey = next == STILL ? null : new Idle(next, ++serial);
            if (next == AROUND) {
                float yaw = player.getYRot() + (r.nextBoolean() ? 1 : -1) * (4f + 10f * r.nextFloat());
                float pitch = Mth.clamp(player.getXRot() + (r.nextBoolean() ? 1 : -1) * (1f + 4f * r.nextFloat()), -40f, 40f);
                aroundPoint = player.getEyePosition().add(Vec3.directionFromRotation(pitch, yaw).scale(12.0));
            }
        }
        TICKS[action]++;
        key = actionKey;
        point = action == MIDDLE ? middle : action == WATCHER ? watcher : action == AROUND ? aroundPoint : null;
        loose = action == MIDDLE || action == WATCHER;
        if (point == null) {
            key = null;
        }
    }
}
