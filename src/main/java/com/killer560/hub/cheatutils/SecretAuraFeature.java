package com.killer560.hub.cheatutils;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.SecretSkulls;
import com.killer560.hub.secrets.SecretsFeature;
import com.killer560.hub.secrets.TicTacToeSecret;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Secret Aura - interacts (no rotation) with secret chests, levers and Wither Essence skulls in reach:
 * <ul>
 * <li>Candidates: CHEST / TRAPPED_CHEST, LEVER, and skulls that {@link SecretsFeature#isWitherEssence} or
 * {@link SecretsFeature#isRedstoneKey} confirms by skin profile id; and, once a key skull in reach has gone (picked up),
 * the room's REDSTONE_BLOCK once, to put the key on it (Place Redstone Key).
 * <li>Nearest candidate within range: chests, levers and skulls, all eye to the block's edge, at most the 4.5 box cap.
 * Every click also waits out ActionGate's 20-tick world-change settle.
 * <li>Click delay: a block must have been in range for the cooldown before its first click; a global cooldown also spaces
 * clicks. One retry after 1s if the click didn't take, then the block is done for the run.
 * <li>Done detection: chest open-ness &gt; 0, lever POWERED changed (incl. by a teammate), skull removed. Everything resets
 * on world change, leaving the dungeon or a live map reset (a new run, including every sim rebuild).
 * <li>Room skips via LiveMap's current room: Three Weirdos entirely; no levers in Water Board; nothing in
 * Water Board and no chest in Lower / Higher Blaze until the puzzle reads solved or failed on the tab list or its room is
 * cleared on the map. Ice Path / Ice Fill / Teleport Maze need room-relative coordinates, so they are skipped entirely.
 * <li>Tic Tac Toe: only the lever that opens the secret chest, and that chest only once the lever is down ({@link TicTacToeSecret}).
 * <li>Boss: nothing, unless "In Boss" is on - then ONLY the hardcoded F7 P3 levers (with a "Not Activated" stand above).
 * Never the six S2 Lights levers ({@code lightsdevice.LightsDeviceFeature}'s own), whatever either switch says.
 * <li>Never while a screen is open, while he sneaks himself (optional), or while holding a configured item.
 * <li>While an Auto Routes route runs, only on a node waiting for secrets ({@code RouteExecutor.secretAuraMayClick}).
 * <li>Never while Auto Clear is killing with no route running ({@code AutoClearFeature.holdsSecretClicks}).
 * </ul>
 * Click is the {@code SimonSaysFeature#sendNoRotateInteract} precedent: {@code gameMode.useItemOn} with a
 * synthetic {@link BlockHitResult}.
 */
public final class SecretAuraFeature {

    private static final long RETRY_AFTER_MS = 1000;
    private static final int MAX_ATTEMPTS = 2;

    private static final Set<String> SKIP_ROOMS = Set.of("Three Weirdos", "Teleport Maze", "Ice Path", "Ice Fill");
    private static final Set<String> NO_LEVER_ROOMS = Set.of("Water Board");
    /** Puzzle rooms whose chest is the puzzle's reward: no chest is clicked there until the puzzle is over. */
    private static final Set<String> CHESTS_AFTER_SOLVE_ROOMS = Set.of("Water Board", "Lower Blaze", "Higher Blaze");

    /**
     * The current room's puzzle is over: solved or failed on the tab list (Score Calculator's reading), or the room
     * cleared on the dungeon map. Anything else - open, not listed yet, Score Calculator off - counts as mid-solve.
     */
    public static boolean puzzleDone(String roomName) {
        char tab = com.killer560.hub.modules.Modules.installed("scorecalc")
                ? com.killer560.hub.scorecalc.ScoreCalculatorFeature.puzzleState(roomName) : 0;
        if (tab == '✔' || tab == '✖') {
            return true;
        }
        int idx = DungeonModel.currentRoomIndex();
        return idx >= 0 && DungeonModel.isRoomCleared(idx);
    }

    /**
     * A puzzle room whose reward chest is still locked. Water Board's unlocks with the last gate on its walkway, and Hypixel
     * checks that room off only once the chest is opened, so its gates are read; Auto Water Board opens it itself.
     */
    private static boolean rewardLocked(Minecraft client, String roomName) {
        return roomName != null && CHESTS_AFTER_SOLVE_ROOMS.contains(roomName) && !puzzleDone(roomName)
                && !("Water Board".equals(roomName) && !com.killer560.hub.autopuzzles.PuzzleHooks.waterChest.getAsBoolean()
                && com.killer560.hub.autopuzzles.WaterGates.open(client.level, DungeonModel.currentRoomClayAndRotation()));
    }

    private record Attempt(int count, long lastMs, Boolean leverPoweredAtClick) {
    }

    private static final Set<Long> done = new HashSet<>();
    private static final Map<Long, Long> firstSeenMs = new HashMap<>();
    /** The scan's "seen this tick" set, reused (client thread only). */
    private static final Set<Long> SEEN_NOW = new HashSet<>();
    private static final Map<Long, Attempt> attempts = new HashMap<>();
    /** Lever POWERED state when first observed - a change means it was flipped (by us or a teammate). */
    private static final Map<Long, Boolean> leverInitialState = new HashMap<>();
    private static long lastClickMs = 0;
    private static Long lastClickKey = null;
    private static int lastClickSeq = -1;
    /** {@code util/ChestWindows.count} as the last chest click went out: a chest window since then is its answer, shown
     *  or not (Auto Close Chest cancels the screen, so "a screen opened" never fires with it on). */
    private static int lastClickWindows = 0;
    /** Chests Hypixel answered "locked": tried again once he has walked out of reach of them. */
    private static final Set<Long> locked = new HashSet<>();
    /** Redstone Key skulls seen in reach this run; one that stops being a key skull has been picked up (by anyone). */
    private static final Set<Long> keySkullsSeen = new HashSet<>();
    /**
     * A Redstone Key has been picked up and not yet placed. Since Hypixel 0.18.4 the key is no longer an item: once
     * found, any player can put it on the room's redstone block (hypixelskyblock.minecraft.wiki, Redstone Key).
     */
    private static boolean keyFound = false;
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static int lastGeneration = 0;
    private static boolean wasActive = false;

    private SecretAuraFeature() {
    }

    // ---- logging only (no behavior reads these) ----
    private static final org.slf4j.Logger LOGGER = CheatUtils.LOGGER;
    /** The gate that held the whole aura last tick ("" = running), logged on change only. */
    private static String lastGateLogged = null;
    /** Per candidate block, the last reason code logged for it (logged again only when it changes). */
    private static final Map<Long, String> candReasonLogged = new HashMap<>();
    /** The last chosen target logged (logged again only when it changes). */
    private static long lastChosenLogged = Long.MIN_VALUE;
    private static String lastHeldKey;
    private static long lastHeldTick;
    private static String lastRoomLogged;
    private static boolean lastBossLogged;

    private static long tickNow() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    private static String fmt(double d) {
        return String.format(Locale.ROOT, "%.2f", d);
    }

    private static String xyz(BlockPos p) {
        return p.getX() + "," + p.getY() + "," + p.getZ();
    }

    /** One line when the gate holding the whole aura changes (never per tick). */
    private static void logGate(String gate, String detail) {
        String g = gate == null ? "" : gate;
        if (g.equals(lastGateLogged)) {
            return;
        }
        lastGateLogged = g;
        if (gate == null) {
            LOGGER.info("[SecretAura] active: {} tick={}", detail, tickNow());
        } else {
            LOGGER.info("[SecretAura] held: gate={} {} tick={}", gate, detail == null ? "" : detail, tickNow());
        }
    }

    /** A chosen target held back before its click; once per key per 20 ticks (BloodCampFeature.logRefusal model). */
    private static void logHeld(String key, String detail) {
        long now = tickNow();
        if (key.equals(lastHeldKey) && now - lastHeldTick < 20) {
            return;
        }
        lastHeldKey = key;
        lastHeldTick = now;
        LOGGER.info("[SecretAura] click held: {} tick={}", detail, now);
    }

    /** The target held back from its click for want of a look (turn or reach), and since which tick; see {@link #stuckTicks}. */
    private static long stuckKey = Long.MIN_VALUE;
    private static long stuckSince;
    private static long stuckLast = Long.MIN_VALUE / 2;

    private static void noteStuck(BlockPos pos) {
        long now = tickNow();
        if (pos.asLong() != stuckKey || now - stuckLast > 10) {
            stuckKey = pos.asLong();
            stuckSince = now;
        }
        stuckLast = now;
    }

    /**
     * Ticks the aura has held one in-reach target back for want of a look that reaches it (body turning, reach), 0 when it
     * is not.
     */
    public static long stuckTicks() {
        long now = tickNow();
        return now - stuckLast > 10 ? 0 : stuckLast - stuckSince;
    }

    /** A candidate's state, logged when its reason code changes. */
    private static void logCand(long key, String code, String kind, BlockPos pos, double distSq, String extra) {
        if (code.equals(candReasonLogged.get(key))) {
            return;
        }
        candReasonLogged.put(key, code);
        LOGGER.info("[SecretAura] candidate {}: kind={} pos={} distToBox={} {} tick={}", code, kind, xyz(pos),
                fmt(Math.sqrt(distSq)), extra, tickNow());
    }

    private static String blockLabel(Block block) {
        return block == Blocks.CHEST ? "chest" : block == Blocks.TRAPPED_CHEST ? "trappedChest"
                : block == Blocks.LEVER ? "lever" : block instanceof AbstractSkullBlock ? "skull" : "block";
    }

    /** Why classify() answered null for a chest, lever or skull (pure; for the log only). */
    private static String nullReason(Block block, boolean inBoss, boolean leversAllowed, boolean chestsAllowed) {
        if (inBoss) {
            return block == Blocks.LEVER ? "boss lever not clickable (not a P3 lever, owned by Lever Aura, lights lever, or no Not Activated stand)"
                    : "in boss: only P3 levers";
        }
        if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST) {
            return chestsAllowed ? "chest shut away until its lever is flicked" : "chests not allowed (option off or puzzle still open)";
        }
        if (block == Blocks.LEVER) {
            return leversAllowed ? "lights device or dummy lever, or opens no secret" : "levers not allowed (option off or no-lever room)";
        }
        return "skull is not essence or a loose Redstone Key (or that option is off)";
    }

    /**
     * The body turn for a secret the reported look does not reach (see util/TurnFirst); the camera never moves. Auto Secret's
     * held first warp (ClearExecutor.heldAtStart) turns nobody, so it is no foreign turn to wait out.
     */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst(() -> { },
            com.killer560.hub.livemap.autoclear.ClearExecutor::heldAtStart).zeroFlags();

    /** {@link #turnAhead} is asking: turn for the click, send and book nothing. */
    private static boolean lookOnly;

    /**
     * Auto Routes landed on a node that awaits a secret, or its route ended beside one. This aura ticks before the route,
     * so it would see either a tick late: the body turns in the landing's own tick and the click goes the next. Not with
     * keys held (those looks go by {@code PacketLook}). Client thread.
     */
    public static void turnAhead(Minecraft client) {
        aheadHits = false;
        if (!TURN.isTurned() && !mayTurnAhead(client)) {
            return;
        }
        lookOnly = true;
        try {
            tick(client);
        } finally {
            lookOnly = false;
        }
    }

    /** Whether this aura's turn is out (turned, not given back). */
    public static boolean turnOut() {
        return TURN.isTurned();
    }

    /** The last {@link #turnAhead} found its target on the look the body has already. */
    private static boolean aheadHits;
    /** {@link #clickOnLanding} is clicking: the sneak the landing warp left at the server counts as ours. */
    private static boolean onLanding;
    /** Clicks sent on the landing's own tick, ever - for the testkit. */
    private static int landingClicks;

    public static int landingClicks() {
        return landingClicks;
    }

    /**
     * Auto Routes' node began its wait this tick. Where the server has already heard a look that strikes the secret (the
     * landing's answer carried it, {@code RouteExecutor.secretLookInAnswer}) the click goes now; anywhere else the body
     * turns now and the click goes the next tick.
     */
    public static void clickOnLanding(Minecraft client) {
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        if (heard != null && !com.killer560.hub.util.PacketLook.keysHeld(client.player)
                && Math.abs(net.minecraft.util.Mth.wrapDegrees(heard[0] - client.player.getYRot())) < 0.01f
                && Math.abs(heard[1] - client.player.getXRot()) < 0.01f
                && com.killer560.hub.util.RightClick.heardFeet(client.player).distanceToSqr(client.player.position()) < 1.0E-6) {
            int before = lastClickSeq;
            onLanding = true;
            try {
                turnAhead(client);
                if (aheadHits) {
                    // The quiet tick after a position packet is for looks the server has not heard; the answer carried this one.
                    com.killer560.hub.util.ActionGate.expectSelfTeleport(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA, 0);
                    tick(client);
                }
            } finally {
                onLanding = false;
            }
            if (lastClickSeq != before) {
                landingClicks++;
                LOGGER.info("[SecretAura] clicked on the landing's own tick: its answer carried the look tick={}", tickNow());
                return;
            }
        }
        turnAhead(client);
    }

    /** The warp's crouch is still at the server under a click for the node he lands on, and that click can go through it. */
    private static boolean landingCrouch(Minecraft client) {
        return (onLanding || com.killer560.hub.modules.Modules.installed("autoroutes")
                && com.killer560.hub.autoroutes.RouteExecutor.onLandingAnswer())
                && client.player.getLastSentInput().shift() && client.player.isShiftKeyDown() && !client.options.keyShift.isDown();
    }

    private static boolean mayTurnAhead(Minecraft client) {
        return !com.killer560.hub.util.TurnFirst.anyTurnOut() && !com.killer560.hub.util.PacketLook.keysHeld(client.player)
                && !Activities.isRunning("ap3");
    }

    /** A click due this soon (a tick and its jitter) has its body turn sent now, so it goes the first tick it may. */
    private static final long SOON_MS = 75;

    /**
     * {@link #turnAhead} with the landing warp's sneak still the last input sent: this tick's input lets it up (nothing of
     * ours holds it under a click that is due), so the next tick's click is an unsneaked one from the standing eye. False
     * with his own sneak key down, or when a route's await keeps the sneak for this click.
     */
    private static boolean sneakEnds(Minecraft client) {
        return lookOnly && client.player.isShiftKeyDown() && !client.options.keyShift.isDown() && !(landingCrouch(client) && crouchClicks(client))
                && !(com.killer560.hub.modules.Modules.installed("autoroutes")
                && com.killer560.hub.autoroutes.RouteExecutor.sneakIsOurs());
    }

    static void tick(Minecraft client) {
        chestWatched = false;
        scan(client);
        if (!chestWatched && !lookOnly && !onLanding) {
            TURN.endWatch(client.player);
        }
    }

    /** This tick's {@link #watchHiddenChest} kept (or put) the look on a chest. */
    private static boolean chestWatched;
    /** The room's chest spots, read again every {@link #SPOTS_TICKS} ticks or in another room. */
    private static java.util.List<BlockPos> chestSpots = java.util.List.of();
    private static int chestSpotsRoom;
    private static long chestSpotsTick = Long.MIN_VALUE / 2;
    private static final int SPOTS_TICKS = 10;
    /** The chest looked at with nothing waiting for it, and for how many ticks so far. */
    private static BlockPos idleChest;
    private static int idleChestTicks;

    /**
     * Hypixel shows a secret chest only to a look pointed at it, and the route's own look (or his camera) can face away for
     * a whole wait. A chest in reach that is still air gets the BODY's look, camera untouched, until it shows: for as long
     * as a route node or Auto Secret waits here, else as long as a chest takes to appear.
     */
    private static void watchHiddenChest(Minecraft client, CheatUtilsConfig cfg, boolean routeWaits) {
        boolean waits = routeWaits || Activities.isRunning("autosecret");
        if (!cfg.isAuraChests() || cfg.auraSkipsTurn() && !waits || DungeonModel.isInBoss()
                || !TURN.isTurned() && !mayTurnAhead(client) || com.killer560.hub.util.PacketLook.keysHeld(client.player)
                || Activities.isRunning("ap3") || Activities.isRunning("autoroutes.mimic") || Activities.isRunning("autopuzzles")
                || com.killer560.hub.autoclear.ClearHooks.holdsSecretClicks.getAsBoolean()) {
            return;
        }
        boolean routes = com.killer560.hub.modules.Modules.installed("autoroutes");
        if (routes && !com.killer560.hub.autoroutes.RouteExecutor.secretAuraMayClick()
                || Activities.isRunning("mapwarps") && !com.killer560.hub.livemap.autoclear.ClearExecutor.heldAtStart()
                && !(lookOnly && routeWaits && com.killer560.hub.autoroutes.RouteExecutor.onLandingAnswer())) {
            return;
        }
        double range = CheatUtilsConfig.clickRange(cfg.getAuraRange());
        BlockPos at = chestSpot(client, range, routeWaits, pos -> client.level.getBlockState(pos).isAir());
        if (at == null) {
            idleChest = null;
            return;
        }
        if (chestsClosed(client)) {
            return;
        }
        if (!at.equals(idleChest)) {
            idleChest = at;
            idleChestTicks = 0;
            LOGGER.info("[SecretAura] chest at {} not shown yet: the body looks at it (waited for: {}) tick={}", xyz(at), waits, tickNow());
        }
        if (!waits && (lookOnly || ++idleChestTicks > com.killer560.hub.autosecret.SecretSpots.itemAppearTicks())) {
            return;
        }
        if (routes) {
            com.killer560.hub.autoroutes.RouteExecutor.handBackForAwait(client);
        }
        TURN.watch(client.player, client.level, at, range + 2.0, client.player.getEyePosition());
        chestWatched = true;
    }

    /** The nearest of the room's chest spots within {@code range}, not taken yet, that {@code which} wants; null when none. */
    private static BlockPos chestSpot(Minecraft client, double range, boolean waits, java.util.function.Predicate<BlockPos> which) {
        int room = DungeonModel.currentRoomIndex();
        long tick = com.killer560.hub.util.ActionGate.currentTick();
        if (room != chestSpotsRoom || tick - chestSpotsTick >= SPOTS_TICKS || waits && chestSpots.isEmpty()) {
            chestSpots = com.killer560.hub.autosecret.SecretSpots.chestSpots();
            chestSpotsRoom = room;
            chestSpotsTick = tick;
        }
        double best = range * range;
        BlockPos at = null;
        for (BlockPos pos : chestSpots) {
            double d = reachSq(client.player, client.player.position(), pos);
            if (d <= best && client.level.isLoaded(pos) && !isDone(pos) && which.test(pos)) {
                best = d;
                at = pos;
            }
        }
        return at;
    }

    /** A room whose chests the aura leaves alone, or keeps for after its puzzle. */
    private static boolean chestsClosed(Minecraft client) {
        RoomEntry entry = DungeonModel.currentRoomEntry();
        String name = entry == null ? null : entry.name;
        return name != null && SKIP_ROOMS.contains(name) || rewardLocked(client, name);
    }

    /** The nearest chest secret in reach this aura will click and has not yet, shown or still hidden; null when none. */
    public static BlockPos chestToCome(Minecraft client, java.util.function.Predicate<BlockPos> which) {
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        if (!cfg.isSecretAuraEnabled() || !cfg.isAuraChests() || DungeonModel.isInBoss()
                || com.killer560.hub.autoclear.ClearHooks.holdsSecretClicks.getAsBoolean()
                || heldItemPaused(cfg, client.player.getMainHandItem())) {
            return null;
        }
        BlockPos at = chestSpot(client, CheatUtilsConfig.clickRange(cfg.getAuraRange()), true, pos -> {
            BlockState b = client.level.getBlockState(pos);
            return (b.isAir() || b.getBlock() == Blocks.CHEST || b.getBlock() == Blocks.TRAPPED_CHEST)
                    && !attempts.containsKey(pos.asLong()) && which.test(pos);
        });
        return at == null || chestsClosed(client) ? null : at;
    }

    /** Whether {@code pos} is one of the room's chest spots {@link #chestToCome} last read. */
    public static boolean isChestSpot(BlockPos pos) {
        return chestSpots.contains(pos);
    }

    private static void scan(Minecraft client) {
        // First, always: a body turned for a click is held for it and given back the tick after, whatever gates below.
        if (!lookOnly && !onLanding) {
            TURN.tick(client.player);
        }
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        // A NEW RUN, not only a new world: the done-set is keyed by block position and a rebuilt room (the sim) puts its
        // secrets back on the same blocks. The live map's reset generation is the run boundary.
        int generation = DungeonModel.resetGeneration();
        if (RUN.newRun(client.level)) {
            lastGeneration = generation;
            reset("world change");
        } else if (generation != lastGeneration) {
            lastGeneration = generation;
            reset("map reset (new run)");
        }
        boolean inDungeon = DungeonState.isInDungeon();
        if (wasActive && !inDungeon && !DungeonRun.holding()) {
            reset("left dungeon");
        }
        wasActive = inDungeon;
        long now = com.killer560.hub.blink.BlinkCharge.nowMs();
        if (client.level != null && (!done.isEmpty() || !attempts.isEmpty() || !leverInitialState.isEmpty())) {
            // Runs even while a screen is open: a chest's GUI opening right after our click means it worked
            // (its lid open-ness can already be back to 0 by the time the GUI is closed again).
            if (lastClickKey != null && now - lastClickMs < 2000) {
                if (com.killer560.hub.util.ModScreens.blocksRoute(client)) {
                    markDone(lastClickKey, "screen opened after click");
                    lastClickKey = null;
                } else if (com.killer560.hub.util.ChestWindows.since(lastClickWindows)
                        || windowOpenedAtMs >= lastClickMs) {
                    markDone(lastClickKey, "chest window arrived after click");
                    lastClickKey = null;
                }
            }
            updateDone(client, now);
        }
        if (!locked.isEmpty() && client.player != null) {
            double far = CheatUtilsConfig.clickRange(cfg.getAuraRange()) + 2.0;
            Vec3 at = client.player.getEyePosition();
            locked.removeIf(key -> at.distanceToSqr(Vec3.atCenterOf(BlockPos.of(key))) > far * far && forget(key));
        }
        // In a dungeon only: whatever it found elsewhere is wiped by the reset entering a dungeon brings.
        if (inDungeon && client.level != null && client.player != null && cfg.isSecretAuraEnabled()) {
            watchKeys(client);
        }

        String gate = null;
        if (!cfg.isSecretAuraEnabled()) {
            gate = "disabled";
        } else if (client.level == null || client.player == null || client.gameMode == null) {
            gate = "no-player";
        } else if (!CheatUtils.isOnDungeonServer(client) && !inSim(client)) {
            // Or the dungeon sim: a singleplayer world, so getCurrentServer() is null.
            gate = "not on hypixel/p3sim/sim";
        } else if (!inDungeon) {
            gate = "not in dungeon";
        } else if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            gate = "a container screen is open";
        } else if (cfg.isAuraPauseWhileSneaking() && client.player.isShiftKeyDown() && !sneakEnds(client)
                && !crouchClicks(client)) {
            gate = "sneaking";
        } else if (heldItemPaused(cfg, client.player.getMainHandItem())) {
            gate = "holding paused item";
        }
        if (gate != null) {
            // Skip the room/boss lookups entirely while gated (incl. disabled).
            if (!gate.equals(lastGateLogged)) {
                logGate(gate, "holding paused item".equals(gate) && client.player != null
                        ? "held=" + CheatUtils.plainName(client.player.getMainHandItem()) : "");
            }
            if ("sneaking".equals(gate)) {
                // No click yet, but the landing's look stays on the chest until the sneak is up.
                watchHiddenChest(client, cfg, com.killer560.hub.modules.Modules.installed("autoroutes")
                        && com.killer560.hub.autoroutes.RouteExecutor.awaitsSecretClick());
            }
            return;
        }
        boolean inBoss = DungeonModel.isInBoss();
        RoomEntry room = inBoss ? null : DungeonModel.currentRoomEntry();
        String roomName = room == null ? null : room.name;
        if (!java.util.Objects.equals(roomName, lastRoomLogged) || inBoss != lastBossLogged) {
            LOGGER.info("[SecretAura] room: {} -> {} inBoss={} tick={}", lastRoomLogged, roomName, inBoss, tickNow());
            lastRoomLogged = roomName;
            lastBossLogged = inBoss;
        }
        if (gate == null && inBoss && !cfg.isAuraBossLevers()) {
            gate = "in boss (boss levers off)";
        }
        if (gate == null && roomName != null && SKIP_ROOMS.contains(roomName)) {
            gate = "skipped room"; // only ever tested for null: no per-tick concatenation
        }
        // Nothing in Water Board while the board is being solved.
        boolean puzzleOpen = rewardLocked(client, roomName);
        if (gate == null && puzzleOpen && "Water Board".equals(roomName)) {
            gate = "Water Board mid-solve";
        }
        if (gate != null) {
            if (!gate.equals(lastGateLogged)) {
                logGate(gate, "room=" + roomName + " inBoss=" + inBoss + " puzzleOpen=" + puzzleOpen);
            }
            return;
        }

        boolean leversAllowed = cfg.isAuraLevers() && (roomName == null || !NO_LEVER_ROOMS.contains(roomName));
        // The blaze rooms' chest waits for the puzzle too.
        boolean chestsAllowed = cfg.isAuraChests() && !puzzleOpen;
        Vec3 eye = sneakEnds(client) ? client.player.position().add(0,
                client.player.getEyeHeight(net.minecraft.world.entity.Pose.STANDING), 0) : client.player.getEyePosition();
        double range = CheatUtilsConfig.clickRange(cfg.getAuraRange());
        double rangeSq = range * range;
        double skullRange = CheatUtilsConfig.clickRange(cfg.getAuraSkullRange());
        double skullRangeSq = skullRange * skullRange;
        double capSq = CheatUtilsConfig.MEASURED_MAX_REACH * CheatUtilsConfig.MEASURED_MAX_REACH;
        double maxRange = Math.max(range, cfg.getAuraSkullRange());
        BlockPos min = BlockPos.containing(eye.x - maxRange, eye.y - maxRange, eye.z - maxRange);
        BlockPos max = BlockPos.containing(eye.x + maxRange, eye.y + maxRange, eye.z + maxRange);
        if (!"".equals(lastGateLogged)) {
            logGate(null, "room=" + roomName + " inBoss=" + inBoss + " levers=" + leversAllowed + " chests=" + chestsAllowed
                    + " essence=" + cfg.isAuraEssence() + " key=" + cfg.isAuraRedstoneKey() + " range=" + fmt(range)
                    + " skullRange=" + fmt(cfg.getAuraSkullRange()) + " cap=" + fmt(CheatUtilsConfig.MEASURED_MAX_REACH)
                    + " cooldownMs=" + cfg.getAuraCooldownMs() + " keyFound=" + keyFound);
        }

        BlockPos bestPos = null;
        String bestKind = null;
        double bestDist = Double.MAX_VALUE;
        // The nearest one still in its in-range wait that is due by the next tick.
        BlockPos soonPos = null;
        String soonKind = null;
        double soonDist = Double.MAX_VALUE;
        Set<Long> seenNow = SEEN_NOW;
        seenNow.clear();
        // A route node standing on its await for this very click, or Auto Secret holding the next trip for it: no in-range
        // wait before the first click.
        boolean routeWaits = com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.RouteExecutor.awaitsSecretClick();
        // A boss lever while an AP3 route runs has no time for the click delay (it is in reach for about three ticks);
        // ActionGate's one interaction a tick and the attempt retry still pace it.
        boolean ap3Running = inBoss && Activities.isRunning("ap3");
        // Ask each chunk section under the cube whether it can hold anything classify() answers for; one that cannot is
        // skipped, so the pick (and its tie-break) is unchanged while ~1,300 block reads a tick become a few palette checks.
        ScanCube cube = new ScanCube(client.level, min, max);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            // The block first: done.contains boxes the key (a Long per block of the cube, ~33 KB a tick)
            BlockState state = cube.candidate(pos, done);
            if (state == null) {
                continue;
            }
            long key = pos.asLong();
            String kind = classify(client, cfg, pos, state, roomName, inBoss, leversAllowed, chestsAllowed);
            if (kind == null) {
                if (state.getBlock() != Blocks.REDSTONE_BLOCK) {
                    double d2 = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
                    if (d2 <= capSq) { // only ones near enough to matter
                        logCand(key, "skipped", blockLabel(state.getBlock()), pos, d2,
                                nullReason(state.getBlock(), inBoss, leversAllowed, chestsAllowed));
                    }
                }
                continue;
            }
            if (state.getBlock() == Blocks.LEVER && !inBoss) {
                leverInitialState.putIfAbsent(key, state.getValue(LeverBlock.POWERED));
            }
            // To the block's nearest point, not its center - the measure the server uses (BlockHits.boxDistanceSq).
            double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
            if ("essence".equals(kind) || "redstoneKey".equals(kind) || "redstoneNode".equals(kind)) {
                // A skull goes by the block's edge like every other secret (Skull Range), never past the cap every click has.
                if (distSq > skullRangeSq || "essence".equals(kind) && !SecretSkulls.essenceTakesFrom(client.player.position(), pos)) { // Skull Range is capped at MEASURED_MAX_REACH by its setter
                    if (distSq <= capSq * 2.0) {
                        logCand(key, "outOfRange", kind, pos, distSq, "skull edge limit=" + fmt(cfg.getAuraSkullRange())
                                + " boxCap=" + fmt(CheatUtilsConfig.MEASURED_MAX_REACH));
                    }
                    continue;
                }
            } else if (distSq > rangeSq) {
                if (distSq <= capSq * 2.0) {
                    logCand(key, "outOfRange", kind, pos, distSq, "range=" + fmt(range));
                }
                continue;
            }
            seenNow.add(key);
            long first = firstSeenMs.computeIfAbsent(key, k -> now);
            boolean waiting = false;
            if (!routeWaits && !(ap3Running && "bossLever".equals(kind)) && now - first < cfg.getAuraCooldownMs()
                    && !com.killer560.hub.autopuzzles.PuzzleHooks.awaitsChest.test(pos)) {
                logCand(key, "inRangeWaitingClickDelay", kind, pos, distSq, "inRangeMs=" + (now - first)
                        + " needMs=" + cfg.getAuraCooldownMs());
                if (lookOnly || now - first + SOON_MS < cfg.getAuraCooldownMs()) {
                    continue;
                }
                waiting = true;
            }
            Attempt a = attempts.get(key);
            if (a != null && now - a.lastMs() < RETRY_AFTER_MS) {
                logCand(key, "retryWait" + a.count(), kind, pos, distSq, "attempts=" + a.count() + " sinceClickMs="
                        + (now - a.lastMs()) + " retryAfterMs=" + RETRY_AFTER_MS);
                continue;
            }
            if (com.killer560.hub.util.RightClick.leverAnswerDue(pos, state)) {
                logCand(key, "leverAnswerDue", kind, pos, distSq, "just clicked, not by this aura");
                continue;
            }
            if (com.killer560.hub.crushers.CrusherField.sightBlocked(eye, net.minecraft.world.phys.Vec3.atCenterOf(pos))) {
                logCand(key, "behindCrusher", kind, pos, distSq, "a crusher is between the eye and it");
                continue;
            }
            if (waiting) {
                if (distSq < soonDist) {
                    soonDist = distSq;
                    soonPos = pos.immutable();
                    soonKind = kind;
                }
                continue;
            }
            logCand(key, a == null ? "eligible" : "eligibleRetry" + a.count(), kind, pos, distSq,
                    a == null ? "attempts=0" : "attempts=" + a.count());
            if (distSq < bestDist) {
                bestDist = distSq;
                bestPos = pos.immutable();
                bestKind = kind;
            }
        }
        firstSeenMs.keySet().retainAll(seenNow);

        // Turn only, this tick: the click itself still waits out his delay.
        boolean ahead = false;
        if (bestPos == null && soonPos != null && !cfg.auraSkipsTurn() && mayTurnAhead(client)) {
            bestPos = soonPos;
            bestKind = soonKind;
            bestDist = soonDist;
            ahead = true;
        }
        if (bestPos == null) {
            if (lastChosenLogged != Long.MIN_VALUE) {
                lastChosenLogged = Long.MIN_VALUE;
                LOGGER.info("[SecretAura] no target: nothing eligible in reach tick={}", tickNow());
            }
            watchHiddenChest(client, cfg, routeWaits);
            return;
        }
        chestWatched = routeWaits; // shown now: the look is on it for the click, which may still wait out its cooldown
        if (bestPos.asLong() != lastChosenLogged) {
            lastChosenLogged = bestPos.asLong();
            Attempt pa = attempts.get(lastChosenLogged);
            LOGGER.info("[SecretAura] chosen: kind={} pos={} distToBox={} attempts={} room={} tick={}", bestKind,
                    xyz(bestPos), fmt(Math.sqrt(bestDist)), pa == null ? 0 : pa.count(), roomName, tickNow());
        }
        if (now - lastClickMs < cfg.getAuraCooldownMs() && !(ap3Running && "bossLever".equals(bestKind))) {
            logHeld("cooldown", "global click cooldown: sinceLastClickMs=" + (now - lastClickMs) + " cooldownMs="
                    + cfg.getAuraCooldownMs() + " target=" + bestKind + "@" + xyz(bestPos));
            if (lookOnly || now - lastClickMs + SOON_MS < cfg.getAuraCooldownMs() || cfg.auraSkipsTurn()
                    || !mayTurnAhead(client)) {
                return;
            }
            ahead = true;
        }
        // Stands down while the interactive map is traveling (isBusy() covers the whole trip): this aura grabs whatever
        // secret comes into range, so etherwarping across a room would leave a route half done. Placed here so the
        // bookkeeping above still runs. A trip held at its start (Auto Secret's last-node wait) has not moved him, so
        // it does not stand down.
        if (Activities.isRunning("mapwarps") && !com.killer560.hub.livemap.autoclear.ClearExecutor.heldAtStart()
                && !(lookOnly && routeWaits && com.killer560.hub.autoroutes.RouteExecutor.onLandingAnswer())) {
            logHeld("mapTravel", "interactive map trip running target=" + bestKind + "@" + xyz(bestPos));
            return;
        }
        // Nor while Auto Routes' Kill Mimic is at work: it aims the camera straight down and the aura's turn would move it.
        if (Activities.isRunning("autoroutes.mimic")) {
            logHeld("mimic", "Kill Mimic is busy target=" + bestKind + "@" + xyz(bestPos));
            return;
        }
        // Nor while Auto Routes runs, except on a node waiting for secrets. Every click of this aura goes through here and
        // nothing is turned or booked as attempted before it, so a held-back secret is picked again on the await node.
        if (com.killer560.hub.modules.Modules.installed("autoroutes") && !com.killer560.hub.autoroutes.RouteExecutor.secretAuraMayClick()) {
            logHeld("route", "Auto Routes running and not on a secret-await node target=" + bestKind + "@" + xyz(bestPos));
            return;
        }
        // Nor while Auto Clear kills: a secret taken then is one the room's route later waits for.
        if (com.killer560.hub.autoclear.ClearHooks.holdsSecretClicks.getAsBoolean()) {
            logHeld("autoClear", "Auto Clear is killing mobs (no route running) target=" + bestKind + "@" + xyz(bestPos));
            return;
        }
        // A Shadow Assassin leap (util/ShadowAssassinLeap) leaves the secret outside the client's world border, so vanilla
        // would refuse the click. Held with nothing booked until the border lifts; past HOLD_MAX_MS the click goes anyway
        // (refused, and counted against MAX_ATTEMPTS).
        if (holdForBorder(client, bestPos, bestKind, now)) {
            return;
        }
        // Shared one-interaction-per-tick gate. Must sit above the attempt/cooldown bookkeeping below so a refused
        // tick costs nothing - the same (nearest) secret is simply re-picked next tick.
        if (!lookOnly && !com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA)) {
            logHeld("actionGate", "ActionGate refused SECRET_AURA (another actor this tick or world-change settle) target="
                    + bestKind + "@" + xyz(bestPos));
            if ("bossLever".equals(bestKind)) {
                com.killer560.hub.leveraura.LeverAuraFeature.noteLeverHeld();
            }
            return;
        }
        // A secret the look the server was told about does not reach is clicked with the BODY turned to it: turned this
        // tick, clicked next tick once the movement packet has reported it, given back the tick after (else GrimAC
        // RotationPlace). The Redstone Key's node is struck only on a face open to AIR; every other secret on the face the
        // eye-to-center ray meets.
        boolean node = "redstoneNode".equals(bestKind);
        BlockHitResult hit = node
                ? com.killer560.hub.util.BlockHits.exposedSurface(client.level, bestPos, eye)
                : com.killer560.hub.util.BlockHits.surface(client.level, bestPos, eye);
        if (node && hit == null) {
            logHeld("noFace", "Redstone block has no face open to air from here pos=" + xyz(bestPos));
            com.killer560.hub.util.ActionGate.unclaim(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA);
            return; // no exposed face from here: never click a face against another block
        }
        // The click's look must also enter the block's full cube within the interaction range (TurnFirst.readyBlock). The
        // aim at the middle can miss that while the box is in reach, so then the ray that enters soonest (BlockHits.best),
        // or nothing turned while even that is beyond.
        double reachCap = CheatUtilsConfig.clickRange(client.player.blockInteractionRange());
        if (!node && hit != null && com.killer560.hub.util.BlockHits.entry(bestPos, eye, hit) > reachCap) {
            hit = com.killer560.hub.util.BlockHits.best(client.level, bestPos, eye);
            if (hit == null || com.killer560.hub.util.BlockHits.entry(bestPos, eye, hit) > reachCap) {
                noteStuck(bestPos);
                logHeld("entry", "no look enters the block within " + fmt(reachCap) + " target=" + bestKind + "@" + xyz(bestPos));
                com.killer560.hub.util.ActionGate.unclaim(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA);
                return;
            }
        }
        if (!cfg.auraSkipsTurn() && com.killer560.hub.modules.Modules.installed("autoroutes")) {
            // The route's own camera hold is over while it waits for this click: given back now, not waited out as a stranger's.
            com.killer560.hub.autoroutes.RouteExecutor.handBackForAwait(client);
        }
        if (lookOnly || ahead) {
            if (hit != null && !cfg.auraSkipsTurn()) {
                aheadHits = TURN.turnAhead(client.player, client.level, bestPos, hit.getLocation(), Math.sqrt(bestDist) + 2.0,
                        eye) && eye.equals(client.player.getEyePosition());
            }
            if (ahead && !TURN.isTurned()) {
                // Nothing moved: the tick is another actor's.
                com.killer560.hub.util.ActionGate.unclaim(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA);
            }
            return;
        }
        // No Rotate (cheat, flags Grim): no turn at all, the click goes on the look the server already has.
        if (hit != null && !cfg.auraSkipsTurn() && !TURN.readyBlock(client.player, client.level, bestPos, hit.getLocation(),
                Math.sqrt(bestDist) + 2.0)) {
            noteStuck(bestPos);
            logHeld("turn", "body turning first (reported look does not reach) target=" + bestKind + "@" + xyz(bestPos)
                    + " yaw=" + fmt(client.player.getYRot()) + " pitch=" + fmt(client.player.getXRot()));
            if (TURN.clickHeld()) {
                // A held click moved no look and sent nothing: the tick goes to the next actor (Breaker Aura).
                com.killer560.hub.util.ActionGate.unclaim(com.killer560.hub.util.ActionGate.Actor.SECRET_AURA);
            }
            if ("bossLever".equals(bestKind)) {
                com.killer560.hub.leveraura.LeverAuraFeature.noteLeverHeld();
            }
            return;
        }
        // A skull or the key's redstone block is no vanilla interaction, so Hypixel fires the held item's right click
        // ability on it (with the Aspect of the Void, Instant Transmission). A chest or lever takes the click with any
        // item: it leaves the hand only when that gets the use behind it out sooner, and on the room's last one.
        boolean skull = skullClick(bestKind);
        boolean swaps = skull || routeWaits && swapsForClick(client)
                && (com.killer560.hub.autoroutes.RouteExecutor.isRunning() || seenNow.size() <= 1);
        int safeSlot = swaps ? safeClickSlot(client.player) : -1;
        boolean swapFlags = safeSlot >= 0 && safeSlot != client.player.getInventory().getSelectedSlot()
                && com.killer560.hub.util.HotbarSelect.swapWouldFlag();
        if (swapFlags && !skull) {
            safeSlot = -1;
        } else if (swapFlags) {
            logHeld("swapOrder", "the swap off the held item would follow "
                    + com.killer560.hub.util.HotbarSelect.orderConflict() + " this tick (GrimAC PacketOrderE) target="
                    + bestKind + "@" + xyz(bestPos));
            return;
        }
        stuckLast = Long.MIN_VALUE / 2;
        long key = bestPos.asLong();
        Attempt prev = attempts.get(key);
        int count = prev == null ? 1 : prev.count() + 1;
        BlockState state = client.level.getBlockState(bestPos);
        Boolean powered = state.getBlock() == Blocks.LEVER ? state.getValue(LeverBlock.POWERED) : null;
        attempts.put(key, new Attempt(count, now, powered));
        lastClickMs = now;
        lastClickKey = "chest".equals(bestKind) ? key : null;
        lastClickWindows = com.killer560.hub.util.ChestWindows.count();

        // A SURFACE hit (the one found above for the turn), never a point inside the block: GrimAC draws PositionPlace
        // for a hit no raycast could produce. See BlockHits.
        if (hit == null) {
            LOGGER.info("[SecretAura] click skipped: no outline to strike kind={} pos={} attempt={} tick={}", bestKind,
                    xyz(bestPos), count, tickNow());
            return; // no outline to strike; skipping beats sending an impossible hit
        }
        if (safeSlot >= 0) {
            com.killer560.hub.util.HotbarSelect.select(client, client.player, safeSlot);
        }
        com.killer560.hub.util.ActionGate.holdHisUse(client);
        int windowsBefore = lastClickWindows;
        net.minecraft.world.InteractionResult result = client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        chestWatched = true; // this tick's packet still reports the look it went with
        lastClickSeq = com.killer560.hub.util.RightClick.lastUseOnSequence();
        LOGGER.info("[SecretAura] click sent: kind={} pos={} face={} hit={},{},{} distToBox={} attempt={}/{} lever={} held={} swing={} sneak={} feet={} ping={} norotate={} cooldownMs={} routeAwait={} tick={}",
                bestKind, xyz(bestPos), hit.getDirection(), fmt(hit.getLocation().x), fmt(hit.getLocation().y),
                fmt(hit.getLocation().z), fmt(Math.sqrt(bestDist)), count, MAX_ATTEMPTS, powered,
                CheatUtils.plainName(client.player.getMainHandItem()), cfg.isAuraSwing(), client.player.getLastSentInput().shift(),
                client.player.position(), ping(client), cfg.auraSkipsTurn(), cfg.getAuraCooldownMs(), routeWaits, tickNow());
        if ("chest".equals(bestKind)) {
            com.killer560.hub.util.ChestWindows.armAutomation(client, bestPos, windowsBefore);
        }
        if (result == net.minecraft.world.InteractionResult.FAIL) {
            LOGGER.info("[SecretAura] Click on the {} at {} refused client-side (attempt {}/{}{})", bestKind,
                    bestPos.toShortString(), count, MAX_ATTEMPTS, com.killer560.hub.util.ShadowAssassinLeap.refuses(client,
                            bestPos) ? ", outside the world border - " + com.killer560.hub.util.ShadowAssassinLeap.describe(client)
                            : "");
        }
        if ("redstoneNode".equals(bestKind)) {
            keyFound = false; // one key, one redstone block
            LOGGER.info("[SecretAura] Redstone Key placing click sent on {} (keyFound cleared) tick={}", xyz(bestPos), tickNow());
        }
        if (cfg.isAuraSwing()) {
            com.killer560.hub.compat.McCompat.swingUse(client.player);
        }
    }

    /** For the click line a bug report carries: the tab list's latency, -1 when unlisted. */
    private static int ping(Minecraft client) {
        var info = client.getConnection() == null ? null : client.getConnection().getPlayerInfo(client.player.getUUID());
        return info == null ? -1 : info.getLatency();
    }

    /** Clicks Hypixel answers with the held item's ability too: wither essence, the Redstone Key's skull, its block. */
    private static boolean skullClick(String kind) {
        return "essence".equals(kind) || "redstoneKey".equals(kind) || "redstoneNode".equals(kind);
    }

    /** The slot such a click goes from: the Dungeon Breaker, else an empty slot, else -1 (the click stays on the held item). */
    private static int safeClickSlot(net.minecraft.client.player.LocalPlayer player) {
        int slot = com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlotById(player,
                com.killer560.hub.autoroutes.ItemIdentity.BREAKER_ID);
        return slot >= 0 ? slot : com.killer560.hub.autoroutes.ItemIdentity.findEmptyHotbarSlot(player);
    }

    /** Every block {@link #classify} can answer for. A superset is fine; missing one would hide a secret. */
    private static boolean mayClassify(BlockState state) {
        Block block = state.getBlock();
        return block == Blocks.LEVER || block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST
                || block instanceof AbstractSkullBlock || block == Blocks.REDSTONE_BLOCK;
    }

    /** A scan cube's section prefilter plus the block-first, done-set-last skip shared by both scans. */
    private static final class ScanCube {
        private final net.minecraft.world.level.Level level;
        private final int sx0;
        private final int sy0;
        private final int sz0;
        private final int nsy;
        private final int nsz;
        private final boolean[] sectionMay;

        ScanCube(net.minecraft.world.level.Level level, BlockPos min, BlockPos max) {
            this.level = level;
            sx0 = min.getX() >> 4;
            sy0 = min.getY() >> 4;
            sz0 = min.getZ() >> 4;
            nsy = (max.getY() >> 4) - sy0 + 1;
            nsz = (max.getZ() >> 4) - sz0 + 1;
            sectionMay = sectionsThatMayHold(level, sx0, sy0, sz0, (max.getX() >> 4) - sx0 + 1, nsy, nsz);
        }

        /** The block at pos, or null when its section cannot hold one, classify never answers for it, or it is done. */
        BlockState candidate(BlockPos pos, Set<Long> done) {
            if (!sectionMay[(((pos.getX() >> 4) - sx0) * nsy + ((pos.getY() >> 4) - sy0)) * nsz + ((pos.getZ() >> 4) - sz0)]) {
                return null;
            }
            BlockState state = level.getBlockState(pos);
            return mayClassify(state) && !done.contains(pos.asLong()) ? state : null;
        }
    }

    /**
     * Per chunk section of the scan cube (x-major, then y, then z), whether it may hold a block {@link #classify}
     * answers for. False only when that is certain: the chunk is loaded and the section is missing (outside the
     * build height, read as void air), all air, or its palette has none of {@link #mayClassify}'s blocks. Anything
     * else (a chunk the client does not have) stays true and is read block by block as before.
     */
    private static boolean[] sectionsThatMayHold(net.minecraft.world.level.Level level, int sx0, int sy0, int sz0,
                                                 int nsx, int nsy, int nsz) {
        boolean[] may = new boolean[nsx * nsy * nsz];
        for (int ix = 0; ix < nsx; ix++) {
            for (int iz = 0; iz < nsz; iz++) {
                net.minecraft.world.level.chunk.LevelChunk lc = fullChunk(level, sx0 + ix, sz0 + iz);
                for (int iy = 0; iy < nsy; iy++) {
                    int idx = (ix * nsy + iy) * nsz + iz;
                    if (lc == null) {
                        may[idx] = true;
                        continue;
                    }
                    int si = lc.getSectionIndexFromSectionY(sy0 + iy);
                    var sections = lc.getSections();
                    if (si < 0 || si >= sections.length) {
                        may[idx] = false; // outside the build height: void air, which classify never answers for
                        continue;
                    }
                    var section = sections[si];
                    may[idx] = section != null && !section.hasOnlyAir() && section.maybeHas(SecretAuraFeature::mayClassify);
                }
            }
        }
        return may;
    }

    /** The fully loaded chunk at (cx, cz), or null when the client does not have it. */
    private static net.minecraft.world.level.chunk.LevelChunk fullChunk(net.minecraft.world.level.Level level, int cx, int cz) {
        try {
            return level.getChunk(cx, cz, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false)
                    instanceof net.minecraft.world.level.chunk.LevelChunk lc ? lc : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** @return "chest"/"lever"/"essence"/"redstoneKey"/"redstoneNode"/"bossLever" when the aura may click it, else null. */
    private static String classify(Minecraft client, CheatUtilsConfig cfg, BlockPos pos, BlockState state, String roomName,
                                   boolean inBoss, boolean leversAllowed, boolean chestsAllowed) {
        Block block = state.getBlock();
        // The Lights Device's levers, in boss or not (a missed boss latch would read them as room levers).
        if (block == Blocks.LEVER && DungeonState.isF7OrM7() && com.killer560.hub.dungeon.LightsLevers.has(pos)) {
            return null;
        }
        if (inBoss) {
            return block == Blocks.LEVER && isBossLeverClickable(client, pos, state) ? "bossLever" : null;
        }
        if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST) {
            return chestsAllowed && !TicTacToeSecret.isShut(pos) ? "chest" : null;
        }
        if (block == Blocks.LEVER) {
            // A dummy lever (Red Blue's two in the cage nook) is never a secret.
            return leversAllowed && !com.killer560.hub.secrets.DummyLevers.isDummy(pos) && TicTacToeSecret.mayFlick(roomName, pos)
                    ? "lever" : null;
        }
        if (block instanceof AbstractSkullBlock) {
            // Hypixel's essence skull profile, in the sim too (SimSecrets places the same skull).
            if (cfg.isAuraEssence() && SecretsFeature.isWitherEssence(client.level, pos)) {
                return "essence";
            }
            // The Redstone Key's skull is clicked too, at the same skull range.
            return cfg.isAuraRedstoneKey() && isLooseKey(client, pos) ? "redstoneKey" : null;
        }
        // The key's target: the room's redstone block, only with a key found and not yet placed, and never with a block in
        // hand (that click would place it).
        if (block == Blocks.REDSTONE_BLOCK && keyFound && cfg.isAuraPlaceRedstoneKey()
                && !(client.player.getMainHandItem().getItem() instanceof net.minecraft.world.item.BlockItem)
                && com.killer560.hub.util.BlockHits.exposedSurface(client.level, pos, client.player.getEyePosition()) != null) {
            return "redstoneNode";
        }
        return null;
    }

    /** How far a Redstone Key skull is watched for being picked up, eye to skull center. */
    static final double KEY_WATCH_RANGE = 10.0;

    /**
     * The key counts as found when a key skull within {@link #KEY_WATCH_RANGE} of the eye goes - picked up by him or by
     * anyone. Skulls are block entities, so the chunks around him are asked for theirs rather than every block in a
     * 21-block cube. One that leaves the range while still there is forgotten.
     */
    /** {@code Vec3.atCenterOf(p).distanceToSqr(eye)} without the Vec3: the same subtractions and sum. */
    private static double centreDistSq(BlockPos p, Vec3 eye) {
        double dx = eye.x - (p.getX() + 0.5);
        double dy = eye.y - (p.getY() + 0.5);
        double dz = eye.z - (p.getZ() + 0.5);
        return dx * dx + dy * dy + dz * dz;
    }

    private static void watchKeys(Minecraft client) {
        Vec3 eye = client.player.getEyePosition();
        double r2 = KEY_WATCH_RANGE * KEY_WATCH_RANGE;
        var it = keySkullsSeen.iterator();
        while (it.hasNext()) {
            BlockPos p = BlockPos.of(it.next());
            if (centreDistSq(p, eye) > r2) {
                it.remove();
                LOGGER.info("[SecretAura] Redstone Key skull left watch range (forgotten): pos={} dist={} tick={}", xyz(p),
                        fmt(Math.sqrt(centreDistSq(p, eye))), tickNow());
            } else if (client.level.isLoaded(p) && !SecretsFeature.isRedstoneKey(client.level, p)) {
                it.remove();
                keyFound = true; // the skull went: the key was picked up
                LOGGER.info("[SecretAura] Redstone Key found: skull at {} gone (picked up) dist={} tick={}", xyz(p),
                        fmt(Math.sqrt(centreDistSq(p, eye))), tickNow());
            }
        }
        int r = (int) Math.ceil(KEY_WATCH_RANGE);
        for (int cx = ((int) Math.floor(eye.x) - r) >> 4; cx <= ((int) Math.floor(eye.x) + r) >> 4; cx++) {
            for (int cz = ((int) Math.floor(eye.z) - r) >> 4; cz <= ((int) Math.floor(eye.z) + r) >> 4; cz++) {
                net.minecraft.world.level.chunk.LevelChunk lc = fullChunk(client.level, cx, cz);
                if (lc == null) {
                    continue;
                }
                for (BlockPos p : lc.getBlockEntities().keySet()) {
                    if (centreDistSq(p, eye) <= r2 && isLooseKey(client, p)) {
                        if (keySkullsSeen.add(p.asLong())) {
                            LOGGER.info("[SecretAura] Redstone Key skull watched: pos={} dist={} tick={}", xyz(p),
                                    fmt(Math.sqrt(centreDistSq(p, eye))), tickNow());
                        }
                    }
                }
            }
        }
    }

    /**
     * A Redstone Key skull still to be picked up - not one already PLACED on its redstone block, which the aura would
     * otherwise pick straight back up.
     */
    private static boolean isLooseKey(Minecraft client, BlockPos pos) {
        return SecretsFeature.isRedstoneKey(client.level, pos)
                && client.level.getBlockState(pos.below()).getBlock() != Blocks.REDSTONE_BLOCK;
    }

    /** A boss block: P3 lever with a "Not Activated" stand above (the Lights levers never reach here). */
    public static boolean isBossLeverClickable(Minecraft client, BlockPos pos, BlockState state) {
        // In Boss's own lever clicking owns every P3 lever while its P3 Levers option is on: never double-click them.
        if (com.killer560.hub.leveraura.LeverAuraFeature.owns(pos) || !com.killer560.hub.leveraura.LeverAuraFeature.isP3Lever(pos)) {
            return false;
        }
        Vec3 above = Vec3.atCenterOf(pos.above());
        AABB box = new AABB(above, above).inflate(1.5);
        return !client.level.getEntitiesOfClass(ArmorStand.class, box,
                s -> s.getDisplayName() != null && "Not Activated".equals(s.getDisplayName().getString())).isEmpty();
    }

    private static void updateDone(Minecraft client, long now) {
        for (Map.Entry<Long, Boolean> e : leverInitialState.entrySet()) {
            if (done.contains(e.getKey())) {
                continue;
            }
            BlockPos pos = BlockPos.of(e.getKey());
            BlockState st = client.level.getBlockState(pos);
            if (st.getBlock() != Blocks.LEVER || !st.getValue(LeverBlock.POWERED).equals(e.getValue())) {
                markDone(e.getKey(), "lever flipped");
            }
        }
        for (Map.Entry<Long, Attempt> e : attempts.entrySet()) {
            long key = e.getKey();
            if (done.contains(key)) {
                continue;
            }
            BlockPos pos = BlockPos.of(key);
            BlockState st = client.level.getBlockState(pos);
            Attempt a = e.getValue();
            if (com.killer560.hub.util.ChestWindows.lidOpen(client.level, pos)) {
                markDone(key, "chest opened");
            } else if (a.leverPoweredAtClick() != null && (st.getBlock() != Blocks.LEVER
                    || !st.getValue(LeverBlock.POWERED).equals(a.leverPoweredAtClick()))) {
                markDone(key, "lever flipped");
            } else if (a.leverPoweredAtClick() == null && !(st.getBlock() instanceof AbstractSkullBlock)
                    && st.getBlock() != Blocks.CHEST && st.getBlock() != Blocks.TRAPPED_CHEST) {
                markDone(key, "block gone");
            } else if (a.count() >= MAX_ATTEMPTS && now - a.lastMs() >= RETRY_AFTER_MS) {
                markDone(key, "gave up after " + a.count() + " attempts");
            }
        }
    }

    /**
     * The secret this aura is still taking from where he stands, or null: a chest, lever or skull it would click, in its
     * range, not yet seen taken (chest open, lever flipped, skull gone) and not given up on. The aura's persistent gates apply (switch, options, range, room skips, held-item pause); the
     * momentary ones (a container, sneaking, the map's warp held at the start) pass.
     */
    public static String takingInReach(Minecraft client) {
        return scanTaking(client, Taking.ANY, false, true);
    }

    /**
     * {@link #takingInReach} for the running route's own await: the route's gate is not asked, because a met count
     * closes it and the route is deciding whether to open it again for this click.
     */
    public static String takingForRouteAwait(Minecraft client) {
        return scanTaking(client, Taking.ANY, false, false);
    }

    /** {@link #takingForRouteAwait}, only what has not been clicked yet. */
    public static String unclickedForRouteAwait(Minecraft client) {
        return scanTaking(client, Taking.FIRST, false, false);
    }

    /**
     * {@link #takingInReach} for a room he is about to leave: a click sent counts as taken (Hypixel takes it wherever he
     * stands). One unanswered past the re-try time is listed again (an essence never: its skull goes ~1.1 s after the
     * click); one refused after he left is taken back by {@code autoroutes.AwaitEvents}.
     */
    public static String takingBeforeLeaving(Minecraft client) {
        return scanTaking(client, Taking.ANY, true, true);
    }

    /**
     * Whether a click of this aura's is coming in reach: a secret it has not clicked yet, or one whose re-try is
     * {@link #RETRY_SOON_MS} or less away. Auto Secret lets the held warp's sneak up only then - a click goes at the
     * START of a tick, before that tick's input packet, so it is the sneak already sent that it would be made with.
     */
    public static boolean clickDue(Minecraft client) {
        return !crouchClicks(client) && scanTaking(client, Taking.DUE, false, true) != null;
    }

    /** The sneak he has now is our own automation's and the item in hand lets the click through it. */
    private static boolean crouchClicks(Minecraft client) {
        return (crouchItem(client) || swapsForClick(client)) && ourSneak(client);
    }

    /**
     * An awaited click leaves the safe slot (a tool or an empty hand) only when the use behind it is of the item in hand,
     * which Hypixel would drop that close, or when that item is not proven to let a crouched click through and our sneak
     * is down for a warp (standing him up costs the tick).
     */
    private static boolean swapsForClick(Minecraft client) {
        if (!com.killer560.hub.modules.Modules.installed("autoroutes")
                || !com.killer560.hub.autoroutes.RouteExecutor.awaitsSecretClick() || safeClickSlot(client.player) < 0
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            return false;
        }
        ItemStack next = com.killer560.hub.autoroutes.RouteExecutor.useBehindClick(client.player);
        return next != null && (com.killer560.hub.util.ClickGap.itemKey(next)
                .equals(com.killer560.hub.util.ClickGap.itemKey(client.player.getMainHandItem()))
                || !crouchItem(client) && ourSneak(client));
    }

    private static boolean ourSneak(Minecraft client) {
        return landingCrouch(client) || com.killer560.hub.livemap.autoclear.ClearExecutor.sneakIsOurs()
                || com.killer560.hub.modules.Modules.installed("autoroutes")
                && com.killer560.hub.autoroutes.RouteExecutor.sneakIsOurs();
    }

    private static boolean crouchItem(Minecraft client) {
        return com.killer560.hub.util.ItemNbt.takesCrouchedClick(client.player.getMainHandItem());
    }

    /**
     * For a route's await: the sneak the server already has can stay down, because a secret not clicked yet is in reach of
     * the crouched eye and the block takes a crouched click with the held item. A re-try is made standing.
     */
    public static boolean keepsCrouch(Minecraft client) {
        return client.player.getLastSentInput().shift() && (crouchItem(client) || swapsForClick(client))
                && scanTaking(client, Taking.FIRST, false, false) != null;
    }

    private enum Taking { ANY, DUE, FIRST, KEY }

    /** {@link #takingForRouteAwait} for a loose Redstone Key alone. */
    public static String takingKeyForRouteAwait(Minecraft client) {
        return scanTaking(client, Taking.KEY, false, false);
    }

    /** How long before a re-try {@link #clickDue} counts it as coming: two ticks for the sneak to be let up first. */
    private static final long RETRY_SOON_MS = 150;

    private static String scanTaking(Minecraft client, Taking mode, boolean leaving, boolean routeGate) {
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        if (!cfg.isSecretAuraEnabled() || client.level == null || client.player == null
                || !DungeonState.isInDungeon() || DungeonModel.isInBoss()
                || !CheatUtils.isOnDungeonServer(client) && !inSim(client)
                || heldItemPaused(cfg, client.player.getMainHandItem())
                || routeGate && com.killer560.hub.modules.Modules.installed("autoroutes") && !com.killer560.hub.autoroutes.RouteExecutor.secretAuraMayClick()
                || com.killer560.hub.autoclear.ClearHooks.holdsSecretClicks.getAsBoolean()) {
            return null;   // the last two: a route's non-await node, or Auto Clear killing (tick's same gates)
        }
        RoomEntry room = DungeonModel.currentRoomEntry();
        String roomName = room == null ? null : room.name;
        boolean puzzleOpen = rewardLocked(client, roomName);
        if (roomName != null && SKIP_ROOMS.contains(roomName) || puzzleOpen && "Water Board".equals(roomName)) {
            return null;
        }
        boolean leversAllowed = cfg.isAuraLevers() && (roomName == null || !NO_LEVER_ROOMS.contains(roomName));
        boolean chestsAllowed = cfg.isAuraChests() && !puzzleOpen;
        Vec3 eye = client.player.getEyePosition();
        double rangeSq = CheatUtilsConfig.clickRange(cfg.getAuraRange());
        rangeSq *= rangeSq;
        double skullRangeSq = CheatUtilsConfig.clickRange(cfg.getAuraSkullRange());
        skullRangeSq *= skullRangeSq;
        double maxRange = Math.max(cfg.getAuraRange(), cfg.getAuraSkullRange());
        long now = com.killer560.hub.blink.BlinkCharge.nowMs();
        boolean standOnly = mode == Taking.DUE && crouchClicks(client);
        // He can still be up on the tick he lands, with our sneak about to take him down.
        Vec3 crouched = client.player.position().add(0, client.player.getEyeHeight(net.minecraft.world.entity.Pose.CROUCHING), 0);
        String best = null;
        double bestDist = Double.MAX_VALUE;
        BlockPos min = BlockPos.containing(eye.x - maxRange, eye.y - maxRange, eye.z - maxRange);
        double up = Math.max(0, client.player.getEyeHeight(net.minecraft.world.entity.Pose.STANDING) - client.player.getEyeHeight());
        BlockPos max = BlockPos.containing(eye.x + maxRange, eye.y + maxRange + up, eye.z + maxRange);
        ScanCube cube = new ScanCube(client.level, min, max);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = cube.candidate(pos, done);
            if (state == null) {
                continue;
            }
            long key = pos.asLong();
            Attempt a = attempts.get(key);
            if (mode == Taking.FIRST && a != null) {
                continue;
            }
            if (a != null && a.count() >= MAX_ATTEMPTS && now - a.lastMs() >= RETRY_AFTER_MS) {
                continue;   // given up on (updateDone marks it so on its next tick)
            }
            if (mode == Taking.DUE && a != null
                    && (a.count() >= MAX_ATTEMPTS || now - a.lastMs() < RETRY_AFTER_MS - RETRY_SOON_MS)) {
                continue;   // clicked, and no re-try coming soon
            }
            String kind = classify(client, cfg, pos, state, roomName, false, leversAllowed, chestsAllowed);
            if (kind == null || mode == Taking.KEY && !"redstoneKey".equals(kind) || leaving && a != null && ("essence".equals(kind) || now - a.lastMs() < RETRY_AFTER_MS)) {
                continue;
            }
            if (com.killer560.hub.util.ChestWindows.lidOpen(client.level, pos)
                    || a != null && lastClickKey != null && lastClickKey == key && now - lastClickMs < 2000
                    && (com.killer560.hub.util.ActionGate.containerScreenOpen(client) || windowOpenedAtMs >= lastClickMs)) {
                continue;   // opened (its lid, or its window after our click): taken, the done-set has it next tick
            }
            if (a != null && a.leverPoweredAtClick() != null && state.getBlock() == Blocks.LEVER
                    && !state.getValue(LeverBlock.POWERED).equals(a.leverPoweredAtClick())) {
                continue;   // flipped
            }
            double distSq = reachSq(client.player, client.player.position(), pos);
            // The redstone node too, once a key is found (the placing is the room's key secret); the tick's own skull measure.
            double limitSq = "essence".equals(kind) || "redstoneKey".equals(kind) || "redstoneNode".equals(kind) ? skullRangeSq : rangeSq;
            if (distSq > limitSq || "essence".equals(kind) && !SecretSkulls.essenceTakesFrom(client.player.position(), pos)
                    || standOnly && com.killer560.hub.util.BlockHits.boxDistanceSq(crouched, pos) <= limitSq) {
                continue;
            }
            if (distSq < bestDist) {
                bestDist = distSq;
                best = kind + " at " + pos.toShortString() + (a == null ? " (not clicked yet)"
                        : " (clicked " + a.count() + " time(s), " + (now - a.lastMs()) + " ms ago)");
            }
        }
        return best;
    }

    /** When the server last opened a container window for him, shown or not (ms). Written on the network thread. */
    private static volatile long windowOpenedAtMs = Long.MIN_VALUE;

    /**
     * The server opened a container window that Auto Close Chest closed before it was shown: the chest our click was
     * for opened. Without it such a chest was never seen taken (no screen, and the lid can shut before a tick reads it).
     * Any thread.
     */
    public static void noteWindowOpened() {
        windowOpenedAtMs = com.killer560.hub.blink.BlinkCharge.nowMs();
        LOGGER.debug("[SecretAura] container window opened (shown or not) sinceLastClickMs={}", windowOpenedAtMs - lastClickMs);
    }

    /**
     * A Redstone Key has gone (picked up, by him or anyone) within {@link #KEY_WATCH_RANGE} and this aura has not put it
     * in yet. Auto Routes' await counts his click on the redstone block as the key's secret at once while this holds.
     */
    public static boolean keyFoundNotPlaced() {
        return keyFound;
    }

    /** He put the found key in himself (Auto Routes' await saw his click): nothing is left for this aura to place. */
    public static void noteKeyPlaced() {
        if (keyFound) {
            LOGGER.info("[SecretAura] Redstone Key placed by the player (Auto Routes await saw it): nothing left to place tick={}",
                    tickNow());
        }
        keyFound = false;
    }

    /** "That chest is locked!" (heard by {@code secrettrigger.SecretTriggerbotFeature}) answers the aura's last click. */
    public static void noteChestLocked() {
        if (lastClickKey != null && com.killer560.hub.blink.BlinkCharge.nowMs() - lastClickMs <= 1500L) {
            locked.add(lastClickKey);
            done.add(lastClickKey);
        }
    }

    /** "You hear the sound of something opening..." (same listener): a chest that answered "locked" may be what opened, so it is clicked again from where he stands. */
    public static void noteOpening() { locked.removeIf(SecretAuraFeature::forget); }

    /** A block this aura is done with is a fresh one again. @return true */
    private static boolean forget(long key) {
        attempts.remove(key);
        done.remove(key);
        return true;
    }

    /** {@link #clickDue}, and from a crouch of ours that lets clicks through also a secret only his standing eye reaches. */
    public static boolean standDue(Minecraft client) {
        return scanTaking(client, Taking.DUE, false, true) != null;
    }

    /** Whether this aura could click a skull at {@code pos} as an essence with his feet at {@code feet}. */
    public static boolean essenceInReach(net.minecraft.client.player.LocalPlayer p, Vec3 feet, BlockPos pos) {
        double range = CheatUtilsConfig.clickRange(CheatUtilsConfig.getInstance().getAuraSkullRange());
        return SecretSkulls.essenceTakesFrom(feet, pos) && reachSq(p, feet, pos) <= range * range;
    }

    /**
     * Squared distance to a block from his eye with his feet at {@code feet}: crouched, the nearer of that eye and the one he
     * has standing up there, since a wait for a secret lets the crouch up when only that one reaches it ({@link #standDue}).
     */
    public static double reachSq(net.minecraft.client.player.LocalPlayer p, Vec3 feet, BlockPos pos) {
        double now = com.killer560.hub.util.BlockHits.boxDistanceSq(feet.add(0, p.getEyeHeight(), 0), pos);
        net.minecraft.world.entity.Pose standing = net.minecraft.world.entity.Pose.STANDING;
        if (p.getPose() == standing) {
            return now;
        }
        double up = com.killer560.hub.util.BlockHits.boxDistanceSq(feet.add(0, p.getEyeHeight(standing), 0), pos);
        return up < now && p.level().noCollision(p, p.getDimensions(standing).makeBoundingBox(feet).deflate(1.0E-7)) ? up : now;
    }

    /** Shared with {@code secrettrigger.SecretTriggerbotFeature}: whether this secret is already looted/flipped. */
    public static boolean isDone(BlockPos pos) {
        return done.contains(pos.asLong());
    }

    /** Clicked, and the server's answer (the flip, the open lid) is still due; false again once a re-try is near. */
    public static boolean clickPending(BlockPos pos) {
        Attempt a = attempts.get(pos.asLong());
        return a != null && com.killer560.hub.blink.BlinkCharge.nowMs() - a.lastMs() < RETRY_AFTER_MS - RETRY_SOON_MS;
    }

    /** The prediction sequence of this aura's last click when it went to the chest at {@code pos}, else -1. */
    public static int chestClick(BlockPos pos) {
        return lastClickKey != null && lastClickKey == pos.asLong() ? lastClickSeq : -1;
    }

    /** Shared with {@code secrettrigger.SecretTriggerbotFeature}: record a secret it confirmed looted. */
    public static void markDone(BlockPos pos, String why) {
        markDone(pos.asLong(), why);
    }

    private static void markDone(long key, String why) {
        if (done.add(key)) {
            Attempt a = attempts.get(key);
            if (a == null) {
                LOGGER.info("[SecretAura] done: pos={} why={} (never clicked by the aura) tick={}", xyz(BlockPos.of(key)), why,
                        tickNow());
            } else {
                LOGGER.info("[SecretAura] done: pos={} why={} attempts={} sinceLastClickMs={} tick={}", xyz(BlockPos.of(key)),
                        why, a.count(), com.killer560.hub.blink.BlinkCharge.nowMs() - a.lastMs(), tickNow());
            }
            if (why != null && why.startsWith("gave up")) {
                // Given up with the secret not taken: Auto Routes' await stops waiting on a click that is not coming.
                gaveUpCount++;
                lastGaveUp = BlockPos.of(key).toShortString();
                LOGGER.info("[SecretAura] {} at {} - left for the run", why, lastGaveUp);
            }
        }
    }

    /** Secrets given up this session (attempts spent, never taken) - read by Auto Routes' await as "no click is coming". */
    private static int gaveUpCount;
    private static String lastGaveUp;
    /** The block held for the world border to lift and since when (ms), or null. */
    private static Long borderHeldKey;
    private static long borderHeldSinceMs;
    private static boolean borderHoldExpiredSaid;

    /** How many secrets this aura gave up without taking (only ever goes up). */
    public static int gaveUpCount() {
        return gaveUpCount;
    }

    /** The last secret given up, "x, y, z", or null. */
    public static String lastGaveUp() {
        return lastGaveUp;
    }

    /**
     * Whether the click on {@code pos} is held this tick: the client's world border refuses it (a Shadow Assassin's leap,
     * util/ShadowAssassinLeap) and the hold is younger than {@code HOLD_MAX_MS}. Ends the tick the border lifts.
     */
    private static boolean holdForBorder(Minecraft client, BlockPos pos, String kind, long now) {
        long key = pos.asLong();
        if (!com.killer560.hub.util.ShadowAssassinLeap.refuses(client, pos)) {
            if (borderHeldKey != null) {
                LOGGER.info("[SecretAura] The world border lifted after {} ms - clicking the {} at {} now",
                        now - borderHeldSinceMs, kind, pos.toShortString());
                borderHeldKey = null;
            }
            return false;
        }
        if (borderHeldKey == null || borderHeldKey != key) {
            borderHeldKey = key;
            borderHeldSinceMs = now;
            borderHoldExpiredSaid = false;
            LOGGER.info("[SecretAura] The {} at {} is outside the world border ({}) - a click would be refused; held "
                    + "until the border lifts", kind, pos.toShortString(), com.killer560.hub.util.ShadowAssassinLeap.describe(client));
        }
        if (now - borderHeldSinceMs < com.killer560.hub.util.ShadowAssassinLeap.HOLD_MAX_MS) {
            return true;
        }
        if (!borderHoldExpiredSaid) {
            borderHoldExpiredSaid = true;
            LOGGER.info("[SecretAura] The border has refused the {} at {} for {} ms - clicking as usual", kind,
                    pos.toShortString(), now - borderHeldSinceMs);
        }
        return false;
    }

    /** The dungeon sim: a local singleplayer world, never a remote server (see {@code SimState.canAct}). */
    private static boolean inSim(Minecraft client) {
        return com.killer560.hub.dungeon.SimHooks.isActive() && com.killer560.hub.dungeon.SimHooks.canAct(client);
    }

    /**
     * Why Secret Aura would NOT open a chest {@code minReach} blocks from his eye right now, or null when it would -
     * for Auto Boulder, which only leaves the chest to the aura when the aura will actually take it. The same gates as
     * {@link #tick} and {@code classify} for a chest: the switch, the Chests option, the range, the held-item pause.
     * Sneaking is left out - it is momentary, and the run itself never sneaks.
     */
    public static String chestRefusal(Minecraft client, double minReach) {
        String why = refusal(client, minReach);
        return why != null || CheatUtilsConfig.getInstance().isAuraChests() ? why : "Secret Aura's Chests option is off";
    }

    /** {@link #chestRefusal} for the lever at {@code pos}, which this aura may also have given up on. */
    public static String leverRefusal(Minecraft client, BlockPos pos, double minReach) {
        String why = refusal(client, minReach);
        return why != null ? why : isDone(pos) ? "Secret Aura is done with it"
                : CheatUtilsConfig.getInstance().isAuraLevers() ? null : "Secret Aura's Levers option is off";
    }

    private static String refusal(Minecraft client, double minReach) {
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        if (!cfg.isSecretAuraEnabled()) {
            return "Secret Aura is off";
        }
        if (cfg.getAuraRange() < minReach) {
            return String.format(Locale.ROOT, "Secret Aura's range %.1f is short of the %.1f this needs",
                    cfg.getAuraRange(), minReach);
        }
        if (client.player != null && heldItemPaused(cfg, client.player.getMainHandItem())) {
            return "Secret Aura is paused for the held item";
        }
        return null;
    }

    private static boolean heldItemPaused(CheatUtilsConfig cfg, ItemStack held) {
        String list = cfg.getAuraPauseHolding();
        if (list == null || list.isBlank() || held == null || held.isEmpty()) {
            return false;
        }
        String id = CheatUtils.skyblockId(held);
        String idLower = id == null ? "" : id.toLowerCase(Locale.ROOT);
        String name = CheatUtils.plainName(held).toLowerCase(Locale.ROOT);
        return java.util.Arrays.stream(list.split(",")).map(token -> token.trim().toLowerCase(Locale.ROOT))
                .anyMatch(t -> !t.isEmpty() && (idLower.contains(t) || name.contains(t)));
    }

    private static void reset(String why) {
        LOGGER.info("[SecretAura] reset: why={} done={} attempts={} levers={} keySkulls={} keyFound={} tick={}", why,
                done.size(), attempts.size(), leverInitialState.size(), keySkullsSeen.size(), keyFound, tickNow());
        candReasonLogged.clear();
        lastChosenLogged = Long.MIN_VALUE;
        lastHeldKey = null;
        done.clear();
        locked.clear();
        firstSeenMs.clear();
        attempts.clear();
        leverInitialState.clear();
        lastClickKey = null;
        keySkullsSeen.clear();
        keyFound = false;
        borderHeldKey = null;
        chestSpots = java.util.List.of();
        chestSpotsTick = Long.MIN_VALUE / 2;
        idleChest = null;
    }
}
