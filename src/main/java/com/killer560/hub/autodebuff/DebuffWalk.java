package com.killer560.hub.autodebuff;

import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.ModScreens;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/**
 * Runs him to a spot with {@link ShortWalk}'s keys: in one straight line where nothing is in the way, else by its search. His own
 * movement key, Escape or a screen of the game's ends the run; it goes on from wherever he is {@link #PAUSE} ticks after the last of them.
 */
final class DebuffWalk {

    private static final String WHO = "Auto Debuff";
    private static final int PAUSE = 10, LONGEST_PAUSE = 160;
    /** This near he is there; a run that has started still goes on to the spot itself. */
    private static final double THERE = 1.5;
    /** The search looks at most 64 blocks away: from further off it leads to the middle of the arena first. */
    private static final double SEARCH_REACH = 60.0;
    private static final Vec3 MIDDLE = new Vec3(56.5, 5, 78.5);

    private static int ticks;
    private static int waitUntil;
    /** Until the next search after one that found no way. */
    private static int pause = PAUSE;
    /** Where the run under way ends (the {@link #MIDDLE}: on the way to a goal further off), and whether the straight line there has failed. */
    private static Vec3 to = MIDDLE;
    private static boolean search;

    private DebuffWalk() {
    }

    static void register() {
        MacroStop.register(WHO + " Walk", MacroStop.Kind.MOVEMENT, () -> ShortWalk.isActive(WHO), why -> {
            stop(why);
            waitUntil = ticks + PAUSE;
        });
    }

    /** Every tick, before its looks: whether he has to go to {@code goal} (null: nowhere to go) and may be moved now. */
    static boolean needed(Minecraft client, LocalPlayer player, Vec3 goal) {
        ticks++;
        if (AutoDebuffFeature.walking(client)) {
            waitUntil = ticks + PAUSE;
        }
        boolean mine = ShortWalk.isActive(WHO);
        boolean needed = goal != null && ticks >= waitUntil && !ModScreens.blocksAutomation(client) && !MacroStop.automationHeld()
                && (mine || !ShortWalk.isActive() && away(player, goal) > THERE);
        if (!needed) {
            stop(goal == null ? "nothing to go to" : "held off");
        }
        return needed;
    }

    /** After them, so the keys fit the way his body looks by now; {@code turn} gets the yaw of the way. */
    static void tick(Minecraft client, LocalPlayer player, Vec3 goal, Consumer<Float> turn) {
        if (ShortWalk.isActive(WHO) && Math.hypot(goal.x - to.x, goal.z - to.z) > THERE && (to != MIDDLE || ticks % 4 == 0)) {
            if (ShortWalk.goOnTo(client.level, player, goal.x, goal.z)) {
                to = goal;
            } else if (player.onGround() && (to != MIDDLE || away(player, goal) <= SEARCH_REACH)) {
                stop("the dragon to be at is " + (int) away(player, goal) + " blocks away now");
            }
        }
        if (!ShortWalk.isActive(WHO)) {
            ShortWalk.Plan plan = player.onGround() ? plan(client.level, player, goal) : null;
            if (plan == null) {
                if (player.onGround()) {
                    waitUntil = ticks + pause;
                    pause = Math.min(2 * pause, LONGEST_PAUSE);
                }
                return;
            }
            pause = PAUSE;
            ShortWalk.start(plan, WHO, true, true);
            ShortWalk.jumpEarly();
        }
        ShortWalk.Status status = ShortWalk.tick(client.level, player, turn);
        if (status != ShortWalk.Status.WALKING) {
            search = status == ShortWalk.Status.STUCK;
            stop(status.name());
        }
    }

    private static ShortWalk.Plan plan(Level level, LocalPlayer player, Vec3 goal) {
        ShortWalk.Plan plan = search ? null : ShortWalk.straight(level, player, goal.x, goal.z);
        search = false;
        to = plan != null || away(player, goal) <= SEARCH_REACH ? goal : MIDDLE;
        return plan != null ? plan : ShortWalk.plan(level, player, BlockPos.containing(to), null, away(player, to) > 20);
    }

    static boolean running() { return ShortWalk.isActive(WHO); }

    static double away(LocalPlayer player, Vec3 goal) {
        return Math.hypot(goal.x - player.getX(), goal.z - player.getZ());
    }

    static void stop(String why) {
        if (ShortWalk.isActive(WHO)) {
            ShortWalk.stop(why);
        }
    }
}
