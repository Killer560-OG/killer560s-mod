package com.killer560.hub.i4sensors;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.i4sensors.I4SensorsConfig.Weapon;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * Sharp Shooter (i4) automation - killer560's "Next lets work on the autoi4 portion" request (2026-09-14),
 * with the same Rotate / No Rotate split Simon Says has ("for i4 again it needs a rotate and no rotate
 * setting"). Cheat build only (see {@link I4SensorsConfig#isAutoI4Enabled}).
 * <p>
 * Device logic own confirmed {@code AutoI4.kt}/{@code I4Helper.kt} (cloned at
 * a local the reference checkout), not guessed: while standing on the device (the isOnDev) holding a bow,
 * whenever one of the 9 wall targets ({@link I4SensorsFeature#DEV_BLOCKS}) turns {@code EMERALD_BLOCK},
 * aim at the per-column aim point (x 67.5 / 65.5 - between columns, so a Terminator's side arrow
 * catches the neighbor - y = 131 - 2*row, z 50) and shoot. With Predictions on, immediately follows up with
 * a shot at a likely next target (the getPredictionTarget - prefers horizontally adjacent pairs of still-
 * unhit blocks) so the arrow is already in the air when it lights. A target that stays lit 1s after the last
 * shot gets re-shot (the watchdog). A target turning {@code BLUE_TERRACOTTA} is done. Stops on the
 * player's own "completed a device!" line or an armor stand near the wall renamed "Active".
 * <p>
 * Rotate: eases the real camera to the aim point over Rotation Time (the easeInOutCubic) every render
 * frame, then fires - the slider is used even with Predictions on (2026-09-14, killer560: "Add a slider to
 * adjust how fast it rotates"; the forced 170ms is gone). No Rotate: turns the body to the aim (util/TurnFirst)
 * and shoots once a movement packet has carried the turn - the camera never moves. Per this mod's standing rotation rule, yaw is never
 * wrapped/clamped: every target yaw is the current running yaw plus the wrapped difference.
 * <p>
 * In both modes a shot is over only when its arrow is seen leaving along the aim (2026-10-22); until then the aim is held
 * and the next cadence slot clicks again (see {@link #MAX_UNSEEN_AIMED_CLICKS}). Each click is a plain use; vanilla's own
 * keybind pass releases the bow draw later in the same tick (use key not down: {@code Minecraft.handleKeybinds} calls
 * {@code releaseUsingItem}), and Hypixel's shortbows fire on the use itself, so there is no draw to wait for.
 * <p>
 * Weapon (2026-09-14): Terminator = the above (3-arrow spread, between-column aim points, predictions).
 * Machine Gun Shortbow (Skyblock id MACHINE_GUN_BOW) fires a single arrow, so it aims at the lit block's own
 * x center (x + 0.5) with the same arrow-drop height (y = 131 - 2*row, i.e. 0.5 above the block center)
 * and never predicts. Its "Rapid Fire" ability (hypixelskyblock.minecraft.wiki: LEFT CLICK, 5 arrows/s for
 * 8s, 100s cooldown) is activated with a left click (arm swing) when the attempt's first target lights, and
 * for its duration nothing swaps away ({@link #isAbilityHoldActive()} - {@link I4AutoMask} waits).
 * <p>
 * Auto Swap To Bow: while on the device, swaps the hotbar to the selected weapon (Skyblock id, display-name
 * fallback) - not during a menu mask swap, not within 400ms of a hotbar change made by something else (so a
 * manual/other-mod swap gets its moment), and never after completion (so Auto Leap's swap isn't fought).
 * Not ported (not asked for): the rod swap and timed leap. Solver: {@link I4SolverFeature}.
 */
public final class AutoI4Feature {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoi4");
    private static final Pattern DEVICE_DONE = Pattern.compile("^(\\w{3,16}) completed a device! \\(\\d/\\d\\)");
    private static final AABB STAND_BOX = new AABB(56, 118, 40, 76, 140, 58);
    private static final String NOT_HOLDING_BOW = "not holding a bow";
    private static final long RESHOOT_AFTER_MS = 1000L;
    private static final float ALREADY_AIMED_TOLERANCE_DEG = 1f;
    // Arrow out before the next turn (killer560, 2026-10-22: "often aims at a spot, does not shoot, and has to come back to
    // it about 2 seconds later"). Both weapons are shortbows: Hypixel fires on the use packet and drops one that lands
    // inside the shortbow cooldown (ceil(10 / (1 + AS/100)) ticks, 5-7 ticks at a Terminator's Attack Speed; see
    // roomsim/SimAttackSpeed). A mid-turn click spends that cooldown, so the aimed click after it was often dropped, the
    // camera turned straight on, and only the 1 s watchdog brought it back. A shot now ends when the client SEES its arrow
    // leave along the aim; until then the camera stays and the next cadence slot clicks again. Given up (old behavior,
    // watchdog as before) after this many aimed clicks with no arrow, so a server that shows no arrows cannot stall it.
    private static final int MAX_UNSEEN_AIMED_CLICKS = 3;
    private static final double ARROW_DIRECTION_TOLERANCE_DEG = 3.0;
    private static final double ARROW_SEEN_RANGE = 6.0;
    // Never two shots closer than this - the effective cadence (it forces 170ms of rotation per shot
    // with Predictions on), and stops No Rotate from firing a target + its prediction in the same tick.
    // Click cadence (2026-09-14, killer560's own request): replaces the old fixed minimum shot gap. When the device
    // starts, a base CPS is picked uniformly from the configured range; every click then rolls base +-2 CPS, so clicks
    // come evenly spaced at roughly that rate - never bunched. Clicks keep coming while the camera turns (a click
    // that lands before the aim settles just shoots wherever it's looking, like a person spam-clicking); the first
    // click after the aim settles is the aimed shot. Note from a real p3sim log: the Terminator's own cooldown drops
    // shots closer than ~180ms, so very high CPS mostly adds wasted clicks.
    private static final double CPS_JITTER = 2.0;
    private static double sessionBaseCps = 0.0;
    private static long nextClickAtMs = 0L;
    // Machine Gun Shortbow "Rapid Fire" - hypixelskyblock.minecraft.wiki/w/Machine_Gun_Shortbow: 8s, 100s cooldown.
    private static final long RAPID_FIRE_DURATION_MS = 8000L;
    // ASSUMPTION (unconfirmed exact text): Hypixel's generic ability-cooldown line. Only used to release the hold.
    private static final Pattern ABILITY_ON_COOLDOWN = Pattern.compile("^This ability is on cooldown for \\d+s");
    private static final long EXTERNAL_SWAP_GRACE_MS = 400L;
    private static final long WEAPON_SWAP_GAP_MS = 250L;

    private static final Set<BlockPos> doneTargets = new HashSet<>();
    private static final Map<BlockPos, BlockState> lastWall = new HashMap<>();
    private static final Map<BlockPos, Integer> predictionCounts = new HashMap<>();
    // The reference 1.2.9 (328e3444, "better prediction logic"): the lit target's aim point and its prediction's are
    // decided once per light (I4Helper.targetAim / predictionAim) and the shots reuse them, and a prediction whose aim
    // point equals the target's - one arrow already covers both - is re-rolled up to 3 times, excluding each one tried.
    // Without pinning, the middle column's coin-flip aim was re-drawn at every shot, so "same aim" was not a fixed fact.
    private static final Map<BlockPos, Vec3> pinnedAims = new HashMap<>();
    private static final int MAX_PREDICTION_REROLLS = 3;
    // Continuous prefire (2026-09-14, killer560: "for i4 can you make it prefire more it doesnt really prefire much"):
    // The reference only fires ONE prediction per newly lit target, then idles until the next one lights. Once the device has
    // started (first target lit this attempt), any moment nothing is lit/queued/aiming, it now keeps prefiring the
    // remaining unhit spots at the normal shot cadence, least-prefired spot first - so arrows are already in the air
    // wherever the next light can appear. Lit targets and the watchdog re-shoot always take priority (they're queued
    // first; a newly lit target also interrupts a prefire mid-aim).
    private static boolean deviceStarted = false;
    /** Terror Aim this light (TerrorAim.active, read once per lit target). */
    private static boolean terrorActive = false;
    private static BlockPos activeTarget = null;
    private static long lastShotAtActiveMs = 0L;
    private static boolean completed = false;
    private static boolean wasRunning = false;

    // Shot queue: the current shot (aiming in progress in Rotate mode) plus at most one queued prediction.
    private static final List<BlockPos> shotQueue = new ArrayList<>();
    private static Shot currentShot = null;
    // Armor stand names seen near the wall - completion only counts on a real RENAME to "Active", so a stand
    // still reading "Active" from a previous attempt (p3sim restarts) can't instantly re-complete a new one.
    private static final Map<Integer, String> standNames = new HashMap<>();

    // Machine Gun Shortbow ability
    private static boolean abilityPending = false;
    private static boolean abilityUsedThisAttempt = false;
    private static long abilityActivatedAtMs = 0L;
    private static long abilityHoldUntilMs = 0L;

    // Auto Swap To Bow
    private static int lastSeenSlot = -1;
    private static boolean weSwappedSlot = false;
    private static long externalSlotChangeMs = 0L;
    private static long lastWeaponSwapMs = 0L;

    private static final class Shot {
        final BlockPos target;
        final boolean prediction;
        final Vec3 aimPoint;
        final float startYaw;
        final float startPitch;
        final float targetYaw;
        final float targetPitch;
        final long startedAtMs;
        final long durationMs;
        /** Aimed clicks sent for this shot so far; while above zero the shot waits for its arrow (see {@link #fire}). */
        int aimedClicks;
        /** Arrow entity ids the client had when the first aimed click went out: an arrow not in here is a new one. */
        Set<Integer> arrowsBefore;

        Shot(BlockPos target, boolean prediction, Vec3 aimPoint, float startYaw, float startPitch,
             float targetYaw, float targetPitch, long durationMs) {
            this.target = target;
            this.prediction = prediction;
            this.aimPoint = aimPoint;
            this.startYaw = startYaw;
            this.startPitch = startPitch;
            this.targetYaw = targetYaw;
            this.targetPitch = targetPitch;
            this.startedAtMs = System.currentTimeMillis();
            this.durationMs = durationMs;
        }
    }

    private AutoI4Feature() {
    }

    public static void register() {
        I4SolverFeature.register();
        I4AutoMask.register();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoI4Feature", client -> tick()));
        // Shots go out at the start of the tick, after tick() has planned them; only Rotate's camera turn runs per frame.
        // Both ran from this frame hook until 2026-10-11, and a use sent from a frame follows the tick's movement
        // packet: GrimAC Post (testkit 833).
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoI4Feature.fire", client -> {
            if (!com.killer560.hub.macrostop.MacroStop.emergencyHeld()) {
                fire();
            }
        }));
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(context -> frame());
        // Real bug found and fixed (2026-09-14, real Hypixel F7 log): Fabric's CHAT/GAME events never fired for
        // the real "completed a device!" line with Odin's Terminal Splits installed (it cancels the line via
        // ALLOW_GAME and re-adds its own copy straight to ChatComponent), so completion-by-chat never worked.
        // ChatObserver sees both paths, de-duplicated. (DEVICE_DONE has no end-anchor, so the suffix is fine.)
        ChatObserver.subscribe(AutoI4Feature::onChat);
    }

    static boolean isDeviceCompleted() {
        return completed;
    }

    /** The Machine Gun Shortbow's Rapid Fire is (estimated) still going - nothing should swap away. */
    static boolean isAbilityHoldActive() {
        return abilityHoldUntilMs > System.currentTimeMillis();
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain == null) {
            return;
        }
        if (abilityActivatedAtMs > 0 && System.currentTimeMillis() - abilityActivatedAtMs <= 1500L
                && isAbilityHoldActive() && ABILITY_ON_COOLDOWN.matcher(plain).find()) {
            abilityHoldUntilMs = 0L;
        }
        if (!wasRunning || completed) {
            return;
        }
        Matcher m = DEVICE_DONE.matcher(plain);
        Minecraft client = Minecraft.getInstance();
        if (m.find() && client.player != null && m.group(1).equals(client.player.getGameProfile().name())) {
            markCompleted("own \"completed a device\" line: \"" + plain + "\"");
        }
    }

    // Tick - gating, wall tracking, shot planning, No Rotate firing

    private static void tick() {
        Minecraft client = Minecraft.getInstance();
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        LocalPlayer player = client.player;
        long tickNow = System.currentTimeMillis();
        if (abilityHoldUntilMs > 0 && tickNow >= abilityHoldUntilMs) {
            abilityHoldUntilMs = 0L;
        }
        trackSelectedSlot(player, tickNow);
        String gate = gateReason(client, cfg, player);
        if ((gate.isEmpty() || NOT_HOLDING_BOW.equals(gate)) && maybeSwapToWeapon(cfg, player, tickNow)) {
            gate = gateReason(client, cfg, player);
        }
        boolean running = gate.isEmpty();
        boolean pauseOnly = !running && (NOT_HOLDING_BOW.equals(gate) || gate.equals("a screen is open"));
        if (!running && !pauseOnly) {
            if (wasRunning) {
                // Left the device, leapt, disconnected, or turned it off - the next attempt starts clean.
                resetDevice(gate);
            }
            currentShot = null;
            shotQueue.clear();
            wasRunning = false;
            return;
        }
        // Real bug found and fixed (2026-09-14 review pass): swapping off the bow (e.g. to a rod) or opening a menu
        // used to stop wall tracking and re-snapshot on return, so a hit + new light during the pause were never
        // seen and the device stalled on a dead target. A pause now keeps tracking, only shooting stops; the wall
        // is only freshly snapshotted after a real reset.
        if (lastWall.isEmpty()) {
            snapshotWall(client);
            snapshotStands(client);
        }
        wasRunning = true;

        trackWall(client);
        checkActiveStand(client);
        if (completed) {
            return;
        }
        if (pauseOnly) {
            currentShot = null;
            return;
        }
        tickAbility(cfg, player);

        long now = System.currentTimeMillis();
        // Re-shoot a target that's still lit well after the last shot at it (the watchdog).
        if (activeTarget != null && currentShot == null && shotQueue.isEmpty()
                && now - lastShotAtActiveMs >= RESHOOT_AFTER_MS && isLit(client, activeTarget)) {
            shotQueue.add(activeTarget);
        }
        // Prefire before the first target lights, too (killer560, 2026-10-06: "prefiring dev is something that it
        // needs to do as well a little bit before it starts"): from Prefire Lead before P3's expected start.
        boolean prefireWindow = !deviceStarted && cfg.isAutoI4Predictions()
                && I4SensorsFeature.inPrefireWindow(cfg.getAutoI4PrefireLeadMs());
        if (prefireWindow) {
            startCadence(cfg);
        }
        if (currentShot == null && shotQueue.isEmpty() && (deviceStarted || prefireWindow) && cfg.isAutoI4Predictions()) {
            BlockPos prefire = choosePrediction(activeTarget);
            if (prefire != null) {
                shotQueue.add(prefire);
            }
        }
        if (currentShot == null && !shotQueue.isEmpty()) {
            startShot(client, cfg, player, shotQueue.remove(0));
        }
    }

    private static String gateReason(Minecraft client, I4SensorsConfig cfg, LocalPlayer player) {
        if (!cfg.isAutoI4Enabled()) {
            return "Auto i4 off";
        }
        if (player == null || client.level == null || client.gameMode == null) {
            return "no player/level";
        }
        if (!I4SensorsFeature.isOnDungeonServer(client)) {
            return "not on hypixel.net/p3sim.net";
        }
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return "a screen is open";
        }
        if (!I4SensorsFeature.isOnDevice(player.position())) {
            return "not on device";
        }
        if (!player.getMainHandItem().is(Items.BOW)) {
            return NOT_HOLDING_BOW; // a constant: the old "(held ...)" text rebuilt the held stack's name every tick
        }
        return "";
    }

    private static void snapshotWall(Minecraft client) {
        lastWall.clear();
        for (BlockPos pos : I4SensorsFeature.DEV_BLOCKS) {
            BlockState state = client.level.getBlockState(pos);
            lastWall.put(pos, state);
            String id = I4SensorsFeature.blockId(state);
            if (id.equals("emerald_block") && activeTarget == null) {
                setActiveTarget(pos, "already lit when Auto i4 started");
            }
        }
    }

    private static void trackWall(Minecraft client) {
        // Two passes (2026-09-14 review pass): record every hit first, THEN handle new lights - otherwise a block
        // lit earlier in the loop than a same-tick hit could pick that just-hit block as its prediction.
        List<BlockPos> lit = new ArrayList<>();
        Map<BlockPos, String> litFrom = new HashMap<>();
        for (BlockPos pos : I4SensorsFeature.DEV_BLOCKS) {
            BlockState state = client.level.getBlockState(pos);
            BlockState old = lastWall.put(pos, state);
            if (old == null || old == state) {
                continue;
            }
            String from = I4SensorsFeature.blockId(old);
            String to = I4SensorsFeature.blockId(state);
            if (from.equals("emerald_block") && to.equals("blue_terracotta")) {
                doneTargets.add(pos);
                if (pos.equals(activeTarget)) {
                    activeTarget = null;
                }
                shotQueue.remove(pos);
                // Already hit (usually by an earlier prediction arrow) - don't finish aiming at / firing on it.
                if (currentShot != null && currentShot.target.equals(pos)) {
                    currentShot = null;
                }
            } else if (to.equals("emerald_block")) {
                lit.add(pos);
                litFrom.put(pos, from);
            }
        }
        for (BlockPos pos : lit) {
            if (completed || doneTargets.contains(pos)) {
                // A finished device lighting up again (p3sim restart without leaving the device).
                resetDevice("target #" + indexOf(pos) + " lit again after "
                        + (completed ? "completion" : "being hit") + " - new attempt");
                snapshotWall(client);
                snapshotStands(client);
            }
            setActiveTarget(pos, "lit (" + litFrom.get(pos) + " -> emerald_block)");
        }
    }

    /** Picks this attempt's base CPS once - when the device starts, or when prefiring starts before it. */
    private static void startCadence(I4SensorsConfig cfg) {
        if (sessionBaseCps <= 0) {
            sessionBaseCps = 1000.0 / com.killer560.hub.util.RateMs.roll(cfg.getDelayMin(), cfg.getDelayMax());
            nextClickAtMs = 0L;
        }
    }

    private static void setActiveTarget(BlockPos pos, String why) {
        activeTarget = pos;
        if (!deviceStarted) {
            startCadence(I4SensorsConfig.getInstance());
        }
        deviceStarted = true;
        lastShotAtActiveMs = 0L;
        Minecraft client = Minecraft.getInstance();
        terrorActive = TerrorAim.active(I4SensorsConfig.getInstance(), client, client.player);
        // Same real log: prefires kept getting thrown away mid-turn whenever a new target lit - even when the prefire
        // was already aimed at a spot that covers the new target (a Terminator aim point hits both columns beside it).
        // Keep that shot and let it fire; it now counts as the shot at the new target.
        boolean keepPrefire = currentShot != null && currentShot.prediction && covers(currentShot.aimPoint, pos);
        // A freshly lit target otherwise takes priority over whatever was being aimed at (the getEmerald
        // retarget), and gets a fresh prediction after it. Aims are decided afresh for this light (the reference 1.2.9).
        shotQueue.clear();
        pinnedAims.clear();
        pinnedAims.put(pos, aimPointFor(pos));
        if (!keepPrefire) {
            currentShot = null;
            shotQueue.add(pos);
        }
        if (I4SensorsConfig.getInstance().getAutoI4Weapon() == Weapon.MACHINE_GUN_SHORTBOW && !abilityUsedThisAttempt
                && !abilityPending) {
            abilityPending = true;
        }
        if (I4SensorsConfig.getInstance().isAutoI4Predictions()) {
            BlockPos prediction = choosePrediction(pos);
            if (prediction != null) {
                shotQueue.add(prediction);
            }
        }
    }

    /**
     * A prediction for {@code lit} (null = none lit) with the reference 1.2.9's re-roll: a candidate whose aim point is the
     * lit target's own is set aside and another drawn, at most {@link #MAX_PREDICTION_REROLLS} times; after that the
     * last draw stands, and running out of candidates means no prediction (both I4Helper does). The chosen
     * block's aim is pinned for its shot and it counts once toward the least-prefired rotation.
     */
    private static BlockPos choosePrediction(BlockPos lit) {
        Vec3 litAim = lit == null ? null : pinnedAims.get(lit);
        Set<BlockPos> excluded = new HashSet<>();
        BlockPos chosen = null;
        Vec3 chosenAim = null;
        for (int roll = 0; roll <= MAX_PREDICTION_REROLLS; roll++) {
            BlockPos candidate = predictNext(lit, excluded);
            if (candidate == null) {
                chosen = null;
                break;
            }
            chosen = candidate;
            chosenAim = aimPointFor(candidate);
            if (litAim == null || !chosenAim.equals(litAim) && !(terrorActive && covers(litAim, candidate))) {
                break;
            }
            excluded.add(candidate);
        }
        if (chosen != null) {
            pinnedAims.put(chosen, chosenAim);
            predictionCounts.merge(chosen, 1, Integer::sum);
        }
        return chosen;
    }

    private static String standName(Entity entity) {
        Component name = entity.getCustomName();
        String plain = name == null ? null : ChatFormatting.stripFormatting(name.getString());
        return plain == null ? "" : plain.trim();
    }

    private static void snapshotStands(Minecraft client) {
        standNames.clear();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof ArmorStand && STAND_BOX.contains(entity.position())) {
                standNames.put(entity.getId(), standName(entity));
            }
        }
    }

    private static void checkActiveStand(Minecraft client) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand) || !STAND_BOX.contains(entity.position())) {
                continue;
            }
            String name = standName(entity);
            String old = standNames.put(entity.getId(), name);
            if (old != null && !old.equals("Active") && name.equals("Active") && !completed) {
                markCompleted("armor stand at " + I4SensorsFeature.fmt(entity.position()) + " renamed \"" + old + "\" -> \"Active\"");
            }
        }
    }

    private static void markCompleted(String why) {
        if (completed) {
            return;
        }
        completed = true;
        currentShot = null;
        shotQueue.clear();
    }

    /** The sim's practice Restart button: Auto i4 starts the attempt clean. */
    public static void resetAttempt() {
        resetDevice("sim restart");
    }

    private static void resetDevice(String why) {
        doneTargets.clear();
        lastWall.clear();
        predictionCounts.clear();
        pinnedAims.clear();
        terrorActive = false;
        deviceStarted = false;
        sessionBaseCps = 0.0;
        nextClickAtMs = 0L;
        activeTarget = null;
        lastShotAtActiveMs = 0L;
        completed = false;
        shotQueue.clear();
        currentShot = null;
        abilityPending = false;
        abilityUsedThisAttempt = false;
    }

    // Weapon: auto swap + Machine Gun Shortbow ability

    static boolean isWeapon(ItemStack stack, Weapon weapon) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String id = I4SensorsFeature.skyblockId(stack);
        if (!id.isEmpty()) {
            return id.equals(weapon.skyblockId) || id.equals("STARRED_" + weapon.skyblockId);
        }
        String name = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        return name != null && name.contains(weapon.nameFallback);
    }

    private static void trackSelectedSlot(LocalPlayer player, long now) {
        if (player == null) {
            lastSeenSlot = -1;
            return;
        }
        int slot = player.getInventory().getSelectedSlot();
        if (slot != lastSeenSlot) {
            if (lastSeenSlot >= 0 && !weSwappedSlot) {
                externalSlotChangeMs = now;
            }
            lastSeenSlot = slot;
        }
        weSwappedSlot = false;
    }

    /** @return true if it swapped this tick. */
    private static boolean maybeSwapToWeapon(I4SensorsConfig cfg, LocalPlayer player, long now) {
        if (!cfg.isAutoSwapToBow() || completed || player == null) {
            return false;
        }
        Weapon weapon = cfg.getAutoI4Weapon();
        if (isWeapon(player.getMainHandItem(), weapon)) {
            return false;
        }
        String wait = I4AutoMask.isBusy() ? "a mask menu swap is in progress"
                : now - externalSlotChangeMs < EXTERNAL_SWAP_GRACE_MS ? "hotbar was just changed by something else"
                : now - lastWeaponSwapMs < WEAPON_SWAP_GAP_MS ? "min gap since the last weapon swap" : null;
        if (wait != null) {
            return false;
        }
        int found = java.util.stream.IntStream.range(0, 9).filter(i -> isWeapon(player.getInventory().getItem(i), weapon))
                .findFirst().orElse(-1);
        if (found < 0) {
            return false;
        }
        // START_CLIENT_TICK (tick), so it goes out now, ahead of fire()'s use later in the same START.
        com.killer560.hub.util.HotbarSelect.select(Minecraft.getInstance(), player, found);
        weSwappedSlot = true;
        lastSeenSlot = found;
        lastWeaponSwapMs = now;
        return true;
    }

    /** Running, not paused: fires the pending Rapid Fire left click once the Machine Gun Shortbow is in hand. */
    private static void tickAbility(I4SensorsConfig cfg, LocalPlayer player) {
        if (!abilityPending) {
            return;
        }
        if (cfg.getAutoI4Weapon() != Weapon.MACHINE_GUN_SHORTBOW) {
            abilityPending = false;
            return;
        }
        if (!isWeapon(player.getMainHandItem(), Weapon.MACHINE_GUN_SHORTBOW)) {
            return;
        }
        long now = System.currentTimeMillis();
        // Left click in the air = an arm swing packet (what vanilla sends for a miss); the wall is out of reach.
        com.killer560.hub.compat.McCompat.swingAttack(player);
        abilityPending = false;
        abilityUsedThisAttempt = true;
        abilityActivatedAtMs = now;
        abilityHoldUntilMs = now + RAPID_FIRE_DURATION_MS;
    }

    // Aiming and firing

    /** Terminator: the getTargetVector - aim between columns so the 3-arrow spread covers the neighbor too.
     *  Machine Gun Shortbow (one arrow): the block's own x center, same drop-compensated y and z. */
    private static Vec3 aimPointFor(BlockPos pos) {
        int i = Math.max(0, indexOf(pos));
        Weapon weapon = I4SensorsConfig.getInstance().getAutoI4Weapon();
        Vec3 usual = usualAim(pos, i, weapon);
        LocalPlayer player = Minecraft.getInstance().player;
        if (!terrorActive || player == null) {
            return usual;
        }
        // Terror Aim: Hydra Strike's two extra arrows widen the fan; aim it so it holds this target well inside one
        // lane and covers as many still-needed targets of the row as it can (a lit target the server moves on to
        // while the arrows fly then counts too), when that covers more than the usual aim's wider fan.
        List<BlockPos> dev = I4SensorsFeature.DEV_BLOCKS;
        int need = 1 << i;
        for (int k = 0; k < dev.size(); k++) {
            if (!doneTargets.contains(dev.get(k))) {
                need |= 1 << k;
            }
        }
        return TerrorAim.choose(player.getEyePosition(), i, need, TerrorAim.arrows(weapon, true), usual);
    }

    private static Vec3 usualAim(BlockPos pos, int i, Weapon weapon) {
        int col = i % 3;
        int row = i / 3;
        if (weapon == Weapon.MACHINE_GUN_SHORTBOW) {
            return new Vec3(pos.getX() + 0.5, 131 - 2.0 * row, 50);
        }
        List<BlockPos> dev = I4SensorsFeature.DEV_BLOCKS;
        boolean leftDone = col < 2 && doneTargets.contains(dev.get(i + 1));
        boolean rightDone = col > 0 && doneTargets.contains(dev.get(i - 1));
        double x;
        if (col == 0) {
            x = 67.5;
        } else if (col == 2) {
            x = 65.5;
        } else if (rightDone && !leftDone) {
            x = 65.5;
        } else if (leftDone && !rightDone) {
            x = 67.5;
        } else {
            x = Math.random() < 0.5 ? 65.5 : 67.5;
        }
        return new Vec3(x, 131 - 2.0 * row, 50);
    }

    private static void startShot(Minecraft client, I4SensorsConfig cfg, LocalPlayer player, BlockPos target) {
        boolean prediction = !target.equals(activeTarget);
        if (!prediction && !isLit(client, target)) {
            return;
        }
        Vec3 pinned = pinnedAims.get(target);
        Vec3 aim = pinned != null ? pinned : aimPointFor(target);
        // Shot Accuracy (2026-09-14, killer560's own request): with probability (100 - accuracy)%, aim a little
        // too high or too low so the arrow misses. Rows are 2 blocks apart, so ~1 block up/down lands the arrow in
        // the empty gap between rows instead of on a neighboring target. A missed target stays lit and gets
        // picked up again by the normal re-shoot logic.
        int accuracy = cfg.getShotAccuracyPercent();
        if (accuracy < 100 && Math.random() * 100.0 >= accuracy) {
            double offset = (0.9 + Math.random() * 0.2) * (Math.random() < 0.5 ? -1.0 : 1.0);
            aim = aim.add(0.0, offset, 0.0);
        }
        Vec3 eye = player.getEyePosition();
        Vec3 diff = aim.subtract(eye);
        double horizontal = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float rawYaw = (float) (Mth.atan2(diff.z, diff.x) * (180.0 / Math.PI)) - 90.0f;
        float rawPitch = (float) -(Mth.atan2(diff.y, horizontal) * (180.0 / Math.PI));
        float currentYaw = player.getYRot();
        float currentPitch = player.getXRot();
        // Never wrap/clamp the running yaw (this mod's standing rotation rule) - add the wrapped difference.
        float targetYaw = currentYaw + Mth.wrapDegrees(rawYaw - currentYaw);
        float targetPitch = Mth.clamp(rawPitch, -90f, 90f);
        boolean alreadyAimed = Math.abs(targetYaw - currentYaw) <= ALREADY_AIMED_TOLERANCE_DEG
                && Math.abs(targetPitch - currentPitch) <= ALREADY_AIMED_TOLERANCE_DEG;
        long duration = cfg.isAutoI4Rotate() && !alreadyAimed ? cfg.getAutoI4RotationTimeMs() : 0L;
        currentShot = new Shot(target, prediction, aim, currentYaw, currentPitch, targetYaw, targetPitch, duration);
    }

    /** Rotate mode's camera turn - every render frame so it is as smooth as real mouse look. Sends nothing. */
    private static void frame() {
        Minecraft client = Minecraft.getInstance();
        Shot shot = currentShot;
        if (!wasRunning || completed || client.player == null || shot == null
                || !I4SensorsConfig.getInstance().isAutoI4Rotate()) {
            return;
        }
        double progress = progress(shot, System.currentTimeMillis());
        float eased = (float) easeInOutCubic(progress);
        client.player.setYRot(shot.startYaw + (shot.targetYaw - shot.startYaw) * eased);
        client.player.setXRot(shot.startPitch + (shot.targetPitch - shot.startPitch) * eased);
    }

    private static double progress(Shot shot, long now) {
        long elapsed = now - shot.startedAtMs;
        return shot.durationMs <= 0 ? 1.0 : Math.min(1.0, elapsed / (double) shot.durationMs);
    }

    /**
     * The shots, at the START of the client tick (registered after {@link #tick}), so the use goes out before the
     * tick's movement packet as a vanilla click does. The cadence keeps its rate on average: each click is due one
     * rolled interval after the previous one was DUE, not after it went out, so 7 CPS (143 ms) comes out as gaps of 3
     * and 2 ticks rather than a flat 3 (6.7 CPS); a backlog never exceeds one tick, so there is no burst.
     */
    private static void fire() {
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        TURN.tick(client.player); // first, always: a body turned for a No Rotate shot is given back the tick after
        if (!wasRunning || completed || client.player == null || client.gameMode == null) {
            return;
        }
        LocalPlayer player = client.player;
        long now = System.currentTimeMillis();
        Shot shot = currentShot;
        if (shot != null && shot.aimedClicks > 0) {
            // The aimed click went out: the shot (and the camera, or No Rotate's body, on its aim) is done only once its
            // arrow is seen, and only then does the next target's turn start.
            boolean seen = arrowLeft(client, player, shot);
            if (seen || shot.aimedClicks >= MAX_UNSEEN_AIMED_CLICKS) {
                if (!seen) {
                    LOGGER.info("[AutoI4] no arrow seen after {} aimed clicks at target #{} - moving on",
                            shot.aimedClicks, indexOf(shot.target));
                }
                currentShot = null;
                if (!shotQueue.isEmpty()) {
                    startShot(client, cfg, player, shotQueue.remove(0));
                }
                shot = currentShot;
            }
        }
        boolean settled = shot != null && (!cfg.isAutoI4Rotate() || progress(shot, now) >= 1.0);
        // Clicking only once the device has started, holding the bow, with no menu open.
        // His attack or hotbar key goes out later this tick, and vanilla never sends either after a use in one tick
        // (experimental GrimAC PacketOrderI): the shot waits a tick.
        if (sessionBaseCps <= 0 || com.killer560.hub.util.ModScreens.blocksAutomation(client) || !player.getMainHandItem().is(Items.BOW)
                || now < nextClickAtMs || com.killer560.hub.util.ActionGate.hisAttackOrSwapQueued(client)) {
            return;
        }
        if (shot == null && !cfg.isAutoI4Rotate()) {
            // No Rotate sends nothing without a shot, so it must not use up a cadence slot on one: the slot made the first
            // shot at the next light wait out up to a whole click interval.
            return;
        }
        if (shot != null && settled && !cfg.isAutoI4Rotate() && !fireNoRotate(client, player, shot)) {
            return; // the body was turned this tick; the shot goes out once a movement packet has carried it
        }
        double cps = Math.max(1.0, sessionBaseCps + (Math.random() * 2 - 1) * CPS_JITTER);
        nextClickAtMs = Math.max(nextClickAtMs, now - 50L) + Math.round(1000.0 / cps);
        if (shot != null && settled) {
            if (cfg.isAutoI4Rotate()) {
                player.setYRot(shot.targetYaw);
                player.setXRot(shot.targetPitch);
                // A block click unpaired on the server gets vanilla's block half first (util/RightClick).
                com.killer560.hub.util.RightClick.beforePlainUse(client, player, "[AutoI4] Shot");
                markAimed(client, shot);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                onFired(shot);
            }
            // The shot stays current (No Rotate marked it in fireNoRotate): the next one starts above, once its arrow is out.
        } else if (cfg.isAutoI4Rotate()) {
            // Mid-turn (or nothing to aim at yet): a plain click wherever the camera is pointing.
            com.killer560.hub.util.RightClick.beforePlainUse(client, player, "[AutoI4] Shot");
            client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        }
    }

    /** No Rotate's body turn (util/TurnFirst): the camera is held, the body turns, the shot goes out once a movement packet
     *  has reported the turn, and the body is given back the tick after. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();

    /**
     * No Rotate - the camera never moves. The BODY is turned to the aim point (camera held), and the shot goes out on a
     * later tick, once that tick's movement packet has carried the turn; false = turned, not shot yet. It used to send its
     * own extra rotation packet ahead of the use and put the view straight back, which is a second flying packet in the
     * tick: GrimAC AimDuplicateLook plus Post on the use that followed it (testkit 834, 2026-10-11).
     */
    private static boolean fireNoRotate(Minecraft client, LocalPlayer player, Shot shot) {
        Vec3 eye = player.getEyePosition();
        AABB spot = AABB.ofSize(shot.aimPoint, 0.1, 0.1, 0.1);
        if (!TURN.readyBox(player, spot, shot.aimPoint, eye.distanceTo(shot.aimPoint) + 1.0)) {
            return false;
        }
        com.killer560.hub.util.RightClick.beforePlainUse(client, player, "[AutoI4] Shot");
        markAimed(client, shot);
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        onFired(shot);
        return true;
    }

    /** An aimed click is about to go out for {@code shot}: on the first, note the arrows already there. */
    private static void markAimed(Minecraft client, Shot shot) {
        if (shot.arrowsBefore == null) {
            shot.arrowsBefore = new HashSet<>();
            for (Entity entity : client.level.entitiesForRendering()) {
                if (entity instanceof AbstractArrow) {
                    shot.arrowsBefore.add(entity.getId());
                }
            }
        }
        shot.aimedClicks++;
    }

    /**
     * True once an arrow that was not there at the shot's first aimed click is near his eye (a server tick of flight at
     * most), his or ownerless, and flying along the shot's aim. The Terminator's side arrows are 5 degrees out and an
     * arrow from a mid-turn click points elsewhere, so neither counts; the Machine Gun Shortbow's one arrow (and Rapid
     * Fire's) is the aim itself.
     */
    private static boolean arrowLeft(Minecraft client, LocalPlayer player, Shot shot) {
        Vec3 eye = player.getEyePosition();
        Vec3 want = shot.aimPoint.subtract(eye).normalize();
        double minDot = Math.cos(Math.toRadians(ARROW_DIRECTION_TOLERANCE_DEG));
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof AbstractArrow arrow) || shot.arrowsBefore.contains(entity.getId())) {
                continue;
            }
            Entity owner = arrow.getOwner();
            if ((owner != null && owner != player) || arrow.position().distanceToSqr(eye) > ARROW_SEEN_RANGE * ARROW_SEEN_RANGE) {
                continue;
            }
            Vec3 v = arrow.getDeltaMovement();
            if (v.lengthSqr() > 0.01 && v.normalize().dot(want) >= minDot) {
                if (shot.aimedClicks == 1) {
                    TerrorAim.noteShotArrows(newArrows(client, player, shot), I4SensorsConfig.getInstance().getAutoI4Weapon());
                }
                return true;
            }
        }
        return false;
    }

    /** New arrows of his near his eye since the shot's first aimed click: the arrows one shot fired (Hydra Strike's +2). */
    private static int newArrows(Minecraft client, LocalPlayer player, Shot shot) {
        Vec3 eye = player.getEyePosition();
        int n = 0;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof AbstractArrow arrow && !shot.arrowsBefore.contains(entity.getId())
                    && (arrow.getOwner() == null || arrow.getOwner() == player)
                    && arrow.position().distanceToSqr(eye) <= ARROW_SEEN_RANGE * ARROW_SEEN_RANGE) {
                n++;
            }
        }
        return n;
    }

    private static void onFired(Shot shot) {
        if (shot.target.equals(activeTarget) || (activeTarget != null && covers(shot.aimPoint, activeTarget))) {
            lastShotAtActiveMs = System.currentTimeMillis();
        }
    }

    /** The getPredictionTarget: prefer one of a horizontally adjacent pair of still-unhit blocks, avoid
     *  predicting the same block more than twice; {@code exclude} is 1.2.9's re-roll list. Counting the pick is
     *  {@link #choosePrediction}'s job, so a re-rolled draw does not count. */
    private static BlockPos predictNext(BlockPos lastLit, Set<BlockPos> exclude) {
        Minecraft client = Minecraft.getInstance();
        List<BlockPos> valid = I4SensorsFeature.DEV_BLOCKS.stream()
                .filter(pos -> !doneTargets.contains(pos) && !pos.equals(lastLit) && !exclude.contains(pos)
                        && I4SensorsFeature.blockId(client.level.getBlockState(pos)).equals("blue_terracotta"))
                .toList();
        if (valid.isEmpty()) {
            return null;
        }
        // Least-prefired spots first (continuous prefire cycles through every remaining spot instead of hammering one).
        int fewest = valid.stream().mapToInt(pos -> predictionCounts.getOrDefault(pos, 0)).min().getAsInt();
        List<BlockPos> candidates = valid.stream().filter(pos -> predictionCounts.getOrDefault(pos, 0) == fewest).toList();
        List<BlockPos> paired = candidates.stream().filter(a -> candidates.stream()
                .anyMatch(b -> a.getY() == b.getY() && Math.abs(a.getX() - b.getX()) == 2)).toList();
        List<BlockPos> pool = paired.isEmpty() ? candidates : paired;
        return pool.get((int) (Math.random() * pool.size()));
    }

    /** True if a Terminator shot at {@code aim} (one of the between-column aim points, at its row's aim height) also
     *  covers {@code pos}: x 67.5 covers columns 0-1 (x 68/66), x 65.5 covers columns 1-2 (x 66/64). */
    private static boolean covers(Vec3 aim, BlockPos pos) {
        int index = indexOf(pos);
        Weapon weapon = I4SensorsConfig.getInstance().getAutoI4Weapon();
        LocalPlayer player = Minecraft.getInstance().player;
        if (index >= 0 && terrorActive && player != null) {
            return (TerrorAim.hitMask(player.getEyePosition(), aim, TerrorAim.arrows(weapon, true)) & 1 << index) != 0;
        }
        if (index < 0 || weapon != Weapon.TERMINATOR) {
            return false;
        }
        int row = index / 3;
        int col = index % 3;
        if (Math.abs(aim.y - (131 - 2.0 * row)) > 0.01) {
            return false;
        }
        return (Math.abs(aim.x - 67.5) < 0.01 && col <= 1) || (Math.abs(aim.x - 65.5) < 0.01 && col >= 1);
    }

    private static boolean isLit(Minecraft client, BlockPos pos) {
        return I4SensorsFeature.blockId(client.level.getBlockState(pos)).equals("emerald_block");
    }

    private static int indexOf(BlockPos pos) {
        return pos == null ? -1 : I4SensorsFeature.DEV_BLOCKS.indexOf(pos);
    }

    private static double easeInOutCubic(double t) {
        return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
    }
}
