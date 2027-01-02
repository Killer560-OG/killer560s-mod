package com.killer560.hub.autoclear;

import com.killer560.hub.autosecret.AutoSecretConfig;
import com.killer560.hub.autosecret.PocketBreakOut;
import com.killer560.hub.autosecret.ShutWay;
import com.killer560.hub.autosecret.WalkOut;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.TripPrice;
import com.killer560.hub.livemap.autoclear.DungeonMapPathfinder;
import com.killer560.hub.livemap.autoclear.EtherwarpPathfinder;
import com.killer560.hub.livemap.autoclear.LevelEtherGrid;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.mobesp.GhostMobs;
import com.killer560.hub.mobesp.MobEspFeature;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModSounds;
import com.killer560.hub.util.SlotLoan;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Auto Clear (cheat build, off by default) - killer560, 2026-10-06: kill the STARRED mobs of the dungeon's mob rooms
 * (the ones a room clear counts; a starred miniboss included) with the Hyperion or the Spirit Sceptre, never melee.
 *
 * <h2>How it moves</h2>
 * Per hop it compares two estimates and takes the faster:
 * <ul>
 *   <li><b>Hyperion hops</b> - Wither Impact aimed toward the mob, each landing predicted by the sim's measured dash
 *       model ({@link WeaponReach#hyperionHop}); a hop that lands within reach both moves and kills. Cost: a turn and a
 *       cast to its landing, as measured, per hop.</li>
 *   <li><b>An etherwarp chain</b> - the Interactive Map's planner and runner ({@link ClearExecutor#etherPath}) onto a
 *       block from which the weapon reaches the mob ({@link WeaponReach#standSpot}). Cost: {@link TripPrice}.</li>
 *   <li><b>A Spirit Sceptre bat from where he stands</b> (since 2026-10-19) - no move at all, but the bat has to fly:
 *       launch plus flight at {@link WeaponReach#BAT_BLOCKS_PER_TICK}. With the Hyperion as the weapon it is taken when a
 *       sceptre is in the hotbar and it beats both of the above; with the sceptre as the weapon a far bat is weighed
 *       against etherwarping onto the mob's block and firing down.</li>
 *   <li><b>A walk</b> (Walk When Stuck) - only where no etherwarp gets him there ({@link ShortWalk}: the pathfinding
 *       package's planner, terrain and key model), never on price; a walk that gets stuck etherwarps instead.</li>
 * </ul>
 * "sometimes etherwarping isn't worth it and instead it should just hype towards the mobs" - so a near mob with an open
 * line gets hops, a far or walled-off one an etherwarp chain.
 *
 * <h2>How it attacks</h2>
 * The weapon's real area, not a line of sight: Wither Impact's 6-block blast where he lands, the Guided Bat's 6-block
 * blast where it hits a block or a mob ({@link WeaponReach} has the wiki citations). A mob inside a wall dies to a
 * blast that goes off within reach of it. The use key is HELD, as the Auto Routes crypt node does (vanilla then uses
 * the item every 4 ticks) - never spam-clicked. The body turns with the camera held ({@link BodyAim}), a tick before
 * the use goes out, so the use carries a rotation a movement packet has already reported.
 *
 * <h2>When it stops</h2>
 * As Auto Secret: his own input (a movement, jump or attack key pressed after it started), the boss room, nothing left,
 * death, leaving the dungeon. NEVER a server correction (killer560, 2026-10-06: "Nothing in this mod should stop from
 * server corrections ever - just have it send a chat message and make noises"): a correction gets a chat line and
 * {@link ModSounds#playCorrectionAlarm}, and the plan starts again from where the server put him.
 */
public final class AutoClearFeature {

    static final String CHAT = "Auto Clear";
    private static final Logger LOGGER = ModLog.get("killer560smod-autoclear");

    /** Ticks kept in hand on top of a trip's price ({@link TripPrice}) where coming late costs a whole wait (a Quiz). */
    public static final int ETHER_FIXED_TICKS = ClearHooks.ETHER_FIXED_TICKS;
    /** A held use repeats every 4 ticks (vanilla {@code rightClickDelay}, javap 26.1.2 and 26.2 - LESSONS). */
    static final int USE_REPEAT_TICKS = 4;
    /** Hops the planner will chain before an etherwarp is the better bet anyway. */
    static final int MAX_HOPS = 4;
    /** A hop that has not landed in this many ticks is given up on (for this mob, hops are off). */
    static final int HOP_TIMEOUT_TICKS = 12;
    /** In the target room with no starred mob visible and no clear on the map for this long: give the room up. */
    static final int NO_MOB_TICKS = 80;
    /** Failed trips (the runner gave up) on one room before it is given up. */
    static final int MAX_PATH_FAILURES = 4;

    private enum Phase {
        IDLE, RELEASE, TRAVEL, HOP, ATTACK, WALK, BREAK_OUT
    }

    private static boolean running = false;
    /** Non-null while {@link #clearRoom} owns the run. */
    private static String singleRoom = null;
    private static Runnable onDone = null;
    private static Consumer<String> onGiveUp = null;

    private static Phase phase = Phase.IDLE;
    private static String roomName = null;
    private static int targetId = -1;
    private static String targetName = "";
    private static String action = "";
    private static int mobTicks = 0;
    private static int noMobTicks = 0;
    private static int pathFailures = 0;
    private static String noChainTrip = null;
    /** Failed trips not counted because the floor graph was still warming, since the run started or a give-up. */
    private static int coldFails = 0;
    private static long coldWaitUntil = Long.MIN_VALUE;
    static final int MAX_COLD_FAILS = 6;
    static final int COLD_WAIT_TICKS = 10;
    /** A trip found no way beside a gate still barrier: the next one waits for it to open. */
    private static boolean gateWait;
    private static int hopTicks = 0;
    /** Ticks since the last Hyperion cast's use while its landing is not yet stood on (-1: none pending), the fall its
     *  landing was predicted, and the learned cost of a cast past that fall (use, dash, landing seen; ~3 measured). */
    private static int linkTicks = -1;
    private static int linkFall = 0;
    private static double linkMean = 3.0;
    /** util/ServerLag readings on the first tick of a hop, a mob and a mob-less wait: a server stall since then extends
     *  that timeout by its length, so a lagging server never reads as a hop that missed or a mob that will not die
     *  (killer560, 2026-10-15). With no lag every timeout is the tick count it always was. */
    private static long hopLag = 0L;
    private static long mobLag = 0L;
    private static long noMobLag = 0L;
    private static Vec3 hopStart = null;
    private static Vec3 hopLook = null;
    /** Where the hop held now is expected to land, or null. */
    private static Vec3 hopLand = null;
    private static boolean hopLanded = false;
    private static int hopsOffFor = -1;
    /** The weapon the room is planned and stood for: the Clear Weapon setting, or with Both the one {@link WeaponChoice#base}
     *  names from the hotbar. Never BOTH. Set at the start and looked at again every {@link #WEAPON_CHECK_TICKS}. */
    private static AutoClearConfig.Weapon weaponNow = AutoClearConfig.Weapon.HYPERION;
    /** Clear Weapon Both with both weapons in the hotbar: a bat or the Hyperion's move per mob ({@link WeaponChoice#batWins}). */
    private static boolean choosing = false;
    private static long weaponTick = Long.MIN_VALUE;
    static final int WEAPON_CHECK_TICKS = 20;
    /** Bats Both chose over a Hyperion move / Hyperion moves it kept with a bat in reach, ever - for the testkit. */
    private static int bothBats = 0;
    private static int bothHyperion = 0;

    public static int bothBats() {
        return bothBats;
    }

    public static int bothHyperion() {
        return bothHyperion;
    }

    /** For the testkit: the weapon the kill paths run on now, and whether Both is choosing per mob. */
    public static String weaponNow() {
        return weaponNow + (choosing ? " choosing" : "");
    }

    private static void resolveWeapon(LocalPlayer player, boolean now) {
        AutoClearConfig.Weapon set = AutoClearConfig.getInstance().getWeapon();
        // A prince is killed with his Crypt Weapon setting, whatever the clear's own weapon is, when he has that one with him.
        AutoClearConfig.Weapon crypt = !tombOpen() ? null : AutoClearConfig.Weapon.valueOf(
                com.killer560.hub.autoroutes.AutoRoutesConfig.getInstance().getCryptWeapon().name());
        boolean useCrypt = crypt == AutoClearConfig.Weapon.BOTH || crypt != null && hotbarSlot(player, crypt.itemId()) >= 0;
        set = useCrypt ? crypt : set;
        if (set != AutoClearConfig.Weapon.BOTH) {
            if (weaponNow != set) {
                LOGGER.info("[AutoClear] weapon {}{}", set.label(), useCrypt ? " (the Crypt Weapon setting, for the prince)" : "");
                coverKey = null;   // stand blocks are by the weapon's reach
                planKey = Long.MIN_VALUE;
            }
            weaponNow = set;
            choosing = false;
            return;
        }
        long tick = ClearExecutor.clientTick();
        if (!now && tick - weaponTick < WEAPON_CHECK_TICKS || useHeld) {
            return;   // never under a held use: the weapon in hand finishes its mob
        }
        weaponTick = tick;
        boolean hype = hotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId()) >= 0;
        boolean sceptre = sceptreSlot(player) >= 0;
        AutoClearConfig.Weapon base = WeaponChoice.base(set, hype, sceptre);
        boolean ch = WeaponChoice.chooses(set, hype, sceptre);
        if (base != weaponNow || ch != choosing) {
            LOGGER.info("[AutoClear] Clear Weapon Both: {} ({})", base.label(), ch ? "a bat instead where it is cheaper"
                    : hype || sceptre ? "the only one of the two in the hotbar" : "neither is in the hotbar");
            weaponNow = base;
            choosing = ch;
            coverKey = null;   // stand blocks are by the weapon's reach
            planKey = Long.MIN_VALUE;
        }
    }
    private static boolean travelStarted = false;
    private static final SlotLoan HAND = new SlotLoan();
    private static final Set<String> skippedRooms = new HashSet<>();
    private static final Set<Integer> skippedMobs = new HashSet<>();
    /** Skipped mobs that stood in a room refusing abilities, and where: tried again once they moved from there. */
    private static final java.util.Map<Integer, Vec3> skippedIn = new java.util.HashMap<>();
    /** Rooms given up for a mob nothing can hit where it stands ({@link #outOfReach}): taken again once it moved. */
    private static final java.util.Map<String, Stuck> stuckRooms = new java.util.HashMap<>();

    public record Stuck(int mob, Vec3 pos) {
    }
    /** Stand blocks of this room no trip lands on (near and exact both ended off them): walked to or given up at once,
     *  never etherwarped to again. Cleared with the room (resetRoam). */
    private static final Set<BlockPos> noLandStands = new HashSet<>();
    /** The block a trip left from, and (once one ended where it began) that block with the goal it could not reach: a
     *  mob that walks (a Shadow Assassin) gets a new stand every try, but none within 12 blocks of the old one is any
     *  more reachable from the same block (acstall-1201n: six roam trips, ~10 ticks each, the same 2-tick failure). */
    private static BlockPos tripFrom, noLandFrom, noLandNear;

    /** Whether no trip from where he stands lands on {@code spot}: it is a no-land stand, or near one that failed from here. */
    private static boolean noLandHere(BlockPos spot) {
        var p = Minecraft.getInstance().player;
        if (spot.equals(lastTripGoal) && sameGoalTrips < 2 && !noLandStands.contains(spot)) {
            return false;   // one near landing says nothing of the block itself: tripTo asks for that before any walk
        }
        return noLandStands.contains(spot) || p != null && noLandAt(spot, TeleportUtils.standBlock(p.position()));
    }

    private static boolean noLandAt(BlockPos spot, BlockPos below) {
        return noLandFrom != null && noLandFrom.equals(below) && spot.distSqr(noLandNear) <= 144;
    }

    /** A trip ended with him on {@code below}: where it began, so it went nowhere. */
    private static void noteTripEnd(BlockPos below) {
        if (lastTripGoal != null && below.equals(tripFrom)) {
            noLandFrom = tripFrom;
            noLandNear = lastTripGoal;
        }
    }

    /** For the testkit: a trip from {@code from} toward {@code goal} that ended where it began, then whether a stand
     *  at {@code near} and one at {@code far} read as no-land from {@code from}, and from {@code elsewhere} (bits 1, 2, 4). */
    public static int noLandRegionForTest(BlockPos from, BlockPos goal, BlockPos near, BlockPos far, BlockPos elsewhere) {
        tripFrom = from;
        lastTripGoal = goal;
        noteTripEnd(from);
        int bits = (noLandAt(near, from) ? 1 : 0) | (noLandAt(far, from) ? 2 : 0) | (noLandAt(near, elsewhere) ? 4 : 0);
        noLandFrom = null;
        lastTripGoal = null;
        return bits;
    }

    /** For the testkit: stand blocks this room's trips could not land on. */
    public static int noLandStands() {
        return noLandStands.size();
    }

    /** Stand blocks of this room with no way back out (see {@link #noExit}): left out of the plan like noLandStands, never
     *  warped to. Cleared with the room (resetRoam), as is {@link #exitChecked}. */
    private static final Set<BlockPos> noExitStands = new HashSet<>();
    /** Stand blocks of this room already checked for a way out (bounded: past the cap a block is not checked). */
    private static final Set<BlockPos> exitChecked = new HashSet<>();
    private static final int EXIT_CHECK_MAX = 256;
    /** A pocket is far smaller than this many landings (the biggest seen: 63): a search that expanded them all without an
     *  answer counts as a way out (never a guess against). Counted, not timed: a loaded PC took 34 ms for a 63-block pocket,
     *  and a search back to an anchor in another room never answers, so a time budget held every first trip into a room. */
    private static final int EXIT_MIN_NODES = 256;
    /** For the testkit: the way-out thread waits this long before each search (a loaded PC), so a trip surely asks first. */
    private static volatile long exitDelayMs = 0;

    public static void exitDelayMsForTest(long ms) {
        exitDelayMs = ms;
    }

    /**
     * Way-out searches run here, off the client thread (ptam-wayout-budget, his 11-27 Mage clear: run as 2 ms slices one
     * a tick, each search out of time took 12 ticks, and the trips that waited for them stood idle 47+29+12 ticks). Two
     * daemon threads, made on first use; a search reads only its own grid, like the planner's.
     */
    private static final class ExitPool {
        static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "killer560smod-wayout");
            t.setDaemon(true);
            return t;
        });
    }

    /** A way-out chain search on the way-out thread; a trip onto its block waits for the answer (a tick, mostly none). */
    private static final class ExitProbe {
        final BlockPos stand;
        final BlockPos from;
        final int askedTick;
        final java.util.concurrent.Future<Boolean> verdict;
        volatile long spentNs;
        /** When the search proved no way out: every landing it reached (x, y, z each), all of them without one too. */
        volatile int[] pocket;
        /** The client thread's share: starting the search and handing it over. */
        long clientNs;

        ExitProbe(BlockPos stand, BlockPos from, com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.ChainProbe search) {
            this.stand = stand;
            this.from = from;
            this.askedTick = exitTick;
            this.verdict = ExitPool.POOL.submit(() -> {
                long delay = exitDelayMs;
                if (delay > 0) {
                    Thread.sleep(delay);
                }
                long t = System.nanoTime();
                Boolean r;
                do {
                    r = search.step(1_000_000L);
                } while (r == null && search.expanded() < EXIT_MIN_NODES);
                if (r == Boolean.FALSE) {
                    pocket = search.reached();
                    for (int i = 0; i + 2 < pocket.length; i += 3) {
                        if (narrowOut.contains(new BlockPos(pocket[i], pocket[i + 1], pocket[i + 2]))) {
                            r = Boolean.TRUE;
                            break;
                        }
                    }
                }
                spentNs = System.nanoTime() - t;
                return r;
            });
        }
    }

    private static final java.util.ArrayDeque<ExitProbe> exitProbes = new java.util.ArrayDeque<>();

    /** The slower second look at a block the probe found no way out of ({@code narrowWayOut}), on a thread of its own. */
    private static final class NarrowPool {
        static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "killer560smod-wayout-narrow");
            t.setDaemon(true);
            return t;
        });
    }

    private record Narrow(BlockPos stand, int[] pocket, java.util.concurrent.Future<Boolean> way) {
    }

    private static final java.util.ArrayDeque<Narrow> narrowChecks = new java.util.ArrayDeque<>();
    private static final long NARROW_NANOS = 500_000_000L;
    /** Stand blocks of this room whose way out is a warp the probe's rays miss: a probe that reaches one has a way out. */
    private static final Set<BlockPos> narrowOut = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Mobs skipped because the block reaching them had no way out: tried again once the second look finds one. */
    private static final Set<Integer> skippedNoExit = new HashSet<>();
    private static final String WAITING_EXIT = "waiting for a way-out check";
    /** The block a mob's trip last waited on for its way-out verdict (see {@link #exitPending}). */
    private static BlockPos exitHeld = null;
    /** Client ticks counted by {@link #exitProbeTick}, for how long a verdict took. */
    private static int exitTick = 0;
    /** The most ticks one way-out verdict took after it was asked, this session (testkit: one or none). */
    private static int exitMaxWaitTicks = 0;

    /** The longest the client thread spent starting one way-out search, in ms (testkit: stays a few ms). */
    private static double exitMaxSliceMs = 0;

    public static double exitMaxSliceMs() {
        return exitMaxSliceMs;
    }

    public static int exitMaxWaitTicks() {
        return exitMaxWaitTicks;
    }

    /** Takes in every way-out verdict that came back, every tick (client thread). */
    private static void exitProbeTick() {
        exitTick++;
        if (!exitProbes.isEmpty()) {
            exitProbes.removeIf(AutoClearFeature::exitStep);
        }
        if (!narrowChecks.isEmpty()) {
            narrowChecks.removeIf(AutoClearFeature::narrowStep);
        }
    }

    /** True once the second look has answered; a way out takes back what the probe's answer refused. */
    private static boolean narrowStep(Narrow n) {
        if (!n.way.isDone()) {
            return false;
        }
        boolean out = false;
        try {
            out = n.way.get();
        } catch (Exception e) {
            LOGGER.warn("[AutoClear] second way-out look from {} failed: {}", n.stand.toShortString(), e.toString());
        }
        if (!out) {
            return true;
        }
        LOGGER.info("[AutoClear] way out of {} after all: a warp too narrow for the first search's rays", n.stand.toShortString());
        narrowOut.add(n.stand);
        noExitStands.remove(n.stand);
        for (int i = 0; i + 2 < n.pocket.length; i += 3) {
            BlockPos b = new BlockPos(n.pocket[i], n.pocket[i + 1], n.pocket[i + 2]);
            if (noExitStands.remove(b)) {
                exitChecked.remove(b);   // judged again when asked: not every landing reached from the stand leads back to it
            }
        }
        exitOut.add(n.stand);
        skippedMobs.removeAll(skippedNoExit);
        skippedNoExit.clear();
        coverIds = null;
        return true;
    }

    /** Records {@code p}'s verdict; true once it has one (a search past its landings counts as a way out, a failed one as no answer). */
    private static boolean exitStep(ExitProbe p) {
        if (!p.verdict.isDone()) {
            return false;
        }
        Boolean r = null;
        boolean answered = true;
        try {
            r = p.verdict.get();
        } catch (Exception e) {
            answered = false;
        }
        int waited = exitTick - p.askedTick;
        exitMaxWaitTicks = Math.max(exitMaxWaitTicks, waited);
        String ms = String.format(Locale.US, "%.1f ms on the way-out thread, %.1f ms on the client thread, answered %d tick(s)"
                + " after it was asked", p.spentNs / 1e6, p.clientNs / 1e6, waited);
        if (r == Boolean.FALSE) {
            noExitStands.add(p.stand);
            coverIds = null;   // a plan made before this answer may still hold the block
            int more = addPocket(p);
            var narrow = p.pocket == null ? null : com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.narrowWayOut(
                    new Vec3(p.stand.getX() + 0.5, p.stand.getY() + com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.STAND_OFFSET,
                            p.stand.getZ() + 0.5), p.from, ClearExecutor.pathConfig(), ClearExecutor.hopRange(), p.pocket, NARROW_NANOS);
            if (narrow != null) {
                narrowChecks.add(new Narrow(p.stand, p.pocket, NarrowPool.POOL.submit(narrow::getAsBoolean)));
            }
            LOGGER.info("[AutoClear] no way out of {}: no warp, walk or warp chain from it leads back to {} ({}) - never landing"
                    + " there{}", p.stand.toShortString(), p.from.toShortString(), ms,
                    more > 0 ? " (nor on the " + more + " block(s) its warps reach)" : "");
        } else {
            if (answered) {
                exitOut.add(p.stand);
            }
            LOGGER.info("[AutoClear] way out of {} back to {}: {} ({})", p.stand.toShortString(), p.from.toShortString(),
                    !answered ? "no answer (the search failed)" : r == null ? "no pocket (" + EXIT_MIN_NODES
                            + " landings searched)" : "a warp chain back", ms);
        }
        return true;
    }
    /**
     * The landings a way-out search that found none reached have no way out either (a way from one of them is a way from
     * the block): they are refused at once, so the plan does not ask them one verdict at a time (2 ticks each). The
     * blocks next to the anchor keep their own check. Returns how many.
     */
    private static int addPocket(ExitProbe p) {
        int[] xyz = p.pocket;
        int added = 0;
        for (int i = 0; xyz != null && i + 2 < xyz.length && noExitStands.size() < EXIT_CHECK_MAX; i += 3) {
            BlockPos b = new BlockPos(xyz[i], xyz[i + 1], xyz[i + 2]);
            if (p.from.distManhattan(b) > 2 && noExitStands.add(b)) {
                added++;
            }
        }
        return added;
    }

    /** Stand blocks of this room proved to have a way out, the one its first check stood on in front (cleared in resetRoam). */
    private static final Set<BlockPos> exitOut = new java.util.LinkedHashSet<>();
    /** The tick {@link #exitBack} last found no block, so a burst of checks looks for one once. */
    private static int exitBackMiss = -1;

    /**
     * The block a way out has to lead back to: the one this room's clear was first judged from, not where he stands now (a
     * block already inside a pocket has a walk back to the pocket itself), or the next one proved once an etherwarp no
     * longer lands on that. For the first check the block he stands on, or the nearest one he can warp onto where that is
     * none (the air, a block's edge). Null with neither: nothing can be judged from here.
     */
    private static BlockPos exitBack(LocalPlayer player) {
        for (BlockPos b : exitOut) {
            if (TeleportUtils.etherwarpable(b)) {
                return b;
            }
        }
        BlockPos on = TeleportUtils.standBlock(player.position());
        if (!TeleportUtils.standable(on)) {
            on = exitBackMiss == exitTick ? null : TeleportUtils.nearestEtherwarpable(on);
            if (on == null || TeleportUtils.getEtherwarpDirection(player.position().add(0, TeleportUtils.eyeHeight(true), 0),
                    on, ClearExecutor.hopRange() + 1.0) == null) {
                exitBackMiss = exitTick;
                return null;
            }
        }
        exitOut.add(on.immutable());
        return on;
    }

    /** Whether nothing says {@code b} has a way out or none, nor will (no check of it is running). It is not taken for a yes. */
    private static boolean exitUnknown(Minecraft client, LocalPlayer player, BlockPos b) {
        if (noExit(client, player, b) || exitOut.contains(b)) {
            return false;
        }
        for (ExitProbe p : exitProbes) {
            if (p.stand.equals(b)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a cast's landing is a block {@link #noExit} refuses (a landing in the air is not judged), or lies in a
     * room that refuses every ability (a trap room, the Teleport Maze): nothing would carry him on from there.
     */
    private static boolean castTraps(Minecraft client, LocalPlayer player, WeaponReach.Aim aim) {
        BlockPos under = aim.expectFeet() == null ? null : TeleportUtils.standBlock(aim.expectFeet());
        if (under != null) {
            DungeonLayout layout = DungeonLayout.capture();
            if (AutoClearUtils.refusesAbilities(layout, layout.roomAtWorld(aim.expectFeet().x, aim.expectFeet().z))) {
                return true;
            }
        }
        // A block whose way-out search is still running is held (no hop onto it) until its verdict, a few ticks at most.
        return under != null && TeleportUtils.etherwarpable(under)
                && (noExit(client, player, under) || exitPending(under) || !exitOut.contains(under));
    }

    /**
     * Whether {@code stand}'s way-out search is still running (an answer already back is taken in here).
     * A trip onto such a block waits for it (acquiz-two-fails-1127: on a loaded PC the first 2 ms slice did not answer,
     * the block counted as having a way out, and the trip landed him in the Dragon pocket 0.5 s into the clear).
     */
    private static boolean exitPending(BlockPos stand) {
        for (java.util.Iterator<ExitProbe> it = exitProbes.iterator(); it.hasNext(); ) {
            ExitProbe p = it.next();
            if (p.stand.equals(stand)) {
                if (exitStep(p) || p.askedTick == exitTick && awaitVerdict(p) && exitStep(p)) {
                    // Answered since the tick began: go now if it has a way out; any other block is held this tick so
                    // the caller's next pass reads the verdict (returning false here sent a trip onto a proved trap).
                    it.remove();
                    return !exitOut.contains(stand);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * A check asked this tick mostly answers in well under a millisecond: waiting that long lets the trip go this tick
     * instead of the next (a tick lost on most trips after a kill). Bounded, so a loaded PC still waits a tick.
     */
    private static boolean awaitVerdict(ExitProbe p) {
        try {
            p.verdict.get(EXIT_SAME_TICK_WAIT_US, java.util.concurrent.TimeUnit.MICROSECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return false;
        } catch (Exception e) {
            return true;
        }
        return true;
    }

    private static final long EXIT_SAME_TICK_WAIT_US = 3000;

    /**
     * A trip's warp onto {@code land} waits while {@code goal}'s way-out check runs when it lands in the goal's room: a
     * pocket lies inside one room, and a goal with a way out gives one to every landing on the way to it. A goal found to
     * have none ends the trip once the warps before it have landed, and the room is planned again without it.
     */
    private static boolean hopWaits(BlockPos goal, BlockPos land) {
        if (!running || phase != Phase.TRAVEL) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.current();
        int room = layout.roomAtWorld(goal.getX() + 0.5, goal.getZ() + 0.5);
        if (room >= 0 && layout.roomAtWorld(land.getX() + 0.5, land.getZ() + 0.5) != room) {
            return false;
        }
        boolean pending = exitPending(goal);
        boolean trap = noExitStands.contains(goal);
        if ((pending || trap) && !hopWaitLogged) {
            hopWaitLogged = true;
            LOGGER.info("[AutoClear] trip onto {} waits for its way-out check at its warp onto {}", goal.toShortString(),
                    land.toShortString());
        }
        if (!trap) {
            if (pending && hopWaitTick != ClearExecutor.clientTick()) {
                hopWaitTick = ClearExecutor.clientTick();
                primedWaitTicks += primeTrip() ? 1 : 0;   // the held warp goes the tick the answer is in
            }
            return pending;
        }
        if (!ClearExecutor.warpInFlight()) {
            LOGGER.info("[AutoClear] trip onto {} stopped before its last warp: no way back out of it", goal.toShortString());
            ClearExecutor.cancel();
            coverIds = null;
        }
        return true;
    }

    /** A trip onto {@code goal}, its way-out check still running, of two or more warps: it goes now ({@link #holdLastWarps}). */
    private static boolean onlyLastWarpsWait(Vec3 feet, BlockPos goal) {
        return !noExitStands.contains(goal) && warpsTo(feet, goal) >= 2;
    }

    /** The trip just started onto {@code goal}: its warps into the goal's room wait for the way-out check ({@link #hopWaits}). */
    private static void holdLastWarps(BlockPos goal) {
        ClearExecutor.holdHops(land -> hopWaits(goal, land));
        hopWaitLogged = false;
        lastWarpWaitTrips++;
        LOGGER.info("[AutoClear] trip onto {} goes before its way-out check is in: only its warps into that room wait for it",
                goal.toShortString());
    }

    private static boolean hopWaitLogged;
    private static long hopWaitTick = -1;
    private static int lastWarpWaitTrips = 0;

    /** For the testkit: trips that left before their goal's way-out check was in, holding only the warps into its room. */
    public static int lastWarpWaitTrips() {
        return lastWarpWaitTrips;
    }

    /**
     * Asks the way out of the next few blocks of the room plan each tick, so a later trip onto one finds the answer
     * waiting instead of standing a tick for it. Only once the room has its anchor and a live plan.
     */
    private static void exitAskAhead(Minecraft client, LocalPlayer player) {
        if (exitOut.isEmpty() || coverIds == null) {
            return;
        }
        int asked = 0;
        for (int i = 0; i < coverSpots.size() && asked < EXIT_ASK_PER_TICK; i++) {
            BlockPos b = coverSpots.get(i);
            if (!exitChecked.contains(b) && !noExitStands.contains(b)) {
                noExit(client, player, b);
                exitAskedAhead++;
                asked++;
            }
        }
    }

    private static final int EXIT_ASK_PER_TICK = 2;

    private static int exitAskedAhead = 0;

    /** For the testkit: plan blocks whose way out was asked ahead of their trip, this session. */
    public static int exitAskedAhead() {
        return exitAskedAhead;
    }

    /** For the testkit: stand blocks of this room found to have no way back out. */
    public static int noExitStands() {
        return noExitStands.size();
    }

    private static int exitViaFeet = 0;

    /** For the testkit: way-out checks answered by a straight warp back to where he stands, this session. */
    public static int exitViaFeet() {
        return exitViaFeet;
    }

    /**
     * Whether a trip onto {@code stand} would leave him where nothing leads back to the block he stands on now: no direct
     * etherwarp back, no walk back, and the one-room warp search runs out of landings before it finds a chain back
     * (acquizlate3-1123: the Dragon room's pocket at -63,-22,-175, closed by barrier blocks and walls with a one-block slit
     * the entry ray skims; no warp or walk leaves it and Autopilot stopped there). Worked out once per block per room, when
     * the block is first chosen; after that a set lookup. False is no proof of a way out: {@link #exitOut} holds those.
     */
    private static boolean noExit(Minecraft client, LocalPlayer player, BlockPos stand) {
        if (noExitStands.contains(stand)) {
            return true;
        }
        if (client.level == null || exitChecked.size() >= EXIT_CHECK_MAX || exitChecked.contains(stand)) {
            return false;
        }
        BlockPos from = exitBack(player);
        if (from == null) {
            return false;   // asked again from where he stands next
        }
        exitChecked.add(stand.immutable());
        if (from.distManhattan(stand) <= 2) {
            exitOut.add(stand.immutable());
            return false;
        }
        Vec3 land = new Vec3(stand.getX() + 0.5, stand.getY() + com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.STAND_OFFSET, stand.getZ() + 0.5);
        String way = null;
        if (TeleportUtils.getEtherwarpDirection(land.add(0, TeleportUtils.eyeHeight(true), 0), from,
                ClearExecutor.hopRange() + 1.0) != null) {
            way = "a warp straight back";
        } else if (TeleportUtils.hasWayOutCached(stand) && ShortWalk.walkExists(client.level, player, stand.above(), from.above())) {
            way = "a walk back";
        } else {
            // Back to where he stands, a block already given a way out: no search (one back to an anchor in another room
            // takes ~10 ms and held the trip a tick).
            BlockPos feet = TeleportUtils.standBlock(player.position());
            if (exitOut.contains(feet) && TeleportUtils.getEtherwarpDirection(land.add(0, TeleportUtils.eyeHeight(true), 0), feet,
                    ClearExecutor.hopRange() + 1.0) != null) {
                way = "a warp straight back to " + feet.toShortString() + ", which has a way out";
                exitViaFeet++;
            }
        }
        if (way != null) {
            exitOut.add(stand.immutable());
            LOGGER.info("[AutoClear] way out of {} back to {}: {}", stand.toShortString(), from.toShortString(), way);
            return false;
        }
        // The warp chain search runs on the way-out thread; until it answers, a trip onto the block waits (exitPending), and
        // noExitStands/the later calls carry the verdict (a search past EXIT_MIN_NODES landings counts as a way out).
        long t = System.nanoTime();
        var chain = com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.ChainProbe.start(land, from, ClearExecutor.pathConfig(),
                ClearExecutor.hopRange());
        if (chain == null) {
            LOGGER.info("[AutoClear] way out of {} back to {}: no answer (not a landing)", stand.toShortString(), from.toShortString());
            return false;
        }
        ExitProbe probe = new ExitProbe(stand.immutable(), from, chain);
        probe.clientNs = System.nanoTime() - t;
        exitProbes.add(probe);
        exitMaxSliceMs = Math.max(exitMaxSliceMs, probe.clientNs / 1e6);
        return false;
    }
    private static int roomsCleared = 0;
    /** When this run began, for the time-left estimate's seconds per room (see {@link #publishPlan}). */
    private static long runStartMs = 0L;
    private static int mobsKilled = 0;
    /** Starred kills in the current room - with no dungeon map to read the clear from, these are the evidence. */
    private static int killsInRoom = 0;

    private static boolean useHeld = false;
    /** The last decision turned or is holding the body; false gives it back to his view (BodyAim.tick). */
    private static boolean bodyWanted = false;
    private static final BodyAim BODY = new BodyAim(() -> { });

    private static final boolean[] wasDown = new boolean[6];

    private static volatile int positionPackets = 0;
    private static volatile Vec3 posBeforePacket = null;
    private static int positionPacketsSeen = 0;
    /** {@link ClearExecutor#serverCorrections()} when last looked: a trip's corrections count toward this run's too. */
    private static int executorCorrectionsSeen = 0;
    private static int corrections = 0;

    // ---- cached plans (rebuilt when he, the target or the target's block moves) ----
    private static long planKey = Long.MIN_VALUE;
    private static WeaponReach.Aim cachedAttack = null;
    private static int cachedHops = -1;
    /** Ticks falling between the hops of that chain (WeaponReach.hyperionHopChain), part of its price. */
    private static int cachedHopFall = 0;
    /** Where that chain lands last (its blast is the kill), for the plan check of a chain of 2+. */
    private static Vec3 cachedHopEnd = null;
    /** The best single Wither Impact for the target (hyperionBest), worked out once per plan key; null = none reaches it. */
    private static WeaponReach.Cast cachedCast = null;
    private static boolean cachedCastDone = false;
    /** The room's live starred mobs as of the last decision (the cast planner's mob set). */
    private static List<Entity> roomMobs = List.of();
    /** The room's known spawn spots (BloodRushData.worldBoxes: each box's bottom center), and those a mob was seen near this room. */
    private static String spotsKey = null;
    private static List<Vec3> roomSpots = List.of();
    private static final Set<Vec3> spotsSeen = new java.util.HashSet<>();
    /** For the testkit: Wither Impacts cast across (a look other than straight down where he stands) and hops, ever. */
    private static int acrossCasts = 0;
    private static int hopCasts = 0;

    public static int acrossCasts() {
        return acrossCasts;
    }

    public static int hopCasts() {
        return hopCasts;
    }

    private static String lastReason = null;
    private static long lastReasonMs = 0L;
    /** The run {@link #lastReason} ended was one he started (not a room handed over by Auto Secret / Autopilot). */
    private static boolean lastReasonStandalone = false;
    private static Object lastLevel = null;

    private AutoClearFeature() {
    }

    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        // START: the use key must be down before handleKeybinds, and the body turned before the movement packet.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoClearFeature.tick", AutoClearFeature::tick));
        // Escape, the chat key and the Emergency Cancel Key stop it too (killer560, 2026-11-01); a click no longer does.
        com.killer560.hub.macrostop.MacroStop.register("Auto Clear", com.killer560.hub.macrostop.MacroStop.Kind.MOVEMENT, () -> running, why -> stop("you pressed " + why));
        // Started and stopped by Dungeons Autopilot (its one switch and keybind, apmenu-1121).
        com.killer560.hub.util.ChatObserver.subscribe(AutoClearFeature::onChat);
    }

    /**
     * Hypixel refused the Hyperion hop in flight ("There are blocks in the way!", Auto Beams' matcher): the Implosion went
     * off, the teleport will not come. A cast straight down gets the same line, so while one sent before the hop is not
     * answered yet the line is that cast's.
     */
    private static void onChat(net.minecraft.network.chat.Component message) {
        if (!running && !ImpactAnswer.waiting()) {
            return;
        }
        String line = com.killer560.hub.util.ChatObserver.strip(message).trim();
        // (a room's last cast is answered after its clear has ended, too)
        ImpactAnswer.onChat(line, MobEspFeature.isMinibossName(targetName));
        if (running && phase == Phase.HOP && com.killer560.hub.autopuzzles.AutoBeams.isBlocksInTheWay(line)
                && !ImpactAnswer.unanswered()) {
            hopRefused = true;
        }
    }

    private static boolean hopRefused = false;
    /** The last refused hop: the server can say "blocks in the way" and still move him along it. */
    private static Vec3 refusedFrom = null;
    private static Vec3 refusedLook = null;
    private static long refusedTick = Long.MIN_VALUE / 2;
    /** Hops the server refused and Auto Clear ended on that line. For the testkit. */
    private static int hopsRefused = 0;

    public static int hopsRefused() {
        return hopsRefused;
    }

    // =========================================================================================== public API (Auto Secret)

    /** Whether Auto Clear can take a room right now: cheat build, switched on, in a dungeon's clear (not the boss). */
    public static boolean isAvailable() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && AutoClearConfig.getInstance().isEnabled()
                && DungeonState.isInDungeon() && !DungeonModel.isInBoss();
    }

    /**
     * Clears one room's starred mobs, then calls {@code onDone}; calls {@code onGiveUp(reason)} instead when it cannot
     * (room not on the map, no weapon, no path, mobs out of reach, his input, the boss). Never both, and never after
     * {@link #cancel()} - the caller canceled, so it already knows. A room already cleared calls {@code onDone} on its first
     * step.
     */
    public static void clearRoom(String roomName, Runnable onDone, Consumer<String> onGiveUp) {
        if (!isAvailable()) {
            if (onGiveUp != null) {
                onGiveUp.accept("Auto Clear is not available (switched off, not in a dungeon, or in the boss)");
            }
            return;
        }
        if (running) {
            stopQuietly();
        }
        singleRoom = roomName;
        AutoClearFeature.onDone = onDone;
        AutoClearFeature.onGiveUp = onGiveUp;
        begin("room " + roomName);
    }

    /** The room {@link #planAhead} asked a plan for, which its clear begins with; null for none. */
    private static String aheadRoom = null;

    /**
     * For Dungeon Autopilot, while the last step of what it does now has yet to go: the kill plan of {@code room}, the clear
     * that comes next, from {@code spot}, where he will be then (in the air too), over its mobs in sight or else its spawn
     * spots. Asked for by the clear's own first step instead, it came a tick or two after the old choice's trip had to go.
     * @return false when there is nothing to plan (another weapon, a room with no mob in sight and no known spot)
     */
    public static boolean planAhead(String room, Vec3 spot) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        DungeonLayout layout = DungeonLayout.capture();
        int r = AutoClearTargets.roomByName(layout, room);
        if (running || player == null || !isAvailable() || r < 0) {
            return false;
        }
        weaponNow = AutoClearConfig.Weapon.HYPERION;
        choosing = false;
        resolveWeapon(player, true);
        if (weaponNow != AutoClearConfig.Weapon.HYPERION) {
            return false;
        }
        List<Entity> mobs = starredIn(client, layout, r);
        if (mobs.isEmpty() && room.equals(aheadRoom) && spawnJob >= 0 && spot.equals(askFeet)) {
            return true;   // planned from there already, and nothing new is in sight
        }
        hopsOffFor = -1;
        forgetRoomTargets();
        roomMobs = mobs;
        noteSpawnSpots(client, layout, r, roomMobs);
        boolean seen = !roomMobs.isEmpty();
        long alive = seen ? aliveTargets(player) : unseenSpots();
        roomMobs = List.of();   // no entity is kept while nothing runs
        if (alive == 0) {
            return false;
        }
        if (seen) {
            askPlan(client, player, AutoClearConfig.getInstance(), spot, alive);
        } else {
            askSpawnPlan(client, player, spot, alive);
        }
        aheadRoom = room;
        LOGGER.info("[AutoClear] {}: planning its clear ahead from {}, {} {}", room, fmt(spot), Long.bitCount(alive),
                seen ? "mob(s)" : "spawn spot(s), no mob in sight");
        return true;
    }

    /** Every tick after {@link #planAhead} from {@code spot}: the path to that plan's first stand, searched once the plan is in. */
    public static void tripAhead(Vec3 spot) {
        KillPlanner.Plan p = running || aheadRoom == null ? null : KillPlanner.latest();
        if (p == null || p.room() != targetsRoom || !p.start().equals(spot)) {
            return;
        }
        if (p.steps().isEmpty()) {
            // The old choice is kept: its first stand, worked out once per plan.
            if (aheadStandJob != p.job()) {
                aheadStandJob = p.job();
                double[][] path = estimatePath(spot, aheadRoom);
                aheadStand = path == null || path.length == 0 ? null : BlockPos.containing(path[0][0], path[0][1] - 1, path[0][2]);
            }
            if (aheadStand != null) {
                ClearExecutor.searchAhead(spot, aheadStand);
            }
        } else if (p.steps().get(0).kind() == KillPlanner.ETHER && !noExitStands.contains(p.steps().get(0).stand())) {
            ClearExecutor.searchAhead(spot, p.steps().get(0).stand());
        }
    }

    private static long aheadStandJob = -1;
    private static BlockPos aheadStand;

    /** The room's spawn spots, mobs and plans of an earlier clear are gone. */
    private static void forgetRoomTargets() {
        spotsKey = null;
        roomSpots = List.of();
        spotsSeen.clear();
        resetRoomTargets(List.of());
    }

    /** A hop in flight, or a cast made standing that this tick turns for or sends. */
    static boolean mayCast() {
        return isBusy() && (phase == Phase.HOP && !crouchCast || standTick == ClearExecutor.clientTick());
    }

    /** The cast last turned for or sent is a Wither Impact that goes with the sneak left down, and when. */
    private static boolean crouchCast;
    private static long crouchCastTick = Long.MIN_VALUE / 2;
    /** Wither Impacts sent that way, ever - for the testkit. */
    private static int crouchedImpacts;

    public static int crouchedImpacts() {
        return crouchedImpacts;
    }

    static boolean castsCrouched() {
        return isBusy() && crouchCast
                && (phase == Phase.HOP || phase == Phase.ATTACK || ClearExecutor.clientTick() - crouchCastTick <= 1);
    }

    /**
     * Notes that a cast along this look is being turned for or sent. A crouched Wither Impact teleports like a standing one
     * (recorded on Hypixel), so the kept sneak stays for the warp after it wherever the dash lands the same from a standing
     * eye and either crouched one (Hypixel's 1.54, vanilla's 1.27); everything else stands him up first.
     * @return whether he must stand for it
     */
    private static boolean standsFor(Minecraft client, LocalPlayer player, String itemId, float yaw, float pitch) {
        crouchCast = AutoClearConfig.Weapon.HYPERION.itemId().equals(itemId) && ClearExecutor.sneakIsOurs()
                && player.getLastSentInput().shift() && hisUseClicksQueued(client) == 0
                && sameDash(client, player, yaw, pitch);
        if (crouchCast) {
            crouchCastTick = ClearExecutor.clientTick();
        }
        return !crouchCast && pitch < 89.5f;   // aimed from the standing eye; straight down goes crouched as well
    }

    private static boolean sameDash(Minecraft client, LocalPlayer player, float yaw, float pitch) {
        Vec3 look = TeleportUtils.getLook(yaw, pitch);
        Vec3 standing = dashFrom(client, player, look, WeaponReach.STANDING_EYE);
        return java.util.Objects.equals(standing, dashFrom(client, player, look, 1.54))
                && java.util.Objects.equals(standing, dashFrom(client, player, look, 1.27));
    }

    private static Vec3 dashFrom(Minecraft client, LocalPlayer player, Vec3 look, double eye) {
        return com.killer560.hub.dungeon.DashModel.plainLanding(client.level, player.position(), eye, look,
                WeaponReach.HYPERION_TELEPORT);
    }

    /** The client tick such a cast or click was last turned for or sent. */
    private static long standTick = Long.MIN_VALUE;

    public static boolean isBusy() {
        return running;
    }

    /** Whether Auto Clear would clear {@code room} at all: a NORMAL, RARE or CHAMPION room (Dungeon Autopilot asks). */
    public static boolean isMobRoom(DungeonLayout layout, int room) {
        return AutoClearTargets.isMobRoom(layout, room);
    }

    /** The rooms on the way to Blood, Entrance first, as far as the map shows it; null while no door on it does. */
    public static List<Integer> bloodRushRooms(DungeonLayout layout) {
        return AutoClearTargets.bloodRushRooms(layout);
    }

    /** A Blood Rush run of the whole map: its rooms, or its doors. One room's clear is not. */
    public static boolean isRushRun() {
        return running && singleRoom == null
                && (doorOnly || AutoClearConfig.getInstance().getMode() == AutoClearConfig.Mode.BLOOD_RUSH_SPLIT);
    }

    /** Clear Yellow Room's room while it is not cleared and open to him, or null. */
    public static String yellowRoomLeft() {
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout.currentRoom();
        for (int r = 0; here >= 0 && AutoClearConfig.getInstance().isClearYellowRoom() && r < layout.roomCount(); r++) {
            if (AutoClearTargets.isYellowRoom(layout, r) && !AutoClearTargets.isCleared(layout, r)
                    && (r == here || DungeonMapPathfinder.findPath(layout, here, r, false) != null)) {
                return layout.name(r);
            }
        }
        return null;
    }

    /** Stops whatever is running, with no callback (the caller canceled). */
    public static void cancel() {
        if (running) {
            stopQuietly();
            say(ModChat.dim("Canceled"));
        }
    }

    /**
     * Dungeons Autopilot's step: one whole-map run in {@code mode} (door only or not), then {@code done}, or
     * {@code giveUp(reason)}. False when it did not start (the Blood door already open for a door run, not in a clear).
     */
    public static boolean startRun(AutoClearConfig.Mode mode, boolean doorOnlyRun, Runnable done, Consumer<String> giveUp) {
        AutoClearConfig.getInstance().setRunOverride(mode, doorOnlyRun);
        start();
        if (!running) {
            AutoClearConfig.getInstance().setRunOverride(null, null);
            return false;
        }
        onDone = done;
        onGiveUp = giveUp;
        return true;
    }

    public static void toggle() {
        if (running) {
            stop("stopped");
        } else {
            start();
        }
    }

    public static void start() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        if (!AutoClearConfig.getInstance().isEnabled()) {
            say(ModChat.bad("Switch Dungeons Autopilot on first"));
            return;
        }
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) {
            say(ModChat.bad("Waits while Map Cycler is working"));
            return;
        }
        if (!DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            say(ModChat.bad("Only in a dungeon's clear (not outside one, not in the boss)"));
            return;
        }
        if (com.killer560.hub.autosecret.ArmedStart.defer(CHAT, AutoClearFeature::start)) {
            return;   // the green room: armed (or disarmed), started by the run's own start
        }
        singleRoom = null;
        onDone = null;
        onGiveUp = null;
        boolean only = AutoClearConfig.getInstance().isDoorOnly();
        Minecraft mc = Minecraft.getInstance();
        if (only && doorOnlyDone.get() == mc.level && mc.level != null && !bloodLocked()) {
            say(ModChat.dim("The Blood door is already open"));
            return;
        }
        begin(only ? "Door Only" : AutoClearConfig.getInstance().getMode().label());
        doorOnly = only;
    }

    /** Door Only (killer560, 2026-11-15): no rooms, mobs or secrets; wither doors toward Blood, then it ends for the run. */
    private static boolean doorOnly = false;
    private static java.lang.ref.WeakReference<Object> doorOnlyDone = new java.lang.ref.WeakReference<>(null);

    /** A new floor in the same world (the sim) locks the Blood door again: "already open" no longer holds. */
    private static boolean bloodLocked() {
        DungeonLayout layout = DungeonLayout.capture();
        int blood = layout.bloodDoor();
        return blood >= 0 && layout.isLocked(blood);
    }

    /** The testkit's Grim server has no dungeon map: the door cell Door Only goes for (-1 = the map's next door). */
    private static volatile int forcedDoor = -1;

    public static void forceDoorForTest(int door) {
        forcedDoor = door;
    }

    private static void doorOnlyStep(Minecraft client, DungeonLayout layout) {
        int blood = layout.bloodDoor();
        // The server taking the door away is enough: nothing Door Only does lies behind it.
        if (blood >= 0 && (!layout.isLocked(blood) || DungeonLayout.doorOpening(blood))
                && com.killer560.hub.chunkcache.ChunkCacheManager.isLoadedOrCached(client.level, DungeonLayout.doorBlock(blood))) {
            doorOnlyDone = new java.lang.ref.WeakReference<>(client.level);
            finish("the Blood door is open");
            return;
        }
        int door = forcedDoor >= 0 ? forcedDoor : com.killer560.hub.livemap.autoclear.BloodRush.nextDoor(layout);
        if (door < 0) {
            heldUp(client.player, -1, "waiting for a locked door on the map");
            return;
        }
        openDoor(layout, door, "Blood");
    }

    /** A rush run standing still this long at one door ends, so the rest of Dungeons Autopilot's run goes on. */
    static final int RUSH_HELD_TICKS = 60;
    /** The door the rush waits for, where he stood and the ticks it began and was last asked. Kept past the run's end: the
     *  Door run after the split does not wait at the same door a second time. Back from anything longer it waits anew. */
    private static int heldDoor = -1;
    private static Vec3 heldAt;
    private static long heldSince;
    private static long heldLast;
    private static long heldLag;

    /** The rush can only wait now, for {@code why}. With nothing to do after it (Disable After Blood Rush) it keeps waiting. */
    private static void heldUp(LocalPlayer player, int door, String why) {
        action = why;
        long now = ClearExecutor.clientTick();
        if (door != heldDoor || heldAt == null || now - heldLast > 20 || player.position().distanceTo(heldAt) > 3) {
            heldDoor = door;
            heldAt = player.position();
            heldSince = now;
            heldLag = com.killer560.hub.util.ServerLag.mark();
        }
        heldLast = now;
        if (now - heldSince >= RUSH_HELD_TICKS + com.killer560.hub.util.ServerLag.ticksSince(heldLag) && onGiveUp != null
                && isRushRun() && !com.killer560.hub.autosecret.AutoSecretConfig.getInstance().isDisableAfterBloodRush()) {
            stop(why);
        }
    }

    private static void begin(String what) {
        Minecraft client = Minecraft.getInstance();
        running = true;
        justBegun = true;
        forgetPaceIfNewRun();
        weaponMissingSince = Long.MIN_VALUE;
        phase = Phase.IDLE;
        roomName = null;
        targetId = -1;
        targetName = "";
        action = "starting";
        mobTicks = 0;
        noMobTicks = 0;
        pathFailures = 0;
        noChainTrip = null;
        coldFails = 0;
        coldWaitUntil = Long.MIN_VALUE;
        gateWait = false;
        blockedDoor = -1;
        hopsOffFor = -1;
        roomMobs = List.of();
        if (singleRoom == null || !singleRoom.equals(aheadRoom)) {
            forgetRoomTargets();
        }
        aheadRoom = null;
        walkOffFor = -1;
        walkDecisionKey = null;
        walkDecisionPlan = null;
        travelStarted = false;
        skippedRooms.clear();
        skippedMobs.clear();
        skippedIn.clear();
        stuckRooms.clear();
        publishedTick = Long.MIN_VALUE / 2;
        lastTripGoal = null;   // a goal from an earlier clear made this clear's first trip there "never land" (achype6)
        sameGoalTrips = 0;
        doorTarget = -1;
        doorOnly = false;
        keyId = -1;
        keyTakenRoom = null;
        seenPickups = com.killer560.hub.doorkeys.DungeonKeys.ownPickups();
        keyTrip = false;
        keyAnyRange = false;
        keysTried.clear();
        keysRetried.clear();
        gaveUpOn.clear();
        keyBackRoom = null;
        keyStandsOf = -1;
        felTrips.clear();
        felWaitTicks = 0;
        keyWalkFails.clear();
        walkOutFails.clear();
        walkOutKey = null;
        keyEntrySaid.clear();
        keyNoWalkAt = Long.MIN_VALUE;
        walkForKeyRoom = -1;
        walkingOpen = false;
        walkedOutOf = Long.MIN_VALUE;
        boomTrip = false;
        keyRoomTrip = false;
        keyRoomTripName = null;
        resetQuiz();
        resetRoam();
        midasFor = null;
        princeFor = null;
        princeHunt = false;   // a run that ended in a hunt would leave this one on the Crypt Weapon
        if (singleRoom == null) {
            princeTried.clear();   // a room handed over is one visit of a run: its tombs keep their one try
            ShutWay.reset();
        }
        edgeLogged.clear();
        doomed.values().removeIf(f -> f.bats() > 0);   // one left to a cast is still answered for
        unseen.clear();
        batLogs.clear();
        missedAims.clear();
        noReaction.clear();
        lookAgain.clear();
        aimKey = Long.MIN_VALUE;
        pendingClears.clear();
        deathsInRoom = 0;
        roomSightMask = 0;
        emptySince = -1;
        oneTapLogged.clear();
        oneTapFailed.clear();
        leadLogged.clear();
        doorClicks = 0;
        doorClickSeq = -1;
        roomsCleared = 0;
        runStartMs = System.currentTimeMillis();
        mobsKilled = 0;
        corrections = 0;
        coverKey = null;
        coverIds = null;
        coverSpots = List.of();
        coverMobs = List.of();
        coverGen++;
        oneWarpFrom = null;
        refined = null;
        planKey = Long.MIN_VALUE;
        positionPacketsSeen = positionPackets;
        executorCorrectionsSeen = ClearExecutor.serverCorrections();
        if (client.player != null) {
            HAND.mark(client.player);
        }
        // A key already held when it starts is the walk that got him here, not a takeover (Auto Routes' rule).
        KeyMapping[] keys = watchedKeys(client);
        for (int i = 0; i < keys.length; i++) {
            wasDown[i] = keys[i].isDown();
        }
        AutoClearConfig cfg = AutoClearConfig.getInstance();
        weaponNow = AutoClearConfig.Weapon.HYPERION;
        choosing = false;
        if (client.player != null) {
            resolveWeapon(client.player, true);
        }
        say(ModChat.good("Started"), ModChat.dim(" - " + what + ", "), ModChat.value(cfg.getWeapon().label()));
        LOGGER.info("[AutoClear] started: {} weapon={} hops={}", what, cfg.getWeapon(), cfg.isHyperionHops());
    }

    /** Ends the run and tells the caller why ({@code onGiveUp}), unless it ended because the work is done. */
    private static void stop(String reason) {
        if (!running) {
            return;
        }
        Consumer<String> giveUp = onGiveUp;
        lastReasonStandalone = singleRoom == null;
        stopQuietly();
        lastReason = reason;
        lastReasonMs = System.currentTimeMillis();
        say(ModChat.text("Stopped: "), ModChat.value(reason));
        LOGGER.info("[AutoClear] stopped: {} (rooms cleared {}, starred kills {}, corrections {})", reason, roomsCleared,
                mobsKilled, corrections);
        if (giveUp != null) {
            giveUp.accept(reason);
        }
    }

    private static void finish(String why) {
        Runnable done = onDone;
        lastReasonStandalone = singleRoom == null;
        stopQuietly();
        lastReason = why;
        lastReasonMs = System.currentTimeMillis();
        say(ModChat.good("Done: "), ModChat.text(why));
        LOGGER.info("[AutoClear] done: {} (rooms cleared {}, starred kills {}, corrections {})", why, roomsCleared,
                mobsKilled, corrections);
        if (done != null) {
            done.run();
        }
    }

    private static void stopQuietly() {
        Minecraft client = Minecraft.getInstance();
        RoomClock.tripEnded(true);   // a trip cut short is no trip cost
        RoomClock.end("the run ended");
        running = false;
        bodyWanted = false;
        releaseUse(client);
        roomMobs = List.of();   // no entity of an old world is kept
        endWalk("Auto Clear stopped");
        endBreakOut("Auto Clear stopped");
        if (phase == Phase.TRAVEL && Activities.isRunning("mapwarps")) {
            Activities.stop("mapwarps", "");
        }
        ClearExecutor.setExternalOwner(false);
        HAND.giveBack(client, client.player);
        phase = Phase.IDLE;
        singleRoom = null;
        onDone = null;
        onGiveUp = null;
        AutoClearConfig.getInstance().setRunOverride(null, null);
        com.killer560.hub.autoroutes.RunPlan.clear(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_CLEAR);
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            watchedRun = Integer.MIN_VALUE;   // (watchMobs starts anew)
            seenMobs.clear();
            aheadRoom = null;
            homeRooms.clear();
            handedBack.clear();
            exitProbes.clear();
            doomed.clear();
            castLived.clear();
            ImpactAnswer.clear();
            if (running) {
                stop("the world changed");
            }
        }
        LocalPlayer player = client.player;
        if (player == null) {
            return;
        }
        // Before the auto puzzles' tick: the body turned for last tick's melee goes back (DefendMelee).
        DefendMelee.handBack(client);
        // Every tick, running or not (Auto Secret reads it too): the rooms he has stood in, for the key-room rule.
        KeyRooms.observe(client);
        takeBackFromCasts(client);
        takeBackKeyRoom();
        exitProbeTick();
        // Held while the last decision aimed (a turn waiting for its use, a held use, a hop in flight).
        BODY.tick(player, running && bodyWanted);
        if (running) {
            run(client, player);
        } else if ((ClearExecutor.clientTick() & 1) == 0 && Activities.isRunning("autosecret") && DungeonState.isInDungeon()
                && !DungeonModel.isInBoss()) {
            // Every other tick of a secret route, so a mob seen on it is known when its room is handed over.
            watchMobs(client, player);
        }
    }

    /** {@link #begin} has run and {@link #run} has not since. */
    private static boolean justBegun;

    /**
     * For Auto Secret's START, after this feature's own: a room it handed over this tick has its first step now, not in the
     * next. Not behind a click that already left this tick (Secret Aura's on the last secret): the step may swap to the weapon.
     */
    public static void stepIfJustBegun(Minecraft client) {
        if (running && justBegun && client.player != null && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            run(client, client.player);
        }
    }

    private static void run(Minecraft client, LocalPlayer player) {
        justBegun = false;
        exitAskAhead(client, player);
        if (!AutoClearConfig.getInstance().isEnabled()) {
            stop("Auto Clear was switched off");
            return;
        }
        if (!DungeonState.isInDungeon()) {
            stop("left the dungeon");
            return;
        }
        if (DungeonModel.isInBoss()) {
            stop("the boss was entered");
            return;
        }
        if (player.isDeadOrDying() || com.killer560.hub.leapmenu.PartyTracker.selfDead(client)) {
            stop("you died");
            return;
        }
        String pressed = userInput(client);
        if (pressed != null) {
            stop("you pressed " + pressed);
            return;
        }
        watchMobs(client, player);
        if (com.killer560.hub.util.ModScreens.blocksRoute(client) || Activities.isRunning("autoroutes")) {
            // A screen (chat, a chest) or an Auto Routes route: wait, holding nothing.
            releaseUse(client);
            abandonWalk(com.killer560.hub.util.ModScreens.blocksRoute(client) ? "a screen opened" : "Auto Routes started");
            String before = action;
            action = com.killer560.hub.util.ModScreens.blocksRoute(client) ? "waiting (a screen is open)" : "waiting (Auto Routes is running)";
            if (!action.equals(before) && com.killer560.hub.util.ModScreens.blocksRoute(client)) {
                LOGGER.info("[AutoClear] waiting: a screen is open ({})",
                        com.killer560.hub.compat.McCompat.screen(client).getClass().getSimpleName());
            }
            RoomClock.tick("waiting", false);
            if (Activities.isRunning("autoroutes")) {
                // The route's own warps are its business (it judges their landings itself), not corrections of ours.
                positionPacketsSeen = positionPackets;
            }
            return;
        }
        if (Activities.isRunning("autopuzzles")) {
            // An auto puzzle is moving him (killer560, 2026-10-14): wait, holding nothing, and start no trip until it
            // is done. Its warps and teleports are its own, not corrections of ours.
            releaseUse(client);
            abandonWalk(Activities.label("autopuzzles") + " is working");
            action = "waiting (" + Activities.label("autopuzzles") + " is working)";
            positionPacketsSeen = positionPackets;
            RoomClock.tick("waiting", false);
            return;
        }
        if (phase != Phase.TRAVEL && phase != Phase.HOP && phase != Phase.WALK && phase != Phase.BREAK_OUT && DefendMelee.leapTarget(client) != null) {
            // A Shadow Assassin's leap refuses every right click on a block: DefendMelee hits it (later this tick) until
            // it dies or the border lifts, and the plan carries on from there.
            releaseUse(client);
            BODY.giveBack(player);
            bodyWanted = false;
            action = "meleeing the Shadow Assassin (its leap refuses right clicks)";
            positionPacketsSeen = positionPackets;
            RoomClock.tick("melee", false);
            return;
        }
        checkPositionPackets(client, player);
        if (!running) {
            return;
        }
        noteBatSent(player);
        tickKind = null;
        try {
            step(client, player);
        } catch (RuntimeException e) {
            LOGGER.warn("[AutoClear] tick failed", e);
            stop("internal error: " + e);
        }
        if (running) {
            clockTick();
        }
    }

    // ---- where a room's ticks go (RoomClock) ----

    /** What this tick did, when the phase alone does not say (a swap, a turn); null otherwise. Reset every tick. */
    private static String tickKind = null;
    /** The estimate (ticks) the trip or walk this tick starts was chosen on, -1 when it was not priced. */
    private static int tripPrice = -1;
    /** As the last trip began: {@link ClearExecutor#queueSeq} and {@link ClearExecutor#hopsHeld}, and whether it was one
     *  look from where he stood. Its route is the next queue. */
    private static int tripQueue = 0;
    private static int tripHeld = 0;
    private static boolean tripDirect = false;
    /** The open trip was chosen on a price; {@link #openRouted}: priced again by the warps its route really has. */
    private static boolean openPriced = false;
    private static boolean openRouted = false;

    private static void clockTick() {
        boolean moving = phase == Phase.TRAVEL || phase == Phase.WALK;
        if (RoomClock.running()) {
            if (moving && !RoomClock.tripOpen()) {
                RoomClock.tripStarted(action, tripPrice, phase == Phase.WALK);
                openPriced = phase == Phase.TRAVEL && tripPrice >= 0;
                openRouted = false;
            } else if (!moving && phase != Phase.RELEASE) {
                closeMove();
            }
            if (openPriced && !openRouted && ClearExecutor.queueSeq() != tripQueue) {
                openRouted = true;
                RoomClock.reprice(TripPrice.route(ClearExecutor.queueWarps(), tripDirect));
            }
        }
        String bucket = clockBucket();
        RoomClock.tick(bucket, moving);
        // A hold reason in the log whenever it idles with an action chosen (rlf1127-hopblock: 17 ticks had none).
        if (phase == Phase.IDLE && bucket.equals(idleBucket)) {
            if (++idleTicks == 3 || idleTicks % 20 == 0) {
                LOGGER.info("[AutoClear] hold: idle {} tick(s) on '{}' - {}", idleTicks, action, bucket);
            }
        } else {
            idleBucket = phase == Phase.IDLE ? bucket : null;
            idleTicks = phase == Phase.IDLE ? 1 : 0;
        }
    }

    /**
     * Ends the open trip or walk on the clock, also where the next one starts in the same tick: each is its own move. A trip
     * says what trips cost only when it was one to a mob (a priced one: never a tomb's, a door's or a puzzle's) that flew the
     * one route planned for it with no hop held.
     */
    private static void closeMove() {
        if (!RoomClock.tripOpen()) {
            return;
        }
        boolean failed = ClearExecutor.lastPathFailed();
        int ticks = RoomClock.tripEnded(failed);
        if (openPriced && !failed && ticks > 0 && ClearExecutor.queueSeq() == tripQueue + 1
                && ClearExecutor.hopsHeld() == tripHeld) {
            TripPrice.learn(ClearExecutor.queueWarps(), tripDirect, ticks);
            if (TripPrice.seen() % 10 == 1) {
                LOGGER.info("[AutoClear] trip price: {}", TripPrice.describe());
            }
        }
        openPriced = false;
    }

    private static String idleBucket = null;
    private static int idleTicks = 0;

    private static String clockBucket() {
        switch (phase) {
            case TRAVEL:
                return roamTrip ? "roam trips" : keyTrip || quizTrip || doorTarget >= 0 ? "other trips" : "trips";
            case WALK:
                return roamTrip ? "roam walks" : "walks";
            case HOP:
                return "hops";
            case RELEASE:
                return "release";
            case ATTACK:
                if (useHeld) {
                    return "firing";
                }
                break;
            default:
                break;
        }
        if (tickKind != null) {
            return tickKind;
        }
        String a = action == null ? "" : action;
        if (a.startsWith("waiting for the bat") || a.startsWith("bat in flight")) {
            return "bat waits";
        }
        if (a.startsWith("looking for starred mobs")) {
            return "looking";
        }
        if (a.startsWith("landing")) {
            return "landing";
        }
        return a.startsWith("roaming") ? "roam trips" : "other";
    }

    private static void step(Minecraft client, LocalPlayer player) {
        tripPrice = -1;
        if (linkTicks >= 0 && ++linkTicks > 0 && phase != Phase.HOP && player.onGround()) {
            // A cast's cost from its use to standing again, less the fall it was predicted (the chain's price learns it).
            linkMean = linkMean * 0.7 + Math.max(1, linkTicks - linkFall) * 0.3;
            linkTicks = -1;
        }
        if (phase == Phase.WALK && stepWalk(client, player)) {
            return;
        }
        if (phase == Phase.TRAVEL) {
            // Auto Clear's own trips (etherPathFast) end on the tick the server confirms the last landing, not ~9 ticks
            // later: Auto Routes asks this too, and whichever asks first ends it.
            if (Activities.isRunning("mapwarps") && !ClearExecutor.finishArrivalEarly(client) || Activities.isRunning("mapwarps")) {
                aimForLanding(client, player);
                return;
            }
            phase = Phase.IDLE;
            planKey = Long.MIN_VALUE;
            BlockPos on = TeleportUtils.standBlock(player.position());
            boolean failed = ClearExecutor.lastPathFailed();
            if (boomTrip) {
                boomTrip = false;
                travelStarted = false;
                if (PocketBreakOut.landed(player)) {
                    phase = Phase.BREAK_OUT;
                }
            } else if (failed && EtherwarpPathfinder.OUTSIDE.equals(ClearExecutor.lastFailReason())) {
                holdOutside(on);
            } else if (ClearExecutor.lastTripWayInOnly()) {
                LOGGER.info("[AutoClear] back inside on {} - trip {} planned again from here", on.toShortString(), action);
                dropTrip();   // only the way back in: no arrival, and nothing counted against the room
            } else {
                if (on.equals(lastTripGoal)) {
                    lastTripGoal = null;   // it landed on its goal: a later trip there is a new trip, not a repeat
                } else {
                    noteTripEnd(on);   // ended where it began: nothing near that goal is a warp from here
                }
                // pulled back into a room that refuses etherwarp: not the target's failure (the next trip walks out first)
                if (!tripEnded(player, failed && !AutoClearUtils.etherwarpRefusedHere())) {
                    return;
                }
                if (phase == Phase.WALK && stepWalk(client, player)) {
                    return;   // the walk out it started is walked before anything new is planned
                }
                if (phase == Phase.TRAVEL) {
                    return;   // on its way to the stand the way out is opened from
                }
            }
        }
        if (phase == Phase.BREAK_OUT) {
            if (PocketBreakOut.tick(client) == PocketBreakOut.DONE_NOT) {
                return;
            }
            phase = Phase.IDLE;
        }
        if (phase == Phase.RELEASE) {
            if (BODY.isHeld()) {
                return;   // the body goes back to his view next tick (BodyAim.tick), then the trip starts
            }
            phase = Phase.IDLE;
        }
        if (phase == Phase.HOP) {
            if (++hopTicks == 1) {
                hopLag = com.killer560.hub.util.ServerLag.mark();
            }
            Entity hopTarget = targetId < 0 || client.level == null ? null : client.level.getEntity(targetId);
            boolean targetDead = targetId >= 0 && !alive(hopTarget);
            if (hopLanded) {
                releaseUse(client);
                // The landing answers the hop's press: a cast in place from here may go at once.
                lastPressTick = Math.min(lastPressTick, ClearExecutor.clientTick() - FAST_REPEAT_TICKS);
                phase = Phase.IDLE;
                planKey = Long.MIN_VALUE;
            } else if (hopRefused) {
                // rlf1127-hopblock (his 11-27 log, Double Diamond 23:19:34): the server said "There are blocks in the way!"
                // four times and the target died to the first Implosion, yet the use stayed held to HOP_TIMEOUT_TICKS.
                releaseUse(client);
                hopsRefused++;
                refusedFrom = hopStart;
                refusedLook = hopLook;
                refusedTick = ClearExecutor.clientTick();
                hopsOffFor = targetDead ? hopsOffFor : targetId;
                LOGGER.info("[AutoClear] the Hyperion hop toward {} ended after {} tick(s): the server refused it (blocks in "
                        + "the way){}", targetName, hopTicks, targetDead ? ", its target is dead" : " - etherwarping to it instead");
                phase = Phase.IDLE;
                planKey = Long.MIN_VALUE;
            } else if (hopTicks > com.killer560.hub.util.PingTracker.answerTicks(HOP_TIMEOUT_TICKS)
                    + com.killer560.hub.util.ServerLag.ticksSince(hopLag)) {
                releaseUse(client);
                hopsOffFor = targetId;
                phase = Phase.IDLE;
                planKey = Long.MIN_VALUE;
                LOGGER.info("[AutoClear] a Hyperion hop toward {} never landed - etherwarping to it instead", targetName);
            } else {
                // Keep holding along the same look until the landing is seen. His scroll between ticks moved the hand off
                // the Hyperion: it goes back before this tick's held use (slot, then use, vanilla's order), else the
                // dash repeated with his item and never landed (62-argrim-1117-same-chain-swap, ordere-1123).
                int hype = ItemIdentity.findHotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId());
                if (hype >= 0 && player.getInventory().getSelectedSlot() != hype
                        && !com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
                    com.killer560.hub.livemap.autoclear.ClearExecutor.sendHisSlotFirst(client);
                    select(client, player, hype);
                }
                if (hopUseDue) {
                    hopUse(client);
                } else if (hopTicks <= com.killer560.hub.util.PingTracker.roundTripTicks()
                        && com.killer560.hub.util.PingTracker.roundTripTicks() > USE_REPEAT_TICKS) {
                    // its landing cannot be here yet: a held use would send further dashes from past the landing
                    com.killer560.hub.util.HeldKeys.press(client.options.keyUse, false);
                } else {
                    holdUse(client);
                }
                if (hopTicks <= USE_REPEAT_TICKS - 2) {
                    primeOverHop(client);   // the held use's repeat (USE_REPEAT_TICKS) would carry this input's eye
                }
                return;
            }
        }
        decide(client, player);
    }

    /**
     * While a mob trip's last landing is in flight (achype4-1117): the Hyperion and its straight-down look go ahead now,
     * so the cast's use goes on the landing tick instead of a swap-and-turn tick after it (an etherwarp keeps the look).
     * Nothing changes on a tick a use went out (BadPacketsJ) or a swap would follow one (PacketOrderE).
     */
    private static void aimForLanding(Minecraft client, LocalPlayer player) {
        if (faceDoorAhead(client, player)) {
            return;
        }
        boolean again = castAheadOn != null && castAheadOn == ClearExecutor.landingAhead();   // its target is left to the cast
        if (targetId < 0 && !again || keyTrip || quizTrip || roamTrip || doorTarget >= 0
                || weaponNow != AutoClearConfig.Weapon.HYPERION
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag() || hisUseClicksQueued(client) > 0
                || !ClearExecutor.landingOnly(player)) {
            // His right click goes out this tick with his own item and look: a turn now flew his click straight down
            // unheard, and a swap in the same tick met GrimAC's resync of a refused block click while the landing was in
            // flight, which wrote the item the server thread still held (the AOTV) into the Hyperion's slot (acnohype-1125).
            if (bodyWanted && BODY.isHeld() && hisUseClicksQueued(client) > 0) {
                // The body already looks down for this landing (turned a tick or more ago) and his click goes on his
                // camera's block: clicked with the body still down, no look the server hears strikes that block (GrimAC
                // RotationPlace, 62-argrim-1128-same-castahead-use). His view back for his click's tick, so its movement
                // packet reports the look he clicked on; the next free tick turns down again.
                BODY.giveBack(player);
                bodyWanted = false;
                turnsHandedBack++;
            }
            return;
        }
        if (roomShownCleared(client, player) || goOnAhead(client, player) || targetId < 0) {
            return;
        }
        int slot = ItemIdentity.findHotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId());
        if (slot < 0) {
            return;
        }
        select(client, player, slot);
        bodyWanted = true;
        if (!BODY.isHeld() || Math.abs(player.getXRot() - 90f) > 0.5f) {
            turnForCast(player, player.getYRot(), 90f);
            LOGGER.info("[AutoClear] Hyperion ready for the landing");
        }
        castAhead(client, player);
    }

    /** The map shows the room under clear cleared with a trip still out (an insta clear): nothing more is cast or chained, the
     *  trip's end finishes the room ({@link #decide}). */
    private static boolean roomShownCleared(Minecraft client, LocalPlayer player) {
        DungeonLayout layout = DungeonLayout.capture();
        int room = AutoClearTargets.roomByName(layout, roomName);
        return room >= 0 && AutoClearTargets.isClearedOnMap(layout, room) && !princeHolds(client, layout, room);
    }

    /**
     * On a trip's last landing, its packet applied and not answered yet, with a starred mob of the room inside a Wither
     * Impact from there: the body looks straight down in the answer itself, so the cast goes on this landing's tick. Where
     * {@link #aimForLanding} already turned it (a landing seen coming), nothing is left to do.
     */
    public static void castLookInAnswer(Minecraft client) {
        LocalPlayer player = client.player;
        if (!running || phase != Phase.TRAVEL || keyTrip || quizTrip || doorTarget >= 0 || player.getXRot() > 89.5f
                || weaponNow != AutoClearConfig.Weapon.HYPERION || hisUseClicksQueued(client) > 0
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag() || com.killer560.hub.util.HotbarSelect.usesInWireTick() > 0
                || Activities.isRunning("blinkcharge") || com.killer560.hub.util.TurnFirst.anyTurnOut()
                || !ClearExecutor.onLastLanding(player)) {
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int room = layout.roomAtWorld(player.getX(), player.getZ());
        if (room < 0 || roomShownCleared(client, player) || starredIn(client, layout, room).stream()
                .noneMatch(e -> WeaponReach.hyperionHits(player.position(), e.getBoundingBox()))) {
            return;
        }
        ClearExecutor.handBack(player);
        turnForCast(player, player.getYRot(), 90f);
        bodyWanted = true;
        answerLooks++;
        LOGGER.info("[AutoClear] looking straight down inside the teleport answer: the cast can go on this landing's tick");
    }

    /** Landings answered with the cast's look, and casts whose item swap went in the use's own tick, ever - for the testkit. */
    private static int answerLooks = 0;
    private static int swapCasts = 0;

    public static int answerLooks() {
        return answerLooks;
    }

    public static int swapCasts() {
        return swapCasts;
    }

    /** The server already has this look and this spot, so a cast along it needs no tick to be heard. */
    private static boolean castHeard(LocalPlayer player, float yaw, float pitch) {
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        return heard != null && Math.abs(heard[1] - pitch) < 0.5f
                && (pitch > 89.5f || Math.abs(Mth.wrapDegrees(heard[0] - yaw)) < 0.5f)
                && com.killer560.hub.util.RightClick.heardFeet(player).distanceToSqr(player.position()) < 1.0E-6;
    }

    /** Wither Impacts sent on a trip's last landing before the server answered it, ever - for the testkit. */
    private static int castsAhead = 0;
    /** The landing the last such cast went on: one a landing, however long its answer takes. */
    private static Vec3 castAheadOn = null;
    private static final Vec3 DOWN = new Vec3(0, -1, 0);

    public static int castsAhead() {
        return castsAhead;
    }

    /** Ticks the look held down for a landing was given back for his own right click, ever - for the testkit. */
    private static int turnsHandedBack = 0;

    public static int turnsHandedBack() {
        return turnsHandedBack;
    }

    /**
     * The cast in place a mob trip ends with goes out ahead of the last landing's answer (ac-cast-ahead-1128; his 11-27
     * run stood 2 to 3 ticks after each of 37 trips for that answer, about 99 ticks): the server, which answers in
     * order, has him on the landing when the use reaches it, so the Wither Impact goes off there a round trip sooner.
     * Only while that landing is as certain as the trip's own chained hops ({@link ClearExecutor#landingAhead}) and
     * its blast reaches the target from there; once a landing; never on a tick his own click or hotbar key goes out.
     * Straight down, so he is moved nowhere, and a landing that turns out wrong costs one cast where the server has
     * him: the trip reports it and plans again as before.
     */
    private static void castAhead(Minecraft client, LocalPlayer player) {
        Vec3 land = ClearExecutor.landingAhead();
        long now = ClearExecutor.clientTick();
        Entity target = land == null || land == castAheadOn || client.level == null ? null : client.level.getEntity(targetId);
        if (!alive(target) || now - lastPressTick < FAST_REPEAT_TICKS
                || !WeaponReach.hyperionHits(land, target.getBoundingBox())
                || !ItemIdentity.matches(player.getMainHandItem(), AutoClearConfig.Weapon.HYPERION.itemId())
                || com.killer560.hub.util.RightClick.unpaired() && moreAfter(land)) {
            return;
        }
        boolean sure = castSure(client, player, land);   // before the use: its own mana is not missing yet
        if (!ClearExecutor.useAhead(client, player, player.getYRot(), 90f)) {
            return;
        }
        castAheadOn = land;
        castAheadTick = now;
        BlockPos on = TeleportUtils.standBlock(land);
        castAheadFlat = TeleportUtils.standYOn(client.level, on) == on.getY() + 1.0;
        lastPressTick = now;
        castFrom = land;
        castLook = DOWN;
        ImpactAnswer.sent(land, com.killer560.hub.util.RightClick.lastUseSequence(), sure, roomMobs, AutoClearFeature::castHealth);
        castsAhead++;
        tickKind = "firing";
        LOGGER.info("[AutoClear] Wither Impact in place sent ahead of the landing {} ({} in its blast from there)",
                fmt(land), targetName);
        primeWarpAfterCast(land);   // as the cast on the landing tick did: the sneak for the trip that follows it
        searchAhead(client, player, land);
    }

    /**
     * Whether a mob of the room is left to go to after a cast at {@code land}. With a block click still stored that cast then
     * waits for the landing and uses the click up: sent ahead it leaves the click stored, and with the look heard straight
     * down each later trip of the room waits ({@link #goOnAhead}).
     */
    private static boolean moreAfter(Vec3 land) {
        for (Entity e : roomMobs) {
            if (e.isAlive() && !WeaponReach.hyperionHits(land, e.getBoundingBox())) {
                return true;
            }
        }
        return false;
    }

    /** Trips started from a landing the server had not answered yet, ever - for the testkit. */
    private static int tripsAhead = 0;

    public static int tripsAhead() {
        return tripsAhead;
    }

    /**
     * The next trip in the room starts from the landing still in flight, the tick after the cast sent ahead onto it: the
     * server answers in order, so a stand costs its warp and its cast and not the round trip as well. Only once every mob
     * in that blast is one the cast is trusted to kill, only to a stand one warp from there that reaches a mob of this
     * same room, never out of the room. A cast that did not kill brings its mobs back as targets, a landing that turns
     * out wrong is reported and the new stand planned again from where he is.
     */
    private static boolean goOnAhead(Minecraft client, LocalPlayer player) {
        Vec3 land = castAheadOn;
        if (land == null || land != ClearExecutor.landingAhead() || castAheadTick == ClearExecutor.clientTick()
                || !castAheadFlat || !ImpactAnswer.killsAll(land)
                || com.killer560.hub.util.ActionGate.hisAttackOrSwapQueued(client)) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int room = AutoClearTargets.roomByName(layout, roomName);
        if (room < 0) {
            return false;
        }
        leaveToCast(client, land);
        List<Entity> mobs = starredIn(client, layout, room);
        for (Entity e : mobs) {
            if (WeaponReach.hyperionHits(land, e.getBoundingBox())) {
                return false;   // came in since the cast: it is cast at from here
            }
        }
        if (mobs.isEmpty()) {
            return false;
        }
        roomMobs = mobs;
        AutoClearConfig cfg = AutoClearConfig.getInstance();
        planRepositions(client, land, mobs, weaponNow, layout, room);   // the plan made at the arrival, now
        KillPlanner.Step ks = killStepAt(client, player, cfg, land, true);
        // A cast across would wait for the landing and a turn: one warp that kills the same mobs goes now, its cast a tick later.
        boolean across = ks != null && ks.kind() == KillPlanner.CAST;
        BlockPos stand = ks == null || across ? coverAhead(client, land, mobs) : ks.kind() == KillPlanner.ETHER ? ks.stand() : null;
        if (stand == null || across && !oneWarpTo(land, stand) || noLandStands.contains(stand) || noLandAt(stand, TeleportUtils.standBlock(land))
                || noExit(client, player, stand) || exitPending(stand)) {
            return false;
        }
        Vec3 there = new Vec3(stand.getX() + 0.5, stand.getY() + 1.0, stand.getZ() + 0.5);
        Entity next = null;
        for (Entity e : mobs) {
            if (WeaponReach.hyperionHits(there, e.getBoundingBox())
                    && (next == null || e.distanceToSqr(there) < next.distanceToSqr(there))) {
                next = e;
            } else if (across && targetOf(e) >= 0 && (ks.kills() & (1L << targetOf(e))) != 0
                    && !WeaponReach.hyperionHits(there, e.getBoundingBox())) {
                return false;
            }
        }
        if (next == null || !ClearExecutor.goOnAhead(stand)) {
            return false;
        }
        BODY.giveBack(player);
        bodyWanted = false;
        openPriced = false;   // cut short: no measure of what a trip costs
        closeMove();
        pathFailures = 0;
        tripFrom = TeleportUtils.standBlock(land);
        lastTripGoal = stand.immutable();
        sameGoalTrips = 1;
        targetId = next.getId();
        targetName = next.getName().getString();
        mobTicks = 0;
        mobLag = com.killer560.hub.util.ServerLag.mark();
        planKey = Long.MIN_VALUE;
        repositions++;
        tripsAhead++;
        action = "etherwarp toward " + targetName + " (from the landing in flight)";
        if (ks != null) {
            killPlanMoves++;
            planAt++;
        }
        if (ks == null || across) {
            askPlan(client, player, cfg, there, aliveTargets(player));
        }
        LOGGER.info("[AutoClear] etherwarp toward {} at {}: stand {}, from the landing in flight {}", targetName,
                next.blockPosition().toShortString(), stand.toShortString(), fmt(land));
        return true;
    }

    /** The room plan's block for the trip after {@code land}: the first one warp away with a mob left to kill, else the first with one. */
    private static BlockPos coverAhead(Minecraft client, Vec3 land, List<Entity> mobs) {
        BlockPos first = null;
        for (int i = 0; i < coverSpots.size(); i++) {
            Set<Integer> ids = coverMobs.get(i);
            if (mobs.stream().noneMatch(e -> ids.contains(e.getId()))) {
                continue;
            }
            BlockPos b = preferOneWarp(client, land, coverSpots.get(i), true);
            if (oneWarpTo(land, b)) {
                return b;
            }
            if (first == null) {
                first = b;
            }
        }
        return first;
    }

    /**
     * On the tick of a cast ahead, for the trip after it: its way-out check, since {@link #goOnAhead} has mostly one tick to
     * go in and a check asked there can miss it, and its path search when no one warp goes there.
     */
    private static void searchAhead(Minecraft client, LocalPlayer player, Vec3 land) {
        DungeonLayout layout = DungeonLayout.capture();
        int room = AutoClearTargets.roomByName(layout, roomName);
        if (room < 0 || !castAheadFlat || !ImpactAnswer.killsAll(land)) {
            return;
        }
        if (activePlan != null) {
            activePlan.steps().stream().skip(planAt).filter(s -> s.kind() == KillPlanner.ETHER).findFirst()
                    .ifPresent(s -> noExit(client, player, s.stand()));
        }
        List<Entity> mobs = new java.util.ArrayList<>(starredIn(client, layout, room));
        mobs.removeIf(e -> WeaponReach.hyperionHits(land, e.getBoundingBox()));
        if (mobs.isEmpty()) {
            return;
        }
        planRepositions(client, land, mobs, weaponNow, layout, room);
        BlockPos stand = coverAhead(client, land, mobs);
        if (stand == null) {
            return;
        }
        noExit(client, player, stand);
        if (activePlan == null && !oneWarpTo(land, stand)) {
            ClearExecutor.searchAhead(land, stand);
        }
    }

    /** The client tick of the last cast ahead: a packet of its own, not a press of the use key. */
    private static long castAheadTick = Long.MIN_VALUE / 2;
    /** {@link #castAheadOn} is on a plain full block: elsewhere the server stands him higher or lower than hops are aimed from. */
    private static boolean castAheadFlat;

    /**
     * The end of a trip (an Interactive Map trip, or a walk standing in for one): a key or roam trip's bookkeeping, a
     * failed trip counted against the room, a door trip noted as done.
     * @return false when the room was given up on (nothing more to do this tick)
     */
    private static boolean tripEnded(LocalPlayer player, boolean failed) {
        if (travelStarted && failed && player != null && walkOutOfPost(Minecraft.getInstance(), player)) {
            // Not the goal's failure: nothing is counted against it, and it is planned again from the open block.
            quizTrip = keyTrip = keyRoomTrip = roamTrip = false;
            noLandFrom = null;
            return true;
        }
        if (travelStarted && failed && player != null && leaveShut(Minecraft.getInstance(), player)) {
            // Nor here: nothing could be reached from where he stood, and he looks again from where this takes him.
            keyTripDone &= !keyTrip;
            if (keyRoomTrip && keyRoomTripName != null) {   // counted when it started
                keyWalkFails.computeIfPresent(keyRoomTripName, (k, n) -> n > 1 ? n - 1 : null);
            }
            if (roamTrip) {
                restartRoam();
            }
            quizTrip = keyTrip = keyRoomTrip = false;
            keyRoomTripName = null;
            noLandFrom = null;
            lastTripGoal = null;
            felTrips.clear();
            return true;
        }
        if (quizTrip) {
            // A trip to the Quiz is the Quiz's business: its failure counts against the Quiz (quizStep), not a room.
            quizTrip = false;
            if (travelStarted && failed) {
                quizTripFails++;
                LOGGER.info("[AutoClear] the trip to the Quiz failed ({} of {})", quizTripFails, MAX_PATH_FAILURES);
            }
            travelStarted = false;
            return true;
        }
        if (keyTrip) {
            // A trip to a dropped key is the key's business: its failure is not the room's (pathFailures).
            keyTrip = false;
            if (travelStarted && failed && keyId >= 0) {
                // No way onto that stand (a key in a pit: its nearest stand was down in it): another stand in range, up to
                // KEY_STAND_TRIES, before the key is left (doc-sim-1101: one failed trip left the key for good).
                if (!EtherwarpPathfinder.fullWarm()) {
                    coldWaitUntil = ClearExecutor.clientTick() + COLD_WAIT_TICKS;   // no proof against the stand (below)
                } else if (lastKeyStand != null) {
                    keyStandsFailed.add(lastKeyStand);
                }
                if (++keyTripsFailed < KEY_STAND_TRIES) {
                    LOGGER.info("[AutoClear] key: the trip to {} #{} failed ({} of {}) - trying another stand",
                            keyKind(keyBlood), keyId, keyTripsFailed, KEY_STAND_TRIES);
                    keyTripDone = false;
                } else if (keyWalkTried) {
                    LOGGER.info("[AutoClear] key: the trip to {} #{} failed - leaving it", keyKind(keyBlood), keyId);
                    leaveKey();
                } else {
                    LOGGER.info("[AutoClear] key: the trips to {} #{} failed - walking to it next", keyKind(keyBlood), keyId);
                }
            }
            travelStarted = false;
            // He is no longer where a trip to the door left him (the key dropped after he got there: testkit
            // 1020-sim-ac-keyroom stopped "out of reach from where the map put you" on the way back).
            doorTripDone = -1;
        }
        String keyRoomTried = null;
        if (keyRoomTrip) {
            // A trip to a key room's door is not the trip to the wither door (openDoor's "arrived").
            keyRoomTrip = false;
            keyRoomTried = keyRoomTripName;
            keyRoomTripName = null;
            if (!failed) {
                travelStarted = false;
            }
        }
        // Shut in by a gate that is about to open (barrier): no way now is no proof either (AutoSecretFeature.gateHold).
        boolean gate = travelStarted && failed && player != null && LevelEtherGrid.gateDropping(player.blockPosition());
        // A trip to a tomb has waited for the graph itself (tombBoom).
        boolean tomb = action.startsWith("etherwarp to ") && action.endsWith("tomb");
        boolean cold = !gate && !tomb && travelStarted && failed && coldFails < MAX_COLD_FAILS && !EtherwarpPathfinder.fullWarm();
        if (roamTrip && (cold || gate)) {
            restartRoam();   // looked from nowhere: no spot is spent
        }
        if (roamTrip) {
            // A roam trip's failure costs its spot (already counted), not one of the room's tries.
            roamTrip = false;
            if (travelStarted && failed) {
                LOGGER.info("[AutoClear] roam: the trip to spot {} in {} failed - looking from here", roamSpotsTried,
                        roomName);
            } else {
                LOGGER.info("[AutoClear] roam: at spot {} in {} ({}) - looking for starred mobs for {} ticks",
                        roamSpotsTried, roomName, fmt(player.position()), ROAM_LOOK_TICKS);
            }
            noMobTicks = 0;
            travelStarted = false;
        }
        if (cold || gate) {
            // The floor graph is still warming (the gate just opened, a loaded PC): its "nothing" ran out of time and is
            // no proof, and the next try at once only starves the warm-up. The four tries went in 2 s and gave the door
            // up for good (entrance-exit-giveup-1126). Not counted: the next trip waits until a search is quick again (the
            // quick graph warm), 10 ticks at most - the full graph is not warm 40 ticks after GO either, and a 40-tick wait
            // kept him in the Entrance past 1126-sim-ac-entrance-exit's 40 ticks (acdrops-1127).
            if (gate) {
                gateWait = true;
            } else {
                coldFails++;
                coldWaitUntil = ClearExecutor.clientTick() + COLD_WAIT_TICKS;
            }
            if (keyRoomTried != null) {   // counted when it started
                keyWalkFails.computeIfPresent(keyRoomTried, (k, n) -> n > 1 ? n - 1 : null);
            }
            // Nor held against where it went (noteTripEnd): that skipped every mob near its stand, and three a Fel.
            noLandFrom = null;
            lastTripGoal = null;
            felTrips.clear();
            if (gate) {
                LOGGER.info("[AutoClear] trip {} failed with a gate near him opening - not counted, waiting for it", action);
            } else {
                LOGGER.info("[AutoClear] trip {} failed while the floor graph is still warming up - not counted ({} of {}),"
                        + " trying again once it is warm", action, coldFails, MAX_COLD_FAILS);
            }
            travelStarted = false;
            return true;
        }
        if (travelStarted && failed && tomb) {
            // A tomb is a bonus: a trip to it that fails is never one of the room's tries (the tomb step caps its own).
            if (EtherwarpPathfinder.SEALED.equals(ClearExecutor.lastFailReason())) {
                tombSealed();
            } else if (EtherwarpPathfinder.NO_CHAIN.equals(ClearExecutor.lastFailReason())) {
                tombNoWay();
            }
        } else if (travelStarted && failed) {
            pathFailures++;
            LOGGER.info("[AutoClear] trip {} failed ({} of {})", action, pathFailures, MAX_PATH_FAILURES);
            // The same room trip from the same block, twice with nothing found: nothing changes between two ticks.
            String refusal = ClearExecutor.lastFailReason();
            String asked = doorTarget < 0 && roomName != null && action.startsWith("etherwarp to ")
                    && (refusal == null || EtherwarpPathfinder.NO_CHAIN.equals(refusal))
                    ? action + player.blockPosition() : null;
            boolean again = asked != null && asked.equals(noChainTrip);
            noChainTrip = asked;
            if (again || pathFailures >= MAX_PATH_FAILURES) {
                if (singleRoom == null && player != null && ClearExecutor.shutIn() != null) {
                    // Every room fails the same way from here, and none of them is to blame.
                    stop("stuck at " + player.blockPosition().toShortString() + ShutWay.STUCK);
                    return false;
                }
                giveUpTrip("no etherwarp path (" + pathFailures + " tries)");
                travelStarted = false;
                return false;
            }
        }
        if (travelStarted && !failed) {
            pathFailures = 0;   // only failures in a row give a room or a door up
            if (doorTarget >= 0) {
                doorTripDone = doorTarget;   // the map took him as close to the door as it goes
            }
        }
        travelStarted = false;
        return true;
    }

    /**
     * Whether {@code e} is a live mob: one the server says nothing more about after its death ({@link GhostMobs#dead}) is not,
     * nor a crypt's mob heard dying while its body still stands (it has left the mob list, so its kill counts now or never).
     */
    private static boolean alive(Entity e) {
        return e != null && e.isAlive() && !GhostMobs.dead(e) && !com.killer560.hub.autoroutes.CryptMobs.heardDead(e.getId());
    }

    /** The target died: counted once, before anything else reads the room (the map's clear can come on that same tick). */
    private static void countTargetKill(Minecraft client) {
        if (targetId >= 0) {
            Entity previous = client.level.getEntity(targetId);
            if (previous != null && GhostMobs.noHitFrom(previous) != null) {
                LOGGER.info("[AutoClear] {} in {} did not react to the casts on it - left alone", targetName, roomName);
                targetId = -1;
            } else if (!alive(previous)) {
                mobsKilled++;
                killsInRoom++;
                RoomClock.kill();
                LOGGER.info("[AutoClear] {} in {} is dead ({} starred kill(s) this run)", targetName, roomName, mobsKilled);
                targetId = -1;
            }
        }
    }

    /** Outside the rooms (his own warp, a correction): the block the last trip found no warp back in from, null inside. */
    private static BlockPos outsideFrom = null;
    /** That block is tried again at this client tick; any other at once. */
    private static long outsideUntil = 0;
    private static final int OUTSIDE_RETRY_TICKS = 40;

    /** A trip from {@code on} was refused because it is outside the rooms: where he stands is the trouble, not where the trip went, so nothing is counted for it. */
    private static void holdOutside(BlockPos on) {
        if (outsideFrom == null) {
            LOGGER.info("[AutoClear] outside the rooms on {} and no warp leads back in - holding, nothing is skipped for it",
                    on.toShortString());
        }
        outsideFrom = on;
        outsideUntil = ClearExecutor.clientTick() + OUTSIDE_RETRY_TICKS;
        dropTrip();
    }

    /** Forgets the trip that was on its way without counting it for or against anything. */
    private static void dropTrip() {
        lastTripGoal = null;
        if (keyRoomTrip) {   // counted when it started
            keyWalkFails.computeIfPresent(keyRoomTripName, (k, n) -> n > 1 ? n - 1 : null);
        }
        keyTripDone &= !keyTrip;
        quizTrip = keyTrip = keyRoomTrip = roamTrip = travelStarted = false;
        keyRoomTripName = null;
    }

    /**
     * Whether to stand and wait because no warp leads back into the rooms from here. Every mob and room would only be
     * skipped for it in turn. Back inside, what was skipped or looked for from out there is forgotten.
     */
    private static boolean heldOutside(LocalPlayer player) {
        if (outsideFrom == null) {
            return false;
        }
        BlockPos on = TeleportUtils.standBlock(player.position());
        if (on.equals(outsideFrom) && ClearExecutor.clientTick() < outsideUntil) {
            action = "outside the rooms: no warp from here leads back in";
            return true;
        }
        if (!TeleportUtils.outside(player.position())) {
            LOGGER.info("[AutoClear] back inside on {} - starting {} over", on.toShortString(), roomName);
            resetRoam();
            skippedMobs.clear();
            skippedIn.clear();
            pathFailures = 0;
            noMobTicks = 0;
        }
        return false;
    }

    private static void decide(Minecraft client, LocalPlayer player) {
        bodyWanted = false;
        if (heldOutside(player)) {
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        AutoClearConfig cfg = AutoClearConfig.getInstance();

        // A key HE picked up while standing in a room that can drop one (his chat line) is that room's key, seen or not as
        // it lay there. Where he stood at the line, not now: nothing is decided on a trip, and the last room's key can come
        // with the trip here already under way. A teammate's pickup anywhere on the map says nothing about this room.
        int pickups = com.killer560.hub.doorkeys.DungeonKeys.ownPickups();
        if (pickups != seenPickups) {
            seenPickups = pickups;
            Vec3 at = com.killer560.hub.doorkeys.DungeonKeys.ownPickupAt();
            int there = layout.roomAtWorld(at.x, at.z);
            if (there >= 0 && KeyRooms.mayHoldKey(layout, there)) {
                keyTakenRoom = layout.name(there);
                LOGGER.info("[AutoClear] key: a key was picked up in {} (its chat line)", keyTakenRoom);
            }
        }

        // ---- a dropped Wither Key first: the door it opens is the way on (before "room cleared" - the key often
        // drops from the room's last mob, and a single-room clear would hand back with it lying there). Door Only: once its
        // door wants one ----
        if (cfg.isPickUpKeys() && (!doorOnly || keyAnyRange || keyId >= 0) && pickUpKey(client, player, layout)) {
            return;
        }
        if (!doorOnly && onDone != null && isRushRun() && com.killer560.hub.doorkeys.DungeonKeys.bloodKey() == 1
                && layout.bloodDoor() >= 0 && com.killer560.hub.livemap.autoclear.BloodRush.nextDoor(layout) == layout.bloodDoor()) {
            // Nothing else stands between him and Blood: the door now, not once the map shows this room cleared.
            LOGGER.info("[AutoClear] the Blood Key is in hand - straight to the Blood door");
            RoomClock.end("left with the Blood Key");
            doorOnly = true;
            roomName = null;
            targetId = -1;
        }
        if (doorOnly) {
            doorOnlyStep(client, layout);
            return;
        }

        int room = AutoClearTargets.roomByName(layout, roomName);
        if (room >= 0 && AutoClearTargets.isCleared(layout, room) && !princeHolds(client, layout, room)) {
            countTargetKill(client);
            roomsCleared++;
            pathFailures = 0;
            RoomClock.end("cleared");
            LOGGER.info("[AutoClear] room cleared: {}{}", roomName, AutoClearTargets.isClearedOnMap(layout, room) ? ""
                    : " (its secret chest was grabbed - killer560's chest rule: " + ChestClearRule.describe() + ")");
            if (singleRoom != null) {
                finish(roomName + " cleared");
                return;
            }
            // Counted once: a pick that opens a wither door first returns no room, and the name left here logged "room
            // cleared" and counted it again every tick at the door (2026-10-20 F6 log: "rooms cleared 101" for 5 rooms).
            roomName = null;
            room = -1;
        }
        if (room >= 0 && roomName.equals(keyBackRoom) && (!layout.isLocked(keyBackDoor)
                || doorKeys(player, keyBackDoor == layout.bloodDoor()) > 0)) {
            // Gone back to only for its key, and the team has one now.
            LOGGER.info("[AutoClear] {} left again: door {} no longer waits on its key", roomName, keyBackDoor);
            RoomClock.end("left: its key is not needed");
            skippedRooms.add(roomName);
            keyBackRoom = null;
            roomName = null;
            room = -1;
        }
        // Its own key picked up: left now, also when no death comes (a mob still counted as its own, e.g. a wanderer).
        if (room >= 0 && singleRoom != null && roomName.equals(keyTakenRoom) && moveOnAtLastDeath(client, layout, room)) {
            return;
        }

        // ---- the Quiz first (killer560, 2026-10-20), once a pick chose it ----
        if (quizActive) {
            quizStep(client, player, layout);
            return;
        }
        if (room < 0) {
            room = pickRoom(layout, cfg);
            if (!running || room < 0) {
                return;
            }
            roomName = layout.name(room);
            noMobTicks = 0;
            emptySince = -1;
            killsInRoom = 0;
            deathsInRoom = 0;
            roomSightMask = 0;
            lastDeathHeldWhy = null;
            pathFailures = 0;
            targetId = -1;
            resetRoam();
            ModChat.log(CHAT, ModChat.text("Room: "), ModChat.value(roomName));
        }

        // ---- a room holding the key to a shut door, nobody in it yet: in on foot through its door, never by etherwarp
        // (killer560, 2026-10-20: an insta clear there loses the key) - the room itself, or one a trip to it crosses ----
        if (keyRoomEntry(client, player, layout, room)) {
            return;
        }

        countTargetKill(client);
        leaveToCast(client, player.position());
        if (oneTapStep(client, player)) {
            return;
        }
        List<Entity> mobs = starredIn(client, layout, room);
        if (!mobs.isEmpty() || layout.currentRoom() == room) {
            RoomClock.start(roomName);
        }
        roomSightMask |= tilesInSight(player.position(), layout.tiles(room));
        if (mobs.isEmpty()) {
            targetId = -1;
            targetName = "";
            if ((deathsInRoom > 0 || layout.currentRoom() == room)
                    && adoptStrays(client, layout, room) > 0) {
                decideOnceMore(client, player);
                return;
            }
            String waitingOn = doomedIn(client, layout, room);
            if (waitingOn != null) {
                // Every mob left here is one a bat is on its way to: its death (or the bat being late) is the signal -
                // which a standalone run does not stand and wait for (moveOnAtLastDeath).
                if (moveOnAtLastDeath(client, layout, room)) {
                    decideOnceMore(client, player);
                    return;
                }
                releaseUse(client);
                if (ImpactAnswer.waiting()) {
                    action = "waiting for the last cast's deaths at " + waitingOn;
                    tickKind = "firing";
                    primedWaitTicks += primeTrip() ? 1 : 0;
                } else {
                    action = "waiting for the bat at " + waitingOn;
                }
                noMobTicks = 0;
                return;
            }
            if (moveOnAtLastDeath(client, layout, room)) {
                decideOnceMore(client, player);
                return;
            }
            // A tomb's boom stand may be over the wall, in the next room.
            if (layout.currentRoom() == room || princeBusy()) {
                releaseUse(client);
                if (midasAltar(client, player, layout, room) || princeStep(client, player, layout, room)) {
                    // King Midas: its mob is not there until the altar is open, so the mob-less wait starts after it.
                    noMobTicks = 0;
                    return;
                }
                action = "looking for starred mobs";
                if (deathsInRoom > 0) {
                    primedWaitTicks += primeTrip() ? 1 : 0;   // the room is most likely left by etherwarp once the wait ends
                }
                if (++noMobTicks == 1) {
                    noMobLag = com.killer560.hub.util.ServerLag.mark();
                }
                long lag = com.killer560.hub.util.ServerLag.ticksSince(noMobLag);
                boolean doneWithoutMap = killsInRoom > 0 && !DungeonModel.hasRoomStates();
                boolean roamedAny = roamSpotsTried > 0 || roamKnownTried > 0;
                List<Known> known = roamDone || roamKnownTried >= ROAM_KNOWN_MAX ? List.of()
                        : knownMobs(client, layout, room);
                if (known.isEmpty() && !roamDone) {
                    known = noReactionMobs(client, layout, room);
                }
                // A tile of the room never within sight this visit can hold mobs his client has not loaded: waiting shows
                // nothing there (playtest-1127am: Quartz Knight and Mossy stood 43-47 ticks with the mobs 106-110 blocks off).
                int[] roomTiles = layout.tiles(room);
                boolean unseenTile = (roomSightMask & allTiles(roomTiles)) != allTiles(roomTiles);
                boolean mobKnown = false;
                boolean tagDue = false;   // in view this near, its tag may only be late
                boolean mobDue = lastDeathTick <= hereSince[0];   // nothing died since he came here: its mobs may still be on their way
                for (Known k : known) {
                    double d2 = k.pos().distanceToSqr(player.position());
                    mobKnown |= k.lostId() != SPAWN_SPOT;
                    tagDue |= k.lostId() == TAGLESS && d2 < TAG_RANGE * TAG_RANGE;
                    mobDue |= k.lostId() >= 0 && d2 < MOB_RANGE * MOB_RANGE;   // lost, and in sight from here if it still is there
                }
                // A known mob is gone for at once. A spot or tile that only may hold one waits for the map's clear after a
                // death. With none of these the room is looked at a while first.
                int roamAfter = tagDue ? ROAM_TAGLESS_AFTER_TICKS : mobKnown ? 0
                        : !known.isEmpty() || unseenTile ? deathsInRoom > 0 ? ROAM_KNOWN_AFTER_TICKS : 0
                        : roamedAny ? ROAM_LOOK_TICKS : ROAM_AFTER_TICKS;
                // Nowhere is worth a trip before the room's mobs exist: from here they are seen the tick they are made.
                boolean mayRoam = !roamDone && !doneWithoutMap && (mobKnown || roomMade(layout, room));
                // Seen all of it and one of its mobs is where nothing can hit it: the room cannot clear, so no looking.
                if (!unseenTile && noMobTicks > ROAM_TAGLESS_AFTER_TICKS + lag && giveUpStuck(client, player, layout, room)) {
                    return;
                }
                if (mayRoam && noMobTicks + 2 > roamAfter + lag) {
                    // The roam's trip goes within two ticks: its sneak goes down now, heard by its first warp.
                    primedWaitTicks += primeTrip() ? 1 : 0;
                }
                if (mayRoam && noMobTicks > roamAfter + lag && (mobKnown && !mobDue || allSent())) {
                    if (known.isEmpty() && !unseenTile && adoptStrays(client, layout, room) > 0) {
                        decideOnceMore(client, player);
                        return;
                    }
                    // Not cleared and nothing in sight: walk the room before giving up on it (killer560, 2026-10-19).
                    if (roam(client, player, layout, room, known)) {
                        return;
                    }
                }
                if (emptySince < 0) {
                    emptySince = ClearExecutor.clientTick();
                    emptyLag = com.killer560.hub.util.ServerLag.mark();
                }
                // Never given up sooner than NO_MOB_TICKS after nothing was first in sight, however fast the roam went:
                // the 3-tick roam looks (and roam trips that failed at once) gave a room up in 61 ticks, before the map
                // or the chest rule (3 s) could say it was cleared (testkit 1020-sim-chestclear).
                boolean longEnough = ClearExecutor.clientTick() - emptySince
                        > NO_MOB_TICKS + com.killer560.hub.util.ServerLag.ticksSince(emptyLag);
                if (noMobTicks > (roamedAny ? ROAM_LOOK_TICKS : NO_MOB_TICKS) + lag && longEnough && narrowChecks.isEmpty()) {
                    if (doneWithoutMap) {
                        // No dungeon map to say so (nothing ever reads cleared without one): every starred mob in
                        // sight is dead, which is all a clear is.
                        roomDoneWithoutMap();
                    } else {
                        giveUpRoom("no starred mob is visible but the room is not cleared"
                                + (roamedAny ? " (looked from " + (roamSpotsTried + roamKnownTried) + " more spot(s))"
                                : "") + " - a mob may have left the room");
                    }
                }
                return;
            }
            travelToRoom(client, player, layout, room);
            return;
        }
        // ---- Fels (killer560, Doc 2026-11-01: "the auto clear stuff then needs to be worked around this so it knows to get
        // fels as well"): a sleeping Fel is a starred tag over an invisible enderman nothing can hurt until a player comes
        // within its wake range. The awake mobs first; with only sleepers left, go near the nearest and let it wake.
        Entity sleeper = null;
        double sleeperD = Double.MAX_VALUE;
        List<Entity> awake = new java.util.ArrayList<>(mobs.size());
        for (Entity m : mobs) {
            if (isSleepingFel(m)) {
                double d = player.position().distanceTo(m.position());
                if (d < sleeperD) {
                    sleeperD = d;
                    sleeper = m;
                }
            } else {
                awake.add(m);
            }
        }
        if (awake.isEmpty() && sleeper != null) {
            approachFel(client, player, layout, sleeper, sleeperD);
            return;
        }
        felWaitTicks = 0;
        if (sleeper != null) {
            mobs = awake;
        }
        noMobTicks = 0;
        emptySince = -1;
        midasCheckOpened(client);
        roomMobs = mobs;
        noteSpawnSpots(client, layout, room, mobs);
        resolveWeapon(player, false);
        planRepositions(client, player.position(), mobs, weaponNow, layout, room);
        killStep = weaponNow == AutoClearConfig.Weapon.HYPERION ? killStepNow(client, player, cfg) : null;
        if (killStep == null && phase == Phase.IDLE && waitingForKeptPlan()) {
            return;   // the plan from where the server put him comes in a tick or two (leavePlan)
        }
        Entity target = killStep != null ? killTarget(client, player) : null;
        if (target == null) {
            killStep = null;
            target = pickTarget(player, mobs, weaponNow);
        }
        if (target.getId() != targetId) {
            targetId = target.getId();
            targetName = target.getName().getString();
            mobTicks = 0;
            planKey = Long.MIN_VALUE;
        }
        if (++mobTicks == 1) {
            mobLag = com.killer560.hub.util.ServerLag.mark();
        }
        if (mobTicks > cfg.getMobTimeoutTicks() + com.killer560.hub.util.ServerLag.ticksSince(mobLag)) {
            skippedMobs.add(targetId);
            LOGGER.info("[AutoClear] skipped {} at {} after {} ticks", targetName, target.blockPosition().toShortString(),
                    mobTicks);
            targetId = -1;
            releaseUse(client);
            return;
        }
        attack(client, player, target, cfg);
    }

    /**
     * Blocks from a sleeping Fel within which it wakes: 4, and 5 more since SkyBlock 0.27.2 (hypixel.net patch notes, as the
     * sim's {@code SimHypixelRules.FEL_WAKE_RADIUS} cites them). The trip stops {@link #FEL_MARGIN} inside it.
     */
    static final double FEL_WAKE_BLOCKS = 9.0;
    static final double FEL_MARGIN = 1.5;
    /** Ticks (plus server lag) to wait in range for a Fel to show before it is skipped. */
    static final int FEL_WAIT_TICKS = 30;
    /** Trips toward one Fel before it is skipped. */
    static final int FEL_MAX_TRIPS = 3;
    /** The longest walk a forced walk (a goal etherwarps failed to reach) plans. */
    static final double FORCED_WALK_MAX_BLOCKS = 32.0;
    private static int felWaitTicks = 0;
    private static long felWaitLag = 0L;
    private static final java.util.Map<Integer, Integer> felTrips = new java.util.HashMap<>();
    /** A Fel still asleep: an enderman (Hypixel's Fel, upside down as "Dinnerbone") the server keeps invisible until a
     *  player comes near. */
    static boolean isSleepingFel(Entity e) {
        return e instanceof net.minecraft.world.entity.monster.Enderman && e.isInvisible();
    }

    /**
     * Only sleeping Fels left in the room: within wake range wait for the nearest to show, else etherwarp to a landing
     * inside the range ({@code DungeonKeys.standWithin}, the key's own search). A Fel that never shows, or is never got
     * near, is skipped like any mob.
     * @return true (this tick is the Fel's)
     */
    private static boolean approachFel(Minecraft client, LocalPlayer player, DungeonLayout layout, Entity fel, double d) {
        noMobTicks = 0;
        emptySince = -1;
        releaseUse(client);
        double reach = FEL_WAKE_BLOCKS - FEL_MARGIN;
        Vec3 at = fel.position();
        if (d <= reach) {
            action = "waiting for the Fel to wake";
            if (++felWaitTicks == 1) {
                felWaitLag = com.killer560.hub.util.ServerLag.mark();
                LOGGER.info(String.format(Locale.US, "[AutoClear] Fel #%d at %s: %.1f blocks away, inside its wake range"
                        + " - waiting for it to wake", fel.getId(), fel.blockPosition().toShortString(), d));
            }
            if (felWaitTicks > FEL_WAIT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(felWaitLag)) {
                LOGGER.info("[AutoClear] Fel #{} did not wake after {} ticks {} blocks away - skipping it", fel.getId(),
                        felWaitTicks, String.format(Locale.US, "%.1f", d));
                skippedMobs.add(fel.getId());
                felWaitTicks = 0;
            }
            return true;
        }
        felWaitTicks = 0;
        int trips = felTrips.getOrDefault(fel.getId(), 0);
        if (trips >= FEL_MAX_TRIPS) {
            LOGGER.info("[AutoClear] Fel #{}: {} trips and still {} blocks away - skipping it", fel.getId(), trips,
                    String.format(Locale.US, "%.1f", d));
            skippedMobs.add(fel.getId());
            return true;
        }
        if (!AutoClearUtils.canPath(layout)) {
            action = "waiting for a way out before the trip to a Fel";
            return true;
        }
        BlockPos stand = com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(at, reach - 0.5, player.position());
        if (stand == null) {
            stand = TeleportUtils.nearestEtherwarpable(fel.blockPosition());
        }
        if (stand == null) {
            LOGGER.info("[AutoClear] Fel #{}: no block to stand on near it - skipping it", fel.getId());
            skippedMobs.add(fel.getId());
            return true;
        }
        if (trips >= 1 && landingFirst(player)) {
            return true;
        }
        final BlockPos goal = stand;
        if (trips >= 1) {
            // An etherwarp toward it already ended out of range: walk there instead when there is a way on foot.
            targetId = fel.getId();
            targetName = fel.getName().getString();
            if (walkInsteadOfTrip(client, player, goal, feet -> feet.distanceTo(at) <= reach, "a sleeping Fel", false, true)) {
                felTrips.put(fel.getId(), trips + 1);
                LOGGER.info(String.format(Locale.US, "[AutoClear] Fel #%d: the etherwarp ended %.1f blocks away - walking",
                        fel.getId(), d));
                return true;
            }
        }
        action = "etherwarp to wake a Fel";
        LOGGER.info(String.format(Locale.US, "[AutoClear] Fel #%d at %s is asleep %.1f blocks away (wakes within %.0f) -"
                + " trip to %s", fel.getId(), fel.blockPosition().toShortString(), d, FEL_WAKE_BLOCKS, goal.toShortString()));
        startTrip(client, player, () -> {
            // Ends on the first landing inside the range, should the warps to the stand pass one.
            ClearExecutor.etherPathWithin(goal, at, reach, true, null);
            lastTripGoal = goal.immutable();
            sameGoalTrips = 1;
            return true;
        });
        if (phase == Phase.TRAVEL) {   // not while a cold graph holds it back: three ticks of that skipped the Fel
            felTrips.put(fel.getId(), trips + 1);
        }
        return true;
    }

    // ---- moving on at the room's last death (autoclear-speed-1020: a player who has killed the last mob he knows of goes
    // on; Auto Clear stood "looking for starred mobs" until the map's checkmark came - 226 of the sim's 1654 room ticks,
    // the sim checking its rooms every 10 ticks and Hypixel's map item a refresh behind) ----

    /** A room left at its last death is not picked again for this long (plus server lag) while the map catches up. */
    static final int PENDING_CLEAR_TICKS = 60;
    /** Rooms left at their last death whose clear the map has not shown yet: name -> {tick, ServerLag mark}. */
    private static final java.util.Map<String, long[]> pendingClears = new java.util.LinkedHashMap<>();
    /** Starred deaths seen this room (any cause: the target, a doomed one, a splash). */
    private static int deathsInRoom = 0;
    private static long lastDeathTick = -1;
    /** The tick nothing of the room was first in sight (with a ServerLag mark), -1 while something is. */
    private static long emptySince = -1;
    private static long emptyLag = 0L;

    /**
     * Rooms a handed-over clear ended at their last death whose clear the map has not shown yet: name -> {tick, ServerLag
     * mark}. Auto Secret takes back ({@link #drainHandBackReturns}) the ones still not cleared after
     * {@link #PENDING_CLEAR_TICKS}, so a mob never seen is gone back for. Emptied on a world change.
     */
    private static final java.util.Map<String, long[]> handedBack = new java.util.LinkedHashMap<>();

    /** Whether {@code room} was left at its last death and the map still has its time to clear it. */
    static boolean awaitsClear(String room) {
        long[] left = handedBack.getOrDefault(room, pendingClears.get(room));
        return left != null && ClearExecutor.clientTick() - left[0]
                <= PENDING_CLEAR_TICKS + com.killer560.hub.util.ServerLag.ticksSince(left[1]);
    }

    /**
     * Rooms a handed-over clear ended at their last death that the map still does not show cleared
     * {@link #PENDING_CLEAR_TICKS} (plus server lag) on: each returned once, so the caller may send Auto Clear back.
     */
    public static List<String> drainHandBackReturns() {
        if (handedBack.isEmpty()) {
            return List.of();
        }
        DungeonLayout layout = DungeonLayout.capture();
        List<String> out = new java.util.ArrayList<>();
        for (var it = handedBack.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            int r = AutoClearTargets.roomByName(layout, e.getKey());
            long waited = ClearExecutor.clientTick() - e.getValue()[0];
            if (r >= 0 && AutoClearTargets.isCleared(layout, r)) {
                LOGGER.info("[AutoClear] {}: cleared on the map {} ticks after its last death", e.getKey(), waited);
                it.remove();
            } else if (waited > PENDING_CLEAR_TICKS + com.killer560.hub.util.ServerLag.ticksSince(e.getValue()[1])) {
                it.remove();
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** Farthest a tile center of the room may be from him for the last death to end it: a mob beyond (a Long Hall is four
     *  tiles) may not be loaded on his client yet, so its absence says nothing (acrev-longhall-lastdeath). */
    static final double LAST_DEATH_SIGHT = 48.0;

    /** Every tile center of the room within {@link #LAST_DEATH_SIGHT} of {@code at}. */
    static boolean roomInSight(Vec3 at, int[] tiles) {
        return tilesInSight(at, tiles) == allTiles(tiles);
    }

    /** Bit i set: tile {@code tiles[i]}'s center is within {@link #LAST_DEATH_SIGHT} of {@code at}. */
    static int tilesInSight(Vec3 at, int[] tiles) {
        int mask = 0;
        for (int i = 0; i < tiles.length && i < 31; i++) {
            BlockPos c = DungeonLayout.cellCenter(tiles[i]);
            if (Math.hypot(c.getX() - at.x, c.getZ() - at.z) <= LAST_DEATH_SIGHT) {
                mask |= 1 << i;
            }
        }
        return mask;
    }

    private static int allTiles(int[] tiles) {
        return (1 << Math.min(tiles.length, 31)) - 1;
    }

    /**
     * The room's tiles that have been within {@link #LAST_DEATH_SIGHT} of him at some tick since it was picked
     * (acoptimal-1126b): a mob there was loaded on his client then, and is remembered ({@link #seenMobs}, "lost" while out
     * of view) until it dies. Only "every tile in sight right now" counted before, so in a 2x2 or long room he stood on at
     * the last death through the map's checkmark (5-10 ticks a room on 1020-sim-ac-speed, 72 a run).
     */
    private static int roomSightMask = 0;
    /** Last-death leaves that only the tiles seen earlier in the visit allowed, ever - for the testkit. */
    private static int sightSeenLeaves = 0;
    private static String lastDeathHeldWhy = null;
    /** A key drops where its mob dies. Within this of him the pickup is sure; one 5.0 off stayed lying as he warped on. */
    private static final double KEY_SURE = 4.5;

    public static int sightSeenLeaves() {
        return sightSeenLeaves;
    }

    /** A handed-over key room waits for the map's clear (its key drops at the last death) until its own key is picked up. */
    public static boolean keyRoomHolds(boolean handedOver, boolean holdsKey, boolean keyTaken) {
        return handedOver && holdsKey && !keyTaken;
    }

    /**
     * With no starred mob of the room in sight, none left to a bat, none remembered (lost from view or skipped),
     * at least one seen dying here and the map not saying cleared yet, the room is left now and the next one picked; it
     * counts when the map clears it, and is picked again (a mob that was never seen) if the map has not after
     * {@link #PENDING_CLEAR_TICKS}. A room handed over by Auto Secret or Autopilot ends the same way (acgaps2-1121: the
     * map's checkmark came 4-5 ticks after the last death, stood through in every room), but only with no mob left to a
     * bat and not in a key room, whose key drops at that death and is picked up before the hand-back.
     * @return true when the room was left
     */
    private static boolean moveOnAtLastDeath(Minecraft client, DungeonLayout layout, int room) {
        boolean keyTaken = singleRoom != null && roomName != null
                && (roomName.equals(keyTakenRoom) || client.player != null && keyLeftIn(client, layout, room));
        if (!DungeonModel.hasRoomStates() || roomName == null || MidasAltar.ROOM.equals(roomName) && !midasDead()
                || princeHolds(client, layout, room)
                || keyRoomHolds(singleRoom != null, KeyRooms.guardOf(layout, room) != null, keyTaken)) {
            return false;
        }
        if (client.player == null) {
            return false;
        }
        if (keyTaken) {
            // Its key drops at its last starred death: a remembered mob, spot or unseen tile of it is stale.
            LOGGER.info("[AutoClear] {}: its own key is picked up or lies for later - left now ({} remembered mob(s) of it ignored)",
                    roomName, knownMobs(client, layout, room).size());
            return handBack();
        }
        int[] tiles = layout.tiles(room);
        boolean inSightNow = roomInSight(client.player.position(), tiles);
        if (!inSightNow && (roomSightMask & allTiles(tiles)) != allTiles(tiles)) {
            // a mob at the far end of a long room never in sight this visit may not be loaded on his client: only the map says it is done
            return heldAtLastDeath("a tile of the room never came within " + (int) LAST_DEATH_SIGHT + " blocks");
        }
        int leftToBats = 0;
        int leftToCasts = 0;
        boolean keyRoom = KeyRooms.guardOf(layout, room) != null;
        for (var e : seenMobs.entrySet()) {
            if (!roomName.equals(e.getValue().room())) {
                continue;
            }
            Flight f = doomed.get(e.getKey());
            if (f != null && f.bats() == 0) {
                if (ImpactAnswer.overdue(e.getKey())) {
                    return heldAtLastDeath(f.name() + " still stands past the deaths of the cast it was left to");
                }
                if (keyRoom && e.getValue().pos().distanceTo(client.player.position()) > KEY_SURE) {
                    return heldAtLastDeath("the key may drop out of reach, at " + f.name());
                }
                leftToCasts++;
                continue;
            }
            if (f != null && f.bats() == 1 && !e.getValue().lost() && (e.getValue().vel() == null
                    || e.getValue().vel().horizontalDistance() < WeaponReach.LEAD_MIN_SPEED)) {
                // (Nor a walking one: if its bat misses it may walk out of the room, and the room then cannot be cleared
                // from it - 1020-sim-ac-speed with walking mobs gave Flags up after a missed bat.)
                // (Not one left to several bats on the damage seen: one of those missing leaves it alive, and the
                // come-back for it cost more than the wait - 1020-sim-ac-speed at 60 health, 108 room visits for 44.)
                leftToBats++;   // a trusted bat is on its way: its kill is seen from wherever he is by then
                continue;
            }
            // one alive somewhere (in view without its tag, or lost from view)
            return heldAtLastDeath(e.getValue().name() + " seen here is still alive" + (e.getValue().lost() ? " (out of view)" : ""));
        }
        if (deathsInRoom + leftToBats + leftToCasts == 0 || singleRoom != null && leftToBats > 0) {
            return false;
        }
        if (!knownMobs(client, layout, room).isEmpty()) {
            return heldAtLastDeath("a mob of the room is still known");
        }
        if (singleRoom != null && !noReactionMobs(client, layout, room).isEmpty()) {
            return heldAtLastDeath("a mob that did not react gets one more cast first");   // a whole run comes back by itself
        }
        if (!spotsWaiting.isEmpty()) {
            return heldAtLastDeath("a spawn spot in range has not been empty long enough");
        }
        if (!inSightNow) {
            sightSeenLeaves++;
        }
        if (leftToCasts > 0) {   // counted now: their deaths show once the room is no longer his
            mobsKilled += leftToCasts;
            for (int i = 0; i < leftToCasts; i++) {
                RoomClock.kill();
            }
            LOGGER.info("[AutoClear] {}: {} mob(s) left to the last cast count as dead ({} starred kill(s) this run)",
                    roomName, leftToCasts, mobsKilled);
        }
        if (singleRoom != null) {
            return handBack();
        }
        pendingClears.put(roomName, new long[]{ClearExecutor.clientTick(), com.killer560.hub.util.ServerLag.mark()});
        LOGGER.info("[AutoClear] {}: every starred mob seen here is dead ({} death(s)) or has a trusted bat on its way ({})"
                + " - going on now; the map's clear is counted when it comes, and the room is picked again if it has not"
                + " come in {} ticks", roomName, deathsInRoom, leftToBats, PENDING_CLEAR_TICKS);
        RoomClock.end("left at its last death");
        pathFailures = 0;
        releaseUse(client);
        roomName = null;
        targetId = -1;
        return true;
    }

    /** A room left at its last death: the next one is picked and its trip started in this same tick, not the next. */
    private static void decideOnceMore(Minecraft client, LocalPlayer player) {
        if (!running || decidingAgain) {
            return;
        }
        decidingAgain = true;
        try {
            sameTickLeaves++;
            decide(client, player);
        } finally {
            decidingAgain = false;
        }
    }

    private static boolean decidingAgain = false;
    /** Rooms left at their last death whose next step was decided in that same tick, ever - for the testkit. */
    private static int sameTickLeaves = 0;

    public static int sameTickLeaves() {
        return sameTickLeaves;
    }

    /** A handed-over room ends at its last death; it is handed back again if the map has not cleared it in time. */
    private static boolean handBack() {
        handedBack.put(roomName, new long[]{ClearExecutor.clientTick(), com.killer560.hub.util.ServerLag.mark()});
        roomsCleared++;
        LOGGER.info("[AutoClear] {}: every starred mob seen here is dead ({} death(s)) and none is known left - done"
                + " now; the room is handed back again if the map has not cleared it in {} ticks", roomName,
                deathsInRoom, PENDING_CLEAR_TICKS);
        RoomClock.end("cleared at its last death");
        finish(roomName + " cleared");
        return true;
    }

    /** Why the room was not left at a death, once a visit (after a death here, or with a mob left to its last hit): the
     *  "looking" ticks' cause in the log. */
    private static boolean heldAtLastDeath(String why) {
        if ((deathsInRoom > 0 || !doomed.isEmpty()) && !why.equals(lastDeathHeldWhy)) {
            lastDeathHeldWhy = why;
            LOGGER.info("[AutoClear] {}: not left at a death yet - {}", roomName, why);
        }
        return false;
    }

    /** Pending rooms the map now shows cleared are counted; those it still does not after the wait are dropped (picked
     *  again). Returns the names still waiting. */
    private static Set<String> pendingStill(DungeonLayout layout) {
        Set<String> out = new HashSet<>();
        for (var it = pendingClears.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            int r = AutoClearTargets.roomByName(layout, e.getKey());
            if (r >= 0 && AutoClearTargets.isCleared(layout, r)) {
                roomsCleared++;
                LOGGER.info("[AutoClear] room cleared: {} (on the map {} ticks after it was left)", e.getKey(),
                        ClearExecutor.clientTick() - e.getValue()[0]);
                it.remove();
                continue;
            }
            if (ClearExecutor.clientTick() - e.getValue()[0]
                    > PENDING_CLEAR_TICKS + com.killer560.hub.util.ServerLag.ticksSince(e.getValue()[1])) {
                LOGGER.info("[AutoClear] {} is still not cleared on the map {} ticks after its last death - it goes back in"
                        + " the order", e.getKey(), ClearExecutor.clientTick() - e.getValue()[0]);
                it.remove();
                continue;
            }
            out.add(e.getKey());
        }
        return out;
    }

    private static int pickRoom(DungeonLayout layout, AutoClearConfig cfg) {
        if (singleRoom != null) {
            int r = AutoClearTargets.roomByName(layout, singleRoom);
            if (r < 0) {
                stop(singleRoom + " is not on the map");
                return -1;
            }
            if (AutoClearTargets.isCleared(layout, r) && !(princeGoing(singleRoom) && layout.currentRoom() == r)) {
                finish(singleRoom + " is already cleared");
                return -1;
            }
            if (skippedRooms.contains(singleRoom)) {
                return -1;   // giveUpRoom already stopped the run
            }
            AutoClearTargets.Choice only = AutoClearTargets.choose(layout, List.of(r));
            if (only != null && only.door() >= 0) {
                openDoor(layout, only.door(), singleRoom);
                return -1;
            }
            doorTarget = -1;
            return r;
        }
        // Until the Blood door opens the rush is all there is: no Quiz, no come-back.
        boolean rushing = com.killer560.hub.autosecret.AutoSecretFeature.rushFirst(layout);
        if (quizGapNext != null && quizGapLost(layout)) {
            quizGapNext = null;
        }
        if (quizGapNext == null && !rushing && startQuizFirst(layout)) {
            return -1;
        }
        if (quizGapNext != null) {
            int gap = AutoClearTargets.roomByName(layout, quizGapNext);
            int door = AutoClearTargets.choose(layout, List.of(gap)).door();
            if (door >= 0) {
                openDoor(layout, door, quizGapNext);
                return -1;
            }
            quizGapNext = null;
            doorTarget = -1;
            return gap;
        }
        retakeMovedOn(layout);
        Set<String> pending = pendingStill(layout);
        Set<String> skip = skippedRooms;
        if (!pending.isEmpty()) {
            skip = new HashSet<>(skippedRooms);
            skip.addAll(pending);
        }
        List<Integer> candidates = AutoClearTargets.candidates(layout, cfg.getMode(), skip);
        if (rushing) {
            candidates.removeIf(r -> ChestClearRule.comeBackDue(layout.name(r)));
        } else if (quizKeyDoor >= 0) {
            int forKey = quizKeyPick(layout, cfg, skip);
            if (forKey >= 0) {
                publishPlan(layout, forKey, AutoClearTargets.ordered(layout, candidates));
            }
            if (forKey != NO_QUIZ_KEY) {
                return forKey;
            }
        }
        if (candidates.isEmpty() && !pending.isEmpty()) {
            action = "waiting for the map to clear " + String.join(", ", pending);
            return -1;   // nothing else to do: the room left at its last death is counted, or taken again, shortly
        }
        if (!rushing && candidates.isEmpty() && !ChestClearRule.releaseHeld(layout).isEmpty()) {
            candidates = AutoClearTargets.candidates(layout, cfg.getMode(), skip);   // the chest rule's rooms are due now
        }
        if (candidates.isEmpty() && skippedRooms.removeAll(lookAgain)) {
            LOGGER.info("[AutoClear] nothing else left - one more look at {}, where a mob did not react", lookAgain);
            lookAgain.clear();
            noReaction.replaceAll((id, tried) -> false);
            candidates = AutoClearTargets.candidates(layout, cfg.getMode(), skippedRooms);
        }
        AutoClearTargets.Choice c = candidates.isEmpty() ? null : AutoClearTargets.choose(layout, candidates);
        int back = rushing ? -1 : comeBackRoom(layout, cfg, c == null ? -1 : c.room());
        if (back >= 0) {
            return back;
        }
        if (c != null) {
            publishPlan(layout, c.room(), AutoClearTargets.ordered(layout, candidates));
        }
        // The rush's rooms done, its next door may still want the key of one that only counted as cleared for its chest.
        int door = c != null ? c.door() : rushing ? com.killer560.hub.livemap.autoclear.BloodRush.nextDoor(layout) : -1;
        int keyRoom = keyRoomBefore(layout, door, skip);
        if (keyRoom >= 0) {
            doorTarget = -1;
            LOGGER.info("[AutoClear] door {} wants a key and the team has none - clearing {}, which holds it", door,
                    layout.name(keyRoom));
            return keyRoom;
        }
        if (candidates.isEmpty() && rushing && givenUpKeyRoom(layout, door) >= 0) {
            action = "waiting to look for the key again";
            return -1;
        }
        if (candidates.isEmpty()) {
            finish(roomsCleared + " room(s) cleared, nothing left" + (skippedRooms.isEmpty() ? ""
                    : " (gave up on " + String.join(", ", skippedRooms) + ")"));
            return -1;
        }
        if (c == null) {
            finish("the uncleared rooms left are behind doors it does not open");
            return -1;
        }
        if (c.door() >= 0) {
            // Nothing else reachable: the wither door on the way is the only thing left before it can go on.
            openDoor(layout, c.door(), layout.name(c.room()));
            return -1;
        }
        doorTarget = -1;
        List<Integer> rush = AutoClearTargets.rushPool(layout, cfg.getMode());
        LOGGER.info("[AutoClear] next room {} ({}) - order {}", layout.name(c.room()),
                rush != null && !rush.contains(c.room()) ? "off the blood rush" : "on the blood rush",
                AutoClearTargets.ordered(layout, candidates).stream().map(layout::name).toList());
        return c.room();
    }

    /**
     * The room holding the key to the shut wither or Blood {@code door} when the team has none, a key is not lying in reach
     * and the room is open to him (29 s at a door with no key, the room that drops it left uncleared because the rush path
     * did not include it); -1 when the door can be opened or none is reachable. One that counts as cleared for its chest
     * still has the mob that drops the key.
     */
    private static int keyRoomBefore(DungeonLayout layout, int door, Set<String> skip) {
        int here = layout.currentRoom();
        if (here < 0 || door < 0 || doorKeys(Minecraft.getInstance().player, door == layout.bloodDoor()) > 0
                || door != layout.bloodDoor() && keyInView(Minecraft.getInstance(), false)) {
            return -1;
        }
        for (KeyRooms.Guard g : KeyRooms.guards(layout)) {
            if (g.door() == door && !skip.contains(layout.name(g.room()))
                    && (g.room() == here || DungeonMapPathfinder.findPath(layout, here, g.room(), false) != null)
                    && (!AutoClearTargets.isCleared(layout, g.room())
                    || ChestClearRule.returnNow(layout.name(g.room()), "it holds the key to door " + door))) {
                return g.room();
            }
        }
        // The key just spent on this door: it is opening, not waiting on another.
        boolean opening = door == doorTarget && doorClicks > 0 && !doorAcceptTimedOut;
        int left = opening ? -1 : givenUpKeyRoom(layout, door);
        if (left >= 0 && lookAgainDue(layout.name(left), door == layout.bloodDoor())
                && (left == here || DungeonMapPathfinder.findPath(layout, here, left, false) != null)) {
            lookAgainForKey(layout.name(left), door);
            return left;
        }
        return -1;
    }

    /** Rooms given up on this run: the tick it was, and how often each was gone back to for its key. */
    private static final java.util.Map<String, long[]> gaveUpOn = new java.util.HashMap<>();
    /** The given-up room being cleared again for its key and the door that key is for, or null and -1. */
    private static String keyBackRoom = null;
    private static int keyBackDoor = -1;

    /** Whether given-up room {@code name} is due another look for its key: paced as a left key is, never while one lies in view. */
    private static boolean lookAgainDue(String name, boolean blood) {
        long[] g = gaveUpOn.get(name);
        if (ClearExecutor.clientTick() - g[0] < keyRetryWait((int) g[1])) {
            return false;
        }
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k
                : com.killer560.hub.doorkeys.DungeonKeys.known(Minecraft.getInstance())) {
            if (k.blood() == blood) {
                return false;
            }
        }
        return true;
    }

    /** Takes {@code name} back in with its skipped mobs: nothing else opens the door he waits at. */
    private static void lookAgainForKey(String name, int door) {
        long tries = ++gaveUpOn.get(name)[1];
        skippedRooms.remove(name);
        lookAgain.remove(name);
        skippedMobs.clear();
        skippedIn.clear();
        noReaction.replaceAll((id, tried) -> false);
        keyBackRoom = name;
        keyBackDoor = door;
        LOGGER.info("[AutoClear] {} was given up on but holds the key to door {} - going back (time {})", name, door, tries);
    }

    /** The room given up on that holds the key to {@code door}, or -1. While there is one the rush is not over. */
    private static int givenUpKeyRoom(DungeonLayout layout, int door) {
        return gaveUpOn.isEmpty() || door < 0 ? -1
                : KeyRooms.roomFor(layout, door, n -> !gaveUpOn.containsKey(n) || !skippedRooms.contains(n));
    }

    /**
     * Publishes the queue this pick came from for the Auto Routes Progress HUD ({@link com.killer560.hub.autoroutes.RunPlan}):
     * the room picked first, then the rest in {@link AutoClearTargets#ordered} order. The pick is not always the head of
     * that order (the head may be behind a door that stays shut), so it is moved to the front rather than assumed.
     */
    private static void publishPlan(DungeonLayout layout, int picked, List<Integer> order) {
        // Asked every tick while no room is held (and at wither doors); the estimate walks a map path per room, so the
        // same plan goes out again only every PUBLISH_EVERY_TICKS.
        int key = java.util.Objects.hash(picked, order, roomsCleared, pendingClears.size(), skippedRooms.size());
        long now = ClearExecutor.clientTick();
        if (key == publishedKey && now - publishedTick < PUBLISH_EVERY_TICKS) {
            return;
        }
        publishedKey = key;
        publishedTick = now;
        List<String> names = new java.util.ArrayList<>();
        List<Integer> rooms = new java.util.ArrayList<>();
        names.add(layout.name(picked));
        rooms.add(picked);
        for (int r : order) {
            if (r != picked) {
                names.add(layout.name(r));
                rooms.add(r);
            }
        }
        // Rooms the chest rule counts as cleared that the map does not yet: a come-back may still take him there, so the
        // trip back is priced in the time left (killer560, 2026-10-20: rooms left behind and gone back to at the end).
        List<Integer> priced = new java.util.ArrayList<>(rooms);
        for (String name : ChestClearRule.pendingUncleared(layout)) {
            int r = AutoClearTargets.roomByName(layout, name);
            if (r >= 0 && !priced.contains(r) && AutoClearTargets.allowedByMode(layout,
                    AutoClearConfig.getInstance().getMode(), skippedRooms, r)) {
                priced.add(r);
            }
        }
        // A room left at its last death (pendingClears) is done for the header too: the next pick leaves it out of the
        // order, and counting it nowhere read "0% (0/1)" after the first of two rooms until the map's clear came in
        // (testkit 131 hud, 2026-10-25). If the map never clears it, it goes back in the order and out of this count.
        int leftAtDeath = 0;
        for (String name : pendingClears.keySet()) {
            if (!names.contains(name)) {
                leftAtDeath++;
            }
        }
        com.killer560.hub.autoroutes.RunPlan.publish(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_CLEAR, names, null,
                roomsCleared + leftAtDeath, estimateSeconds(layout, priced));
    }

    private static int publishedKey;
    private static long publishedTick = Long.MIN_VALUE / 2;
    static final int PUBLISH_EVERY_TICKS = 10;

    /** Seconds a room's clear takes, travel excluded, before this run has cleared one (Dungeon Autopilot's start value). */
    static final double CLEAR_SECONDS_GUESS = 12.0;

    /**
     * The time the rooms left take (killer560, 2026-10-18: "an estimated time till completion that counts down"). Once
     * this run has cleared a room, its own pace: the seconds it has run over the rooms it cleared, per room left. Before
     * that: the etherwarp trip to each room in order (as {@link com.killer560.hub.autoroutes.RunPlan#tripSeconds} prices
     * one) plus {@link #CLEAR_SECONDS_GUESS} a room. NaN with no player.
     * <p>
     * All-inclusive (killer560, 2026-10-20: "if there is a wither door blocking off a section it doesn't include that
     * other section into the clear timer"): the rooms counted are the plan's, plus the rooms not identified yet
     * ({@link #unidentifiedRoomsLeft}), which is what a room behind a shut wither door usually is - the map shows it gray
     * and nothing has scanned it, so it is not a mob room to the plan and was left out. Each is counted at the plan's own
     * per-room figure (its pace, or the trip plus {@link #CLEAR_SECONDS_GUESS}), as a mob room, because its kind cannot be
     * known until it is seen. On top, every shut wither door on the way ({@link #witherDoorSeconds}). The plan itself
     * (what is picked, in what order, the HUD's room list) is unchanged; only the time counts these.
     */
    private static double estimateSeconds(DungeonLayout layout, List<Integer> rooms) {
        Minecraft client = Minecraft.getInstance();
        List<Integer> all = new java.util.ArrayList<>(rooms);
        all.addAll(unidentifiedRoomsLeft(layout, AutoClearConfig.getInstance().getMode(), all));
        if (roomsCleared > 0) {
            double perRoom = (System.currentTimeMillis() - runStartMs) / 1000.0 / roomsCleared;
            // The pace already holds any door opened so far; a door still shut is added as the open itself costs.
            return perRoom * all.size() + (client.player == null ? 0.0 : witherDoorSeconds(client, layout, all));
        }
        if (client.player == null) {
            return Double.NaN;
        }
        double x = client.player.getX();
        double z = client.player.getZ();
        double total = witherDoorSeconds(client, layout, all);
        for (int r : all) {
            int[] tiles = layout.tiles(r);
            if (tiles == null || tiles.length == 0) {
                continue;
            }
            BlockPos c = DungeonLayout.cellCenter(tiles[0]);
            double dx = c.getX() + 0.5 - x;
            double dz = c.getZ() + 0.5 - z;
            total += com.killer560.hub.autoroutes.RunPlan.tripSeconds(Math.sqrt(dx * dx + dz * dz), 1)
                    + RoomCosts.seconds(layout.name(r), CLEAR_SECONDS_GUESS);
            x = c.getX() + 0.5;
            z = c.getZ() + 0.5;
        }
        return total;
    }

    /** Blocks a key not dropped yet is priced at: it drops in a room being cleared, so about half a room's detour. */
    static final double UNSEEN_KEY_BLOCKS = 16.0;

    /**
     * Rooms on the map with no identity yet (no room database entry: the gray "?" room behind a shut wither door, or one
     * further on that the world scan has not read), not cleared, not in {@code counted}, that the run would reach: a way
     * to them from where he is (or the Entrance) with locked doors passable but no shut BLOOD door on it - the room behind
     * that is the Blood Room, never cleared. In Blood Rush Split mode only those on the rush path. Timer only: the plan
     * still picks only identified mob rooms. A one-tile piece of a larger room not merged yet would be counted on its own.
     */
    private static List<Integer> unidentifiedRoomsLeft(DungeonLayout layout, AutoClearConfig.Mode mode,
                                                       List<Integer> counted) {
        List<Integer> out = new java.util.ArrayList<>();
        int from = layout.currentRoom() >= 0 ? layout.currentRoom() : AutoClearTargets.entranceRoom(layout);
        if (from < 0) {
            return out;
        }
        List<Integer> rush = AutoClearTargets.rushPool(layout, mode);
        for (int r = 0; r < layout.roomCount(); r++) {
            if (layout.entry(r) != null || r == from || counted.contains(r) || AutoClearTargets.isClearedOnMap(layout, r)
                    || (rush != null && !rush.contains(r))) {
                continue;
            }
            List<DungeonMapPathfinder.RoomStep> path = DungeonMapPathfinder.findPath(layout, from, r, true);
            if (path != null && !crossesShutBloodDoor(layout, path)) {
                out.add(r);
            }
        }
        return out;
    }

    private static boolean crossesShutBloodDoor(DungeonLayout layout, List<DungeonMapPathfinder.RoomStep> path) {
        for (DungeonMapPathfinder.RoomStep step : path) {
            int d = step.door();
            if (d >= 0 && layout.isLocked(d) && layout.doorType(d) == DungeonLayout.DOOR_BLOOD) {
                return true;
            }
        }
        return false;
    }

    /**
     * The shut wither doors between him and {@code rooms} (each counted once), priced as {@link #openDoor} works one: a
     * stop of its own at the door (a hop-long trip, {@link com.killer560.hub.autoroutes.RunPlan#tripSeconds}),
     * the turn and the click on the next tick, and {@link #DOOR_RETRY_TICKS} for the server's answer; for each door beyond the
     * team's keys a pickup - a lying key at the trip to it, a key not dropped yet at {@link #UNSEEN_KEY_BLOCKS}.
     */
    public static double witherDoorSeconds(Minecraft client, DungeonLayout layout, List<Integer> rooms) {
        int from = layout.currentRoom();
        if (from < 0) {
            return 0.0;
        }
        Set<Integer> doors = new HashSet<>();
        for (int r : rooms) {
            if (r == from) {
                continue;
            }
            List<DungeonMapPathfinder.RoomStep> path = DungeonMapPathfinder.findPath(layout, from, r, true);
            if (path == null) {
                continue;
            }
            for (DungeonMapPathfinder.RoomStep step : path) {
                int d = step.door();
                if (d >= 0 && layout.isLocked(d)) {
                    if (layout.doorType(d) != DungeonLayout.DOOR_WITHER) {
                        break;   // a blood door: never opened here (as AutoClearTargets.choose reads it)
                    }
                    doors.add(d);
                }
            }
        }
        if (doors.isEmpty()) {
            return 0.0;
        }
        double hop = ClearExecutor.hopRange();
        List<Double> lying = new java.util.ArrayList<>();
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.dropped(client)) {
            if (!k.blood() && !keysTried.contains(k.id())) {
                lying.add(com.killer560.hub.autoroutes.RunPlan.tripSeconds(
                        client.player.position().distanceTo(new Vec3(k.x(), k.y(), k.z())), 0));
            }
        }
        double perDoor = com.killer560.hub.autoroutes.RunPlan.tripSeconds(hop, 0) + (2 + DOOR_RETRY_TICKS) / 20.0;
        return com.killer560.hub.autoroutes.RunPlan.witherDoorSeconds(doors.size(), witherKeyCount(client.player),
                lying.stream().mapToDouble(Double::doubleValue).toArray(), perDoor,
                com.killer560.hub.autoroutes.RunPlan.tripSeconds(UNSEEN_KEY_BLOCKS, 0));
    }

    /** The rooms Auto Clear plans to do, the one under way first (empty when it is not running). For the testkit. */
    public static List<String> plannedRooms() {
        var plan = com.killer560.hub.autoroutes.RunPlan.of(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_CLEAR);
        return plan == null ? List.of() : plan.rooms();
    }

    // ---- the chest rule's come-back, taken while he is near (killer560, 2026-10-20) ----

    /**
     * killer560, 2026-10-20: "sometimes it is still leaving behind a random room uncleared and going back at the very end
     * way out of its way". Before the pick {@code next} takes him two rooms or more from a room the chest rule counts as
     * cleared but the map does not, that room is cleared now ({@link ChestClearRule#comeBackNear}); a room already due a
     * come-back that he is next to again goes first, wherever the order put it.
     * @return the room to clear now, or -1
     */
    private static int comeBackRoom(DungeonLayout layout, AutoClearConfig cfg, int next) {
        if (com.killer560.hub.autosecret.AutoSecretFeature.stcSecretsLeft()) {
            return -1;   // Secret Then Clear still has secrets to get: come-backs wait for the clears phase
        }
        int here = layout.currentRoom();
        String back = ChestClearRule.comeBackNear(layout, here, next,
                r -> AutoClearTargets.allowedByMode(layout, cfg.getMode(), skippedRooms, r));
        if (back == null) {
            return -1;
        }
        int b = AutoClearTargets.roomByName(layout, back);
        if (b < 0 || AutoClearTargets.isCleared(layout, b)
                || (b != here && DungeonMapPathfinder.findPath(layout, here, b, false) == null)) {
            return -1;
        }
        doorTarget = -1;
        List<Integer> candidates = AutoClearTargets.candidates(layout, cfg.getMode(), skippedRooms);
        publishPlan(layout, b, AutoClearTargets.ordered(layout, candidates));
        LOGGER.info("[AutoClear] next room {} (come back while near - the chest rule) - before {}", back,
                next < 0 ? "nothing else" : layout.name(next));
        return b;
    }

    // ---- the Quiz first (killer560, 2026-10-20: "It should have focused quiz from the start prioritizing opening it as
    // fast as possible") ----

    private static final String QUIZ = "Quiz";
    /** Ticks in the Quiz, Oruo not begun, before the walk-in counts as not having started him. */
    static final int QUIZ_START_WAIT_TICKS = 5 * 20;
    /** Walk-ins that did not start Oruo before the Quiz is left to the rest of the run. */
    static final int QUIZ_MAX_START_TRIES = 2;
    /** A pick chose the Quiz: every decision is the Quiz's until it is done or given up. */
    private static boolean quizActive = false;
    private static boolean quizGaveUp = false;
    /** The trip under way (Phase.TRAVEL) is to the Quiz: its failure is the Quiz's, not a room's. */
    private static boolean quizTrip = false;
    private static int quizTripFails = 0;
    /** Trips onto Auto Quiz's answer spot from inside the room. */
    private static int quizSpotTrips = 0;
    private static int quizStartTries = 0;
    private static int quizWaitTicks = 0;
    private static long quizWaitLag = 0L;
    /** The last reason the Quiz was put off ("behind a wither door, no key"), so each is logged once. */
    private static String quizPutOff = null;
    /** A room to clear while Oruo's countdown runs (killer560, 2026-11-17: "if that timer isn't ready then don't go back
     *  to click it or wait there have it go clear"), taken by the next pick once its way is open; null none. By name: the
     *  map may number its rooms anew while a wither door on the way opens. */
    private static String quizGapNext = null;
    /** The {@link #quizGapState} the Quiz's own gap check last ran for, so it runs once per countdown, not every tick. */
    private static int quizGapCheckedFor = 0;
    /** Testkit: rooms cleared in Quiz gaps this run, and ticks stood at the Quiz with Oruo begun. */
    private static int quizGaps = 0;
    private static int quizIdleTicks = 0;

    /** The shut wither door the way to the Quiz waits on with no key held (the last pick's); -1 none. */
    private static int quizKeyDoor = -1;
    /** The room picked for that key until the key was looked for, and the ticks it has been looked for. */
    private static String quizKeyRoom = null;
    private static int quizKeyTicks = 0;
    /** A key's stand reaches the client at most this long after its room's last death. */
    private static final int KEY_SHOW_TICKS = 10;
    /** {@link #quizKeyPick}: no key is to be had now, any room may be picked. */
    private static final int NO_QUIZ_KEY = -2;

    public static int quizGapCount() { return quizGaps; }

    public static int quizIdleTicks() { return quizIdleTicks; }

    private static void resetQuiz() {
        quizGapNext = null;
        quizGapCheckedFor = 0;
        quizGaps = 0;
        quizIdleTicks = 0;
        quizActive = false;
        quizGaveUp = false;
        quizTrip = false;
        quizTripFails = 0;
        quizSpotTrips = 0;
        quizStartTries = 0;
        quizWaitTicks = 0;
        quizPutOff = null;
        quizKeyDoor = -1;
        quizKeyRoom = null;
    }

    /**
     * Quiz First for a run he started (not a room Auto Secret / Autopilot handed over, which do the Quiz themselves):
     * Auto Secret's Quiz First setting on, with Auto Quiz, which answers it - Auto Clear only gets him
     * there and waits; no answer is clicked here.
     */
    private static boolean quizWanted() {
        com.killer560.hub.autopuzzles.AutoPuzzlesConfig a = com.killer560.hub.autopuzzles.AutoPuzzlesConfig.getInstance();
        return singleRoom == null && !quizGaveUp && !Activities.isRunning("autosecret")
                && com.killer560.hub.autosecret.AutoSecretConfig.getInstance().isQuizFirst()
                && a.isAutoQuizEnabled() && a.isAutoPuzzlesMasterEnabled();
    }

    /** Answered, failed or done on the map or the tab list (its tick or cross), or solved by him. */
    private static boolean quizFinished(DungeonLayout layout, int quiz) {
        if (com.killer560.hub.puzzlesolvers.QuizState.done() || AutoClearTargets.isClearedOnMap(layout, quiz)
                || com.killer560.hub.autopuzzles.AutoPuzzleActivity.solvedByHim(QUIZ)) {
            return true;
        }
        for (com.killer560.hub.livemap.RoomStatus.Room r : com.killer560.hub.livemap.RoomStatus.rooms()) {
            if (r.room() == quiz && (r.cleared() || r.failed())) {
                return true;
            }
        }
        char tab = com.killer560.hub.scorecalc.ScoreCalculatorFeature.puzzleState(QUIZ);
        return tab == '\u2714' || tab == '\u2716';
    }

    /** At a pick: the Quiz is on the map and not done - it goes before any room's mobs. */
    private static boolean startQuizFirst(DungeonLayout layout) {
        quizKeyDoor = -1;
        if (!quizWanted()) {
            return false;
        }
        int quiz = AutoClearTargets.roomByName(layout, QUIZ);
        if (quiz < 0 || quizFinished(layout, quiz)) {
            return false;
        }
        String off = quizPutOffReason(layout, quiz);
        if (off != null) {
            if (!off.equals(quizPutOff)) {
                quizPutOff = off;
                LOGGER.info("[AutoClear] Quiz first: {} - it is asked again at every pick", off);
            }
            return false;
        }
        quizPutOff = null;
        quizKeyRoom = null;
        if (quizGapPick(layout, quiz)) {
            return false;   // pickRoom takes it
        }
        quizActive = true;
        quizWaitTicks = 0;
        pathFailures = 0;
        doorTarget = -1;
        LOGGER.info("[AutoClear] Quiz first: {} ({}) - before any room's mobs; Auto Quiz answers", layout.currentRoom() == quiz
                ? "in it" : "going to it", com.killer560.hub.puzzlesolvers.QuizState.describe());
        com.killer560.hub.autoroutes.RunPlan.publish(com.killer560.hub.autoroutes.RunPlan.Source.AUTO_CLEAR,
                List.of(QUIZ), List.of("Puzzle"), roomsCleared, Double.NaN);
        ModChat.log(CHAT, ModChat.text("Quiz first"));
        return true;
    }

    /**
     * Why the Quiz cannot be gone for right now, or null when it can: a way through open doors, or a wither door on the
     * way with a key in hand (or that door already being opened). A wither door with no key is {@link #quizKeyDoor}: the
     * room that holds it goes first ({@link #quizKeyPick}). Behind the blood door the rooms go on meanwhile.
     */
    private static String quizPutOffReason(DungeonLayout layout, int quiz) {
        String mate = com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(QUIZ);
        if (mate != null) {
            return mate + " is already doing it"; // Auto Quiz will not click there
        }
        int here = layout.currentRoom();
        if (here < 0 || here == quiz) {
            return null;
        }
        AutoClearTargets.Choice c = AutoClearTargets.choose(layout, List.of(quiz));
        if (c == null) {
            return "no way to it on the map yet (or only through the blood door)";
        }
        if (c.door() >= 0 && c.door() != doorTarget && witherKeyCount(Minecraft.getInstance().player) <= 0) {
            quizKeyDoor = c.door();
            return "behind wither door " + c.door() + " and nobody has a Wither Key";
        }
        return null;
    }

    /**
     * The next step to the key of {@link #quizKeyDoor}, before any other room: a key in view is gone for however far it
     * lies, else the room that holds it is picked ({@link KeyRooms#roomFor}), and once that room is over its key has
     * {@link #KEY_SHOW_TICKS} to show.
     * @return the room, -1 to pick nothing this tick, {@link #NO_QUIZ_KEY} when none is to be had now
     */
    private static int quizKeyPick(DungeonLayout layout, AutoClearConfig cfg, Set<String> skip) {
        Minecraft client = Minecraft.getInstance();
        if (cfg.isPickUpKeys() && keyInView(client, false)) {
            doorTarget = -1;
            keyAnyRange = true;
            pickUpKey(client, client.player, layout);
            return -1;
        }
        if (quizKeyRoom != null && standsUnderShot(quizKeyRoom)) {
            quizKeyTicks = 0;   // its key drops at that mob's death
        }
        if (quizKeyRoom != null && !skippedRooms.contains(quizKeyRoom) && quizKeyTicks++ < KEY_SHOW_TICKS) {
            action = "waiting for the key of " + quizKeyRoom;
            return -1;
        }
        if (quizKeyRoom != null) {
            LOGGER.info("[AutoClear] Quiz first: no key for wither door {} from {}", quizKeyDoor, quizKeyRoom);
        }
        quizKeyRoom = null;
        int here = layout.currentRoom();
        int r = KeyRooms.roomFor(layout, quizKeyDoor, skip::contains);
        if (r < 0 || r != here && DungeonMapPathfinder.findPath(layout, here, r, false) == null
                || AutoClearTargets.isCleared(layout, r)
                && !ChestClearRule.returnNow(layout.name(r), "it holds the key to wither door " + quizKeyDoor)) {
            return NO_QUIZ_KEY;
        }
        quizKeyRoom = layout.name(r);
        quizKeyTicks = 0;
        doorTarget = -1;
        LOGGER.info("[AutoClear] next room {} (Quiz first: the key to wither door {})", quizKeyRoom, quizKeyDoor);
        return r;
    }

    /** Every decision while the Quiz is the goal: get into the room (onto Auto Quiz's answer spot once known), then wait. */
    private static void quizStep(Minecraft client, LocalPlayer player, DungeonLayout layout) {
        releaseUse(client);
        int quiz = AutoClearTargets.roomByName(layout, QUIZ);
        if (quiz < 0 || quizFinished(layout, quiz)) {
            endQuiz(quiz < 0 ? "the Quiz left the map" : com.killer560.hub.puzzlesolvers.QuizState.done()
                    ? "every question answered" : "the map or tab list shows it done");
            return;
        }
        if (!quizWanted()) {
            endQuiz("Quiz First or Auto Quiz is off");
            return;
        }
        if (com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(QUIZ) != null) {
            endQuiz("a teammate was in it first");
            return;
        }
        int here = layout.currentRoom();
        BlockPos spot = com.killer560.hub.autopuzzles.AutoPuzzlesFeature.quizAnswerSpot();
        // As soon as a countdown is known, not only once he stands on the answer spot.
        if (com.killer560.hub.puzzlesolvers.QuizState.started() && quizGapState() != quizGapCheckedFor
                && quizGapPick(layout, quiz)) {
            quizActive = false;   // the next pick clears it, then asks the Quiz again
            return;
        }
        // Two trips onto the spot that left him off it: where he stands will do (Auto Quiz moves into reach of the answer).
        if (here == quiz && (spot == null || quizSpotTrips >= 2 || player.blockPosition().below().distSqr(spot) <= 2)) {
            action = "at the Quiz: " + com.killer560.hub.puzzlesolvers.QuizState.describe();
            if (com.killer560.hub.puzzlesolvers.QuizState.started()) {
                quizWaitTicks = 0;
                quizIdleTicks++;
                return;   // Auto Quiz clicks each answer the solver gives, when its cooldown ends
            }
            if (++quizWaitTicks == 1) {
                quizWaitLag = com.killer560.hub.util.ServerLag.mark();
                LOGGER.info("[AutoClear] at the Quiz ({}) - waiting for Oruo", com.killer560.hub.puzzlesolvers.QuizState.describe());
            }
            if (quizWaitTicks > QUIZ_START_WAIT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(quizWaitLag)) {
                quizWaitTicks = 0;
                if (++quizStartTries >= QUIZ_MAX_START_TRIES) {
                    giveUpQuiz("Oruo never began after " + quizStartTries + " wait(s) of " + QUIZ_START_WAIT_TICKS / 20
                            + " s in the room");
                } else {
                    LOGGER.info("[AutoClear] Quiz: Oruo has not begun in {} s here - waiting once more", QUIZ_START_WAIT_TICKS / 20);
                }
            }
            return;
        }
        if (here != quiz) {
            AutoClearTargets.Choice c = AutoClearTargets.choose(layout, List.of(quiz));
            if (c == null) {
                endQuiz("no way to it any more");
                return;
            }
            if (c.door() >= 0) {
                if (c.door() == doorTarget && doorClicks >= DOOR_MAX_CLICKS && doorShutSaid) {
                    giveUpQuiz("wither door " + c.door() + " on the way stayed shut");
                    return;
                }
                if (c.door() != doorTarget && witherKeyCount(player) <= 0) {
                    endQuiz("the way needs a Wither Key nobody has");
                    return;
                }
                openDoor(layout, c.door(), QUIZ);
                return;
            }
        }
        if (!AutoClearUtils.canPath(layout)) {
            action = "waiting for a way out before the trip to the Quiz";
            return;
        }
        if (quizTripFails >= MAX_PATH_FAILURES) {
            giveUpQuiz("no etherwarp path to it (" + quizTripFails + " tries)");
            return;
        }
        if (BODY.isHeld()) {
            phase = Phase.RELEASE;
            return;
        }
        ClearExecutor.setExternalOwner(true);
        boolean started;
        if (spot != null) {
            action = "etherwarp to the Quiz's answer spot";
            LOGGER.info("[AutoClear] trip to the Quiz's answer spot {}", spot.toShortString());
            if (here == quiz) {
                quizSpotTrips++;
            }
            ClearExecutor.etherPathExact(spot, null);
            started = true;
        } else {
            int[] tiles = layout.tiles(quiz);
            int tile = tiles[0];
            double best = Double.MAX_VALUE;
            for (int t : tiles) {
                BlockPos cc = DungeonLayout.cellCenter(t);
                double d = player.distanceToSqr(cc.getX() + 0.5, player.getY(), cc.getZ() + 0.5);
                if (d < best) {
                    best = d;
                    tile = t;
                }
            }
            action = "etherwarp to the Quiz";
            LOGGER.info("[AutoClear] trip to the Quiz (tile {}) - walking in starts Oruo", tile);
            started = AutoClearUtils.pathToRoom(layout, quiz, tile, 0);
            if (started) {
                ClearExecutor.endOnLanding();   // walking in starts Oruo: no settle first (acwait-1203)
            }
        }
        if (!started) {
            quizTripFails++;
            LOGGER.info("[AutoClear] the trip to the Quiz did not start ({} of {})", quizTripFails, MAX_PATH_FAILURES);
            return;
        }
        travelStarted = true;
        quizTrip = true;
        phase = Phase.TRAVEL;
    }

    /** How late a Quiz-gap clear may bring him back (killer560, 2026-11-17: "It can return a hair late as well if there are
     *  other things to do. It doesn't need to be back tick perfect") - about one small room's clear. */
    public static final int QUIZ_GAP_LATE_TICKS = 100;

    /**
     * While Oruo's countdown runs (from the last answer on, not only from his next line), and going back now would only
     * stand him at the Quiz: a room to clear first, from its clear from here (trips included, {@link #estimateClear}) plus
     * the trip back onto the answer spot. The longest clear that is back in time (with
     * {@link com.killer560.hub.autosecret.AutoSecretFeature#QUIZ_GAP_CLEAR_SPARE_TICKS} in hand) saves the most; failing
     * that, the one back least late, if within {@link #QUIZ_GAP_LATE_TICKS} - the room is work the floor needs anyway, so a
     * small late return costs less than the wait. With none through open doors and a Wither Key in hand, a room behind one
     * wither door by the same rule. False: Leave Rooms Early keeps him in the Quiz, no answer spot yet, the answer (nearly) open,
     * or no room in reach; he goes back and waits. Asked at a pick, and with the Quiz as the goal once per {@link #quizGapState}.
     *
     * @return whether {@link #quizGapNext} is set
     */
    private static boolean quizGapPick(DungeonLayout layout, int quiz) {
        long left = com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable();
        BlockPos spot = com.killer560.hub.autopuzzles.AutoPuzzlesFeature.quizAnswerSpot();
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || spot == null || !com.killer560.hub.autosecret.AutoSecretConfig.getInstance().leavesQuiz()) {
            return false;
        }
        quizGapCheckedFor = quizGapState();
        Vec3 back = Vec3.atBottomCenterOf(spot.above());
        if (left <= etherTicks(player.position(), back) + ETHER_FIXED_TICKS) {
            return false;   // the answer opens about as he would get there: go now
        }
        int spare = com.killer560.hub.autosecret.AutoSecretFeature.QUIZ_GAP_CLEAR_SPARE_TICKS;
        Set<String> skip = new HashSet<>(skippedRooms);
        skip.addAll(pendingStill(layout));
        int best = -1;
        double bestTicks = 0;
        int late = -1;
        double lateBy = QUIZ_GAP_LATE_TICKS;
        List<Integer> rooms = AutoClearTargets.candidates(layout, AutoClearConfig.getInstance().getMode(), skip);
        int passes = witherKeyCount(player) > 0 ? 2 : 1;
        for (int pass = 1; pass <= passes && best < 0 && late < 0; pass++) {
            for (int r : rooms) {
                double[] est = r == quiz ? null : quizGapClear(layout, r, player.position(), pass == 2);
                if (est == null) {
                    continue;
                }
                double over = est[0] + etherTicks(new Vec3(est[1], est[2], est[3]), back) + spare - left;
                if (over <= 0 && est[0] > bestTicks) {
                    best = r;
                    bestTicks = est[0];
                } else if (over > 0 && over <= lateBy) {
                    late = r;
                    lateBy = over;
                }
            }
        }
        String q = com.killer560.hub.puzzlesolvers.QuizState.describe();
        int pick = best >= 0 ? best : late;
        if (pick < 0) {
            LOGGER.info("[AutoClear] Quiz countdown ({} ticks, {}): no room in reach to clear meanwhile - waiting there", left, q);
            return false;
        }
        quizGaps++;
        quizGapNext = layout.name(pick);
        int door = AutoClearTargets.choose(layout, List.of(pick)).door();
        LOGGER.info("[AutoClear] Quiz countdown ({} ticks, {}): clearing {} meanwhile ({}{})", left, q, quizGapNext,
                door < 0 ? "" : "through wither door " + door + ", ",
                best >= 0 ? "back in time" : "back about " + Math.round(lateBy) + " ticks late");
        ModChat.log(CHAT, ModChat.text("Quiz countdown: clearing " + quizGapNext + " meanwhile"));
        return true;
    }

    /**
     * {@link #estimateClearOrGuess} of {@code room} for a Quiz gap from {@code from}. {@code throughDoor}: only a room behind
     * one shut wither door, with the trip to that door and its opening; else only a room with an open way. Null: not that
     * kind, or no way.
     */
    private static double[] quizGapClear(DungeonLayout layout, int room, Vec3 from, boolean throughDoor) {
        AutoClearTargets.Choice c = AutoClearTargets.choose(layout, List.of(room));
        if (c == null || c.door() >= 0 != throughDoor) {
            return null;
        }
        if (!throughDoor) {
            return estimateClearOrGuess(from, layout.name(room), layout);
        }
        int here = layout.currentRoom();
        BlockPos stand = DungeonMapPathfinder.getDoorPos(layout, here, c.door());
        if (stand == null || doorRefuses(layout, c.door()) || DungeonMapPathfinder.findPath(layout, here, room, true)
                .stream().filter(s -> s.door() >= 0 && layout.isLocked(s.door())).count() > 1) {
            return null;
        }
        Vec3 door = Vec3.atBottomCenterOf(stand);
        double[] est = estimateClearOrGuess(door, layout.name(room), layout);
        if (est != null) {
            est[0] += etherTicks(from, door) + DOOR_THROUGH_TICKS;
        }
        return est;
    }

    /** The question waited for and the team's keys (one more may open a door): on the way to the Quiz and in it, the gap
     *  check runs once for each. */
    private static int quizGapState() {
        return com.killer560.hub.puzzlesolvers.QuizState.nextQuestion()
                + 4 * witherKeyCount(Minecraft.getInstance().player);
    }

    /** The Quiz gap's room is done or out of reach, or its shut door will not open in this countdown: it refuses, the key
     *  is gone, or the answer is open. Once clicked, a missing key is the server taking it. */
    private static boolean quizGapLost(DungeonLayout layout) {
        int r = AutoClearTargets.roomByName(layout, quizGapNext);
        AutoClearTargets.Choice c = r < 0 || AutoClearTargets.isCleared(layout, r) ? null
                : AutoClearTargets.choose(layout, List.of(r));
        if (c == null || c.door() < 0) {
            return c == null;
        }
        boolean opening = c.door() == doorTarget && doorClicks > 0 || DungeonLayout.doorOpening(c.door());
        return doorRefuses(layout, c.door()) || !opening && (witherKeyCount(Minecraft.getInstance().player) <= 0
                || com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable() <= 0);
    }

    /** The Quiz is over for now (done, or it cannot be got at): the rooms take over; a later pick may come back to it. */
    private static void endQuiz(String why) {
        quizActive = false;
        quizTrip = false;
        doorTarget = -1;
        LOGGER.info("[AutoClear] Quiz first over: {} ({}) - on to the rooms", why,
                com.killer560.hub.puzzlesolvers.QuizState.describe());
        if (com.killer560.hub.puzzlesolvers.QuizState.done()) {
            ModChat.log(CHAT, ModChat.good("Quiz done"));
        }
    }

    private static void giveUpQuiz(String why) {
        quizGaveUp = true;
        endQuiz("given up - " + why);
        say(ModChat.bad("Leaving the Quiz"), ModChat.dim(" - " + why));
    }

    // ---- wither doors (killer560, 2026-10-06: only when opening one is the only thing left before it can progress) ----

    private static int doorTarget = -1;
    /** The door a trip to its approach spot has finished for: from then on it is clicked from where he stands. */
    private static int doorTripDone = -1;
    /** The door already faced while its click waits (no key yet, mobs behind not made), -1 none. */
    private static int doorFacedWaiting = -1;

    /** At the door with its click held: body and camera onto it now, once; the click's own turn comes when it may go. */
    private static void faceWhileWaiting(LocalPlayer player, Vec3 eye, BlockPos target, int door) {
        if (doorFacedWaiting == door || !AutoSecretConfig.getInstance().isFaceDoorOnArrival()) {
            return;
        }
        doorFacedWaiting = door;
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, Vec3.atCenterOf(target));
        BODY.turnShown(player, player.getYRot() + Mth.wrapDegrees(r.yaw() - player.getYRot()), Mth.clamp(r.pitch(), -90f, 90f));
    }
    /** The tick this door was last found out of reach after a trip to it (0: never). */
    private static long doorShortTick = 0L;
    private static long doorShortAt = Long.MIN_VALUE;
    private static boolean saidNoKey = false;
    /** Our last click on the door: its block-click sequence (the server acks it, util/ChestWindows), -1 none waiting. */
    private static int doorClickSeq = -1;
    /** Keys the team had when that click went out: fewer since is the server taking the key - the door is opening. */
    private static int doorKeysAtClick = 0;
    /** The server took the key for our click: wait for the door to go, click no more. */
    private static boolean doorAccepted = false;
    /** Client tick the key was seen taken, and whether its wait has run out (the door stood {@link #DOOR_OPEN_MAX_TICKS}). */
    private static long doorAcceptedTick = 0L;
    private static boolean doorAcceptTimedOut = false;
    /** A taken key's door goes within a second on Hypixel; past this it is shut for good (key count dropped elsewhere). */
    static final int DOOR_OPEN_MAX_TICKS = 100;
    /** Clicks of ours on this door, and the client tick of the last one. */
    private static int doorClicks = 0;
    private static long doorLastClickTick = 0L;
    /** The "stayed shut" line has been said for this door. */
    private static boolean doorShutSaid = false;
    /** The click count the "clicking again" line was said after. */
    private static int doorRetrySaid = 0;
    /** Client tick the world border began refusing the door click (Shadow Assassin leap), -1 none. */
    private static long doorBorderSinceTick = -1;
    /** When the door's click began waiting for the mobs behind it (KeyRooms.unmadeBehind), or -1. */
    private static long doorUnmadeSinceTick = -1;
    private static long doorStartTick = 0L;
    /** A walk to this door got stuck: etherwarp to it from now on. */
    private static boolean walkOffDoor = false;
    /**
     * The failsafe (killer560, 2026-10-20: a wither door "was tried too early, and failed"): while the door still stands
     * {@link #DOOR_RETRY_TICKS} ticks after our click, the click goes again, up to {@link #DOOR_MAX_CLICKS} (about a
     * second), then one line and it waits for a teammate. The door counts as open only when its blocks are gone (the
     * server's block updates, {@link #doorClickBlock}); a late or lost server answer is just the next try. Until then it
     * read an unchanged key count two ticks after the click's ack as a refusal and gave up after three, which a click the
     * server handled late (just after a landing) could spend in a few ticks.
     */
    static final int DOOR_RETRY_TICKS = 5;
    static final int DOOR_MAX_CLICKS = 12;
    /** From landing at a shut wither door with its key to the way through: the turn, the click, the server's answer and
     *  the ticks the door stands as barriers. */
    static final int DOOR_THROUGH_TICKS = 21;

    /** Nothing opens this door for now: it stayed shut after every click, or no trip from this room gets to it. */
    private static boolean doorRefuses(DungeonLayout layout, int door) {
        return door == doorTarget && doorShutSaid || door == blockedDoor && layout.currentRoom() == blockedRoom;
    }

    /** The team's wither keys as this client can count them: the sidebar / chat count, the sim's, a hotbar key item. */
    private static int witherKeyCount(LocalPlayer player) {
        int n = com.killer560.hub.doorkeys.DungeonKeys.witherKeys();
        if (com.killer560.hub.dungeon.SimHooks.isActive()) {
            n = Math.max(n, com.killer560.hub.dungeon.SimHooks.keysHeld());
        } else if (com.killer560.hub.modules.Modules.installed("witherdoors")
                && com.killer560.hub.witherdoors.WitherDoorsFeature.isWitherKeyHeld()) {
            n = Math.max(n, 1);
        }
        return Math.max(n, ItemIdentity.findHotbarSlotById(player, "WITHER_KEY") >= 0 ? 1 : 0);
    }

    /** Keys for a door: the team's blood key for the blood door (not an item; with no Keys line yet 1 unless one lies in
     *  view, a click without it is only refused), else the wither keys. */
    private static int doorKeys(LocalPlayer player, boolean blood) {
        if (!blood) {
            return witherKeyCount(player);
        }
        int held = com.killer560.hub.doorkeys.DungeonKeys.bloodKey();
        return held > 0 || held < 0 && !keyInView(Minecraft.getInstance(), true) ? 1 : 0;
    }

    /** Whether a click from an eye at {@code eye} reaches the door block {@code target} (its box, as the server
     *  measures). */
    private static boolean doorInReach(LocalPlayer player, Vec3 eye, BlockPos target) {
        double reach = player.blockInteractionRange();
        return new AABB(target).distanceToSqr(eye) <= reach * reach;
    }

    /** openDoor's last logged wait, so each is said once until it changes (they set only the HUD action before 1122). */
    private static String doorWaitSaid = null;

    private static void doorWait(int door, String why) {
        action = why;
        if (!why.equals(doorWaitSaid)) {
            doorWaitSaid = why;
            LOGGER.info("[AutoClear] wither door {}: {} - deciding again every tick", door, why);
        }
    }

    /** A block to stand on at a door's approach; in a chunk the client lacks, read through the planner's view (the sim's
     *  server mirror; on Hypixel an unsent chunk is air to both), as AutoClearUtils does for a room's spot. */
    private static BlockPos doorStand(Minecraft client, BlockPos approach, int door) {
        if (TeleportUtils.landable(approach)) {
            return approach;
        }
        // Never across the door: a stand behind a shut door has no room route (entrance-noroute-1126).
        BlockPos lock = DungeonLayout.doorBlock(door);
        BlockPos near = TeleportUtils.nearestEtherwarpable(approach, lock);
        if (near == null && !com.killer560.hub.util.ClientChunks.isLoadedAt(client.level, approach.getX(), approach.getZ())) {
            near = TeleportUtils.nearestEtherwarpablePlanned(approach, lock);
        }
        return near;
    }

    /** The farthest room on the map's way to a door's near side with a tile whose middle chunk he has: {room, that tile
     *  nearest the door}, or null. */
    private static int[] loadedRoomToward(Minecraft client, DungeonLayout layout, int cur, int door) {
        int[] r = cur < 0 ? null : DungeonMapPathfinder.resolve(layout, cur, door, false);
        List<DungeonMapPathfinder.RoomStep> path = r == null ? null
                : DungeonMapPathfinder.findPath(layout, cur, layout.roomOfCell(r[1]), false);
        return loadedRoomOnPath(client, layout, cur, path, DungeonLayout.doorBlock(door), -1);
    }

    /** The farthest room of {@code path} (never {@code cur} or {@code skip}) with a tile whose middle chunk he has: {room,
     *  that tile nearest {@code lock}}, or null. */
    public static int[] loadedRoomOnPath(Minecraft client, DungeonLayout layout, int cur,
                                         List<DungeonMapPathfinder.RoomStep> path, BlockPos lock, int skip) {
        if (path == null) {
            return null;
        }
        for (int i = path.size() - 1; i >= 0; i--) {
            int room = path.get(i).room();
            if (room == skip) {
                continue;
            }
            int best = -1;
            double bestD = Double.MAX_VALUE;
            for (int t : room == cur ? new int[0] : layout.tiles(room)) {
                BlockPos c = DungeonLayout.cellCenter(t);
                if (com.killer560.hub.util.ClientChunks.isLoadedAt(client.level, c.getX(), c.getZ()) && c.distSqr(lock) < bestD) {
                    bestD = c.distSqr(lock);
                    best = t;
                }
            }
            if (best >= 0) {
                return new int[]{room, best};
            }
        }
        return null;
    }

    /** The first block of the door's column that is still there (the click goes on it), or null once it has gone. */
    private static BlockPos doorClickBlock(Minecraft client, int door) {
        BlockPos lock = DungeonLayout.doorBlock(door);
        for (BlockPos p : new BlockPos[]{lock.above(), lock, lock.above(2)}) {
            if (!client.level.getBlockState(p).getShape(client.level, p).isEmpty()) {
                return p;
            }
        }
        return null;
    }

    /** Where the look the server has heard, still the body's, strikes the door within his reach; null when it does not. */
    private static net.minecraft.world.phys.BlockHitResult heardDoorHit(Minecraft client, LocalPlayer player, int door, Vec3 eye) {
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        if (heard == null || Math.abs(Mth.wrapDegrees(heard[0] - player.getYRot())) > 0.01f
                || Math.abs(heard[1] - player.getXRot()) > 0.01f) {
            return null;
        }
        Vec3 end = eye.add(Vec3.directionFromRotation(heard[1], heard[0]).scale(player.blockInteractionRange()));
        BlockPos lock = DungeonLayout.doorBlock(door);
        for (int up = 0; up <= 2; up++) {
            BlockPos p = lock.above(up);
            net.minecraft.world.phys.BlockHitResult hit = client.level.getBlockState(p).getShape(client.level, p).clip(eye, end, p);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    /**
     * While the last warp of a trip to a door is in flight: the body turns to the door as seen from that landing, so the
     * server hears the look with the landing and the click goes on the landing tick. A warp keeps the look.
     * @return true when this trip ends at a door he can open
     */
    private static boolean faceDoorAhead(Minecraft client, LocalPlayer player) {
        BlockPos target = doorTarget < 0 || keyTrip || quizTrip || roamTrip || keyRoomTrip ? null
                : doorClickBlock(client, doorTarget);
        if (target == null || hisUseClicksQueued(client) > 0
                || doorKeys(player, doorTarget == DungeonLayout.current().bloodDoor()) <= 0
                || !ClearExecutor.landingOnly(player)) {
            return false;
        }
        Vec3 eye = ClearExecutor.landingsInFlight().getLast().add(0, player.getEyeHeight(), 0);
        if (!doorInReach(player, eye, target)) {
            return false;
        }
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, Vec3.atCenterOf(target));
        bodyWanted = true;
        float yaw = player.getYRot() + Mth.wrapDegrees(r.yaw() - player.getYRot());
        if (!BODY.isHeld() || Math.abs(yaw - player.getYRot()) > 0.5f || Math.abs(r.pitch() - player.getXRot()) > 0.5f) {
            BODY.turnShown(player, yaw, r.pitch());
        }
        return true;
    }

    /**
     * Gets through a shut wither door as fast as the server lets it (killer560, 2026-10-20: "during Auto Clear it is
     * slow to open wither doors"): to the door's approach - a walk only where no etherwarp gets there,
     * ending the tick the door is in reach, else an etherwarp trip that ends on the server's answer to its last landing
     * (it used the Interactive Map's slow trip, which waits ~9 ticks after landing) - and from the first tick the door is
     * in reach (trip or not) the key's slot and the body's turn together, the click the tick after. Then the door's blocks
     * going is the only "open": while they stand {@link #DOOR_RETRY_TICKS} after a click it clicks again, up to
     * {@link #DOOR_MAX_CLICKS} (not once the server has taken the key and none is left). Until 2026-10-20 it clicked at most
     * once a second (a 20-tick cooldown) and swapped to the key on a tick of its own. No key: it waits there and says so
     * once. Called each decision while the door is the only way on; it notices the door open and moves on.
     */
    private static void openDoor(DungeonLayout layout, int door, String behind) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        releaseUse(client);
        if (door == blockedDoor) {
            if (layout.currentRoom() == blockedRoom && layout.isLocked(door)) {
                heldUp(player, door, "no way to the wither door");
                return;
            }
            blockedDoor = -1;
        }
        if (door != doorTarget) {
            doorTarget = door;
            doorTripDone = -1;
            doorFacedWaiting = -1;
            doorShortTick = 0L;
            doorShortAt = Long.MIN_VALUE;
            saidNoKey = false;
            doorClickSeq = -1;
            doorAccepted = false;
            doorAcceptTimedOut = false;
            doorClicks = 0;
            doorLastClickTick = 0L;
            doorShutSaid = false;
            doorRetrySaid = 0;
            doorBorderSinceTick = -1;
            doorUnmadeSinceTick = -1;
            walkOffDoor = false;
            doorWaitSaid = null;
            doorStartTick = ClearExecutor.clientTick();
            LOGGER.info("[AutoClear] only a wither door ({}) stands before {} - going to it", door, behind);
        }
        final boolean blood = door == layout.bloodDoor();
        BlockPos target = doorClickBlock(client, door);
        if (target == null && layout.isLocked(door) && (doorOnly
                || !com.killer560.hub.chunkcache.ChunkCacheManager.isLoadedOrCached(client.level, DungeonLayout.doorBlock(door)))) {
            target = DungeonLayout.doorBlock(door).above();   // a door rooms away is not loaded yet: go toward it
        }
        if (target == null) {
            doorWait(door, "waiting for the wither door to finish opening");
            return;
        }
        boolean key = doorKeys(player, blood) > 0;
        if (key) {
            keyAnyRange = false;
        } else if (doorClicks == 0 && !keyAnyRange && AutoClearConfig.getInstance().isPickUpKeys() && keyInView(client, blood)) {
            // Before the trip to the door: it is the way on, however far it lies.
            keyAnyRange = true;
            LOGGER.info("[AutoClear] door {} wants a key and a {} lies in view - going for it", door, keyKind(blood));
            if (pickUpKey(client, player, layout)) {
                return;
            }
        }
        Vec3 eye = player.getEyePosition();
        boolean inReach = doorInReach(player, eye, target);
        int cur = layout.currentRoom();
        BlockPos approach = cur < 0 ? null : DungeonMapPathfinder.getDoorPos(layout, cur, door);
        if (approach == null && !inReach) {
            doorWait(door, "no way to the wither door");
            heldUp(player, door, action);
            return;
        }
        // Once a trip there has finished he is as close as the map takes him: its planner calls anything within five
        // blocks of the approach "already there", so asking again from 2.5-5 blocks off asked every tick for ever
        // (2026-10-07, testkit 131: "trip to wither door" and "Already there" on every tick, never a click).
        boolean arrived = doorTripDone == door;
        if (!inReach && !arrived) {
            // The approach is in the room in front of the door - the one its key drops in. Nobody in it yet: in on foot.
            for (KeyRooms.Guard g : doorOnly ? List.<KeyRooms.Guard>of() : KeyRooms.guards(layout)) {
                if (g.door() == door && keyRoomEntry(client, player, layout, g.room())) {
                    return;
                }
            }
            if (!AutoClearUtils.canPath(layout)) {
                action = "waiting for a way out before the trip to the wither door";
                return;
            }
            BlockPos goal = doorStand(client, approach, door);
            if (goal == null) {
                // He does not have the door's chunks yet (rooms away): into the farthest room on the map's way there whose
                // chunk he has, and the door is planned again on landing. It used to wait here for chunks that come only
                // once he moves (acdooronly-stall-1122: Door Only stood at the Entrance spawn).
                int[] step = loadedRoomToward(client, layout, cur, door);
                if (step == null) {
                    doorWait(door, "no block to stand on at the wither door");
                    heldUp(player, door, action);
                    return;
                }
                action = "etherwarp toward the wither door (" + layout.name(step[0]) + ")";
                startTrip(client, player, () -> AutoClearUtils.pathToRoom(layout, step[0], step[1], 0));
                if (phase == Phase.TRAVEL) {
                    keyRoomTrip = true;   // not the trip to the door: openDoor's "arrived" stays unset
                    keyRoomTripName = null;
                    LOGGER.info("[AutoClear] wither door {}: its chunks are not loaded here - trip toward it into {} (tile {})",
                            door, layout.name(step[0]), step[1]);
                }
                return;
            }
            final BlockPos stand = goal;
            final BlockPos click = target;
            double eyeHeight = player.getEyeHeight();
            // After a failed etherwarp toward it (a pocket the warp graph cannot leave), walk whenever there is a way on foot.
            if (!walkOffDoor && walkInsteadOfTrip(client, player, stand,
                    feet -> doorInReach(player, feet.add(0, eyeHeight, 0), click), "the wither door", true,
                    pathFailures > 0 || doorShortTick > 0)) {
                return;
            }
            action = "etherwarp to the wither door";
            startTrip(client, player, () -> {
                ClearExecutor.etherPathFast(stand, null);
                return true;
            });
            if (phase == Phase.TRAVEL) {
                LOGGER.info("[AutoClear] trip to wither door {} (approach {}, standing on {})", door,
                        approach.toShortString(), stand.toShortString());
            }
            return;
        }
        long now = ClearExecutor.clientTick();
        if (doorClicks > 0) {
            // The door still stands (target != null above): it is open only when its blocks go.
            if (!doorAccepted && doorKeys(player, blood) < doorKeysAtClick) {
                doorAccepted = true;
                doorAcceptedTick = now;
                LOGGER.info("[AutoClear] wither door {}: the server took the key {} ticks after the trip began - opening",
                        door, now - doorStartTick);
            }
            if (doorAccepted || DungeonLayout.doorOpening(door)) {
                // The AOTV in hand and the sneak heard as the blocks go: the way on starts that tick, not two later.
                primeTrip();
            }
            if (now - doorLastClickTick < DOOR_RETRY_TICKS) {
                action = doorAccepted ? "opening the wither door" : "waiting for the server's answer to the door click";
                return;
            }
            if (doorOnly && doorClicks >= DOOR_MAX_CLICKS && now - doorLastClickTick > 100) {
                doorClicks = 0;   // Door Only keeps trying: another round of clicks after 5 s
                doorShutSaid = false;
            }
            if (doorAccepted && !key && !doorAcceptTimedOut && now - doorAcceptedTick > DOOR_OPEN_MAX_TICKS) {
                doorAcceptTimedOut = true;   // the key went but the door stands: say so once and wait for a teammate
                doorClicks = DOOR_MAX_CLICKS;
            }
            if (doorClicks >= DOOR_MAX_CLICKS) {
                if (!doorShutSaid) {
                    doorShutSaid = true;
                    LOGGER.info("[AutoClear] wither door {} still shut {} ticks after click {} of {} (key taken {}, last click"
                            + " answered {}) - no more clicks, waiting for a teammate", door, now - doorLastClickTick,
                            doorClicks, DOOR_MAX_CLICKS, doorAccepted,
                            doorClickSeq >= 0 && com.killer560.hub.util.ChestWindows.acked(doorClickSeq));
                    say(ModChat.bad("The wither door stayed shut"), ModChat.dim(" - waiting there for a teammate"));
                }
                heldUp(player, door, "waiting at the wither door - it stayed shut");
                return;
            }
            if (doorAccepted && !key) {
                // The server took our key and the door is on its way out; with no key left there is nothing to click.
                action = "opening the wither door";
                return;
            }
            if (doorRetrySaid != doorClicks) {
                doorRetrySaid = doorClicks; // once per try, not once per tick while it turns or holds
                LOGGER.info("[AutoClear] wither door {} still shut {} ticks after click {} (answered {}) - clicking again"
                        + " ({} of {})", door, now - doorLastClickTick, doorClicks,
                        doorClickSeq >= 0 && com.killer560.hub.util.ChestWindows.acked(doorClickSeq), doorClicks + 1,
                        DOOR_MAX_CLICKS);
            }
        }
        if (DungeonLayout.doorOpening(door)) {
            // Barriers: the server is taking it away (the Fairy door by itself), and a click now lands on nothing.
            primeTrip();
            action = "opening the wither door";
            return;
        }
        if (!key) {
            // A key left earlier is the only way on: gone for again from here, then ever less often, but never given up.
            for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
                if (k.blood() == blood && keysTried.contains(k.id()) && keyRetryDue(k.id(), now)) {
                    keysTried.remove(k.id());
                    keyAnyRange = false;
                    LOGGER.info("[AutoClear] at wither door {} with no key - trying {} #{} again, left earlier", door,
                            keyKind(blood), k.id());
                }
            }
        }
        if (!inReach) {
            // A correction, a mob's knockback or a trip that ended short: go in again, at once and then every 2 s.
            long at = player.blockPosition().asLong();
            if (now - doorShortTick >= 40 || at != doorShortAt) {   // the same short spot again: every 2 s, not every tick
                doorShortTick = now;
                doorShortAt = at;
                doorTripDone = -1;
                LOGGER.info("[AutoClear] wither door {} is {} blocks away, out of reach - going to it again", door,
                        String.format(Locale.US, "%.1f", Math.sqrt(new AABB(target).distanceToSqr(eye))));
            }
            heldUp(player, door, "waiting for the door to come into reach");
            return;
        }
        if (!key) {
            faceWhileWaiting(player, eye, target, door);
            if (!saidNoKey) {
                saidNoKey = true;
                ModChat.log(CHAT, ModChat.text("Waiting at the " + (blood ? "blood" : "wither") + " door - nobody has the key yet"));
                LOGGER.info("[AutoClear] at wither door {} with no key - waiting", door);
            }
            String why = "waiting at the " + (blood ? "blood" : "wither") + " door - no key";
            if (com.killer560.hub.autosecret.AutoSecretConfig.getInstance().getRunMode()
                    == com.killer560.hub.autosecret.AutoSecretConfig.RunMode.PARTY) {
                action = why;   // Party Secrets: a teammate brings it
            } else {
                heldUp(player, door, why);
            }
            return;
        }
        if (!blood && doorClicks == 0 && KeyRooms.unmadeBehind(door)) {
            // Opened now, the room behind would be insta cleared and its key lost (KeyRooms.unmadeBehind).
            if (doorUnmadeSinceTick < 0) {
                doorUnmadeSinceTick = now;
                LOGGER.info("[AutoClear] the room behind wither door {} has no mobs yet - clicking once it does", door);
            }
            if (now - doorUnmadeSinceTick < KeyRooms.UNMADE_WAIT_TICKS) {
                faceWhileWaiting(player, eye, target, door);
                action = "waiting for the mobs behind the wither door";
                return;
            }
        }
        Vec3 aimAt = Vec3.atCenterOf(target);
        // The key's slot and the body's turn on the same tick (WitherDoorOpener's AIM step), the click on the next.
        int keySlot = blood ? -1 : ItemIdentity.findHotbarSlotById(player, "WITHER_KEY");
        boolean swapped = false;
        if (keySlot >= 0 && player.getInventory().getSelectedSlot() != keySlot) {
            select(client, player, keySlot);
            swapped = true;
        }
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, aimAt);
        float yaw = player.getYRot() + Mth.wrapDegrees(r.yaw() - player.getYRot());
        float pitch = Mth.clamp(r.pitch(), -90f, 90f);
        bodyWanted = true;
        // Any block of the door opens it: a heard look that strikes one is clicked along, so the eye's drops after a
        // landing (the sneak's, the last 0.05 blocks) cost no new turn.
        net.minecraft.world.phys.BlockHitResult hit = swapped || !BODY.isHeld() ? null : heardDoorHit(client, player, door, eye);
        if (hit == null && (swapped || !BODY.isHeld() || Math.abs(yaw - player.getYRot()) > 0.5f
                || Math.abs(pitch - player.getXRot()) > 0.5f)) {
            // Turn first: the click goes out a tick later, from a body a movement packet has already reported.
            BODY.turnShown(player, yaw, pitch);
            action = "turning to the wither door";
            return;
        }
        if (hit == null) {
            hit = client.level.getBlockState(target).getShape(client.level, target).clip(eye,
                    eye.add(aimAt.subtract(eye).normalize().scale(eye.distanceTo(aimAt) + 1.5)), target);
        }
        if (hit == null) {
            action = "no face of the wither door to click";
            return;
        }
        // A Shadow Assassin's leap puts the door outside the client's world border and vanilla drops the click unsent
        // (util/ShadowAssassinLeap): held here until the border lifts (up to HOLD_MAX_MS), not spent as a try.
        if (com.killer560.hub.util.ShadowAssassinLeap.refuses(client, target)) {
            if (doorBorderSinceTick < 0) {
                doorBorderSinceTick = now;
                LOGGER.info("[AutoClear] wither door {} is outside the world border ({}) - click held until the border"
                        + " lifts", door, com.killer560.hub.util.ShadowAssassinLeap.describe(client));
            }
            if ((now - doorBorderSinceTick) * 50L < com.killer560.hub.util.ShadowAssassinLeap.HOLD_MAX_MS) {
                action = "waiting for the world border to lift (Shadow Assassin)";
                return;
            }
        } else if (doorBorderSinceTick >= 0) {
            LOGGER.info("[AutoClear] the world border lifted after {} ticks - clicking wither door {}",
                    now - doorBorderSinceTick, door);
            doorBorderSinceTick = -1;
        }
        if (com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)) {
            // His right click goes in this tick's handleKeybinds: two uses in one tick, ours from a turned body.
            action = "his click goes this tick";
            return;
        }
        if (com.killer560.hub.util.ActionGate.hisActGoesThisTick(client)) {
            // His attack or drop key goes out after ours in this tick's handleKeybinds: vanilla sends none after a use (PacketOrderI / G).
            action = "letting his attack go first";
            return;
        }
        int keysNow = doorKeys(player, blood);
        if (client.gameMode.useItemOn(player, net.minecraft.world.InteractionHand.MAIN_HAND, hit)
                == net.minecraft.world.InteractionResult.FAIL) {
            // Refused before sending (outside the border past the hold): not a sent click, but a try, so the cap holds.
            doorClicks++;
            doorLastClickTick = now;
            action = "opening the wither door";
            LOGGER.info("[AutoClear] wither door {}: click {} refused client-side, not sent", door, doorClicks);
            return;
        }
        com.killer560.hub.compat.McCompat.swingUse(player);
        if (!doorAccepted) {
            doorKeysAtClick = keysNow;
        }
        doorClickSeq = com.killer560.hub.util.RightClick.lastUseOnSequence();
        doorClicks++;
        doorLastClickTick = now;
        heldAt = null;
        action = "opening the wither door";
        LOGGER.info("[AutoClear] clicked wither door {} at {} with the key (click {}, seq {}, {} ticks after the door"
                + " trip began)", door, hit.getBlockPos().toShortString(), doorClicks, doorClickSeq,
                ClearExecutor.clientTick() - doorStartTick);
    }

    // ---- dropped Wither Keys (killer560, 2026-10-19: "if a Wither Key drops ... walk to it and pick it up before going
    // on, so the wither door can be opened") ----

    /** Keys further than this from him are left to Auto Secret / Autopilot (or him): a detour across the map is not "on
     *  the way". A key stand is only tracked by the client within its entity range anyway. */
    static final double KEY_SEARCH_RANGE = 40.0;
    /** Set while a shut door waits on a key: the search has no range then and takes that door's kind. Cleared when one is held. */
    private static boolean keyAnyRange = false;
    /** The key being gone for is the Blood Key. */
    private static boolean keyBlood = false;
    /** Keys given another go after they had been left, and how often. */
    private static final java.util.Map<Integer, Integer> keysRetried = new java.util.HashMap<>();
    /** The wait from leaving a key to its second retry; it doubles with each, up to the maximum. */
    static final int KEY_RETRY_TICKS = 40;
    static final int KEY_RETRY_MAX_TICKS = 320;
    /** The tick the last key was left, and whether the floor graph was still warming then. */
    private static long keyLeftTick = 0L;
    private static boolean keyLeftCold = false;

    /** Whether left key {@code id} is due another go: at once the first time and once the floor graph is warm, then paced. */
    private static boolean keyRetryDue(int id, long now) {
        int tries = keysRetried.getOrDefault(id, 0);
        boolean warmed = keyLeftCold && EtherwarpPathfinder.fullWarm();
        if (tries > 0 && !warmed && now - keyLeftTick < keyRetryWait(tries - 1)) {
            return false;
        }
        keyLeftCold = false;
        keysRetried.put(id, tries + 1);
        return true;
    }

    private static int keyRetryWait(int tries) {
        return Math.min(KEY_RETRY_MAX_TICKS, KEY_RETRY_TICKS << Math.min(tries, 8));
    }

    /** Leaves the key being gone for: at a door that wants it, it is gone for again ({@link #keyRetryDue}), to another stand. */
    private static void leaveKey() {
        keysTried.add(keyId);
        keyLeftTick = ClearExecutor.clientTick();
        keyLeftCold = !EtherwarpPathfinder.fullWarm();
        if (lastKeyStand != null && !keyLeftCold) {
            keyStandsFailed.add(lastKeyStand);
        }
        keyId = -1;
    }

    /** Whether a dropped key of that kind not yet given up on is in the client's world. */
    private static boolean keyInView(Minecraft client, boolean blood) {
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
            if (k.blood() == blood && !keysTried.contains(k.id())) {
                return true;
            }
        }
        return false;
    }

    /** Where that key lies (in view or remembered from where it left it), or null once it is gone. */
    private static Vec3 keyPosition(Minecraft client, int id) {
        for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
            if (k.id() == id) {
                return new Vec3(k.x(), k.y(), k.z());
            }
        }
        return null;
    }

    /** A Wither Key lies in {@code room} too far to be picked up, left for when a door wants it. */
    private static boolean keyLeftIn(Minecraft client, DungeonLayout layout, int room) {
        double range = com.killer560.hub.autosecret.AutoSecretConfig.getInstance().keyPickupRange();
        return !com.killer560.hub.autosecret.AutoSecretFeature.rushFirst(layout)
                && com.killer560.hub.doorkeys.DungeonKeys.known(client).stream().anyMatch(k -> !k.blood()
                && layout.roomAtWorld(k.x(), k.z()) == room
                && client.player.position().distanceTo(new Vec3(k.x(), k.y(), k.z())) > range);
    }

    private static String keyKind(boolean blood) {
        return blood ? "Blood Key" : "Wither Key";
    }

    /** What the team holds of the kind being gone for. */
    private static int keysHeld() {
        return keyBlood ? Math.max(0, com.killer560.hub.doorkeys.DungeonKeys.bloodKey())
                : com.killer560.hub.doorkeys.DungeonKeys.witherKeys();
    }

    /** Ticks to stand in pickup range of a key before calling the try failed (Auto Secret's KEY_WAIT_TICKS). */
    static final int KEY_WAIT_TICKS = 40;
    /** Within this many blocks a key vanishing from the client means it was taken (Auto Secret's KEY_GONE_NEAR). */
    static final double KEY_GONE_NEAR = 12.0;

    /** The key stand being gone for, or -1. */
    private static int keyId = -1;
    /** The room that key lies in: picked up on the way here it is the last room's, and says nothing about this one. */
    private static String keyRoom;
    /** The room whose key was just picked up: it is left at its last death without waiting for the map's clear. */
    private static String keyTakenRoom;
    private static int seenPickups;
    /** The trip under way (Phase.TRAVEL) is to the key: its failure is not a failure of the room. */
    private static boolean keyTrip = false;
    /** A trip to this key has finished: out of range after it means the map cannot get closer, so it is left. */
    private static boolean keyTripDone = false;
    /** The trip that ended out of the key's reach was asked for once more: from close by it goes onto the stand itself. */
    private static boolean keyTripAgain = false;
    /** Stands of key {@link #keyStandsOf} a trip could not reach or no pickup came at, and the one the trip under way goes to. */
    private static final Set<BlockPos> keyStandsFailed = new HashSet<>();
    private static int keyStandsOf = -1;
    /** That key was not picked up from this far: the next stand is closer. */
    private static double keyNoPickup = Double.MAX_VALUE;
    /** The key already stepped away from once ({@link TeleportUtils#stepOffKey}). */
    private static int keySteppedOff = -1;
    private static int keyTripsFailed = 0;
    private static BlockPos lastKeyStand = null;
    static final int KEY_STAND_TRIES = 3;
    /** The one walk toward the current key (after its etherwarps got no closer) has been tried. */
    private static boolean keyWalkTried = false;
    private static int keyWaitTicks = 0;
    private static long keyWaitLag = 0L;
    private static int keyCountBefore = 0;
    private static double keyLastDist = -1;
    /** Keys tried and not picked up this run: never gone for again (no loop on a key in a wall). */
    private static final Set<Integer> keysTried = new HashSet<>();

    /**
     * Goes for a Wither Key lying within {@link #KEY_SEARCH_RANGE} (or the key a shut door waits on, Blood Key too, at any
     * distance): Auto Secret's key trip ({@code goKey}) - an
     * Interactive Map etherwarp onto the block nearest to him within the pickup range
     * ({@link com.killer560.hub.livemap.autoclear.TeleportUtils#standWithin}, Key Base Range + 5 less a margin), then standing there
     * until the server picks it up. The key is taken when the team's count goes up
     * ({@link com.killer560.hub.doorkeys.DungeonKeys#witherKeys}: sidebar, else the pickup chat lines) or the stand goes
     * while he is near it. Bounded: one trip, {@link #KEY_WAIT_TICKS} in range, then the key is left for this run.
     * @return true while the key owns this tick (nothing else is decided)
     */
    private static boolean pickUpKey(Minecraft client, LocalPlayer player, DungeonLayout layout) {
        double range = com.killer560.hub.autosecret.AutoSecretConfig.getInstance().keyPickupRange();
        if (keyId >= 0) {
            Vec3 lies = keyPosition(client, keyId);
            boolean counted = keysHeld() > keyCountBefore;
            if (counted || lies == null) {
                double gone = Math.max(KEY_GONE_NEAR, range + 4.0);
                if (counted || (keyLastDist >= 0 && keyLastDist <= gone)) {
                    LOGGER.info(String.format(Locale.US, "[AutoClear] key: %s #%d picked up (%s), %.2f blocks"
                                    + " from it the tick before; team now %d; chat: %s", keyKind(keyBlood), keyId,
                            counted ? "the team's count went up" : "the key left the world", keyLastDist, keysHeld(),
                            com.killer560.hub.doorkeys.DungeonKeys.lastPickupLine()));
                    ModChat.log(CHAT, ModChat.good(keyKind(keyBlood)), ModChat.dim(" picked up"));
                    keyTakenRoom = keyRoom;
                } else {
                    // Gone from the client far off is not picked up: it left tracking range.
                    LOGGER.info(String.format(Locale.US, "[AutoClear] key: %s #%d left the client's view %.1f"
                            + " blocks away - not counted as picked up", keyKind(keyBlood), keyId, keyLastDist));
                }
                keyId = -1;
                return false;
            }
            keyLastDist = player.position().distanceTo(lies);
        } else {
            com.killer560.hub.doorkeys.DungeonKeys.Dropped best = null;
            // A shut door wants a key: one anywhere in view is the way on (a 2x2 room's key dropped 50 blocks from the
            // door he went to wait at, and he waited there for 12 minutes).
            double bestD = keyAnyRange ? Double.MAX_VALUE : KEY_SEARCH_RANGE;
            // The door's own kind; in the rooms of a Blood Rush either one, the Blood Key opens its last door.
            boolean bloodDoor = doorTarget >= 0 && doorTarget == layout.bloodDoor();
            boolean wantBlood = keyAnyRange ? bloodDoor : isRushRun();
            boolean wantWither = !keyAnyRange || !bloodDoor;
            // Out of the pickup range, a Wither Key waits until a door is the next step (openDoor); not in a rush.
            boolean rush = com.killer560.hub.autosecret.AutoSecretFeature.rushFirst(layout);
            for (com.killer560.hub.doorkeys.DungeonKeys.Dropped k
                    : com.killer560.hub.doorkeys.DungeonKeys.known(client)) {
                if (!(k.blood() ? wantBlood : wantWither) || keysTried.contains(k.id())) {
                    continue;
                }
                double d = player.position().distanceTo(new Vec3(k.x(), k.y(), k.z()));
                if (!keyAnyRange && !k.blood() && !rush && d > range) {
                    continue;
                }
                if (d < bestD) {
                    bestD = d;
                    best = k;
                }
            }
            if (best == null) {
                return false;
            }
            keyId = best.id();
            com.killer560.hub.doorkeys.DungeonKeys.fetching(best.id());
            int in = layout.roomAtWorld(best.x(), best.z());
            keyRoom = in < 0 ? roomName : layout.name(in);
            keyBlood = best.blood();
            keyTripDone = false;
            keyTripAgain = false;
            keyWalkTried = false;
            keyTripsFailed = 0;
            if (keyStandsOf != keyId) {
                keyStandsOf = keyId;
                keyStandsFailed.clear();
                keyNoPickup = Double.MAX_VALUE;
            }
            lastKeyStand = null;
            keyWaitTicks = 0;
            keyCountBefore = keysHeld();
            keyLastDist = bestD;
            releaseUse(client);
            ModChat.log(CHAT, ModChat.text("Picking up the "), ModChat.value(keyKind(keyBlood)),
                    ModChat.dim(String.format(Locale.US, " (%.1f blocks away)", bestD)));
            LOGGER.info(String.format(Locale.US, "[AutoClear] key: a %s #%d lies at %.1f %.1f %.1f, %.1f blocks"
                            + " away (pickup range %.1f; team has %d) - going for it before %s", keyKind(keyBlood), keyId,
                    best.x(), best.y(), best.z(), bestD, range, keyCountBefore, roomName == null ? "the next room" : roomName));
        }
        releaseUse(client);
        Vec3 keyPos = keyPosition(client, keyId);
        double reach = Math.max(1.0, Math.min(keyNoPickup, range) - com.killer560.hub.livemap.autoclear.TeleportUtils.STAND_MARGIN);
        if (keyLastDist <= reach) {
            action = "waiting for the " + keyKind(keyBlood) + " pickup";
            if (++keyWaitTicks == 1) {
                keyWaitLag = com.killer560.hub.util.ServerLag.mark();
                LOGGER.info(String.format(Locale.US, "[AutoClear] key: %.2f blocks from %s #%d, inside the %.1f"
                        + " reach - waiting for the pickup", keyLastDist, keyKind(keyBlood), keyId, reach));
            }
            BlockPos off = keySteppedOff == keyId || !AutoClearUtils.canPath(layout) ? null : TeleportUtils.stepOffKey(player,
                    keyPos, range - TeleportUtils.STAND_MARGIN, keyWaitTicks, keyStandsFailed);
            if (off != null) {
                startTrip(client, player, () -> {
                    ClearExecutor.etherPathFast(off, null);
                    lastTripGoal = off;
                    sameGoalTrips = 1;
                    return true;
                });
                if (phase == Phase.TRAVEL) {
                    LOGGER.info(String.format(Locale.US, "[AutoClear] key: %s #%d not taken after %d ticks at %.2f blocks with no"
                            + " free slot - stepping off it onto %s", keyKind(keyBlood), keyId, keyWaitTicks, keyLastDist,
                            off.toShortString()));
                    keySteppedOff = keyId;
                    lastKeyStand = off;
                    keyTrip = true;
                    keyWaitTicks = 0;
                }
                return true;
            }
            if (keyWaitTicks > KEY_WAIT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(keyWaitLag)) {
                LOGGER.info(String.format(Locale.US, "[AutoClear] key: %s #%d still lying there after %d ticks"
                        + " %.2f blocks away - leaving it", keyKind(keyBlood), keyId, keyWaitTicks, keyLastDist));
                ModChat.log(CHAT, ModChat.bad("The " + keyKind(keyBlood) + " was not picked up"),
                        ModChat.dim(String.format(Locale.US, " from %.1f blocks - going on", keyLastDist)));
                if (com.killer560.hub.util.PickupRoom.free(player) > 0) {
                    keyNoPickup = keyLastDist;   // with no slot free closer is no better
                }
                leaveKey();
                return false;
            }
            return true;
        }
        if (keyTripDone && !keyTripAgain) {
            keyTripAgain = true;
            keyTripDone = false;
        }
        if ((keyTripDone || keyTripsFailed >= KEY_STAND_TRIES) && !keyWalkTried) {
            // The etherwarps get no closer (a key on a ledge the warp graph cannot land on, doc-sim-1101): walk to it once.
            if (landingFirst(player)) {
                return true;
            }
            keyWalkTried = true;
            BlockPos walkTo = com.killer560.hub.livemap.autoclear.TeleportUtils.standWithin(keyPos, reach, player.position());
            final double keyReach = reach;
            targetId = keyId;
            targetName = keyKind(keyBlood);
            if (walkTo != null && walkInsteadOfTrip(client, player, walkTo, feet -> feet.distanceTo(keyPos) <= keyReach,
                    "the " + targetName, false, true)) {
                LOGGER.info(String.format(Locale.US, "[AutoClear] key: the etherwarps ended %.2f blocks from %s #%d"
                        + " - walking to it", keyLastDist, targetName, keyId));
                keyTripDone = false;
                return true;
            }
        }
        if (keyTripDone) {
            LOGGER.info(String.format(Locale.US, "[AutoClear] key: the trip ended %.2f blocks from %s #%d (reach"
                    + " %.1f) - the map gets no closer, leaving it", keyLastDist, keyKind(keyBlood), keyId, reach));
            leaveKey();
            return false;
        }
        if (!AutoClearUtils.canPath(layout)) {
            action = "waiting for a way out before the trip to the " + keyKind(keyBlood);
            return true;
        }
        BlockPos goal = TeleportUtils.standForKey(player, keyPos, reach, keyStandsFailed);
        if (goal == null && !keyStandsFailed.isEmpty()) {
            keyStandsFailed.clear();   // every stand had its try: from the first again
            goal = TeleportUtils.standForKey(player, keyPos, reach, keyStandsFailed);
        }
        if (goal == null) {
            goal = TeleportUtils.nearestEtherwarpable(BlockPos.containing(keyPos));
        }
        if (goal == null) {
            LOGGER.info("[AutoClear] key: no block to stand on near {} #{} - leaving it", keyKind(keyBlood), keyId);
            leaveKey();
            return false;
        }
        final BlockPos stand0 = goal;
        lastKeyStand = goal.immutable();
        action = "etherwarp to the " + keyKind(keyBlood);
        startTrip(client, player, () -> {
            // The trip ends on the first landing in range should the warps to the stand pass one (etherPathWithin).
            ClearExecutor.etherPathWithin(stand0, keyPos, reach, true, null);
            lastTripGoal = stand0.immutable();
            sameGoalTrips = 1;
            return true;
        });
        if (phase == Phase.TRAVEL) {
            keyTrip = true;
            keyTripDone = true;
            LOGGER.info(String.format(Locale.US, "[AutoClear] key: trip to %s #%d, standing on %s (%.1f from the"
                    + " key)", keyKind(keyBlood), keyId, stand0.toShortString(),
                    keyPos.distanceTo(new Vec3(stand0.getX() + 0.5, stand0.getY() + 1.0, stand0.getZ() + 0.5))));
        }
        return true;
    }

    // ---- roaming a room that shows nothing (killer560, 2026-10-19: "when the current room is not yet clear but no mob
    // is visible or reachable, move around the room ... before giving up on the room") ----

    /** No starred mob in sight (or every one skipped as out of reach) this long: the first roam. Before 2026-10-19 the
     *  room was given up at {@link #NO_MOB_TICKS} with no move at all. */
    static final int ROAM_AFTER_TICKS = 40;
    /** After each roam landing: this long looking for the room's mobs before the next spot (or giving up). 30 until
     *  autoclear-speed-1020 (his study: Mossy, 280 ticks of roaming with no kill at four spots); a mob in range of the new
     *  spot is in the client's world a tick or two after the landing (the server's spawn packets), plus any server lag. */
    static final int ROAM_LOOK_TICKS = 3;
    /** At most this many spots per room. */
    static final int ROAM_MAX_SPOTS = 4;
    /** And at most this long from the first roam, however the trips went (real time; server lag stretches it). */
    static final long ROAM_TIME_LIMIT_MS = 25_000L;
    /** A spot must be this far from everywhere already looked from, or it shows nothing new. */
    static final double ROAM_MIN_SEPARATION = 8.0;
    /**
     * With no spot that far left and spots still untried, the farthest one at least this far is taken (ap-blood-melon-1129,
     * his Basement 11-29: three looks left all five spots 1.4-7.6 blocks off, so it gave up after one spot).
     */
    static final double ROAM_FALLBACK_SEPARATION = 4.0;
    /** The offset of each quadrant's look point from its tile center (a tile is 31 across). */
    private static final int ROAM_QUADRANT = 8;
    /** A door-side roam spot's look point: this far into the room from the door's center. */
    private static final double ROAM_DOOR_INSET = 4.0;
    /** Of {@link #roamSpots}, the door-side ones (tried on top of {@link #ROAM_MAX_SPOTS}). */
    private static int roamDoorSpots = 0;

    private static int roamSpotsTried = 0;
    private static long roamStartMs = 0L;
    /** No spot left, or the bound reached: give up the room as before. */
    private static boolean roamDone = false;
    /** The trip under way (Phase.TRAVEL) is a roam: its failure is not one of the room's tries. */
    private static boolean roamTrip = false;
    private static final List<Vec3> roamLookedFrom = new java.util.ArrayList<>();
    /** The room's candidate spots (computed on the first roam), minus those taken. */
    private static List<BlockPos> roamSpots = null;

    private static void restartRoam() {
        roamSpotsTried = 0;
        roamKnownTried = 0;
        taglessGone.clear();
        roamStartMs = 0L;
        roamDone = false;
        roamTrip = false;
        roamLookedFrom.clear();
        roamSpots = null;
    }

    private static void resetRoam() {
        restartRoam();
        walkOffRoam = false;
        noLandStands.clear();
        noLandFrom = null;
        noExitStands.clear();
        exitProbes.clear();
        exitHeld = null;
        exitOut.clear();
        exitChecked.clear();
        narrowChecks.clear();
        narrowOut.clear();
        skippedNoExit.clear();
        outsideFrom = null;
    }

    // ---- mobs that left the client's view alive (killer560, 2026-10-19: "the clear was still really unoptimal") ----
    // Altar, 2026-10-19 22:15:35-46: two Zombies at -184, 68, -96 were in the room's plan until he warped 36 blocks away
    // to -187, 70, -60; there they left the client's entity view (alive - the room was not cleared), the room showed
    // nothing for 46 ticks, and the first roam went 43 blocks the other way. Where a mob was last seen is the best guess
    // of where it is, so a room with such mobs (or with mobs skipped as out of reach) roams to them first, at once.

    /** Gone from the client while alive and at least this far away: it left the entity view, it did not die. A death is
     *  seen first as the mob no longer alive (its death animation), on a tick this class looks at. */
    static final double LOST_MIN_DISTANCE = 20.0;
    /** With only a spawn spot or a tile never in sight to go to after a death, the roam waits this long: the map clears a
     *  finished room 2-9 ticks after its last death. */
    static final int ROAM_KNOWN_AFTER_TICKS = 5;
    /** The server sends the mobs in range within 3 ticks of its own teleport packet, whatever the ping; one more to be sure. */
    static final int SENT_TICKS = 4;
    /** A mob this near him sideways is in his client's world, and one walks no faster than this a tick. */
    static final double MOB_RANGE = 48.0, MOB_SPEED = 0.4;
    /** A star tag is sent only this near (its mob from 48 blocks). */
    static final double TAG_RANGE = 24.0;
    /** Trips to known mobs per room (each lost mob is gone for once, so this only bounds a room that keeps losing them). */
    static final int ROAM_KNOWN_MAX = 6;
    /** Within this of the block a known mob is reached from, and it is not in sight: it is not there any more. */
    private static final double KNOWN_THERE = 3.0;

    /**
     * A starred mob as last seen: the entity itself, where, how far from him, whether it has since left the view alive
     * ({@code lost}), the room it counts for ({@code room}, by name - the edge rule below can keep it there a little past
     * the room's edge), its velocity in blocks a tick (smoothed over consecutive sightings, for the bat lead), the health
     * its name tag read (-1 none), and the ClearExecutor tick it was seen.
     */
    private record Seen(Entity mob, String name, Vec3 pos, double dist, boolean lost, String room, Vec3 vel, double health,
                        long tick) {
    }

    /**
     * Every starred mob of the run as last seen, by entity id, whatever room it is in (killer560, 2026-10-20: "keep the
     * last known position of each mob in the room ... and use it when planning a pathfind"). Since 2026-10-20 it lasts
     * the whole run instead of being cleared with each room's roam, so a room's mobs seen while clearing the one next to
     * it are still known when Auto Clear gets there. An entry is overwritten whenever the mob is seen (elsewhere
     * included), and dropped when it dies.
     */
    private static final java.util.Map<Integer, Seen> seenMobs = new java.util.HashMap<>();
    private static int roamKnownTried = 0;

    /**
     * killer560, 2026-10-20: "Sometimes a mob walks out of the room by a hair; Auto Clear then loses it and pathfinds
     * around the room looking for it." A mob seen in a room still counts for it while it is no further than this outside
     * the room's tiles (horizontally, each tile 32 across round {@link DungeonLayout#cellCenter} as
     * {@code MobEspFeature.currentRoomBox} reads them). "About one block"; 1.5 lets a mob standing in a doorway's gap
     * block and a half step past it stay.
     */
    static final double EDGE_MARGIN = 1.5;
    /** Mobs the edge rule has kept in their room, each logged once a run. */
    private static final Set<Integer> edgeLogged = new HashSet<>();

    /** A mob to roam to: last seen at {@code pos}; {@code lostId} >= 0 for a lost one (forgotten once gone for). */
    private record Known(String name, Vec3 pos, int lostId, String why, int taglessId) {
    }

    /** {@link Known#lostId} of a mob in view without its star tag ({@link Known#taglessId} is its entity id). */
    private static final int TAGLESS = -3;
    /** Untagged mobs of this room already gone to (or stood by): not gone to again this visit. */
    private static final Set<Integer> taglessGone = new HashSet<>();
    /** With an untagged mob known within {@link #TAG_RANGE}, the roam goes after this long with nothing in sight. */
    static final int ROAM_TAGLESS_AFTER_TICKS = 2;

    /** How far (blocks, horizontally) {@code x, z} lies outside {@code room}'s tiles; 0 inside them. */
    static double outsideRoom(DungeonLayout layout, int room, double x, double z) {
        int[] tiles = room < 0 ? null : layout.tiles(room);
        if (tiles == null || tiles.length == 0) {
            return Double.MAX_VALUE;
        }
        double best = Double.MAX_VALUE;
        for (int t : tiles) {
            BlockPos c = DungeonLayout.cellCenter(t);
            double dx = Math.max(0.0, Math.abs(x - (c.getX() + 0.5)) - 16.0);
            double dz = Math.max(0.0, Math.abs(z - (c.getZ() + 0.5)) - 16.0);
            best = Math.min(best, Math.sqrt(dx * dx + dz * dz));
        }
        return best;
    }

    /**
     * The room a starred mob counts for: the one under it, unless it was last counted for another room and is still
     * within {@link #EDGE_MARGIN} of that one (it walked out by a hair - it is still that room's mob, and that room's
     * clear still needs it). Null when it is on no room.
     */
    private static String mobRoom(DungeonLayout layout, Entity mob, Seen before) {
        int under = layout.roomAtWorld(mob.getX(), mob.getZ());
        String here = under < 0 ? null : layout.name(under);
        // A mob counts for the room it was first seen standing in, however far it walks (autoclear-speed-1020: the sim's
        // walking mobs; a zombie that strolled out of Overgrown Chains left it uncleared, and the room was given up after
        // four roam spots while the zombie stood in the next room). The edge rule below stays for a mob first seen there.
        // Only an uncleared mob room is a home (acreview-1123): mobs chase the player, and one first seen after it followed
        // him into a cleared room or a puzzle (Drop's two into white Sarcophagus, Sloth's tank seen from the Quiz) was pinned
        // there and never targeted back in its own room, a block from him. Such a mob counts where it stands until it is
        // seen in an uncleared mob room; a home that turns cleared on the map is dropped the same way.
        String home = homeRooms.get(mob.getId());
        if (home != null && !homeable(layout, AutoClearTargets.roomByName(layout, home))) {
            homeRooms.remove(mob.getId());
            if (clearedMobRoom(layout, AutoClearTargets.roomByName(layout, home))) {
                outlived.add(mob.getId());
                if (!tombMobIds.contains(mob.getId())) {   // (a tomb's own mob may outlive a clear he earned)
                    foughtRooms.remove(home);   // (an insta clear, whoever died in it before)
                }
            }
            home = null;
        } else if (before == null && home == null && clearedMobRoom(layout, under) && !foughtRooms.contains(here)) {
            outlived.add(mob.getId());
        }
        if (home == null && !outlived.contains(mob.getId()) && homeable(layout, under) && (before == null || before.lost() || before.room() == null
                || !homeable(layout, AutoClearTargets.roomByName(layout, before.room())))) {
            homeRooms.put(mob.getId(), here);
        } else if (home != null && !home.equals(here)) {
            return home;
        }
        if (before == null || before.lost() || before.room() == null || before.room().equals(here)) {
            return here;
        }
        int was = AutoClearTargets.roomByName(layout, before.room());
        double out = was < 0 ? Double.MAX_VALUE : outsideRoom(layout, was, mob.getX(), mob.getZ());
        if (out <= EDGE_MARGIN) {
            if (edgeLogged.add(mob.getId())) {
                LOGGER.info(String.format(Locale.US, "[AutoClear] %s at %s is %.2f blocks outside %s (over into %s) - still"
                                + " counted as its mob (edge %.1f)", mob.getName().getString(),
                        mob.blockPosition().toShortString(), out, before.room(), here, EDGE_MARGIN));
            }
            return before.room();
        }
        return here;
    }

    /** Each starred mob's room by entity id: where it was first seen (mobRoom). For the run. */
    private static final java.util.Map<Integer, String> homeRooms = new java.util.HashMap<>();
    /** Rooms cleared by kills (a starred mob was seen dying there before the clear): what still stands in one is another room's. */
    private static final Set<String> foughtRooms = new HashSet<>();
    /** Mobs whose own room the map cleared with them alive (an insta clear leaves them all standing): never another room's. */
    private static final Set<Integer> outlived = new HashSet<>();
    /** The run {@link #seenMobs} is of, the tick it was last kept up, and since when he has stood about here (+ lag mark). */
    private static int watchedRun = Integer.MIN_VALUE;
    private static long watchedTick = Long.MIN_VALUE / 2;
    private static Vec3 watchedFrom = Vec3.ZERO;
    private static final long[] hereSince = new long[2];

    /** A room a starred mob may be pinned to ({@link #mobRoom}): a mob room not yet cleared on the map. */
    private static boolean homeable(DungeonLayout layout, int room) {
        return room >= 0 && AutoClearTargets.isMobRoom(layout, room) && !AutoClearTargets.isClearedOnMap(layout, room);
    }

    private static boolean clearedMobRoom(DungeonLayout layout, int room) {
        return room >= 0 && AutoClearTargets.isMobRoom(layout, room) && AutoClearTargets.isClearedOnMap(layout, room);
    }

    /** Whether {@code mob} counts for {@code room}: under it, or kept there by the edge rule ({@link #mobRoom}). */
    private static boolean inRoom(DungeonLayout layout, int room, Entity mob) {
        if (tombOpen() && tombMobIds.contains(mob.getId())) {
            return princeFor.equals(layout.name(room));   // also out of a tomb beside a room already cleared
        }
        String home = homeRooms.get(mob.getId());
        if (home != null && homeable(layout, AutoClearTargets.roomByName(layout, home))) {
            return home.equals(layout.name(room));
        }
        if (layout.roomAtWorld(mob.getX(), mob.getZ()) == room) {
            return true;
        }
        Seen s = seenMobs.get(mob.getId());
        return s != null && !s.lost() && layout.name(room).equals(s.room())
                && outsideRoom(layout, room, mob.getX(), mob.getZ()) <= EDGE_MARGIN;
    }

    /**
     * Every running tick (waits and trips included, so a mob dying under a bat in flight is seen dying, not lost), and while
     * Auto Secret runs.
     */
    private static void watchMobs(Minecraft client, LocalPlayer player) {
        long tick = ClearExecutor.clientTick();
        int run = DungeonModel.resetGeneration();
        boolean gap = tick - watchedTick > 2;
        if (run != watchedRun) {
            watchedRun = run;
            homeRooms.clear();
            foughtRooms.clear();
            outlived.clear();
            gap = true;
        }
        if (gap) {   // any of them may have died or walked off meanwhile
            seenMobs.clear();
            spotNearSince.clear();
        }
        watchedTick = tick;
        Vec3 at = player.position();
        if (gap || at.distanceToSqr(watchedFrom) > 4.0) {
            hereSince[0] = tick;
            hereSince[1] = com.killer560.hub.util.ServerLag.mark();
        }
        watchedFrom = at;
        try {
            observeMobs(client, player);
            trackSpots(at);
        } catch (RuntimeException e) {
            LOGGER.warn("[AutoClear] watching the room's mobs failed", e);
        }
    }

    /** Whether the room's mobs exist by now (a look this long says so too, wherever he stood). */
    private static boolean roomMade(DungeonLayout layout, int room) {
        return deathsInRoom > 0 || noMobTicks > ROAM_AFTER_TICKS || KeyRooms.made(layout, room);
    }

    /** Whether everything in range of where he stands has had the time to reach his client. */
    private static boolean allSent() {
        return sentSince(hereSince);
    }

    private static boolean sentSince(long[] since) {
        return ClearExecutor.clientTick() - since[0] >= SENT_TICKS + com.killer560.hub.util.ServerLag.ticksSince(since[1]);
    }

    private static void observeMobs(Minecraft client, LocalPlayer player) {
        DungeonLayout layout = DungeonLayout.capture();
        long tick = watchedTick;
        java.util.Map<Integer, String> tags = new java.util.HashMap<>();
        Set<Integer> now = new HashSet<>();
        for (Entity mob : running ? starredAndPrince(client, tags) : MobEspFeature.starredMobs(client, tags)) {
            Seen before = seenMobs.get(mob.getId());
            String room = mobRoom(layout, mob, before);
            if (room == null) {
                continue;
            }
            now.add(mob.getId());
            if (running && before != null && before.lost()) {
                LOGGER.info(String.format(Locale.US, "[AutoClear] %s is in view again at %s, %.1f blocks away",
                        before.name(), mob.blockPosition().toShortString(), mob.distanceTo(player)));
            }
            Vec3 pos = mob.position();
            Vec3 vel = Vec3.ZERO;
            if (before != null && !before.lost() && tick - before.tick() == 1) {
                Vec3 step = pos.subtract(before.pos());
                // A step longer than two blocks is a teleport (or a fresh entity id's first move), not a walk.
                vel = step.lengthSqr() > 4.0 ? Vec3.ZERO : before.vel().scale(0.5).add(step.scale(0.5));
            }
            double hp = WeaponReach.tagHealth(tags.get(mob.getId()));
            if (hp < 0 && before != null) {
                hp = before.health();
            }
            if (running && before != null && before.health() > 0 && hp >= 0 && hp < before.health()
                    && batLogs.containsKey(mob.getId())) {
                noteDrop(before.health() - hp);
            }
            seenMobs.put(mob.getId(), new Seen(mob, mob.getName().getString(), pos, mob.distanceTo(player), false, room,
                    vel, hp, tick));
            // One that loads after the last death was counted: its room is back now, not when the wait for the map runs out.
            if (before == null && !doomed.containsKey(mob.getId())
                    && (pendingClears.containsKey(room) || handedBack.containsKey(room))
                    && !AutoClearTargets.isCleared(layout, AutoClearTargets.roomByName(layout, room))) {
                takeBackRoom(room);
            }
        }
        for (var it = seenMobs.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Seen s = entry.getValue();
            if (now.contains(entry.getKey())) {
                continue;
            }
            Entity e = client.level.getEntity(entry.getKey());
            double off = player.position().distanceTo(s.pos());
            // (killed and out of range in one tick: only the entity as it was still says that it died)
            if (e != null ? !alive(e) || e.isRemoved() : !s.lost() && s.mob() instanceof LivingEntity m && m.isDeadOrDying()) {
                it.remove();
                mobDied(layout, entry.getKey(), s);
                if (GhostMobs.noHitFrom(s.mob()) != null && noReaction.putIfAbsent(entry.getKey(), false) == null) {
                    lookAgain.add(s.room());
                }
            } else if (e != null) {   // too far off for its star tag; how far off it is tells a way out of view from a death
                entry.setValue(new Seen(e, s.name(), e.position(), e.distanceTo(player), false, s.room(),
                        s.lost() ? Vec3.ZERO : s.vel(), s.health(), tick));
            } else if (s.lost()) {
                if (off + (tick - s.tick()) * MOB_SPEED < MOB_RANGE && allSent()) {   // it cannot have walked out of range
                    it.remove();
                    LOGGER.info("[AutoClear] {} of {} is no longer at {}, {} blocks away - forgotten", s.name(), s.room(),
                            BlockPos.containing(s.pos()).toShortString(), Math.round(off));
                }
            } else if (s.dist() >= LOST_MIN_DISTANCE || off > SPOT_LOADED) {   // (a warp out of its range: no death)
                entry.setValue(new Seen(s.mob(), s.name(), s.pos(), s.dist(), true, s.room(), Vec3.ZERO, s.health(), s.tick()));
                if (running) {
                    LOGGER.info(String.format(Locale.US, "[AutoClear] %s of %s left the client's view alive at %s, %.1f blocks"
                                    + " away - its spot remembered", s.name(), s.room(),
                            BlockPos.containing(s.pos()).toShortString(), s.dist()));
                }
            } else {
                it.remove();       // gone this near: killed
                mobDied(layout, entry.getKey(), s);
            }
        }
    }

    /** The room's mobs worth going to with nothing in sight: those lost from view there, then those skipped. */
    private static List<Known> knownMobs(Minecraft client, DungeonLayout layout, int room) {
        List<Known> out = new java.util.ArrayList<>();
        String name = layout.name(room);
        for (var entry : seenMobs.entrySet()) {
            if (entry.getValue().lost() && name.equals(entry.getValue().room())) {
                out.add(new Known(entry.getValue().name(), entry.getValue().pos(), entry.getKey(), "left the view", -1));
            }
        }
        // Then those still loaded on his client but no longer carrying a star tag it can read (tl1127-roam-looking: Hypixel
        // drops tag stands nearer than the mobs, so a Redstone Warrior zombie 28 blocks off stood untagged while he looked
        // 41 ticks): where it stands now is known, so it is gone to at once instead of after the blind look.
        for (var entry : seenMobs.entrySet()) {
            Seen s = entry.getValue();
            if (s.lost() || !name.equals(s.room()) || doomed.containsKey(entry.getKey())
                    || taglessGone.contains(entry.getKey())) {
                continue;
            }
            Entity e = client.level.getEntity(entry.getKey());
            if (alive(e) && !e.isRemoved()) {
                out.add(new Known(s.name(), e.position(), TAGLESS, "in view without its star tag", entry.getKey()));
            }
        }
        for (int id : skippedMobs) {
            Entity e = client.level.getEntity(id);
            if (alive(e) && inRoom(layout, room, e)) {
                out.add(new Known(e.getName().getString(), e.position(), -1, "skipped as out of reach", -1));
            }
        }
        // Then the room's spawn spots no mob has been seen at (acslow-1121, killer560 2026-11-21: "you can assume they are
        // going to be in their blood rush waypoints by default"): a mob out of sight is most likely still on its spot, so
        // those are gone to after the short known-mob look, not after the 40-tick blind look and the quadrant spots.
        noteSpawnSpots(client, layout, room, List.of());
        for (Vec3 s : roomSpots) {
            if (!spotsSeen.contains(s) && !spotsWaiting.contains(s)) {
                out.add(new Known("spawn spot", s, SPAWN_SPOT, "no mob seen there yet", -1));
            }
        }
        return out;
    }

    /**
     * A starred mob that walked out through an open door counts for this room while it stands no further than this from
     * that door in a neighbor that has no claim on it (wandered-mob-1126, killer560 2026-11-26: "a mob has wandered out
     * of leaves into quiz but it cannot find the mob to clear the room" - a Leaves mob that chased him into the Quiz was
     * first seen there, so it counted for the Quiz, and Leaves was roamed and given up with it in sight). Half a tile.
     */
    static final double STRAY_DOOR_RANGE = 16.0;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** The room's open doors into another room: {door center x, z, neighbor room}. */
    private static List<double[]> openDoors(DungeonLayout layout, int room) {
        List<double[]> out = new java.util.ArrayList<>();
        int[] tiles = room < 0 ? null : layout.tiles(room);
        int g = DungeonLayout.GRID;
        for (int t : tiles == null ? new int[0] : tiles) {
            for (int[] d : DIRS) {
                int dx = t % g + d[0], dz = t / g + d[1], nx = dx + d[0], nz = dz + d[1];
                if (nx < 0 || nz < 0 || nx >= g || nz >= g || !layout.isDoor(dz * g + dx) || layout.isLocked(dz * g + dx)) {
                    continue;
                }
                BlockPos c = DungeonLayout.cellCenter(nx, nz);
                int nb = layout.roomAtWorld(c.getX() + 0.5, c.getZ() + 0.5);
                if (nb >= 0 && nb != room) {
                    Vec3 dc = DungeonLayout.doorCentre(dz * g + dx);
                    out.add(new double[]{dc.x, dc.z, nb});
                }
            }
        }
        return out;
    }

    /**
     * With none of the room's mobs in sight: a starred mob seen standing in a neighbor through one of the room's open doors,
     * within {@link #STRAY_DOOR_RANGE} of it, is made this room's (its home, {@link #mobRoom}) when nothing else can own
     * it - the neighbor is cleared on the map or no mob room (a puzzle, the Quiz), it has no home in another uncleared
     * room, and no other uncleared mob room's door into that neighbor is nearer it. An uncleared neighbor's mobs stay its
     * own (never taken: the map would not credit this room for them), and so does one that {@link #outlived} its own
     * room's clear. Reads only {@link #seenMobs}, no entity scan.
     * @return how many were taken
     */
    private static int adoptStrays(Minecraft client, DungeonLayout layout, int room) {
        if (!homeable(layout, room)) {
            return 0;   // done on the map with its tomb still to open: no mob is missing
        }
        List<double[]> doors = null;
        int taken = 0;
        for (var entry : seenMobs.entrySet()) {
            Seen s = entry.getValue();
            if (s.lost() || roomName.equals(s.room()) || doomed.containsKey(entry.getKey())
                    || skippedMobs.contains(entry.getKey()) || outlived.contains(entry.getKey())) {
                continue;
            }
            Entity e = client.level.getEntity(entry.getKey());
            int under = !alive(e) ? -1 : layout.roomAtWorld(e.getX(), e.getZ());
            String home = homeRooms.get(entry.getKey());
            int homeRoom = home == null ? -1 : AutoClearTargets.roomByName(layout, home);
            // Too far for its star tag it is not looked at again: neither taken twice, nor known to have outlived its room.
            if (under < 0 || under == room || homeable(layout, under) || homeRoom == room || homeable(layout, homeRoom)
                    || clearedMobRoom(layout, homeRoom)) {
                continue;
            }
            doors = doors == null ? openDoors(layout, room) : doors;
            double ours = Double.MAX_VALUE;
            for (double[] d : doors) {
                if ((int) d[2] == under) {
                    ours = Math.min(ours, Math.hypot(d[0] - e.getX(), d[1] - e.getZ()));
                }
            }
            // In a neighbor done on the map (a solved puzzle: walking Ice Fill's floor no longer matters) it counts
            // wherever it stands there (ap-blood-melon-1129: his Basement's Zombie Commander deep in a solved Ice Fill).
            boolean far = ours > STRAY_DOOR_RANGE && (ours == Double.MAX_VALUE || !AutoClearTargets.isClearedOnMap(layout, under));
            if (far || nearerClaim(layout, room, under, e, ours)) {
                continue;
            }
            homeRooms.put(entry.getKey(), roomName);
            // Its record too, in this tick: with no star tag in view it is never observed again, and the last-death check
            // and the known mobs go by the record's room.
            entry.setValue(new Seen(s.mob(), s.name(), s.pos(), s.dist(), false, roomName, s.vel(), s.health(), s.tick()));
            taken++;
            LOGGER.info(String.format(Locale.US, "[AutoClear] %s at %s stands in %s, %.1f blocks from %s's door - nothing"
                            + " else can own it there, so it counts as %s's mob (wandered out)", s.name(),
                    e.blockPosition().toShortString(), layout.name(under), ours, roomName, roomName));
        }
        return taken;
    }

    /** Whether another uncleared mob room's open door into {@code under} is nearer {@code mob} than {@code ours}. */
    private static boolean nearerClaim(DungeonLayout layout, int room, int under, Entity mob, double ours) {
        for (double[] d : openDoors(layout, under)) {
            int other = (int) d[2];
            if (other != room && homeable(layout, other) && Math.hypot(d[0] - mob.getX(), d[1] - mob.getZ()) <= ours) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a mob at {@code at}, in a neighbor of {@code room} that refuses every ability (a trap room, the Teleport
     * Maze), has no block outside it from which a Wither Impact reaches it. Walking in does not help: nothing casts there.
     */
    private static boolean outOfReach(Minecraft client, LocalPlayer player, DungeonLayout layout, int room, Vec3 at) {
        int under = layout.roomAtWorld(at.x, at.z);
        return weaponNow == AutoClearConfig.Weapon.HYPERION && under != room && AutoClearUtils.refusesAbilities(layout, under)
                && WeaponReach.standSpot(client.level, player,
                        new AABB(at.x - 0.3, at.y, at.z - 0.3, at.x + 0.3, at.y + 1.95, at.z + 0.3), weaponNow) == null;
    }

    /** Gives the room up at once when one of its living mobs is {@link #outOfReach}. */
    private static boolean giveUpStuck(Minecraft client, LocalPlayer player, DungeonLayout layout, int room) {
        for (var entry : seenMobs.entrySet()) {
            Seen s = entry.getValue();
            Entity e = client.level.getEntity(entry.getKey());
            if (!roomName.equals(s.room()) || doomed.containsKey(entry.getKey()) || !s.lost() && !alive(e)) {
                continue;
            }
            Vec3 at = alive(e) ? e.position() : s.pos();
            if (outOfReach(client, player, layout, room, at)) {
                stuckRooms.put(roomName, new Stuck(entry.getKey(), at));
                giveUpRoom(s.name() + " stands in " + layout.name(layout.roomAtWorld(at.x, at.z))
                        + ", where nothing can hit it from outside");
                return true;
            }
        }
        return false;
    }

    /** What {@code room} was given up on for, when that was a mob nothing could hit; else null. */
    public static Stuck stuckFor(String room) {
        return stuckRooms.get(room);
    }

    /** Whether that mob is still where nothing can hit it; one not loaded counts as not having moved. */
    public static boolean stillStuck(DungeonLayout layout, String room, Stuck stuck) {
        Minecraft client = Minecraft.getInstance();
        Entity e = client.level.getEntity(stuck.mob());
        return e == null || alive(e)
                && outOfReach(client, client.player, layout, AutoClearTargets.roomByName(layout, room), e.position());
    }

    /** A room given up for a stuck mob is a target again once that mob stands somewhere else it can be hit. */
    private static void retakeMovedOn(DungeonLayout layout) {
        stuckRooms.entrySet().removeIf(entry -> {
            if (stillStuck(layout, entry.getKey(), entry.getValue())) {
                return false;
            }
            skippedRooms.remove(entry.getKey());
            return true;
        });
    }

    /** {@link Known#lostId} of a spawn spot (not a mob). */
    private static final int SPAWN_SPOT = -2;

    // ---- a mob his casts did not touch ({@link GhostMobs#noHitFrom}): dead most likely, but a wall between would look the
    // same. With nothing else left in the room it gets one more cast from another side, and a room given up with one in it
    // gets one more look when no other room is left. ----

    /** {@link Known#lostId} of such a mob; its id is in {@link Known#taglessId}. */
    private static final int NO_REACTION = -4;
    /** Such mobs of this run by entity id, and whether the cast from another side was spent. */
    private static final java.util.Map<Integer, Boolean> noReaction = new java.util.HashMap<>();
    /** The rooms they are in, until the one more look. */
    private static final Set<String> lookAgain = new HashSet<>();

    private static List<Known> noReactionMobs(Minecraft client, DungeonLayout layout, int room) {
        List<Known> out = new java.util.ArrayList<>();
        for (var entry : noReaction.entrySet()) {
            Entity e = entry.getValue() ? null : client.level.getEntity(entry.getKey());
            if (e != null && GhostMobs.noHitFrom(e) != null && inRoom(layout, room, e)) {
                out.add(new Known(e.getName().getString(), e.position(), NO_REACTION, "did not react to the casts on it",
                        entry.getKey()));
            }
        }
        return out;
    }

    /** A block to try such a mob from again: three off it, across from the last blast, else to one side. Null when none reaches it. */
    private static BlockPos otherSide(Entity mob) {
        Vec3 from = GhostMobs.noHitFrom(mob);
        Vec3 away = from == null ? Vec3.ZERO : mob.position().subtract(from).multiply(1, 0, 1);
        away = away.lengthSqr() < 0.01 ? new Vec3(3, 0, 0) : away.normalize().scale(3);
        for (Vec3 side : List.of(away, new Vec3(-away.z, 0, away.x), new Vec3(away.z, 0, -away.x))) {
            BlockPos s = TeleportUtils.nearestEtherwarpable(BlockPos.containing(mob.position().add(side)).below());
            Vec3 feet = s == null ? null : new Vec3(s.getX() + 0.5, s.getY() + 1.0, s.getZ() + 0.5);
            if (feet != null && (from == null || feet.distanceTo(from) >= KNOWN_THERE)
                    && WeaponReach.hyperionHits(feet, mob.getBoundingBox())) {
                return s;
            }
        }
        return null;
    }

    /** On the way to {@code stand} for mob {@code id}: it, and any other such mob a cast from there reaches, is a target again. */
    private static void tryAgainFrom(Minecraft client, BlockPos stand, int id) {
        Vec3 feet = new Vec3(stand.getX() + 0.5, stand.getY() + 1.0, stand.getZ() + 0.5);
        noReaction.replaceAll((other, tried) -> {
            Entity e = tried ? null : client.level.getEntity(other);
            if (e == null || other != id && !WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                return tried;
            }
            GhostMobs.tryAgain(e);
            return true;
        });
    }

    /**
     * Takes the next roam spot: of the room's spots (one per quadrant of each of its tiles,
     * {@link TeleportUtils#etherwarpableInTile}), the one farthest from everywhere he has looked from, by an Interactive
     * Map trip. Mobs skipped in this room as out of reach are tried again from there. Bounded by
     * {@link #ROAM_MAX_SPOTS} and {@link #ROAM_TIME_LIMIT_MS}; each spot and why is logged.
     * @return true while roaming owns this tick (a trip started or waiting to), false once it is done (roamDone set)
     */
    private static boolean roam(Minecraft client, LocalPlayer player, DungeonLayout layout, int room, List<Known> known) {
        long now = System.currentTimeMillis();
        if (roamStartMs == 0L) {
            roamStartMs = now;
            roamLookedFrom.add(player.position());
        }
        if (now - roamStartMs <= ROAM_TIME_LIMIT_MS && !known.isEmpty()) {
            if (!AutoClearUtils.canPath(layout)) {
                action = "waiting for a way out before going to a mob of " + roomName;
                return true;
            }
            if (roamToKnown(client, player, layout, room, known)) {
                return true;
            }
            // None worth a trip after all: the room gets its ordinary look before the spots across it.
            if (noMobTicks <= (roamSpotsTried == 0 && roamKnownTried == 0 ? ROAM_AFTER_TICKS : ROAM_LOOK_TICKS)) {
                action = "looking for starred mobs";
                return true;
            }
        }
        if (roamSpotsTried >= ROAM_MAX_SPOTS + roamDoorSpots) {
            LOGGER.info("[AutoClear] roam: {} spot(s) in {} showed no starred mob - giving up on the room", roamSpotsTried,
                    roomName);
            roamDone = true;
            return false;
        }
        if (now - roamStartMs > ROAM_TIME_LIMIT_MS) {
            LOGGER.info("[AutoClear] roam: {} s in {} after {} spot(s) - the time limit, giving up on the room",
                    (now - roamStartMs) / 1000, roomName, roamSpotsTried);
            roamDone = true;
            return false;
        }
        if (!AutoClearUtils.canPath(layout)) {
            action = "waiting for a way out before roaming " + roomName;
            return true;
        }
        if (roamSpots == null) {
            roamSpots = roamCandidates(layout, room);
            LOGGER.info("[AutoClear] roam: {} candidate spot(s) in {}: {}", roamSpots.size(), roomName,
                    roamSpots.stream().map(BlockPos::toShortString).toList());
        }
        double[] sep = new double[1];
        BlockPos best = roamPick(roamSpots, roamLookedFrom, noExitStands, roamSpotsTried, sep);
        double bestD = sep[0];
        if (best == null) {
            LOGGER.info("[AutoClear] roam: no spot in {} at least {} blocks from where it has looked ({} spot(s) tried) -"
                    + " giving up on the room", roomName, bestD, roamSpotsTried);
            roamDone = true;
            return false;
        }
        final BlockPos spot = best;
        if (noExit(client, player, spot)) {
            roamSpots.remove(spot);   // no way back out of it: the next spot, next tick
            return true;
        }
        if (exitPending(spot)) {
            action = WAITING_EXIT;
            primedWaitTicks += primeTrip() ? 1 : 0;   // the roam trip goes once the check is in
            return true;
        }
        final double separation = bestD;
        action = "roaming " + roomName + " (" + (roamSpotsTried + 1) + "/" + ROAM_MAX_SPOTS + ")";
        startTrip(client, player, () -> {
            tripTo(spot);
            return true;
        });
        if (phase != Phase.TRAVEL) {
            return true;   // the body goes back first (Phase.RELEASE); this comes through again next tick
        }
        roamTrip = true;
        roamSpotsTried++;
        roamSpots.remove(spot);
        roamLookedFrom.add(new Vec3(spot.getX() + 0.5, spot.getY() + 1.0, spot.getZ() + 0.5));
        int freed = freeSkipped(client, layout, room);
        LOGGER.info(String.format(Locale.US, "[AutoClear] roam %d/%d in %s: to %s, %.1f blocks away and %.1f from the"
                        + " nearest spot looked from - why: no starred mob in sight for %d ticks, the room not cleared"
                        + " (%d killed here so far, %d skipped as out of reach - tried again from there)", roamSpotsTried,
                ROAM_MAX_SPOTS + roamDoorSpots, roomName, spot.toShortString(), player.position().distanceTo(new Vec3(spot.getX() + 0.5,
                        spot.getY() + 1.0, spot.getZ() + 0.5)), separation, noMobTicks, killsInRoom, freed));
        ModChat.log(CHAT, ModChat.text("Nothing in sight - looking from another spot "),
                ModChat.dim("(" + roamSpotsTried + "/" + (ROAM_MAX_SPOTS + roamDoorSpots) + ")"));
        return true;
    }

    /**
     * Of {@code spots} (less {@code skip}), the one farthest from everywhere in {@code lookedFrom}: at least
     * {@link #ROAM_MIN_SEPARATION} off, or {@link #ROAM_FALLBACK_SEPARATION} while fewer than {@link #ROAM_MAX_SPOTS} were
     * tried. Null when none is; {@code sep[0]} gets its separation (the floor asked for when null).
     */
    static BlockPos roamPick(java.util.Collection<BlockPos> spots, java.util.Collection<Vec3> lookedFrom,
                             java.util.Collection<BlockPos> skip, int tried, double[] sep) {
        BlockPos best = null;
        double bestD = tried < ROAM_MAX_SPOTS ? ROAM_FALLBACK_SEPARATION : ROAM_MIN_SEPARATION;
        for (BlockPos s : spots) {
            if (skip.contains(s)) {
                continue;
            }
            Vec3 feet = new Vec3(s.getX() + 0.5, s.getY() + 1.0, s.getZ() + 0.5);
            double nearest = Double.MAX_VALUE;
            for (Vec3 v : lookedFrom) {
                nearest = Math.min(nearest, feet.distanceTo(v));
            }
            if (nearest >= bestD) {
                bestD = nearest;
                best = s;
            }
        }
        sep[0] = bestD;
        return best;
    }

    /** Out of reach from where he stood is not out of reach from the next spot: the room's skipped mobs are tried again. */
    private static int freeSkipped(Minecraft client, DungeonLayout layout, int room) {
        int freed = 0;
        for (java.util.Iterator<Integer> it = skippedMobs.iterator(); it.hasNext(); ) {
            Entity e = client.level.getEntity(it.next());
            if (alive(e) && inRoom(layout, room, e)) {
                it.remove();
                freed++;
            }
        }
        return freed;
    }

    /**
     * Goes to the nearest known mob of the room (lost from view, or skipped): an Interactive Map trip onto a block that
     * reaches where it was last seen ({@link WeaponReach#standSpot}), else the nearest block to stand on there. One that
     * should be in sight from where he stands is forgotten (it moved or died). Each trip is logged with the mob and why.
     * @return true when a trip started (or the body is going back first); false when no known mob is worth a trip
     */
    private static boolean roamToKnown(Minecraft client, LocalPlayer player, DungeonLayout layout, int room,
                                       List<Known> known) {
        List<Known> byDistance = new java.util.ArrayList<>(known);
        Vec3 feet = player.position();
        // Mobs known to be there before spawn spots that only might hold one; nearest first in each.
        byDistance.sort(java.util.Comparator.<Known>comparingInt(k -> k.lostId() == SPAWN_SPOT ? 1 : 0)
                .thenComparingDouble(k -> k.pos().distanceToSqr(feet)));
        AutoClearConfig.Weapon weapon = weaponNow;
        for (Known k : byDistance) {
            Vec3 p = k.pos();
            AABB box = new AABB(p.x - 0.3, p.y, p.z - 0.3, p.x + 0.3, p.y + 1.95, p.z + 0.3);
            Entity unmoved = k.lostId() == NO_REACTION ? client.level.getEntity(k.taglessId()) : null;
            BlockPos stand = unmoved != null ? otherSide(unmoved) : WeaponReach.standSpot(client.level, player, box, weapon);
            if (stand == null && unmoved == null && outOfReach(client, player, layout, room, p)) {
                continue;   // kept, not forgotten: once the whole room has been in sight the room is given up on it
            }
            if (stand == null && unmoved == null) {
                stand = TeleportUtils.nearestEtherwarpable(BlockPos.containing(p));
            }
            double d = stand == null ? 0.0
                    : feet.distanceTo(new Vec3(stand.getX() + 0.5, stand.getY() + 1.0, stand.getZ() + 0.5));
            // (A mob of this room that stands in a neighbor is reached from a block over there.)
            boolean ours = roomName.equals(homeRooms.get(k.lostId() == TAGLESS ? k.taglessId() : k.lostId()));
            if (stand == null || d < KNOWN_THERE
                    || !ours && layout.roomAtWorld(stand.getX() + 0.5, stand.getZ() + 0.5) != room) {
                if (k.lostId() == SPAWN_SPOT) {
                    spotsSeen.add(p);   // in reach from here with nothing on it (or nowhere to reach it from): spent
                }
                if (k.lostId() == TAGLESS) {
                    taglessGone.add(k.taglessId());   // still alive and loaded: kept, only not gone for again
                }
                if (unmoved != null) {
                    noReaction.put(k.taglessId(), true);
                }
                if (k.lostId() >= 0) {
                    seenMobs.remove(k.lostId());
                    LOGGER.info("[AutoClear] {} last seen at {} is not there ({}) - forgotten", k.name(),
                            BlockPos.containing(p).toShortString(), stand == null ? "no block to stand on near it"
                                    : d < KNOWN_THERE ? "standing by it and it is not in sight" : "that block is another room's");
                }
                continue;
            }
            final BlockPos spot = stand;
            boolean noLand = noLandHere(spot) || noExit(client, player, spot);
            if (!noLand && exitPending(spot)) {
                action = WAITING_EXIT;
                primedWaitTicks += primeTrip() ? 1 : 0;
                return true;
            }
            if (noLand && landingFirst(player)) {
                return true;
            }
            action = "roaming " + roomName + " to " + k.name() + " (" + k.why() + ")";
            if (!walkInsteadOfTrip(client, player, spot, null, k.name() + " (" + k.why() + ")", false, noLand)) {
                if (noLand) {
                    continue;   // no trip lands there (see noLandStands) and no walk does: the next mob, or the spots
                }
                startTrip(client, player, () -> {
                    tripTo(spot);
                    return true;
                });
            }
            if (phase != Phase.TRAVEL && phase != Phase.WALK) {
                return true;   // the body goes back first (Phase.RELEASE); this comes through again next tick
            }
            roamTrip = true;
            roamKnownTried++;
            if (k.lostId() >= 0) {
                seenMobs.remove(k.lostId());   // once: in view again it is seen afresh, not there it is not gone for again
            } else if (k.lostId() == SPAWN_SPOT) {
                spotsSeen.add(p);   // reached once is looked at once
            } else if (k.lostId() == TAGLESS) {
                taglessGone.add(k.taglessId());
            } else if (unmoved != null) {
                tryAgainFrom(client, spot, k.taglessId());
            }
            roamLookedFrom.add(new Vec3(spot.getX() + 0.5, spot.getY() + 1.0, spot.getZ() + 0.5));
            int freed = freeSkipped(client, layout, room);
            LOGGER.info(String.format(Locale.US, "[AutoClear] roam to a known mob %d/%d in %s: %s %s, last at %s - standing"
                            + " on %s, %.1f blocks away, after %d tick(s) with nothing in sight (%d known, %d skipped tried"
                            + " again)", roamKnownTried, ROAM_KNOWN_MAX, roomName, k.name(), k.why(),
                    BlockPos.containing(p).toShortString(), spot.toShortString(), d, noMobTicks, known.size(), freed));
            ModChat.log(CHAT, ModChat.text("Going to "), ModChat.value(k.name()),
                    ModChat.dim(" (" + k.why() + ")"));
            return true;
        }
        return false;
    }

    /** One standable block per quadrant of each of the room's tiles, distinct. */
    private static List<BlockPos> roamCandidates(DungeonLayout layout, int room) {
        List<BlockPos> out = new java.util.ArrayList<>();
        int[] tiles = layout.tiles(room);
        if (tiles == null) {
            return out;
        }
        int[][] quadrants = {{ROAM_QUADRANT, ROAM_QUADRANT}, {ROAM_QUADRANT, -ROAM_QUADRANT},
                {-ROAM_QUADRANT, ROAM_QUADRANT}, {-ROAM_QUADRANT, -ROAM_QUADRANT}};
        for (int t : tiles) {
            BlockPos c = DungeonLayout.cellCenter(t);
            for (int[] q : quadrants) {
                BlockPos s = TeleportUtils.etherwarpableInTile(c, new Vec3(c.getX() + 0.5 + q[0], c.getY(),
                        c.getZ() + 0.5 + q[1]));
                if (s != null && !out.contains(s) && layout.roomAtWorld(s.getX() + 0.5, s.getZ() + 0.5) == room) {
                    out.add(s);
                }
            }
        }
        // And one inside each open door (wandered-mob-1126): a mob that walked out through it is loaded from there.
        int quadrantSpots = out.size();
        for (double[] d : openDoors(layout, room)) {
            BlockPos c = null;
            double cd = Double.MAX_VALUE;
            for (int tile : tiles) {   // the door's own tile: the one whose center is nearest it
                BlockPos tc = DungeonLayout.cellCenter(tile);
                double td = Math.hypot(tc.getX() - d[0], tc.getZ() - d[1]);
                if (td < cd) {
                    cd = td;
                    c = tc;
                }
            }
            double k = ROAM_DOOR_INSET / Math.max(1.0, cd);
            BlockPos s = TeleportUtils.etherwarpableInTile(c, new Vec3(d[0] + (c.getX() - d[0]) * k, c.getY(),
                    d[1] + (c.getZ() - d[1]) * k));
            if (s != null && !out.contains(s) && layout.roomAtWorld(s.getX() + 0.5, s.getZ() + 0.5) == room) {
                out.add(s);
            }
        }
        roamDoorSpots = out.size() - quadrantSpots;
        return out;
    }

    private static void roomDoneWithoutMap() {
        roomsCleared++;
        pathFailures = 0;
        RoomClock.end("done without a map");
        LOGGER.info("[AutoClear] room done without a map: {} ({} starred kill(s), none left in sight)", roomName,
                killsInRoom);
        if (singleRoom != null) {
            finish(roomName + " cleared (no starred mob left in sight)");
            return;
        }
        skippedRooms.add(roomName);   // the map will never say so; do not come back to it
        roomName = null;
        targetId = -1;
    }

    /** The wither door whose trip failed MAX_PATH_FAILURES times with no room to skip, and the room he stood in then. */
    private static int blockedDoor = -1;
    private static int blockedRoom = -1;

    /**
     * A failed trip's give-up: a room is skipped, but a door trip (Door Only) has none, so giveUpRoom did nothing and the
     * trip was asked again every tick ("failed (90 of 4)", 2026-11-26). The door is left until he stands in another room
     * or its lock changes; nothing else of Auto Clear stops.
     */
    private static void giveUpTrip(String why) {
        if (roomName != null || doorTarget < 0) {
            giveUpRoom(why);
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        blockedDoor = doorTarget;
        blockedRoom = layout.currentRoom();
        pathFailures = 0;
        coldFails = 0;
        say(ModChat.bad("No way to the wither door"), ModChat.dim(" - " + why + ", leaving it until something changes"));
        LOGGER.info("[AutoClear] gave up on wither door {}: {} - waiting for a new room or lock", doorTarget, why);
        lastReason = "wither door " + doorTarget + ": " + why;
        lastReasonMs = System.currentTimeMillis();
    }

    private static void giveUpRoom(String why) {
        // Shut in where he stands, the room is not to blame: the Autopilot gets him out and asks for it again.
        if (singleRoom == null || ClearExecutor.shutIn() == null) {
            say(ModChat.bad("Giving up on "), ModChat.value(String.valueOf(roomName)), ModChat.dim(" - " + why));
        }
        LOGGER.info("[AutoClear] gave up on {}: {}", roomName, why);
        RoomClock.end("gave up: " + why);
        lastReason = roomName + ": " + why;
        lastReasonMs = System.currentTimeMillis();
        if (singleRoom != null) {
            stop(why);
            return;
        }
        if (roomName != null) {
            skippedRooms.add(roomName);
            gaveUpOn.computeIfAbsent(roomName, n -> new long[2])[0] = ClearExecutor.clientTick();
        }
        roomName = null;
        targetId = -1;
        releaseUse(Minecraft.getInstance());
    }

    /** Superbooms on the altar that changed nothing before the room is given up; one the server refused is not counted. */
    static final int MIDAS_MAX_BOOMS = 3;
    /** The room the altar state below belongs to (its name), or null. */
    private static String midasFor = null;
    private static List<BlockPos> midasLid = null;
    private static boolean midasSaidNone = false;
    private static boolean midasOpened = false;
    /** {@link #deathsInRoom} when the altar opened: the next one is his. */
    private static int midasDeathsBefore = 0;
    private static int midasBooms = 0;
    /** Etherwarp trips and ticks spent on the tomb or altar in hand: both capped, so no step can repeat with no progress. */
    private static int tombTicks = 0;
    /** {@link ClearExecutor#failSeq} at the last tomb trip, and the locked doors while the tomb is left as shut off (null: not). */
    private static int tombFailSeq;
    private static java.util.BitSet tombShut;
    /** The cracked-brick wall that shuts the tomb's chamber (Flags): boomed before any warp to the tomb. Null: none, or it is open. */
    private static com.killer560.hub.livemap.autoclear.CrackedWall tombWall;
    private static boolean tombWallAsked;
    /** The blocks those trips went to: one that failed, or gave no face to tap, is not gone to again. */
    private static final Set<BlockPos> tombTrips = new HashSet<>();
    private static final int TOMB_MAX_TRIPS = 3, TOMB_MAX_TICKS = 600, TOMB_WARM_WAIT = 30;
    /** Ticks since the last Superboom on the altar while its answer is awaited, else -1. */
    private static int midasWait = -1;
    private static long midasLag = 0L;

    /**
     * King Midas (killer560, 2026-10-19/20): its mob only spawns once the gold altar in the middle of the room is
     * superboomed ({@link MidasAltar}), so with no starred mob in sight and the altar still standing, the altar comes
     * first: a Superboom tap on its lid ({@link com.killer560.hub.util.BoomTap#send}, the boom node's
     * own packets) from where he stands, or an etherwarp to a block that reaches it first. Then it waits on the lid
     * breaking - the server's answer, no fixed delay - and from there the room is an ordinary mob room: the spawned mob is
     * found and killed by the normal clear, and the room is cleared when it dies.
     *
     * @return true while the altar step owns this tick; false once there is no standing altar (opened, or none found)
     */
    private static boolean midasAltar(Minecraft client, LocalPlayer player, DungeonLayout layout, int room) {
        if (!MidasAltar.ROOM.equals(roomName)) {
            return false;
        }
        if (!roomName.equals(midasFor)) {
            midasFor = roomName;
            midasLid = null;
            tombWall = null;
            midasSaidNone = false;
            midasOpened = false;
            midasBooms = 0;
            tombTrips.clear();
            tombTicks = 0;
            midasWait = -1;
        }
        if (midasOpened) {
            return false;
        }
        if (midasLid == null) {
            for (int tile : layout.tiles(room)) {
                List<BlockPos> lid = MidasAltar.find(client.level, DungeonModel.roomWorldBounds(tile));
                if (lid != null && (midasLid == null || lid.size() > midasLid.size())) {
                    midasLid = lid;
                }
            }
            if (midasLid == null) {
                if (!midasSaidNone) {
                    midasSaidNone = true;
                    LOGGER.info("[AutoClear] King Midas: no altar standing (already opened?) - clearing it as a mob room");
                }
                return false;
            }
            BlockPos a = midasLid.get(0);
            LOGGER.info("[AutoClear] King Midas: altar lid of {} smooth stone slabs at y {} (around {}) - booming it first",
                    midasLid.size(), a.getY(), a.toShortString());
        }
        if (midasCheckOpened(client)) {
            return false;
        }
        return tombBoom(client, player, "the King Midas altar", "the altar", "King Midas", AutoClearFeature::giveUpRoom);
    }

    /** The room's one mob came out of its altar and died: nothing is left to wait for. */
    private static boolean midasDead() {
        return midasOpened && roomName.equals(midasFor) && deathsInRoom > midasDeathsBefore;
    }

    /**
     * Whether the altar this room's step found has opened: the structure breaking is the signal, and from then on the
     * room is an ordinary mob room. Said once. Also asked while the spawned mob is already in sight (it can be the very
     * next tick), so the log says the altar opened before it says the mob died.
     */
    private static boolean midasCheckOpened(Minecraft client) {
        if (midasOpened || midasLid == null || !String.valueOf(roomName).equals(midasFor)) {
            return midasOpened;
        }
        int standing = MidasAltar.standing(client.level, midasLid);
        if (standing == midasLid.size()) {
            return false;
        }
        midasOpened = true;
        midasDeathsBefore = deathsInRoom;
        LOGGER.info("[AutoClear] King Midas: altar opened ({} of {} lid slabs gone{}) - clearing the mob",
                midasLid.size() - standing, midasLid.size(), midasBooms > 0 ? ", " + midasWait
                        + " tick(s) after Superboom " + midasBooms : ", not by Auto Clear");
        midasWait = -1;
        ModChat.log(CHAT, ModChat.text("King Midas altar opened"), ModChat.dim(" - clearing the mob"));
        return true;
    }

    /**
     * A tap on the altar's lid from {@code eye}: a face of a lid slab that is exposed, faces the eye and is the first thing
     * the eye's ray meets, within {@code reach} of the slab's box (as the server measures). The nearest such slab, or null.
     */
    private static net.minecraft.world.phys.BlockHitResult altarHit(Minecraft client, LocalPlayer player, Vec3 eye,
                                                                    double reach) {
        net.minecraft.world.phys.BlockHitResult best = null;
        double bestSq = reach * reach;
        for (BlockPos p : tombWall != null ? tombWall.blocks() : midasLid) {
            double sq = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, p);
            if (sq > bestSq) {
                continue;
            }
            net.minecraft.world.phys.BlockHitResult face = com.killer560.hub.util.BlockHits.exposedSurface(client.level, p, eye);
            if (face == null || face.getLocation().distanceTo(eye) > reach) {
                continue;
            }
            Vec3 dir = face.getLocation().subtract(eye);
            HitResult seen = client.level.clip(new ClipContext(eye, eye.add(dir.normalize().scale(dir.length() + 0.05)),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (!(seen instanceof net.minecraft.world.phys.BlockHitResult b) || !b.getBlockPos().equals(p)) {
                continue;   // something else is in the way
            }
            best = face;
            bestSq = sq;
        }
        return best;
    }

    /**
     * The nearest block to etherwarp onto from which {@link #altarHit} finds a lid face within {@code reach} - never on
     * the altar itself (booming the lid he stands on would drop him into the tomb).
     */
    private static BlockPos altarStandSpot(Minecraft client, LocalPlayer player, double reach) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int y = midasLid.get(0).getY();
        for (BlockPos p : midasLid) {
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        boolean digs = ClearExecutor.canDigOut(player);
        for (int x = minX - 5; x <= maxX + 5; x++) {
            for (int z = minZ - 5; z <= maxZ + 5; z++) {
                if (x >= minX - 1 && x <= maxX + 1 && z >= minZ - 1 && z <= maxZ + 1) {
                    continue;   // on or against the tomb
                }
                for (int dy = -4; dy <= 1; dy++) {
                    BlockPos pos = new BlockPos(x, y + dy, z);
                    if (!TeleportUtils.landable(pos) || pos.equals(TeleportUtils.standBlock(player.position()))
                            || tombTrips.contains(pos) || !digs && noExitStands.contains(pos) || com.killer560.hub.crushers.CrusherField.inSweepOn(pos)) {
                        continue;   // never the block he stands on: his real eye found no face from here
                    }
                    Vec3 eye = new Vec3(x + 0.5, pos.getY() + 1.0 + com.killer560.hub.autopuzzles.AutoPuzzleUtil.EYE_STANDING,
                            z + 0.5);
                    // from the sneaking eye too: the trip ends with the sneak still down, and a stand only the standing eye sees
                    // from is where he would stand with no face (the trip then repeated, "Already there")
                    if (altarHit(client, player, eye, reach) == null
                            || altarHit(client, player, eye.add(0, com.killer560.hub.autopuzzles.AutoPuzzleUtil.EYE_SNEAKING
                                    - com.killer560.hub.autopuzzles.AutoPuzzleUtil.EYE_STANDING, 0), reach) == null) {
                        continue;
                    }
                    double d = player.distanceToSqr(x + 0.5, pos.getY() + 1.0, z + 0.5)
                            + (noExitStands.contains(pos) ? SHUT_STAND_COST : 0);
                    if (d < bestD) {
                        bestD = d;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }

    /** Puts a stand he would have to dig his way out of behind every other one. */
    private static final double SHUT_STAND_COST = 1.0e6;
    private static final int TOMB_EXIT_PICKS = 4;

    /** {@link #altarStandSpot} with its way out known: one without is taken only when nothing else will do and he can dig. */
    private static BlockPos tombStandSpot(Minecraft client, LocalPlayer player, double reach) {
        BlockPos spot = altarStandSpot(client, player, reach);
        for (int i = 0; i < TOMB_EXIT_PICKS && spot != null && !noExitStands.contains(spot)
                && (noExit(client, player, spot) || exitPending(spot) && noExitStands.contains(spot)); i++) {
            spot = altarStandSpot(client, player, reach);
        }
        return spot;
    }

    /** The block beside {@link #tombWall} a Superboom reaches it from. */
    private static BlockPos wallStandSpot(Minecraft client, LocalPlayer player, double reach) {
        var stand = tombWall.stand(client.level, player, reach, feet -> tombTrips.contains(feet.below()));
        return stand == null ? null : stand.feet().below();
    }

    /** Looks once, before the first trip, for a cracked-brick wall round the tomb, and again once a block of that wall is gone. */
    private static void readTombWall(Minecraft client, LocalPlayer player) {
        boolean broke = tombWall != null && tombWall.blocks().stream().anyMatch(b -> client.level.getBlockState(b).isAir());
        if (tombWallAsked && !broke) {
            return;
        }
        double reach = player.blockInteractionRange();
        tombWall = null;
        if (!tombWallAsked && altarHit(client, player, player.getEyePosition(), reach) != null) {
            return;   // the tomb shows from here
        }
        if (!tombWallAsked && !player.onGround()) {
            return;   // asked where he stands
        }
        tombWallAsked = true;
        tombTrips.clear();
        BlockPos stand = altarStandSpot(client, player, reach - 0.5);
        tombWall = stand == null ? null
                : com.killer560.hub.livemap.autoclear.CrackedWall.around(client.level, stand.above(), player.blockPosition());
        if (broke) {
            LOGGER.info("[AutoClear] Prince: the cracked wall round the tomb broke {} tick(s) after Superboom {}{}", midasWait,
                    midasBooms, tombWall == null ? "" : " - still shut");
            midasWait = -1;
            midasBooms = 0;
            tombTicks = 0;
        } else if (tombWall != null) {
            LOGGER.info("[AutoClear] Prince: the tomb is shut in by a cracked wall of {} block(s) - booming it first",
                    tombWall.blocks().size());
        }
    }

    /**
     * The Superboom sequence both tomb steps share (King Midas's altar, a prince's tomb): a tap on the blocks in
     * {@link #midasLid} from where he stands or from a block one etherwarp away, then a wait on the structure breaking
     * (the server's answer, {@link #midasWait}). {@code fail} gets the reason when it cannot go on.
     *
     * @return true while the step owns this tick
     */
    private static long superboomSwapTick = -1;
    private static int superboomSwapToTap = -1;

    /** For the testkit: ticks from the last Superboom swap to its tap (-1 none yet). */
    public static int superboomSwapToTap() {
        return superboomSwapToTap;
    }

    private static boolean tombBoom(Minecraft client, LocalPlayer player, String what, String on, String tag,
                                    Consumer<String> fail) {
        if (++tombTicks > TOMB_MAX_TICKS) {
            fail.accept(what + " took over " + TOMB_MAX_TICKS + " ticks");
            return true;
        }
        if (midasWait >= 0) {
            if (midasWait++ == 0) {
                midasLag = com.killer560.hub.util.ServerLag.mark();
            }
            boolean tooClose = com.killer560.hub.util.BoomTap.refused();
            if (!com.killer560.hub.util.BoomTap.taken() && !tooClose
                    && midasWait <= com.killer560.hub.autoroutes.RouteExecutor.boomSettleTicks()
                    + com.killer560.hub.util.ServerLag.ticksSince(midasLag)) {
                action = "waiting for " + what + " to break";
                return true;
            }
            LOGGER.info("[AutoClear] {}: Superboom {} {} {} tick(s)", tag, midasBooms, tooClose
                    ? "was refused as too close behind the last one, after" : "changed nothing within", midasWait);
            midasWait = -1;
            if (tooClose) {
                midasBooms--;
            } else if (midasBooms >= MIDAS_MAX_BOOMS) {
                fail.accept(what + " did not break after " + midasBooms + " Superbooms");
                return true;
            }
        }
        int slot = com.killer560.hub.autoroutes.ItemIdentity.superboomSlot(player);
        if (slot < 0) {
            com.killer560.hub.autoroutes.KitInBag.note(player, "SUPERBOOM_TNT");
            fail.accept("no Superboom in the hotbar to open " + what);
            return true;
        }
        double reach = player.blockInteractionRange();
        net.minecraft.world.phys.BlockHitResult hit = altarHit(client, player, player.getEyePosition(), reach);
        if (hit == null) {
            if (landingFirst(player)) {
                return true;
            }
            BlockPos spot = tombWall != null ? wallStandSpot(client, player, reach - 0.5)
                    : tombStandSpot(client, player, reach - 0.5);
            if (spot != null && exitPending(spot) && !noExitStands.contains(spot)) {
                action = WAITING_EXIT;
                return true;
            }
            if (spot == null) {
                fail.accept("no block to Superboom " + what + " from");
                return true;
            }
            if (tombTrips.size() == TOMB_MAX_TRIPS) {
                fail.accept("no etherwarp spot reached " + what + " in " + TOMB_MAX_TRIPS + " trips");
                return true;
            }
            tombTrips.add(spot);
            tombFailSeq = ClearExecutor.failSeq();
            action = "etherwarp to " + what;
            startTrip(client, player, () -> {
                // Exact: a "near" landing leaves him on a wall top, "already there" from then on (Flags' brazier tombs).
                // The next stand is no better on a graph still warming, so a tomb trip waits for it: as long as two more took.
                ClearExecutor.etherPathExactWarm(spot, on.equals("the altar") ? 0 : TOMB_WARM_WAIT);
                return true;
            });
            if (phase == Phase.TRAVEL) {
                LOGGER.info("[AutoClear] {}: etherwarp to {} to reach {}", tag, spot.toShortString(), on);
            }
            return true;
        }
        // The Superboom's slot and the body's turn on the same tick (as openDoor's key), the tap on the next.
        boolean swapped = player.getInventory().getSelectedSlot() != slot;
        if (swapped) {
            select(client, player, slot);
            superboomSwapTick = ClearExecutor.clientTick();
        }
        Vec3 eye = player.getEyePosition();
        TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, hit.getLocation());
        float yaw = player.getYRot() + Mth.wrapDegrees(r.yaw() - player.getYRot());
        float pitch = Mth.clamp(r.pitch(), -90f, 90f);
        bodyWanted = true;
        if (swapped || !BODY.isHeld() || Math.abs(yaw - player.getYRot()) > 0.5f
                || Math.abs(pitch - player.getXRot()) > 0.5f) {
            // Turn first: the tap goes out a tick later, from a body a movement packet has already reported.
            BODY.turn(player, yaw, pitch);
            action = swapped ? "Superboom in hand, turning to " + what : "turning to " + what;
            return true;
        }
        if (com.killer560.hub.util.ActionGate.hisUseGoesThisTick(client)) {
            action = "his click goes this tick";
            return true;
        }
        if (com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyAttack)) {
            // His attack goes in this tick's handleKeybinds: a dig in the same tick is GrimAC MultiActionsF.
            action = "letting his attack go first";
            return true;
        }
        if (com.killer560.hub.util.BoomTap.cooldownLeft() > 0) {
            action = "too close behind the last Superboom";
            return true;
        }
        com.killer560.hub.util.BoomTap.atMove(client, player, hit.getBlockPos(), hit.getDirection());
        if (superboomSwapTick >= 0) {
            superboomSwapToTap = (int) (ClearExecutor.clientTick() - superboomSwapTick);
            superboomSwapTick = -1;
        }
        midasBooms++;
        midasWait = 0;
        action = "Superboom on " + what;
        ModChat.log(CHAT, ModChat.text("Superboom on " + what));
        LOGGER.info(String.format(Locale.US, "[AutoClear] %s: Superboom %d on %s at %s face %s from %s (%.2f"
                        + " blocks)", tag, midasBooms, on, hit.getBlockPos().toShortString(), hit.getDirection(), fmt(eye),
                Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(eye, hit.getBlockPos()))));
        return true;
    }

    // ---- Prince step (prince-step-1202). killer560 2026-12-02: princes were missed in his floors (11 found, 3 fell) and no
    // Auto Clear step went for one. Once a room's own mobs are dead, a standing prince tomb in or within PRINCE_BESIDE blocks
    // of the room ({@link com.killer560.hub.secretwaypoints.CryptScanner}, read once per room visit) is Superbooms open with
    // the Midas step's sequence ({@link #tombBoom}) and the prince it gives is killed as a mob of the room. Only while the
    // score can still take the point (the prince is not killed yet, at any score), never in Blood Rush Split.

    /** How far outside the room's tiles a tomb still counts as beside it. */
    static final int PRINCE_BESIDE = 8;
    /** Ticks (plus server lag) the tomb's mob gets to appear: Hypixel sends it 0 to 3 ticks after the blast. */
    static final int PRINCE_SPAWN_TICKS = 6;
    /** How much older than the opening the tomb's mob may read: the blast is seen a tick or two after it. */
    private static final int TOMB_MOB_AGE = 3;
    private static String princeFor = null;
    private static boolean princeDone = true;
    private static boolean princeHunt = false;
    private static boolean princeSeen = false;
    private static long princeOpenedAt = 0L;
    private static long princeLag = 0L;
    private static BlockPos princeAnchor = null;
    /** Where the opened tomb's mob comes out, and the ids of those that did: one blast can open two crypts. */
    private static AABB tombBox = null;
    private static final Set<Integer> tombMobIds = new HashSet<>();
    /** Tombs a step is finished with, opened or not: no visit tries one again, also from the next room beside it. For the run. */
    private static final Set<Long> princeTried = new HashSet<>();
    /** Dungeons Autopilot Solo (cryptlast-1203): the prince's tomb waits until nothing else can add score. */
    private static boolean princeLast = false;
    /** The wanted tombs (anchor, type) standing in or beside the room the step looked at, and those of each room left for the last phase. */
    private static java.util.Map<Long, com.killer560.hub.secretwaypoints.CryptScanner.Type> tombsHere = java.util.Map.of();
    private static final java.util.Map<String, java.util.Map<Long, com.killer560.hub.secretwaypoints.CryptScanner.Type>> princeLater =
            new java.util.HashMap<>();
    /** The room the last phase is on its way to for its prince: it is walked into, not handed over from next door. */
    private static String princeGoing = null;

    public static boolean princeGoing(String room) {
        return room.equals(princeGoing);
    }

    /** A new Autopilot run: nothing is left for last yet. */
    public static void princeReset() {
        princeLast = false;
        princeLater.clear();
        princeTried.clear();
        princeShutNoted.clear();
        princeShutAt.clear();
        princeGoing = null;
    }

    /** Rooms left with their tomb behind a locked door, noted for the last phase once: a second visit must not loop. */
    private static final Set<String> princeShutNoted = new HashSet<>();
    /** Blocks no warp leaves that a tomb trip failed from: that says nothing about the tomb, once a block. */
    private static final Set<BlockPos> princeShutAt = new HashSet<>();

    /** Autopilot Solo sets it while it still has any other score to take, and clears it for the last step. */
    public static void princeLast(boolean on) {
        princeLast = on;
    }

    /** Whether a tomb left for last in {@code room} still adds score and is untried (a room next door may have taken it), and he has a Superboom for it. */
    public static boolean princeLaterHas(String room) {
        boolean wanted = princeLater.getOrDefault(room, java.util.Map.of()).entrySet().stream()
                .anyMatch(t -> tombWanted(t.getValue()) && !princeTried.contains(t.getKey())
                        && !com.killer560.hub.livemap.autoclear.SealedPocket.holds(t.getKey()));
        if (!wanted || com.killer560.hub.autoroutes.ItemIdentity.superboomSlot(Minecraft.getInstance().player) >= 0) {
            return wanted;
        }
        com.killer560.hub.autoroutes.KitInBag.note(Minecraft.getInstance().player, "SUPERBOOM_TNT");
        return false;
    }

    /** Whether the step is finished with the tomb at {@code anchor}, opened or not. */
    public static boolean tombTried(BlockPos anchor) {
        return princeTried.contains(anchor.asLong());
    }

    /** Whether this room's tomb has been opened and its mob is not dead yet. */
    private static boolean tombOpen() {
        return princeHunt && roomName != null && roomName.equals(princeFor);
    }

    /** The step is finished with its tomb; a second one of the room stays noted for the last phase. */
    private static void tombDone() {
        princeHunt = false;
        princeDone = true;
        princeTried.add(princeAnchor.asLong());
        princeLater.put(roomName, tombsHere);
    }

    /**
     * No chain of warps reaches the tomb from here: the next stand would cost the same long search, so the tomb is left
     * and the room goes on. The last phase may look once more from where it comes in; a second time it is given up.
     */
    private static void tombNoWay() {
        BlockPos at = Minecraft.getInstance().player.blockPosition();
        if (ClearExecutor.shutIn() != null && princeShutAt.size() < EXIT_CHECK_MAX && princeShutAt.add(at)) {
            LOGGER.info("[AutoClear] Prince: no warp leaves {} - the tomb is looked at again from elsewhere", at.toShortString());
            princeDone = true;
            princeLater.put(roomName, tombsHere);
            return;
        }
        LOGGER.info("[AutoClear] Prince: no chain of warps reaches its tomb from here - leaving it, on with {}", roomName);
        princeDone = true;
        if (!princeShutNoted.add(roomName)) {
            princeTried.add(princeAnchor.asLong());
        }
        princeLater.put(roomName, tombsHere);
    }

    /** Its stand lies in a closed part of the room: left until a block beside that part changes, never searched for again before. */
    private static void tombSealed() {
        com.killer560.hub.livemap.autoclear.SealedPocket.keep(princeAnchor, ClearExecutor.failSealed());
        LOGGER.info("[AutoClear] Prince: its tomb is shut in and no warp leads there until a wall opens - leaving it, on with {}", roomName);
        princeDone = true;
        princeLater.put(roomName, tombsHere);
    }

    /** The last phase goes to {@code room} for its prince: the next visit looks at the tomb again and opens it. */
    public static void princeNow(String room) {
        princeLater.remove(room);
        princeLast = false;
        princeGoing = room;
        if (room.equals(princeFor)) {
            princeFor = null;
        }
    }

    /** The kind of tomb the step is on: a prince's, or one of the five crypts (crypt-step-1204). */
    private static com.killer560.hub.secretwaypoints.CryptScanner.Type tombType =
            com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE;
    /** The tab's "Crypts: N" when the crypt's tomb was opened. */
    private static int cryptsAtOpen = -1;

    /** Whether the tab's crypt count (read fresh) is known and short of the five the score counts. */
    private static boolean cryptsShort() {
        int n = com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabCrypts(Minecraft.getInstance());
        return n >= 0 && n + com.killer560.hub.autosecret.AutoCrypt.cryptsAheadBeside(n)
                < com.killer560.hub.autosecret.AutopilotScore.CRYPT_CAP;
    }

    /** Whether a tomb of this type still adds score: the prince's point, or one of the five crypts. */
    private static boolean tombWanted(com.killer560.hub.secretwaypoints.CryptScanner.Type t) {
        return t == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE
                ? !com.killer560.hub.scorecalc.ScoreCalculatorFeature.isPrinceKilled() : cryptsShort();
    }

    /**
     * Whether the score can still take the prince's or a crypt's point (at any score) and Blood Rush Split
     * is not what is running (a room handed over by an Auto Crypt run is not that mode's, whatever is saved).
     */
    private static boolean princeNeeded() {
        boolean autoCrypt = com.killer560.hub.autosecret.AutoSecretConfig.getInstance().isAutoCrypt();
        if (AutoClearConfig.getInstance().getMode() == AutoClearConfig.Mode.BLOOD_RUSH_SPLIT
                && (singleRoom == null || !autoCrypt) || doorOnly
                || !tombWanted(com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE)
                && !tombWanted(com.killer560.hub.secretwaypoints.CryptScanner.Type.CRYPT)) {
            return false;
        }
        return true;
    }

    /** What the tomb {@code f} is left for in this visit, or null to open it now. Dungeons Autopilot plans the Prince itself with Auto Crypt on. */
    private static String tombWaits(com.killer560.hub.secretwaypoints.CryptScanner.Found f) {
        return f.type() == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE
                && com.killer560.hub.autosecret.AutoSecretConfig.getInstance().isAutoCrypt()
                && com.killer560.hub.autosecret.AutoSecretFeature.isAutopilot()
                ? com.killer560.hub.autosecret.AutoCrypt.princeWaits(f, roomName)
                : princeLast ? "left for last, after every secret route and room" : null;
    }

    private static String tombWord(com.killer560.hub.secretwaypoints.CryptScanner.Type t) {
        return t == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE ? "tomb" : "crypt";
    }

    /** The starred mobs, plus the prince while its tomb has been opened by this step (it carries no star). */
    private static List<Entity> starredAndPrince(Minecraft client, java.util.Map<Integer, String> tags) {
        List<Entity> out = MobEspFeature.starredMobs(client, tags);
        if (tombOpen() && client.player != null) {
            for (Entity p : tombMobs(client, client.player)) {
                if (!out.contains(p)) {
                    out.add(p);
                    homeRooms.putIfAbsent(p.getId(), roomName);
                    princeSeen = true;
                }
            }
        }
        return out;
    }

    /** The living mobs of the opened tomb: those a prince's or crypt undead's tag names, and those that came out of it. */
    private static List<LivingEntity> tombMobs(Minecraft client, LocalPlayer player) {
        List<LivingEntity> out = tombType == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE
                ? com.killer560.hub.autoroutes.CryptMobs.princeNear(client, player, 64)
                : com.killer560.hub.autoroutes.CryptMobs.cryptNear(client, player, 64);
        for (LivingEntity came : com.killer560.hub.autoroutes.CryptMobs.outOfTomb(client, tombBox,
                ClearExecutor.clientTick() - princeOpenedAt + TOMB_MOB_AGE)) {
            tombMobIds.add(came.getId());
        }
        for (int id : tombMobIds) {
            LivingEntity own = com.killer560.hub.autoroutes.CryptMobs.living(client, id);
            if (own != null && !out.contains(own)) {
                out.add(own);
            }
        }
        return out;
    }

    /** This room's tomb is read and still being worked on, from wherever he stands for it. */
    private static boolean princeBusy() {
        return !princeDone && roomName != null && roomName.equals(princeFor);
    }

    /** Reads this room visit's prince once, when he stands in the room. True while the step has work it can do (the room is
     *  not left): a tomb behind a locked door is none. */
    private static boolean princeHolds(Minecraft client, DungeonLayout layout, int room) {
        if (roomName == null || client.level == null || client.player == null
                || layout.currentRoom() != room && !princeBusy()) {
            return false;
        }
        if (!roomName.equals(princeFor)) {
            princeInit(client, layout, room);
        }
        return !princeDone && (tombShut == null || !tombShut.equals(lockedDoors(layout)));
    }

    private static void princeInit(Minecraft client, DungeonLayout layout, int room) {
        princeFor = roomName;
        if (roomName.equals(princeGoing)) {
            princeGoing = null;
        }
        princeDone = true;
        princeHunt = false;
        princeSeen = false;
        midasBooms = 0;
        tombTrips.clear();
        tombShut = null;
        tombWall = null;
        tombWallAsked = false;
        tombTicks = 0;
        midasWait = -1;
        if (!princeNeeded()) {
            return;
        }
        com.killer560.hub.secretwaypoints.CryptScanner.Found best = null;
        double bestSq = Double.MAX_VALUE;
        String waits = null;
        tombsHere = new java.util.HashMap<>();
        for (int tile : layout.tiles(room)) {
            int[] b = DungeonModel.roomWorldBounds(tile);
            if (b == null) {
                continue;
            }
            int[] wide = {b[0] - PRINCE_BESIDE, b[1] - PRINCE_BESIDE, b[2] + PRINCE_BESIDE, b[3] + PRINCE_BESIDE};
            for (var f : com.killer560.hub.secretwaypoints.CryptScanner.scan(client.level, wide)) {
                // A tomb over the wall in a trap room: warping to it strands him there.
                if (AutoClearUtils.isTrap(layout, layout.roomAtWorld(f.anchor().getX(), f.anchor().getZ()))) {
                    continue;
                }
                // The prince's tomb first (a standing prince is the rarer point), then the nearest crypt.
                double sq = client.player.distanceToSqr(f.anchor().getX(), f.anchor().getY(), f.anchor().getZ())
                        + (f.type() == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE ? 0 : 1.0e9);
                if (tombWanted(f.type()) && !tombTried(f.anchor())
                        && princeStanding(client, f.type(), f.blocks()) == f.blocks().size()) {
                    if (com.killer560.hub.livemap.autoclear.SealedPocket.holds(f.anchor().asLong())) {
                        tombsHere.put(f.anchor().asLong(), f.type());
                        continue;
                    }
                    String left = tombWaits(f);
                    if (tombsHere.put(f.anchor().asLong(), f.type()) == null && left != null) {
                        String line = tombWord(f.type()) + " at " + f.anchor().toShortString() + " in or beside " + roomName + " - " + left;
                        waits = waits == null || f.type() == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE ? line : waits;
                    }
                    if (left == null) {
                        best = sq < bestSq ? f : best;
                        bestSq = Math.min(sq, bestSq);
                    }
                }
            }
        }
        if (waits != null) {
            princeLater.put(roomName, tombsHere);
            LOGGER.info("[AutoClear] Prince: {}", waits);
        }
        if (best == null) {
            return;
        }
        if (com.killer560.hub.autoroutes.ItemIdentity.superboomSlot(client.player) < 0) {
            // Known now: found at the room's last death instead, it cost that tick.
            com.killer560.hub.autoroutes.KitInBag.note(client.player, "SUPERBOOM_TNT");
            LOGGER.info("[AutoClear] Prince: no Superboom in the hotbar to open the {} at {} beside {} - leaving it",
                    tombWord(best.type()), best.anchor().toShortString(), roomName);
            return;
        }
        tombType = best.type();
        cryptsAtOpen = com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabCrypts(client);
        princeAnchor = best.anchor();
        midasLid = best.blocks();
        princeDone = false;
        LOGGER.info("[AutoClear] Prince: {} of {} blocks at {} in or beside {} - opening it (the bonus point is still wanted)",
                tombWord(tombType), midasLid.size(), princeAnchor.toShortString(), roomName);
    }

    private static int princeStanding(Minecraft client, com.killer560.hub.secretwaypoints.CryptScanner.Type type,
                                      List<BlockPos> blocks) {
        int n = 0;
        for (BlockPos p : blocks) {
            if (com.killer560.hub.secretwaypoints.CryptScanner.stillThere(client.level, type, p)) {
                n++;
            }
        }
        return n;
    }

    private static java.util.BitSet lockedDoors(DungeonLayout layout) {
        java.util.BitSet locked = new java.util.BitSet();
        for (int i = 0; i < DungeonLayout.GRID * DungeonLayout.GRID; i++) {
            locked.set(i, layout.isLocked(i));
        }
        return locked;
    }

    /**
     * With no starred mob left in the room: Superboom the prince's tomb, then wait for its prince to appear; once it does
     * ({@link #starredAndPrince}) the ordinary clear kills it.
     *
     * @return true while the step owns this tick
     */
    private static boolean princeStep(Minecraft client, LocalPlayer player, DungeonLayout layout, int room) {
        if (princeDone || !roomName.equals(princeFor)) {
            return false;
        }
        if (!princeNeeded()) {
            princeHunt = false;
            princeDone = true;
            return false;
        }
        RoomClock.tombBegins();
        if (princeHunt) {
            // The tomb's own mobs are dead, not just seen. Only one it never told apart ends on the score, or with none in reach.
            boolean gone = !tombMobIds.isEmpty()
                    ? tombMobIds.stream().allMatch(id -> com.killer560.hub.autoroutes.CryptMobs.living(client, id) == null)
                    : (tombType == com.killer560.hub.secretwaypoints.CryptScanner.Type.PRINCE
                    ? com.killer560.hub.scorecalc.ScoreCalculatorFeature.isPrinceKilled()
                    : com.killer560.hub.scorecalc.ScoreCalculatorFeature.tabCrypts(client) > cryptsAtOpen && cryptsAtOpen >= 0)
                    || princeSeen && tombMobs(client, player).isEmpty();
            if (gone
                    || ClearExecutor.clientTick() - princeOpenedAt
                    > PRINCE_SPAWN_TICKS + com.killer560.hub.util.ServerLag.ticksSince(princeLag)) {
                LOGGER.info("[AutoClear] Prince: {}", princeSeen || gone
                        ? "killed or gone - on with the clear" : "none appeared after its tomb opened - on with the clear");
                tombDone();
                return false;
            }
            releaseUse(client);
            action = "waiting for the prince";
            return true;
        }
        if (princeStanding(client, tombType, midasLid) < midasLid.size()) {
            princeHunt = true;
            tombMobIds.clear();
            tombBox = new AABB(princeAnchor);
            for (BlockPos p : midasLid) {
                tombBox = tombBox.minmax(new AABB(p));
            }
            tombBox = tombBox.inflate(2).expandTowards(0, -2, 0);
            princeOpenedAt = ClearExecutor.clientTick();
            princeLag = com.killer560.hub.util.ServerLag.mark();
            LOGGER.info("[AutoClear] Prince: tomb at {} opened ({} of {} blocks gone{})", princeAnchor.toShortString(),
                    midasLid.size() - princeStanding(client, tombType, midasLid), midasLid.size(), midasBooms > 0 ? ", " + midasWait
                            + " tick(s) after Superboom " + midasBooms : ", not by Auto Clear");
            midasWait = -1;
            return true;
        }
        // A tomb behind a locked door is searched for once per state of the doors, then left until one changes.
        if (!tombTrips.isEmpty() && ClearExecutor.failSeq() != tombFailSeq
                && "every door on the way reads as locked".equals(ClearExecutor.lastFailReason())) {
            tombShut = lockedDoors(layout);
            tombTrips.clear();
            tombTicks = 0;
            if (princeShutNoted.add(roomName)) {
                princeLater.put(roomName, tombsHere);
            }
            LOGGER.info("[AutoClear] Prince: its tomb is behind a locked door - not searched again until a door changes");
        }
        if (tombShut != null) {
            if (tombShut.equals(lockedDoors(layout))) {
                return false;
            }
            tombShut = null;
        }
        readTombWall(client, player);
        return tombBoom(client, player, tombWall != null ? "the wall round the prince's tomb" : "the prince's tomb",
                tombWall != null ? "the wall" : "the tomb", "Prince", why -> {
            LOGGER.info("[AutoClear] Prince: {} - leaving it", why);
            tombDone();
        });
    }

    /** Casts in place given up because the look straight down met a block that takes the click, ever - for the testkit. */
    private static int castDownBlocked;

    public static int castDownBlockedCount() {
        return castDownBlocked;
    }

    /**
     * A cast in place looks straight down. Standing on a block that takes a right click for itself (a Crafting Table)
     * the click is the block's and nothing is cast, so there the cast is a move instead (a hop, the plan's block or a
     * trip). Asked once per standing block and target (attack's plan key), never per tick.
     */
    private static boolean castDownClicksBlock(Minecraft client, LocalPlayer player) {
        Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.BlockHitResult hit = client.level.clip(new net.minecraft.world.level.ClipContext(eye,
                eye.add(0, -4.5, 0), net.minecraft.world.level.ClipContext.Block.OUTLINE,
                net.minecraft.world.level.ClipContext.Fluid.NONE, player));
        if (hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK
                || !com.killer560.hub.util.RightClick.takesClick(client.level, hit.getBlockPos())) {
            return false;
        }
        castDownBlocked++;
        LOGGER.info("[AutoClear] no Wither Impact in place here: the look straight down meets {} at {}, which takes the"
                + " click for itself - moving off it", client.level.getBlockState(hit.getBlockPos()).getBlock().getName().getString(),
                hit.getBlockPos().toShortString());
        return true;
    }

    private static void attack(Minecraft client, LocalPlayer player, Entity target, AutoClearConfig cfg) {
        AutoClearConfig.Weapon weapon = weaponNow;
        Vec3 feet = player.position();
        AABB box = target.getBoundingBox();
        long key = BlockPos.containing(feet).asLong() * 31 + target.blockPosition().asLong() * 17 + target.getId();
        if (key != planKey) {
            planKey = key;
            cachedAttack = weapon == AutoClearConfig.Weapon.HYPERION
                    ? (WeaponReach.hyperionHits(standing(feet), box) && !castDownClicksBlock(client, player)
                    ? WeaponReach.hyperionInPlace(player, feet) : null)
                    : leadAim(client, player, target, box);
            cachedHops = -2;   // computed only if a move is needed
            cachedBat = null;
            cachedBatTicks = -2;
            cachedPreferEther = null;
            cachedAttackFlight = -1;
            cachedTripSpotDone = false;
            cachedCast = null;
            cachedCastDone = false;
            if (cachedAttack != null && missedAims.contains(key)) {
                cachedAttack = null;   // its bats from this block went off somewhere else: a move instead
            }
        }
        if (cachedAttack != null && weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE && aimMissed(target)) {
            missedAims.add(key);
            cachedAttack = null;
            releaseUse(client);
            phase = Phase.IDLE;
        }
        // The room's kill plan (KillPlanner) has the say over the in-place / across / hop / chain / trip choice below.
        KillPlanner.Step ks = killStep;
        killStand = null;
        // (Also while the cast in place before it is still held: the old chain and trip go from there too, and a plan
        // step not taken there is a plan left - k7, most of 59 plans left were the trip after a held cast.)
        if (ks != null && weapon == AutoClearConfig.Weapon.HYPERION) {
            if (ks.kind() == KillPlanner.CAST && !player.onGround()) {
                action = "landing";   // the plan has the fall in its price
                return;
            }
            if (ks.kind() == KillPlanner.CAST) {
                Vec3 land = null;
                float yaw = ks.yaw();
                float pitch = ks.pitch();
                // The planned look first; where he stands a little off the planned spot, the nearest look a few degrees
                // off that still lands within a block of it with the step's mobs in its blast (k8: 5 of 29 casts).
                for (int v = 0; v < PLAN_CAST_NUDGES.length; v++) {
                    float y = ks.yaw() + PLAN_CAST_NUDGES[v][0];
                    float p = Mth.clamp(ks.pitch() + PLAN_CAST_NUDGES[v][1], -89f, 89f);
                    Vec3 l = com.killer560.hub.dungeon.DashModel.plainLanding(client.level, feet, WeaponReach.STANDING_EYE,
                            TeleportUtils.getLook(y, p), WeaponReach.HYPERION_TELEPORT);
                    if (v == 0) {
                        land = l;
                    }
                    if (l != null && l.distanceToSqr(ks.at()) < 1.0 && killsStillAt(client, l, ks.kills())) {
                        land = l;
                        yaw = y;
                        pitch = p;
                        break;
                    }
                }
                if (land != null && land.distanceToSqr(ks.at()) < 1.0 && killsStillAt(client, land, ks.kills())) {
                    action = "Wither Impact (room plan) -> " + targetName + " (" + Long.bitCount(ks.kills()) + " mobs)";
                    castHop(client, player, feet, new WeaponReach.Aim(yaw, pitch, land, "Wither Impact (room plan)"),
                            true);
                    if (phase == Phase.HOP) {
                        killPlanMoves++;
                        planAt++;
                        LOGGER.info("[AutoClear] Wither Impact (room plan) toward {}: {} mob(s) in its blast, ~{} ticks",
                                targetName, Long.bitCount(ks.kills()), ks.ticks());
                    }
                    return;
                }
                LOGGER.info("[AutoClear] the room plan's cast no longer lands as planned ({}) - {}",
                        land == null ? "no dash" : land.distanceTo(ks.at()) >= 1.0 ? "lands elsewhere" : "its mobs moved",
                        leavePlan());
                activePlan = null;
                killStep = null;
                ks = null;
            } else if (ks.kind() == KillPlanner.IN_PLACE && preTurnNextCast(client, player, feet)) {
                return;
            } else if (ks.kind() == KillPlanner.ETHER && !noLandStands.contains(ks.stand())
                    && !noExitStands.contains(ks.stand())) {
                killStand = ks.stand();
            } else if (ks.kind() == KillPlanner.ETHER) {
                ks = null;   // no trip landed there earlier in this room: the old choice decides
            }
        }
        if (cachedAttack != null) {
            // With the sceptre, a bat from here still has to FLY there: a far one can be slower than etherwarping onto
            // the plan's block and firing down. Never second-guessed once its use is held (no flip-flop mid-flight).
            boolean held = useHeld && phase == Phase.ATTACK;
            if (weapon == AutoClearConfig.Weapon.HYPERION && !held && ks == null && cfg.isHyperionHops() && hopsOffFor != targetId
                    && player.onGround()) {
                // Across, not straight down, when one look's landing blast reaches every mob straight down does and more.
                WeaponReach.Cast across = bestCast(client, player, feet, target);
                if (across != null) {
                    action = "Wither Impact across -> " + targetName + " (" + across.mobs() + " mobs)";
                    castHop(client, player, feet, across.aim(), true);
                    if (phase == Phase.HOP) {
                        askAfterCast(client, player, cfg, across.aim().expectFeet());
                        LOGGER.info("[AutoClear] Wither Impact across at {}: {} mob(s) in its blast", targetName,
                                across.mobs());
                    }
                    return;
                }
            }
            if (weapon != AutoClearConfig.Weapon.SPIRIT_SCEPTRE || held
                    || !sceptreSlowerThanEther(client, player, target, box, cfg)) {
                WeaponReach.Aim aim = weapon == AutoClearConfig.Weapon.HYPERION
                        ? WeaponReach.hyperionInPlace(player, feet) : cachedAttack;
                if (weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE) {
                    if (cachedAttackFlight < 0) {
                        cachedAttackFlight = WeaponReach.batTicks(client.level, player, player.getEyePosition(), aim);
                        logBatDecision(target, box, aim, cachedAttackFlight, held ? "its use is already held"
                                : "a bat from here reaches it and no etherwarp is faster");
                    }
                    holdingBatFlight = cachedAttackFlight;
                    if (waitForBatInFlight(client)) {
                        return;
                    }
                    com.killer560.hub.autoclear.BatLog.expectTarget(targetId);
                }
                action = aim.what() + " -> " + targetName;
                if (weapon == AutoClearConfig.Weapon.HYPERION && ks == null && cfg.isHyperionHops()
                        && preTurnForHop(client, player, feet)) {
                    return;
                }
                if (weapon == AutoClearConfig.Weapon.HYPERION && ImpactAnswer.pending(feet, roomMobs, AutoClearFeature::castHealth, manaShort())) {
                    bodyWanted = true;
                    tickKind = "firing";
                    if (player.getXRot() > 89f) {   // not a look turned for the cast after this one: that stays, and goes standing
                        phase = Phase.ATTACK;
                        useHeld = true;
                        primeWarpAfterCast(feet);
                    }
                    return;
                }
                if (aimAndHold(client, player, weapon.itemId(), weapon.label(), aim, Phase.ATTACK)
                        && weapon == AutoClearConfig.Weapon.HYPERION) {
                    primeWarpAfterCast(feet);
                }
                return;
            }
        }
        // ---- a move is needed (or, with the Hyperion, a Spirit Sceptre bat from here) ----
        boolean canHop = cfg.isHyperionHops() && hopsOffFor != targetId
                && ItemIdentity.findHotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId()) >= 0;
        // In the air a cast to elsewhere is counted from the ground under him, the fall in its price: a dash aimed from up
        // here lands somewhere else once he stands.
        boolean air = !player.onGround();
        Vec3 from = air && canHop ? settledFeet(player, feet) : feet;
        int down = !air ? 0 : from == feet ? 99 : WeaponReach.fallTicks(feet.y - from.y, player.getDeltaMovement().y);
        if (cachedHops == -2) {
            WeaponReach.Chain chain = canHop ? WeaponReach.hyperionHopChain(client.level, player, from, box, MAX_HOPS) : null;
            cachedHops = chain == null ? -1 : chain.hops();
            cachedHopFall = chain == null ? 0 : chain.fall();
            cachedHopEnd = chain == null ? null : chain.end();
            if (from != feet && down < 5
                    && cachedHops != WeaponReach.hyperionHopsNeeded(client.level, player, feet, box, MAX_HOPS)) {
                settledHopCounts++;   // the count from the air would have been another
            }
        }
        // The trip's price by its warps from here: one only when a line from here lands on the block.
        BlockPos priceSpot = tripSpot(client, player, target, box, cfg);
        int warps = priceSpot == null ? Math.max(1, (int) Math.ceil(Math.sqrt(box.distanceToSqr(feet)) / ClearExecutor.hopRange()))
                : warpsTo(feet, priceSpot);
        double priceBlocks = priceSpot == null ? Math.sqrt(box.distanceToSqr(feet))
                : feet.distanceTo(new Vec3(priceSpot.getX() + 0.5, priceSpot.getY() + 1.0, priceSpot.getZ() + 0.5));
        int etherTicks = TripPrice.guess(warps, priceBlocks);
        // A cast that moves him: a turn tick and the learned use-to-standing. The tick a hop takes beyond that is worth the
        // etherwarp's mana the first one saves.
        int castTicks = (int) Math.round(1 + linkMean);
        // (No hop at all where the block he comes down onto has the mob in reach.)
        int hypeTicks = cachedHops > 0 ? down + cachedHops * (castTicks + 1) - 1 + cachedHopFall
                : cachedHops == 0 && from != feet ? down + ESTIMATE_USE_TICKS : Integer.MAX_VALUE;
        // Clear Weapon Both also weighs the bat against a room plan's trip that is for this one mob alone.
        boolean planForOne = choosing && killStand != null && Long.bitCount(killTargets) == 1;
        int batEther = planForOne ? TripPrice.guess(warpsTo(feet, killStand), feet.distanceTo(new Vec3(killStand.getX() + 0.5,
                killStand.getY() + 1.0, killStand.getZ() + 0.5))) : etherTicks;
        if (weapon == AutoClearConfig.Weapon.HYPERION && (killStand == null || planForOne)
                && hyperionBatWins(client, player, target, box, batEther, canHop && killStand == null ? hypeTicks : Integer.MAX_VALUE,
                planForOne ? 1 : coverCountFor(target))) {
            holdingBatFlight = cachedBatTicks;
            if (waitForBatInFlight(client)) {
                return;
            }
            action = "Guided Bat -> " + targetName + " (~" + cachedBatTicks + " ticks vs etherwarp ~"
                    + (batEther + HYPERION_KILL_TICKS) + (canHop && cachedHops > 0 ? ", hops ~" + hypeTicks : "") + ")";
            com.killer560.hub.autoclear.BatLog.expectTarget(targetId);
            aimAndHold(client, player, AutoClearConfig.Weapon.SPIRIT_SCEPTRE.itemId(),
                    AutoClearConfig.Weapon.SPIRIT_SCEPTRE.label(), cachedBat, Phase.ATTACK);
            return;
        }
        releaseUse(client);
        // From the air, however high, a trip goes now: ClearExecutor.doInteract aims its first warp again from where the
        // server has him. A hop or chain cast is aimed from where it is chosen and turns a tick first, so it waits to stand,
        // and only where the fall and the cast are together no dearer than the trip.
        // A hop's own landing blast is the kill; a trip still needs the weapon back and the cast after it.
        int etherKill = etherTicks + HYPERION_KILL_TICKS;
        if (killStand == null && canHop && hypeTicks <= etherKill && air) {
            action = "landing";
            return;
        }
        if (killStand == null && canHop && hypeTicks <= etherKill) {
            // (A hop that goes this tick after such a turn needed no turn of its own: the pre-turn acted.)
            boolean preTurned = preHopTarget == targetId && ClearExecutor.clientTick() - preHopTick <= PRE_HOP_TICKS;
            WeaponReach.Aim hop = preTurnedHop(client, player, feet, box);
            // The look last tick's hop turn went to, while a dash along it still lands the mob in the blast: a mob walking
            // across his line moved the aim over the turn tolerance every tick and the use never went (17 ticks of
            // "turning" in Double Diamond, his 11-27 11:18 PM run).
            boolean heard = false;
            if (hop == null && turnedHop != null && turnedHopTarget == targetId
                    && turnedHopTick == ClearExecutor.clientTick() - 1 && turnedHopFrom.distanceToSqr(feet) <= 0.01) {
                hop = hopAlong(client, player, feet, box, turnedHop.yaw(), turnedHop.pitch());
                heard = hop != null;
            }
            turnedHop = null;
            if (hop == null) {
                hop = WeaponReach.hyperionHop(client.level, player, feet, box);
            }
            // A hop is a reposition too: where the plan's block for this mob reaches others as well, the hop must reach
            // every one of them from where it lands, or it would cost a reposition the plan does not (killer560,
            // 2026-10-15: "the least amount of total repositions in the room").
            if (hop != null && (!hopKeepsPlan(client, hop, target) || castTraps(client, player, hop))) {
                hop = null;
            }
            if (hop != null) {
                action = hop.what() + " (" + cachedHops + " hop(s) ~" + hypeTicks + " ticks vs etherwarp ~" + etherTicks + ")";
                castHop(client, player, feet, hop, false);
                if (phase != Phase.HOP) {
                    turnedHop = hop;
                    turnedHopTarget = targetId;
                    turnedHopTick = ClearExecutor.clientTick();
                    turnedHopFrom = feet;
                } else if (heard) {
                    heardHopUses++;
                }
                if (phase == Phase.HOP) {
                    if (preTurned) {
                        preHopUses++;
                        preHopTarget = -1;
                    } else if (preHopTarget != -1) {
                        LOGGER.info("[AutoClear] hop toward {} went {} tick(s) after a pre-turn toward mob id {}", targetName,
                                ClearExecutor.clientTick() - preHopTick, preHopTarget);
                        preHopTarget = -1;
                    }
                    askAfterCast(client, player, cfg, hop.expectFeet());
                    LOGGER.info("[AutoClear] hop toward {} at {}: {} hop(s) ~{} ticks vs etherwarp ~{} ticks", targetName,
                            target.blockPosition().toShortString(), cachedHops, hypeTicks, etherTicks);
                }
                return;
            }
        }
        // The chain stands in for a TRIP only (swap, warp, swap); where the old hop goes, it still goes, since a chain link
        // landing elsewhere changed the rest of the room's tour (Museum 6 -> 11 warp uses in the first version). A link
        // must reach the plan's whole group for this mob (a looser rule left mobs for more links and the floor took 7-14%
        // longer), and is taken only where its measured price undercuts the trip: a turn tick, the learned use-to-standing
        // cost, and the fall after a dash that ends in the air (new5 priced a link a flat 2 ticks; it really cost a turn,
        // ~3 ticks to see the landing and up to 8 falling, so 22 chains made the floor 8% slower).
        WeaponReach.Cast one = killStand == null && canHop && weapon == AutoClearConfig.Weapon.HYPERION
                ? bestCast(client, player, from, target) : null;
        if (one != null && landingKeepsPlan(client, one.aim().expectFeet(), target) && !castTraps(client, player, one.aim())) {
            int link = down + castTicks + one.fall();
            // A tie goes to the chain: the trip's price leaves out its own swap ticks, and in the same layout a tied trip
            // (1 warp ~3 + 2 vs link 5) cleared 2 ticks later (last death 9 vs 7, 26.2 Quad Lava / 26.3 Museum).
            if (link <= etherKill && air) {
                action = "landing";
                return;
            }
            if (link <= etherKill) {
                action = "Wither Impact chain -> " + targetName + " (" + one.mobs() + " mobs, ~" + link + " ticks vs etherwarp ~" + etherKill + ")";
                castHop(client, player, feet, one.aim(), false);
                if (phase == Phase.HOP) {
                    askAfterCast(client, player, cfg, one.aim().expectFeet());
                    LOGGER.info("[AutoClear] Wither Impact chain toward {} at {}: {} mob(s) in its blast, ~{} ticks (turn 1, cast {}, fall {}) vs etherwarp ~{}",
                            targetName, target.blockPosition().toShortString(), one.mobs(), link,
                            String.format(Locale.US, "%.1f", linkMean), one.fall(), etherKill);
                }
                return;
            }
        }
        BlockPos planned = killStand != null ? killStand : coverSpotFor(target);
        BlockPos spot = planned != null ? planned : WeaponReach.standSpot(client.level, player, box, weaponNow);
        if (air && spot != null && TeleportUtils.standBlock(feet).equals(spot)) {
            action = "landing";   // onto that very block, in a tick or two
            return;
        }
        if (killStand == null && planned != null && TeleportUtils.standBlock(feet).equals(planned)) {
            // The room's plan is rebuilt at most every COVER_REPLAN_TICKS while a mob walks, so on the tick he lands on
            // the planned block it can still name that block for a mob that has walked out of its reach. Skipping the mob
            // there cost Balcony 8 s on 2026-10-19 (22:14:39-46: skipped, 46 ticks idle, two roams, back to this block).
            // A block that reaches it NOW goes first; only with none is the mob skipped as before.
            BlockPos fresh = WeaponReach.standSpot(client.level, player, box, weaponNow);
            coverIds = null;   // the plan is stale: rebuilt on the next decision
            if (fresh != null && !fresh.equals(planned)) {
                LOGGER.info("[AutoClear] {} walked out of reach of the planned block {} - etherwarping to {} instead of"
                        + " skipping it", targetName, planned.toShortString(), fresh.toShortString());
                planned = null;
                spot = fresh;
            }
        }
        if (spot == null) {
            skippedMobs.add(targetId);
            DungeonLayout now = DungeonLayout.current();
            if (now != null && AutoClearUtils.refusesAbilities(now, now.roomAtWorld(target.getX(), target.getZ()))) {
                skippedIn.put(targetId, target.position());
            }
            ModChat.log(CHAT, ModChat.bad("Skipping "), ModChat.value(targetName),
                    ModChat.dim(" - no block to stand on within " + weaponNow.label() + " reach of it"));
            targetId = -1;
            return;
        }
        if (TeleportUtils.standBlock(feet).equals(spot)) {
            // Standing on the spot already and still out of reach (the mob moved): skip rather than loop.
            LOGGER.info("[AutoClear] skipped {} at {}: standing on {} and no aim from here reaches it", targetName,
                    target.blockPosition().toShortString(), spot.toShortString());
            skippedMobs.add(targetId);
            targetId = -1;
            return;
        }
        if (planned != null && killStand == null && spot.equals(planned)) {
            // Of the blocks that reach what the plan's block reaches, one that a single warp from here lands on.
            spot = preferOneWarp(client, feet, planned, false);
            if (!spot.equals(planned) && exitUnknown(client, player, spot)) {
                LOGGER.info("[AutoClear] trip: nothing says {} has a way out - going to the plan's {}", spot.toShortString(),
                        planned.toShortString());
                spot = planned;
            }
        }
        // Against where the mob is then, not where it was when the walk began.
        java.util.function.Predicate<Vec3> inReach = weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE
                ? feetAt -> WeaponReach.sceptreReachesFrom(client.level, feetAt, target.getBoundingBox(), usefulBatRange())
                : feetAt -> reaches(weaponNow, standing(feetAt), target.getBoundingBox());
        boolean noLand = noLandHere(spot);
        if (noLand && landingFirst(player)) {
            return;
        }
        if (walkInsteadOfTrip(client, player, spot, inReach, targetName + " at " + target.blockPosition().toShortString(),
                false, noLand)) {
            if (weapon == AutoClearConfig.Weapon.HYPERION) {
                // Why no hop went (killer560 11-26: "walking is almost always less optimal than ... hyping").
                LOGGER.info("[AutoClear] walking to {}: no Wither Impact instead - {}", targetName, killStand != null
                        ? "the room plan's step" : !canHop ? "no hops (off or no Hyperion)" : cachedHops < 0
                        ? "no hop line reaches it" : hypeTicks > etherKill ? cachedHops + " hops ~" + hypeTicks
                        : "the hop misses the plan block's other mobs or has no way out");
            }
            return;
        }
        if (lastTripGoal != null && TeleportUtils.standBlock(feet).equals(lastTripGoal)) {
            lastTripGoal = null;   // the last trip did land on its block: a new trip there is a new trip
        }
        if (noLand) {
            // No trip landed on it before in this room and no walk gets there: two more failing warps would only end
            // where he stands again (Steps, his 11-15 log: the same skip six times over 8 s, ~20 ticks each).
            LOGGER.info("[AutoClear] skipped {} at {}: no trip landed on {} earlier in this room and no walk gets there",
                    targetName, target.blockPosition().toShortString(), spot.toShortString());
            skippedMobs.add(targetId);
            targetId = -1;
            return;
        }
        // A verdict that came in while the trip waited for it counts as found just now.
        boolean knownTrap = noExitStands.contains(spot) && !spot.equals(exitHeld);
        if (knownTrap || noExit(client, player, spot)) {
            exitHeld = null;
            if (!knownTrap) {
                // Found just now: planned again without it (the next block that reaches the mob), next tick.
                coverIds = null;
                action = "planning again without " + spot.toShortString() + " (no way out of it)";
                return;
            }
            LOGGER.info("[AutoClear] skipped {} at {}: the block that reaches it, {}, has no way back out", targetName,
                    target.blockPosition().toShortString(), spot.toShortString());
            skippedMobs.add(targetId);
            skippedNoExit.add(targetId);
            targetId = -1;
            return;
        }
        // A trip of two or more warps goes now and only its warps into the goal's room wait for the check (the check back
        // to an anchor in the room he is leaving takes ~5-10 ms, a tick lost on every first trip into a room).
        boolean pendingExit = exitPending(spot);
        boolean lastWaits = pendingExit && onlyLastWarpsWait(feet, spot);
        if (pendingExit && !lastWaits) {
            if (!spot.equals(exitHeld) && !noExitStands.contains(spot)) {   // refused just now: nothing to wait for
                LOGGER.info("[AutoClear] trip onto {} waits for its way-out check", spot.toShortString());
            }
            exitHeld = spot;
            action = WAITING_EXIT;
            // The trip onto it goes once the check is in (tl1127-sneak-after-impact: 16 of 55 trips on the sim floor
            // stood 1-2 ticks after it for their sneak).
            primedWaitTicks += primeTrip() ? 1 : 0;
            return;
        }
        exitHeld = null;
        if (tripsCannotReach(spot)) {
            noLandStands.add(spot.immutable());
            // The near trip and the exact one both ended off this block: a third would end where he stands again.
            LOGGER.info("[AutoClear] skipped {} at {}: no trip lands on {} (the near and the exact plan both ended at {})",
                    targetName, target.blockPosition().toShortString(), spot.toShortString(),
                    BlockPos.containing(feet).toShortString());
            skippedMobs.add(targetId);
            targetId = -1;
            lastTripGoal = null;
            return;
        }
        final BlockPos goal = spot;
        tripPrice = etherTicks;
        action = "etherwarp toward " + targetName + " (~" + etherTicks + " ticks vs hops "
                + (cachedHops < 0 ? "none" : "~" + hypeTicks) + ")";
        startTrip(client, player, () -> {
            tripTo(goal);
            return true;
        });
        if (phase == Phase.TRAVEL) {
            // Said (and counted) once the trip has really started: a body still turned back first (Phase.RELEASE) comes
            // through here again next tick, and used to log the same etherwarp twice.
            repositions++;
            if (lastWaits) {
                holdLastWarps(goal);
            }
            if (air) {
                settlingTrips++;
            }
            if (killStand != null) {
                killPlanMoves++;
                planAt++;
            } else if (weapon == AutoClearConfig.Weapon.HYPERION) {
                askPlan(client, player, cfg, new Vec3(goal.getX() + 0.5, goal.getY() + 1.0, goal.getZ() + 0.5),
                        aliveTargets(player));
            }
            LOGGER.info("[AutoClear] etherwarp toward {} at {}: stand {} (~{} ticks; hops {}){}", targetName,
                    target.blockPosition().toShortString(), goal.toShortString(), etherTicks, cachedHops,
                    (planned != null ? " - the plan's block reaching " + coverCountFor(target) + " mob(s)"
                            : " - nearest block to it") + (air ? " (leaving from the air at " + fmt(feet) + ")" : ""));
            double toGoal = feet.distanceTo(new Vec3(goal.getX() + 0.5, goal.getY() + 1.0, goal.getZ() + 0.5));
            int goalWarps = warpsTo(feet, goal);
            String whyNoBat;
            if (weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE) {
                whyNoBat = cachedAttack == null ? "no bat from here reaches it (no aim within "
                        + WeaponReach.SCEPTRE_PLAN_RANGE + " blocks whose 6-block blast covers it)"
                        : "etherwarping onto " + goal.toShortString() + " and firing down is faster than the bat from here"
                        + " (~" + WeaponReach.batTicks(client.level, player, player.getEyePosition(), cachedAttack)
                        + " ticks)";
            } else {
                whyNoBat = cachedBat == null ? (sceptreSlot(player) < 0 ? "no Spirit Sceptre in the hotbar"
                        : "no sceptre bat from here reaches it") : "the bat from here (~" + cachedBatTicks
                        + " ticks) is not faster than the etherwarp (~" + (etherTicks + HYPERION_KILL_TICKS) + ")";
            }
            com.killer560.hub.autoclear.BatLog.LOGGER.info(String.format(Locale.US, "[Bat] decision for %s id %d at %s: etherwarp%s onto %s (%.1f blocks,"
                            + " %d warp(s), ~%d ticks; weapon %s, %.1f blocks from it) - not a bat: %s", targetName, targetId,
                    target.blockPosition().toShortString(), goalWarps == 1 ? " (a one-tap warp)" : "", goal.toShortString(),
                    toGoal, goalWarps, TripPrice.guess(goalWarps, toGoal), weapon,
                    Math.sqrt(box.distanceToSqr(player.getEyePosition())), whyNoBat));
        }
    }

    /** One {@code [Bat] decision} line for a bat Auto Clear chose: the mob, the aim, the distance and the flight. */
    private static void logBatDecision(Entity target, AABB box, WeaponReach.Aim aim, int flight, String why) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        TeleportUtils.Rotation direct = TeleportUtils.getDirection(eye, box.getCenter());
        com.killer560.hub.autoclear.BatLog.LOGGER.info(String.format(Locale.US, "[Bat] decision for %s id %d at %s: bat from here (%s), look %.2f/%.2f,"
                        + " off the mob by %+.1f/%+.1f deg, %.1f blocks, flight ~%d ticks at %.2f b/t - %s", targetName,
                target.getId(), target.blockPosition().toShortString(), aim.what(), aim.yaw(), aim.pitch(),
                Mth.wrapDegrees(aim.yaw() - direct.yaw()), aim.pitch() - direct.pitch(), eye.distanceTo(box.getCenter()),
                flight, WeaponReach.BAT_BLOCKS_PER_TICK, why));
    }

    // ---- bats when mana runs low (2026-10-19 log: the bar read NOT ENOUGH MANA 19 times between 22:15:21 and 22:15:56,
    // and two of Altar's etherwarp trips stalled on it - 22:15:26-28 and 22:15:35-37, each ending in "warp never landed"
    // and a second plan; the held sceptre use sends a bat every 4 ticks while the first is still ~20 ticks from the mob,
    // 168 mana each by that log's action bar) ----

    /** Below this share of his maximum mana, one bat at a time per mob: the next waits until the last should have hit. */
    static final double LOW_MANA_SHARE = 0.25;
    /** After a bat's predicted flight, this long for its hit to reach the client before another is sent. */
    static final int BAT_HIT_GRACE_TICKS = 2;

    /** Flight of the in-place sceptre aim for the current plan key, -1 not worked out. */
    private static int cachedAttackFlight = -1;
    /** Flight of the bat the use key is about to send (set before each sceptre hold). */
    private static int holdingBatFlight = -1;
    /** The last bat of ours: the ClearExecutor tick it left, its mob, its predicted flight. */
    private static long batSentTick = Long.MIN_VALUE;
    private static int batTarget = -1;
    private static int batFlight = 0;
    private static int itemUsesSeen = -1;
    private static int manaWaitLoggedFor = -1;

    /** Each running tick: a bare use that left while our sceptre use was held is our bat (the last tick sent it). */
    private static void noteBatSent(LocalPlayer player) {
        int sentTo = targetId;
        int uses = com.killer560.hub.util.RightClick.itemUsesSent();
        if (uses != itemUsesSeen) {
            if (itemUsesSeen >= 0 && useHeld && targetId >= 0
                    && ItemIdentity.matches(player.getMainHandItem(), AutoClearConfig.Weapon.SPIRIT_SCEPTRE.itemId())) {
                batSentTick = ClearExecutor.clientTick() - 1;
                batTarget = targetId;
                batFlight = Math.max(1, holdingBatFlight);
                BatLog b = batLogs.get(targetId);
                Seen s = seenMobs.get(targetId);
                batLogs.put(targetId, b == null ? new BatLog(1, batSentTick, batFlight, s == null ? -1 : s.health(),
                        com.killer560.hub.util.ServerLag.mark(), Long.MAX_VALUE) : b.plusOne(batSentTick, batFlight));
                if (aimKey != planKey) {
                    aimKey = planKey;
                    aimShots = 0;
                    aimFirst = batSentTick;
                    aimFlight = batFlight;
                    aimHealth = s == null ? -1 : s.health();
                    aimLag = com.killer560.hub.util.ServerLag.mark();
                }
                aimShots++;
                if (b == null) {
                    afterFirstBat(player, s);
                }
                if (!doomed.containsKey(sentTo)) {
                    afterEnoughBats(s);
                }
                if (doomed.containsKey(sentTo)) {
                    unseen.put(sentTo, new Unseen(com.killer560.hub.autoclear.BatLog.shots(), batSentTick,
                            com.killer560.hub.util.ServerLag.mark()));
                }
            }
            itemUsesSeen = uses;
        }
    }

    // ---- one bat, one kill (killer560, 2026-10-20: "If the sceptre's damage ... is enough to kill a mob in one tap, Auto
    // Clear should etherwarp right after the first bat is sent, instead of waiting for the bat to land") ----

    /** After a doomed mob's bat is due, this long for its death to reach the client before it is called a survivor. */
    static final int DOOM_CONFIRM_TICKS = 10;
    /** The share of the Intelligence floor ({@link WeaponReach#batDamageFloor}) a mob's health must be under. The floor
     *  ignores every bonus, so it is already low; this is for what it cannot know (a mob that resists magic). */
    static final double ONE_TAP_FLOOR_SHARE = 0.8;

    /** Our bats at one mob: how many, the tick and flight of the first, its tag health then, a ServerLag mark, and the
     *  earliest tick the second could land ({@code Long.MAX_VALUE} with one). */
    private record BatLog(int count, long first, int flight, double health, long lag, long secondLands) {
        BatLog plusOne(long sent, int itsFlight) {
            return new BatLog(count + 1, first, flight, health, lag, count == 1 ? sent + itsFlight : secondLands);
        }
    }

    /** A mob whose one bat is trusted to kill it: when the bat left, its flight, when to move on, its health. */
    private record Flight(long sent, int flight, long moveOn, double health, long lag, String name, int bats) {
    }

    private static final java.util.Map<Integer, BatLog> batLogs = new java.util.HashMap<>();
    /** Mobs left to their bat: not targeted until they die or the bat should long have hit (then shot again). */
    private static final java.util.Map<Integer, Flight> doomed = new java.util.HashMap<>();
    /** Ticks after a trusted cast within which its bat must be seen (a real one shows 2-3 ticks after the use, his 11-27 log). */
    static final int SEEN_BAT_TICKS = 7;
    /** A mob left to a bat whose entity has not been seen yet: the BatLog shot to look at and when the cast left. */
    private record Unseen(int shot, long sent, long lag) {
    }

    private static final java.util.Map<Integer, Unseen> unseen = new java.util.HashMap<>();
    private static int batsUnseen = 0;

    /** For the testkit: trusted casts whose bat never showed and that were cast again, ever (only goes up). */
    public static int batsUnseen() {
        return batsUnseen;
    }

    private static final Set<Integer> oneTapLogged = new HashSet<>();
    /** A trusted bat did not kill it: never trusted again this run. */
    private static final Set<Integer> oneTapFailed = new HashSet<>();
    /**
     * Tag healths of mobs that died to exactly ONE of our bats, inside its flight: each proves a bat does at least that
     * much (to this mob kind, in this run's gear). Kept for the game session; a survivor drops every figure at or above
     * its health.
     */
    private static final List<Double> oneBatKills = new java.util.ArrayList<>();
    /** The newest this many are kept. */
    private static final int ONE_BAT_KILLS_KEPT = 64;
    private static int oneTapMoves = 0;

    /** For the testkit: mobs left to a trusted bat (Auto Clear moved on before it landed), ever (only goes up). */
    public static int oneTapMoves() {
        return oneTapMoves;
    }

    /** The bat damage proven by kills: the second highest one-bat kill (one fluke - a teammate's hit landing with ours -
     *  cannot set it alone), -1 with fewer than two. */
    static double learnedBatFloor() {
        if (oneBatKills.size() < 2) {
            return -1;
        }
        double top = Double.NEGATIVE_INFINITY;
        double second = Double.NEGATIVE_INFINITY;
        for (double v : oneBatKills) {
            if (v > top) {
                second = top;
                top = v;
            } else if (v > second) {
                second = v;
            }
        }
        return second;
    }

    private record OneTapCall(boolean sure, String why) {
    }

    /** Whether one bat kills a mob with {@code health}: under the kill-proven floor, or under the Intelligence floor. */
    private static OneTapCall oneTapCall(int id, double health) {
        double learned = learnedBatFloor();
        double intFloor = WeaponReach.batDamageFloor(
                com.killer560.hub.modules.Modules.installed("playerstats") ? com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow() : -1);
        String figures = String.format(Locale.US, "tag health %s; kill-proven bat damage %s (%d one-bat kill(s));"
                        + " Intelligence floor %s (x%.1f)", health < 0 ? "none" : String.format(Locale.US, "%.0f", health),
                learned < 0 ? "none" : String.format(Locale.US, "%.0f", learned), oneBatKills.size(),
                intFloor < 0 ? "none (no mana figure)" : String.format(Locale.US, "%.0f", intFloor), ONE_TAP_FLOOR_SHARE);
        if (oneTapFailed.contains(id)) {
            return new OneTapCall(false, "a trusted bat already failed to kill it - " + figures);
        }
        if (health <= 0) {
            return new OneTapCall(false, figures);
        }
        if (learned > 0 && health <= learned || intFloor > 0 && health <= intFloor * ONE_TAP_FLOOR_SHARE) {
            return new OneTapCall(true, figures);
        }
        return new OneTapCall(false, figures);
    }

    /** The first bat at the target just left: decide (and log, once per mob) whether to leave the mob to it. */
    private static void afterFirstBat(LocalPlayer player, Seen s) {
        AutoClearConfig.OneTap mode = AutoClearConfig.getInstance().getOneTap();
        if (mode == AutoClearConfig.OneTap.OFF) {
            return;
        }
        OneTapCall call = oneTapCall(targetId, s == null ? -1 : s.health());
        if (oneTapLogged.add(targetId)) {
            LOGGER.info("[AutoClear] one-tap: {} at {} - {} ({})", targetName, s == null ? "?" : fmt(s.pos()),
                    call.sure() ? (mode == AutoClearConfig.OneTap.AT_ONCE ? "trusting the bat, moving on now"
                            : "trusting the bat, moving on when it lands (~" + batFlight + " ticks)")
                            : "not sure, staying on it", call.why());
        }
        if (!call.sure()) {
            return;
        }
        long moveOn = mode == AutoClearConfig.OneTap.AT_ONCE ? batSentTick : batSentTick + batFlight;
        doomed.put(targetId, new Flight(batSentTick, batFlight, moveOn, s == null ? -1 : s.health(),
                com.killer560.hub.util.ServerLag.mark(), targetName, 1));
        if (mode == AutoClearConfig.OneTap.AT_ONCE) {
            leaveToBat(Minecraft.getInstance());
        }
    }

    // ---- enough bats, not a stream (autoclear-speed-1020: live mobs of 60 health, two sim bats each - 2071 bats for 164
    // kills, 12.6 a mob, as the 2-tick presses kept sending while the first ones flew; his study saw 24 of 180 bats still
    // flying after their mob died) ----

    /** Health drops seen on mobs Auto Clear was shooting, one a sighting: what a bat (or two landing together) does. */
    private static final List<Double> dropSamples = new java.util.ArrayList<>();
    /** Per target: the tag health the bats counted below were sent at, and how many have gone since it last changed. */
    private static int countedFor = -1;
    private static double countedHealth = -1;
    private static int countedBats = 0;

    /** A drop of {@code hp} health seen on a mob we have sent bats at (observeMobs). */
    private static void noteDrop(double drop) {
        if (drop > 0) {
            dropSamples.add(drop);
            if (dropSamples.size() > 60) {
                dropSamples.remove(0);
            }
        }
    }

    /** The damage one bat is seen doing: the low quartile of the drops seen (two landing together read as one drop), -1
     *  with fewer than two. */
    static double seenBatDamage() {
        if (dropSamples.size() < 2) {
            return -1;
        }
        List<Double> s = new java.util.ArrayList<>(dropSamples);
        s.sort(null);
        return s.get(s.size() / 4);
    }

    /**
     * After a bat at the target (not left to one bat): once the bats sent since its tag health last changed would take
     * that health on the damage bats have been seen doing, it is left to them (One-Tap Warp At Once's rule, for several
     * bats) and the next mob gets the presses; a survivor is shot again.
     */
    private static void afterEnoughBats(Seen s) {
        if (AutoClearConfig.getInstance().getOneTap() != AutoClearConfig.OneTap.AT_ONCE || s == null || s.health() <= 0) {
            return;
        }
        if (countedFor != targetId || countedHealth != s.health()) {
            countedFor = targetId;
            countedHealth = s.health();
            countedBats = 0;
        }
        countedBats++;
        double dmg = seenBatDamage();
        if (dmg <= 0) {
            return;
        }
        int needed = (int) Math.ceil(s.health() / dmg);
        if (countedBats < needed) {
            return;
        }
        LOGGER.info(String.format(Locale.US, "[AutoClear] %s: %d bat(s) on their way for its %.0f health at ~%.0f a bat (as"
                        + " seen) - leaving it to them", targetName, countedBats, s.health(), dmg));
        doomed.put(targetId, new Flight(batSentTick, batFlight, batSentTick, s.health(),
                com.killer560.hub.util.ServerLag.mark(), targetName, countedBats));
        leaveToBat(Minecraft.getInstance());
    }

    /** The target is left to its bat. */
    private static void leaveToBat(Minecraft client) {
        oneTapMoves++;
        dropTarget(client);
    }

    /** The use goes up and the next decision is a fresh one, for another mob. */
    private static void dropTarget(Minecraft client) {
        releaseUse(client);
        targetId = -1;
        targetName = "";
        planKey = Long.MIN_VALUE;
        if (phase == Phase.ATTACK) {
            phase = Phase.IDLE;
        }
    }

    // ---- mobs left to a Wither Impact, in {@link #doomed} with no bats: its deaths show a round trip after it, and he
    // stood 1 to 3 ticks for them after nearly every one ----

    /** Those that lived through the cast they were left to: not left to one again. */
    private static final Set<Integer> castLived = new HashSet<>();
    /** A cast from a floor no further than this under him goes off there: from the air the server may set him down first. */
    private static final double CAST_DROP = 0.3;
    private static int castLeaves = 0;
    private static int castSurvivors = 0;

    /** For the testkit: mobs left to a cast, ever (only goes up). */
    public static int castLeaves() {
        return castLeaves;
    }

    /** For the testkit: those still standing once it was answered, ever (only goes up). */
    public static int castSurvivors() {
        return castSurvivors;
    }

    private static boolean leftToCast(int id) {
        Flight f = doomed.get(id);
        return f != null && f.bats() == 0;
    }

    /** What the cast that just went off at {@code feet} should have killed is left to it, and the next mob is taken. */
    private static void leaveToCast(Minecraft client, Vec3 feet) {
        int left = 0;
        for (int id : ImpactAnswer.take(feet)) {
            Entity e = client.level.getEntity(id);
            Seen s = seenMobs.get(id);
            if (!alive(e) || s == null || castLived.contains(id)) {
                continue;
            }
            doomed.put(id, new Flight(ClearExecutor.clientTick(), 0, Long.MIN_VALUE, s.health(),
                    com.killer560.hub.util.ServerLag.mark(), s.name(), 0));
            left++;
            if (id == targetId) {
                dropTarget(client);
            }
        }
        if (left > 0) {
            castLeaves += left;
            LOGGER.info("[AutoClear] {} mob(s) left to the Wither Impact just sent - going on", left);
        }
    }

    /** What still stands of the mobs left to a cast once it is answered is a target again, also in a room come back to. */
    private static void takeBackFromCasts(Minecraft client) {
        for (int id : ImpactAnswer.judged()) {
            Entity e = client.level.getEntity(id);
            if (leftToCast(id) && alive(e)) {   // (a dead one is counted by mobDied)
                Flight f = doomed.remove(id);
                castLived.add(id);
                castSurvivors++;
                LOGGER.info("[AutoClear] {} still stands {} tick(s) after it was left to a Wither Impact - a target again",
                        f.name(), ClearExecutor.clientTick() - f.sent());
                Seen s = seenMobs.get(id);
                takeBackRoom(s == null ? null : s.room());
            }
        }
    }

    /** The last tick a mob left to {@code f} may still stand; past it the bat missed or did not kill. */
    private static long batDue(Flight f) {
        return f.sent() + f.flight() + BAT_HIT_GRACE_TICKS + com.killer560.hub.util.PingTracker.answerTicks(DOOM_CONFIRM_TICKS)
                + com.killer560.hub.util.ServerLag.ticksSince(f.lag());
    }

    /** Whether a mob of {@code room}, just left at its last death, still stands with its bat or cast on the way. */
    private static boolean standsUnderShot(String room) {
        if (!pendingClears.containsKey(room)) {
            return false;
        }
        for (int id : doomed.keySet()) {
            Seen s = seenMobs.get(id);
            if (s != null && !s.lost() && room.equals(s.room()) && alive(s.mob())) {
                return true;
            }
        }
        return false;
    }

    /** A key room left to a bat that missed: its key cannot drop, so it is not left waiting for the map's clear. */
    private static void takeBackKeyRoom() {
        if (!running || doomed.isEmpty() || pendingClears.isEmpty()) {
            return;
        }
        long now = ClearExecutor.clientTick();
        for (var e : doomed.entrySet()) {
            Seen s = seenMobs.get(e.getKey());
            if (e.getValue().bats() > 0 && s != null && !s.lost() && pendingClears.containsKey(s.room()) && alive(s.mob())
                    && now > batDue(e.getValue())) {
                DungeonLayout layout = DungeonLayout.current();
                if (KeyRooms.guardOf(layout, AutoClearTargets.roomByName(layout, s.room())) != null) {
                    takeBackRoom(s.room());
                    return;
                }
            }
        }
    }

    /** A room left on a shot that did not kill: no wait for a clear that cannot come. The key it still holds ends a trip too. */
    private static void takeBackRoom(String room) {
        if (room == null) {
            return;
        }
        if (handedBack.containsKey(room)) {
            handedBack.put(room, new long[]{ClearExecutor.clientTick() - 100 * PENDING_CLEAR_TICKS,
                    com.killer560.hub.util.ServerLag.mark()});   // its time is up: Auto Secret takes it back now
        }
        if (pendingClears.remove(room) == null) {
            return;
        }
        if (room.equals(quizKeyRoom)) {
            quizKeyRoom = null;   // picked for its key again, not given up on
        }
        DungeonLayout layout = DungeonLayout.current();
        boolean turn = running && phase == Phase.TRAVEL && !keyTrip && Activities.isRunning("mapwarps")
                && KeyRooms.guardOf(layout, AutoClearTargets.roomByName(layout, room)) != null;
        LOGGER.info("[AutoClear] {} goes back in the order at once: a mob of it lived{}", room,
                turn ? " and it holds the next key - turning round" : "");
        if (turn) {
            RoomClock.tripEnded(true);
            Activities.stop("mapwarps", "");
            dropTrip();
            phase = Phase.IDLE;
        }
    }

    /** Whether a Wither Impact straight down from {@code feet} is sure to go off there: he has the mana and stands on a floor. */
    private static boolean castSure(Minecraft client, LocalPlayer player, Vec3 feet) {
        if (com.killer560.hub.modules.Modules.installed("playerstats")) {
            net.minecraft.world.item.ItemStack held = player.getMainHandItem();
            long mana = com.killer560.hub.playerstats.PlayerStatsFeature.manaNow();
            if (com.killer560.hub.playerstats.PlayerStatsFeature.manaTooLowForAotv(held)
                    || mana >= 0 && mana < com.killer560.hub.playerstats.PlayerStatsFeature.abilityCost(held, false)) {
                return false;
            }
        }
        return !client.level.noCollision(player, player.getBoundingBox().move(feet.subtract(player.position()))
                .move(0, -CAST_DROP, 0));
    }

    /**
     * A mob left to a bat is trusted at once (no dead tick), but the bat must then show: a cast Hypixel dropped makes no
     * bat, and the mob waited 16-34 ticks for it (his 11-27 run, 14 of 46). With none seen {@link #SEEN_BAT_TICKS} after
     * the cast, the mob is taken back and shot again (the 4-tick sceptre pace still applies).
     */
    private static void checkSeenBats(long now) {
        for (var it = unseen.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            Unseen u = en.getValue();
            var shot = com.killer560.hub.autoclear.BatLog.shot(u.shot());
            if (shot == null || Math.abs(shot.useTick - u.sent()) > 2 || shot.seenTick >= 0 || !doomed.containsKey(en.getKey())) {
                it.remove();
            } else if (now - u.sent() >= com.killer560.hub.util.PingTracker.answerTicks(SEEN_BAT_TICKS) + com.killer560.hub.util.ServerLag.ticksSince(u.lag())) {
                it.remove();
                Flight f = doomed.remove(en.getKey());
                batLogs.remove(en.getKey());
                batsUnseen++;
                LOGGER.info("[AutoClear] one-tap: no bat was seen {} ticks after the cast at {} - the server dropped it;"
                        + " shooting it again", now - u.sent(), f.name());
            }
        }
    }

    /**
     * A tick of the one-tap bookkeeping, before a target is picked: a doomed mob whose bat should long have hit and that
     * is still alive is shot again (never trusted again); with After Impact, the target's bat still in flight keeps the
     * body on the mob (the Guided Bat follows the aim - wiki) and nothing else is done.
     * @return true while the bat in flight owns this tick
     */
    private static boolean oneTapStep(Minecraft client, LocalPlayer player) {
        long now = ClearExecutor.clientTick();
        checkSeenBats(now);
        for (var it = doomed.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            Flight f = entry.getValue();
            Entity e = client.level.getEntity(entry.getKey());
            if (!alive(e)) {
                it.remove();   // died (counted by mobDied) or left the view (remembered by observeMobs)
                continue;
            }
            if (f.bats() == 0) {
                continue;   // a cast's: takeBackFromCasts
            }
            if (now > batDue(f)) {
                it.remove();
                Seen sNow = seenMobs.get(entry.getKey());
                double hpNow = sNow == null ? -1 : sNow.health();
                if (f.health() > 0 && hpNow >= f.health()) {
                    // Not a hit too weak: no hit at all (its tag never dropped) - the bat went off somewhere else. The bat's
                    // damage is not in question, so the run's trust in it stays (autoclear-speed-1020: one miss threw away
                    // every one-bat kill seen, and every mob after it got a held stream of bats until it died).
                    batMisses++;
                    LOGGER.info("[AutoClear] one-tap: {} is still alive {} ticks after its bat (flight ~{}) and its tag"
                            + " still reads {} - the bat missed; shooting it again (the bat damage trusted is unchanged)",
                            f.name(), now - f.sent(), f.flight(), String.format(Locale.US, "%.0f", hpNow));
                    continue;
                }
                if (f.bats() > 1) {
                    // Left to several bats on the damage they had been seen doing: hit, not killed - shot again, and the
                    // one-bat trust (a separate figure) is untouched.
                    LOGGER.info("[AutoClear] {} is still alive {} ticks after its {} bats (tag {} -> {}) - shooting it"
                            + " again", f.name(), now - f.sent(), f.bats(), String.format(Locale.US, "%.0f", f.health()),
                            String.format(Locale.US, "%.0f", hpNow));
                    continue;
                }
                oneTapFailed.add(entry.getKey());
                if (f.health() > 0) {
                    oneBatKills.removeIf(v -> v >= f.health());
                }
                LOGGER.info("[AutoClear] one-tap: {} is still alive {} ticks after its bat (flight ~{}) - shooting it"
                        + " again, and no bat damage at or over {} is trusted any more", f.name(), now - f.sent(),
                        f.flight(), f.health() < 0 ? "?" : String.format(Locale.US, "%.0f", f.health()));
            }
        }
        Flight mine = targetId < 0 ? null : doomed.get(targetId);
        if (mine == null) {
            return false;
        }
        if (now >= mine.moveOn()) {
            LOGGER.info("[AutoClear] one-tap: {}'s bat is due ({} of ~{} ticks) - moving on", targetName,
                    now - mine.sent(), mine.flight());
            leaveToBat(client);
            return false;
        }
        Entity e = client.level.getEntity(targetId);
        releaseUse(client);
        bodyWanted = true;
        action = String.format(Locale.US, "bat in flight at %s (%d of ~%d ticks, one tap)", targetName,
                now - mine.sent(), mine.flight());
        if (e != null) {
            Vec3 eye = player.getEyePosition();
            WeaponReach.Aim aim = WeaponReach.sceptreAim(client.level, player, eye, batBox(e, eye));
            if (aim != null) {
                BODY.turn(player, player.getYRot() + Mth.wrapDegrees(aim.yaw() - player.getYRot()),
                        Mth.clamp(aim.pitch(), -90f, 90f));
            }
        }
        return true;
    }

    /**
     * A mob seen dying (observeMobs): a death after exactly one of our bats, inside its flight, proves the bat's damage
     * (its tag health then); a doomed mob's death is counted here, since the target had already moved on from it.
     */
    private static void mobDied(DungeonLayout layout, int id, Seen s) {
        if (homeable(layout, AutoClearTargets.roomByName(layout, s.room()))) {
            foughtRooms.add(s.room());
        }
        if (!running) {
            return;
        }
        RoomClock.death(s.room());
        boolean here = s.room() != null && s.room().equals(roomName);
        if (here) {
            deathsInRoom++;
            lastDeathTick = watchedTick;
        }
        BatLog b = batLogs.remove(id);
        Flight f = doomed.remove(id);
        long now = ClearExecutor.clientTick();
        // One bat did it: the only one sent, or a death before the second could have landed (the held use repeats every
        // 4 ticks, so a second bat is usually in the air when the first hits).
        if (b != null && (b.count() == 1 || now < b.secondLands()) && b.health() > 0 && now >= b.first()
                && now <= b.first() + b.flight() + BAT_HIT_GRACE_TICKS + com.killer560.hub.util.PingTracker.answerTicks(DOOM_CONFIRM_TICKS)
                + com.killer560.hub.util.ServerLag.ticksSince(b.lag())) {
            if (oneBatKills.size() >= ONE_BAT_KILLS_KEPT) {
                oneBatKills.remove(0);
            }
            oneBatKills.add(b.health());
            LOGGER.info(String.format(Locale.US, "[AutoClear] one-tap: %s died %d ticks after our one bat - a bat does at"
                            + " least %.0f; trusted from %s (%d one-bat kill(s) seen)", s.name(), now - b.first(),
                    b.health(), learnedBatFloor() < 0 ? "the second such kill"
                            : String.format(Locale.US, "%.0f", learnedBatFloor()), oneBatKills.size()));
        }
        if (f != null && id != targetId && (here || f.bats() > 0)) {   // (a cast's in a room already left was counted then)
            mobsKilled++;
            if (here) {
                killsInRoom++;
                RoomClock.kill();
            }
            if (f.bats() == 0) {
                LOGGER.info("[AutoClear] {} died {} tick(s) after it was left to a Wither Impact ({} starred kill(s) this run)",
                        f.name(), now - f.sent(), mobsKilled);
                return;
            }
            LOGGER.info("[AutoClear] one-tap: {} died {} ticks after its bat (flight ~{}) ({} starred kill(s) this run)",
                    f.name(), now - f.sent(), f.flight(), mobsKilled);
        }
    }

    /** Doomed mobs of {@code room} still alive (the room's clear is waiting on their bats). */
    private static String doomedIn(Minecraft client, DungeonLayout layout, int room) {
        for (var entry : doomed.entrySet()) {
            Entity e = client.level.getEntity(entry.getKey());
            if (alive(e) && inRoom(layout, room, e)) {
                return entry.getValue().name();
            }
        }
        return null;
    }

    private static final Set<Integer> leadLogged = new HashSet<>();

    /**
     * The box a bat is aimed at: with Predictive Bats, the mob's box moved to where its smoothed velocity takes it while
     * the bat flies there ({@link WeaponReach#leadOffset}); else, or for a mob standing still, its box as it is.
     */
    private static AABB batBox(Entity target, Vec3 eye) {
        AABB box = target.getBoundingBox();
        if (!AutoClearConfig.getInstance().isPredictiveBats()) {
            return box;
        }
        Seen s = seenMobs.get(target.getId());
        if (s == null || s.vel() == null) {
            return box;
        }
        Vec3 off = WeaponReach.leadOffset(eye, box.getCenter(), s.vel());
        if (off.lengthSqr() == 0.0) {
            return box;
        }
        if (leadLogged.add(target.getId())) {
            LOGGER.info(String.format(Locale.US, "[AutoClear] leading the bat at %s: moving %.2f b/t, aiming %.1f blocks"
                    + " ahead of it", target.getName().getString(), s.vel().horizontalDistance(), off.length()));
        }
        return box.move(off);
    }

    /** {@link WeaponReach#sceptreAim} at the led box, else (nothing reaches the spot ahead) at the mob as it stands. */
    private static WeaponReach.Aim leadAim(Minecraft client, LocalPlayer player, Entity target, AABB box) {
        Vec3 eye = player.getEyePosition();
        AABB led = batBox(target, eye);
        WeaponReach.Aim aim = led.equals(box) ? null : WeaponReach.sceptreAim(client.level, player, eye, led);
        return aim != null ? aim : WeaponReach.sceptreAim(client.level, player, eye, box);
    }

    /**
     * With mana under {@link #LOW_MANA_SHARE} of his maximum (the action bar, {@link
     * com.killer560.hub.playerstats.PlayerStatsFeature#manaNow}), a bat is not sent at a mob while the last one sent at it
     * is still due to land: the use key goes up, the body stays on the aim, and the next bat goes once the first should
     * have hit. Above it, or with no mana figure seen, the held use repeats every 4 ticks as always.
     * @return true while it waits this tick
     */
    private static boolean waitForBatInFlight(Minecraft client) {
        if (batTarget != targetId || !manaLow()) {
            return false;
        }
        long mana = com.killer560.hub.playerstats.PlayerStatsFeature.manaNow();
        long max = com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow();
        long since = ClearExecutor.clientTick() - batSentTick;
        if (since > batFlight + BAT_HIT_GRACE_TICKS) {
            return false;
        }
        releaseUse(client);
        bodyWanted = true;
        action = String.format(Locale.US, "waiting for the bat at %s (%d of ~%d ticks; mana %d/%d is low)", targetName,
                since, batFlight, mana, max);
        if (manaWaitLoggedFor != targetId) {
            manaWaitLoggedFor = targetId;
            LOGGER.info(String.format(Locale.US, "[AutoClear] mana %d/%d is under %.0f%%: one bat at a time at %s - the next"
                    + " goes once this one should have hit (~%d ticks)", mana, max, LOW_MANA_SHARE * 100, targetName,
                    batFlight + BAT_HIT_GRACE_TICKS));
        }
        return true;
    }

    /** So little mana that a Wither Impact at a miniboss waits for the last one's answer. Under it 16 of 43 long gaps were
     *  followed by an empty bar within 400 ticks of his recorded runs, above it 5 of 98, and each wait costs 2 ticks. */
    private static final int SHORT_MANA = 1000;

    private static boolean manaShort() {
        return com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaNow() >= 0
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaNow() < SHORT_MANA;
    }

    /** The action bar's last figure is under {@link #LOW_MANA_SHARE} of his maximum mana. */
    private static boolean manaLow() {
        return com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaNow() >= 0
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaNow()
                < com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow() * LOW_MANA_SHARE;
    }

    // ---- bat travel against etherwarping (killer560, 2026-10-19) ----

    /** After an etherwarp chain with the Hyperion, the in-place Wither Impact still needs the weapon back in hand and its
     *  turn tick before the use - {@link #AFTER_TRIP_TICKS}, as every weapon after a trip. */
    static final int HYPERION_KILL_TICKS = 2;

    // ---- what a trip costs: TripPrice, by its warps ----

    /** After a trip lands: the weapon back in hand and the body turned onto the mob, a tick each (the sim's room-time
     *  buckets: one swap and one turn per trip), before the use goes. */
    static final int AFTER_TRIP_TICKS = 2;
    private static int paceRun = -1;

    /** Trips are learned per dungeon run: a slow run (lag, another server) must not price the next one. */
    private static void forgetPaceIfNewRun() {
        int run = DungeonModel.resetGeneration();
        if (run != paceRun) {
            paceRun = run;
            princeTried.clear();
            TripPrice.newRun();
        }
    }

    /** Distance bands of the room planner's trip table: under 8, 16, 28 blocks, and more. */
    static int distBand(double blocks) {
        return blocks < 8 ? 0 : blocks < 16 ? 1 : blocks < 28 ? 2 : 3;
    }

    /** The block a trip for {@code target} would go to (the room plan's block for it, else the nearest that reaches it),
     *  worked out once per plan key. */
    private static BlockPos cachedTripSpot = null;
    private static boolean cachedTripSpotDone = false;

    private static BlockPos tripSpot(Minecraft client, LocalPlayer player, Entity target, AABB box, AutoClearConfig cfg) {
        if (!cachedTripSpotDone) {
            cachedTripSpotDone = true;
            BlockPos planned = coverSpotFor(target);
            cachedTripSpot = planned != null ? preferOneWarp(client, player.position(), planned, false)
                    : WeaponReach.standSpot(client.level, player, box, weaponNow);
        }
        return cachedTripSpot;
    }

    /**
     * Warps an etherwarp trip from {@code feet} onto {@code stand} needs: one when a sneaking look from here lands on it
     * ({@link TeleportUtils#oneHop}), else at least two, and one more for every further hop range of straight distance.
     */
    static int warpsTo(Vec3 feet, BlockPos stand) {
        Vec3 eye = feet.add(0, TeleportUtils.eyeHeight(true), 0);
        double hop = Math.max(1.0, ClearExecutor.hopRange());
        double d = eye.distanceTo(Vec3.atCenterOf(stand));
        if (d <= hop + 1.0 && TeleportUtils.oneHop(eye, stand, hop + 1.0)) {
            return 1;
        }
        return Math.max(2, (int) Math.ceil(d / hop) + 1);
    }

    // ---- bats that miss (autoclear-speed-1020: a far aim "into the block beside the mob" whose bats went off a block from
    // his hand, every 4 ticks for the whole Mob Timeout - 63 ticks of firing at one zombie in the sim's Flags) ----

    /** The plan key the shots below were fired under, how many, the first one's tick and flight, the mob's tag health
     *  then, and a ServerLag mark. */
    private static long aimKey = Long.MIN_VALUE;
    private static int aimShots = 0;
    private static long aimFirst = 0L;
    private static int aimFlight = 0;
    private static double aimHealth = -1;
    private static long aimLag = 0L;
    /** Plan keys (his block, the mob's block, the mob) whose aim's bats missed: from there the mob is moved to instead. */
    private static final Set<Long> missedAims = new HashSet<>();
    /** Bats that missed (a doomed mob's tag never dropped, or an aim's shots never touched it), ever - for the testkit. */
    private static int batMisses = 0;

    public static int batMisses() {
        return batMisses;
    }

    /**
     * Two or more bats sent at {@code target} from here and the first should long have hit (its flight, the grace and the
     * confirm window, and any server stall), yet its tag health has not dropped at all: the aim from here does not reach it
     * in the server's world, whatever the client's ray said. Logged once per aim.
     */
    private static boolean aimMissed(Entity target) {
        if (aimKey != planKey || aimShots < 2 || aimHealth <= 0) {
            return false;
        }
        long due = aimFirst + aimFlight + BAT_HIT_GRACE_TICKS + com.killer560.hub.util.PingTracker.answerTicks(DOOM_CONFIRM_TICKS)
                + com.killer560.hub.util.ServerLag.ticksSince(aimLag);
        if (ClearExecutor.clientTick() <= due) {
            return false;
        }
        Seen s = seenMobs.get(target.getId());
        if (s == null || s.health() < aimHealth) {
            return false;
        }
        batMisses++;
        LOGGER.info(String.format(Locale.US, "[AutoClear] %s at %s: %d bat(s) from here and none touched it (tag still %.0f,"
                        + " %d ticks after the first, flight ~%d) - the aim from this block misses; moving to it instead",
                targetName, target.blockPosition().toShortString(), aimShots, s.health(),
                ClearExecutor.clientTick() - aimFirst, aimFlight));
        return true;
    }

    /**
     * How far a straight bat is worth planning on: the distance a bat flies in the time a one-warp trip, the swap and turn
     * after it and a bat fired down take, at least 6 and at most the plan range.
     * Past it a trip onto a nearer block kills sooner, so the room's plan of stand blocks and the "a bat from here
     * first" pick stop there (testkit 1020-sim-ac-speed: planning on the full 24 made 20-block bats the clear's bottleneck,
     * bat waits 652 and firing 445 ticks over 44 rooms against 206 and 241).
     */
    static double usefulBatRange() {
        int ticks = TripPrice.route(1, true) + AFTER_TRIP_TICKS + WeaponReach.BAT_LAUNCH_TICKS + 2;
        return Math.max(6.0, Math.min(WeaponReach.SCEPTRE_PLAN_RANGE, ticks * WeaponReach.BAT_BLOCKS_PER_TICK));
    }

    /** Whether a live starred mob of the room other than {@code target} (and not already left to its bat) is in sight. */
    private static boolean othersLeft(Minecraft client, Entity target) {
        DungeonLayout layout = DungeonLayout.capture();
        int room = AutoClearTargets.roomByName(layout, roomName);
        if (room < 0) {
            return false;
        }
        for (Entity e : starredIn(client, layout, room)) {
            if (e.getId() != target.getId() && e.isAlive()) {
                return true;
            }
        }
        return false;
    }

    /** The sceptre bat from where he stands for the current plan key: its aim, and its cost in ticks (-2 not worked
     *  out yet, -1 none: no sceptre in the hotbar or no bat from here reaches). */
    private static WeaponReach.Aim cachedBat = null;
    private static int cachedBatTicks = -2;
    /** {@link #hyperionBatWins}' answer for the current plan key. */
    private static boolean cachedBatWins = false;
    /** Sceptre weapon: whether etherwarping onto the mob's block and firing down beats the bat from here (null: not
     *  worked out for this plan key). */
    private static Boolean cachedPreferEther = null;

    /** The hotbar slot of a Spirit Sceptre (any star level), quietly: -1 when there is none. */
    private static int sceptreSlot(LocalPlayer player) {
        return hotbarSlot(player, AutoClearConfig.Weapon.SPIRIT_SCEPTRE.itemId());
    }

    private static int hotbarSlot(LocalPlayer player, String itemId) {
        for (int slot = 0; slot <= 8; slot++) {
            if (ItemIdentity.matches(player.getInventory().getItem(slot), itemId)) {
                return slot;
            }
        }
        return -1;
    }

    /**
     * Hyperion as the weapon, the mob out of the blast: whether a Spirit Sceptre bat from where he stands kills it
     * sooner than the move would. The bat costs a swap tick when the sceptre is not in hand, its launch tick and its
     * flight ({@link WeaponReach#batTicks}, {@link WeaponReach#BAT_BLOCKS_PER_TICK}); the etherwarp costs the chain
     * ({@code etherTicks}) plus {@link #HYPERION_KILL_TICKS}; hops cost {@code hypeTicks} (a hop landing in reach kills).
     * Strictly cheaper only, so a tie keeps the Hyperion. Worked out once per plan key.
     */
    private static boolean hyperionBatWins(Minecraft client, LocalPlayer player, Entity target, AABB box, int etherTicks,
                                           int hypeTicks, int group) {
        if (cachedBatTicks == -2) {
            int slot = sceptreSlot(player);
            cachedBat = slot < 0 ? null : leadAim(client, player, target, box);
            cachedBatWins = false;
            cachedBatTicks = -1;
            if (cachedBat != null) {
                int flight = WeaponReach.batTicks(client.level, player, player.getEyePosition(), cachedBat);
                boolean inHand = player.getInventory().getSelectedSlot() == slot;
                // Both prices a bat trusted to kill alone as the Sceptre's own path does (sceptreSlowerThanEther): what
                // of its flight the next mob's work does not cover.
                Seen seen = choosing ? seenMobs.get(target.getId()) : null;
                boolean trusted = choosing && AutoClearConfig.getInstance().getOneTap() == AutoClearConfig.OneTap.AT_ONCE
                        && oneTapCall(target.getId(), seen == null ? -1 : seen.health()).sure();
                cachedBatTicks = WeaponChoice.batCost(flight, WeaponReach.BAT_LAUNCH_TICKS, inHand, trusted,
                        trusted && othersLeft(client, target), TripPrice.route(1, true) + AFTER_TRIP_TICKS);
                cachedBatWins = WeaponChoice.batWins(choosing, cachedBatTicks, etherTicks + HYPERION_KILL_TICKS, hypeTicks,
                        group, hopsOffFor == target.getId());
                if (choosing) {
                    if (cachedBatWins) {
                        bothBats++;
                    } else {
                        bothHyperion++;
                    }
                    LOGGER.info("[AutoClear] Both for {} at {}: {} - bat ~{} ticks (flight {}{}{}), Hyperion ~{} (trip and cast ~{},"
                                    + " hops {}), {} mob(s) at its block{}", targetName, target.blockPosition().toShortString(),
                            cachedBatWins ? "the Spirit Sceptre" : "the Hyperion", cachedBatTicks, flight,
                            inHand ? "" : ", swap 1", trusted ? ", trusted to kill alone" : "",
                            Math.min(etherTicks + HYPERION_KILL_TICKS, hypeTicks), etherTicks + HYPERION_KILL_TICKS,
                            hypeTicks == Integer.MAX_VALUE ? "none" : "~" + hypeTicks, group,
                            hopsOffFor == target.getId() ? ", its hop was refused" : "");
                }
                boolean wins = cachedBatWins;
                if (!choosing) {
                    LOGGER.info("[AutoClear] cost for {} at {}: bat from here ~{} ticks ({} b/t), etherwarp ~{} ticks, hops {}"
                                    + " - {}", targetName, target.blockPosition().toShortString(), cachedBatTicks,
                            WeaponReach.BAT_BLOCKS_PER_TICK, etherTicks + HYPERION_KILL_TICKS,
                            hypeTicks == Integer.MAX_VALUE ? "none" : "~" + hypeTicks,
                            wins ? "the Spirit Sceptre" : "the Hyperion");
                }
                com.killer560.hub.autoclear.BatLog.LOGGER.info(String.format(Locale.US, "[Bat] decision for %s id %d at %s (Hyperion weapon): %s - bat"
                                + " from here ~%d ticks (swap %d, launch %d, %.1f blocks at %.2f b/t) vs etherwarp ~%d, hops %s",
                        targetName, target.getId(), target.blockPosition().toShortString(),
                        wins ? "a sceptre bat" : "no bat", cachedBatTicks,
                        player.getInventory().getSelectedSlot() == slot ? 0 : 1, WeaponReach.BAT_LAUNCH_TICKS,
                        Math.sqrt(box.distanceToSqr(player.getEyePosition())), WeaponReach.BAT_BLOCKS_PER_TICK,
                        etherTicks + HYPERION_KILL_TICKS, hypeTicks == Integer.MAX_VALUE ? "none" : "~" + hypeTicks));
            }
        }
        return cachedBat != null && cachedBatWins;
    }

    /**
     * Spirit Sceptre as the weapon, a bat from here reaching the mob: whether etherwarping onto the plan's block for it
     * (else {@link WeaponReach#standSpot}) and firing down ({@link WeaponReach#batDownTicks}) is strictly faster than the
     * bat's flight from here. Worked out once per plan key; only a bat longer than the cheapest possible one-warp trip
     * is ever looked at, so a near mob never costs the block search.
     */
    private static boolean sceptreSlowerThanEther(Minecraft client, LocalPlayer player, Entity target, AABB box,
                                                  AutoClearConfig cfg) {
        if (cachedPreferEther != null) {
            return cachedPreferEther;
        }
        cachedPreferEther = false;
        Vec3 eye = player.getEyePosition();
        int batTicks = WeaponReach.batTicks(client.level, player, eye, cachedAttack);
        // A bat trusted to kill alone (One-Tap Warp At Once) is left to fly while he goes on to the room's next mob, so the
        // part of its flight that the next mob's own work (at least a trip and a shot) covers is no time of his. With no
        // other mob left in the room the clear waits for it whole (testkit 1020-sim-ac-speed: counting only the launch
        // made far bats the last thing in every room, 404 ticks of bat waits against 206).
        Seen seen = seenMobs.get(target.getId());
        boolean trusted = AutoClearConfig.getInstance().getOneTap() == AutoClearConfig.OneTap.AT_ONCE
                && oneTapCall(target.getId(), seen == null ? -1 : seen.health()).sure() && othersLeft(client, target);
        int oneWarp = TripPrice.route(1, true) + AFTER_TRIP_TICKS;
        int batCost = trusted ? Math.max(WeaponReach.BAT_LAUNCH_TICKS, batTicks - oneWarp) : batTicks;
        int down = WeaponReach.batDownTicks(player);
        if (batCost <= oneWarp + down) {
            return false;
        }
        BlockPos spot = tripSpot(client, player, target, box, cfg);
        if (spot == null || TeleportUtils.standBlock(player.position()).equals(spot)) {
            return false;
        }
        double d = player.position().distanceTo(new Vec3(spot.getX() + 0.5, spot.getY() + 1.0, spot.getZ() + 0.5));
        int warps = warpsTo(player.position(), spot);
        int trip = TripPrice.guess(warps, d);
        int ether = trip + AFTER_TRIP_TICKS + down;
        cachedPreferEther = ether < batCost;
        LOGGER.info("[AutoClear] cost for {} at {}: bat from here ~{} ticks ({} b/t), etherwarp onto {} and fire down ~{}"
                        + " ticks - {}", targetName, target.blockPosition().toShortString(), batCost,
                WeaponReach.BAT_BLOCKS_PER_TICK, spot.toShortString(), ether,
                cachedPreferEther ? "etherwarp" : "the bat from here");
        com.killer560.hub.autoclear.BatLog.LOGGER.info(String.format(Locale.US, "[Bat] decision for %s id %d at %s (sceptre weapon): %s - bat from here"
                        + " ~%d ticks (%.1f blocks at %.2f b/t%s) vs etherwarp%s onto %s (%.1f blocks, %d warp(s)) and fire down"
                        + " ~%d ticks (trip %d, %s, + %d after the landing + down %d)", targetName,
                target.getId(), target.blockPosition().toShortString(), cachedPreferEther ? "etherwarp" : "bat", batCost,
                Math.sqrt(box.distanceToSqr(eye)), WeaponReach.BAT_BLOCKS_PER_TICK,
                trusted ? "; trusted to kill alone, the next mob's work covers part of its flight " + batTicks : "",
                warps == 1 ? " (one-tap warp)" : "", spot.toShortString(), d, warps, ether, trip,
                TripPrice.describe(), AFTER_TRIP_TICKS, down));
        return cachedPreferEther;
    }

    // ---- walking against etherwarping (killer560, 2026-10-19: "make sure auto clear knows it can run and jump and
    // stuff if needed if that is somehow faster") ----

    /** The walk running (Phase.WALK): for a mob (ends the moment the weapon reaches it) or to a roam spot. */
    private static boolean walkForMob = false;
    private static String walkWhat = "";
    /** A walk toward this mob got stuck: etherwarp to it from now on. */
    private static int walkOffFor = -1;
    /** A roam walk in this room got stuck: roam by etherwarp for the rest of the room. */
    private static boolean walkOffRoam = false;
    /** The last walk-or-etherwarp decision, so it is worked out (and logged) once per plan: start block, goal, what. */
    private static String walkDecisionKey = null;
    private static ShortWalk.Plan walkDecisionPlan = null;
    private static int walks = 0;

    /** Where only a walk helps: it starts from the ground, so while he comes down the tick waits for that. */
    private static boolean landingFirst(LocalPlayer player) {
        if (player.onGround()) {
            return false;
        }
        action = "landing";
        return true;
    }

    /** For the testkit: walks Auto Clear took, ever (only goes up). */
    public static int walks() {
        return walks;
    }

    /** For the testkit: every walk-capable move reads as one no etherwarp makes, so the walk itself can be tested. */
    private static boolean walkForTest;

    public static void walkForTest(boolean on) {
        walkForTest = on;
    }

    /**
     * Walks to {@code spot} (the block to stand ON), ending at the first point from which {@code doneAt} accepts his feet
     * (the whole way when null), when {@code noWarp}: the etherwarps have already failed to get him there. Never on price.
     * {@code forDoor}: to a wither door, counted as a trip to it (tripEnded) when it arrives.
     * @return true when a walk was started
     */
    private static boolean walkInsteadOfTrip(Minecraft client, LocalPlayer player, BlockPos spot,
                                             java.util.function.Predicate<Vec3> doneAt, String what, boolean forDoor,
                                             boolean noWarp) {
        if (!(noWarp || walkForTest) || !AutoClearConfig.getInstance().isWalkWhenFaster() || !player.onGround()
                || !ShortWalk.mixinApplied()
                || (forDoor ? walkOffDoor : doneAt != null ? walkOffFor == targetId : walkOffRoam)) {
            return false;
        }
        Vec3 feet = player.position();
        if (doneAt != null && doneAt.test(feet)) {
            return false;   // already where a walk would end: walking cannot help (the aim from here is what failed)
        }
        double straight = feet.distanceTo(new Vec3(spot.getX() + 0.5, spot.getY() + 1.0, spot.getZ() + 0.5));
        String key = BlockPos.containing(feet).asLong() + "|" + spot.asLong() + "|" + what;
        if (!key.equals(walkDecisionKey)) {
            walkDecisionKey = key;
            walkDecisionPlan = null;
            if (straight <= FORCED_WALK_MAX_BLOCKS) {
                long t0 = System.nanoTime();
                walkDecisionPlan = ShortWalk.plan(client.level, player, spot.above(), doneAt);
                LOGGER.info(String.format(Locale.US, "[AutoClear] move to %s: no etherwarp there (%.1f blocks straight) - %s"
                                + " (%.1f ms)", what, straight, walkDecisionPlan == null ? "no way on foot either"
                                : "walking (~" + walkDecisionPlan.ticks() + " ticks, " + walkDecisionPlan.describe() + ")",
                        (System.nanoTime() - t0) / 1e6));
            }
        }
        ShortWalk.Plan plan = walkDecisionPlan;
        if (plan == null) {
            return false;
        }
        walkDecisionKey = null;   // taken: the next decision is a fresh one
        walkDecisionPlan = null;
        startWalk(plan, what, doneAt, forDoor, doneAt != null && !forDoor);
        action = "walking to " + what + " (~" + plan.ticks() + " ticks, no etherwarp there)";
        if (walkForMob || walkForDoor) {
            stepWalk(client, player);   // the first keys go in this same tick's input, not the next
        }
        return true;
    }

    private static void startWalk(ShortWalk.Plan plan, String what, java.util.function.Predicate<Vec3> doneAt,
                                  boolean forDoor, boolean forMob) {
        closeMove();
        tripPrice = plan.ticks();
        walkForMob = forMob;
        walkForDoor = forDoor;
        walkForKeyRoom = -1;
        walkWhat = what;
        walkDoneAt = doneAt;
        ShortWalk.start(plan, "Auto Clear");
        phase = Phase.WALK;
        bodyWanted = true;   // the body is turned along the way from the next tick on, the camera held
        travelStarted = true;
        walks++;
    }

    /** Set while the walk out of a post's block runs: its end counts as no trip. */
    private static boolean walkingOpen;
    /** The block the last walk out of a post started on: once from each. */
    private static long walkedOutOf = Long.MIN_VALUE;

    /**
     * A trip failed with his feet or eye inside a post, wall or pane (a Wither Impact's own teleport put him there): no
     * warp leaves that block, so the shortest walk to an open one, and the goal is tried again from there.
     */
    private static boolean walkOutOfPost(Minecraft client, LocalPlayer player) {
        long at = player.blockPosition().asLong();
        ShortWalk.Plan plan = at == walkedOutOf ? null : WalkOut.openPlan(client);
        if (plan == null) {
            return false;
        }
        walkedOutOf = at;
        LOGGER.info("[AutoClear] no warp leaves {} - a block holds his feet or eye; walking out to {} ({})",
                player.blockPosition().toShortString(), plan.goal().toShortString(), plan.describe());
        startWalk(plan, "an open block", null, false, false);
        walkingOpen = true;
        action = "walking out of a block no warp leaves";
        return true;
    }

    /** The trip under way goes to the stand the Superboom is used from. */
    private static boolean boomTrip;

    /**
     * A trip failed because no warp leaves the part of the room he is in and nothing there can be dug: on foot or with a
     * Superboom to where warps go on ({@link ShutWay}). In a room handed over, the Autopilot does this.
     */
    private static boolean leaveShut(Minecraft client, LocalPlayer player) {
        if (singleRoom != null || !player.onGround() || LevelEtherGrid.gateDropping(player.blockPosition()) || !ShutWay.pick(client)) {
            return false;
        }
        if (ShutWay.beginBoom(player)) {
            BlockPos stand = PocketBreakOut.moveTo();
            action = "opening the way out with a Superboom";
            travelStarted = false;
            BODY.giveBack(player);
            bodyWanted = false;
            if (stand == null) {
                phase = Phase.BREAK_OUT;
            } else {
                startTrip(client, player, () -> {
                    ClearExecutor.etherPathExact(stand.below(), null);
                    return true;
                });
                boomTrip = phase == Phase.TRAVEL;
            }
            return true;
        }
        ShortWalk.Plan plan = ShutWay.walk();
        if (plan == null) {
            return false;
        }
        LOGGER.info("[AutoClear] no warp leaves {} - walking to {} ({})", player.blockPosition().toShortString(),
                plan.goal().toShortString(), plan.describe());
        ShutWay.walking();
        startWalk(plan, "a way out", null, false, false);
        walkingOpen = true;
        action = "walking out of a part of the room no warp leaves";
        return true;
    }

    /** Whether the break-out under way is Auto Clear's own. */
    public static boolean breakingOut() {
        return running && phase == Phase.BREAK_OUT;
    }

    private static void endBreakOut(String why) {
        if (phase == Phase.BREAK_OUT) {
            PocketBreakOut.end(Minecraft.getInstance().player, why);
            phase = Phase.IDLE;
        }
    }

    private static java.util.function.Predicate<Vec3> walkDoneAt = null;
    /** The walk running is to a wither door (it ends the tick the door is in reach). */
    private static boolean walkForDoor = false;

    /**
     * One tick of Phase.WALK, driven by his real position ({@link ShortWalk#tick}): the body turned toward the way with
     * the camera held (as for every other aim), the keys through {@code PathWalkInputMixin}. A walk for a mob ends the
     * tick he stands where the weapon reaches it (the attack goes the same tick); a walk that gets stuck or knocked off
     * its way ends and the same goal is etherwarped to instead.
     * @return true while the walk owns this tick
     */
    private static boolean stepWalk(Minecraft client, LocalPlayer player) {
        if (!Activities.isRunning("shortwalk")) {
            abandonWalk("stopped from outside");
            return false;
        }
        if (walkForMob) {
            Entity target = targetId < 0 ? null : client.level.getEntity(targetId);
            if (!alive(target)) {
                endWalk("the mob is gone");
                phase = Phase.IDLE;
                planKey = Long.MIN_VALUE;
                travelStarted = false;
                return false;
            }
            if (player.onGround() && walkDoneAt != null && walkDoneAt.test(player.position())) {
                endWalk("in reach of " + targetName);
                phase = Phase.IDLE;
                planKey = Long.MIN_VALUE;
                travelStarted = false;
                return false;
            }
        }
        if (walkForKeyRoom >= 0 && walkDoneAt != null && walkDoneAt.test(player.position())) {
            // Inside the key room on foot: it counts as entered (KeyRooms.observe), and the clear goes on as anywhere.
            LOGGER.info("[AutoClear] key room: walked into {} at {} - clearing it by its mobs", walkWhat,
                    fmt(player.position()));
            endWalk("in the key room");
            phase = Phase.IDLE;
            planKey = Long.MIN_VALUE;
            walkForKeyRoom = -1;
            travelStarted = false;
            return false;
        }
        if (walkForDoor && walkDoneAt != null && player.onGround() && walkDoneAt.test(player.position())) {
            // The door is in reach: the walk has done what a trip to it does (doorTripDone), and the click goes now.
            endWalk("in reach of the wither door");
            phase = Phase.IDLE;
            planKey = Long.MIN_VALUE;
            walkForDoor = false;
            tripEnded(player, false);
            return false;
        }
        if (walkForKeyRoom >= 0 && walkOutKey == null && player.onGround() && keyRoomShownOnWalk()) {
            LOGGER.info("[AutoClear] key room: the map shows {} at {} - warping on from here", walkWhat,
                    fmt(player.position()));
            endWalk("the map shows the key room");
            phase = Phase.IDLE;
            planKey = Long.MIN_VALUE;
            walkForKeyRoom = -1;
            travelStarted = false;
            return false;
        }
        bodyWanted = true;
        float pitch = walkForMob && readyCastOnWalk(client, player) ? 90f : Mth.clamp(player.getXRot(), -90f, 90f);
        ShortWalk.Status status = ShortWalk.tick(client.level, player, yaw -> BODY.turn(player, yaw, pitch));
        if (status == ShortWalk.Status.WALKING) {
            return true;
        }
        boolean failed = status != ShortWalk.Status.ARRIVED;
        endWalk(status.name().toLowerCase(Locale.ROOT).replace('_', ' '));
        phase = Phase.IDLE;
        planKey = Long.MIN_VALUE;
        if (walkingOpen) {
            walkingOpen = false;
            travelStarted = false;
            return false;
        }
        if (walkForKeyRoom >= 0) {
            // Never an etherwarp instead (that is the insta clear this walk is there to avoid): the next decision walks
            // again from where he is, and after KEY_WALK_TRIES failed walks the room is given up (keyRoomEntry).
            if (failed && walkOutKey != null) {
                // A walk out of a trap room: its own count, never a try against the room it walks toward.
                int n = walkOutFails.merge(walkOutKey, 1, Integer::sum);
                LOGGER.info("[AutoClear] the walk out {} ended {} at {} ({} of {})", walkOutKey, status,
                        fmt(player.position()), n, WALK_OUT_TRIES);
            } else if (failed) {
                int n = keyWalkFails.merge(walkWhat, 1, Integer::sum);
                LOGGER.info("[AutoClear] key room: the walk into {} ended {} at {} ({} of {})", walkWhat, status,
                        fmt(player.position()), n, KEY_WALK_TRIES);
            }
            walkOutKey = null;
            walkForKeyRoom = -1;
            travelStarted = false;
            return false;
        }
        if (failed) {
            if (walkForDoor) {
                walkOffDoor = true;
            } else if (walkForMob) {
                walkOffFor = targetId;
            } else {
                walkOffRoam = true;
            }
            LOGGER.info("[AutoClear] the walk to {} ended {} at {} - etherwarping instead", walkWhat, status, fmt(player.position()));
        }
        if (walkForMob) {
            travelStarted = false;
            return false;
        }
        tripEnded(player, failed);
        return phase == Phase.WALK && stepWalk(client, player);   // that trip's end may have started a walk out
    }

    /**
     * A walk to a mob with the Hyperion: the Hyperion goes in hand and the body looks straight down while he walks (the
     * walk steers by yaw alone), so the in-place Wither Impact goes the tick he is in reach. His 11-26 run arrived with the
     * Aspect of the Void in hand and swapped and turned first: the use went 2-3 ticks after arriving. Nothing changes on a
     * tick a use, click or attack went out (PacketOrderE / BadPacketsJ) or while his own use click waits.
     * @return true when the look may go straight down this tick
     */
    private static boolean readyCastOnWalk(Minecraft client, LocalPlayer player) {
        if (AutoClearConfig.getInstance().getWeapon() != AutoClearConfig.Weapon.HYPERION
                || com.killer560.hub.util.HotbarSelect.swapWouldFlag() || hisUseClicksQueued(client) > 0) {
            return false;
        }
        int slot = ItemIdentity.findHotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId());
        if (slot < 0) {
            return false;
        }
        if (player.getInventory().getSelectedSlot() != slot) {
            select(client, player, slot);
        }
        walkReadyTicks++;
        return true;
    }

    private static long walkReadyTicks = 0;

    /** For the testkit: walk ticks to a mob with the Hyperion in hand and the look down for its cast, ever. */
    public static long walkReadyTicks() {
        return walkReadyTicks;
    }

    private static void endWalk(String why) {
        if (Activities.isRunning("shortwalk")) {
            Activities.stop("shortwalk", why);
        }
        walkDoneAt = null;
    }

    /** Something else needs him (a screen, a route, a puzzle, a correction): the walk ends, the plan starts over. A walk
     *  out of a post or to a key that was cut off was not tried. */
    private static void abandonWalk(String why) {
        endBreakOut(why);
        if (phase != Phase.WALK) {
            return;
        }
        endWalk(why);
        phase = Phase.IDLE;
        planKey = Long.MIN_VALUE;
        walkForKeyRoom = -1;
        if (walkingOpen) {
            walkingOpen = false;
            walkedOutOf = Long.MIN_VALUE;
        }
        if (walkForMob && targetId == keyId) {
            keyWalkTried = false;
        }
        roamTrip = false;   // its spot was counted when it was taken
        travelStarted = false;
    }

    /**
     * He stands in a room {@link AutoClearUtils#canPath} refuses (a trap room, an unsolved Teleport Maze or
     * Boulder): no trip starts there, so one that waited to "land" never ended. The way a player gets out: on foot
     * through the door toward {@code target}, ended the tick his feet are in the next room (the key room walk's end).
     * @return true when a walk is running or was tried this tick
     */
    private static long walkOutFailKey = Long.MIN_VALUE;
    private static int walkOutFailTick;
    /** "trap room>next room" of the walk out running, else null; walks out that ended stuck, by that key. */
    private static String walkOutKey;
    private static final java.util.Map<String, Integer> walkOutFails = new java.util.HashMap<>();
    static final int WALK_OUT_TRIES = 3;

    private static boolean walkOutOfTrap(Minecraft client, LocalPlayer player, DungeonLayout layout, int target) {
        int here = layout.currentRoom();
        if (here < 0 || here == target || AutoClearUtils.canPath(layout) || !player.onGround()
                || !ShortWalk.mixinApplied()) {
            return false;
        }
        List<DungeonMapPathfinder.RoomStep> path = DungeonMapPathfinder.findPath(layout, here, target, false);
        if (path == null || path.size() < 2) {
            return false;
        }
        int door = path.get(0).door();
        int next = path.get(1).room();
        int cell = KeyRooms.sideCell(layout, door, next);
        if (cell < 0) {
            return false;
        }
        BlockPos gap = DungeonLayout.doorBlock(door).below();
        int dx = cell % DungeonLayout.GRID - door % DungeonLayout.GRID;
        int dz = cell / DungeonLayout.GRID - door / DungeonLayout.GRID;
        String outKey = layout.name(here) + ">" + layout.name(next);
        if (walkOutFails.getOrDefault(outKey, 0) >= WALK_OUT_TRIES) {
            giveUpRoom(WALK_OUT_TRIES + " walks out of " + layout.name(here) + " toward " + layout.name(next) + " got stuck");
            return true;
        }
        BlockPos goal = keyStand(layout, next, true, gap.offset(dx * KEY_GOAL_IN, 0, dz * KEY_GOAL_IN));
        java.util.function.Predicate<Vec3> in = feet -> KeyRooms.inside(layout, next, feet.x, feet.z);
        long key = player.blockPosition().asLong() * 31 + next;
        if (key == walkOutFailKey && player.tickCount - walkOutFailTick < 20) {
            return false;   // the planner found no way from this block a moment ago: no search every tick
        }
        ShortWalk.Plan plan = goal == null ? null : ShortWalk.plan(client.level, player, goal.above(), in);
        if (plan == null) {
            if (key != walkOutFailKey) {
                LOGGER.info("[AutoClear] in {}: no walk out toward {} (goal {})", layout.name(here), layout.name(next),
                        goal == null ? "none" : goal.toShortString());
            }
            walkOutFailKey = key;
            walkOutFailTick = player.tickCount;
            return false;
        }
        closeMove();
        tripPrice = plan.ticks();
        walkForMob = false;
        walkForDoor = false;
        walkForKeyRoom = next;
        walkOutKey = outKey;
        walkWhat = layout.name(next);
        walkDoneAt = in;
        ShortWalk.start(plan, "Auto Clear");
        phase = Phase.WALK;
        bodyWanted = true;
        travelStarted = true;
        walks++;
        action = "walking out of " + layout.name(here) + " (no trip starts in this room)";
        LOGGER.info("[AutoClear] in {}: walking out toward {} ({}), {}", layout.name(here), walkWhat, layout.name(target),
                plan.describe());
        stepWalk(client, player);
        return true;
    }

    private static void travelToRoom(Minecraft client, LocalPlayer player, DungeonLayout layout, int room) {
        releaseUse(client);
        if (!AutoClearUtils.canPath(layout)) {
            if (!walkOutOfTrap(client, player, layout, room)) {
                action = "waiting for a way out before the trip to " + roomName;
            }
            return;
        }
        // A handed-over room is entered where the most of its spots are in reach, also when a route saw one of its mobs.
        if (singleRoom != null && deathsInRoom == 0 && spawnTrip(client, player, layout, room)) {
            return;
        }
        // A mob of the room last seen somewhere (it left the view while he was elsewhere): go where it was, not to the
        // room's nearest tile (killer560, 2026-10-20: "goes to the last known spot of a mob instead of searching the
        // whole room"). Not there on arrival, the roam forgets it (roamToKnown) and looks on as before.
        Known lastSeen = null;
        for (Known k : knownMobs(client, layout, room)) {
            if (k.lostId() >= 0 && (lastSeen == null || k.pos().distanceToSqr(player.position())
                    < lastSeen.pos().distanceToSqr(player.position()))) {
                lastSeen = k;
            }
        }
        if (lastSeen != null) {
            Vec3 p = lastSeen.pos();
            AABB box = new AABB(p.x - 0.3, p.y, p.z - 0.3, p.x + 0.3, p.y + 1.95, p.z + 0.3);
            BlockPos stand = WeaponReach.standSpot(client.level, player, box, weaponNow);
            if (stand == null) {
                stand = TeleportUtils.nearestEtherwarpable(BlockPos.containing(p));
            }
            if (stand != null && layout.roomAtWorld(stand.getX() + 0.5, stand.getZ() + 0.5) == room
                    && !noLandHere(stand) && !noExit(client, player, stand)) {
                boolean pendingExit = exitPending(stand);
                boolean lastWaits = pendingExit && onlyLastWarpsWait(player.position(), stand);
                if (pendingExit && !lastWaits) {
                    action = WAITING_EXIT;
                    primedWaitTicks += primeTrip() ? 1 : 0;
                    return;
                }
                final BlockPos goal = stand;
                final Known k = lastSeen;
                action = "etherwarp to " + roomName + " (" + k.name() + " last seen there)";
                startTrip(client, player, () -> {
                    ClearExecutor.etherPathFast(goal, null, NO_EXIT_NEAR);
                    return true;
                });
                if (phase == Phase.TRAVEL) {
                    if (lastWaits) {
                        holdLastWarps(goal);
                    }
                    LOGGER.info(String.format(Locale.US, "[AutoClear] trip to room %s: to %s's last known spot %s, standing"
                                    + " on %s (%.1f blocks away)", roomName, k.name(), BlockPos.containing(p).toShortString(),
                            goal.toShortString(), player.position().distanceTo(Vec3.atCenterOf(goal))));
                }
                return;
            }
        }
        if (spawnTrip(client, player, layout, room)) {
            return;
        }
        final int chosen = nearestTile(player, layout, room);
        action = "etherwarp to " + roomName;
        LOGGER.info("[AutoClear] trip to room {} (tile {})", roomName, chosen);
        startTrip(client, player, () -> AutoClearUtils.pathToRoom(layout, room, chosen, 0));
    }

    private static int nearestTile(LocalPlayer player, DungeonLayout layout, int room) {
        int[] tiles = layout.tiles(room);
        int tile = tiles[0];
        double best = Double.MAX_VALUE;
        for (int t : tiles) {
            BlockPos c = DungeonLayout.cellCenter(t);
            double d = player.distanceToSqr(c.getX() + 0.5, player.getY(), c.getZ() + 0.5);
            if (d < best) {
                best = d;
                tile = t;
            }
        }
        return tile;
    }

    /** The room (by {@link #targetsRoom}) its spawn spots were tried for: one trip a room, then the tile trip. */
    private static int spawnTripRoom = -1;
    /** The kill plan asked for from here for a room none of whose mobs is in sight (-1 none), and the tick it was asked. */
    private static long spawnJob = -1;
    private static long spawnAskTick = 0;
    /** The tile trip goes instead when the plan is not in after this long. */
    private static final int SPAWN_WAIT_TICKS = 2;
    private static int spawnTrips = 0;

    /** For the testkit: trips sent to a room's spawn spots with none of its mobs in sight, ever. */
    public static int spawnTrips() {
        return spawnTrips;
    }

    /** Whether a clear of {@code room} can go for its spawn spots from any distance ({@link #spawnTrip}): not the Sceptre. */
    public static boolean hasSpawnSpots(DungeonLayout layout, int room) {
        return room >= 0 && AutoClearConfig.getInstance().getWeapon() != AutoClearConfig.Weapon.SPIRIT_SCEPTRE
                && layout.clayRotation(room) != null
                && com.killer560.hub.bloodrush.BloodRushData.boxes(layout.name(room)) != null;
    }

    /**
     * None of the room's mobs is in sight and he is not in it: goes to the block the room's kill plan over its default
     * spawn spots starts on, so the first cast can go where he lands, instead of to the room's nearest tile (mobspots-1202,
     * killer560 2026-12-02: "you should be able to know where the mob spawn by default in a room really far away so you can
     * get there in the exact spot"). Planned by {@link KillPlanner} off the client tick. Only a way there: nothing is cast
     * until a mob is seen, and a mob seen on the way or on landing decides from then on. Tried once a room.
     *
     * @return true when the trip started or the plan is waited for; false for the tile trip (no spots, another weapon, the
     *         stand's chunk not here, no plan in time)
     */
    private static boolean spawnTrip(Minecraft client, LocalPlayer player, DungeonLayout layout, int room) {
        resolveWeapon(player, false);
        if (weaponNow != AutoClearConfig.Weapon.HYPERION || !hasSpawnSpots(layout, room)) {
            return false;
        }
        noteSpawnSpots(client, layout, room, List.of());
        if (spawnTripRoom == targetsRoom) {
            return false;
        }
        long unseen = unseenSpots();
        long now = ClearExecutor.clientTick();
        if (unseen != 0 && spawnJob < 0) {
            askSpawnPlan(client, player, player.position(), unseen);
            // The tile trip that goes when that plan is late: searched after the wait, its path came a tick or two later still.
            AutoClearUtils.planTileAhead(layout, room, nearestTile(player, layout, room));
        }
        KillPlanner.Plan p = KillPlanner.latest();
        boolean in = p != null && spawnJob >= 0 && p.job() >= spawnJob && p.room() == targetsRoom;
        if (unseen != 0 && !in && now - spawnAskTick < SPAWN_WAIT_TICKS) {
            action = "planning the way to " + roomName + "'s spawn spots";
            primedWaitTicks += primeTrip() ? 1 : 0;
            return true;
        }
        BlockPos stand = in && !p.steps().isEmpty() && p.steps().get(0).kind() == KillPlanner.ETHER
                ? p.steps().get(0).stand() : null;
        if (stand == null || layout.roomAtWorld(stand.getX() + 0.5, stand.getZ() + 0.5) != room
                || noLandHere(stand) || noExit(client, player, stand)) {
            spawnJob = -1;
            spawnTripRoom = targetsRoom;
            return false;
        }
        boolean pendingExit = exitPending(stand);
        boolean lastWaits = pendingExit && onlyLastWarpsWait(player.position(), stand);
        if (pendingExit && !lastWaits) {
            action = WAITING_EXIT;   // this plan's trip goes the tick the answer is in
            primedWaitTicks += primeTrip() ? 1 : 0;
            return true;
        }
        spawnJob = -1;
        final BlockPos goal = stand;
        startTrip(client, player, () -> {
            ClearExecutor.etherPathFast(goal, null, NO_EXIT_NEAR);
            return true;
        });
        if (phase == Phase.TRAVEL) {
            if (lastWaits) {
                holdLastWarps(goal);
            }
            spawnTripRoom = targetsRoom;
            spawnTrips++;
            action = "etherwarp to " + roomName + "'s spawn spots";
            // The plan from where he lands, for the first decision there.
            askPlan(client, player, AutoClearConfig.getInstance(), Vec3.atBottomCenterOf(goal.above()), unseen);
            LOGGER.info(String.format(Locale.US, "[AutoClear] trip to room %s: %d spawn spot(s), no mob in sight - standing on"
                            + " %s (%.1f blocks away, %.1f ms plan)", roomName, Long.bitCount(unseen), goal.toShortString(),
                    player.position().distanceTo(Vec3.atCenterOf(goal)), p.ms()));
        }
        return true;
    }

    /** The room's targets that are spawn spots no mob has been seen at yet. */
    private static long unseenSpots() {
        long unseen = 0;
        for (int i = 0; i < Math.min(targetCount, roomSpots.size()); i++) {
            if (targetMob[i] == 0 && !spotsSeen.contains(roomSpots.get(i))) {
                unseen |= 1L << i;
            }
        }
        return unseen;
    }

    private static void askSpawnPlan(Minecraft client, LocalPlayer player, Vec3 feet, long unseen) {
        keepNextAsk = true;   // no margin to win: the old choice has no mob to go to
        askPlan(client, player, AutoClearConfig.getInstance(), feet, unseen);
        spawnJob = keepJob;
        keepJob = -1;
        spawnAskTick = ClearExecutor.clientTick();
    }

    // ---- key rooms (killer560, 2026-10-20: "for any auto clear it needs to be very careful about etherwarping into the
    // room before any unopened wither door too early or too fast. Any room before a wither door is insta cleared, then you
    // can no longer get a wither key.") - the rule and its evidence are in KeyRooms ----

    /** Walks (and trips to the door) into a key room that failed, by room name; at {@link #KEY_WALK_TRIES} it is given up. */
    private static final java.util.Map<String, Integer> keyWalkFails = new java.util.HashMap<>();
    static final int KEY_WALK_TRIES = 4;
    /** The walk running goes into this key room, -1 when the walk is not one. */
    private static int walkForKeyRoom = -1;
    /** The trip under way is to a key room's door (keyRoomEntry) or a room on the way to a far wither door, not to the
     *  wither door itself. */
    private static boolean keyRoomTrip = false;
    /** The key room whose door the trip under way goes to (its try is in keyWalkFails), else null. */
    private static String keyRoomTripName = null;
    /** Key rooms the "walking in" line was logged for this run. */
    private static final Set<String> keyEntrySaid = new HashSet<>();
    /** Within this many blocks (level) of the door's gap the walk in starts; farther, an etherwarp to the near side. */
    static final double KEY_WALK_FROM = 8.0;
    /** The near-side stand is this many blocks back from the door's gap, the walk's goal this many past it. */
    static final int KEY_STAND_BACK = 4;
    static final int KEY_GOAL_IN = 5;
    private static int keyWalkIns = 0;
    /** The block a foot plan into a key room last found no way from, and when (a fresh plan from it after 20 ticks). */
    private static long keyNoWalkAt = Long.MIN_VALUE;
    private static int keyNoWalkTick;
    private static int gateWaitTicks = 0;

    private static int keyApproachTrips = 0;

    /** For the testkit: walks into a key room started, ever. */
    public static int keyRoomWalkIns() {
        return keyWalkIns;
    }

    /** For the testkit: etherwarp trips to a key room's door (its near side), ever. */
    public static int keyRoomApproachTrips() {
        return keyApproachTrips;
    }

    /**
     * {@code target} (the room picked, or the room in front of a wither door) - or the first room a map trip to it would
     * cross - is a {@link KeyRooms} room nobody has been in: he goes in on foot through its door, never by etherwarp. Far
     * from the door, an exact etherwarp onto the near side ({@link #KEY_STAND_BACK} blocks back from its gap, in the room
     * before it); within {@link #KEY_WALK_FROM}, a walk that ends the tick his feet are inside the room. Once he has stood
     * in it, it counts as entered and everything goes on as for any room (its mobs killed, so the key drops).
     * @return true when this tick went to it
     */
    private static boolean keyRoomEntry(Minecraft client, LocalPlayer player, DungeonLayout layout, int target) {
        int here = layout.currentRoom();
        int room = KeyRooms.mustNotWarpInto(layout, target) ? target
                : KeyRooms.unenteredKeyRoomOnTheWay(layout, here, target);
        if (room < 0 || KeyRooms.inside(layout, room, player.getX(), player.getZ())) {
            return false;
        }
        String name = layout.name(room);
        int door = -1;
        int before = -1;
        List<DungeonMapPathfinder.RoomStep> path = null;
        if (here >= 0 && here != room) {
            path = DungeonMapPathfinder.findPath(layout, here, room, false);
            if (path != null && path.size() >= 2) {
                DungeonMapPathfinder.RoomStep last = path.get(path.size() - 2);
                door = last.door();
                before = last.room();
            }
        }
        if (door < 0) {
            door = nearestOpenDoorOf(layout, room, player.position());
        }
        int cell = door < 0 ? -1 : KeyRooms.sideCell(layout, door, room);
        if (cell < 0) {
            return keyEntryFailed(name, "no open door into it on the map");
        }
        if (keyWalkFails.getOrDefault(name, 0) >= KEY_WALK_TRIES) {
            return keyEntryFailed(name, KEY_WALK_TRIES + " tries to walk in failed");
        }
        if (keyEntrySaid.add(name)) {
            KeyRooms.Guard g = KeyRooms.guardOf(layout, room);
            LOGGER.info("[AutoClear] key room: {} {} and nobody has been in it - in on foot through door {}, no etherwarp"
                    + " into it{}", name, KeyRooms.describe(g), door, room == target ? "" : " (on the way to "
                    + layout.name(target) + ")");
            ModChat.log(CHAT, ModChat.text("Walking into "), ModChat.value(name), ModChat.dim(" - the key is in it"));
        }
        int dx = cell % DungeonLayout.GRID - door % DungeonLayout.GRID;
        int dz = cell / DungeonLayout.GRID - door / DungeonLayout.GRID;
        BlockPos gap = DungeonLayout.doorBlock(door).below();   // the doorway's floor block
        double toDoor = Math.hypot(player.getX() - (gap.getX() + 0.5), player.getZ() - (gap.getZ() + 0.5));
        releaseUse(client);
        long at = player.blockPosition().asLong();
        boolean noWalkHere = at == keyNoWalkAt && player.tickCount - keyNoWalkTick < 20;
        if (toDoor <= KEY_WALK_FROM && ShortWalk.mixinApplied() && !noWalkHere) {
            if (landingFirst(player)) {
                return true;
            }
            BlockPos goal = keyStand(layout, room, true, gap.offset(dx * KEY_GOAL_IN, 0, dz * KEY_GOAL_IN));
            if (goal == null) {
                return keyEntryFailed(name, "no floor to walk to past door " + door);
            }
            final int keyRoom = room;
            java.util.function.Predicate<Vec3> in = feet -> KeyRooms.inside(layout, keyRoom, feet.x, feet.z);
            ShortWalk.Plan plan = ShortWalk.plan(client.level, player, goal.above(), in);
            if (plan == null && com.killer560.hub.livemap.autoclear.ClearExecutor.entranceGateShut()) {
                // The gate (its barriers for ~15 ticks after the start) still shuts the doorway: not a failed try. All
                // four went in the ticks the barriers stood, and the key room was given up 0.2 s in (acclears-1126).
                action = "waiting for the entrance gate to open (walking into " + name + ")";
                gateWaitTicks++;
                return true;
            }
            if (plan == null) {
                // Not a try in itself (he has not moved, so every tick fails alike): go by the near-side stand instead.
                keyNoWalkAt = at;
                keyNoWalkTick = player.tickCount;
                LOGGER.info("[AutoClear] key room: no way on foot from {} into {} - etherwarp to its door's near side",
                        fmt(player.position()), name);
                return keyRoomEntry(client, player, layout, target);
            }
            closeMove();
            tripPrice = plan.ticks();
            walkForMob = false;
            walkForDoor = false;
            walkForKeyRoom = room;
            walkOutKey = null;
            walkWhat = name;
            walkDoneAt = in;
            ShortWalk.start(plan, "Auto Clear");
            phase = Phase.WALK;
            bodyWanted = true;
            travelStarted = true;
            walks++;
            keyWalkIns++;
            action = "walking into " + name + " (the key is in it)";
            LOGGER.info(String.format(Locale.US, "[AutoClear] key room: walking into %s from %s (%.1f blocks from door %d,"
                    + " ~%d ticks, %s)", name, fmt(player.position()), toDoor, door, plan.ticks(), plan.describe()));
            stepWalk(client, player);   // the first keys this tick
            return true;
        }
        if (!AutoClearUtils.canPath(layout)) {
            action = "waiting for a way out before the trip to " + name + "'s door";
            return true;
        }
        BlockPos back = gap.offset(-dx * KEY_STAND_BACK, 0, -dz * KEY_STAND_BACK);
        BlockPos stand = keyStand(layout, before >= 0 ? before : -1, false, back, room);
        if (stand == null && !com.killer560.hub.util.ClientChunks.isLoadedAt(client.level, back.getX(), back.getZ())) {
            // The door's chunks are not here yet (rooms away at the start): into the farthest loaded room on the way first,
            // as for a far wither door; the stand is looked for again on landing. Not a try against the room.
            int[] step = loadedRoomOnPath(client, layout, here, path, gap, room);
            if (step != null) {
                action = "etherwarp toward " + name + "'s door (" + layout.name(step[0]) + ")";
                startTrip(client, player, () -> AutoClearUtils.pathToRoom(layout, step[0], step[1], 0));
                if (phase == Phase.TRAVEL) {
                    keyRoomTrip = true;
                    keyRoomTripName = null;
                    LOGGER.info("[AutoClear] key room {}: door {}'s chunks are not loaded here - trip toward it into {}"
                            + " (tile {})", name, door, layout.name(step[0]), step[1]);
                }
                return true;
            }
        }
        if (stand == null) {
            return keyEntryFailed(name, "no block to stand on in front of door " + door);
        }
        if (noWalkHere && Vec3.atBottomCenterOf(stand.above()).distanceToSqr(player.position()) < 1.0) {
            return keyEntryFailed(name, "no way on foot from the stand in front of door " + door);
        }
        action = "etherwarp to " + name + "'s door (walking in from there)";
        final BlockPos goal = stand;
        startTrip(client, player, () -> {
            ClearExecutor.etherPathExact(goal, null);
            return true;
        });
        if (phase == Phase.TRAVEL) {
            keyRoomTrip = true;
            keyRoomTripName = name;
            keyApproachTrips++;
            // Each try counts against the room (a trip, or a walk that failed), so a trip that keeps ending somewhere
            // other than the door cannot go on for ever: one trip and one walk is a normal way in.
            keyWalkFails.merge(name, 1, Integer::sum);
            LOGGER.info(String.format(Locale.US, "[AutoClear] key room: trip to %s's door %d - standing on %s, %d blocks"
                    + " back on the near side (%.1f blocks from the door now)", name, door, goal.toShortString(),
                    KEY_STAND_BACK, toDoor));
        }
        return true;
    }

    /** The key room walked into shows as discovered by now (looked up by name: the layout's numbers move as the map grows). */
    private static boolean keyRoomShownOnWalk() {
        DungeonLayout layout = DungeonLayout.current();
        return KeyRooms.entered(layout, AutoClearTargets.roomByName(layout, walkWhat));
    }

    /** Gives up on getting into a key room on foot. Never an etherwarp in instead. @return true (the tick is spent) */
    private static boolean keyEntryFailed(String keyRoom, String why) {
        String reason = "the key room " + keyRoom + " cannot be walked into (" + why + ") and an etherwarp into it could"
                + " insta clear it and lose the key";
        if (roomName != null) {
            giveUpRoom(reason);
        } else {
            stop(reason);
        }
        return true;
    }

    /** The open door of {@code room} nearest to {@code at} (its other side a room), or -1. */
    private static int nearestOpenDoorOf(DungeonLayout layout, int room, Vec3 at) {
        int best = -1;
        double bestD = Double.MAX_VALUE;
        int[][] dirs = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int t : layout.tiles(room)) {
            int x = t % DungeonLayout.GRID;
            int z = t / DungeonLayout.GRID;
            for (int[] d : dirs) {
                int nx = x + d[0] * 2;
                int nz = z + d[1] * 2;
                if (nx < 0 || nx > 10 || nz < 0 || nz > 10) {
                    continue;
                }
                int door = (z + d[1]) * DungeonLayout.GRID + (x + d[0]);
                int next = layout.roomOfCell(nz * DungeonLayout.GRID + nx);
                if (!layout.isDoor(door) || layout.isLocked(door) || next < 0 || next == room) {
                    continue;
                }
                BlockPos p = DungeonLayout.doorBlock(door);
                double dd = at.distanceToSqr(p.getX() + 0.5, at.y, p.getZ() + 0.5);
                if (dd < bestD) {
                    bestD = dd;
                    best = door;
                }
            }
        }
        return best;
    }

    /**
     * A block to stand on near {@code around} (within 3 across, 4 up or down): inside {@code room} when {@code in}, else
     * outside {@code avoid} (and inside {@code room} when it is a room). Nearest first.
     */
    private static BlockPos keyStand(DungeonLayout layout, int room, boolean in, BlockPos around, int... avoid) {
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = -4; dy <= 4; dy++) {
                    m.set(around.getX() + dx, around.getY() + dy, around.getZ() + dz);
                    double x = m.getX() + 0.5;
                    double z = m.getZ() + 0.5;
                    if (in ? !KeyRooms.inside(layout, room, x, z)
                            : (room >= 0 && !KeyRooms.inside(layout, room, x, z))) {
                        continue;
                    }
                    boolean bad = false;
                    for (int a : avoid) {
                        bad |= a >= 0 && KeyRooms.inside(layout, a, x, z);
                    }
                    if (bad || !TeleportUtils.landable(m)) {
                        continue;
                    }
                    double d = dx * dx + dz * dz + dy * dy * 0.5;
                    if (d < bestD) {
                        bestD = d;
                        best = m.immutable();
                    }
                }
            }
        }
        return best;
    }

    /** A plan that ends NEAR its block (it cannot be reached itself) must not end on a block with no way out. */
    private static final java.util.function.Predicate<BlockPos> NO_EXIT_NEAR = b -> {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && noExit(mc, mc.player, b);
    };

    /** The block the last trip onto a block was asked for (for {@link #tripTo}). */
    private static BlockPos lastTripGoal;

    /**
     * A trip onto {@code spot}: the planner's landing, near allowed, the first time; the block itself when the trip before
     * was for the same block. A near landing (up to five blocks off) can be out of the weapon's reach, and from there the
     * floor graph calls him "already there": every later fast trip to that block ended at once where he stood, and the
     * clear asked again every other tick - 16 s still in Flags and Mines, five runs of eight (fullclear acplan-1020, 155
     * "already there (exact)" lines each). Asking again for the same block is the signal the near landing did not do.
     */
    private static void tripTo(BlockPos spot) {
        tripFrom = TeleportUtils.standBlock(Minecraft.getInstance().player.position());
        if (spot.equals(lastTripGoal)) {
            sameGoalTrips++;
            LOGGER.info("[AutoClear] trip to {} again - the last one ended off it (a near landing): asking for the block "
                    + "itself", spot.toShortString());
            ClearExecutor.etherPathArrive(spot, null);
        } else {
            sameGoalTrips = 1;
            // One warp onto it from here: no search (autoclear-speed-1020).
            if (ClearExecutor.etherDirectFast(spot, null)) {
                directTrips++;
            } else {
                ClearExecutor.etherPathFast(spot, null, NO_EXIT_NEAR);
            }
        }
        lastTripGoal = spot.immutable();
    }

    /** The blocks the last trips left from, newest first (bounded): the way back out of a block no planner chain leaves. */
    private static final java.util.ArrayDeque<BlockPos> STANDS = new java.util.ArrayDeque<>(8);

    public static void noteStand(BlockPos at) {
        if (!at.equals(STANDS.peekFirst())) {
            STANDS.addFirst(at.immutable());
            if (STANDS.size() > 8) {
                STANDS.removeLast();
            }
        }
    }

    public static void clearStands() {
        STANDS.clear();
    }

    /** The newest trip origin more than two blocks from {@code here}, or null (acquizlate2-1123). */
    public static BlockPos standAwayFrom(BlockPos here) {
        for (BlockPos p : STANDS) {
            if (p.distSqr(here) > 4) {
                return p;
            }
        }
        return null;
    }

    /** Trips in a row asked for {@link #lastTripGoal}. */
    private static int sameGoalTrips;
    /** Trips sent as one direct warp with no search (ClearExecutor.etherDirectFast), ever - read by the testkit. */
    private static int directTrips = 0;

    public static int directTrips() {
        return directTrips;
    }

    /** True when both the near trip and the exact one onto {@code spot} ended off it: no trip will get him there. */
    private static boolean tripsCannotReach(BlockPos spot) {
        return noLandForTest || (spot.equals(lastTripGoal) && sameGoalTrips >= 2);
    }

    /** For the testkit: every stand reads as one no trip lands on (a sim room has no such block to build cheaply). */
    private static boolean noLandForTest;

    public static void noLandForTest(boolean on) {
        noLandForTest = on;
    }

    /** The body turned for a cast: his swing in the air must not take it back before the use has gone along it. */
    private static void turnForCast(LocalPlayer player, float yaw, float pitch) {
        com.killer560.hub.util.HandDigAim.modAims();
        BODY.turn(player, yaw, pitch);
    }

    /** Gives the body back first (a tick), then starts an Interactive Map trip. */
    private static void startTrip(Minecraft client, LocalPlayer player, java.util.function.BooleanSupplier trip) {
        if (BODY.isHeld()) {
            // The body goes back to his view NOW, inside this tick, as ClearExecutor.finishArrivalEarly hands it over before
            // a route turns it: nothing of Auto Clear's goes out on this tick after it, and the trip's first hop turns the
            // body with its own BodyAim when it is sent. Until autoclear-speed-1020 this was a whole tick (Phase.RELEASE)
            // before every trip: 95 ticks of the sim's 44 rooms.
            BODY.tick(player, false);
            if (BODY.isHeld()) {
                phase = Phase.RELEASE;
                return;
            }
        }
        if (gateWait && LevelEtherGrid.gateDropping(player.blockPosition())) {
            return;
        }
        gateWait = false;
        if (ClearExecutor.clientTick() < coldWaitUntil && !EtherwarpPathfinder.searchReady()) {
            return;   // a trip failed on the cold graph: let the quick graph finish warming first (tripEnded)
        }
        ClearExecutor.setExternalOwner(true);
        ClearExecutor.holdHops(null);   // a last trip's hold that never ended (its search failed) is not this trip's
        closeMove();
        tripQueue = ClearExecutor.queueSeq();
        tripHeld = ClearExecutor.hopsHeld();
        int direct = directTrips;
        boolean started = trip.getAsBoolean();
        tripDirect = directTrips != direct;
        if (!started) {
            if (++pathFailures >= MAX_PATH_FAILURES) {
                giveUpTrip("could not start a trip there");
            }
            return;
        }
        // Every Auto Clear trip ends on its server-confirmed landing (step()'s TRAVEL asks finishArrivalEarly), never
        // after the ~9-tick arrival settle: he stood still in every room he warped into (acwait-1203, 16 trips in 30 min).
        ClearExecutor.endOnLanding();
        travelStarted = true;
        phase = Phase.TRAVEL;
    }

    /**
     * Holds the weapon's use key along {@code aim}: the right item first (one swap a tick), then the body turned with the
     * camera held - and only on a LATER tick the use, so the movement packet has reported the rotation the use carries.
     * @return true once the use key is held
     */
    private static boolean aimAndHold(Minecraft client, LocalPlayer player, String itemId, String label,
                                      WeaponReach.Aim aim, Phase next) {
        int slot = ItemIdentity.findHotbarSlot(player, itemId);
        if (slot < 0) {
            // A server resync of the slot (GrimAC's refused-click resync, a held item rewritten) can show another item there
            // for a few ticks: wait for it, and stop only once it stays gone (acnohype-1125).
            long now = ClearExecutor.clientTick();
            if (weaponMissingSince == Long.MIN_VALUE) {
                weaponMissingSince = now;
                LOGGER.info("[AutoClear] no {} in the hotbar - waiting up to {} ticks for it to come back", label, WEAPON_WAIT_TICKS);
            }
            if (now - weaponMissingSince < WEAPON_WAIT_TICKS) {
                releaseUse(client);
                phase = Phase.IDLE;
                tickKind = "waiting";
                return false;
            }
            stop("no " + label + " in the hotbar");
            return false;
        }
        if (weaponMissingSince != Long.MIN_VALUE) {
            LOGGER.info("[AutoClear] the {} is back in the hotbar after {} tick(s)", label, ClearExecutor.clientTick() - weaponMissingSince);
            weaponMissingSince = Long.MIN_VALUE;
        }
        boolean stands = standsFor(client, player, itemId, aim.yaw(), aim.pitch());
        if (stands) {
            standTick = ClearExecutor.clientTick();
        }
        boolean swapped = false;
        if (player.getInventory().getSelectedSlot() != slot) {
            // The weapon and the turn on the same tick (autoclear-speed-1020: the swap was a tick of its own after every
            // trip, 146 ticks of the sim's 44 rooms): the carried-item packet goes now, the movement packet carries the
            // turn, and the use the next tick - what a player pressing the hotbar key while he turns sends.
            releaseUse(client);
            select(client, player, slot);
            tickKind = "swap";
            swapped = true;
        }
        bodyWanted = true;
        float yaw = player.getYRot() + Mth.wrapDegrees(aim.yaw() - player.getYRot());
        float pitch = Mth.clamp(aim.pitch(), -90f, 90f);
        if (!BODY.isHeld() || Math.abs(yaw - player.getYRot()) > 0.5f || Math.abs(pitch - player.getXRot()) > 0.5f) {
            releaseUse(client);
            long now = ClearExecutor.clientTick();
            if (hisUseClicksQueued(client) > 0 && turnHeldForHim != now - 1) {
                // His right click goes out in this tick's handleKeybinds, after us, with the look we set: turned now, his
                // Wither Impact flew the cast's way and killed its mob first (62-argrim-1122-same-plan-use, plan casts 0
                // in 2 of 3). His goes on his own look; the turn the tick after (never two ticks running).
                turnHeldForHim = now;
                phase = Phase.IDLE;
                tickKind = "turning";
                return false;
            }
            turnForCast(player, yaw, pitch);
            phase = Phase.IDLE;
            tickKind = swapped ? "swap" : "turning";
            return false;
        }
        if (swapped) {
            if (!castHeard(player, yaw, pitch) || hisUseClicksQueued(client) > 0) {
                return false;   // the use goes next tick
            }
            swapCasts++;   // slot, then use, in one tick, on a look the server has: nothing is left to wait for
        }
        if (stands && ClearExecutor.sneakIsOurs() && player.getLastSentInput().shift()) {
            releaseUse(client);   // the kept sneak goes up in this tick's input, the use the tick after
            phase = Phase.IDLE;
            tickKind = "turning";
            return false;
        }
        // A block click of his may still wait for its second half and the server's ray along this look may meet a block
        // this client cannot click (a ray through a block's exact corner): the use would be taken as that click's end and
        // dropped (clickgap-bat-1125, a bat from a block center at a mob on the diagonal). A hair off, heard next tick.
        float[] nudge = com.killer560.hub.util.RightClick.nudgeIfUnpairable(client, player, "[AutoClear] " + label);
        if (nudge != null) {
            releaseUse(client);
            turnForCast(player, nudge[0], nudge[1]);
            phase = Phase.IDLE;
            tickKind = "turning";
            return false;
        }
        phase = next;
        if (crouchCast && lastPressTick < ClearExecutor.clientTick() - 1) {
            crouchedImpacts++;
        }
        if (next == Phase.ATTACK) {
            pressUse(client);
        } else {
            hopUse(client);
        }
        return true;
    }

    /** The client tick {@link #aimAndHold} last put its turn off for a right click of his. */
    private static long turnHeldForHim = Long.MIN_VALUE / 2;
    /** Ticks {@link #aimAndHold} waits for a weapon gone from the hotbar before it stops (a slot resync is 1-2 ticks). */
    static final int WEAPON_WAIT_TICKS = 10;
    /** The client tick the weapon was first missing, or MIN_VALUE. */
    private static long weaponMissingSince = Long.MIN_VALUE;

    /** Ticks an in-place Wither Impact's wait held the sneak down for the etherwarp after it, ever - for the testkit. */
    private static int primedCastTicks = 0;

    public static int primedCastTicks() {
        return primedCastTicks;
    }

    /**
     * The ticks after an in-place Wither Impact went out, while its deaths come back (acoptimal-next-1124): with a mob of
     * the room left that the blast does not reach, the sneak goes down now, so a trip's first warp leaves the tick the death
     * is seen (with the AOTV swap in the same START, slot then use). It waited for a sneak pressed on that tick before: one
     * tick on every such trip. From the cast's own tick on: that use leaves in handleKeybinds, before the tick's input packet
     * carries the sneak, so it still goes unsneaked, and the sneak is two ticks old (not fresh, the crouched eye certain) by
     * the death. The prime holds only the input of the tick it is asked on ({@link ClearExecutor#primeSneak}), so a cast
     * across, hop or walk the death leads to still sends its first input unsneaked, as before; until acoptimal-next4-1125 it
     * was not asked while such a mob stood within a cast across (59 of 67 one-tick-late warps on the 6 floors).
     */
    /** Turns made toward the plan's next cast while a cast in place's deaths came back, ever - for the testkit. */
    private static int preTurns = 0;

    public static int preTurns() {
        return preTurns;
    }

    /**
     * The tick after the plan's cast in place went out, while its deaths come back (2 ticks after the use on 338 of 382
     * casts of 1020-sim-ac-speed's 6 floors), the body turns to the plan's cast across that follows from the same spot, so
     * that cast goes the tick the deaths are seen instead of turning then and going the tick after (acoptimal-1126: 24-27
     * casts a run). Only that one tick, which carries no use (fast repeat), and without the warp's sneak prime (the cast
     * after goes standing, as before). Deaths that come later find the in-place step still current: it turns back and goes
     * again, one tick later than without the turn.
     */
    private static boolean preTurnNextCast(Minecraft client, LocalPlayer player, Vec3 feet) {
        KillPlanner.Plan p = activePlan;
        if (p == null || planAt + 1 >= p.steps().size() || lastPressTick != ClearExecutor.clientTick() - 1
                || castFrom == null || castFrom.distanceToSqr(feet) > 0.01 || hisUseClicksQueued(client) > 0) {
            return false;
        }
        KillPlanner.Step next = p.steps().get(planAt + 1);
        if (next.kind() != KillPlanner.CAST || next.from().distanceToSqr(feet) >= 2.25) {
            return false;
        }
        releaseUse(client);
        if (standsFor(client, player, AutoClearConfig.Weapon.HYPERION.itemId(), next.yaw(), next.pitch())) {
            standTick = ClearExecutor.clientTick();
        }
        turnForCast(player, player.getYRot() + Mth.wrapDegrees(next.yaw() - player.getYRot()), Mth.clamp(next.pitch(), -90f, 90f));
        action = "Wither Impact in place (room plan), turned for the cast after it";
        phase = Phase.IDLE;
        tickKind = "firing";
        preTurns++;
        LOGGER.info("[AutoClear] turned for the room plan's {} while the cast in place's deaths come back", next.describe());
        return true;
    }

    /** Turns made toward the old choice's next hop while a cast in place's deaths came back, ever - for the testkit. */
    private static int preHopTurns = 0;
    /** Hops that went along such a turn on the deaths' tick, ever - for the testkit. */
    private static int preHopUses = 0;
    private static long preHopTick = Long.MIN_VALUE / 2;
    private static int preHopTarget = -1;
    /** A pre-turned look is still used (and counted) this many ticks after the turn: the deaths may show a tick late. */
    private static final int PRE_HOP_TICKS = 3;
    /** The hop a turn went to last tick (its target, tick and standing point), reused while it still lands the mob. */
    private static WeaponReach.Aim turnedHop;
    private static int turnedHopTarget;
    private static long turnedHopTick;
    private static Vec3 turnedHopFrom;
    private static int heardHopUses = 0;

    /** Hops that went along the look their turn already sent instead of turning again after a moving mob (tests). */
    public static int heardHopUses() {
        return heardHopUses;
    }
    private static Vec3 preHopFrom = null;
    private static float preHopYaw;
    private static float preHopPitch;

    public static int preHopTurns() {
        return preHopTurns;
    }

    public static int preHopUses() {
        return preHopUses;
    }

    /**
     * The old choice's twin of {@link #preTurnNextCast} (acoptimal-1126b): the tick after a cast in place went out, while
     * its deaths come back, the mob the pick would take once the blast's mobs are dead ({@link #pickTarget} over the rest)
     * is one Hyperion hop away from this spot, so the body turns to that hop now and the hop goes on the deaths' own tick
     * instead of turning then and going the tick after (12 hops a run on 1020-sim-ac-speed). A one-hop mob is always the
     * hop (2 ticks against an etherwarp's 2 + the kill), so the guess only misses when the deaths come later or a kill plan
     * takes over at the deaths: the hop or trip then aims as before, and a later death costs the turn back (one tick).
     * No sneak prime that tick: the hop goes standing.
     */
    private static boolean preTurnForHop(Minecraft client, LocalPlayer player, Vec3 feet) {
        if (activePlan != null || lastPressTick != ClearExecutor.clientTick() - 1 || castFrom == null
                || castFrom.distanceToSqr(feet) > 0.01 || feet.y - settledFeet(player, feet).y > 1.25
                || hisUseClicksQueued(client) > 0) {
            return false;
        }
        // A cast in place right on an etherwarp's landing goes 0.05 above the block: the hop goes from the block top.
        feet = settledFeet(player, feet);
        List<Entity> rest = new java.util.ArrayList<>();
        for (Entity e : roomMobs) {
            if (e.isAlive() && !WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                rest.add(e);
            }
        }
        if (rest.isEmpty() || rest.size() == roomMobs.size()) {
            return false;   // nothing after it, or the cast kills nothing: no death tick to be ready for
        }
        Entity next = pickTarget(player, rest, AutoClearConfig.Weapon.HYPERION);
        AABB box = next.getBoundingBox();
        if (hopsOffFor == next.getId()
                || WeaponReach.hyperionHopsNeeded(client.level, player, feet, box, MAX_HOPS) != 1) {
            return false;
        }
        WeaponReach.Aim hop = WeaponReach.hyperionHop(client.level, player, feet, box);
        if (hop == null || !landingKeepsPlan(client, hop.expectFeet(), next) || castTraps(client, player, hop)) {
            return false;
        }
        releaseUse(client);
        float yaw = player.getYRot() + Mth.wrapDegrees(hop.yaw() - player.getYRot());
        float pitch = Mth.clamp(hop.pitch(), -90f, 90f);
        turnForCast(player, yaw, pitch);
        preHopTick = ClearExecutor.clientTick();
        if (standsFor(client, player, AutoClearConfig.Weapon.HYPERION.itemId(), yaw, pitch)) {
            standTick = preHopTick;
        }
        preHopTarget = next.getId();
        preHopFrom = feet;
        preHopYaw = yaw;
        preHopPitch = pitch;
        action = "Wither Impact in place, turned for the hop after it";
        phase = Phase.IDLE;
        tickKind = "firing";
        preHopTurns++;
        LOGGER.info("[AutoClear] turned for the hop toward {} while the cast in place's deaths come back",
                next.getName().getString());
        return true;
    }

    /** The look {@link #preTurnForHop} turned to, while it still lands {@code box} in the blast from here; else null. */
    private static WeaponReach.Aim preTurnedHop(Minecraft client, LocalPlayer player, Vec3 feet, AABB box) {
        if (preHopTarget != targetId || preHopFrom == null || ClearExecutor.clientTick() - preHopTick > PRE_HOP_TICKS
                || preHopFrom.distanceToSqr(feet) > 0.01) {
            return null;
        }
        return hopAlong(client, player, feet, box, preHopYaw, preHopPitch);
    }

    /** A hop along a look the server already heard, while it still lands {@code box} in the blast from here; else null. */
    private static WeaponReach.Aim hopAlong(Minecraft client, LocalPlayer player, Vec3 feet, AABB box, float yaw, float pitch) {
        Vec3 land = WeaponReach.dash(client.level, player, feet, yaw, pitch);
        if (land == null || !WeaponReach.hyperionHits(land, box)) {
            return null;
        }
        return new WeaponReach.Aim(yaw, pitch, land, "Wither Impact hop onto the mob");
    }

    /** Trips to a mob started while he was in the air, ever - for the testkit. */
    private static int settlingTrips = 0;

    public static int settlingTrips() {
        return settlingTrips;
    }

    /** Hop counts from where he lands that differ from the count from the air, ever - for the testkit. */
    private static int settledHopCounts = 0;

    public static int settledHopCounts() {
        return settledHopCounts;
    }

    /** Where he will stand once he has come down: the ground under him; {@code feet} on it, or with none in 24 blocks. */
    private static Vec3 settledFeet(LocalPlayer player, Vec3 feet) {
        double top = player.onGround() ? Double.NEGATIVE_INFINITY : WeaponReach.groundUnder(player.level(), player, feet);
        return top == Double.NEGATIVE_INFINITY ? feet : new Vec3(feet.x, top, feet.z);
    }

    private static void primeWarpAfterCast(Vec3 feet) {
        for (Entity e : roomMobs) {
            if (e.isAlive() && !WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                if (ClearExecutor.primeSneak()) {
                    primedCastTicks++;
                }
                return;
            }
        }
        // The blast reaches every mob left (tl1127-sneak-after-impact): its deaths end the room and the trip out of it
        // is an etherwarp, so the sneak goes down now too (it stood 1-2 ticks before that trip's first warp). Not while a
        // Secret Aura click is coming: a sneaking right click on the chest would be the held item's, not the chest's.
        if (!roomMobs.isEmpty() && primeTrip()) {
            primedLastCastTicks++;
        }
    }

    /**
     * The sneak down in this tick's input for an etherwarp trip that comes next ({@link ClearExecutor#primeSneak}): not
     * while a Secret Aura click is coming (a sneaking right click on the chest is the held item's, not the chest's), nor
     * under a held use of a weapon whose aim is not straight down (a repeat of it would leave from the crouched eye).
     */
    private static boolean primeTrip() {
        return (!useHeld || weaponNow == AutoClearConfig.Weapon.HYPERION && phase == Phase.ATTACK)
                && !com.killer560.hub.cheatutils.SecretAuraFeature.clickDue(Minecraft.getInstance()) && ClearExecutor.primeSneak();
    }

    /** Ticks the room's last in-place Wither Impact held the sneak down for the trip out, ever - for the testkit. */
    private static int primedLastCastTicks = 0;
    /** Ticks a trip waiting on its way-out check, or the roam about to start, held the sneak down, ever - for the testkit. */
    private static int primedWaitTicks = 0;

    public static int primedLastCastTicks() {
        return primedLastCastTicks;
    }

    public static int primedWaitTicks() {
        return primedWaitTicks;
    }

    private static void holdUse(Minecraft client) {
        com.killer560.hub.util.HeldKeys.press(client.options.keyUse, true);
        useHeld = true;
    }

    /** The hop in flight still waits for its use: a cast went out less than {@link #FAST_REPEAT_TICKS} before it. */
    private static boolean hopUseDue = false;

    /**
     * A Hyperion hop's use: a fresh press, so it goes this tick also right after a cast in place (a held key waits out
     * vanilla's {@link #USE_REPEAT_TICKS} first), then the key stays down along the dash until it lands. His own right
     * click queued this tick goes along the hop's look and is that use already.
     */
    private static void hopUse(Minecraft client) {
        hopUseDue = ClearExecutor.clientTick() - lastPressTick < FAST_REPEAT_TICKS;
        if (!hopUseDue && hisUseClicksQueued(client) == 0) {
            pressUse(client);
        }
        holdUse(client);
    }

    // ---- the fast repeat (autoclear-speed-1020; his study: vanilla repeats a HELD use only every 4 ticks
    // (Minecraft.handleKeybinds: held, rightClickDelay == 0), which cost about 384 ticks of his run; a fresh press is not
    // bound by it - "while (keyUse.consumeClick()) startUseItem()" has no rightClickDelay check (javap 26.1.2, offsets
    // 786-799) - so an attack's uses are fresh presses on a 2-tick schedule, 10 a second, as Lever Aura's clicks are) ----

    /** Ticks between two of Auto Clear's presses of the use key: 10 uses a second. */
    static final int FAST_REPEAT_TICKS = 2;
    /**
     * Ticks between two Spirit Sceptre presses (autopilot-sceptre-run-1127, his 11-27 11:05 run, wire-checked in the logger's
     * session: every sceptre use 4 or more ticks after the one before drew its bat (41 of 41), one 2-3 ticks after drew one
     * only 61 times in 142 - Hypixel drops a Guided Bat cast that close, and the dropped ones were trusted as one-tap kills).
     */
    static final int SCEPTRE_REPEAT_TICKS = 4;
    /** The client tick of Auto Clear's last press, and of its last press with the sceptre in hand. */
    private static long lastPressTick = Long.MIN_VALUE / 2;
    private static long lastSceptrePressTick = Long.MIN_VALUE / 2;

    /** Presses of the use key still queued for this tick's handleKeybinds that are not Auto Clear's own. */
    public static int hisUseClicksQueued(Minecraft client) {
        int queued = client.options.keyUse instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor k
                ? k.killer560smod$getClickCount() : 0;
        long now = ClearExecutor.clientTick();
        return queued - (lastPressTick == now && castAheadTick != now ? 1 : 0);
    }

    /**
     * One fresh press of the use key this tick, unless the last went out under {@link #FAST_REPEAT_TICKS} ago: vanilla's
     * own click path then sends the use in this tick's {@code handleKeybinds}, after the body turned a tick earlier (the
     * movement packet has reported it), through the same pick (HeldUsePickMixin, while {@link #useHeld}). A use key bound
     * to nothing is held as before.
     */
    private static void pressUse(Minecraft client) {
        useHeld = true;
        com.killer560.hub.util.HeldKeys.press(client.options.keyUse, false);
        long now = ClearExecutor.clientTick();
        LocalPlayer p = client.player;
        boolean sceptre = p != null
                && ItemIdentity.matches(p.getMainHandItem(), AutoClearConfig.Weapon.SPIRIT_SCEPTRE.itemId());
        if (now - lastPressTick < FAST_REPEAT_TICKS || sceptre && now - lastSceptrePressTick < SCEPTRE_REPEAT_TICKS) {
            return;
        }
        com.mojang.blaze3d.platform.InputConstants.Key key = null;
        try {
            key = ((com.killer560.hub.util.mixin.KeyMappingKeyAccessor) (Object) client.options.keyUse)
                    .killer560smod$getKey();
        } catch (RuntimeException e) {
            // the accessor did not apply: hold as before
        }
        if (key == null || key.equals(com.mojang.blaze3d.platform.InputConstants.UNKNOWN)) {
            com.killer560.hub.util.HeldKeys.press(client.options.keyUse, true);
            return;
        }
        KeyMapping.click(key);
        lastPressTick = now;
        if (sceptre) {
            lastSceptrePressTick = now;
        }
        if (p != null) {
            castFrom = p.position();
            castLook = TeleportUtils.getLook(p.getYRot(), p.getXRot());
            if (!sceptre && p.getXRot() > 89f) {
                ImpactAnswer.sent(castFrom, -1, castSure(client, p, castFrom), roomMobs, AutoClearFeature::castHealth);
            }
        }
    }

    /** A mob's health off its tag for {@link ImpactAnswer}: -1 while unread, {@link ImpactAnswer#MORE} for a miniboss. */
    private static double castHealth(Entity mob) {
        Seen s = seenMobs.get(mob.getId());
        return s == null ? -1 : MobEspFeature.isMinibossName(s.name()) ? ImpactAnswer.MORE : s.health();
    }

    /** For the testkit: ticks a Wither Impact in place waited for the answer to the one before, ever (only goes up). */
    public static int repeatsHeld() {
        return ImpactAnswer.heldTicks;
    }

    /** Where Auto Clear's last use press went from, and its look: a Wither Impact moves him along it (to the floor when
     *  cast in place in the air), and the server's packet for that is the cast's own, not a correction. */
    private static Vec3 castFrom = null;
    private static Vec3 castLook = null;
    /** A position packet this many ticks after the last press, on its look, is that cast's own teleport. */
    static final int CAST_TELEPORT_TICKS = 6;
    private static int castTeleports = 0;

    /** For the testkit: position packets taken as a Wither Impact's own teleport (not a correction), ever. */
    public static int castTeleports() {
        return castTeleports;
    }

    private static void releaseUse(Minecraft client) {
        if (!useHeld) {
            return;
        }
        useHeld = false;
        if (client != null) {
            com.killer560.hub.util.HeldKeys.press(client.options.keyUse, false);
        }
    }

    /** {@code RouteExecutor.select}'s swap: through vanilla's own carried-item send, so it never goes out twice. */
    private static void select(Minecraft client, LocalPlayer player, int slot) {
        // stopQuietly restores his slot from whatever stopped it, END handlers included: util/HotbarSelect.
        com.killer560.hub.util.HotbarSelect.select(client, player, slot);
    }

    /**
     * While the use key is held with the body turned and the camera held, the block vanilla's held use acts on: the one
     * along the BODY's look - {@code RouteExecutor.heldUsePick}'s rule, from {@code autoroutes/mixin/HeldUsePickMixin}.
     * A secret block (chest, trapped chest, lever, skull) on that look - or under the crosshair while the body is not
     * held - is never the use's block: the pick becomes a miss there, so the weapon is used in the air as it would be
     * with nothing in the way, and the secret is left for the route (killer560, 2026-10-20: Auto Clear's held Hyperion
     * opened a chest beside a mob, and Auto Routes then waited for it in that room).
     */
    public static HitResult heldUsePick(Minecraft client) {
        if (!useHeld || !running || client.player == null || client.level == null) {
            return null;
        }
        LocalPlayer player = client.player;
        HitResult hit;
        if (BODY.isHeld()) {
            Vec3 eye = player.getEyePosition();
            Vec3 look = TeleportUtils.getLook(player.getYRot(), player.getXRot()).scale(player.blockInteractionRange());
            hit = client.level.clip(new ClipContext(eye, eye.add(look), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                    player));
        } else {
            hit = client.hitResult;
        }
        HitResult air = airOverAnsweringBlock(client, hit);
        if (air != hit) {
            return air;
        }
        return BODY.isHeld() ? hit : null;
    }

    /**
     * A held use whose ray meets a block that answers a right click (secret block, button, door, trapdoor, fence gate)
     * becomes a miss there: vanilla's {@code startUseItem} sends only the block click for it and the item never acts
     * (killmiss-1202: his Mines crypt node held Hyperion over a lever for 35 ticks, nine block clicks, "This lever has
     * already been used", no use_item). Returns {@code hit} itself when nothing needs changing. Shared with Auto Routes'
     * crypt and bat nodes.
     */
    public static HitResult airOverAnsweringBlock(Minecraft client, HitResult hit) {
        return HeldUseMiss.airOverAnsweringBlock(client, hit);
    }

    public static boolean answersRightClick(net.minecraft.world.level.block.state.BlockState st) {
        return HeldUseMiss.answersRightClick(st);
    }

    /**
     * Whether a run of Auto Clear holds back every automatic secret click (Secret Aura, the Secret Triggerbot): a run is
     * going and no Auto Routes route is running (killer560, 2026-10-20: "Secret clicks are for Auto Routes running a
     * route, or for Auto Secret"). A secret taken while it kills is one the route through that room then has to find
     * gone; under a route, {@code RouteExecutor.secretAuraMayClick} decides as always.
     */
    public static boolean holdsSecretClicks() {
        return running && !Activities.isRunning("autoroutes");
    }

    /** From {@code LiveMapPacketListenerMixin}, on the client thread, before vanilla applies the position. */
    public static void onServerPositionPacket() {
        Minecraft client = Minecraft.getInstance();
        posBeforePacket = client.player == null ? null : client.player.position();
        positionPackets++;
    }

    /**
     * A position packet he did not cause by the hop in flight is a server correction: say so, sound the alarm, and
     * plan again from wherever it put him. A trip's own packets are the Interactive Map runner's business (it checks
     * every landing itself); a packet that leaves him where he was is a rotation-only answer.
     */
    private static void checkPositionPackets(Minecraft client, LocalPlayer player) {
        // A correction during a trip is the Interactive Map runner's to judge: it reports it (chat line + alarm) and
        // plans the trip again from where he was put. Counted here too, so the run's "corrections N" is every one -
        // until 2026-10-07 these were missing from it (testkit 131-sim-auto-clear "correction" case).
        int executorCorrections = ClearExecutor.serverCorrections();
        if (executorCorrections != executorCorrectionsSeen) {
            int n = executorCorrections - executorCorrectionsSeen;
            executorCorrectionsSeen = executorCorrections;
            corrections += n;
            LOGGER.info("[AutoClear] server correction #{} during the trip ({}): the Interactive Map reported it and"
                    + " plans again from {} - carrying on", corrections, action, fmt(player.position()));
        }
        int packets = positionPackets;
        if (packets == positionPacketsSeen) {
            return;
        }
        positionPacketsSeen = packets;
        if (Activities.isRunning("mapwarps") || ClearExecutor.lastFastArrivalTick() == ClearExecutor.clientTick()) {
            // The trip's own landings, or a correction it judges itself (above). A trip that ended on its confirmed
            // landing THIS tick (finishArrivalEarly, asked by Auto Routes before this ran) is not busy any more, but the
            // packet just counted is still that landing, not a correction.
            return;
        }
        Vec3 at = player.position();
        Vec3 before = posBeforePacket;
        if (before != null && at.distanceTo(before) < 0.3) {
            return;
        }
        if (phase == Phase.HOP && hopStart != null && hopLook != null && onRay(hopStart, hopLook, at)) {
            hopLanded = true;
            return;
        }
        // acclears-1126 (his 11-26 Wizard clear, 01:01:42 and :44): an etherwarp onto a carpet lands him 1.05 above its
        // block, and a Hyperion cast in place (pitch 90) while he still falls is taken down to the floor by the Wither
        // Impact itself: (-120.50, 69.82) -> 69.00, two "corrections" a clear that replanned for nothing.
        if (phase == Phase.ATTACK && weaponNow == AutoClearConfig.Weapon.HYPERION
                && castOwnTeleport(castFrom, castLook, at, ClearExecutor.clientTick() - lastPressTick)) {
            castTeleports++;
            LOGGER.info("[AutoClear] position packet {} -> {} {} tick(s) after the cast: the Wither Impact's own teleport"
                    + " along its look, not a correction", before == null ? "?" : fmt(before), fmt(at),
                    ClearExecutor.clientTick() - lastPressTick);
            return;
        }
        if (castOwnTeleport(refusedFrom, refusedLook, at, ClearExecutor.clientTick() - refusedTick)) {
            refusedFrom = null;
            castTeleports++;
            planKey = Long.MIN_VALUE;
            LOGGER.info("[AutoClear] the refused Hyperion hop moved him after all, to {} - its own landing, not a correction", fmt(at));
            return;
        }
        boolean own = (phase == Phase.WALK || phase == Phase.IDLE)
                && com.killer560.hub.util.ServerCorrections.lastMoveOwn();
        if (own) {
            planCorrections = -1; // the plan in hand starts somewhere else now
            LOGGER.info("[AutoClear] position packet {} -> {} during {}: the last right click's own teleport, not a correction"
                    + " - replanning", before == null ? "?" : fmt(before), fmt(at), phase);
        } else {
            corrections++;
            say(ModChat.bad("Server correction"), ModChat.dim(String.format(Locale.US,
                    " (moved %.1f blocks) - carrying on from here", before == null ? 0.0 : at.distanceTo(before))));
            ModSounds.playCorrectionAlarm();
            LOGGER.info("[AutoClear] server correction #{}: {} -> {} during {} - replanning", corrections,
                    before == null ? "?" : fmt(before), fmt(at), phase);
        }
        releaseUse(client);
        abandonWalk((own ? "his right click moved him" : "server correction") + " - planning again from where it put him");
        phase = Phase.IDLE;
        planKey = Long.MIN_VALUE;
    }

    /** A position packet {@code ticksSince} ticks after a cast from {@code from} along {@code look} that put him at
     *  {@code at} is that Wither Impact's own teleport. */
    static boolean castOwnTeleport(Vec3 from, Vec3 look, Vec3 at, long ticksSince) {
        return from != null && look != null && ticksSince >= 0
                && ticksSince <= com.killer560.hub.util.PingTracker.answerTicks(CAST_TELEPORT_TICKS) && onRay(from, look, at);
    }

    /** Within 1.6 blocks of the dash line from {@code start} (two dashes long, for a second held use before landing). */
    private static boolean onRay(Vec3 start, Vec3 look, Vec3 at) {
        Vec3 rel = at.subtract(start);
        double along = rel.dot(look);
        if (along < -0.5 || along > WeaponReach.HYPERION_TELEPORT * 2 + 1.0) {
            return false;
        }
        Vec3 closest = start.add(look.scale(Math.max(0.0, along)));
        // Horizontal distance only: the feet land up to two blocks under the eye's line.
        double dx = at.x - closest.x;
        double dz = at.z - closest.z;
        return dx * dx + dz * dz <= 1.6 * 1.6;
    }

    /**
     * The room's known spawn spots (the Blood Rush table, bundled and learned), read once per room and frame; a spot a
     * seen mob has stood within 3 blocks of this room is spent (its mob is visible or dead), so only spots no mob has been
     * seen at yet weigh in the cast planner (a tie-break after live mobs, never a target of its own).
     */
    private static void noteSpawnSpots(Minecraft client, DungeonLayout layout, int room, List<Entity> mobs) {
        String name = layout.name(room);
        int[] cr = layout.clayRotation(room);
        String key = name == null || cr == null ? null : name + "@" + cr[0] + "," + cr[1] + "," + cr[2];
        if (key == null ? spotsKey != null : !key.equals(spotsKey)) {
            spotsKey = key;
            spotsSeen.clear();
            spotNearSince.clear();
            roomSpots = new java.util.ArrayList<>();
            List<AABB> boxes = key == null ? List.of() : com.killer560.hub.bloodrush.BloodRushData.worldBoxes(name,
                    new com.killer560.hub.autoroutes.RouteCoords.Frame(name, cr[0], cr[1], cr[2]));
            for (AABB box : boxes) {
                roomSpots.add(new Vec3((box.minX + box.maxX) / 2, box.minY, (box.minZ + box.maxZ) / 2));
            }
            resetRoomTargets(boxes);
            trackSpots(client.player.position());
        }
        spotsWaiting.clear();
        boolean made = roomMade(layout, room);
        for (Vec3 s : roomSpots) {
            if (spotsSeen.contains(s)) {
                continue;
            }
            for (Entity m : mobs) {
                if (m.position().distanceToSqr(s) <= 9.0) {
                    spotsSeen.add(s);
                    break;
                }
            }
            if (!spotsSeen.contains(s)) {
                checkEmptySpot(client, s, name, made);
            }
        }
    }

    /** A spawn spot this near him is in his client's entity range (mobs leave it alive at 48 blocks). */
    static final double SPOT_LOADED = 40.0;
    /** Since when (tick, lag mark) each spot of {@link #roomSpots} has been that near without a break. */
    private static final java.util.Map<Vec3, long[]> spotNearSince = new java.util.HashMap<>();
    /** Spots in range with nothing on them whose mob may still be on its way: worth no trip, but the room is not left yet. */
    private static final Set<Vec3> spotsWaiting = new HashSet<>();

    /** (One walked up to has been in the server's range since before it was this near.) */
    private static void trackSpots(Vec3 at) {
        for (Vec3 s : roomSpots) {
            if (at.distanceToSqr(s) > SPOT_LOADED * SPOT_LOADED) {
                spotNearSince.remove(s);
            } else if (!spotNearSince.containsKey(s)) {
                spotNearSince.put(s, hereSince.clone());
            }
        }
    }

    /** A spot in range with no living mob within 3 blocks: its mob is elsewhere (seen) or dead once it would have been sent. */
    private static void checkEmptySpot(Minecraft client, Vec3 s, String room, boolean made) {
        long[] near = spotNearSince.get(s);
        if (near == null || !client.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new AABB(s, s).inflate(3.0), e -> e != client.player && alive(e)
                        && !(e instanceof net.minecraft.world.entity.decoration.ArmorStand)).isEmpty()) {
            return;
        }
        if (!made || !sentSince(near)) {
            spotsWaiting.add(s);
            return;
        }
        spotsSeen.add(s);
        LOGGER.info("[AutoClear] {}: spawn spot {} has been in range for {} ticks with no mob on it - spent", room,
                BlockPos.containing(s).toShortString(), ClearExecutor.clientTick() - near[0]);
    }

    /**
     * The best single Wither Impact for {@code target} among the room's live mobs and unspent spawn spots, worked out
     * once per plan key (he, the target or its block moved).
     */
    private static WeaponReach.Cast bestCast(Minecraft client, LocalPlayer player, Vec3 feet, Entity target) {
        if (cachedCastDone) {
            return cachedCast;
        }
        cachedCastDone = true;
        List<AABB> boxes = new java.util.ArrayList<>(Math.min(64, roomMobs.size() + 1));
        int must = -1;
        for (Entity m : roomMobs) {
            if (boxes.size() == 64) {
                break;
            }
            if (alive(m)) {
                if (m == target) {
                    must = boxes.size();
                }
                boxes.add(m.getBoundingBox());
            }
        }
        if (must < 0) {
            must = boxes.size();
            boxes.add(target.getBoundingBox());
        }
        List<Vec3> spots = new java.util.ArrayList<>();
        for (Vec3 s : roomSpots) {
            if (!spotsSeen.contains(s)) {
                spots.add(s);
            }
        }
        WeaponReach.Cast best = WeaponReach.hyperionBest(client.level, player, feet, boxes, must, spots);
        if (best != null && WeaponReach.hyperionHits(feet, target.getBoundingBox())) {
            // In reach from here: the across cast only where it reaches every mob straight down does and more.
            WeaponReach.Cast here = WeaponReach.castFrom(null, feet, boxes, spots);
            if ((best.mask() & here.mask()) != here.mask() || best.mobs() <= here.mobs()) {
                best = null;
            }
        }
        cachedCast = best;
        return best;
    }

    /**
     * The sneak down while a hop flies, when an etherwarp (or a cast straight down) comes after its landing: the hop's use
     * already went with the eye the server heard before, and the trip then goes on the landing's tick, not two after.
     */
    private static void primeOverHop(Minecraft client) {
        if (!hopUseDue && hopLand != null && tripAfterHop(hopLand) && !com.killer560.hub.cheatutils.SecretAuraFeature.clickDue(client)
                && ClearExecutor.primeSneak()) {
            primedHopTicks++;
        }
    }

    /** No cast across follows a landing at {@code land}: the plan's next step is no cast, or no mob left is one hop off. */
    private static boolean tripAfterHop(Vec3 land) {
        if (activePlan != null && killStep != null) {
            List<KillPlanner.Step> st = activePlan.steps();
            return planAt + 1 >= st.size() || st.get(planAt + 1).kind() != KillPlanner.CAST;
        }
        double reach = WeaponReach.HYPERION_TELEPORT + WeaponReach.HYPERION_RADIUS;
        for (Entity e : roomMobs) {
            if (e.isAlive() && !WeaponReach.hyperionHits(land, e.getBoundingBox())
                    && e.getBoundingBox().distanceToSqr(land) <= reach * reach) {
                return false;
            }
        }
        return true;
    }

    /** Ticks a flying hop held the sneak down for the trip after its landing, ever - for the testkit. */
    private static int primedHopTicks = 0;

    public static int primedHopTicks() {
        return primedHopTicks;
    }

    /** Starts one Hyperion cast along {@code hop}, held until its landing is seen (Phase.HOP). */
    private static void castHop(Minecraft client, LocalPlayer player, Vec3 feet, WeaponReach.Aim hop, boolean across) {
        if (aimAndHold(client, player, AutoClearConfig.Weapon.HYPERION.itemId(), "Hyperion", hop, Phase.HOP)) {
            linkTicks = 0;
            linkFall = hop.expectFeet() == null ? 0 : Math.min(20, WeaponReach.fallTicks(client.level, player, hop.expectFeet()));
            hopTicks = 0;
            hopStart = feet;
            hopLook = TeleportUtils.getLook(hop.yaw(), hop.pitch());
            hopLand = hop.expectFeet();
            primeOverHop(client);
            hopLanded = false;
            hopRefused = false;
            if (across) {
                acrossCasts++;
            } else {
                hopCasts++;
            }
        }
    }

    private static List<Entity> starredIn(Minecraft client, DungeonLayout layout, int room) {
        List<Entity> out = new java.util.ArrayList<>();
        for (Entity mob : starredAndPrince(client, null)) {
            Vec3 stood = skippedIn.isEmpty() ? null : skippedIn.get(mob.getId());
            if (stood != null && stood.distanceToSqr(mob.position()) > 4.0) {
                skippedIn.remove(mob.getId());
                skippedMobs.remove(mob.getId());
            }
            if (skippedMobs.contains(mob.getId()) || doomed.containsKey(mob.getId())) {
                continue;
            }
            if (inRoom(layout, room, mob)) {
                out.add(mob);
            }
        }
        return out;
    }

    /** The room's plan: the standing blocks to take, in order, and which mob ids each reaches. */
    private static String coverKey = null;
    private static String coverIds = null;
    private static int coverAge = 0;
    private static final int COVER_REPLAN_TICKS = 10;
    private static List<BlockPos> coverSpots = List.of();
    private static List<Set<Integer>> coverMobs = List.of();
    /** Bumped whenever coverSpots/coverMobs change: the key of the caches that hold an index into them. */
    private static int coverGen = 0;
    /** Every candidate block of the last plan (as asLong), the mobs each reaches (bit j = coverAllMobIds[j]). */
    private static long[] coverAllKeys = new long[0];
    private static long[] coverAllMasks = new long[0];
    private static int[] coverAllMobIds = new int[0];
    /** Game-thread budget for the candidate scan and the plan together; what runs out is finished on the way-out pool. */
    static final long COVER_GAME_NANOS = 3_000_000L;
    static final long COVER_SCAN_NANOS = 1_500_000L;
    static final long COVER_REFINE_NANOS = 20_000_000L;
    /** An off-thread plan; keys/masks non-null when it scanned the candidates again (the game thread's scan was cut). */
    private record Refined(int gen, long[] keys, long[] masks, RepositionPlanner.Plan plan, int reachable, int nearest) {
    }
    private static volatile Refined refined = null;
    /** At most this many blocks are tried (nearest him first) for one that a single warp from here lands on. */
    static final int ONE_WARP_TRIES = 40;

    /**
     * A block that does the plan block's job - it reaches every live mob the plan block reaches - and that one warp from
     * where he stands lands on ({@link #warpsTo}); the nearest such of the plan's candidates, or {@code planned} itself
     * when it is one warp already or none is. The plan counts blocks and their straight distance; a block one warp away
     * is the cheaper of two that reach the same mobs (his study: in-room trips averaged 2.1 warps).
     */
    private static BlockPos preferOneWarp(Minecraft client, Vec3 feet, BlockPos planned, boolean quiet) {
        int at = coverAllIndex(planned);
        if (at < 0 || oneWarpTo(feet, planned)) {
            return planned;
        }
        long need = 0;
        for (int j = 0; j < coverAllMobIds.length; j++) {
            if ((coverAllMasks[at] & (1L << j)) != 0) {
                Entity e = client.level.getEntity(coverAllMobIds[j]);
                if (e != null && e.isAlive()) {
                    need |= 1L << j;
                }
            }
        }
        if (need == 0) {
            return planned;
        }
        int needs = Long.bitCount(need);
        long[] near = coverNearest(feet);
        int tried = 0;
        for (long n : near) {
            int i = (int) n;
            if (i == at || (coverAllMasks[i] & need) != need) {
                continue;
            }
            if (++tried > ONE_WARP_TRIES) {
                break;
            }
            BlockPos b = BlockPos.of(coverAllKeys[i]);
            if (TeleportUtils.standBlock(feet).equals(b)) {
                continue;
            }
            if (oneWarpTo(feet, b)) {
                if (!quiet) {
                    LOGGER.info("[AutoClear] trip: {} reaches the same {} mob(s) as the plan's {} and is one warp from here"
                            + " (the plan's block is not) - going there", b.toShortString(), needs, planned.toShortString());
                }
                return b;
            }
        }
        // None does the whole job in one warp: the one-warp block that does the most of it, the target among them - a
        // direct warp is half a searched trip in the sim (3 ticks against 6-8), so a second trip for what it leaves is
        // still the cheaper way when it leaves little.
        long targetBit = 0;
        for (int j = 0; j < coverAllMobIds.length && targetId >= 0; j++) {
            if (coverAllMobIds[j] == targetId) {
                targetBit = 1L << j;
            }
        }
        if ((need & targetBit) != 0 && needs > 1) {
            tried = 0;
            for (int got = needs; got * 2 >= needs; got--) {   // the most of it first
                for (long n : near) {
                    int i = (int) n;
                    if (i == at || (coverAllMasks[i] & targetBit) == 0 || Long.bitCount(coverAllMasks[i] & need) != got) {
                        continue;
                    }
                    if (++tried > ONE_WARP_TRIES) {
                        return planned;
                    }
                    BlockPos b = BlockPos.of(coverAllKeys[i]);
                    if (!TeleportUtils.standBlock(feet).equals(b) && oneWarpTo(feet, b)) {
                        if (!quiet) {
                            LOGGER.info("[AutoClear] trip: {} reaches {} of the plan block {}'s {} mob(s) (the target among"
                                    + " them) and is one warp from here - going there", b.toShortString(), got,
                                    planned.toShortString(), needs);
                        }
                        return b;
                    }
                }
            }
        }
        return planned;
    }

    /** {@link #coverNearest}'s answer, and the place and the candidates it is for. */
    private static long[] coverNear = new long[0];
    private static Vec3 coverNearFrom = null;
    private static long[] coverNearKeys = null;

    /** The plan's candidates nearest {@code feet} first, each its index into {@link #coverAllKeys} in the low half. */
    private static long[] coverNearest(Vec3 feet) {
        if (coverNearKeys != coverAllKeys || !feet.equals(coverNearFrom)) {
            coverNear = new long[coverAllKeys.length];
            for (int i = 0; i < coverNear.length; i++) {
                double d = Vec3.atCenterOf(BlockPos.of(coverAllKeys[i])).distanceToSqr(feet);
                coverNear[i] = (long) Float.floatToIntBits((float) d) << 32 | i;
            }
            java.util.Arrays.sort(coverNear);
            coverNearFrom = feet;
            coverNearKeys = coverAllKeys;
        }
        return coverNear;
    }

    /** {@link #oneWarpTo}'s answers from {@link #oneWarpFrom}: plan after plan asks for the same blocks while he stands there. */
    private static final it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap ONE_WARP =
            new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap();
    private static Vec3 oneWarpFrom = null;
    private static int oneWarpChanges = -1;

    /** Whether one warp from {@code feet} lands on {@code b} ({@link #warpsTo}), kept until he moves or a block changes. */
    private static boolean oneWarpTo(Vec3 feet, BlockPos b) {
        int changes = LevelEtherGrid.changes();
        if (changes != oneWarpChanges || !feet.equals(oneWarpFrom)) {
            ONE_WARP.clear();
            oneWarpFrom = feet;
            oneWarpChanges = changes;
        }
        return ONE_WARP.computeIfAbsent(b.asLong(), k -> warpsTo(feet, b) == 1);
    }

    private static int coverAllIndex(BlockPos b) {
        long k = b.asLong();
        for (int i = 0; i < coverAllKeys.length; i++) {
            if (coverAllKeys[i] == k) {
                return i;
            }
        }
        return -1;
    }

    /** Etherwarps toward mobs, ever (each is a reposition). */
    private static int repositions = 0;

    /** For the testkit: etherwarps toward mobs so far (only goes up). */
    public static int repositions() {
        return repositions;
    }

    /**
     * killer560, 2026-10-15: "For rooms that need repositioning make sure that it always chooses the repositioning path
     * that will require the least amount of total repositions in the room." The standing blocks around the room's starred
     * mobs, each with the mobs its weapon reaches from there, and the fewest of them that reach every mob
     * ({@link RepositionPlanner}). Planned again whenever a mob dies or moves a block.
     */
    private static void planRepositions(Minecraft client, Vec3 feet, List<Entity> mobs, AutoClearConfig.Weapon weapon,
                                        DungeonLayout layout, int room) {
        Refined r = refined;
        if (r != null) {
            refined = null;
            if (r.gen() == coverGen && r.plan() != null
                    && (r.keys() != null || r.plan().spots().length < coverSpots.size())) {
                if (r.keys() != null) {
                    coverAllKeys = r.keys();
                    coverAllMasks = r.masks();
                }
                takePlan(r.plan());
                LOGGER.info(String.format(Locale.US, "[AutoClear] reposition plan for %s finished off-thread: %d block(s)"
                                + " reach all %d reachable starred mob(s)%s (nearest mob first would take %d); %d candidate"
                                + " block(s): %s", roomName, coverSpots.size(), r.reachable(), r.plan().exact()
                                ? ", fewest proved" : "", r.nearest(), coverAllKeys.length,
                        describePlan(coverSpots, coverMobs)));
            }
        }
        List<Entity> list = mobs.size() > 63 ? mobs.subList(0, 63) : mobs;
        StringBuilder ids = new StringBuilder(weapon.name());
        StringBuilder key = new StringBuilder();
        for (Entity e : list) {
            ids.append('|').append(e.getId());
            key.append('|').append(e.blockPosition().asLong());
        }
        coverAge++;
        boolean sameMobs = ids.toString().equals(coverIds);
        // The same mobs where they were: nothing to plan. The same mobs moved: again at most every few ticks (walking
        // mobs move a block every few ticks, and the plan is a few thousand block reads).
        if (sameMobs && (key.toString().equals(coverKey) || coverAge < COVER_REPLAN_TICKS)) {
            return;
        }
        coverIds = ids.toString();
        coverKey = key.toString();
        coverAge = 0;
        long t0 = System.nanoTime();
        List<AABB> boxes = new java.util.ArrayList<>(list.size());
        for (Entity e : list) {
            boxes.add(e.getBoundingBox());
        }
        net.minecraft.world.level.Level level = client.level;
        double batRange = usefulBatRange();
        Cover cover = cover(level, boxes, weapon, layout, room, noExitStands, batRange, t0 + COVER_SCAN_NANOS);
        long[] keys = cover.keys();
        long[] covers = cover.covers();
        double[][] spots = cover.spots();
        double[] from = {feet.x, feet.y, feet.z};
        double[][] mobAt = new double[list.size()][];
        int[] mobIds = new int[list.size()];
        for (int j = 0; j < list.size(); j++) {
            mobAt[j] = new double[]{list.get(j).getX(), list.get(j).getY(), list.get(j).getZ()};
            mobIds[j] = list.get(j).getId();
        }
        coverAllKeys = keys;
        coverAllMasks = covers;
        coverAllMobIds = mobIds;
        long[] trimmed = cover.trimmed();
        int n = cover.reachable();
        RepositionPlanner.Plan plan = RepositionPlanner.plan(trimmed, n, spots, from,
                Math.max(300_000L, COVER_GAME_NANOS - (System.nanoTime() - t0)));
        takePlan(plan);
        int gen = coverGen;
        if (cover.partial()) {
            Set<BlockPos> noExit = new HashSet<>(noExitStands);
            ExitPool.POOL.execute(() -> {
                try {
                    Cover all = cover(level, boxes, weapon, layout, room, noExit, batRange, Long.MAX_VALUE);
                    refined = new Refined(gen, all.keys(), all.covers(), all.reachable() == 0 ? null
                            : RepositionPlanner.plan(all.trimmed(), all.reachable(), all.spots(), from, COVER_REFINE_NANOS),
                            all.reachable(), RepositionPlanner.nearestMobFirst(all.covers(), boxes.size(), all.spots(),
                                    mobAt, from));
                } catch (RuntimeException ex) {
                    LOGGER.warn("[AutoClear] reposition scan off-thread failed: {}", ex.toString());
                }
            });
        } else if (plan != null && !plan.exact()) {
            int nearest = RepositionPlanner.nearestMobFirst(covers, list.size(), spots, mobAt, from);
            ExitPool.POOL.execute(() -> refined = new Refined(gen, null, null,
                    RepositionPlanner.plan(trimmed, n, spots, from, COVER_REFINE_NANOS), n, nearest));
        }
        int old = RepositionPlanner.nearestMobFirst(covers, list.size(), spots, mobAt, from);
        LOGGER.info(String.format(Locale.US, "[AutoClear] reposition plan for %s: %d block(s) reach all %d reachable starred"
                        + " mob(s)%s (nearest mob first would take %d); %d candidate block(s)%s, %.1f ms: %s", roomName,
                coverSpots.size(), n, plan != null && plan.exact() ? ", fewest proved" : "", old, covers.length,
                cover.partial() ? " (scan cut; rest off-thread)" : "", (System.nanoTime() - t0) / 1e6,
                describePlan(coverSpots, coverMobs)));
    }

    /** Makes {@code plan} (indexes into coverAllKeys) the room's plan; a new generation either way. */
    private static void takePlan(RepositionPlanner.Plan plan) {
        List<BlockPos> order = new java.util.ArrayList<>();
        List<Set<Integer>> reach = new java.util.ArrayList<>();
        if (plan != null) {
            for (int i : plan.spots()) {
                order.add(BlockPos.of(coverAllKeys[i]));
                Set<Integer> mobIds = new HashSet<>();
                for (int j = 0; j < coverAllMobIds.length; j++) {
                    if ((coverAllMasks[i] & (1L << j)) != 0) {
                        mobIds.add(coverAllMobIds[j]);
                    }
                }
                reach.add(mobIds);
            }
        }
        coverSpots = order;
        coverMobs = reach;
        coverGen++;
    }

    /**
     * The standing blocks round {@code list}'s mobs that the weapon reaches at least one of them from, each with the mobs
     * it reaches ({@code covers}, bit j = mob j), their feet positions, and the masks renumbered over only the mobs some
     * block reaches ({@code trimmed}, {@code reachable} of them) - what {@link RepositionPlanner} plans over.
     */
    private record Cover(long[] keys, long[] covers, double[][] spots, long[] trimmed, int reachable, boolean partial) {
    }

    // ---- stand blocks within the bat's real reach (autoclear-speed-1020; his study: trips were planned only onto blocks
    // within 5 of a mob - the bat fired straight down - though a bat flies 24, so every reposition went onto a mob cluster
    // and each mob or two cost a trip of its own) ----

    /** How far round each mob the sceptre's stand blocks are looked for (horizontally), and the grid they are taken on. */
    static final int SCEPTRE_STAND_RADIUS = 18;
    static final int SCEPTRE_STAND_STEP = 3;

    /** The mobs of {@code list} the weapon reaches with his feet at {@code feet} (bit j = mob j). */
    private static long reachMask(net.minecraft.world.level.Level level, AutoClearConfig.Weapon weapon, Vec3 feet,
                                  List<AABB> list, double batRange) {
        long m = 0;
        for (int j = 0; j < list.size(); j++) {
            AABB box = list.get(j);
            boolean hit = weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE && level != null
                    ? WeaponReach.sceptreReachesFrom(level, feet, box, batRange) : reaches(weapon, feet, box);
            if (hit) {
                m |= 1L << j;
            }
        }
        return m;
    }

    /**
     * The sceptre's far stand blocks: on a {@link #SCEPTRE_STAND_STEP}-block grid up to {@link #SCEPTRE_STAND_RADIUS} round
     * each mob, inside the room, every block he can etherwarp onto between six under and four over the mob, each with the
     * mobs a straight bat from its standing eye reaches ({@link WeaponReach#sceptreReachesFrom}) - so the plan can take one
     * block that shoots across the room instead of a block beside each mob.
     */
    /** @return false when {@code deadline} cut the scan short */
    private static boolean sceptreStands(net.minecraft.world.level.Level level, List<AABB> list, DungeonLayout layout,
                                         int room, java.util.Map<Long, Long> masks, Set<BlockPos> noExit, double batRange,
                                         long deadline) {
        if (level == null) {
            return true;
        }
        Set<Long> columns = new HashSet<>();
        for (AABB mob : list) {
            int mx = Mth.floor((mob.minX + mob.maxX) / 2);
            int my = Mth.floor(mob.minY);
            int mz = Mth.floor((mob.minZ + mob.maxZ) / 2);
            // Snapped to the grid, so the columns round two mobs are the same columns.
            int x0 = Math.floorDiv(mx - SCEPTRE_STAND_RADIUS, SCEPTRE_STAND_STEP) * SCEPTRE_STAND_STEP;
            int z0 = Math.floorDiv(mz - SCEPTRE_STAND_RADIUS, SCEPTRE_STAND_STEP) * SCEPTRE_STAND_STEP;
            for (int x = x0; x <= mx + SCEPTRE_STAND_RADIUS; x += SCEPTRE_STAND_STEP) {
                for (int z = z0; z <= mz + SCEPTRE_STAND_RADIUS; z += SCEPTRE_STAND_STEP) {
                    if (System.nanoTime() > deadline) {
                        return false;
                    }
                    if (layout.roomAtWorld(x + 0.5, z + 0.5) != room) {
                        continue;
                    }
                    for (int y = my - 6; y <= my + 4; y++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        long k = pos.asLong();
                        if (masks.containsKey(k) || !columns.add(k)) {
                            continue;
                        }
                        if (!TeleportUtils.standable(pos) || noExit.contains(pos) || com.killer560.hub.crushers.CrusherField.inSweepOn(pos)) {
                            continue;
                        }
                        Vec3 feet = new Vec3(x + 0.5, y + 1.0, z + 0.5);
                        long m = reachMask(level, AutoClearConfig.Weapon.SPIRIT_SCEPTRE, feet, list, batRange);
                        if (m != 0) {
                            masks.put(k, m);
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Any thread: reads only {@code level}'s blocks and the given boxes. Past {@code deadline} the scan stops and the
     * result is {@code partial} (what was found so far).
     */
    private static Cover cover(net.minecraft.world.level.Level level, List<AABB> list, AutoClearConfig.Weapon weapon,
                               DungeonLayout layout, int room, Set<BlockPos> noExit, double batRange, long deadline) {
        java.util.Map<Long, Long> masks = new java.util.LinkedHashMap<>();
        boolean partial = false;
        for (int i = 0; i < list.size() && !partial; i++) {
            AABB box = list.get(i);
            BlockPos base = BlockPos.containing(box.getCenter());
            for (int dx = -5; dx <= 5 && !partial; dx++) {
                for (int dz = -5; dz <= 5 && !(partial = System.nanoTime() > deadline); dz++) {
                    // Every use is refused from inside a trap room or the Teleport Maze: no stand there.
                    if (layout != null && AutoClearUtils.refusesAbilities(layout,
                            layout.roomAtWorld(base.getX() + dx + 0.5, base.getZ() + dz + 0.5))) {
                        continue;
                    }
                    for (int dy = -5; dy <= 3; dy++) {
                        BlockPos pos = base.offset(dx, dy, dz);
                        long k = pos.asLong();
                        if (masks.containsKey(k)) {
                            continue;
                        }
                        Vec3 feet = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
                        if (!reaches(weapon, feet, box)) {
                            continue;
                        }
                        if (!TeleportUtils.standable(pos) || noExit.contains(pos) || com.killer560.hub.crushers.CrusherField.inSweepOn(pos)) {
                            masks.put(k, 0L);
                            continue;
                        }
                        masks.put(k, reachMask(level, weapon, feet, list, batRange));
                    }
                }
            }
        }
        if (!partial && weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE && layout != null && room >= 0) {
            partial = !sceptreStands(level, list, layout, room, masks, noExit, batRange, deadline);
        }
        int count = 0;
        for (long v : masks.values()) {
            count += v != 0 ? 1 : 0;
        }
        long[] keys = new long[count];
        long[] covers = new long[count];
        double[][] spots = new double[count][];
        int at = 0;
        for (java.util.Map.Entry<Long, Long> e : masks.entrySet()) {
            if (e.getValue() != 0) {
                BlockPos p = BlockPos.of(e.getKey());
                keys[at] = e.getKey();
                covers[at] = e.getValue();
                spots[at++] = new double[]{p.getX() + 0.5, p.getY() + 1.0, p.getZ() + 0.5};
            }
        }
        // Only the mobs some block reaches are planned for; the rest keep the per-mob search (and its skip).
        long reached = 0;
        for (long c : covers) {
            reached |= c;
        }
        int n = list.size();
        long all = n >= 63 ? -1L >>> 1 : (1L << n) - 1;
        long[] trimmed = covers.clone();
        if ((reached & all) != all) {
            int[] map = new int[n];
            int k = 0;
            for (int j = 0; j < n; j++) {
                map[j] = (reached & (1L << j)) != 0 ? k++ : -1;
            }
            for (int i = 0; i < covers.length; i++) {
                long m = 0;
                for (int j = 0; j < n; j++) {
                    if ((covers[i] & (1L << j)) != 0 && map[j] >= 0) {
                        m |= 1L << map[j];
                    }
                }
                trimmed[i] = m;
            }
            n = k;
        }
        return new Cover(keys, covers, spots, trimmed, n, partial);
    }

    /** Ticks a held use takes to kill once he stands where it reaches (the turn tick, then the use). */
    static final int ESTIMATE_USE_TICKS = 2;

    /** estimateClear's stand paths (x, y, z and the warps there) by weapon, room, his block and the mobs' blocks (the newest few). */
    private static final java.util.Map<String, double[][]> ESTIMATE_PATHS = new java.util.LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, double[][]> eldest) {
            return size() > 32;
        }
    };

    /**
     * Auto Secret's Fastest Total plan (killer560, 2026-10-19: "It doesn't need to clear a room first or secret it first;
     * it can do either"): about how long a clear of {@code room}'s starred mobs IN SIGHT takes from {@code from} - the
     * fewest standing blocks that reach them all (the cover the clear itself plans), nearest first, each an etherwarp
     * ({@link TripPrice}) and a use; one use and no move when {@code from} already reaches every one. Mobs no block
     * reaches are left out, as the clear's own
     * plan leaves them to the per-mob search.
     *
     * @return {ticks, end x, end y, end z, mobs}, or null when none of the room's starred mobs is in sight
     */
    public static double[] estimateClear(Vec3 from, String room) {
        double[][] path = estimatePath(from, room);
        if (path == null) {
            return null;
        }
        if (path.length == 0) {
            return new double[]{ESTIMATE_USE_TICKS, from.x, from.y, from.z, estimateMobs};
        }
        double ticks = 0;
        double[] at = {from.x, from.y, from.z};
        for (double[] s : path) {
            double d = Math.sqrt((s[0] - at[0]) * (s[0] - at[0]) + (s[1] - at[1]) * (s[1] - at[1])
                    + (s[2] - at[2]) * (s[2] - at[2]));
            ticks += TripPrice.guess((int) s[3], d) + ESTIMATE_USE_TICKS;
            at = s;
        }
        return new double[]{ticks, at[0], at[1], at[2], estimateMobs};
    }

    /** The mobs {@link #estimatePath} last counted. */
    private static int estimateMobs;

    /** {@link #estimateClear}'s stands, {x, y, z, warps} each: none when {@code from} reaches every mob, null for no answer. */
    private static double[][] estimatePath(Vec3 from, String room) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || from == null || room == null) {
            return null;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int id = AutoClearTargets.roomByName(layout, room);
        if (id < 0) {
            return null;
        }
        List<Entity> mobs = new java.util.ArrayList<>();
        for (Entity mob : MobEspFeature.starredMobs(client)) {
            if (layout.roomAtWorld(mob.getX(), mob.getZ()) == id && mob.isAlive()) {
                mobs.add(mob);
            }
        }
        if (mobs.isEmpty()) {
            return null;
        }
        List<Entity> list = mobs.size() > 63 ? mobs.subList(0, 63) : mobs;
        AutoClearConfig.Weapon weapon = weaponNow;
        estimateMobs = list.size();
        boolean all = true;
        for (Entity e : list) {
            all &= reaches(weapon, from, e.getBoundingBox());
        }
        if (all) {
            return new double[0][];
        }
        StringBuilder key = new StringBuilder(weapon.name()).append('|').append(room).append('|')
                .append(BlockPos.containing(from).asLong());
        for (Entity e : list) {
            key.append('|').append(e.blockPosition().asLong());
        }
        double[][] path = ESTIMATE_PATHS.get(key.toString());
        if (path == null) {
            List<AABB> boxes = new java.util.ArrayList<>(list.size());
            for (Entity e : list) {
                boxes.add(e.getBoundingBox());
            }
            Cover cover = cover(client.level, boxes, weapon, layout, -1, noExitStands, usefulBatRange(), Long.MAX_VALUE);
            RepositionPlanner.Plan plan = cover.reachable() == 0 ? null : RepositionPlanner.plan(cover.trimmed(),
                    cover.reachable(), cover.spots(), new double[]{from.x, from.y, from.z}, 3_000_000L);
            path = new double[plan == null ? 0 : plan.spots().length][];
            Vec3 at = from;
            for (int k = 0; k < path.length; k++) {
                double[] s = cover.spots()[plan.spots()[k]];
                path[k] = new double[]{s[0], s[1], s[2], warpsTo(at, BlockPos.containing(s[0], s[1] - 1, s[2]))};
                at = new Vec3(s[0], s[1], s[2]);
            }
            ESTIMATE_PATHS.put(key.toString(), path);
        }
        return path.length == 0 ? null : path;
    }

    /** Ticks guessed for clearing a room whose starred mobs are not in sight yet (acquiz2-1118: Slime took 98, Multicolored 25). */
    public static final int UNSEEN_CLEAR_TICKS = 60;

    /**
     * {@link #estimateClear}, or for a room whose mobs are not in sight (the far rooms a Quiz gap is spent on, acquiz2-1118)
     * the trip to its middle plus {@link #UNSEEN_CLEAR_TICKS}, ending there; null only for an unknown room.
     */
    public static double[] estimateClearOrGuess(Vec3 from, String room, DungeonLayout layout) {
        double[] e = estimateClear(from, room);
        int id = AutoClearTargets.roomByName(layout, room);
        if (e != null || id < 0 || layout.tiles(id).length == 0) {
            return e;
        }
        BlockPos c = DungeonLayout.cellCenter(layout.tiles(id)[0]);
        Vec3 mid = new Vec3(c.getX() + 0.5, from.y, c.getZ() + 0.5);
        return new double[]{etherTicks(from, mid) + UNSEEN_CLEAR_TICKS, mid.x, mid.y, mid.z, 0};
    }

    /** An etherwarp trip's ticks between two points by their distance, as trips between rooms go (0 within a block and a half). */
    public static double etherTicks(Vec3 a, Vec3 b) {
        double d = a.distanceTo(b);
        return d < 1.5 ? 0 : TripPrice.away(TripPrice.awayWarps(d), 0);
    }

    // ---- the room's kill plan (ackilllogic-1122, KillPlanner): in-place casts, casts across and etherwarps as one
    // sequence of the fewest ticks, planned off the render thread over the room's known spawn spots ----

    /** Yaw and pitch offsets tried, in order, for a planned cast from a spot a little off the planned one. */
    private static final float[][] PLAN_CAST_NUDGES = {{0f, 0f}, {3f, 0f}, {-3f, 0f}, {0f, 4f}, {0f, -4f}, {6f, 0f},
            {-6f, 0f}, {3f, 4f}, {-3f, 4f}};
    /** At most this many targets a room (the plan's masks are longs). */
    private static final int MAX_TARGETS = 63;
    /**
     * The room's targets, whose bits every plan mask uses: first one per known spawn spot (BloodRushData.worldBoxes), then
     * any mob seen off every spot. A mob takes the target of the free spot box it stands in (1.5 blocks of slack) the first
     * time it is seen and keeps it, so a sighting on a known spot changes no plan and a death only clears a bit. Reset on
     * a new room, rotation or run.
     */
    private static final AABB[] targetZone = new AABB[MAX_TARGETS];
    /** Where the target's mob stands (last seen), or a mob-sized box on the spot's floor while none has been seen. */
    private static final AABB[] targetBox = new AABB[MAX_TARGETS];
    private static final double[] spotX = new double[MAX_TARGETS];
    private static final double[] spotY = new double[MAX_TARGETS];
    private static final double[] spotZ = new double[MAX_TARGETS];
    /** The entity id that took the target, 0 while none has. */
    private static final int[] targetMob = new int[MAX_TARGETS];
    private static int targetCount = 0;
    /** Bumped on every reset: a plan made for an earlier room never matches. */
    private static int targetsRoom = 0;
    /** A spot this far from his eyes may hold a mob his client has not loaded: it counts as alive until seen. */
    static final double SPOT_UNLOADED = 64.0;
    /** The plan being followed and its next step; null when the old per-mob choice decides. */
    private static KillPlanner.Plan activePlan = null;
    private static KillPlanner.Plan lastTaken = null;
    private static int planAt = 0;
    /** The plan step for this decision, null when the old per-mob choice decides. */
    private static KillPlanner.Step killStep = null;
    /** The targets the step (or, for a trip, the cast after it) kills: the mob aimed at is one of them. */
    private static long killTargets = 0;
    /** The stand a planned trip goes to, for this attack() call. */
    private static BlockPos killStand = null;
    /** The last state a plan was asked for: never asked twice, never waited for. */
    private static long askKey = 0;
    private static Vec3 askFeet = null;
    private static long askAlive = 0;
    private static long askTick = Long.MIN_VALUE / 2;
    /** A plan asked for where a move will end stands for any state there within this many ticks. */
    private static final int ASK_FRESH_TICKS = 40;
    private static long killPlanLogged = -1;
    /** {@link #corrections} when the plan being followed was taken: more since then means the server moved him. */
    private static int planCorrections = 0;
    /** Plans asked for in this room because the server moved him off one (at most {@link #PLAN_KEEPS}), and the next ask is one. */
    private static int planKeeps = 0;
    private static boolean keepNextAsk = false;
    private static final int PLAN_KEEPS = 3;
    /** The job of that ask (-1 none), the tick it was asked, and how long the old choice waits for it. */
    private static long keepJob = -1;
    private static long keepAskTick = 0;
    private static final int KEEP_WAIT_TICKS = 2;
    /** Casts and trips sent from a room plan, ever. */
    private static int killPlanMoves = 0;

    /** For the testkit: moves (casts across, trips) Auto Clear took from a room's kill plan so far (only goes up). */
    public static int killPlanMoves() {
        return killPlanMoves;
    }

    private static void resetRoomTargets(List<AABB> spots) {
        targetCount = 0;
        for (AABB b : spots) {
            if (targetCount == MAX_TARGETS) {
                break;
            }
            double x = (b.minX + b.maxX) / 2;
            double z = (b.minZ + b.maxZ) / 2;
            targetZone[targetCount] = b.inflate(1.5);
            targetBox[targetCount] = new AABB(x - 0.3, b.minY, z - 0.3, x + 0.3, b.minY + 1.95, z + 0.3);
            spotX[targetCount] = x;
            spotY[targetCount] = b.minY;
            spotZ[targetCount] = z;
            targetMob[targetCount++] = 0;
        }
        targetsRoom++;
        spawnJob = -1;
        activePlan = null;
        killStep = null;
        askKey = 0;
        askFeet = null;
        planKeeps = 0;
        keepNextAsk = false;
        keepJob = -1;
        KillPlanner.reset();
    }

    /** The target {@code e} took (it takes one the first time it is seen), or -1 when the room has no room for it. */
    private static int targetOf(Entity e) {
        int id = e.getId();
        for (int i = 0; i < targetCount; i++) {
            if (targetMob[i] == id) {
                return i;
            }
        }
        for (int i = 0; i < targetCount; i++) {
            if (targetMob[i] == 0 && targetZone[i] != null && targetZone[i].contains(e.getX(), e.getY(), e.getZ())) {
                targetMob[i] = id;
                return i;
            }
        }
        if (targetCount == MAX_TARGETS) {
            return -1;
        }
        targetZone[targetCount] = null;
        targetMob[targetCount] = id;
        return targetCount++;
    }

    /** Bit i set when target i's mob is alive here now, or target i is a spot too far off for its mob to be loaded yet. */
    private static long aliveTargets(LocalPlayer player) {
        long m = 0;
        for (Entity e : roomMobs) {
            int i = targetOf(e);
            if (i >= 0) {
                m |= 1L << i;
                targetBox[i] = e.getBoundingBox();
            }
        }
        double ex = player.getX();
        double ey = player.getEyeY();
        double ez = player.getZ();
        for (int i = 0; i < targetCount; i++) {
            if (targetMob[i] == 0 && targetZone[i] != null) {
                double dx = spotX[i] - ex;
                double dy = spotY[i] - ey;
                double dz = spotZ[i] - ez;
                if (dx * dx + dy * dy + dz * dz > SPOT_UNLOADED * SPOT_UNLOADED) {
                    m |= 1L << i;
                }
            }
        }
        return m;
    }

    /** A distance inside each distBand, for the planner's trip table. */
    private static final double[] BAND_BLOCKS = {4, 12, 22, 40};

    private static long stepKills(List<KillPlanner.Step> steps, int i) {
        KillPlanner.Step s = steps.get(i);
        return s.kind() == KillPlanner.ETHER && i + 1 < steps.size() ? steps.get(i + 1).kills() : s.kills();
    }

    /**
     * The step of the room plan he is following, or of the newest plan when it starts where he stands with no target
     * alive that it did not plan for; null when the old per-mob choice decides (a plan for this state is then asked
     * for, once, and never waited for). Steps whose targets are all dead already are passed over; standing anywhere but
     * where the next step starts leaves the plan for the rest of it.
     */
    private static KillPlanner.Step killStepNow(Minecraft client, LocalPlayer player, AutoClearConfig cfg) {
        return killStepAt(client, player, cfg, player.position(), player.onGround());
    }

    /** {@link #killStepNow} as from {@code feet}: where he stands, or the landing he is in flight to. */
    private static KillPlanner.Step killStepAt(Minecraft client, LocalPlayer player, AutoClearConfig cfg, Vec3 feet,
                                               boolean stands) {
        if (roomMobs.isEmpty() || client.level == null) {
            return null;
        }
        long alive = aliveTargets(player);
        KillPlanner.Plan p = KillPlanner.latest();
        if (activePlan == null && p != null && p != lastTaken && p.room() == targetsRoom
                && (alive & ~p.alive0()) == 0 && startsHere(feet, stands, p.start(), 2.25)) {
            if (p.steps().isEmpty()) {
                if (p.job() != killPlanLogged) {
                    killPlanLogged = p.job();
                    LOGGER.info("[AutoClear] kill plan for {}: the old choice (~{} ticks) kept - no sequence beats it by {}"
                            + " ({} node(s), {} ms)", roomName, p.oldTicks(), KillPlanner.margin(p.oldTicks()), p.nodes(),
                            String.format(Locale.US, "%.1f", p.ms()));
                }
            } else {
                activePlan = p;
                lastTaken = p;
                planAt = 0;
                planCorrections = corrections;
                logKillPlan(p);
            }
        }
        if (activePlan != null) {
            List<KillPlanner.Step> st = activePlan.steps();
            while (planAt < st.size() && (stepKills(st, planAt) & alive) == 0) {
                planAt += st.get(planAt).kind() == KillPlanner.ETHER ? 2 : 1;
            }
            // An etherwarp step goes from anywhere near its start at about the same price (k10: Golden Oasis left its
            // plan three times at 1.6-1.8 blocks); a cast needs its start, and the nudged looks check its landing anyway.
            if (planAt < st.size() && startsHere(feet, stands, st.get(planAt).from(),
                    st.get(planAt).kind() == KillPlanner.ETHER ? 9.0 : 2.25)) {
                killTargets = stepKills(st, planAt);
                return st.get(planAt);
            }
            if (planAt < st.size()) {
                LOGGER.info(String.format(Locale.US, "[AutoClear] left the kill plan for %s at step %d of %d: %.1f blocks"
                        + " from where it starts - %s", roomName, planAt + 1, st.size(),
                        Math.sqrt(st.get(planAt).from().distanceToSqr(feet)), leavePlan()));
            }
            activePlan = null;
        }
        askPlan(client, player, cfg, feet, alive);
        return null;
    }

    /** Within {@code reachSq} of a plan's or a step's start; off the ground only level distance counts, since he falls away
     *  from the start of a trip and down onto the start of a cast. */
    private static boolean startsHere(Vec3 feet, boolean stands, Vec3 start, double reachSq) {
        return (stands ? start : new Vec3(start.x, feet.y, start.z)).distanceToSqr(feet) < reachSq;
    }

    /**
     * The plan being left: when the server moved him since it was taken (his own click, a correction), the next plan is
     * asked from where he stands with no margin to win and waited for a tick or two, at most {@link #PLAN_KEEPS} times a
     * room; otherwise, or after that, the old choice goes on. Returns the log's ending.
     */
    private static String leavePlan() {
        if (corrections == planCorrections || planKeeps >= PLAN_KEEPS) {
            return "the old choice goes on";
        }
        planKeeps++;
        keepNextAsk = true;
        return "the server moved him, so it is planned again from here (" + planKeeps + " of " + PLAN_KEEPS + ")";
    }

    /**
     * Asks the planner for the room from {@code feet} with {@code alive} alive, unless that state, or a state there with
     * every one of these alive, was asked for lately: called where a move of the old choice will end as it starts, so the
     * plan is there when he lands.
     */
    private static void askPlan(Minecraft client, LocalPlayer player, AutoClearConfig cfg, Vec3 feet, long alive) {
        if (alive == 0 || client.level == null) {
            return;
        }
        long key = KillPlanner.posKey(feet) * 31 + alive * 17 + targetsRoom;
        long now = ClearExecutor.clientTick();
        boolean keep = keepNextAsk;
        keepNextAsk = false;
        if (!keep && (key == askKey || askFeet != null && now - askTick < ASK_FRESH_TICKS && askFeet.distanceToSqr(feet) < 2.25
                && (alive & ~askAlive) == 0)) {
            return;
        }
        askKey = key;
        askFeet = feet;
        askAlive = alive;
        askTick = now;
        int[] trip = new int[8 * 4];
        for (int w = 1; w < 8; w++) {
            for (int b = 0; b < 4; b++) {
                trip[w * 4 + b] = TripPrice.guess(w, BAND_BLOCKS[b]);
            }
        }
        boolean casts = cfg.isHyperionHops() && hopsOffFor < 0
                && ItemIdentity.findHotbarSlot(player, AutoClearConfig.Weapon.HYPERION.itemId()) >= 0;
        // Never a stand no trip landed on earlier in this room (the old trip skips those, or walks).
        long[] noLand = new long[noLandStands.size() + noExitStands.size()];
        int n = 0;
        for (BlockPos b : noLandStands) {
            noLand[n++] = b.asLong();
        }
        for (BlockPos b : noExitStands) {
            noLand[n++] = b.asLong();
        }
        long job = KillPlanner.submit(targetsRoom, java.util.Arrays.copyOf(targetBox, targetCount), alive, feet, noLand,
                trip, (int) Math.round(1 + linkMean), HYPERION_KILL_TICKS, ESTIMATE_USE_TICKS, casts, keep, client.level,
                player, roomName);
        if (keep) {
            keepJob = job;
            keepAskTick = now;
        }
    }

    /**
     * Whether the old choice waits this tick for the plan asked from where the server put him ({@link #leavePlan}):
     * until that plan is in, at most {@link #KEEP_WAIT_TICKS} ticks; nothing is sent meanwhile.
     */
    private static boolean waitingForKeptPlan() {
        if (keepJob < 0) {
            return false;
        }
        KillPlanner.Plan p = KillPlanner.latest();
        if (p != null && p.job() >= keepJob || ClearExecutor.clientTick() - keepAskTick >= KEEP_WAIT_TICKS) {
            keepJob = -1;
            return false;
        }
        return true;
    }

    /** {@link #askPlan} for where a cast of the old choice lands, its blast's targets dead. */
    private static void askAfterCast(Minecraft client, LocalPlayer player, AutoClearConfig cfg, Vec3 land) {
        if (weaponNow != AutoClearConfig.Weapon.HYPERION || land == null) {
            return;
        }
        long alive = aliveTargets(player);
        for (int i = 0; i < targetCount; i++) {
            if (WeaponReach.hyperionHits(land, targetBox[i])) {
                alive &= ~(1L << i);
            }
        }
        askPlan(client, player, cfg, land, alive);
    }

    /** The nearest live mob of the room whose target the plan step kills, or null. */
    private static Entity killTarget(Minecraft client, LocalPlayer player) {
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : roomMobs) {
            int i = targetOf(e);
            if (i >= 0 && (killTargets & (1L << i)) != 0 && e.isAlive()) {
                double d = e.distanceToSqr(player);
                if (d < bestD) {
                    bestD = d;
                    best = e;
                }
            }
        }
        return best;
    }

    /** Whether a blast with his feet at {@code land} still reaches at least one live mob of {@code kills}. */
    private static boolean killsStillAt(Minecraft client, Vec3 land, long kills) {
        for (Entity e : roomMobs) {
            int i = targetOf(e);
            if (i >= 0 && (kills & (1L << i)) != 0 && e.isAlive() && WeaponReach.hyperionHits(land, e.getBoundingBox())) {
                return true;
            }
        }
        return false;
    }

    private static void logKillPlan(KillPlanner.Plan plan) {
        List<String> parts = new java.util.ArrayList<>();
        for (KillPlanner.Step s : plan.steps()) {
            parts.add(s.describe());
        }
        LOGGER.info(String.format(Locale.US, "[AutoClear] kill plan for %s: %d step(s) ~%d ticks vs the old choice ~%d, %d"
                        + " node(s), %d fan(s), %.1f ms: %s", roomName, plan.steps().size(), plan.ticks(), plan.oldTicks(),
                plan.nodes(), plan.fans(), plan.ms(), String.join(", ", parts)));
    }

    private static String describePlan(List<BlockPos> order, List<Set<Integer>> reach) {
        List<String> parts = new java.util.ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            parts.add(order.get(i).toShortString() + " x" + reach.get(i).size());
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /** The middle of the block, where every plan counts him standing, when he is within a quarter block of it (a walk ends a little off). */
    private static Vec3 standing(Vec3 feet) {
        Vec3 mid = new Vec3(Math.floor(feet.x) + 0.5, feet.y, Math.floor(feet.z) + 0.5);
        return feet.distanceToSqr(mid) < 0.0625 ? mid : feet;
    }

    private static boolean reaches(AutoClearConfig.Weapon weapon, Vec3 feet, AABB mob) {
        return weapon == AutoClearConfig.Weapon.HYPERION ? WeaponReach.hyperionHits(feet, mob)
                : WeaponReach.sceptreHits(feet, mob);
    }

    /** The plan's first block that reaches {@code mob}, or null. */
    private static BlockPos coverSpotFor(Entity mob) {
        if (nextBlockPlan == coverGen && nextBlockAnswer < coverSpots.size()
                && coverMobs.get(nextBlockAnswer).contains(mob.getId())) {
            return coverSpots.get(nextBlockAnswer);   // the block nextPlanBlock chose for this mob
        }
        for (int i = 0; i < coverSpots.size(); i++) {
            if (coverMobs.get(i).contains(mob.getId())) {
                return coverSpots.get(i);
            }
        }
        return null;
    }

    /**
     * Whether a Hyperion hop does what the plan's block for {@code target} does: the chain's last landing (the hop itself
     * for one) reaches, with the blast, every live mob that block reaches. Always true when that block reaches the target
     * alone. A chain of 2+ was always refused before acwalk-vs-hype-1126 (its landing was never checked), so a room entry
     * etherwarped to the plan block and cast where two hops' blast already reached the same mobs.
     */
    private static boolean hopKeepsPlan(Minecraft client, WeaponReach.Aim hop, Entity target) {
        return landingKeepsPlan(client, cachedHops == 1 ? hop.expectFeet() : cachedHopEnd, target);
    }

    /** Whether a cast landing at {@code feet} (null: unknown) reaches every live mob the plan's block for target reaches. */
    private static boolean landingKeepsPlan(Minecraft client, Vec3 feet, Entity target) {
        for (int i = 0; i < coverSpots.size(); i++) {
            Set<Integer> ids = coverMobs.get(i);
            if (!ids.contains(target.getId())) {
                continue;
            }
            if (ids.size() <= 1) {
                return true;
            }
            if (feet == null) {
                return false;
            }
            for (int id : ids) {
                Entity e = client.level.getEntity(id);
                if (alive(e) && !WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                    return false;
                }
            }
            return true;
        }
        return true;
    }


    /** How many mobs the plan's block for {@code mob} reaches (0 when it has none). */
    private static int coverCountFor(Entity mob) {
        for (int i = 0; i < coverSpots.size(); i++) {
            if (coverMobs.get(i).contains(mob.getId())) {
                return coverMobs.get(i).size();
            }
        }
        return 0;
    }

    /**
     * The mob to go for: one the Hyperion's blast reaches from where he stands (no move at all), else one the plan's
     * first block reaches (that block is the next reposition), else the nearest.
     */
    private static Entity pickTarget(LocalPlayer player, List<Entity> mobs, AutoClearConfig.Weapon weapon) {
        if (weapon == AutoClearConfig.Weapon.HYPERION) {
            List<Entity> now = new java.util.ArrayList<>();
            for (Entity e : mobs) {
                if (WeaponReach.hyperionHits(player.position(), e.getBoundingBox())) {
                    now.add(e);
                }
            }
            if (!now.isEmpty()) {
                return nearest(player, now);
            }
        }
        if (weapon == AutoClearConfig.Weapon.SPIRIT_SCEPTRE && player.level() != null) {
            // Every mob a bat from here reaches first: no trip at all for those (a turn and a use each), and the room's
            // plan for the rest is made again without them.
            List<Entity> now = new java.util.ArrayList<>();
            for (Entity e : mobs) {
                if (WeaponReach.sceptreReachesFrom(player.level(), player.position(), e.getBoundingBox(), usefulBatRange())) {
                    now.add(e);
                }
            }
            if (!now.isEmpty()) {
                return nearest(player, now);
            }
        }
        if (!coverSpots.isEmpty()) {
            List<Entity> reached = new java.util.ArrayList<>();
            int next = nextPlanBlock(player);
            for (Entity e : mobs) {
                if (coverMobs.get(next).contains(e.getId())) {
                    reached.add(e);
                }
            }
            if (!reached.isEmpty()) {
                return nearest(player, reached);
            }
        }
        return nearest(player, mobs);
    }

    /** {@link #nextPlanBlock}'s answer for one block of his and one plan. */
    private static long nextBlockKey = Long.MIN_VALUE;
    private static int nextBlockPlan = -1;
    private static int nextBlockAnswer = 0;

    /**
     * Which of the room plan's blocks to go to next (autoclear-speed-1020, his study: "prefer the mob the next trip reaches
     * with the fewest warps, not the nearest"): the one the fewest warps from here reach ({@link #warpsTo}, a block that
     * does its job one warp away counting for it), the plan's nearest-first order breaking ties. Worked out once per block
     * of his and plan.
     */
    private static int nextPlanBlock(LocalPlayer player) {
        long here = BlockPos.containing(player.position()).asLong();
        if (here == nextBlockKey && nextBlockPlan == coverGen && nextBlockAnswer < coverSpots.size()) {
            return nextBlockAnswer;
        }
        nextBlockKey = here;
        nextBlockPlan = coverGen;
        int best = 0;
        int bestWarps = Integer.MAX_VALUE;
        Minecraft client = Minecraft.getInstance();
        for (int i = 0; i < coverSpots.size() && bestWarps > 1; i++) {
            BlockPos b = coverSpots.get(i);
            int w = warpsTo(player.position(), b);
            if (w > 1 && preferOneWarp(client, player.position(), b, true) != b) {
                w = 1;
            }
            if (w < bestWarps) {
                bestWarps = w;
                best = i;
            }
        }
        if (best != 0) {
            LOGGER.info("[AutoClear] next block: {} ({} warp(s) from here) before the plan's nearest {}",
                    coverSpots.get(best).toShortString(), bestWarps, coverSpots.get(0).toShortString());
        }
        nextBlockAnswer = best;
        return best;
    }

    private static Entity nearest(LocalPlayer player, List<Entity> mobs) {
        Entity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : mobs) {
            double d = e.distanceToSqr(player);
            if (e.getId() == targetId) {
                d *= 0.5;   // stick with the current target unless another is much closer
            }
            if (d < bestD) {
                bestD = d;
                best = e;
            }
        }
        return best;
    }

    // Movement keys only (killer560, 2026-11-01): the attack key stopped it until then.
    private static final String[] KEY_NAMES = {"forward", "back", "left", "right", "jump"};

    private static KeyMapping[] watchedKeys(Minecraft client) {
        var o = client.options;
        return new KeyMapping[]{o.keyUp, o.keyDown, o.keyLeft, o.keyRight, o.keyJump};
    }

    /** The name of a movement/jump/attack key pressed since the last tick (not one held since the start), or null. */
    private static String userInput(Minecraft client) {
        KeyMapping[] keys = watchedKeys(client);
        String pressed = null;
        boolean screen = com.killer560.hub.util.ModScreens.takesKeys(client);
        for (int i = 0; i < keys.length; i++) {
            // Auto Teleport Maze going on under this run (a late teleport) holds the keys itself: only his real press counts.
            boolean down = keys[i].isDown() && (!com.killer560.hub.autopuzzles.AutoTeleportMaze.drives()
                    || com.killer560.hub.autopuzzles.AutoPuzzleUtil.held(client, keys[i]));
            if (down && !wasDown[i] && !screen && pressed == null) {
                pressed = KEY_NAMES[i];
            }
            wasDown[i] = down;
        }
        return pressed;
    }

    private static void say(net.minecraft.network.chat.Component... parts) {
        ModChat.send(CHAT, parts);
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.US, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    // =========================================================================================== status (tests, HUD)

    /** One line of what it is doing, for the HUD and the testkit. */
    public static String status() {
        if (!running) {
            return lastReason == null ? "idle" : "idle - last: " + lastReason;
        }
        return (singleRoom != null ? "room " + singleRoom : AutoClearConfig.getInstance().getMode().label())
                + " | " + (roomName == null ? "-" : roomName)
                + (targetName.isEmpty() ? "" : " | " + targetName) + " | " + action;
    }

    /**
     * The floor as Auto Clear reads it, one line a room: {@code name|type|mob|cleared|rush|x|z} (mob/cleared/rush are 1
     * or 0; rush = on the Blood Rush Split path; x/z the center of the room's first tile). For the testkit and for
     * checking the mode's reading of a floor by hand. Client thread.
     */
    public static List<String> floorReport() {
        DungeonLayout layout = DungeonLayout.capture();
        List<Integer> rush = AutoClearTargets.bloodRushRooms(layout);
        List<String> out = new java.util.ArrayList<>();
        for (int r = 0; r < layout.roomCount(); r++) {
            var entry = layout.entry(r);
            BlockPos c = DungeonLayout.cellCenter(layout.tiles(r)[0]);
            out.add(layout.name(r) + "|" + (entry == null ? "?" : entry.type) + "|"
                    + (AutoClearTargets.isMobRoom(layout, r) ? 1 : 0) + "|" + (AutoClearTargets.isCleared(layout, r) ? 1 : 0)
                    + "|" + (rush != null && rush.contains(r) ? 1 : 0) + "|" + c.getX() + "|" + c.getZ());
        }
        return out;
    }

    // ---- read by the shared status HUD (autosecret.AutoStatusHud, killer560 2026-10-15: "make it the same hud for all
    // the auto clears") - Auto Clear has no HUD of its own any more ----

    /** The room it is clearing or heading for, or null. */
    public static String hudRoom() {
        return running ? (roomName != null ? roomName : singleRoom) : null;
    }

    /** What it is doing, as the long line the log and the testkit read ({@link #status()} has the same words). */
    public static String hudAction() {
        return action;
    }

    /** Trips to the current room that failed so far (a retry is under way when this is above 0). */
    public static int hudPathFailures() {
        return pathFailures;
    }

    /** True while a run started by him (the Clear Toggle Key) owns it, rather than one room handed over by Auto Secret. */
    public static boolean isStandaloneRun() {
        return running && singleRoom == null;
    }

    /** Why the last run he started himself ended, while that was under 6 s ago; else null. */
    public static String hudLastEnd() {
        return lastReason != null && lastReasonStandalone && System.currentTimeMillis() - lastReasonMs < 6000L
                ? lastReason : null;
    }

    /** {@link System#currentTimeMillis()} of the last run end, so a reader can tell a new end from an old one. */
    public static long hudLastEndMs() {
        return lastReasonMs;
    }

    /** Mob rooms on the map that are not cleared yet (the Clear column's "rooms left"). Client thread; not per frame. */
    public static int mobRoomsLeft() {
        DungeonLayout layout = DungeonLayout.capture();
        int left = 0;
        for (int r = 0; r < layout.roomCount(); r++) {
            if (AutoClearTargets.isMobRoom(layout, r) && !AutoClearTargets.isCleared(layout, r)) {
                left++;
            }
        }
        return left;
    }
}
