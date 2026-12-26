package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;

import net.minecraft.client.Minecraft;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McCompat;

/**
 * Opens the singleplayer world the dungeon sim is built in: a local void world this mod owns, entered from the
 * Multiplayer screen; nothing connects anywhere. Every room is pasted at fixed coordinates on the (-185, -185) grid,
 * and the save is reused since rooms are pasted over whatever is there.
 */
public final class SimWorld {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** The save folder. Distinctive on purpose: this must never collide with one of his own worlds. */
    public static final String LEVEL_ID = "killer560s-dungeon-sim";
    private static final String LEVEL_NAME = "Killer560's Dungeon Sim";

    private SimWorld() {
    }

    /** Hooks the world coming and going: JOIN (fires for singleplayer too) learns the sim world arrived, and DISCONNECT guarantees the flag cannot outlive the session. */
    public static void register() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register(
                (handler, sender, client) -> onWorldLoaded(client));
        // Keeps the sim's loading screen up while a build runs: opening a world REPLACES the screen and clears it to null on arrival, so it is re-asserted every tick.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimWorld.clientTick", client -> {
            drainUnload(client);
            SimArrival.clientTick(client);
            if (!buildInProgress) return;
            // Only once the level is here: while it loads vanilla owns the screen, and fighting it every tick can hang the client.
            if (client.level != null && !(McCompat.screen(client) instanceof SimLoadingScreen)) {
                loadingScreen = SimLoadingScreen.show(client, loadingLabel);
            }
            if (++loadingTicks > LOADING_WATCHDOG_TICKS) {
                LOGGER.warn("Sim build never reported finishing after {} ticks - releasing the loading screen",
                        loadingTicks);
                buildFinished(client, null);
                ModChat.send("Sim", ModChat.dim("The build did not report finishing - letting you in anyway. "
                        + "If the map looks wrong, the log has the detail."));
            }
        }));
        // DISCONNECT runs on the NETTY thread, concurrently with the render thread's teardown. The two queues are synchronized
        // and emptied here so the integrated server stops stepping jobs that hold the dying ServerLevel; everything else
        // belongs to the render thread and is handed over as a FLAG its tick drains (not only a client.execute task, which
        // Minecraft.disconnect's dropAllTasks() can throw away). Whichever runs first takes the flag.
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
                (handler, client) -> {
                    SimBuildQueue.clear();
                    SimBreakerState.reset();
                    PENDING_UNLOAD.set(new Object[]{handler, Thread.currentThread().getName()});
                    client.execute(() -> drainUnload(client));
                });
    }

    /** The connection that closed and the thread it closed on, until the render thread has reset for it. */
    private static final java.util.concurrent.atomic.AtomicReference<Object[]> PENDING_UNLOAD =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** Render thread: runs a pending leave's reset, once. */
    private static void drainUnload(Minecraft client) {
        Object[] pending = PENDING_UNLOAD.getAndSet(null);
        if (pending != null) {
            onWorldUnloaded(client, pending[0], (String) pending[1]);
        }
    }

    /** A world made of nothing: a flat generator with an EMPTY layer list and the void biome, built by replacing the overworld generator on the flat preset so the nether and end stems stay vanilla's. */
    private static net.minecraft.world.level.levelgen.WorldDimensions voidWorldDimensions(
            net.minecraft.core.HolderLookup.Provider registries) {
        var biomes = registries.lookupOrThrow(net.minecraft.core.registries.Registries.BIOME);
        var structures = registries.lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE_SET);
        var features = registries.lookupOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE);
        var settings = net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings
                .getDefault(biomes, structures, features)
                .withBiomeAndLayers(java.util.List.of(), java.util.Optional.empty(),
                        biomes.getOrThrow(net.minecraft.world.level.biome.Biomes.THE_VOID));
        // createNormalWorldDimensions, not createFlatWorldDimensions (26.2 deleted it): they differ only in the overworld generator, which the next call replaces.
        return WorldPresets.createNormalWorldDimensions(registries).replaceOverworldGenerator(
                registries, new net.minecraft.world.level.levelgen.FlatLevelSource(settings));
    }

    /**
     * Throws the sim world away so the next open regenerates it (a world's generator is fixed at creation); safe since
     * everything in it is rebuilt from the room library.
     *
     * @return whether a world was actually removed
     */
    public static boolean deleteWorld(Minecraft client) {
        try {
            if (!exists(client)) return false;
            try (var access = client.getLevelSource().createAccess(LEVEL_ID)) {
                access.deleteLevel();
            }
            LOGGER.info("Sim world deleted - it will be recreated as void on the next open");
            return true;
        } catch (Exception e) {
            LOGGER.warn("Could not delete the sim world", e);
            return false;
        }
    }

    /** Drops the overworld's saved entities before the sim world is reopened for a new floor: sim mobs are persistent and came back with their chunks, past the build's own sweep (which sees only loaded entities). */
    private static void forgetSavedEntities(Minecraft client) {
        try (var access = client.getLevelSource().createAccess(LEVEL_ID)) {
            java.nio.file.Path dir = access.getDimensionPath(net.minecraft.world.level.Level.OVERWORLD)
                    .resolve("entities");
            if (!java.nio.file.Files.isDirectory(dir)) return;
            int deleted = 0;
            try (var files = java.nio.file.Files.list(dir)) {
                for (java.nio.file.Path f : files.toList()) {
                    if (java.nio.file.Files.isRegularFile(f)) {
                        java.nio.file.Files.delete(f);
                        deleted++;
                    }
                }
            }
            LOGGER.info("[SimPhase] dropped {} saved entity region file(s) before building a new floor", deleted);
        } catch (Exception e) {
            LOGGER.warn("[SimPhase] could not drop the sim world's saved entities: {}", e.toString());
        }
    }

    /** Whether the sim world has been created at least once. */
    public static boolean exists(Minecraft client) {
        try {
            return client.getLevelSource().levelExists(LEVEL_ID);
        } catch (Exception e) {
            return false;
        }
    }

    /** Opens the sim world, creating it the first time. {@link SimState#enter} is deliberately NOT called here: the flag allows position writes, so it is set only once the world is loaded ({@link #onWorldLoaded}). */
    public static void open(Minecraft client, String mapCode) { open(client, mapCode, null, null); }

    /**
     * Opens the sim world and builds something into it before handing it over: the work is queued and run once the
     * world exists, behind {@link SimLoadingScreen}.
     *
     * @param build what to build, handed the client once the world is real; may be null for an empty sim
     * @param label what to show on the loading screen while it happens
     */
    public static void open(Minecraft client, String mapCode, java.util.function.Consumer<Minecraft> build,
                            String label) {
        // NEVER while connected to a real server. This is the one chokepoint (every way into the sim ends here);
        // SimState.canAct cannot be used because it requires a singleplayer server to exist already.
        if (client.getCurrentServer() != null || client.getConnection() != null
                && client.getSingleplayerServer() == null) {
            com.killer560.hub.util.ModChat.send("Sim",
                    com.killer560.hub.util.ModChat.text("The dungeon sim only runs in its own world - "),
                    com.killer560.hub.util.ModChat.dim("leave the server first."));
            LOGGER.warn("[SimPhase] refused to open the sim world while connected to a server");
            return;
        }
        // A world made before the void change is still a superflat: rebuilt once, tracked by a flag next to the other sim settings.
        if (!SimWorldVersion.isVoidWorld()) {
            long t0 = System.currentTimeMillis();
            deleteWorld(client);
            SimWorldVersion.markVoidWorld();
            LOGGER.info("[SimPhase] old sim world deleted in {} ms", System.currentTimeMillis() - t0);
        }
        long phaseStart = System.currentTimeMillis();

        // Already in the sim? Then there is nothing to open (a full close-and-reopen cost seconds of level loading).
        if (SimState.canAct(client) && client.getSingleplayerServer() != null) {
            LOGGER.info("[SimPhase] already in the sim world - building without reopening it");
            // Per-MAP state, cleared here as well as on a fresh world load: this shortcut skips onWorldLoaded's resets.
            resetPerMapState(client);
            // The NEW map's code (the world-load path sets it through SimState.enter).
            SimState.replaceMapCode(mapCode);
            showLoading(client, label == null ? "Building" : label);
            if (build != null) {
                build.accept(client);
            } else {
                buildFinished(client, null);
            }
            return;
        }

        pendingCode = mapCode == null ? "" : mapCode;
        pendingBuild = build;
        openRequestedAt = System.currentTimeMillis();
        // Held until the builder reports done; the tick hook keeps it on screen through the world load, this gets it up before.
        showLoading(client, label == null ? "Opening the sim" : label);
        try {
            if (exists(client)) {
                if (build != null) {
                    forgetSavedEntities(client);
                }
                client.createWorldOpenFlows().openWorld(LEVEL_ID, () -> {
                    pendingCode = null;
                    pendingBuild = null;
                    buildFinished(client, null);
                    ModChat.send("Sim", ModChat.text("Could not open the sim world"));
                });
                return;
            }
            LevelSettings settings = new LevelSettings(
                    LEVEL_NAME,
                    // Survival, the mode the thing being practiced happens in (creative flight would skip its jumps and drops).
                    GameType.SURVIVAL,
                    // EASY, not PEACEFUL: on 26.2 the CLIENT's EntityType.canSpawn refuses types not allowed in peaceful, so sim
                    // mobs existed on the server and never on screen. Nothing fights back regardless: monster spawning is off,
                    // every sim mob is NoAI and SimSurvival refuses fall/fire damage.
                    new LevelSettings.DifficultySettings(Difficulty.EASY, false, false),
                    true,
                    WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(
                    LEVEL_ID,
                    settings,
                    new WorldOptions(0L, false, false),
                    SimWorld::voidWorldDimensions,
                    null);
            LOGGER.info("[SimPhase] world open requested in {} ms", System.currentTimeMillis() - phaseStart);
        } catch (Throwable t) {
            pendingCode = null;
            pendingBuild = null;
            buildFinished(client, null);
            LOGGER.error("Could not open the sim world", t);
            ModChat.send("Sim", ModChat.text("Could not open the sim world - see the log"));
        }
    }

    /** The code this session is being opened with, held only between the request and the world arriving. */
    private static String pendingCode;

    /** What to build once the world is real, or null for an empty sim. */
    private static java.util.function.Consumer<Minecraft> pendingBuild;

    /** The screen covering the gap between the world arriving and the map being built. */
    private static SimLoadingScreen loadingScreen;

    /** True from the moment a build is requested until the builder says it has finished. */
    private static volatile boolean buildInProgress;

    /** What that screen says while it is up. */
    private static String loadingLabel = "";

    /** Client ticks the loading screen has been up for, for the watchdog below. */
    private static int loadingTicks;

    /** Longest the loading screen may stay up before it is taken down regardless (60 s): a builder that forgets to report completion must not leave him stuck, since the screen ignores Escape. */
    private static final int LOADING_WATCHDOG_TICKS = 20 * 60;

    /** Called by whatever finished building, to take the loading screen down; only the builder knows when the last block landed. */
    public static void buildFinished(Minecraft client, String summary) {
        if (buildInProgress) {
            LOGGER.info("[SimPhase] build reported done {} ms after the loading screen went up",
                    System.currentTimeMillis() - loadingSince);
        }
        buildInProgress = false;
        loadingTicks = 0;
        loadingScreen = null;
        // The landing's chunks may still be on their way to him: SimArrival takes the screen down once they are in.
        if (!SimArrival.holding()) {
            SimLoadingScreen.dismiss(client);
        }
    }

    /** Puts the loading screen up for a build inside the world he is already in (single room from the menu, room cycle, boss from the floor), held until {@link #buildFinished}. */
    public static void showLoading(Minecraft client, String label) {
        loadingLabel = label == null ? "Building" : label;
        buildInProgress = true;
        loadingTicks = 0;
        loadingSince = System.currentTimeMillis();
        barShown = 0f;
        arrivalOnly = false;
        loadingScreen = SimLoadingScreen.show(client, loadingLabel);
    }

    /** The bar, 0..1, as the screen draws it: the build queue's work to 90%, then the landing's chunks reaching his client to 100%. Never moves back within one load. */
    public static float progress() {
        float raw;
        if (SimBuildQueue.isBusy()) {
            raw = 0.9f * SimBuildQueue.progress();
        } else if (!buildInProgress && SimArrival.holding()) {
            raw = arrivalOnly ? SimArrival.fraction() : 0.9f + 0.1f * SimArrival.fraction();
        } else {
            raw = barShown;
        }
        barShown = Math.max(barShown, raw);
        return barShown;
    }

    /** The screen's second line from the live build (stage and steps left, or the chunks), or null for its own. */
    static String detail() {
        String queue = SimBuildQueue.detail();
        if (queue != null) return queue;
        return !buildInProgress && SimArrival.holding() ? SimArrival.detail() : null;
    }

    private static float barShown;

    /** A new load's bar starts empty. */
    static void resetBar() {
        barShown = 0f;
        arrivalOnly = true;
    }

    /** The screen is up for a landing alone (a /goto, a boss phase), so the chunks are the whole bar. */
    private static boolean arrivalOnly;
    private static long loadingSince;
    private static long openRequestedAt;

    /** Whether a build asked for through {@link #open} is still running (its loading screen is up). */
    static boolean isBuilding() { return buildInProgress; }

    /** Progress line for the loading screen, if one is up. */
    public static void buildProgress(String line) {
        loadingLabel = line == null ? loadingLabel : line;
        if (loadingScreen != null) {
            loadingScreen.progress(line);
        }
    }

    /** Called once the client is actually in a world: the moment the flag goes on. If the world is not a local one the flag stays off and the pending code is dropped. */
    public static void onWorldLoaded(Minecraft client) {
        // Every world join lands here, Hypixel's server changes included; only a pending sim request does anything.
        if (pendingCode == null) return;
        LOGGER.info("[SimPhase] world loaded {} ms after the open was asked for, starting the build",
                System.currentTimeMillis() - openRequestedAt);
        String code = pendingCode;
        pendingCode = null;
        java.util.function.Consumer<Minecraft> build = pendingBuild;
        pendingBuild = null;
        if (client.getSingleplayerServer() == null || client.getCurrentServer() != null) {
            LOGGER.warn("Sim world request completed on a non-local world - not entering sim mode");
            buildFinished(client, null);
            return;
        }
        com.killer560.hub.roomsim.puzzles.SimPuzzles.forget("water"); // before the flag is on: the server runs a board left with its water on
        SimState.enter(code);
        // Only once this is known to be the sim: running earlier switched off random ticks, clock, weather and drops in ANY singleplayer world.
        freezeWorld(client);
        // Forced every time, not just at creation: an existing level keeps the mode it was made with.
        var server = client.getSingleplayerServer();
        if (server != null) {
            server.execute(() -> {
                for (var sp : server.getPlayerList().getPlayers()) {
                    sp.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                }
                // An older build saved the boss arena forced-loaded; on 26.2 the landing chunks then never reached his client.
                for (var lvl : server.getAllLevels()) com.killer560.hub.bosssim.BossFight.releaseForced(lvl);
            });
        }
        SimAbilities.reset();
        // A new session has not started a run: SimRun's reset on unload is skipped when SimState was already off, so the last session's GO would carry in.
        SimRun.reset();
        // Score starts blank for every session; totals come from the map once built (zero reads as unknown).
        SimScore.reset(0, 0);
        SimMimic.reset();
        SimRoomLevers.forget();
        SimRedstoneKey.forget();
        SimSecretItems.reset();
        SimTerminator.reset();
        SimArchitect.reset();
        SimBreakerState.reset();
        SimSurvival.reset();
        // His speed back, every time - see SimSpeed.saved().
        SimSpeed.applySaved(client);
        // The saved hotbar goes back every time a dungeon opens.
        SimLoadout.onSimEntered(client);
        // NO wither key drop on the last starred death: the floor builds no wither door and the blood door opens on a right click.
        if (build != null) {
            // The world is real and the sim flag is on, so the builder can do its work. It takes the loading
            // screen down itself when the last block lands.
            build.accept(client);
        } else {
            buildFinished(client, null);
        }
        ModChat.send("Sim", ModChat.text("Dungeon sim ready. "),
                ModChat.dim("/simitem for the toolkit."));
        SimHelp.hintOnce();
    }

    /**
     * Called on the RENDER thread when the player leaves a world, so the flag can never outlive the session.
     *
     * @param closed the connection that went away; a different one held already means a new world arrived and must not be ended by the old leave
     * @param firedOn the thread Fabric fired DISCONNECT on, for the log
     */
    static void onWorldUnloaded(Minecraft client, Object closed, String firedOn) {
        var now = client.getConnection();
        if (now != null && now != closed) {
            LOGGER.info("[SimPhase] world unloaded (fired on {}) after a new world joined - session kept", firedOn);
            return;
        }
        LOGGER.info("[SimPhase] world unloaded (fired on {}, handled on {})", firedOn,
                Thread.currentThread().getName());
        pendingCode = null;
        if (SimState.isActive()) {
            // Everything per-map FIRST, then leave(): canAct is usually false after the disconnect (client.level is null), and SimMobs.clear forgets its sets regardless.
            resetPerMapState(client);
            SimAbilities.reset();
            SimSidebar.clearTabInfo(client);
            SimState.leave();
        }
        // Outside the isActive() branch: a build abandoned mid-flight leaves jobs holding the OLD ServerLevel that the integrated server would keep stepping in the next world.
        SimBuildQueue.clear();
        // Likewise the Dungeon Breaker's blocks waiting to regrow: each holds the OLD ServerLevel.
        SimBreakerState.reset();
        buildInProgress = false;
        loadingScreen = null;
        loadingTicks = 0;
    }

    /** Forgets everything that belongs to ONE map: the one list for a fresh world load, a rebuild inside the sim and leaving. */
    private static void resetPerMapState(Minecraft client) {
        SimDoors.clear();
        SimMobs.clear(client);
        SimRun.reset();
        SimMimic.reset();
        SimRoomLevers.forget();
        SimRedstoneKey.forget();
        SimBreakerState.reset();
        SimSidebar.reset();
        SimTabList.reset();
        SimBuilder.clearEntranceDoor();
        com.killer560.hub.roomsim.puzzles.SimPuzzles.resetAll();
    }
    /** Stops the sim world changing itself underneath him: random tick rate zero (ice melts on a random tick) and the clock and weather pinned. */
    private static void freezeWorld(Minecraft client) {
        var server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            // An older sim world is stored as PEACEFUL: set EASY (the world is created EASY, see open()).
            server.setDifficulty(Difficulty.EASY, true);
            var rules = server.getGameRules();
            rules.set(net.minecraft.world.level.gamerules.GameRules.RANDOM_TICK_SPEED, 0, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_TIME, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.ADVANCE_WEATHER, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.SPAWN_MONSTERS, false, server);
            // No loot: MOB_DROPS gates both death loot and XP orbs, ENTITY_DROPS non-mob entities, BLOCK_DROPS hand-broken
            // blocks. The sim's own items (secret drops, wither key) are spawned directly and unaffected.
            rules.set(net.minecraft.world.level.gamerules.GameRules.MOB_DROPS, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.ENTITY_DROPS, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.BLOCK_DROPS, false, server);
            // No lava, fire or fall damage: Player.isInvulnerableTo reads FIRE_DAMAGE for the IS_FIRE tag (lava included) and
            // FALL_DAMAGE for IS_FALL. SimSurvival refuses the same damage per hit as well.
            rules.set(net.minecraft.world.level.gamerules.GameRules.FIRE_DAMAGE, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.FALL_DAMAGE, false, server);
            rules.set(net.minecraft.world.level.gamerules.GameRules.DROWNING_DAMAGE, false, server);
        });
    }

}
