package com.killer560.hub.boss;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.bloodcamp.BloodCampAim;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.loadoutkeybinds.LoadoutSwapper;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.RightClick;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Auto Livid (was Auto M5; cheat build, default OFF; Livid Solver tab). From Livid's welcome line it runs one fight: walk to the middle
 * of his room by keys ({@link ShortWalk}), select the chosen loadout ({@link LoadoutSwapper}), cast the Ragnarock so its 3 s channel
 * ends as the invulnerability does, then turn to the real Livid with the Blood Camp aura's human aim and hit it when the
 * crosshair is on it, in reach and the weapon is charged.
 * <p>
 * Debuff Only mode skips all of that: it aims the same way and casts only the Ice Spray Wand at the real Livid, each time
 * its cooldown is over, and puts the held slot back once Livid is gone. With the Ice Spray switch on, Full
 * Auto casts it at the same pace: wand out, one use, weapon back. A run stopped with the wand (or an uncast Ragnarock)
 * out puts the slot it took back too.
 * <p>
 * Runs only while the Livid Solver is on. Every swap waits out {@link HotbarSelect#swapWouldFlag()}; the cast and each hit
 * wait a tick while his own attack, hotbar key or use is queued; nothing writes a position or velocity. Escape, a movement
 * key or the Emergency Cancel Key end the run ({@link MacroStop}).
 */
public final class AutoM5Feature {

    private enum Phase { IDLE, WALK, LOADOUT, BUFF, BACK, FIGHT, DONE }

    private static final String RAGNAROCK = "RAGNAROCK_AXE";
    /** The Ragnarock channels for 3 s: cast this many ticks before invulnerability ends. */
    private static final int CHANNEL_TICKS = 60;
    /** A swap or a cast that cannot go for this long is given up (the fight still runs). */
    private static final int STEP_BUDGET_TICKS = 40;
    /** Ticks without a real Livid before the run ends: the server replaces its entities, and the solver finds the new one within 10. */
    private static final int GONE_TICKS = 60;
    private static final int PLAN_EVERY_TICKS = 20;
    private static final int PLAN_TRIES = 5;
    /** How far the line to Livid is followed for the Mage beam (no melee reach). */
    private static final double BEAM_LOOK = 64.0;
    private static final String ICE_SPRAY = "ICE_SPRAY_WAND";
    /** The wand's cooldown before the Mage class cuts it. */
    private static final int ICE_COOLDOWN_TICKS = 100;
    /** The spray's cone reaches 7 blocks; measured to Livid's hitbox edge. */
    private static final double ICE_RANGE = 7.0;
    /** The floor block at the center of the ring Livid's clones spawn in; the F5 and M5 boss room never moves. */
    static final BlockPos MID = new BlockPos(5, 70, 42);

    private static final BodyAim BODY = new BodyAim(() -> { });
    private static final BloodCampAim AIM = new BloodCampAim();

    private static Phase phase = Phase.IDLE;
    private static int lastInvuln;
    private static int stepTicks;
    private static boolean loadoutAsked;
    private static int ragSlot = -1;
    private static int backSlot = -1;
    private static int wandSlot = -1;
    /** Full Auto's Ice Spray: the slot to go back to while the wand is out. */
    private static int sprayBack = -1;
    /** After a stop: the slot to put back while the held one is still {@link #restoreFrom}, the one the run took out. */
    private static int restoreSlot = -1;
    private static int restoreFrom = -1;
    private static int restoreTicks;
    private static long nextSprayTick;
    private static boolean noWandSaid;
    private static boolean cast;
    private static long ticks;
    private static long nextHitTick;
    private static boolean sawLivid;
    private static int goneFor;
    private static BlockPos midGoal;
    private static int walkRetries;
    /** No way to mid yet: the welcome line can arrive before the arena's chunks do, so the plan is tried again. */
    private static boolean planning;
    private static boolean reachWarned;
    /** Testkit readouts. */
    private static int runs;
    private static int casts;
    private static int hits;
    private static int walks;
    private static int loadouts;
    private static int sprays;
    private static int beams;

    private AutoM5Feature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        MacroStop.register("Auto Livid", MacroStop.Kind.MOVEMENT, AutoM5Feature::running,
                AutoM5Feature::onStop);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoM5Feature.tick",
                FeatureBits.register("Auto Livid tick", () -> LividSolverConfig.getInstance().getAutoM5Raw() || running() || restoreSlot >= 0),
                AutoM5Feature::tick));
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> {
            if (phase == Phase.FIGHT) {
                AIM.frame(Minecraft.getInstance());
            }
        });
    }

    /**
     * A movement or chat key of his only ends the walk to mid (the fight needs no feet); Escape and the Emergency Cancel
     * Key end the run. A key press that stopped the whole run at the welcome line left Livid unfought (12-08).
     */
    private static void onStop(String why) {
        Minecraft client = Minecraft.getInstance();
        if (why.equals("Escape") || why.startsWith("the Emergency")) {
            end(client, "stopped (" + why + ")");
        } else if (phase == Phase.WALK) {
            ModChat.log("[Auto Livid] walk to mid ended: " + why);
            Activities.stop("shortwalk", "Auto Livid " + why);
            next(Phase.LOADOUT);
        }
    }

    private static boolean running() {
        return phase != Phase.IDLE && phase != Phase.DONE;
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        LividSolverConfig cfg = LividSolverConfig.getInstance();
        if (restoreSlot >= 0) {
            restoreStep(client, player);
        }
        if (player == null || client.gameMode == null || client.level == null || !cfg.isAutoM5()
                || !LividSolverFeature.onFloor5()
                || !com.killer560.hub.util.SkyblockGate.allows()) {
            if (phase != Phase.IDLE) {
                end(client, null);
                phase = Phase.IDLE;
            }
            lastInvuln = 0;
            return;
        }
        ticks++;
        int invuln = LividSolverFeature.invulnTicks();
        boolean welcome = invuln > lastInvuln && lastInvuln == 0;
        lastInvuln = invuln;
        if (welcome && (phase == Phase.IDLE || phase == Phase.DONE) && !MacroStop.emergencyHeld()) {
            begin(client, player, cfg);
        }
        BODY.tick(player, phase == Phase.WALK && !planning);
        switch (phase) {
            case WALK -> walk(client, player);
            case LOADOUT -> loadout(client, cfg);
            case BUFF -> buff(client, player, cfg, invuln);
            case BACK -> back(client, player, invuln);
            case FIGHT -> fight(client, player, cfg, invuln);
            default -> { }
        }
    }

    private static void begin(Minecraft client, LocalPlayer player, LividSolverConfig cfg) {
        runs++;
        stepTicks = 0;
        loadoutAsked = false;
        cast = false;
        sawLivid = false;
        goneFor = 0;
        walkRetries = 0;
        planning = false;
        reachWarned = false;
        ragSlot = backSlot = wandSlot = sprayBack = restoreSlot = -1;
        nextSprayTick = 0;
        noWandSaid = false;
        ModChat.log("[Auto Livid] started");
        if (cfg.getM5Mode() == LividSolverConfig.M5Mode.DEBUFF_ONLY) {
            phase = Phase.FIGHT;
            return;
        }
        midGoal = cfg.isM5Mid() ? MID : null;
        if (midGoal == null) {
            ModChat.log("[Auto Livid] walk to mid is off, skipped");
            phase = Phase.LOADOUT;
        } else if (!startWalk(client, player)) {
            planning = true;
            phase = Phase.WALK;
        }
    }

    /** Plans and starts the walk to mid; the wide search box only when the normal one finds no way. */
    private static boolean startWalk(Minecraft client, LocalPlayer player) {
        if (midGoal == null) {
            return false;
        }
        ShortWalk.Plan plan = ShortWalk.plan(client.level, player, midGoal, null);
        if (plan == null) {
            plan = ShortWalk.plan(client.level, player, midGoal, null, true);
        }
        if (plan == null) {
            return false;
        }
        ShortWalk.start(plan, "Auto Livid", true, true);
        walks++;
        phase = Phase.WALK;
        return true;
    }

    private static void walk(Minecraft client, LocalPlayer player) {
        if (planning) {
            if (++stepTicks % PLAN_EVERY_TICKS != 0) {
                return;
            }
            if (player.onGround() && startWalk(client, player)) {
                planning = false;
            } else if (stepTicks >= PLAN_EVERY_TICKS * PLAN_TRIES) {
                planning = false;
                ModChat.log("[Auto Livid] no way on foot to mid, fighting from here");
                next(Phase.LOADOUT);
            }
            return;
        }
        float pitch = Mth.clamp(player.getXRot(), -90f, 90f);
        ShortWalk.Status status = ShortWalk.tick(client.level, player, yaw -> BODY.turn(player, yaw, pitch));
        if (status == ShortWalk.Status.WALKING) {
            return;
        }
        String name = status.name().toLowerCase(java.util.Locale.ROOT);
        Activities.stop("shortwalk", "Auto Livid " + name);
        if (status != ShortWalk.Status.ARRIVED) {
            if (walkRetries++ < 2 && startWalk(client, player)) {
                ModChat.log("[Auto Livid] walk to mid " + name + ", planned again from here");
                return;
            }
            ModChat.log("[Auto Livid] walk to mid ended: " + name + ", fighting from here");
        }
        next(Phase.LOADOUT);
    }

    private static void loadout(Minecraft client, LividSolverConfig cfg) {
        if (!cfg.isM5ArmorSwap()) {
            ModChat.log("[Auto Livid] armor swap is off, skipped");
            next(Phase.BUFF);
        } else if (!loadoutAsked) {
            loadoutAsked = true;
            if (com.killer560.hub.modules.Modules.installed("loadoutkeybinds") && LoadoutSwapper.requestLoadout(client, cfg.getM5Loadout())) {
                loadouts++;
            } else {
                next(Phase.BUFF);
            }
        } else if (!Activities.isRunning("loadoutswap") || ++stepTicks > 200) {
            next(Phase.BUFF);
        }
    }

    private static void buff(Minecraft client, LocalPlayer player, LividSolverConfig cfg, int invuln) {
        if (!cfg.isM5Buff()) {
            ModChat.log("[Auto Livid] Ragnarock is off, skipped");
            next(Phase.FIGHT);
            return;
        }
        if (invuln > CHANNEL_TICKS || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return;
        }
        if (++stepTicks > STEP_BUDGET_TICKS) {
            ModChat.log("[Auto Livid] Ragnarock cast given up");
            next(Phase.BACK);
            return;
        }
        int selected = player.getInventory().getSelectedSlot();
        if (!ItemIdentity.matches(player.getMainHandItem(), RAGNAROCK)) {
            if (ragSlot < 0) {
                ragSlot = ItemIdentity.findHotbarSlot(player, RAGNAROCK);
                if (ragSlot < 0) {
                    ModChat.log("[Auto Livid] no Ragnarock in the hotbar");
                    next(Phase.FIGHT);
                    return;
                }
                backSlot = selected;
            }
            if (!HotbarSelect.swapWouldFlag() && !ActionGate.hisAttackOrSwapQueued(client)
                    && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
                HotbarSelect.select(client, player, ragSlot);
            }
            return;
        }
        // The cast: a plain use, never in a tick where his attack, hotbar key or own use goes after it.
        if (ActionGate.hisAttackOrSwapQueued(client) || ActionGate.hisUseGoesThisTick(client)
                || !ActionGate.tryAct(ActionGate.Actor.M5_WORLD)) {
            return;
        }
        RightClick.beforePlainUse(client, player, "[Auto Livid] Ragnarock");
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        casts++;
        cast = true;
        ModChat.log("[Auto Livid] Ragnarock cast with " + invuln + " invulnerable ticks left");
        next(Phase.BACK);
    }

    /** Back to the weapon he held once the channel is over (a swap during it might end it). */
    private static void back(Minecraft client, LocalPlayer player, int invuln) {
        stepTicks++;
        if (backSlot < 0 || player.getInventory().getSelectedSlot() == backSlot) {
            next(Phase.FIGHT);
            return;
        }
        if ((cast && stepTicks < CHANNEL_TICKS && invuln > 0) || stepTicks > CHANNEL_TICKS + STEP_BUDGET_TICKS) {
            if (stepTicks > CHANNEL_TICKS + STEP_BUDGET_TICKS) {
                next(Phase.FIGHT);
            }
            return;
        }
        if (!HotbarSelect.swapWouldFlag() && !ActionGate.hisAttackOrSwapQueued(client)
                && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
            HotbarSelect.select(client, player, backSlot);
            next(Phase.FIGHT);
        }
    }

    private static void fight(Minecraft client, LocalPlayer player, LividSolverConfig cfg, int invuln) {
        boolean debuff = cfg.getM5Mode() == LividSolverConfig.M5Mode.DEBUFF_ONLY;
        Entity livid = LividSolverFeature.realLivid();
        if (livid == null) {
            AIM.tick(client, null, null, false);
            if (sprayBack >= 0) {
                weaponBack(client, player);
            }
            if (sawLivid && ++goneFor > GONE_TICKS && !(debuff && swapBackPending(client, player))) {
                end(client, "Livid gone");
            }
            return;
        }
        sawLivid = true;
        goneFor = 0;
        boolean mage = PartyTracker.selfClass() == DungeonClass.MAGE;
        double reachTo = debuff ? ICE_RANGE : com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
        if (!reachWarned && (debuff || !mage) && BlockHits.boxDistanceSq(player.getEyePosition(), livid.getBoundingBox()) > reachTo * reachTo) {
            reachWarned = true;
            ModChat.log("[Auto Livid] Livid is out of reach from here");
        }
        if (debuff || cfg.isM5Aim()) {
            AIM.setSlowness(0.3 + (cfg.getM5Smoothing() - 1) * (3.7 / 9.0));
            Vec3 point = cfg.isM5AimHead() ? livid.getEyePosition() : livid.getBoundingBox().getCenter();
            AIM.tick(client, livid, point, false);
        }
        if (debuff) {
            iceSpray(client, player, livid, invuln);
            return;
        }
        if (sprayStep(client, player, cfg, livid, invuln)) {
            return;
        }
        if (!cfg.isM5Kill() || cfg.isM5MageOnly() && !mage || invuln > 0 || player.isSprinting() || ticks < nextHitTick
                || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return;
        }
        double reach = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
        boolean melee = client.hitResult instanceof EntityHitResult hit && hit.getEntity() == livid
                && BlockHits.boxDistanceSq(player.getEyePosition(), livid.getBoundingBox()) <= reach * reach;
        // Out of melee reach a Mage's left click is the beam: the swing alone, down a clear line to him.
        if (!melee && !(mage && beamOn(client, player, livid))
                || ActionGate.hisUseGoesThisTick(client) || ActionGate.hisAttackOrSwapQueued(client)
                || !ActionGate.tryAct(ActionGate.Actor.M5_WORLD)) {
            return;
        }
        if (melee) {
            client.gameMode.attack(player, livid);
            hits++;
        } else {
            beams++;
        }
        McCompat.swingAttack(player);
        nextHitTick = ticks + AttackCooldown.intervalTicks(client);
    }

    /** The look runs through Livid's hitbox with no block and no other Livid in front of him. */
    private static boolean beamOn(Minecraft client, LocalPlayer player, Entity livid) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(player.getViewVector(1f).scale(BEAM_LOOK));
        Vec3 at = livid.getBoundingBox().clip(eye, end).orElse(null);
        if (at == null || client.level.clip(new ClipContext(eye, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() != HitResult.Type.MISS) {
            return false;
        }
        for (Player other : client.level.players()) {
            if (other != livid && other != player && other.getName().getString().endsWith(" Livid")
                    && other.getBoundingBox().clip(eye, at).isPresent()) {
                return false;
            }
        }
        return true;
    }

    /** The wand's cone would take him: the look runs clear through his hitbox and he is within its reach. */
    private static boolean sprayable(Minecraft client, LocalPlayer player, Entity livid) {
        return BlockHits.boxDistanceSq(player.getEyePosition(), livid.getBoundingBox()) <= ICE_RANGE * ICE_RANGE
                && beamOn(client, player, livid);
    }

    private static void castSpray(Minecraft client, LocalPlayer player) {
        if (ActionGate.hisUseGoesThisTick(client) || !ActionGate.tryAct(ActionGate.Actor.M5_WORLD)) {
            return;
        }
        RightClick.beforePlainUse(client, player, "[Auto Livid] Ice Spray");
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        sprays++;
        nextSprayTick = ticks + PartyTracker.ticksToNextUse(ICE_COOLDOWN_TICKS);
        ModChat.log("[Auto Livid] Ice Spray cast");
    }

    private static void noWand() {
        if (!noWandSaid) {
            noWandSaid = true;
            ModChat.send("Auto Livid", Component.literal("No Ice Spray Wand in the hotbar"));
        }
    }

    /**
     * Full Auto's Ice Spray. The wand only comes out once a cast can go, and the weapon comes back as soon as it has (or
     * he is no longer under the look). True while the wand is out or coming out, so no hit goes with it.
     */
    private static boolean sprayStep(Minecraft client, LocalPlayer player, LividSolverConfig cfg, Entity livid, int invuln) {
        boolean holding = ItemIdentity.matches(player.getMainHandItem(), ICE_SPRAY);
        if (!holding) {
            sprayBack = -1;
        }
        boolean want = cfg.isM5Spray() && invuln <= 0 && ticks >= nextSprayTick
                && !com.killer560.hub.util.ModScreens.blocksAutomation(client) && sprayable(client, player, livid);
        if (!want && sprayBack < 0 || ActionGate.hisAttackOrSwapQueued(client)) {
            return sprayBack >= 0;
        }
        if (holding) {
            if (want) {
                castSpray(client, player);
            } else {
                weaponBack(client, player);
            }
            return true;
        }
        int slot = ItemIdentity.findHotbarSlot(player, ICE_SPRAY);
        if (slot < 0) {
            noWand();
            return false;
        }
        // Never swapped out in a tick his right click follows: it would go with the wand.
        if (HotbarSelect.swapWouldFlag() || ActionGate.hisUseGoesThisTick(client)
                || !ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
            return false;
        }
        sprayBack = player.getInventory().getSelectedSlot();
        HotbarSelect.select(client, player, slot);
        return true;
    }

    private static void weaponBack(Minecraft client, LocalPlayer player) {
        if (!HotbarSelect.swapWouldFlag() && !ActionGate.hisAttackOrSwapQueued(client)
                && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
            HotbarSelect.select(client, player, sprayBack);
            sprayBack = -1;
        }
    }

    /** Debuff Only: hold the Ice Spray Wand, and cast it when the look is on the real Livid within its reach. */
    private static void iceSpray(Minecraft client, LocalPlayer player, Entity livid, int invuln) {
        if (invuln > 0 || ticks < nextSprayTick || com.killer560.hub.util.ModScreens.blocksAutomation(client)
                || ActionGate.hisAttackOrSwapQueued(client)) {
            return;
        }
        if (!ItemIdentity.matches(player.getMainHandItem(), ICE_SPRAY)) {
            if (wandSlot < 0) {
                wandSlot = ItemIdentity.findHotbarSlot(player, ICE_SPRAY);
                if (wandSlot < 0) {
                    noWand();
                    end(client, "no Ice Spray Wand in the hotbar");
                    return;
                }
                backSlot = player.getInventory().getSelectedSlot();
            }
            if (!HotbarSelect.swapWouldFlag() && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
                HotbarSelect.select(client, player, wandSlot);
            }
            return;
        }
        if (sprayable(client, player, livid)) {
            castSpray(client, player);
        }
    }

    /** True while the held slot is still the wand's and a swap back may yet go (given up after the step budget). */
    private static boolean swapBackPending(Minecraft client, LocalPlayer player) {
        if (backSlot < 0 || player.getInventory().getSelectedSlot() == backSlot || ++stepTicks > STEP_BUDGET_TICKS) {
            return false;
        }
        if (!HotbarSelect.swapWouldFlag() && !ActionGate.hisAttackOrSwapQueued(client)
                && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
            HotbarSelect.select(client, player, backSlot);
        }
        return true;
    }

    private static void next(Phase p) {
        phase = p;
        stepTicks = 0;
    }

    private static void end(Minecraft client, String why) {
        if (phase == Phase.WALK) {
            Activities.stop("shortwalk", "Auto Livid ended");
        }
        if (running() && why != null) {
            ModChat.log("[Auto Livid] " + why);
        }
        LocalPlayer player = client.player;
        BODY.tick(player, false);
        AIM.reset(player);
        int held = player == null ? -1 : player.getInventory().getSelectedSlot();
        int back = sprayBack >= 0 ? sprayBack : backSlot;
        if (back >= 0 && held >= 0 && held != back && (sprayBack >= 0 || held == wandSlot || held == ragSlot && !cast)) {
            restoreSlot = back;
            restoreFrom = held;
            restoreTicks = 0;
        }
        sprayBack = backSlot = -1;
        phase = Phase.DONE;
    }

    /** The slot a stopped run took out goes back once a swap is safe; dropped if he changed slot himself. */
    private static void restoreStep(Minecraft client, LocalPlayer player) {
        if (player == null || player.getInventory().getSelectedSlot() != restoreFrom || restoreTicks > STEP_BUDGET_TICKS) {
            restoreSlot = -1;
            return;
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return;
        }
        restoreTicks++;
        if (!HotbarSelect.swapWouldFlag() && !ActionGate.hisAttackOrSwapQueued(client)
                && ActionGate.tryAct(ActionGate.Actor.M5_HOTBAR)) {
            HotbarSelect.select(client, player, restoreSlot);
            restoreSlot = -1;
        }
    }

    public static String phaseName() { return phase.name(); }
    public static int runs() { return runs; }
    public static int casts() { return casts; }
    public static int hits() { return hits; }
    public static int walks() { return walks; }
    public static int loadouts() { return loadouts; }
    public static int sprays() { return sprays; }
    public static int beams() { return beams; }
}
