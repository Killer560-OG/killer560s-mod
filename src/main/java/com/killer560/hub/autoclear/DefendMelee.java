package com.killer560.hub.autoclear;

import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.mobesp.GhostMobs;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.TurnFirst;
import com.killer560.hub.util.ViewFreeze;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * Melee for the moments the automation cannot use its weapon, cheat build only (ac-defend-1129, killer560 2026-11-29):
 * <ul>
 *   <li><b>A Shadow Assassin's leap</b> while Auto Clear runs: "if it ever has a shadow assassin leaping to it such that it
 *   cant right click have it try to mele the mob as well." The leap's border refuses every right click on a block
 *   ({@code util/ShadowAssassinLeap}), so the Hyperion's casts went nowhere: his 11-29 run held 35-46 ticks of refused
 *   casts per assassin (Flags 5:01 and 5:13 PM, Hallway 5:08 PM). Auto Clear's own step waits while the leap's border
 *   refuses his block and an assassin is in melee reach; this hits that assassin until it dies or the border lifts.</li>
 *   <li><b>A mob hitting him while an auto puzzle waits</b> under Dungeon Autopilot or Auto Clear: "if it is waiting in a
 *   puzzle room like tictactoe and something is attacking it then it should be able to kill mobs attacking it so long as
 *   it doesnt slow down the puzzle". Only in a tick the puzzle has not claimed (this ticks on START after the auto
 *   puzzles, so their claim on {@link ActionGate} comes first), with no turn of theirs out, nothing moving him, and no
 *   move of theirs known yet (Tic Tac Toe's next square, the Quiz's answer). The body turns and the hit goes in that one
 *   tick (GrimAC judges an attack by the look of the tick's own movement packet), and the body goes back at the top of
 *   the next tick, before the puzzles tick, so their look and their next click are what they would have been.</li>
 *   <li><b>A mob that followed him into Hide When Low's wait</b>: the nearest one in reach, hurt or not, only in a tick
 *   the wait leaves free ({@link com.killer560.hub.autosecret.HideWhenLow#quietForMelee}), so no Wither Impact or Healing
 *   Circle goes a tick later for it.</li>
 * </ul>
 * No setting: it only fixes what the existing autos do while they cannot act. Never with his own click, use or hotbar key
 * queued in the tick (Hitboxes, PacketOrderJ / PacketOrderE), one hit per {@code AttackCooldown.intervalTicks}.
 */
public final class DefendMelee {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoclear");
    /** Eye to box, the entity reach GrimAC allows (CheatUtilsConfig's measured limit). */
    private static final double REACH = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
    /** Ticks after his last hurt in which the mob that hurt him (or one in reach) still counts as attacking him. */
    static final int HURT_WINDOW_TICKS = 40;
    private static final String SA = "Shadow Assassin";

    private static long tick;
    private static long lastAttackTick = Long.MIN_VALUE / 2;
    private static long lastHurtTick = Long.MIN_VALUE / 2;
    private static int prevHurtTime;
    /** The body was turned for a hit: its rotation before, and whether this took the camera hold itself. */
    private static boolean turned;
    private static boolean ownsHold;
    private static float prevYaw;
    private static float prevPitch;
    private static boolean lastWasLeap;
    private static String lastSaid;

    /** Testkit: hits sent on a Shadow Assassin during a leap, on a mob during a puzzle wait and during a hide wait. */
    private static int leapHits;
    private static int puzzleHits;
    private static int hideHits;
    private static final java.util.ArrayDeque<long[]> HITS = new java.util.ArrayDeque<>();
    /** Testkit: stands in for Dungeon Autopilot running (a 93-solve case runs the puzzle auto alone). */
    private static boolean standIn;

    private DefendMelee() {
    }

    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        // After AutoPuzzlesFeature's START tick (registered after it): a puzzle that acts this tick has the gate first.
        ClientTickEvents.START_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.start("DefendMelee.tick",
                DefendMelee::tick));
    }

    /**
     * From the top of Auto Clear's START tick, which runs before the auto puzzles': the body turned for last tick's hit
     * goes back now (to the view he holds when this took the hold, else to the rotation the owner of the hold left it
     * at), unless the leap fight goes on (no flick back and forth between hits on the assassin).
     */
    static void handBack(Minecraft client) {
        LocalPlayer p = client.player;
        if (!turned || p == null || lastWasLeap && leapTarget(client) != null) return;
        turned = false;
        float toYaw = prevYaw;
        float toPitch = prevPitch;
        if (ownsHold && !Float.isNaN(ViewFreeze.viewYaw())) {
            toYaw = ViewFreeze.viewYaw();
            toPitch = ViewFreeze.viewPitch();
        }
        float yaw = p.getYRot() + Mth.wrapDegrees(toYaw - p.getYRot());
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(Mth.clamp(toPitch, -90f, 90f));
        if (ownsHold) ViewFreeze.release();
    }

    /**
     * The Shadow Assassin to hit while Auto Clear runs: the client's world border refuses his own block (a leap, see
     * util/ShadowAssassinLeap) and one stands within melee reach. Null otherwise.
     */
    static Entity leapTarget(Minecraft client) {
        LocalPlayer p = client.player;
        if (p == null || client.level == null || !AutoClearFeature.isBusy()
                || !com.killer560.hub.util.ShadowAssassinLeap.refuses(client, BlockPos.containing(p.position()))) {
            return null;
        }
        Entity best = null;
        double bestD = REACH * REACH;
        for (Player e : client.level.players()) {
            if (e != p && e.isAlive() && !GhostMobs.dead(e) && SA.equals(e.getName().getString())) {
                double d = boxDistSq(p, e.getBoundingBox());
                if (d <= bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        return best;
    }

    private static void tick(Minecraft client) {
        tick++;
        LocalPlayer p = client.player;
        if (p == null || client.level == null || client.gameMode == null) {
            turned = false;
            return;
        }
        if (p.hurtTime > prevHurtTime) lastHurtTick = tick;
        prevHurtTime = p.hurtTime;
        Entity target = leapTarget(client);
        boolean leap = target != null;
        if (!leap) target = puzzleAttacker(client, p);
        boolean hide = target == null && com.killer560.hub.autosecret.HideWhenLow.quietForMelee(client) && !moving(client, p);
        if (hide) target = nearestMob(client, p);
        if (target == null) return;
        String why = waits(client, p);
        if (why == null && tick - lastAttackTick < com.killer560.hub.util.AttackCooldown.intervalTicks(client)) return;
        if (why == null && !ActionGate.tryAct(ActionGate.Actor.DEFEND)) why = "the action gate";
        if (why != null) {
            say(leap, target, "waits: " + why);
            return;
        }
        // Turn and hit in one tick: the tick's movement packet reports the look the hit is judged by.
        Vec3 eye = p.getEyePosition();
        AABB box = target.getBoundingBox();
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, box.getCenter());
        if (!turned) {
            prevYaw = p.getYRot();
            prevPitch = p.getXRot();
            ownsHold = !ViewFreeze.isHeld();
        }
        ViewFreeze.hold(p.getYRot(), p.getXRot());
        float yaw = p.getYRot() + Mth.wrapDegrees(r.yaw() - p.getYRot());
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(Mth.clamp(r.pitch(), -90f, 90f));
        turned = true;
        lastWasLeap = leap;
        client.gameMode.attack(p, target);
        com.killer560.hub.compat.McCompat.swingAttack(p);
        lastAttackTick = tick;
        if (leap) leapHits++;
        else if (hide) hideHits++;
        else puzzleHits++;
        HITS.addLast(new long[]{com.killer560.hub.util.SessionRecorderSink.tick(), target.getId(), leap ? 1 : hide ? 2 : 0});
        while (HITS.size() > 64) HITS.removeFirst();
        lastSaid = null;
        LOGGER.info(String.format(Locale.US, "[AutoClear] melee %s %s (id %d) at %.2f blocks - %s (tick %d)", leap ? "the"
                        : hide ? "a mob in reach:" : "a mob hitting him:", target.getName().getString(), target.getId(),
                Math.sqrt(boxDistSq(p, box)), leap ? "its leap refuses every right click" : (hide ? "Hide When Low"
                        : Activities.label("autopuzzles")) + " is waiting", com.killer560.hub.util.SessionRecorderSink.tick()));
    }

    /** Why the hit waits this tick (null: it may go). */
    private static String waits(Minecraft client, LocalPlayer p) {
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) return "a screen is open";
        TurnFirst.clearWatch(p);
        if (TurnFirst.anyTurnOut() || TurnFirst.bodyOwned()) return "another turn is out";
        if (ActionGate.hisAttackOrSwapQueued(client) || ActionGate.hisUseGoesThisTick(client)) return "his own click goes this tick";
        if (p.isUsingItem()) return "an item is in use";
        return null;
    }

    /**
     * The mob to hit while an auto puzzle waits under Dungeon Autopilot or Auto Clear, or null: the one that hurt him in
     * the last {@link #HURT_WINDOW_TICKS} ticks if it stands in reach, else the nearest hostile mob in reach - only
     * while the puzzle is quiet (nothing moving him, no move of its own known).
     */
    private static Entity puzzleAttacker(Minecraft client, LocalPlayer p) {
        if (tick - lastHurtTick > HURT_WINDOW_TICKS || !Activities.isRunning("autopuzzles")
                || !(standIn || AutoClearFeature.isBusy() || Activities.isRunning("autosecret"))
                || Activities.isRunning("mapwarps") || Activities.isRunning("autoroutes")
                || moving(client, p) || puzzleMoveKnown()) {
            return null;
        }
        var src = p.getLastDamageSource();
        if (src != null && src.getEntity() instanceof LivingEntity by && mob(p, by)
                && boxDistSq(p, by.getBoundingBox()) <= REACH * REACH) {
            return by;
        }
        return nearestMob(client, p);
    }

    /** The nearest dungeon mob within melee reach, or null. */
    private static Entity nearestMob(Minecraft client, LocalPlayer p) {
        Entity best = null;
        double bestD = REACH * REACH;
        for (Entity e : client.level.getEntities(p, p.getBoundingBox().inflate(REACH + 1.0))) {
            if (e instanceof LivingEntity le && mob(p, le)) {
                double d = boxDistSq(p, e.getBoundingBox());
                if (d <= bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        return best;
    }

    /** A dungeon mob: a hostile mob, or a player-model miniboss (never a teammate, an NPC, a stand or Ice Path's silverfish: a hit shoves it). */
    private static boolean mob(LocalPlayer p, LivingEntity e) {
        if (e == p || !e.isAlive() || e instanceof ArmorStand || GhostMobs.dead(e)
                || e == com.killer560.hub.puzzlesolvers.IcePathSolverFeature.getSilverfish()) return false;
        return e instanceof Player pl ? com.killer560.hub.mobesp.MobEspFeature.isMinibossName(pl.getName().getString())
                : e instanceof Enemy;
    }

    /** A dungeon mob within {@code range} that sees him. */
    public static boolean mobNear(LocalPlayer p, double range) {
        return !p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range),
                e -> mob(p, e) && p.hasLineOfSight(e)).isEmpty();
    }

    /** His keys or the puzzle walk him, or he is still moving: no turn of the body under a walk. */
    private static boolean moving(Minecraft client, LocalPlayer p) {
        var o = client.options;
        if (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyJump.isDown()) return true;
        Vec3 v = p.getDeltaMovement();
        return !p.onGround() || v.x * v.x + v.z * v.z > 0.0025;
    }

    /** The waiting puzzle already knows its next click (Tic Tac Toe's square, the Quiz's answer): its turn comes first. */
    private static boolean puzzleMoveKnown() {
        var room = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        String name = room == null ? "" : String.valueOf(room.name);
        return "Tic Tac Toe".equals(name) && com.killer560.hub.puzzlesolvers.TicTacToeSolverFeature.getBestMove() != null
                || "Quiz".equals(name) && com.killer560.hub.puzzlesolvers.QuizSolverFeature.getCorrectAnswerPos() != null;
    }

    private static double boxDistSq(LocalPlayer p, AABB box) {
        return com.killer560.hub.util.BlockHits.boxDistanceSq(p.getEyePosition(), box);
    }

    private static void say(boolean leap, Entity target, String what) {
        String line = (leap ? "the Shadow Assassin" : target.getName().getString()) + " " + what;
        if (!line.equals(lastSaid)) {
            lastSaid = line;
            LOGGER.info("[AutoClear] melee on {} (tick {})", line, com.killer560.hub.util.SessionRecorderSink.tick());
        }
    }

    // ---- testkit ----

    public static int leapHits() {
        return leapHits;
    }

    public static int puzzleHits() {
        return puzzleHits;
    }

    public static int hideHits() {
        return hideHits;
    }

    /** {recorder tick, entity id, 1 leap / 0 puzzle / 2 hide wait} of the last 64 hits, oldest first. */
    public static java.util.List<long[]> hits() {
        return new java.util.ArrayList<>(HITS);
    }

    public static void setStandInForTest(boolean on) {
        standIn = on;
    }
}
