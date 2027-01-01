package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.AutoClearFeature;
import com.killer560.hub.autopuzzles.AutoPuzzlesConfig;
import com.killer560.hub.autopuzzles.AutoWater;
import com.killer560.hub.autoroutes.AutoRoutesConfig;
import com.killer560.hub.autoroutes.Route;
import com.killer560.hub.autoroutes.RouteStore;
import com.killer560.hub.autoroutes.RouteTimes;
import com.killer560.hub.doorkeys.DungeonKeys;
import com.killer560.hub.dungeonbreaker.BreakerCharges;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.DungeonMapPathfinder;
import com.killer560.hub.livemap.autoclear.TripPrice;
import com.killer560.hub.scorecalc.ScoreCalculator;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Dungeon Autopilot - CHEAT BUILD ONLY (killer560, 2026-10-06: "if I wanted to solo clear an entire dungeon, they would
 * be able to do it ... enter a run during clear and not have to touch my keyboard"). Auto Secret, Auto Clear and Auto
 * Puzzles under one planner. It owns no movement: {@link AutoSecretFeature} is the body (its map trips, its routes, its
 * hand-off to Auto Clear, its door clicks) and asks this class what to do each time it would decide. Each decision
 * re-reads the map and the score calculator, so a teammate's door, clear or secret changes the next choice at once.
 *
 * <h2>Each decision, in order</h2>
 * <ol>
 *   <li>A known insta clear (Auto Secret's own step - it is a clear for one warp).</li>
 *   <li><b>Blood First</b>, until the blood door is open: the uncleared rooms of the Blood Rush Split path in path order
 *       (Auto Clear), then the next locked door on that path - a wither door when the team has a key, the blood door
 *       when it is next. Without the key it does not wait: the rest of the floor is planned meanwhile, and the door is
 *       tried again each decision.</li>
 *   <li><b>Solo</b>: once the score calculator reads 300 it finishes. Otherwise the action with the best score per
 *       second ({@link AutopilotPlanner}) among: a route's secrets (only while the S+ still needs secrets), an Auto Clear
 *       of a mob room, a puzzle whose Auto Puzzles auto is on, a room the map has not identified yet.</li>
 *   <li><b>Party</b>: routes first; puzzles, clears and unexplored rooms only when no route is left, and never one a
 *       teammate is standing in.</li>
 *   <li>Solo 300 without Blood First plans no blood key or Watcher time at all ({@link #bloodInPlan}); with the blood key
 *       in hand it opens the blood door at the cheapest place before 300 when that costs at most one trip into the next
 *       room (solo300-blood-best-1203), else at 300.</li>
 *   <li>Clear Then Secret / Secret Then Clear: the blood door goes at whatever moment saves the most time
 *       (autopilot-pauses-1130, killer560 11-30: "it does not have to open blood room last it can do it at any point during the clear whatever is most optimal"):
 *       the Watcher's mobs take ~56 s, so with the key held it opens the door once that overlap is worth the detour
 *       ({@code bloodNow}). Nothing reachable left: a wither door with something behind it (Auto Secret's door rule),
 *       then - Solo only - the blood door if it is still shut.</li>
 * </ol>
 */
final class Autopilot {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");

    /** What Auto Secret should do next. */
    /** DOOR_FIRST: a wither door (or the key room for it) may go before the pick, which waits unbegun ({@link #beginDeferred}). */
    /** GO_BACK: back to a room whose route ran, for only the nodes that missed ({@link AutopilotPlanner#goBack}). */
    enum Type { SECRET, CLEAR, PUZZLE, EXPLORE, DOOR, FINISH, KEY, DOOR_FIRST, GO_BACK, DOOR_AHEAD }

    /**
     * @param room       the target room (SECRET, CLEAR, PUZZLE, EXPLORE)
     * @param door       the door cell (DOOR)
     * @param blood      DOOR: it is the blood door
     * @param tryWither  FINISH: open a wither door with something behind it first
     * @param openBlood  FINISH: then open the blood door (Solo)
     */
    record Order(Type type, RoomStatus.Room room, int door, boolean blood, boolean tryWither, boolean openBlood, String why,
                 DungeonKeys.Dropped key) {
        static Order of(Type t, RoomStatus.Room r, String why) {
            return new Order(t, r, -1, false, false, false, why, null);
        }
    }

    // ---- learned over every run of this session (estimates are logged beside what really happened, for calibrating on Hypixel) ----
    /** Seconds an Auto Clear of one room takes, travel excluded. Starting figure; then a running average kept across runs
     * (acplan-1121: a reset every run priced the first Quiz gap at the guess). */
    private static final double CLEAR_SECONDS_START = AutopilotEstimates.CLEAR_SECONDS_START;
    /** A clear's time follows its mob count (1 s for a room with none left, 6-7 s for ten starred mobs; ap-clearest-1122), so the
     * clear estimate is a running mean: weight 1/(n+2) while few clears are known, never under this (a rate of 0.4 only remembered
     * the last two or three rooms and swung the estimate between 1.5 s and 6.9 s). */
    private static final double CLEAR_LEARN_MIN = 0.12;

    private static double clearSeconds = CLEAR_SECONDS_START;
    private static int clearsLearned;
    private static boolean bloodOpened;
    private static final Set<Integer> explored = new HashSet<>();
    private static final Set<String> teammateOverride = new HashSet<>();
    private static boolean noRoutesSaid;
    private static boolean noClearSaid;
    private static boolean noScoreSaid;
    /** Why the rush waits (logged once until it changes). */
    private static String rushWait;
    /** The rush cannot go on: how many doors were shut then, so the rest runs until one falls or it can. -1 = it can. */
    private static int rushStuckAt = -1;
    /** The room (candidate key) it cleared before its secrets; its SECRET goes next ({@link AutopilotPlanner#clearFirst}). */
    private static String clearedFirst;

    /** The action under way: what it was, when it began, its estimate. */
    private static AutopilotPlanner.Candidate current;
    private static double currentTravel;
    /** The closing visit for the prince's tomb or a crypt: a CLEAR by name only, priced at a flat guess, so it teaches no clear time. */
    private static AutopilotPlanner.Candidate lastStep;
    private static long currentStartMs;

    private static String hudAction = "-";
    private static String hudWhy = "";
    private static String hudScore = "";
    /** What the last decide still wants behind a closed wither door: 0 nothing, DOOR_FOR_CLEARS, DOOR_FOR_SECRETS. */
    private static int wantsBehindDoor;
    static final int DOOR_FOR_CLEARS = 1;
    static final int DOOR_FOR_SECRETS = 2;

    private Autopilot() {
    }

    /**
     * Secret Then Clear with a secret still needed for 300 (stcback-1202, his 12-02 evening: "secret then clear means that it
     * will get every secret needed for 300 score before it goes and starts clearing a single room. Insta-clears are
     * completely fine"): nothing but a real insta clear starts Auto Clear. The chest rule's come-back and a missed insta
     * clear wait for the clears phase. Set by every candidate list.
     */
    private static boolean stcSecretsLeft;

    /** True while Secret Then Clear still has a secret to get (open or behind a door): clears are held for later. */
    static boolean stcSecretsLeft() {
        return stcSecretsLeft;
    }

    /** Puzzles With Secrets with a secret open to him now: no clear fills a puzzle's wait. */
    private static boolean holdsWaitClears;

    static boolean holdsWaitClears() {
        return holdsWaitClears;
    }

    static void reset() {
        stcSecretsLeft = false;
        holdsWaitClears = false;
        bloodOpened = DungeonKeys.bloodDoorOpened();
        sweepLatch = false;
        princeFinalGiven = false;
        onTheWay = false;
        AutoClearFeature.princeReset();
        AutoCrypt.reset();
        cryptSaid = null;
        explored.clear();
        keysGivenUp.clear();
        keyTries.clear();
        noRoutesSaid = false;
        noClearSaid = false;
        noScoreSaid = false;
        rushWait = null;
        rushStuckAt = -1;
        clearedFirst = null;
        skipPlan = null;
        instaSaid.clear();
        credited = Map.of();
        instaRouted = null;
        badMissed.clear();
        badUnclear.clear();
        badTry = null;
        badSaid.clear();
        mapWaitCalls = 0;
        trapItemSaid.clear();
        quizWaitSaid = false;
        lastTour = List.of();
        laterWork = List.of();
        laterRooms = List.of();
        laterTravel = Map.of();
        laterSites = Map.of();
        laterKeys = Map.of();
        underWay = List.of();
        workUnderWay = null;
        ahead = new Playout.Ahead();
        played = null;
        weighed = null;
        fallingTo.clear();
        openedFor = null;
        aheadTried.clear();
        current = null;
        currentFailed = false;
        currentPaused = false;
        spins = 0;
        actionsDone = 0;
        ClearEta.newRun();
        com.killer560.hub.autoroutes.RunPlan.clear(com.killer560.hub.autoroutes.RunPlan.Source.AUTOPILOT);
        hudAction = "Starting";
        hudWhy = "";
        hudScore = "";
    }

    private static AutopilotPlanner.Choice deferred;
    private static String deferredHead;
    private static DungeonLayout deferredLayout;
    private static List<RoomStatus.Room> deferredRooms;

    /** The kind of the pick a DOOR_FIRST order holds back, or null. */
    static AutopilotPlanner.Kind deferredKind() {
        return deferred == null ? null : deferred.pick().kind();
    }

    /** No door goes first after all: the held-back pick is begun now (its pick line, its timing). */
    static Order beginDeferred() {
        AutopilotPlanner.Choice c = deferred;
        deferred = null;
        return begin(deferredLayout, deferredHead, c, deferredRooms);
    }

    /** @return what the last decide still wants behind a closed wither door (0 = nothing) */
    static int wantsBehindDoor() {
        return wantsBehindDoor;
    }

    /** The last decision's rooms as {@link RoomTour.Site}s (by candidate key), less {@code except}. */
    static List<RoomTour.Site> sitesExcept(String except) {
        List<RoomTour.Site> out = new ArrayList<>();
        for (RoomTour.Site s : lastSites) {
            if (!s.key().equals(except)) {
                out.add(s);
            }
        }
        return out;
    }

    /** The last decision's {@link RoomTour.Site} of {@code room} (a candidate's key), or null. */
    static RoomTour.Site siteOf(String room) {
        return RoomTour.byKey(lastSites).get(room);
    }

    /** What the last decision's tour has right after the action under way, or null. */
    static AutopilotPlanner.Candidate nextInTour() {
        AutopilotPlanner.Candidate now = current;
        for (AutopilotPlanner.Candidate k : lastTour) {
            if (now != null && (k.kind() != now.kind() || !k.room().equals(now.room()))) {
                return k;
            }
        }
        return null;
    }

    /** The first thing of the last plan that is not in {@code room}, or null. */
    static AutopilotPlanner.Candidate nextAfter(String room) {
        for (AutopilotPlanner.Candidate k : lastTour) {
            if (!k.room().equals(room)) {
                return k;
            }
        }
        return null;
    }

    /** The last plan goes from {@code room} straight to {@code board}'s next step. */
    static boolean boardAfter(String room, String board) {
        int i = underWay.indexOf(room);
        return i >= 0 && i + 1 < underWay.size() && underWay.get(i + 1).equals(board);
    }

    /** What a secret is worth in seconds: the dearest secret room of the plan, the one a fetch could spare; else 5. */
    static double secondsPerSecret(AutopilotScore.State s) {
        double one = AutopilotScore.secretGain(s, 1, false);
        double most = 0;
        for (AutopilotPlanner.Candidate k : lastTour) {
            if (k.kind() == AutopilotPlanner.Kind.SECRET && k.gain() > 0) {
                most = Math.max(most, k.seconds() * one / k.gain());
            }
        }
        return most > 0 ? Math.max(2.5, most) : 5.0;   // a one-room plan reads under a second a secret
    }

    /** {@link RoomTour#keepPriced} for every room the last decision priced. */
    static void keepPriced(net.minecraft.world.entity.player.Player p) {
        RoomTour.keepPriced(p.position(), p.onGround() && p.getX() == p.xo && p.getZ() == p.zo, siteList);
    }

    /** Every room candidate of the last decision as a site: where a trip into it lands and where its work leaves him. */
    private static List<RoomTour.Site> lastSites = List.of();
    /** The last decision's work it cannot pick yet (behind shut wither doors, Ice Fill held for the Quiz), for the plan. */
    private static List<AutopilotPlanner.Candidate> laterWork = List.of();
    private static List<Integer> laterRooms = List.of();

    static void onBloodDoorOpened() {
        bloodOpened = true;
        LOGGER.info("[Autopilot] the blood door is open");
    }

    static boolean bloodOpened() {
        return bloodOpened;
    }

    /** Blood Rush is on, the Blood door is not open yet and the rush can go on: nothing else is planned or started. */
    static boolean rushOwed() {
        return AutoSecretConfig.getInstance().isBloodRushOn() && !bloodOpened && rushStuckAt < 0;
    }

    /** While the rush is held up: once a door fell, or its next one can be gone for, it goes on before anything else. */
    static void rushAgain(DungeonLayout layout, Map<Integer, Integer> dist, Set<String> secreted) {
        if (rushStuckAt < 0 || bloodOpened) {
            return;
        }
        lastDist = dist;
        if (shutDoors(layout) != rushStuckAt || rushDoor(layout, secreted) != null) {
            rushStuckAt = -1;
            LOGGER.info("[Autopilot] the Blood Rush can go on");
        }
    }

    private static int shutDoors(DungeonLayout layout) {
        int n = 0;
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            n += layout.isLocked(idx) ? 1 : 0;
        }
        return n;
    }

    private static void rushWaits(String why) {
        if (!why.equals(rushWait)) {
            rushWait = why;
            LOGGER.info("[Autopilot] Blood First: {}", why);
        }
    }

    /** The next door on the way to Blood, or the key lying for it; null when it cannot be gone for now ({@link #rushWait}). */
    private static Order rushDoor(DungeonLayout layout, Set<String> secreted) {
        int blood = layout.bloodDoor();
        bloodFirstWantsKey = false;
        Order o = bloodFirstDoor(layout, blood, blood >= 0 && layout.isLocked(blood));
        if (o == null) {
            if (!bloodFirstWantsKey) {
                rushWaits("no shut door on the way to Blood that he can reach");
            }
            return null;
        }
        if (o.type() != Type.DOOR) {
            return o;
        }
        if (secreted.contains(AutoSecretFeature.doorName(o.door()))) {
            // Its trip failed three times (tripFailed left it out): picked again it only re-ran the failing warp, ~13 ticks
            // a go. The door is left to the finish.
            rushWaits("the door at cell " + o.door() + " is out of reach (its trip failed)");
            return null;
        }
        if (AutoSecretFeature.doorRefused(o.door(), o.blood())) {
            rushWaits("the door at cell " + o.door() + " stayed shut");
            return null;
        }
        if (PartyLoop.takenByOther("DOOR:" + o.door())) {
            // One opener per door in a party: the member it goes to opens it.
            rushWaits("the door at cell " + o.door() + " is another member's to open");
            return null;
        }
        return o;
    }

    static String hudAction() {
        return hudAction;
    }

    static String hudWhy() {
        return hudWhy;
    }

    static String hudScore() {
        return hudScore;
    }

    static void setHud(String action, String why) {
        hudAction = action;
        hudWhy = why == null ? "" : why;
    }

    /** For the testkit: rooms treated as having a teammate in them, on top of the map's own markers. */
    public static void testSetTeammateRooms(Collection<String> names) {
        teammateOverride.clear();
        if (names != null) {
            teammateOverride.addAll(names);
        }
    }

    /** The key of the room he stands in, or null. */
    private static String hereKey(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        int here = layout.currentRoom();
        for (RoomStatus.Room r : rooms) {
            if (r.room() == here) {
                return keyOf(r);
            }
        }
        return null;
    }

    /**
     * Allow Insta Clearing on a priority trip (autopilot-instaclear-roomcost-1126, killer560 2026-11-26: "if there is
     * something like quiz only or ice fill prio on, then it still needs to think about insta-clearing ... it should
     * insta-clear that room before it and then go into quiz"): before Auto Secret's own trip to {@code target} (the Quiz,
     * Ice Fill), a room the planner credits an insta clear that the trip would show on the map (on the door path or next
     * to it) is cleared first when its saving beats the detour. {@code what} names the trip in the log.
     * {@code planned}: the trip is the whole plan's, which weighed those rooms already; only a missed one is cleared first.
     * @return the CLEAR order to take first, or null (the trip goes ahead)
     */
    static Order instaOnTheWay(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                               Set<String> secreted, Set<String> clearsDone, Set<String> puzzlesDone,
                               RoomStatus.Room target, String what, boolean planned) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (target == null || !cfg.isInstaClear() || layout.currentRoom() == target.room()) {
            return null;
        }
        boolean party = cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY;
        AutopilotScore.State s = state(layout, rooms);
        lastDist = dist;
        List<AutopilotPlanner.Candidate> cands = candidates(layout, rooms, dist, secreted, clearsDone, puzzlesDone, s, party);
        AutopilotPlanner.Shape shape = shape(layout, rooms, cands, s, party, null);
        AutopilotPlanner.Choice back = unflipped(null, cands);
        if (back != null) {
            closeCurrent();
            onTheWay = true;
            return begin(layout, "[Autopilot] decide (" + what + ")", back, rooms);
        }
        if (planned || shape.instaSaving().isEmpty()) {
            return null;   // a planned trip has weighed them
        }
        AutopilotPlanner.Candidate trip = new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.PUZZLE, keyOf(target), 0,
                0, false, -1);
        AutopilotPlanner.Choice go = new AutopilotPlanner.Choice(trip, what, cands);
        AutopilotPlanner.Choice ic = AutopilotPlanner.instaNextDoor(go, cands, tourTravel(), shape, hereKey(layout, rooms));
        if (ic == go) {
            return null;
        }
        closeCurrent();
        onTheWay = true;
        return begin(layout, "[Autopilot] decide (" + what + ")", new AutopilotPlanner.Choice(ic.pick(), ic.why(), cands),
                rooms);
    }

    /** Solo 300's waits at a puzzle's board (the Quiz's countdown, Tic Tac Toe's reply) go by the plan over everything left ({@link #inWait}). */
    static boolean plansWaits() {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        return cfg.getRunMode() != AutoSecretConfig.RunMode.PARTY && cfg.getMode() == AutoSecretConfig.Mode.SOLO_300
                && !cfg.clearsFirst();
    }

    /**
     * The plan over everything left with the steps of {@code board} in it ({@link AutopilotPlanner#inWait}): its pick is the room the
     * board's wait goes to, none: stay. {@code waits}: seconds until each of those steps, the first from now, the others from the one
     * before. {@code can}: the rooms open to him now; {@code gap}: those a wait may go to at all, which the run played on
     * ({@link #playOn}) also leaves an open answer for when that ends sooner. A room only the chest rule counts as cleared is in it: its mobs go in a wait too.
     */
    static AutopilotPlanner.Choice inWait(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                          Set<String> secreted, Set<String> clearsDone, Set<String> puzzlesDone,
                                          RoomStatus.Room board, double[] waits, java.util.function.Predicate<RoomStatus.Room> can,
                                          java.util.function.Predicate<RoomStatus.Room> gap) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        AutoCrypt.look(layout, rooms, dist);   // he may have died in this very wait
        AutopilotScore.State s = state(layout, rooms);
        lastDist = dist;
        List<AutopilotPlanner.Candidate> cands = candidates(layout, rooms, dist, secreted, clearsDone, puzzlesDone, s, false);
        Map<String, RoomStatus.Room> open = new java.util.HashMap<>();
        Map<Integer, Integer> once = distOnceOpen(layout, rooms, dist);   // a door falling in this wait opens its rooms to it
        for (RoomStatus.Room r : rooms) {
            if (!once.containsKey(r.room())) {
                continue;
            }
            open.put(keyOf(r), r);
            if (dist.containsKey(r.room()) && !r.cleared() && AutoClearFeature.isAvailable() && AutoClearFeature.isMobRoom(layout, r.room())
                    && com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(layout, r.room())) {
                cands.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.CLEAR, keyOf(r), AutopilotScore.roomValue(s),
                        travelByKey.getOrDefault(keyOf(r), 0.0) + clearEstimate(r), false, -1));
            }
        }
        String at = keyOf(board);
        java.util.function.Supplier<AutopilotPlanner.Choice> plan = () -> {
            List<AutopilotPlanner.Candidate> later = planned(laterWork);
            List<AutopilotPlanner.Candidate> work = withLastRoom(planned(cands)).stream()
                    .filter(k -> k.kind() != AutopilotPlanner.Kind.KEY && !k.room().equals(at)).toList();
            AutopilotPlanner.Travel travel = AutopilotPlanner.endingIn(tourTravel(), skipLast);
            AutopilotPlanner.Choice c = AutopilotPlanner.chooseFastest(false, work, travel, plannedSecrets(s, work, later), false,
                    1_000_000L, shape(layout, rooms, work, s, false, skipPlan), Map.copyOf(trapRoomPart), later);
            if (c == null) {
                return null;
            }
            AutopilotPlanner.Choice w = AutopilotPlanner.inWait(c.tour().isEmpty() ? List.of(c.pick()) : c.tour(), travel, at, waits,
                    AutopilotScore.puzzleValue(s), k -> open.containsKey(k) && can.test(open.get(k)),
                    shape(layout, rooms, work, s, false, skipPlan));
            return new AutopilotPlanner.Choice(w.pick(), w.why(), c.ranked(), w.tour(), w.stops(), w.end());
        };
        AutopilotPlanner.Choice w = workPlan(layout, rooms, cands, s, !cfg.isSkipUnneededSecrets(), true, plan,
                new Wait(at, waits, k -> open.containsKey(k) && gap.test(open.get(k))));
        AutopilotPlanner.Candidate prince = !cfg.isAutoCrypt() ? null
                : AutoCrypt.trip(layout, rooms, dist, cands, laterWork, skipPlan, clearsDone, tourTravel(), travelByKey);
        if (prince != null) {
            cands.add(prince);
            w = played == null ? null : played(planned(cands), at);
        }
        w = w == null ? plan.get() : w;
        laterWork = planned(laterWork);
        if (w != null) {
            lastTour = w.tour();
            underWay = w.stops();
        } else {
            // Nothing is open to him: what is left of the last plan is behind the shut doors, in the order it had ({@link #gapDoor}).
            lastTour = lastTour.stream().flatMap(k -> laterWork.stream().filter(l -> l.room().equals(k.room()) && l.kind() == k.kind()))
                    .toList();
        }
        return w;
    }

    /** {@link #inWait}'s pick, begun like any decision's. */
    static Order beginInWait(DungeonLayout layout, List<RoomStatus.Room> rooms, AutopilotPlanner.Choice c, String what) {
        return begin(layout, "[Autopilot] decide (" + what + ")", c, rooms);
    }

    /**
     * A prince's tomb or a crypt is Auto Clear's last step: held back until nothing else is left to take. Said before every
     * decision, not only {@link #decide}'s: a Quiz First, Ice Fill First or Tic Tac Toe gap clear is picked without it.
     * With Auto Crypt on the Prince has his own turn in the plan ({@link AutoCrypt#princeWaits}).
     */
    static void holdTombs() {
        onTheWay = false;
        AutoClearFeature.princeLast(AutoSecretConfig.getInstance().getRunMode() != AutoSecretConfig.RunMode.PARTY
                && !princeFinalGiven);
    }

    /** The clear under way was put before a trip that cannot wait ({@link #instaOnTheWay}): nothing else is done in its room. */
    private static boolean onTheWay;

    static boolean onTheWay() {
        return onTheWay;
    }

    /** The action under way is Auto Crypt's trip for the Prince in {@code room}. */
    static boolean princeTrip(String room) {
        return current != null && current.kind() == AutopilotPlanner.Kind.PRINCE && current.room().equals(room);
    }

    /** {@code cands} and {@link #laterWork} as Skip Unnecessary Secrets' plan leaves them ({@link #workPlan}). */
    private static List<AutopilotPlanner.Candidate> planWork(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                             List<AutopilotPlanner.Candidate> cands, AutopilotScore.State s, boolean party) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean free = cfg.getMode() == AutoSecretConfig.Mode.SOLO_300 && !cfg.clearsFirst();
        List<AutopilotPlanner.Candidate> all = cands;
        workPlan(layout, rooms, cands, s, party || !cfg.isSkipUnneededSecrets(), free, !free ? null : () -> {
            List<AutopilotPlanner.Candidate> later = planned(laterWork);
            List<AutopilotPlanner.Candidate> work = withLastRoom(planned(all));
            return AutopilotPlanner.chooseFastest(false, work, AutopilotPlanner.endingIn(tourTravel(), skipLast),
                    plannedSecrets(s, work, later), cfg.isClearBeforeSecret(), 3_000_000L, shape(layout, rooms, work, s, false, skipPlan),
                    Map.copyOf(trapRoomPart), later);
        }, null);
        cands = planned(cands);
        laterWork = planned(laterWork);
        return withLastRoom(cands);
    }

    /**
     * The tracker's rooms and time left while a key is fetched for the Quiz or Ice Fill first: that trip never reaches
     * {@link #decide}, which publishes them.
     */
    static void showPlan(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist, Set<String> secreted,
                         Set<String> clearsDone, Set<String> puzzlesDone) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean party = cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY;
        AutopilotScore.State s = state(layout, rooms);
        lastDist = dist;
        List<AutopilotPlanner.Candidate> cands = planWork(layout, rooms,
                candidates(layout, rooms, dist, secreted, clearsDone, puzzlesDone, s, party), s, party);
        AutopilotPlanner.Choice c = AutopilotPlanner.chooseFastest(party, cands, tourTravel(),
                plannedSecrets(s, cands, laterWork), cfg.isClearBeforeSecret(), 3_000_000L);
        if (c != null) {
            publishPlan(layout, c);
        }
    }

    /** The room {@code here} when its secrets come first: cleared, in the plan, and not the room the run ends in part way through its secrets. */
    private static String hereSecrets(List<AutopilotPlanner.Candidate> cands, List<AutopilotPlanner.Candidate> later, String here) {
        String room = skipPlan == null ? null : played != null ? played.get(0).kind() == AutopilotPlanner.Kind.SECRET
                && played.get(0).room().equals(here) ? here : null : AutopilotPlanner.secretsHere(cands, here, skipPlan);
        return room != null && room.equals(skipLast) && AutopilotPlanner.workBefore(skipLast, cands, later, skipPlan) ? null : room;
    }

    static Order decide(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                        Set<String> secreted, Set<String> clearsDone, Set<String> puzzlesDone) {
        closeCurrent();
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean party = cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY;
        AutoCrypt.look(layout, rooms, dist);
        AutopilotScore.State s = state(layout, rooms);
        hudScore = s.currentTotal() < 0 ? "score ?" : "score " + s.currentTotal() + " (" + ScoreCalculator.rank(s.currentTotal()) + ")";
        int blood = layout.bloodDoor();
        boolean bloodLocked = blood >= 0 && layout.isLocked(blood);
        if (blood >= 0 && !bloodOpened && (!bloodLocked || DungeonLayout.doorOpening(blood))) {
            bloodOpened = true;
            LOGGER.info("[Autopilot] the blood door reads open");
        }

        lastDist = dist;
        clearsDone.removeAll(badUnclear);   // a bad room whose insta missed is the Mode's to clear (badRoomOutcome)
        badUnclear.clear();
        // Solo's second phase: from 300, or once the plan ran dry short of it, every secret and room left counts.
        boolean was = AutopilotScore.sweeping();
        boolean counted = !was && AutopilotScore.usefulSecrets(s) <= 0;
        AutopilotScore.setSweep(!party && (sweepLatch || s.currentTotal() >= 300));
        if (!was && AutopilotScore.sweeping()) {
            LOGGER.info("[Autopilot] {} - carrying on with everything left that it can reach",
                    !sweepLatch ? "300 reached" : "the plan is used up short of 300" + (counted
                            ? " (its secrets are enough: 300 shows once the tab counts " + uncounted(rooms) + ")" : ""));
        }
        List<AutopilotPlanner.Candidate> cands = candidates(layout, rooms, dist, secreted, clearsDone, puzzlesDone, s, party);
        scoreMark = "score " + s.currentTotal() + ", " + s.secretsFound() + " secrets";
        cands.removeIf(Autopilot::spinning);
        String head = String.format(Locale.US, "[Autopilot] decide (%s%s): %s, useful secrets %d, room %.2f, secret %.2f,"
                        + " clear ~%.1fs", party ? "PARTY" : "SOLO", cfg.isBloodRushOn() ? "+BLOOD_FIRST" : "",
                hudScore, AutopilotScore.usefulSecrets(s), AutopilotScore.roomValue(s), AutopilotScore.secretValue(s),
                clearSeconds);

        if (cfg.isBloodRushOn() && !bloodOpened) {
            // The Blood Rush part (DungeonsAutopilot) ran first; this holds the plan to it when it stopped with the door shut.
            AutopilotPlanner.Choice rush = cfg.getBloodRush() != AutoSecretConfig.BloodRush.CLEAR ? null
                    : AutopilotPlanner.chooseBloodFirst(cands.stream().filter(k
                            -> !com.killer560.hub.autoclear.ChestClearRule.comeBackDue(k.room())).toList());
            Order door = rush != null ? null : rushDoor(layout, secreted);
            if (rush == null && door == null) {
                // The rush waits on a key or on the map: only the keys and the rooms that hold one are planned, never a
                // secret, puzzle, trap or other room. A room on the way counts too: beside the door may be the Fairy room.
                Set<String> keyRooms = new HashSet<>();
                for (com.killer560.hub.autoclear.KeyRooms.Guard g : com.killer560.hub.autoclear.KeyRooms.guards(layout)) {
                    keyRooms.add(layout.name(g.room()));
                }
                rush = AutopilotPlanner.choose(party, cands.stream().filter(k -> k.kind() == AutopilotPlanner.Kind.KEY
                        || k.kind() == AutopilotPlanner.Kind.CLEAR
                        && (k.rushIndex() >= 0 || keyRooms.contains(k.room()))).toList());
            }
            if (rush == null && door == null && rushStuckAt < 0) {
                rushStuckAt = shutDoors(layout);
                LOGGER.info("[Autopilot] the Blood Rush cannot go on ({}) - the rest of the run until it can", rushWait);
                return WAIT_KEY;   // decided again with nothing held back
            }
            if (rush != null || door != null) {
                rushStuckAt = -1;
                rushWait = null;
            }
            if (rush != null) {
                AutopilotPlanner.Choice byRate = AutopilotPlanner.choose(party, cands);
                credited = Map.of();   // no route first in a room of the rush
                return begin(layout, head + (byRate == null ? "" : " | by rate alone: " + byRate.pick().describe()), rush, rooms);
            }
            if (door != null) {
                if (door.type() == Type.DOOR) {
                    PartyLoop.setTask("DOOR:" + door.door(), List.of());
                    LOGGER.info("{} | pick DOOR cell {} ({}) - {}", head, door.door(), door.blood() ? "blood" : "wither", door.why());
                    setHud(door.blood() ? "Opening the blood door" : "Opening a wither door on the blood path", door.why());
                }
                return door;
            }
        }

        // Party's clears come after every route; the yellow room Clear Yellow Room asks for goes right after the rush.
        if (party && cfg.getBloodRush() == AutoSecretConfig.BloodRush.CLEAR && bloodOpened) {
            String yellow = AutoClearFeature.yellowRoomLeft();
            AutopilotPlanner.Choice y = AutopilotPlanner.choose(true, cands.stream().filter(k -> k.room().equals(yellow)
                    && k.kind() == AutopilotPlanner.Kind.CLEAR).toList());
            if (y != null) {
                return begin(layout, head, new AutopilotPlanner.Choice(y.pick(), "Clear Yellow Room", y.ranked()), rooms);
            }
        }

        // At 300 Solo without the blood door in its plan opens it now (the finish used to), then carries on.
        Order bloodAt300 = !party && AutopilotScore.reached300(s) ? bloodAtThreeHundred(layout, blood, bloodLocked, secreted)
                : null;
        if (bloodAt300 != null) {
            LOGGER.info("{} | {}", head, bloodAt300.why());
            return bloodAt300;
        }
        AutopilotPlanner.Choice bad = badRoomChoice(layout, rooms, cands, s, party);
        if (bad != null) {
            Order o = begin(layout, head, bad, rooms);
            if (o.type() == Type.CLEAR) {
                badTry = bad.pick().room();
            }
            return o;
        }
        AutoSecretConfig.Mode mode = cfg.getMode();
        cands = planWork(layout, rooms, cands, s, party);
        // The room he stands in, cleared, with secrets the plan takes: they come before any door or trip (coming back costs both ways).
        String hereSecrets = mode != AutoSecretConfig.Mode.SOLO_300 || cfg.clearsFirst() ? null
                : hereSecrets(cands, laterWork, hereKey(layout, rooms));
        // The Prince's trip: a stop of the tour, but at once from 300 on, and when he already stands in that room with no
        // route of it left to run (coming back costs both ways).
        AutopilotPlanner.Candidate prince = !cfg.isAutoCrypt() ? null
                : AutoCrypt.trip(layout, rooms, dist, cands, laterWork, skipPlan, clearsDone, tourTravel(), travelByKey);
        if (prince != null) {
            boolean here = prince.room().equals(hereKey(layout, rooms)) && cands.stream().noneMatch(k
                    -> k.kind() == AutopilotPlanner.Kind.SECRET && k.gain() > 0 && k.room().equals(prince.room())
                    && (skipPlan == null || skipPlan.contains(k.room())));
            if (here || AutopilotScore.sweeping()) {
                return begin(layout, head, new AutopilotPlanner.Choice(prince, here ? "he already stands in the Prince's room"
                        : "the Prince is still alive", cands), rooms);
            }
            cands = new ArrayList<>(cands);
            cands.add(prince);
        }
        Order puzzleWay = hereSecrets != null ? null : puzzleDoor(layout, rooms, dist, secreted);
        if (puzzleWay != null) {
            LOGGER.info("{} | pick DOOR cell {} (wither) - {}", head, puzzleWay.door(), puzzleWay.why());
            return puzzleWay;
        }

        // Solo 300 / Party Secrets: fastest to 300 / to the secret need, one visit per room, least travel; Clear Then
        // Secret / Secret Then Clear: that fixed order, each phase one visit per room (acplan-1121). Clear First: every
        // room is cleared before any secret, whatever the mode; the mode plans what is left.
        AutopilotPlanner.Shape shape = shape(layout, rooms, cands, s, party, skipPlan);
        double secretNeed = plannedSecrets(s, cands, laterWork);
        // Auto Crypt: Solo 300 only (the one mode that plans to a score), and only with a score reading to plan from.
        boolean cryptOn = cfg.isAutoCrypt() && !party && mode == AutoSecretConfig.Mode.SOLO_300 && s.currentTotal() >= 0
                && AutoClearFeature.isAvailable();
        int cryptsLeft = cryptOn ? Math.max(0, AutopilotScore.CRYPT_CAP - Math.max(0, s.crypts())) : Integer.MAX_VALUE;
        // From 300 on everything left is worth taking: the crypts too, up to the five the bonus counts.
        double pointsShort = !cryptOn ? 0 : AutopilotScore.reached300(s) ? cryptsLeft : AutopilotScore.pointsShort(s);
        // No trip while a room (Blood aside) is still behind a door or unexplored: its routes may give the crypts.
        String cryptWait = cryptOn && pointsShort > 0 ? unreachedRooms(rooms, dist) : null;
        List<AutopilotPlanner.Candidate> cryptCands = cryptOn && pointsShort > 0
                ? cryptCandidates(layout, rooms, dist, cands, cryptsLeft) : List.of();
        int cryptKnown = 0;
        for (AutopilotPlanner.Candidate k : cryptCands) {
            cryptKnown += Math.max(1, k.crypts());
        }
        if (cryptWait == null && !cryptCands.isEmpty()) {
            cands = new ArrayList<>(cands);
            cands.addAll(cryptCands);
        }
        boolean clearsPhase = cfg.clearsFirst() && AutopilotPlanner.clearsLeft(cands);
        boolean ordered = !AutopilotScore.sweeping() && (clearsPhase || mode == AutoSecretConfig.Mode.CLEAR_THEN_SECRET
                || mode == AutoSecretConfig.Mode.SECRET_THEN_CLEAR);
        // Secret Then Clear: a trap goes with the clears, after every secret, whatever its own secrets (acmodes-1202, his
        // 12-02 run: "it should not have done old trap until after everything finished. Secret-wise").
        boolean trapLate = mode == AutoSecretConfig.Mode.SECRET_THEN_CLEAR && !party && !clearsPhase;
        AutopilotPlanner.compared = null;
        AutopilotPlanner.Choice c = ordered
                ? backToTraps(AutopilotPlanner.chooseOrdered(clearsPhase || mode == AutoSecretConfig.Mode.CLEAR_THEN_SECRET,
                        clearsPhase ? cands.stream().filter(k -> k.kind() == AutopilotPlanner.Kind.CLEAR
                                || k.kind() == AutopilotPlanner.Kind.KEY).toList() : trapLate ? trapsAsClears(cands) : cands,
                        tourTravel(), cfg.isClearBeforeSecret(), 3_000_000L, shape, cfg.puzzlesGoWithSecrets()),
                        trapLate ? cands : List.of())
                : played != null ? played(cands, null)
                : AutopilotPlanner.chooseFastest(party, cands, AutopilotPlanner.endingIn(tourTravel(), skipLast),
                        Math.max(secretNeed, cryptKnown > 0 && cryptWait == null ? pointsShort : 0), cfg.isClearBeforeSecret(), 3_000_000L,
                        shape, Map.copyOf(trapRoomPart), laterWork, cryptsLeft);
        if (c != null && AutopilotPlanner.compared != null) {
            LOGGER.info("[Autopilot] order: {}", AutopilotPlanner.compared);
        }
        underWay = c == null ? List.of() : !c.stops().isEmpty() ? c.stops()
                : c.tour().stream().map(AutopilotPlanner.Candidate::room).distinct().toList();
        if (cryptOn && !ordered) {
            sayCrypt(c, s, pointsShort, cryptKnown, cryptWait);
        }
        if (!ordered && played == null) {
            c = AutopilotPlanner.hereFirst(c, cands, hereSecrets, AutopilotPlanner.endingIn(tourTravel(), skipLast), shape,
                    "its secrets are in the plan and he stands in it");
            if (hereSecrets != null && c != null && !c.pick().room().equals(hereSecrets)) {
                LOGGER.info("[Autopilot] {}'s secrets later: {} first ends the run sooner", hereSecrets, c.pick().room());
                clearedFirst = null;
            }
        }
        if (AutopilotScore.sweeping()) {
            c = AutopilotPlanner.roomFirst(c, cands, AutoCrypt.princeRoom(), "the Prince is still alive in it");
        }
        // The plan's next room is behind a shut wither door: the way to it now (the door, or the key for it), else the
        // first room of the plan it can reach (ap-roompick-1130).
        if (!ordered && c != null && AutopilotPlanner.isLater(c.pick(), laterWork)) {
            Order way = frontierDoor(layout, rooms, dist, c.pick(), secreted);
            if (way != null) {
                LOGGER.info("[Autopilot] tour: {} | {}", tourNames(c), c.why());
                LOGGER.info("{} | pick {} - {}", head, way.type() == Type.DOOR ? "DOOR cell " + way.door() + " (wither)"
                        : "KEY", way.why());
                return way;
            }
            c = AutopilotPlanner.firstReachable(c, laterWork, " (next in the plan: " + c.pick().room()
                    + ", behind a shut wither door with no key yet)");
        }
        // The room a wither door was just opened for goes next, before the tour wanders off (his 11-30 R2, door 39).
        if (openedFor != null && c != null && hereSecrets == null && cands.stream().anyMatch(k -> k.room().equals(openedFor))) {
            AutopilotPlanner.Choice of = AutopilotPlanner.roomFirst(c, cands, openedFor, "the wither door was opened for "
                    + openedFor);
            openedFor = fallingTo.containsKey(openedFor) ? openedFor : null;   // picked again once that door is gone
            if (of != c) {
                LOGGER.info("[Autopilot] {} {}: {}", of.pick().kind(), of.pick().room(), of.why());
                c = of;
            }
        }
        Order falling = c == null ? null : fallingDoor(c.pick());
        if (falling != null) {
            LOGGER.info("[Autopilot] tour: {} | {}", tourNames(c), c.why());
            LOGGER.info("{} | pick DOOR cell {} (wither) - {}", head, falling.door(), falling.why());
            return falling;
        }
        // Solo 300: a mob room is cleared before its secrets are taken, then secreted next (AutopilotPlanner.clearFirst).
        // Party keeps routes first (its clears are the team's, after every route); the fixed orders keep theirs.
        AutopilotPlanner.Choice cf = party || ordered ? c : AutopilotPlanner.clearFirst(c, cands, clearedFirst);
        if (cf != c) {
            LOGGER.info("[Autopilot] {} {}: {}", cf.pick().kind(), cf.pick().room(), cf.why());
        }
        if (cf != null && cf != c && cf.pick().kind() == AutopilotPlanner.Kind.CLEAR) {
            clearedFirst = cf.pick().room();
        } else if (cf == null || cf.pick().kind() != AutopilotPlanner.Kind.KEY) {
            clearedFirst = null;
        }
        c = cf;
        AutopilotPlanner.Choice ic = AutopilotPlanner.instaNextDoor(c, cands, tourTravel(), shape, hereKey(layout, rooms));
        if (ic != c) {
            LOGGER.info("[Autopilot] {} {}: {}", ic.pick().kind(), ic.pick().room(), ic.why());
            if (!party && !ordered) {
                clearedFirst = ic.pick().room();   // its secrets come next, as for any Solo clear
            }
            c = ic;
        }
        c = unflipped(c, cands);
        // Ice Fill stopped between two sections because the Quiz showed on the map: the Quiz is opened next
        // (autopilot-quiz-after-icefill-section-1126); Ice Fill's other sections come once Oruo has begun.
        AutopilotPlanner.Choice qc = AutoSecretFeature.iceFillYieldedToQuiz() ? AutopilotPlanner.puzzleFirst(c, cands, "Quiz",
                "Quiz before Ice Fill: Ice Fill stopped between sections for it") : c;
        if (qc != c) {
            LOGGER.info("[Autopilot] {} {}: {}", qc.pick().kind(), qc.pick().room(), qc.why());
            c = qc;
        }
        // Ice Fill held for the Quiz goes after the Quiz in the tour, not where the search put it (acplan-mw-1203).
        if (iceFillWaitsForQuiz(rooms, true)) {
            c = AutopilotPlanner.after(c, "Ice Fill", "Quiz");
        }
        boolean solo300 = !bloodInPlan(mode, false);
        Order keyHere = solo300 && !party && !cfg.isBloodRushOn() && !AutopilotScore.sweeping()
                ? bloodKeyHere(layout, blood, bloodLocked) : null;
        if (keyHere != null) {
            return keyHere;
        }
        Order bloodNow = party || cfg.isBloodRushOn() || c == null || solo300 && AutopilotScore.sweeping() ? null
                : bloodNow(layout, rooms, c, blood, bloodLocked, secreted, solo300);
        if (bloodNow != null) {
            LOGGER.info("{} | pick DOOR cell {} (blood) - {}", head, blood, bloodNow.why());
            setHud("Opening the blood door", bloodNow.why());
            return bloodNow;
        }
        // Clear First with no mob room left on this side, or Party with no secret left on it: a wither door with that work
        // behind it goes before the other phase (acplan2-1121: it secreted, or cleared, while clears or routes waited
        // behind a door).
        AutopilotPlanner.Kind picked = c == null ? null : c.pick().kind();
        wantsBehindDoor = cfg.clearsFirst() && !clearsPhase && picked != AutopilotPlanner.Kind.KEY ? DOOR_FOR_CLEARS
                : party && !cfg.clearsFirst() && picked == AutopilotPlanner.Kind.CLEAR && cands.stream().noneMatch(k
                        -> k.gain() > 0 && (k.kind() == AutopilotPlanner.Kind.SECRET || k.kind() == AutopilotPlanner.Kind.KEY))
                ? DOOR_FOR_SECRETS : 0;
        if (c != null && wantsBehindDoor != 0 && c.pick().kind() != AutopilotPlanner.Kind.KEY) {
            // Not begun (no pick line, nothing timed or credited) until Auto Secret says no door goes first.
            deferred = c;
            deferredHead = head;
            deferredLayout = layout;
            deferredRooms = rooms;
            return new Order(Type.DOOR_FIRST, null, -1, false, false, false, c.pick().describe(), null);
        }
        if (c != null) {
            if (!c.tour().isEmpty()) {
                LOGGER.info("[Autopilot] tour: {} | {} | trips: {} searched, {} estimated", tourNames(c), c.why(),
                        lastMatrix == null ? 0 : lastMatrix.searched(), lastMatrix == null ? 0 : lastMatrix.estimated());
            }
            Order ahead = party || cfg.isBloodRushOn() ? null : doorAhead(layout, rooms, c, secreted);
            if (ahead != null) {
                LOGGER.info("{} | pick DOOR cell {} (wither) - {}", head, ahead.door(), ahead.why());
                return ahead;
            }
            return begin(layout, head, c, rooms);
        }
        // killer560, 2026-11-29: a room its chest counted as cleared that the map does not show is cleared before the finish
        // (and its blood door), not left for the 30 s come-back that never fell due.
        List<String> held = com.killer560.hub.autoclear.ChestClearRule.releaseHeld(layout);
        if (!held.isEmpty()) {
            clearsDone.removeAll(held);
            LOGGER.info("{} | nothing else left, but {} still uncleared on the map - planning again", head, held);
            return decide(layout, rooms, dist, secreted, clearsDone, puzzlesDone);
        }
        // Solo, nothing left on this side but the plan goes on behind a shut wither door: the way there (its door with a key
        // held, or a key in reach), still planning for 300 - not the sweep (acplan-mw-1203: his alpha runs and the sim's mob
        // floors latched "the plan is used up short of 300" at the first wither door and swept every room after it).
        if (!party && !ordered && !AutopilotScore.sweeping() && !laterWork.isEmpty()) {
            AutopilotPlanner.Choice behind = AutopilotPlanner.chooseFastest(false, laterWork,
                    AutopilotPlanner.endingIn(tourTravel(), skipLast),
                    plannedSecrets(s, laterWork), cfg.isClearBeforeSecret(), 3_000_000L, shape, Map.copyOf(trapRoomPart),
                    laterWork);
            Order way = behind == null ? null : frontierDoor(layout, rooms, dist, behind.pick(), secreted);
            if (way != null) {
                LOGGER.info("{} | nothing on this side; pick {} - {}", head, way.type() == Type.DOOR ? "DOOR cell " + way.door()
                        + " (wither)" : "KEY", way.why());
                return way;
            }
        }
        if (doorFalling(layout)) {
            return WAIT_KEY;   // no end of the plan while a door is on its way out: what is behind it shows once it is gone
        }
        if (!party && !AutopilotScore.sweeping() && s.currentTotal() >= 0) {
            // The plan goes on behind a shut wither door and the room just cleared may still be dropping its key: wait for
            // the key's stand instead of latching the sweep one tick before the key shows.
            if (!laterWork.isEmpty() && finishHoldUntilMs != 0 && System.currentTimeMillis() <= finishHoldUntilMs
                    && DungeonKeys.pickups() == pickupsAtClear && !keyStandShows(Minecraft.getInstance())) {
                return WAIT_KEY;
            }
            // The plan still has the saved room and all else it has is behind doors with no key in reach: the saved room now,
            // before the sweep below puts rooms the plan left out in front of it.
            Order saved = heldBack == null || AutoSecretFeature.witherKeyNear(layout, dist)
                    || !(skipPlan == null ? AutopilotScore.usefulSecrets(s) > 0 : skipPlan.contains(heldBack.room()))
                    ? null : beginHeldBack(layout, rooms);
            if (saved != null) {
                return saved;
            }
            // Short of 300 with the plan used up: its need formula assumed work that is not there. Every secret left now
            // counts (rooms skipped or left partly done, never a trap again), then the finish.
            sweepLatch = true;
            return decide(layout, rooms, dist, secreted, clearsDone, puzzlesDone);
        }
        Order key = endBloodKey(layout, bloodLocked);
        if (key != null) {
            return key;
        }
        // Every secret route, clear and go-back is done: now the prince's tomb or crypts Auto Clear left (crypt-step-1204: the
        // nearest first, one room a decision, at any score: a death later takes points back).
        RoomStatus.Room last = null;
        for (RoomStatus.Room r : party ? List.<RoomStatus.Room>of() : rooms) {
            if (AutoClearFeature.princeLaterHas(r.name()) && dist.containsKey(r.room())
                    && (last == null || dist.get(r.room()) < dist.get(last.room()))) {
                last = r;
            }
        }
        if (last != null) {
            princeFinalGiven = true;
            AutoClearFeature.princeNow(last.name());
            AutopilotPlanner.Candidate pc = new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.CLEAR, keyOf(last), 1.0,
                    30, false, -1);
            lastStep = pc;
            return begin(layout, head, new AutopilotPlanner.Choice(pc, "the last step: the prince's tomb or a crypt in "
                    + last.name(), List.of(pc)), rooms);
        }
        if (rooms.stream().anyMatch(AutoSecretFeature::countComing)) {
            return WAIT_KEY;   // no finish on a count still coming: a real miss is gone back to once it is old
        }
        if (SecretFetch.on() && !SecretFetch.lastNow) {
            SecretFetch.lastNow = true;
            for (RoomStatus.Room r : rooms) {
                if (dist.containsKey(r.room()) && secreted.contains(r.name()) && r.unfound() > 0
                        && SecretFetch.leftForLast(r.name())) {
                    LOGGER.info("{} | nothing else left: back to {} for the chest held for last", head, r.name());
                    return Order.of(Type.GO_BACK, r, "the chest held for last");
                }
            }
        }
        LOGGER.info("{} | nothing left it can reach ({} candidate(s), none worth score)", head, cands.size());
        return finish(!party || !AutopilotScore.reached300(s), "nothing left it can reach");
    }

    /** The tour's rooms in order, for the log. */
    private static String tourNames(AutopilotPlanner.Choice c) {
        List<String> t = new ArrayList<>();
        for (AutopilotPlanner.Candidate k : c.tour()) {
            t.add(k.room());
        }
        return String.join(" > ", t);
    }

    /** The last decision left work in rooms behind shut wither doors. */
    static boolean roomsBehindDoors() {
        return !laterRooms.isEmpty();
    }

    /** The room key a wither door was opened for (its work goes next once the door is open), or null. */
    private static String openedFor;

    /** Doors crossed for a room path's length, which counts the room it starts in. */
    private static int hops(int rooms) {
        return rooms == 0 || rooms == Integer.MAX_VALUE ? rooms : rooms - 1;
    }

    /** Wither doors already visited ahead of their turn: one try each, the ordinary visit remains. */
    private static final Set<Integer> aheadTried = new HashSet<>();

    /**
     * A wither door the tour needs later, clicked now when that adds no room step (he stands beside it, or it is on the way
     * to the next room), this side's work running while its blocks fall. Null otherwise.
     */
    private static Order doorAhead(DungeonLayout layout, List<RoomStatus.Room> rooms, AutopilotPlanner.Choice c,
                                   Set<String> secreted) {
        Map<String, Integer> roomOf = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            roomOf.put(keyOf(r), r.room());
        }
        int here = layout.currentRoom();
        int next = roomOf.getOrDefault(c.pick().room(), -1);
        if (here < 0 || next < 0 || c.pick().kind() == AutopilotPlanner.Kind.KEY) {
            return null;
        }
        for (AutopilotPlanner.Candidate k : c.tour()) {
            if (!AutopilotPlanner.isLater(k, laterWork)) {
                continue;
            }
            int door = witherDoorToward(layout, roomOf.getOrDefault(k.room(), -1));
            if (!opensAhead(door, secreted)) {
                return null;
            }
            int there = hops(DungeonMapPathfinder.getDistToDoor(layout, here, door, false));
            int on = hops(DungeonMapPathfinder.getDistToDoor(layout, next, door, false));
            int direct = hops(roomSteps(layout, here, next));
            if (there == Integer.MAX_VALUE || on == Integer.MAX_VALUE || there + on > direct) {
                return null;
            }
            aheadTried.add(door);
            return new Order(Type.DOOR_AHEAD, null, door, false, false, false, "on the way, ahead of " + k.room()
                    + " behind it", null);
        }
        return null;
    }

    /** A shut wither door he can open now, ahead of its turn: a key in hand, the room behind made, and not tried before. */
    private static boolean opensAhead(int door, Set<String> secreted) {
        return door >= 0 && !aheadTried.contains(door) && !DungeonLayout.doorOpening(door)
                && !secreted.contains(AutoSecretFeature.doorName(door)) && !AutoSecretFeature.doorRefused(door, false)
                && WitherDoorOpener.haveKey(Minecraft.getInstance().player)
                && !com.killer560.hub.autoclear.KeyRooms.unmadeBehind(door);
    }

    /** The wither door a puzzle's wait can open: the one the plan's next stop after {@code board} is behind; else -1. */
    static int gapDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, String board, Set<String> secreted) {
        AutopilotPlanner.Candidate next = nextAfter(board);
        if (next == null || rushOwed() || !plansWaits() || !AutopilotPlanner.isLater(next, laterWork)) {
            return -1;
        }
        for (RoomStatus.Room r : rooms) {
            if (keyOf(r).equals(next.room())) {
                int door = witherDoorToward(layout, r.room());
                return opensAhead(door, secreted) ? door : -1;
            }
        }
        return -1;
    }

    static void triedAhead(int door) {
        aheadTried.add(door);
    }

    /** The falling wither door {@code room} (a candidate's key) is behind, or null. */
    static Integer fallingDoorTo(String room) {
        return fallingTo.get(room);
    }

    /**
     * The way to {@code pick}, behind a shut wither door: that door (the first shut one on the way) when a key is held, or
     * a dropped key it can reach; null with neither, or when the door's trip was given up.
     */
    private static Order frontierDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                      AutopilotPlanner.Candidate pick, Set<String> secreted) {
        for (RoomStatus.Room r : rooms) {
            if (!keyOf(r).equals(pick.room())) {
                continue;
            }
            Order o = doorToward(layout, r.room(), dist, displayName(r, pick.room()) + " next in the plan, behind it");
            if (o == null || o.type() == Type.DOOR && secreted.contains(AutoSecretFeature.doorName(o.door()))) {
                return null;
            }
            if (o.type() == Type.DOOR) {
                openedFor = pick.room();
            }
            return o;
        }
        return null;
    }

    /**
     * Whether the plan weighs the blood door, its key and the Watcher's mobs. Never Solo 300 without Blood First: that is the
     * fastest way to 300 score and nothing else (killer560, 2026-12-02: "It does not need to factor blood camp if I wanted
     * it to factor blood camp, I would put it on blood first mode"). The score calculator counts the blood room as done
     * until its clear registers, so 300 is read without it.
     */
    static boolean bloodInPlan(AutoSecretConfig.Mode mode, boolean bloodFirst) {
        return bloodFirst || mode != AutoSecretConfig.Mode.SOLO_300;
    }

    /** Not an order: decide again shortly, a room's key or secret count has not shown yet. Compared by identity. */
    static final Order WAIT_KEY = new Order(Type.FINISH, null, -1, false, false, false, "waiting for a key or a secret count", null);

    /** Set once the plan ran dry short of 300: the sweep (every secret left counts) runs as it does from 300. */
    private static boolean sweepLatch;

    /** The rooms the map does not show cleared yet, for the log. */
    private static String uncounted(List<RoomStatus.Room> rooms) {
        String names = rooms.stream().filter(r -> !r.cleared() && !r.isType("BLOOD") && !r.isType("ENTRANCE"))
                .map(RoomStatus.Room::name).collect(java.util.stream.Collectors.joining(", "));
        return names.isEmpty() ? "the last room" : names;
    }

    /** A clear the plan counted as done has to be done again: under 300 that room is planned before any spare secret. */
    static void clearOwed() {
        sweepLatch = false;
    }

    private static String cryptSaid;
    /** The tab's crypt count when the CRYPT trip under way began. */
    private static int cryptsAtBegin;
    /** Seconds one tomb takes in its room, travel excluded: the warp beside it, the Superboom's answer, the kill. */
    static final double CRYPT_SECONDS = 0.9;

    /**
     * Auto Crypt's candidates: one CRYPT per room it can reach in which {@link AutoCrypt} knows a standing crypt, worth a
     * bonus point a crypt while the tab counts under five (the Prince has his own trip, {@link AutoCrypt#trip}). A room whose
     * route is still to run and has crypt nodes keeps its tombs for that route. Never a room a teammate is in.
     */
    private static List<AutopilotPlanner.Candidate> cryptCandidates(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                                       List<AutopilotPlanner.Candidate> cands, int cryptsLeft) {
        AutoCrypt.learn(Minecraft.getInstance().level, layout, rooms);
        Set<String> routeRooms = new HashSet<>();
        for (AutopilotPlanner.Candidate c : cands) {
            if (c.kind() == AutopilotPlanner.Kind.SECRET && c.crypts() > 0) {
                routeRooms.add(c.room());
            }
        }
        Map<String, AutoCrypt.RoomTombs> known = AutoCrypt.rooms();
        List<AutopilotPlanner.Candidate> out = new ArrayList<>();
        for (RoomStatus.Room r : known.isEmpty() ? List.<RoomStatus.Room>of() : rooms) {
            AutoCrypt.RoomTombs t = known.get(keyOf(r));
            if (t == null || !dist.containsKey(r.room()) || routeRooms.contains(t.roomKey()) || teammateInside(r)
                    || AutoSecretFeature.noPathFromHere(t.roomKey())) {
                continue;
            }
            int tombs = BoomPlan.tombs(t.roomKey(), Math.min(t.crypts(), cryptsLeft));
            if (tombs <= 0) {
                continue;
            }
            // One candidate a room: Auto Clear takes a tomb a visit, and the room is offered again while one stands.
            out.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.CRYPT, t.roomKey(), tombs,
                    travelByKey.getOrDefault(t.roomKey(), 0.0) + CRYPT_SECONDS * Math.max(1, tombs), false, -1, false, tombs));
        }
        return out;
    }

    /** The rooms no open door path reaches yet, the Blood room aside ("A and 2 more"); null when there is none. */
    private static String unreachedRooms(List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        int n = 0;
        String first = null;
        for (RoomStatus.Room r : rooms) {
            if (!dist.containsKey(r.room()) && !r.isType("BLOOD")) {
                first = first == null ? r.name() : first;
                n++;
            }
        }
        return n == 0 ? null : n == 1 ? first : first + " and " + (n - 1) + " more";
    }

    /** Auto Crypt's line for this decision, written only when it differs from the last one. */
    private static void sayCrypt(AutopilotPlanner.Choice c, AutopilotScore.State s, double pointsShort, int known,
                                 String waitsOn) {
        int trips = 0;
        int fromRoutes = 0;
        if (c != null) {
            for (AutopilotPlanner.Candidate k : c.tour()) {
                trips += k.kind() == AutopilotPlanner.Kind.CRYPT ? 1 : 0;
                fromRoutes += k.kind() == AutopilotPlanner.Kind.SECRET ? k.crypts() : 0;
            }
        }
        int heard = ScoreCalculatorFeature.cryptsHeard();
        String line = trips > 0 ? trips + " crypt trip(s) planned"
                : pointsShort <= 0 ? s.currentTotal() >= 300 ? "no crypt trip: " + (heard > 0 ? "five with the kills heard" : "the tab counts five") : "no crypt trip: the score needs no more points"
                : s.crypts() + fromRoutes >= AutopilotScore.CRYPT_CAP ? "no crypt trip: the routes left already give the "
                + Math.max(0, AutopilotScore.CRYPT_CAP - s.crypts()) + " crypt(s) still needed"
                : waitsOn != null ? "no crypt trip yet: " + waitsOn + " still behind a door or unexplored"
                : known == 0 ? "no crypt trip: no crypt position is known in a room it can reach"
                : "no crypt trip: the routes and secrets planned are cheaper";
        ScoreCalculator.Inputs in = ScoreCalculatorFeature.currentInputs();
        // From 300 on the figure is the crypts left to the five, not points the S+ is short of.
        line += String.format(Locale.US, " (tab counts %d, the routes planned give %d, %d known, %.1f %s)",
                in == null ? s.crypts() : in.crypts(), fromRoutes, known, pointsShort,
                s.currentTotal() >= 300 ? "crypt(s) left of five, 300 already reached" : "point(s) short");
        if (heard > 0) {
            line += " +" + heard + " killed, not in the tab yet";
        }
        if (!line.equals(cryptSaid)) {
            cryptSaid = line;
            LOGGER.info("[Autopilot] Auto Crypt: {}", line);
        }
    }

    /** The last step (the prince's tomb) was handed to Auto Clear this run (cryptlast-1203). */
    private static boolean princeFinalGiven;

    /**
     * Solo at 300, the blood door still shut and not part of the plan: its key, then the door (what the 300 finish did),
     * and the run goes on afterwards.
     */
    private static Order bloodAtThreeHundred(DungeonLayout layout, int blood, boolean bloodLocked, Set<String> secreted) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        int here = layout.currentRoom();
        if (bloodInPlan(cfg.getMode(), cfg.isBloodRushOn()) || bloodOpened || !bloodLocked || blood < 0) {
            return null;
        }
        if (DungeonKeys.bloodKey() != 1) {
            return endBloodKey(layout, bloodLocked);
        }
        if (here < 0 || secreted.contains(AutoSecretFeature.doorName(blood))
                || DungeonMapPathfinder.getDistToDoor(layout, here, blood, false) == Integer.MAX_VALUE) {
            return null;
        }
        return new Order(Type.DOOR, null, blood, true, false, false, "300 reached: the blood door", null);
    }

    /** Solo 300 at its end, the blood door still shut and no blood key held: one lying in reach (candidates leave it out). */
    private static Order endBloodKey(DungeonLayout layout, boolean bloodLocked) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (bloodInPlan(cfg.getMode(), cfg.isBloodRushOn()) || !bloodLocked || bloodOpened || DungeonKeys.bloodKey() == 1) {
            return null;
        }
        DungeonKeys.Dropped k = reachableKey(layout, true);
        return k == null ? null : keyOrder(k, "scoring done: the blood key for the blood door");
    }

    /** The Watcher's mobs: seconds from the blood door opening to "That will be enough for now" (his 34 F7 runs of
     *  11-26..30: 48-66, median 56). */
    static final double WATCHER_SECONDS = 56;

    /**
     * Solo, the blood door at its best moment rather than last ({@link AutopilotPlanner#bloodOpenAt}): with the blood key
     * held and the door reachable, the door goes now when no later place on the tour saves more. A room step of detour is
     * priced as a trip's room step ({@link #travelSeconds}); the stop at the door is the same wherever it goes. Null to
     * carry on with the pick, and always while rooms still lie behind a shut wither door (the tour leaves them out, so its clear time reads too short).
     */
    private static Order bloodNow(DungeonLayout layout, List<RoomStatus.Room> rooms, AutopilotPlanner.Choice c, int blood,
                                  boolean bloodLocked, Set<String> secreted, boolean solo300) {
        int here = layout.currentRoom();
        // Only with the key KNOWN to be held: an unread Keys line sent it to the door for 12 clicks, again every 5 s.
        if (bloodOpened || !solo300 && !laterRooms.isEmpty() || blood < 0 || !bloodLocked || here < 0 || DungeonKeys.bloodKey() != 1
                || secreted.contains(AutoSecretFeature.doorName(blood))
                || DungeonMapPathfinder.getDistToDoor(layout, here, blood, false) == Integer.MAX_VALUE) {
            return null;
        }
        List<AutopilotPlanner.Candidate> tour = c.tour().isEmpty() ? List.of(c.pick()) : c.tour();
        Map<String, Integer> roomOf = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            roomOf.put(keyOf(r), r.room());
        }
        int n = tour.size();
        double[] steps = new double[n];
        int[] at = new int[n + 1];
        at[0] = here;
        for (int i = 0; i < n; i++) {
            steps[i] = tour.get(i).seconds();
            at[i + 1] = roomOf.getOrDefault(tour.get(i).room(), at[i]);
        }
        // The door's visit before step i: a trip to it and one on to the next room, instead of the trip straight there
        // (none inside one room); after the last step only the trip to it. Priced per Multi Warp burst (tripSeconds).
        double[] detour = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double toDoor = stepsSeconds(DungeonMapPathfinder.getDistToDoor(layout, at[i], blood, false));
            if (i == n) {
                detour[i] = toDoor;
                continue;
            }
            int direct = roomSteps(layout, at[i], at[i + 1]);
            detour[i] = toDoor + stepsSeconds(DungeonMapPathfinder.getDistToDoor(layout, at[i + 1], blood, false))
                    - (direct == 0 ? 0 : stepsSeconds(direct));
        }
        // Solo 300 counts no Watcher time (bloodInPlan): the door goes at the cheapest place before 300 when that costs no
        // more than one trip into the next room - with Multi Warp nearly anywhere, without it only on the way.
        int best = solo300 ? AutopilotPlanner.bloodOnTheWay(detour, n, stepsSeconds(1))
                : AutopilotPlanner.bloodOpenAt(steps, detour, WATCHER_SECONDS);
        if (best != 0) {
            LOGGER.info("[Autopilot] blood key in hand, door later: best place {} of {} (detours {})", best, n,
                    java.util.Arrays.toString(detour));
            return null;
        }
        if (solo300) {
            return new Order(Type.DOOR, null, blood, true, false, false, String.format(Locale.US, "blood any time (Solo 300): the door on"
                    + " the way (+%.1f s of trip, the least before 300)", detour[0]), null);
        }
        double left = 0;
        for (double s : steps) {
            left += s;
        }
        String why = String.format(Locale.US, "blood any time: the Watcher's ~%.0f s run beside the ~%.0f s of clear left"
                + " (%+.1f s of trip against opening it last)", WATCHER_SECONDS, left,
                detour[0] - (Double.isNaN(detour[n]) ? 0 : detour[n]));
        return new Order(Type.DOOR, null, blood, true, false, false, why, null);
    }

    /**
     * Solo 300: a dropped blood key in the room he stands in while the blood door is shut and reachable over open doors -
     * its trip is the least it will ever be, and the door can then go on the way (solo300-blood-best-1203). Null else.
     */
    private static Order bloodKeyHere(DungeonLayout layout, int blood, boolean bloodLocked) {
        int here = layout.currentRoom();
        if (bloodOpened || !bloodLocked || blood < 0 || here < 0 || DungeonKeys.bloodKey() == 1
                || DungeonMapPathfinder.getDistToDoor(layout, here, blood, false) == Integer.MAX_VALUE) {
            return null;
        }
        DungeonKeys.Dropped k = reachableKey(layout, true);
        return k == null || layout.roomAtWorld(k.x(), k.z()) != here ? null
                : keyOrder(k, "Solo 300: the blood key lies in this room, so the blood door can go on the way");
    }

    /** Room steps between two rooms over open doors, 0 for the same room, {@code Integer.MAX_VALUE} for none. */
    private static int roomSteps(DungeonLayout layout, int a, int b) {
        if (a == b) {
            return 0;
        }
        List<DungeonMapPathfinder.RoomStep> p = DungeonMapPathfinder.findPath(layout, a, b, false);
        return p == null ? Integer.MAX_VALUE : p.size();
    }

    private static Order finish(boolean tryWither, String why) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        boolean party = cfg.getRunMode() == AutoSecretConfig.RunMode.PARTY;
        // The blood door only ever in Solo (Blood First opened it already, if that was on).
        boolean openBlood = !party && !bloodOpened;
        setHud(openBlood ? "Finishing: then the blood door" : "Finishing", why);
        return new Order(Type.FINISH, null, -1, false, tryWither, openBlood, why, null);
    }

    /**
     * Blood First right after a clear, while the next door wants a key the team lacks and none lies in reach: the room's
     * key drops at its last mob's death and reaches the team a moment later, so it waits for it (at most
     * {@link #KEY_DROP_WAIT_MS}) instead of starting another room (sim F7, 2026-11-18: Gold, Buttons and Overgrown were
     * planned 0.3-0.6 s before their key came, then the door).
     */
    static boolean awaitKeyAfterClear(DungeonLayout layout, Map<Integer, Integer> dist) {
        if (clearEndedMs == 0 || System.currentTimeMillis() - clearEndedMs > KEY_DROP_WAIT_MS
                || !AutoSecretConfig.getInstance().isBloodRushOn() || bloodOpened) {
            clearEndedMs = 0;
            return false;
        }
        lastDist = dist;
        bloodFirstWantsKey = false;
        int blood = layout.bloodDoor();
        if (blood >= 0 && !layout.isLocked(blood) || bloodFirstDoor(layout, blood, blood >= 0) != null || !bloodFirstWantsKey) {
            clearEndedMs = 0;
            return false;
        }
        if (clearEndedMs != keyWaitLogged) {
            keyWaitLogged = clearEndedMs;
            LOGGER.info("[Autopilot] Blood First: waiting up to {} ms for the cleared room's key", KEY_DROP_WAIT_MS);
        }
        return true;
    }

    private static long keyWaitLogged;

    /** A key room's last mob died and its key stand reaches the client 1-2 ticks later: "nothing left" waits this long. */
    private static final long FINISH_KEY_WAIT_MS = 500;
    private static long finishHoldUntilMs;
    /** Whether the CLEAR now running is of a room whose last mob may drop a key (a spare one too). */
    private static boolean clearMayDropKey;
    /** {@link DungeonKeys#pickups()} when that CLEAR began: a key picked up during it is the drop the hold waits for
     *  (acplay-1201, his 12-01 run 1: "obtained Blood Key!" came before Granite read cleared, and the hold still waited 19
     *  ticks before the blood door). */
    private static int pickupsAtClear;

    private static boolean keyStandShows(Minecraft client) {
        for (DungeonKeys.Dropped k : DungeonKeys.known(client)) {
            if (!keyGivenUp(k.id())) {
                return true;
            }
        }
        return false;
    }

    /** A clear is over ({@code pickups}: the count when it began): a "nothing left" or a shut wither door waits for its key. */
    static void holdForKey(boolean mayDropKey, int pickups) {
        pickupsAtClear = pickups;
        finishHoldUntilMs = keyHoldAfterClear(mayDropKey, pickups, DungeonKeys.pickups())
                ? System.currentTimeMillis() + FINISH_KEY_WAIT_MS : 0;
    }

    /** True while a "nothing left" decision, right after a key room's clear, waits for its key's stand (bounded). */
    static boolean holdFinishForKey(Minecraft client) {
        if (finishHoldUntilMs == 0 || System.currentTimeMillis() > finishHoldUntilMs || keyStandShows(client)
                || DungeonKeys.pickups() != pickupsAtClear) {
            finishHoldUntilMs = 0;
            return false;
        }
        if (finishHoldSaid != finishHoldUntilMs) {   // once per wait, not on every call during it
            finishHoldSaid = finishHoldUntilMs;
            LOGGER.info("[Autopilot] nothing left, but the cleared room's key is still dropping - waiting up to {} ms", FINISH_KEY_WAIT_MS);
        }
        return true;
    }

    private static long finishHoldSaid;

    /** Whether a "nothing left" after a clear waits for its key: only a room that may drop one, and none was picked up
     *  since the clear began (that pickup was its drop). Public for the testkit (1201-logic-acplay). */
    public static boolean keyHoldAfterClear(boolean mayDropKey, int pickupsAtStart, int pickupsNow) {
        return mayDropKey && pickupsNow == pickupsAtStart;
    }

    /** The wait above ends early once a key stand shows. */
    static boolean finishHoldOver(Minecraft client) {
        return finishHoldUntilMs != 0 && (keyStandShows(client) || DungeonKeys.pickups() != pickupsAtClear);
    }

    private static final long KEY_DROP_WAIT_MS = 1500;
    private static long clearEndedMs;
    /** Whether the CLEAR now running is of a room {@link com.killer560.hub.autoclear.KeyRooms} says holds a key. */
    private static boolean clearHoldsKey;
    private static boolean bloodFirstWantsKey;

    private static Order bloodFirstDoor(DungeonLayout layout, int blood, boolean bloodLocked) {
        int here = layout.currentRoom();
        if (here < 0) {
            return null;
        }
        int door = -1;
        if (blood >= 0) {
            int[] resolved = DungeonMapPathfinder.resolve(layout, here, blood, true);
            if (resolved == null) {
                return null;
            }
            int bloodSide = layout.roomOfCell(resolved[1]);
            List<DungeonMapPathfinder.RoomStep> path = bloodSide == here ? List.of()
                    : DungeonMapPathfinder.findPath(layout, here, bloodSide, true);
            if (path == null) {
                return null;
            }
            for (DungeonMapPathfinder.RoomStep step : path) {
                if (step.door() >= 0 && layout.isLocked(step.door())) {
                    door = step.door();
                    break;
                }
            }
            if (door < 0 && bloodLocked) {
                door = blood;
            }
        } else {
            // The blood door is not on the map yet: the nearest locked wither door (Auto Blood Rush's fallback).
            int bestDist = Integer.MAX_VALUE;
            for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
                if (layout.doorType(idx) != DungeonLayout.DOOR_WITHER || !layout.isLocked(idx)) {
                    continue;
                }
                int d = DungeonMapPathfinder.getDistToDoor(layout, here, idx, true);
                if (d != Integer.MAX_VALUE && d < bestDist) {
                    bestDist = d;
                    door = idx;
                }
            }
        }
        if (door < 0) {
            return null;
        }
        boolean isBlood = layout.doorType(door) == DungeonLayout.DOOR_BLOOD;
        int[] near = DungeonMapPathfinder.resolve(layout, here, door, false);
        if (near == null || near[2] == Integer.MAX_VALUE) {
            return null;   // another door first - the loop above already returned the first one, so this is a blood door
        }
        DungeonKeys.Dropped lying = reachableKey(layout, isBlood);
        boolean key = isBlood ? bloodKeyHeld(DungeonKeys.bloodKey(), lying != null, clearEndedMs != 0)
                : WitherDoorOpener.haveKey(Minecraft.getInstance().player);
        bloodFirstWantsKey = !key;
        if (!key) {
            // A key of that kind on the ground it can reach is the next step (killer560, 2026-10-06: "add in key logic").
            if (lying != null) {
                return keyOrder(lying, "Blood First: the next door wants " + (isBlood ? "the blood key" : "a wither key")
                        + " and one is lying there");
            }
            rushWaits("the next door wants " + (isBlood ? "the blood key" : "a wither key"));
            return null;
        }
        return new Order(Type.DOOR, null, door, isBlood, false, false,
                isBlood ? "Blood First: the blood door is next" : "Blood First: the next wither door on the blood path", null);
    }

    /**
     * Whether Blood First goes for the blood door with {@link DungeonKeys#bloodKey} reading {@code state}. Unknown (-1) counts
     * as held only with no blood key lying in reach and no key room just cleared: it clicked the shut door 12 times and
     * stayed there with the key on the floor behind it (1126-sim-instacost-bloodfirst, 2026-12-02).
     */
    public static boolean bloodKeyHeld(int state, boolean lying, boolean keyRoomJustCleared) {
        return state == 1 || state < 0 && !lying && !keyRoomJustCleared;
    }

    /**
     * The step that opens the way to {@code room} when it is behind a locked door (killer560, 2026-10-20, the Quiz: "it
     * should have focused quiz from the start prioritizing opening it as fast as possible"): the first locked door on the
     * room path from here (locked doors counted passable), when it is a wither door and the team has a key; else a wither
     * key lying in a room it can reach. Null when the room is reachable already, no path is on the map, the first locked
     * door is the blood door (never opened for this), or there is no key - the run goes on meanwhile and asks again.
     */
    static Order doorToward(DungeonLayout layout, int room, Map<Integer, Integer> dist, String label) {
        int door = witherDoorToward(layout, room);
        if (door < 0) {
            return null;
        }
        lastDist = dist;
        // Every shut door on the way is already falling: it wants no key any more.
        if (!WitherDoorOpener.haveKey(Minecraft.getInstance().player) && !wayFalling(layout, room)) {
            DungeonKeys.Dropped lying = reachableKey(layout, false);
            return lying == null ? null : keyOrder(lying, label + ": the wither door on the way wants a key and one is"
                    + " lying there");
        }
        setHud("Opening the way to the " + layout.name(room), label);
        return new Order(Type.DOOR, null, door, false, false, false, label + ": the wither door on the way", null);
    }

    /** The first shut door on the room path from here to {@code room}, when it is a wither door he can walk up to; else -1. */
    static int witherDoorToward(DungeonLayout layout, int room) {
        int here = layout.currentRoom();
        List<DungeonMapPathfinder.RoomStep> path = here < 0 || room < 0 || room == here ? null
                : DungeonMapPathfinder.findPath(layout, here, room, true);
        if (path == null) {
            return -1;
        }
        for (DungeonMapPathfinder.RoomStep step : path) {
            if (step.door() >= 0 && layout.isLocked(step.door())) {
                int[] near = layout.doorType(step.door()) != DungeonLayout.DOOR_WITHER ? null
                        : DungeonMapPathfinder.resolve(layout, here, step.door(), false);
                return near == null || near[2] == Integer.MAX_VALUE ? -1 : step.door();
            }
        }
        return -1;
    }

    /**
     * A puzzle seen behind a shut wither door is opened for as soon as the team holds a wither key
     * (autopilot-witherdoor-for-puzzle-1126, killer560 2026-11-26: "it can now see Icefill, yet it's not opening a wither
     * door to go and actually do Icefill early"; his 8:55 PM F7 held the key from 20:55:44 and did the whole near side
     * first, the door only at "Nothing left on this side" 20:57:34). The door has to be opened for the puzzle either way,
     * so opening it now costs only the stop at it, and every room past it joins the plan instead of waiting for the end.
     * The Quiz first; Ice Fill not while it waits for the Quiz; never while the rush owes the blood door; a door
     * whose trip failed is left to the finish. Null when nothing applies.
     */
    static Order puzzleDoor(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist,
                            Set<String> secreted) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (!cfg.isDoPuzzles() || rushOwed()
                || !WitherDoorOpener.haveKey(Minecraft.getInstance().player)) {
            return null;
        }
        for (int pass = 0; pass < 2; pass++) {
            for (RoomStatus.Room r : rooms) {
                if (!r.isType("PUZZLE") || "Quiz".equals(r.name()) != (pass == 0) || dist.containsKey(r.room())
                        || puzzleFinished(r) || !autoFor(r.name())
                        || "Ice Fill".equals(r.name()) && iceFillWaitsForQuiz(rooms, true)) {
                    continue;
                }
                Order o = doorToward(layout, r.room(), dist, "Puzzle " + r.name() + " behind it, a key held");
                if (o != null && o.type() == Type.DOOR && !secreted.contains(AutoSecretFeature.doorName(o.door()))) {
                    openedFor = keyOf(r);
                    return o;
                }
            }
        }
        return null;
    }

    /** The way to {@code room} from here when every shut door on it is a wither door; null otherwise. */
    private static List<DungeonMapPathfinder.RoomStep> pathPastWitherDoors(DungeonLayout layout, int room) {
        int here = layout.currentRoom();
        List<DungeonMapPathfinder.RoomStep> path = here < 0 || room == here ? null
                : DungeonMapPathfinder.findPath(layout, here, room, true);
        if (path == null) {
            return null;
        }
        for (DungeonMapPathfinder.RoomStep step : path) {
            if (step.door() >= 0 && layout.isLocked(step.door()) && layout.doorType(step.door()) != DungeonLayout.DOOR_WITHER) {
                return null;
            }
        }
        return path;
    }

    /** The room that still holds the key to the last shut door on {@code path} which the {@code keys} at hand do not open; -1: none known. */
    private static int keyRoom(DungeonLayout layout, List<DungeonMapPathfinder.RoomStep> path,
                               List<com.killer560.hub.autoclear.KeyRooms.Guard> guards, int keys) {
        int out = -1;
        for (DungeonMapPathfinder.RoomStep step : path) {
            if (step.door() < 0 || !layout.isLocked(step.door()) || keys-- > 0) {
                continue;
            }
            for (com.killer560.hub.autoclear.KeyRooms.Guard g : guards) {
                out = g.door() == step.door() ? g.room() : out;
            }
        }
        return out;
    }

    /** Rooms of this decision behind a wither door that is already falling and no other shut door: room key to door cell. */
    private static final Map<String, Integer> fallingTo = new java.util.HashMap<>();

    /** Ticks a wither door's blocks stand as barriers before they go. */
    static final int DOOR_FALL_TICKS = 14;

    /** Ticks until a door the server is taking away is gone (at least 1), or 0 while it is shut or open. */
    static int doorFallLeft(int door) {
        return !DungeonLayout.doorOpening(door) ? 0
                : Math.max(1, DOOR_FALL_TICKS - com.killer560.hub.livemap.autoclear.LevelEtherGrid.gateAge(DungeonLayout.doorBlock(door)));
    }

    /** The first shut door on {@code path} when every shut one on it is already falling, or -1. */
    private static int fallingDoorOn(DungeonLayout layout, List<DungeonMapPathfinder.RoomStep> path) {
        int door = -1;
        for (DungeonMapPathfinder.RoomStep step : path) {
            if (step.door() >= 0 && layout.isLocked(step.door())) {
                if (!DungeonLayout.doorOpening(step.door())) {
                    return -1;
                }
                door = door < 0 ? step.door() : door;
            }
        }
        return door;
    }

    /** Whether nothing but wither doors that are already falling is shut on the way to {@code room}. */
    private static boolean wayFalling(DungeonLayout layout, int room) {
        List<DungeonMapPathfinder.RoomStep> path = pathPastWitherDoors(layout, room);
        return path != null && fallingDoorOn(layout, path) >= 0;
    }

    /** {@code dist} with the rooms behind a falling wither door as well: what he can reach once it is gone. */
    static Map<Integer, Integer> distOnceOpen(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        if (!doorFalling(layout)) {
            return dist;
        }
        Map<Integer, Integer> out = new java.util.HashMap<>(dist);
        for (RoomStatus.Room r : rooms) {
            List<DungeonMapPathfinder.RoomStep> path = dist.containsKey(r.room()) ? null : pathPastWitherDoors(layout, r.room());
            if (path != null && fallingDoorOn(layout, path) >= 0) {
                out.put(r.room(), path.size() - 1);
            }
        }
        return out;
    }

    /** A wither door he can get to is on its way out. */
    private static boolean doorFalling(DungeonLayout layout) {
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (layout.doorType(idx) == DungeonLayout.DOOR_WITHER && layout.isLocked(idx) && DungeonLayout.doorOpening(idx)
                    && DungeonMapPathfinder.getDistToDoor(layout, layout.currentRoom(), idx, false) != Integer.MAX_VALUE) {
                return true;
            }
        }
        return false;
    }

    /** {@code pick} lies behind a falling wither door: to that door, where the pick is made again as it clears; else null. */
    private static Order fallingDoor(AutopilotPlanner.Candidate pick) {
        Integer door = fallingTo.get(pick.room());
        return door == null ? null : new Order(Type.DOOR, null, door, false, false, false, pick.kind() + " " + pick.room()
                + " is next, behind it, and it is gone in " + doorFallLeft(door) + " tick(s)", null);
    }

    /**
     * Auto Secret did something other than what the last decision picked (a Quiz step, a chest-rule come-back): that
     * action never ran, so it is dropped unlogged and unlearned rather than timed as if it had.
     */
    static void dropCurrent(String why) {
        if (current != null) {
            LOGGER.info("[Autopilot] {} {} not done - {}", current.kind(), current.room(), why);
            if (current.kind() == AutopilotPlanner.Kind.CRYPT || current.kind() == AutopilotPlanner.Kind.PRINCE) {
                AutoCrypt.tried(current.room(), -1);
                AutoCrypt.nothingOpened(current.room(), false);
            }
        }
        current = null;
        currentFailed = false;
        currentPaused = false;
        badTry = null;
    }

    /** Keys on the ground it has given up on (twice not picked up from as close as it could stand), by entity id. */
    private static final Set<Integer> keysGivenUp = new HashSet<>();
    private static final java.util.Map<Integer, Integer> keyTries = new java.util.HashMap<>();
    /** The decision's dropped keys, from {@link #candidates}. */
    private static List<DungeonKeys.Dropped> lyingKeys = List.of();
    private static Map<Integer, Integer> lastDist = Map.of();

    /** A dropped key of that kind in a room it can reach, nearest first, or null. */
    private static DungeonKeys.Dropped reachableKey(DungeonLayout layout, boolean blood) {
        DungeonKeys.Dropped best = null;
        double bestD = Double.MAX_VALUE;
        Minecraft client = Minecraft.getInstance();
        for (DungeonKeys.Dropped k : DungeonKeys.known(client)) {
            if (k.blood() != blood || keysGivenUp.contains(k.id())) {
                continue;
            }
            int room = layout.roomAtWorld(k.x(), k.z());
            if (room < 0 || !lastDist.containsKey(room)) {
                continue;
            }
            double d = client.player == null ? 0 : client.player.position().distanceToSqr(k.x(), k.y(), k.z());
            if (d < bestD) {
                bestD = d;
                best = k;
            }
        }
        return best;
    }

    private static Order keyOrder(DungeonKeys.Dropped k, String why) {
        setHud("Picking up the " + (k.blood() ? "Blood Key" : "Wither Key"), why);
        LOGGER.info(String.format(Locale.US, "[Autopilot] pick KEY %s at %.1f %.1f %.1f - %s", k.blood() ? "blood" : "wither",
                k.x(), k.y(), k.z(), why));
        return new Order(Type.KEY, null, -1, k.blood(), false, false, why, k);
    }

    /** Whether Auto Secret has given up on this dropped key (twice not picked up from as close as it could stand). */
    static boolean keyGivenUp(int entityId) {
        return keysGivenUp.contains(entityId);
    }

    /** Auto Secret went for a key and it is still lying there afterward: twice, and that key is left alone. */
    static void keyNotTaken(int entityId) {
        if (keyTries.merge(entityId, 1, Integer::sum) >= 2) {
            keysGivenUp.add(entityId);
        }
    }

    /** The room whose route was started on an expected insta clear ({@link AutopilotPlanner#instaRoute}), or null. */
    private static String instaRouted;
    /** The last decision's rooms credited an insta clear, and the seconds each saves. */
    private static Map<String, Double> credited = Map.of();

    /** The route of an expected insta clear is over and the map still shows the room uncleared: its clear goes now, while he
     *  is in it. Asked once per such route. */
    private static AutopilotPlanner.Choice unflipped(AutopilotPlanner.Choice c, List<AutopilotPlanner.Candidate> cands) {
        String room = instaRouted;
        instaRouted = null;
        if (stcSecretsLeft) {
            return c;   // a missed insta clear waits for the clears phase (stcback-1202)
        }
        AutopilotPlanner.Choice u = AutopilotPlanner.unflippedFirst(c, cands, room);
        if (u != c) {
            LOGGER.info("[Autopilot] insta clear: {} was not flipped by the end of its route - Auto Clear now", room);
        }
        return u;
    }

    /** A route trip to {@code name} clears a key room first (AutoSecretFeature.keyRoomFirst): the map shows {@code name}
     *  meanwhile and its insta clear is lost, so the clear pick keeps its trip (1126-sim-instacost-icefill, Gold past Mines). */
    private static boolean keyRoomBefore(DungeonLayout layout, String name, List<RoomStatus.Room> rooms) {
        for (RoomStatus.Room r : rooms) {
            if (keyOf(r).equals(name)) {
                return AutoSecretFeature.keyRoomFirst(layout, r) != null;
            }
        }
        return false;
    }

    private static Order begin(DungeonLayout layout, String head, AutopilotPlanner.Choice c, List<RoomStatus.Room> rooms) {
        AutopilotPlanner.Choice ir = AutopilotPlanner.instaRoute(c, credited.keySet(),
                n -> secretsWanted(n) && !keyRoomBefore(layout, n, rooms));
        instaRouted = ir == c ? null : ir.pick().room();
        if (instaRouted != null) {
            LOGGER.info("[Autopilot] insta clear: {} starts with its route", instaRouted);
        }
        c = ir;
        AutopilotPlanner.Candidate p = c.pick();
        Order falling = fallingDoor(p);
        if (falling != null) {
            clearedFirst = null;   // nothing was begun
            LOGGER.info("{} | pick DOOR cell {} (wither) - {}", head, falling.door(), falling.why());
            return falling;
        }
        List<String> ranked = new ArrayList<>();
        for (AutopilotPlanner.Candidate k : c.ranked()) {
            ranked.add(k.describe());
        }
        LOGGER.info("{} | pick {} - {} | ranked: {}", head, p.describe(), c.why(), String.join("; ", ranked));
        publishPlan(layout, c);
        lastTour = c.tour().isEmpty() ? c.ranked() : c.tour();
        RoomStatus.Room room = null;
        for (RoomStatus.Room r : rooms) {
            if (keyOf(r).equals(p.room())) {
                room = r;
            }
        }
        current = p;
        List<String> planned = new ArrayList<>();
        for (AutopilotPlanner.Candidate k : c.tour()) {
            if (k != p) {
                planned.add(k.kind() + ":" + k.room());
            }
        }
        PartyLoop.setTask(p.kind() + ":" + p.room(), planned);
        // Only a room holding a shut door's key drops one at its last death; any other clear has nothing to wait for.
        // A Blood First rush room counts too: a quick clear ends before the map shows the door its key opens (guardOf is
        // still null then), and the key came 0.3-0.6 s after the clear while another room was already planned.
        clearHoldsKey = p.kind() == AutopilotPlanner.Kind.CLEAR && room != null
                && (com.killer560.hub.autoclear.KeyRooms.guardOf(layout, room.room()) != null
                || p.rushIndex() >= 0 && com.killer560.hub.autoclear.KeyRooms.mayHoldKey(layout, room.room()));
        clearMayDropKey = p.kind() == AutopilotPlanner.Kind.CLEAR && room != null
                && com.killer560.hub.autoclear.KeyRooms.mayHoldKey(layout, room.room());
        pickupsAtClear = DungeonKeys.pickups();
        // A failure noted while no action was open (after closeAction, say) belongs to no action, not to this one.
        currentFailed = false;
        currentStartMs = System.currentTimeMillis();
        if (p.kind() == AutopilotPlanner.Kind.KEY) {
            int id = Integer.parseInt(p.room().substring(p.room().indexOf('#') + 1));
            currentTravel = travelByKey.getOrDefault(p.room(), 0.0);
            for (DungeonKeys.Dropped k : lyingKeys) {
                if (k.id() == id) {
                    setHud("Picking up the " + (k.blood() ? "Blood Key" : "Wither Key"), c.why());
                    return new Order(Type.KEY, null, -1, k.blood(), false, false, c.why(), k);
                }
            }
            return finish(true, "the key it chose is gone");
        }
        currentTravel = travelByKey.getOrDefault(p.room(), 0.0);
        if ((p.kind() == AutopilotPlanner.Kind.CRYPT || p.kind() == AutopilotPlanner.Kind.PRINCE) && room != null) {
            AutoCrypt.tried(p.room(), 1);
            AutoCrypt.nothingOpened(p.room(), p.kind() == AutopilotPlanner.Kind.CRYPT);
            cryptsAtBegin = ScoreCalculatorFeature.tabCrypts(Minecraft.getInstance());
            AutoClearFeature.princeNow(room.name());
            LOGGER.info(String.format(Locale.US, "[Autopilot] Auto Crypt: going for %s in %s (%.1f pt(s) in ~%.1f s, tab"
                    + " crypts %d)", p.kind() == AutopilotPlanner.Kind.PRINCE ? "the Prince" : "a tomb", room.name(), p.gain(),
                    p.seconds(), cryptsAtBegin));
        }
        if (p.kind() == AutopilotPlanner.Kind.SECRET && room != null && trapRooms.contains(p.room())) {
            LOGGER.info("[Autopilot] trap {}: Auto Trap plays its path", room.name());
        }
        String verb = switch (p.kind()) {
            case SECRET -> "Secreting";
            case CLEAR -> "Clearing";
            case PUZZLE -> "Puzzle";
            case EXPLORE -> "Exploring";
            case KEY -> "Key";
            case CRYPT -> "Crypt in";
            case PRINCE -> "Prince in";
        };
        setHud(verb + " " + displayName(room, p.room()), String.format(Locale.US, "%.1f pts in ~%.0f s - %s", p.gain(),
                p.seconds(), c.why()));
        Type t = switch (p.kind()) {
            case SECRET -> p.goBack() ? Type.GO_BACK : Type.SECRET;
            case CLEAR -> Type.CLEAR;
            case PUZZLE -> Type.PUZZLE;
            case EXPLORE -> Type.EXPLORE;
            case KEY -> Type.KEY;
            case CRYPT, PRINCE -> Type.CLEAR;   // Auto Clear's tomb step (princeNow)
        };
        if (t == Type.EXPLORE && room != null) {
            explored.add(room.mainTile());
        }
        return room == null ? finish(true, "the chosen room left the map") : Order.of(t, room, c.why());
    }

    /**
     * The ranked candidates this decision weighed, for the Auto Routes Progress HUD ({@link com.killer560.hub.autoroutes.RunPlan}):
     * the pick first (candidates arrive best first); a dropped key is not a room so it is left out.
     */
    private static void publishPlan(DungeonLayout layout, AutopilotPlanner.Choice c) {
        List<String> rooms = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        // Then the work it cannot pick yet, behind shut wither doors (autopilot-tracker-alldoors-1126, killer560 2026-11-26:
        // "it should show every room there, and then the plus X amount more, and the time for it overall"), with its time
        // and the doors' (each stop and click, and a key still to find) in the total.
        double eta = AutopilotPlanner.estimateSeconds(c, tourTravel());
        for (AutopilotPlanner.Candidate k : laterWork) {
            // A room behind a door that the Solo tour already holds is in its estimate (ap-roompick-1130); the doors are added below.
            eta += k.gain() > 0 && !c.tour().contains(k) ? Math.max(0.0, k.seconds()) : 0.0;
        }
        if (!laterRooms.isEmpty() && Minecraft.getInstance().player != null) {
            eta += AutoClearFeature.witherDoorSeconds(Minecraft.getInstance(), layout, laterRooms);
        }
        List<AutopilotPlanner.Candidate> all = new ArrayList<>(c.ranked());
        all.addAll(laterWork);
        for (AutopilotPlanner.Candidate k : all) {
            if (k.kind() == AutopilotPlanner.Kind.KEY) {
                continue;
            }
            rooms.add(k.room().startsWith("Unknown@") ? "an unexplored room" : k.room());
            tags.add(switch (k.kind()) {
                case SECRET -> "Secret";
                case CLEAR -> "Clear";
                case PUZZLE -> "Puzzle";
                case EXPLORE -> "Explore";
                case KEY -> "Key";
                case CRYPT -> "Crypt";
                case PRINCE -> "Prince";
            });
        }
        eta = ClearEta.now(DungeonState.getFloor(), rooms.size(), eta);
        com.killer560.hub.autoroutes.RunPlan.publish(com.killer560.hub.autoroutes.RunPlan.Source.AUTOPILOT, rooms, tags,
                actionsDone, eta);
        LOGGER.info(String.format(Locale.US, "[Autopilot] estimated time to finish: %.1f s (%d action(s) left)", eta,
                rooms.size()));
    }

    private static String displayName(RoomStatus.Room r, String key) {
        return r == null ? key : "Unknown".equals(r.name()) ? "an unexplored room" : r.name();
    }

    /** Left at once this many times running, nothing scored between: not picked again until the score or secrets move. */
    private static final int SPIN_LIMIT = 3;
    private static final double SPIN_SECONDS = 0.8;
    /** The score and secrets found at the last decision. */
    private static String scoreMark = "";
    private static String spun = "";
    private static int spins;

    private static void noteLeft(AutopilotPlanner.Candidate c, double took) {
        String left = c.kind() + " " + c.room() + " at " + scoreMark;
        spins = took >= SPIN_SECONDS ? 0 : left.equals(spun) ? spins + 1 : 1;
        spun = left;
        if (spins == SPIN_LIMIT) {
            LOGGER.info("[Autopilot] {} left at once {} times with nothing scored - not picked again until that changes",
                    left, spins);
        }
    }

    private static boolean spinning(AutopilotPlanner.Candidate c) {
        return spins >= SPIN_LIMIT && spun.equals(c.kind() + " " + c.room() + " at " + scoreMark);
    }

    /** The last action is over (a new decision is being made): log it beside its estimate, and learn from it. */
    private static void closeCurrent() {
        if (current == null) {
            return;
        }
        boolean failed = currentFailed;
        currentFailed = false;
        double took = (System.currentTimeMillis() - currentStartMs) / 1000.0;
        if (currentPaused) {
            // Left mid-way for other work (Leave Rooms Early): the action resumes later, so its time so far is no estimate.
            currentPaused = false;
            LOGGER.info(String.format(Locale.US, "[Autopilot] left mid-way: %s %s after %.1f s - not done, not learned from",
                    current.kind(), current.room(), took));
            noteLeft(current, took);
            current = null;
            return;
        }
        if (badTry != null && badTry.equals(current.room())) {
            badRoomOutcome(current, took);   // an insta attempt teaches no clear time, hit or miss
            current = null;
            return;
        }
        // The Prince or a crypt opened in the same visit is no part of what the room takes to clear.
        double clearTook = took - (current.kind() == AutopilotPlanner.Kind.CLEAR
                ? com.killer560.hub.autoclear.RoomClock.endedTombSeconds(current.room()) : 0);
        double work = Math.max(AutopilotEstimates.WORK_FLOOR, clearTook - currentTravel);
        spins = 0;
        // A failed trip is not a done action (ap-tripfail-done-1122: "done PUZZLE Three Weirdos" was logged for a trip that
        // never got there; the puzzle was solved 20 s later).
        LOGGER.info(String.format(Locale.US, "[Autopilot] %s %s %s %s %.1f s (estimated %.1f s, travel ~%.1f s)%s",
                failed ? "trip failed:" : "done", current.kind(), current.room(), failed ? "after" : "in", took,
                current.seconds(), currentTravel, failed ? " - not done, not learned from"
                        : String.format(Locale.US, " | estimate x%.2f of real", current.seconds() / Math.max(0.1, took))));
        if (current.kind() == AutopilotPlanner.Kind.CRYPT) {
            LOGGER.info("[Autopilot] Auto Crypt: tomb trip in {} {} - tab crypts {} -> {}", current.room(),
                    failed ? "not reached" : "done", cryptsAtBegin, ScoreCalculatorFeature.tabCrypts(Minecraft.getInstance()));
        }
        if (current.kind() == AutopilotPlanner.Kind.PRINCE) {
            LOGGER.info("[Autopilot] Auto Crypt: the Prince in {} {}", current.room(), ScoreCalculatorFeature.isPrinceKilled()
                    ? "is dead" : failed ? "was not reached" : "is still alive");
        }
        if (failed) {
            AutoCrypt.nothingOpened(current.room(), false);
            current = null;
            return;
        }
        actionsDone++;
        // An insta clear's time says nothing about killing the room (instapick-1202: it had taught Wizard's clear 0.1 of its cost).
        boolean flippedAlone = current == lastStep || current.kind() == AutopilotPlanner.Kind.CLEAR
                && com.killer560.hub.autoclear.RoomClock.endedWithoutKill(current.room());
        if (current.kind() == AutopilotPlanner.Kind.CLEAR) {
            if (!flippedAlone) {
                clearSeconds = learnClear(clearSeconds, clearsLearned++, work);
            }
            clearEndedMs = clearHoldsKey ? System.currentTimeMillis() : 0;
            holdForKey(clearMayDropKey, pickupsAtClear);
        }
        if (!flippedAlone) {
            AutopilotEstimates.learn(AutopilotEstimates.key(current), clearTook, current.seconds(), currentTravel);
        }
        current = null;
    }

    static double learnClear(double mean, int learned, double work) {
        double w = Math.max(CLEAR_LEARN_MIN, 1.0 / (learned + 2));
        return mean * (1 - w) + work * w;
    }

    /** The action's trip failed: its time says nothing about how long the work takes. */
    static void noteFailed() {
        currentFailed = true;
    }

    private static boolean currentFailed;
    private static boolean currentPaused;

    /** The action under way is a room's secret route (a fresh one or a go-back), not a trap room's Auto Trap route. */
    static boolean currentIsSecretRoute() {
        AutopilotPlanner.Candidate c = current;
        return c != null && c.kind() == AutopilotPlanner.Kind.SECRET && !trapRooms.contains(c.room());
    }

    /** The action is left before it is over and taken up again later (Leave Rooms Early). */
    static void notePaused() {
        currentPaused = current != null;
    }

    /** Whether Skip Unnecessary Secrets' plan takes {@code room}'s secrets (true while there is no plan). */
    static boolean secretsWanted(String room) {
        return skipPlan == null || skipPlan.contains(room);
    }

    /** The last decision's whole tour. */
    private static List<AutopilotPlanner.Candidate> lastTour = List.of();

    /**
     * The tour still has {@code r}'s puzzle or its secret route, so a puzzle's wait may be spent on it. A trap room's Auto Trap
     * is set to the mode it was planned with.
     */
    static boolean inTour(RoomStatus.Room r) {
        String key = keyOf(r);
        AutopilotPlanner.Kind kind = r.isType("PUZZLE") ? AutopilotPlanner.Kind.PUZZLE : AutopilotPlanner.Kind.SECRET;
        if (lastTour.stream().noneMatch(k -> k.kind() == kind && k.gain() > 0 && !k.goBack() && k.room().equals(key))) {
            return false;
        }
        return true;
    }

    /** Actions finished this run (the Auto Routes Progress HUD's done count; a failed trip is not one). */
    private static int actionsDone;

    /** The action ended without doing its work (given up, timed out): not done, not learned from. */
    static void noteNotDone() {
        // An insta try's miss is still judged: it keeps the room from being tried again.
        if (current != null && !current.room().equals(badTry)) {
            currentPaused = true;
        }
    }

    /** Auto Secret stopped mid-action (him, a death, the run over): that is not the room's own end. */
    static void onStopped() {
        stcSecretsLeft = false;
        badTry = null;
        notePaused();
        closeCurrent();
        // Plain Auto Secret reads the score model too: the sweep and the given-up points end with the pilot.
        AutopilotScore.setSweep(false);
        AutopilotScore.setUndone(0);
    }

    /** Auto Secret is about to take a step of its own (the Quiz): the last action is over, logged and learned from. */
    static void closeAction() {
        closeCurrent();
    }

    /** Seconds Water Board's chest, left for later, would still be locked if he went straight to it (the last decision's). */
    private static double chestWait;
    /** Each candidate room's travel estimate from the last decision, by {@link #keyOf}. */
    private static final Map<String, Double> travelByKey = new java.util.HashMap<>();
    /** What the last decide left to teammates, so the line is logged once per change. */
    private static Set<String> lastLoopSkipped = Set.of();

    /**
     * What a room with a route is offered as: a secret pick, or - its rotation not known yet - one visit to load it. Visited for
     * it and still without one (his Pipes 12-04 3:42:38, found 5 s later) it is offered as nothing: it was picked, "could not
     * warp to its start node" and the room counted as done; it comes back the moment the map names the rotation.
     */
    static AutopilotPlanner.Kind secretKind(boolean noRotation, boolean explored) {
        return !noRotation ? AutopilotPlanner.Kind.SECRET : explored ? null : AutopilotPlanner.Kind.EXPLORE;
    }

    private static List<AutopilotPlanner.Candidate> candidates(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                               Map<Integer, Integer> dist, Set<String> secreted,
                                                               Set<String> clearsDone, Set<String> puzzlesDone,
                                                               AutopilotScore.State s, boolean party) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        List<AutopilotPlanner.Candidate> out = new ArrayList<>();
        Map<String, Double> travelAll = new java.util.HashMap<>();
        digsIn.clear();
        travelByKey.clear();
        trapRooms.clear();
        trapRoomPart.clear();
        secretsIn.clear();
        fallingTo.clear();
        heldBack = null;
        lastHere = hereKey(layout, rooms);
        chestWait = 0;
        boolean routes = AutoRoutesConfig.getInstance().isEnabled();
        if (!routes && !noRoutesSaid) {
            noRoutesSaid = true;
            AutoSecretFeature.sayAutopilot("Auto Routes is off - no secret routes this run");
        }
        boolean clears = AutoClearFeature.isAvailable();
        if (!clears && !noClearSaid) {
            noClearSaid = true;
            AutoSecretFeature.sayAutopilot("Auto Clear is off - no room clears this run (Solo cannot reach 300 without them)");
        }
        List<Integer> rush = AutoClearFeature.bloodRushRooms(layout);
        BoomPlan.make(layout, rooms, secreted, s, party);
        realTravel = realTravel(layout, rooms, dist);
        // Who in the party owns which task this decide (nobody, alone).
        PartyLoop.plan(layout, rooms);
        boolean leaveRush = PartyLoop.leaveRush();
        boolean bigRoom = rooms.stream().anyMatch(x -> x.unfound() >= 3 && dist.containsKey(x.room())
                && !secreted.contains(x.name()));
        Set<String> loopSkipped = new java.util.TreeSet<>();
        int useful = AutopilotScore.usefulSecrets(s);
        List<AutopilotPlanner.Candidate> later = new ArrayList<>();
        Map<String, Double> pastTravel = new java.util.HashMap<>();
        Map<String, RoomTour.Site> pastSites = new java.util.HashMap<>();
        Map<String, String> pastKeys = new java.util.HashMap<>();
        List<com.killer560.hub.autoclear.KeyRooms.Guard> guards = com.killer560.hub.autoclear.KeyRooms.guards(layout);
        int keysNow = Math.max(DungeonKeys.witherKeys(), WitherDoorOpener.haveKey(Minecraft.getInstance().player) ? 1 : 0)
                + (reachableKey(layout, false) != null ? 1 : 0);
        for (RoomStatus.Room r : rooms) {
            Integer steps = dist.get(r.room());
            List<AutopilotPlanner.Candidate> into = out;
            double doorSeconds = 0;
            if (steps == null) {
                // Behind a shut wither door: listed and timed for the plan (later), never picked from here.
                List<DungeonMapPathfinder.RoomStep> path = pathPastWitherDoors(layout, r.room());
                if (path == null) {
                    continue;   // no way on the map, or only through the blood door
                }
                steps = path.size();
                int falling = rushOwed() ? -1 : fallingDoorOn(layout, path);
                if (falling >= 0) {
                    // That door is already on its way out: a room like any other, once it is gone.
                    fallingTo.put(keyOf(r), falling);
                    doorSeconds = doorFallLeft(falling) / 20.0;
                } else {
                    into = later;
                    int keyRoom = keyRoom(layout, path, guards, keysNow);
                    for (RoomStatus.Room k : rooms) {
                        if (k.room() == keyRoom && keyRoom != r.room()) {
                            pastKeys.put(keyOf(r), keyOf(k));
                        }
                    }
                }
            }
            Double real = into == out ? realTravel.get(keyOf(r)) : null;
            double trip = real != null ? real : travelSeconds(layout, r, steps);
            double travel = trip + doorSeconds;
            boolean mate = teammateInside(r);
            int rushIndex = rush == null ? -1 : rush.indexOf(r.room());
            String key = keyOf(r);
            // In a party a clear another member owns, or a rush room while another member rushes, is theirs.
            boolean clearTheirs = PartyLoop.takenByOther("CLEAR:" + key) || leaveRush && rushIndex >= 0;
            travelAll.put(key, travel);
            if (into == out) {
                travelByKey.put(key, travel);
            } else if (!party) {
                pastTravel.put(key, trip);
            }
            if ((into == later || doorSeconds > 0) && !party) {
                RoomTour.Site site = "Unknown".equals(r.name()) ? null : tileSite(r);
                if (site != null) {
                    pastSites.put(key, site);
                }
            }
            // Maze, Boulder and Trap rooms are fine since autopilot2: once the work there is over Auto Secret permits the
            // map to path back out (AutoClearUtils.permitLeave), so a trap route or a Boulder / Teleport Maze auto no
            // longer strands the run.
            if ("Unknown".equals(r.name())) {
                if (!explored.contains(r.mainTile())) {
                    // Unidentified: going there identifies it; worth about half a room until it is known.
                    into.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.EXPLORE, key,
                            AutopilotScore.roomValue(s) * 0.5, travel, mate, -1));
                }
                continue;
            }
            if (r.isType("TRAP")) {
                // Trap rooms only through Auto Trap (killer560, 2026-10-06: "it will use auto trap to do trap rooms"),
                // and only with a route for the mode this run wants; otherwise left out, as before.
                trapCandidate(into, r, key, travel, s, party, routes, secreted, mate, rushIndex, offStart(layout, r));
                continue;
            }
            boolean secretTheirs = PartyLoop.takenByOther("SECRET:" + key) || PartyLoop.leaveSmall(key, r.unfound(), bigRoom);
            if (secretTheirs && r.unfound() > 0) {
                loopSkipped.add("SECRET " + key);
            }
            if (routes && !secretTheirs && r.unfound() > 0 && !secreted.contains(r.name())
                    && !r.isType("PUZZLE") && !r.isType("BLOOD") && !r.isType("ENTRANCE")) {
                Route route = RouteStore.getInstance().forRoom(r.name());
                if (route != null && route.startNode() != null) {
                    com.killer560.hub.autoroutes.RouteBooms.Part part = BoomPlan.of(r.name());
                    List<com.killer560.hub.autoroutes.RouteNode> nodes = part == null ? route.nodes() : part.kept(route.nodes());
                    double secs = travel + AutopilotEstimates.routeWork(route, nodes, offStart(layout, r));
                    int crypts = BoomPlan.crypts(nodes);
                    // Its rotation is not known yet (a tile not loaded: Pipes with 3 of 4, ap-unknown-rotation-1202): no start
                    // node to warp to, so go there once to load it - this pick is then a plain trip, the secret comes next.
                    AutopilotPlanner.Kind kind = secretKind(layout.clayRotation(r.room()) == null, explored.contains(r.mainTile()));
                    int worth = com.killer560.hub.autoroutes.SecretCoverage.worth(r.name(), route, r.secrets(), r.unfound());
                    if (part != null) {
                        worth = part.worth(worth, route.nodes());
                        kind = worth + crypts > 0 ? kind : null;   // nothing in it without a Superboom
                    }
                    if (kind != null) {
                        digsIn.put(key, RouteTimes.digs(route, nodes));
                        secretsIn.put(key, worth);
                        into.add(new AutopilotPlanner.Candidate(kind, key,
                                AutopilotScore.secretGain(s, worth, party) + AutopilotScore.cryptGain(s, crypts),
                                kind == AutopilotPlanner.Kind.EXPLORE ? travel : secs, mate, rushIndex)
                                .withCrypts((int) AutopilotScore.cryptGain(s, crypts)));
                    }
                }
            }
            // A room whose route ran short of its secrets: weighed like any other secret room, priced by only the nodes
            // that missed, and only while the S+ still needs secrets (goback-weigh-1127; was an endgame-only nearest pick).
            // From 300 (Solo's sweep) any room the map still shows short, run or not (AutoSecretFeature.sweepBack).
            AutoSecretFeature.GoBack gb = routes && useful > 0 && (secreted.contains(r.name()) || AutopilotScore.sweeping())
                    ? AutoSecretFeature.goBackNodes(r) : null;
            if (gb != null) {
                int crypts = 0;
                for (com.killer560.hub.autoroutes.RouteNode n : gb.nodes()) {
                    crypts += n.type() == com.killer560.hub.autoroutes.RouteNode.Type.CRYPT ? 1 : 0;
                }
                secretsIn.put(key, gb.missing());
                Route whole = RouteStore.getInstance().forRoom(r.name());
                digsIn.put(key, whole == null ? List.of() : RouteTimes.digs(whole, gb.nodes()));
                AutopilotPlanner.Candidate back = AutopilotPlanner.goBack(key, AutopilotScore.secretGain(s, gb.missing(), party)
                        + AutopilotScore.cryptGain(s, crypts), travel, AutopilotEstimates.goBackWork(r.name(), gb.nodes()),
                        mate, rushIndex).withCrypts((int) AutopilotScore.cryptGain(s, crypts));
                into.add(gb.nodes().isEmpty() && SecretFetch.on() ? back.onOwnPath() : back);
            }
            if (clears && !r.cleared() && !clearsDone.contains(r.name()) && AutoClearFeature.isMobRoom(layout, r.room())
                    && !com.killer560.hub.autoclear.ChestClearRule.clearedInItsEyes(layout, r.room())) {
                into.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.CLEAR, key, AutopilotScore.roomValue(s),
                        travel + clearEstimate(r), mate || clearTheirs, rushIndex));
            }
            // Blood First leaves every puzzle until the blood door is open (killer560, 2026-11-18: "if it is on blood rush
            // first that should ignore quiz until after blood rush same with things like ice fill"); crossing one is a path.
            // Never a puzzle a teammate (mod or not) was in first (PartyOccupancy, built in), nor one another member owns.
            boolean puzzleTheirs = r.isType("PUZZLE") && (com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(r.name())
                    != null || PartyLoop.takenByOther("PUZZLE:" + key));
            if (puzzleTheirs) {
                loopSkipped.add("PUZZLE " + key);
            }
            if (cfg.isDoPuzzles() && !puzzleTheirs && !rushOwed() && r.isType("PUZZLE")
                    && !puzzlesDone.contains(r.name()) && !puzzleFinished(r) && autoFor(r.name())) {
                double work = AutopilotEstimates.puzzleSeconds(r.name());
                boolean chest = "Water Board".equals(r.name()) && AutoWater.chestLeft() != null;
                if (chest) {
                    // Left at its last lever: only its chest, locked until the water is through.
                    chestWait = Math.max(0, AutoWater.chestDueIn() / 20.0 - travel);
                    work = chestWait + AutopilotPlanner.WATER_CHEST_SECONDS;
                }
                // Ice Fill held for the Quiz is still listed and timed, as later work.
                (into == out && "Ice Fill".equals(r.name()) && iceFillWaitsForQuiz(rooms, true) ? later : into)
                        .add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.PUZZLE, key, AutopilotScore.puzzleValue(s),
                                travel + work, mate, -1, chest));
            }
        }
        // Ice Fill a teammate was in first is theirs until it is the last thing left for 300 (killer560 2026-11-29); then
        // PartyOccupancy lets it be taken over, so this decide is made again with it in.
        boolean iceLast = com.killer560.hub.autopuzzles.PartyOccupancy.firstIn("Ice Fill") != null
                && !AutopilotScore.reached300(s) && later.isEmpty()
                && out.stream().noneMatch(k -> k.gain() > 0 && k.kind() != AutopilotPlanner.Kind.KEY && !"Ice Fill".equals(k.room()));
        if (iceLast != com.killer560.hub.autopuzzles.PartyOccupancy.iceFillLast()) {
            com.killer560.hub.autopuzzles.PartyOccupancy.setIceFillLast(iceLast);
            LOGGER.info("[Autopilot] Ice Fill {} the last thing left for 300", iceLast ? "is now" : "is no longer");
            if (iceLast) {
                return candidates(layout, rooms, dist, secreted, clearsDone, puzzlesDone, s, party);
            }
        }
        if (!loopSkipped.equals(lastLoopSkipped)) {
            lastLoopSkipped = loopSkipped;
            if (!loopSkipped.isEmpty()) {
                LOGGER.info("[Autopilot] left to teammates ({} in the loop): {}", PartyLoop.memberCount(),
                        String.join(", ", loopSkipped));
            }
        }
        // Keys on the ground (killer560, 2026-10-06: "add in key logic"). Keys are the team's, so any key picked up opens
        // the next door of its kind for everyone. Worth two rooms while the team has none of that kind (it is what stands
        // between it and the rooms behind a door), half a room as a spare; the trip is a warp onto the nearest block.
        lyingKeys = DungeonKeys.known(Minecraft.getInstance());
        Minecraft client = Minecraft.getInstance();
        boolean bloodCounts = bloodInPlan(AutoSecretConfig.getInstance().getMode(), AutoSecretConfig.getInstance().isBloodRushOn());
        for (DungeonKeys.Dropped k : lyingKeys) {
            int room = layout.roomAtWorld(k.x(), k.z());
            Integer steps = room < 0 ? null : dist.get(room);
            if (keysGivenUp.contains(k.id()) || steps == null || client.player == null
                    || k.blood() && !bloodCounts) {
                continue;
            }
            boolean none = k.blood() ? DungeonKeys.bloodKey() != 1 : DungeonKeys.witherKeys() <= 0;
            // Only as far as the pickup range from it (base + the 0.27.2 +5, no talisman, AutoSecretConfig.keyPickupRange).
            double d = client.player.position().distanceTo(new net.minecraft.world.phys.Vec3(k.x(), k.y(), k.z()))
                    - AutoSecretConfig.getInstance().keyPickupRange();
            // A Wither Key out of that range waits until a door is the next step (doorToward, decideWitherDoor).
            if (d > 0 && !k.blood() && !rushOwed()) {
                continue;
            }
            double secs = (d <= 0 ? 0 : tripSeconds(d, steps)) + 1.0;
            String key = (k.blood() ? "Blood Key#" : "Wither Key#") + k.id();
            travelByKey.put(key, secs - 1.0);
            out.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.KEY, key,
                    AutopilotScore.roomValue(s) * (none ? 2.0 : 0.5), secs, false, -1));
        }
        // Every estimate's work corrected by what his own finished actions of that room and kind took (ac-estimate-1129):
        // here, so the pick, the tour, the plan's time and the "done" line all read the same number.
        out.replaceAll(c -> AutopilotEstimates.corrected(c, travelAll.getOrDefault(c.room(), 0.0)));
        later.replaceAll(c -> AutopilotEstimates.corrected(c, travelAll.getOrDefault(c.room(), 0.0)));
        // Save Room Before Blood: planned without that room's secrets until no other room has work left, open or behind a door.
        int saved = AutoSecretFeature.savedRoom(layout, rooms);
        if (saved >= 0) {
            String key = rooms.stream().filter(r -> r.room() == saved).map(Autopilot::keyOf).findFirst().orElse(null);
            if (key != null) {
                heldBack = holdBackPreBlood(out, later, key);
            }
        }
        boolean withPuzzles = cfg.puzzlesGoWithSecrets();
        // A puzzle behind a shut door holds nothing: only those in out.
        stcSecretsLeft = secretsLeft(party, cfg.getMode(), out, later) || withPuzzles
                && out.stream().anyMatch(c -> c.kind() == AutopilotPlanner.Kind.PUZZLE && c.gain() > 0 && !c.goBack());
        holdsWaitClears = withPuzzles && secretsLeft(party, cfg.getMode(), out, List.of());
        // A trip that found no warp chain out of the block he stands on is left out while anything else is still worth
        // trying from it (AutoSecretFeature.tripFailed): his 11-22 F7 gave up Hall after three tries from one block.
        if (out.stream().anyMatch(c -> !AutoSecretFeature.noPathFromHere(c.room()))) {
            out.removeIf(c -> AutoSecretFeature.noPathFromHere(c.room()));
        }
        // What the trips between them will be planned for while the next route runs (AutoSecretFeature.planAhead).
        Map<String, RoomTour.Site> byKey = RoomTour.byKey(siteList);
        List<RoomTour.Site> weighted = new ArrayList<>();
        for (AutopilotPlanner.Candidate c : out) {
            RoomTour.Site site = byKey.get(c.room());
            if (site != null && c.gain() > 0) {
                double travelTicks = 20.0 * travelByKey.getOrDefault(c.room(), 0.0);
                weighted.add(new RoomTour.Site(site.key(), site.arrive(), site.tile(), site.exact(), site.leave(), c.gain(),
                        Math.max(0, 20.0 * c.seconds() - travelTicks)));
            }
        }
        lastSites = weighted;
        laterWork = later;
        laterTravel = pastTravel;
        laterSites = pastSites;
        laterKeys = pastKeys;
        List<Integer> pastDoors = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (!dist.containsKey(r.room()) && later.stream().anyMatch(k -> k.room().equals(keyOf(r)))) {
                pastDoors.add(r.room());
            }
        }
        laterRooms = pastDoors;
        return out;
    }

    /** This decision's room sites (by candidate key) and the matrix of trips between them, for {@link #tourTravel}. */
    private static List<RoomTour.Site> siteList = List.of();
    private static RoomTour.Matrix lastMatrix;
    private static DungeonLayout lastLayout;
    /** The room he stood in at the last decision, by {@link #keyOf}: it has no site, a trip to it is the trip out of it. */
    private static String lastHere;
    private static Map<String, Double> realTravel = Map.of();
    private static Map<String, Integer> siteIndex = Map.of();
    /** Solo: the trip to each room behind a shut wither door (seconds, straight line) and its tile site, by key. */
    private static Map<String, Double> laterTravel = Map.of();
    private static Map<String, RoomTour.Site> laterSites = Map.of();
    /** Solo: the uncleared room that drops the key to each of those rooms, by key; a room a key at hand opens has none. */
    private static Map<String, String> laterKeys = Map.of();
    /** The rooms in the order the last decision planned (a board once a step), before any pick that went ahead of the plan. */
    private static List<String> underWay = List.of();
    /** The last decision's {@link #workPlan}, or null. */
    private static AutopilotPlanner.WorkPlan workUnderWay;

    /**
     * The trip from here to each candidate room as the Interactive Map's planner searched it ({@link RoomTour}), in
     * seconds - only rooms whose trip from here was searched; the rest keep the straight-line estimate. Also builds the
     * rooms' sites and asks for the trips not searched yet.
     */
    private static Map<String, Double> realTravel(DungeonLayout layout, List<RoomStatus.Room> rooms, Map<Integer, Integer> dist) {
        Minecraft client = Minecraft.getInstance();
        List<RoomTour.Site> sites = new ArrayList<>();
        for (RoomStatus.Room r : rooms) {
            if (!dist.containsKey(r.room()) || layout.currentRoom() == r.room()) {
                continue;
            }
            RoomTour.Site site = null;
            if (!"Unknown".equals(r.name()) && !r.isType("TRAP") && !r.isType("PUZZLE")) {
                site = AutoSecretFeature.secretSite(layout, r, 0, keyOf(r));
            }
            if (site == null) {
                site = tileSite(r);
            }
            if (site != null) {
                sites.add(site);
            }
        }
        siteList = sites;
        Map<String, Integer> index = new java.util.HashMap<>();
        for (int i = 0; i < sites.size(); i++) {
            index.put(sites.get(i).key(), i);
        }
        siteIndex = index;
        if (client.player == null || sites.isEmpty()) {
            lastMatrix = null;
            return Map.of();
        }
        net.minecraft.world.phys.Vec3 from = client.player.position();
        if (!RoomTour.fromReady(from, sites)) {
            RoomTour.request(from, sites, false, false, "Autopilot deciding from here");
        }
        lastLayout = layout;
        lastMatrix = RoomTour.matrix(from, sites, false, layout);
        Map<String, Double> out = new java.util.HashMap<>();
        for (int i = 0; i < sites.size(); i++) {
            if (lastMatrix.fromSearched()[i]) {
                out.put(sites.get(i).key(), lastMatrix.fromHere()[i] / 20.0);
            }
        }
        return out;
    }

    /** A room's site by its map tile: a trip lands anywhere in the tile; its work leaves him about where he landed. */
    static RoomTour.Site tileSite(RoomStatus.Room r) {
        BlockPos centre = DungeonLayout.cellCenter(r.mainTile());
        BlockPos land = com.killer560.hub.livemap.autoclear.TeleportUtils.etherwarpableInTile(centre,
                net.minecraft.world.phys.Vec3.atCenterOf(centre));
        if (land == null) {
            return null;
        }
        return new RoomTour.Site(keyOf(r), land, r.mainTile(), false,
                new net.minecraft.world.phys.Vec3(land.getX() + 0.5, land.getY() + 1.05, land.getZ() + 0.5), 0, 0);
    }

    /** {@link AutopilotPlanner.Travel} over this decision's trips (seconds), kept as they are now; a candidate without a site: its own estimate. */
    private static AutopilotPlanner.ManaTravel tourTravel() {
        RoomTour.Matrix m = lastMatrix;
        Map<String, Integer> index = siteIndex;
        List<RoomTour.Site> sites = siteList;
        Map<String, Double> past = laterTravel;
        Map<String, RoomTour.Site> pastSites = laterSites;
        Map<String, String> pastKeys = laterKeys;
        List<String> planned = underWay;
        Map<String, Double> trips = new java.util.HashMap<>(travelByKey);
        String here = lastHere;
        double chest = chestWait;
        DungeonLayout layout = lastLayout;
        AutopilotPlanner.Mana mana = mana();
        AutopilotPlanner.Charges charges = charges();
        Double resting = manaResting();
        return new AutopilotPlanner.ManaTravel() {
            @Override
            public Double manaResting() {
                return resting;
            }

            @Override
            public AutopilotPlanner.Charges charges() {
                return charges;
            }

            @Override
            public List<String> underWay() {
                return planned;
            }

            @Override
            public String keyRoom(String room) {
                return pastKeys.get(room);
            }

            @Override
            public AutopilotPlanner.Mana mana() {
                return mana;
            }

            @Override
            public double fromHere(String key) {
                return trip(key) + ("Water Board".equals(key) ? chest : 0.0);
            }

            private double trip(String key) {
                Double t = trips.get(key);
                return t != null ? t : past.getOrDefault(key, 0.0);
            }

            @Override
            public double between(String a, String b) {
                Integer i = index.get(a);
                Integer j = index.get(b);
                if (m != null && i != null && j != null) {
                    return m.between()[i][j] / 20.0;
                }
                if (a.equals(here)) {
                    return trip(b);
                }
                if (b.equals(here)) {
                    return trips.getOrDefault(a, past.getOrDefault(a, 1.0));
                }
                // A shut wither door is opened once in any order: priced on a trip, each way back through it paid it again.
                RoomTour.Site from = i != null ? sites.get(i) : pastSites.get(a);
                RoomTour.Site to = j != null ? sites.get(j) : pastSites.get(b);
                if (from != null && to != null && layout != null) {
                    return RoomTour.estimate(from.leave(), to.arrive(), layout) / 20.0;
                }
                return Math.max(trips.getOrDefault(b, past.getOrDefault(b, 0.0)), 1.0);
            }
        };
    }

    /** An Etherwarp's mana while his item does not say it (Ultimate Wise V). */
    private static final long ETHERWARP_MANA = 90;

    /** The mana the plan has: what the action bar shows (nothing seen: it never runs out) and an Etherwarp's cost by his own item. */
    private static AutopilotPlanner.Mana mana() {
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !com.killer560.hub.modules.Modules.installed("playerstats")
                || com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow() <= 0) {
            return new AutopilotPlanner.Mana(0, 0, 0, Set.of());
        }
        int slot = com.killer560.hub.autoroutes.ItemIdentity.findEtherwarpSlot(player);
        long warp = slot < 0 ? 0 : com.killer560.hub.playerstats.PlayerStatsFeature.abilityCost(player.getInventory().getItem(slot), true);
        return new AutopilotPlanner.Mana(Math.max(0, com.killer560.hub.playerstats.PlayerStatsFeature.manaNow()),
                com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow(), warp > 0 ? warp : ETHERWARP_MANA,
                Set.copyOf(trapRooms));
    }

    /** The Dungeon Breaker's charges, whatever he holds (its hotbar stack says them), and what each route breaks; null without one. */
    private static AutopilotPlanner.Charges charges() {
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        int slot = player == null ? -1 : com.killer560.hub.autoroutes.ItemIdentity.findHotbarSlotById(player,
                com.killer560.hub.autoroutes.ItemIdentity.BREAKER_ID);
        net.minecraft.world.item.ItemStack breaker = slot < 0 ? null : player.getInventory().getItem(slot);
        return breaker == null || !BreakerCharges.hasCharges(breaker) ? null : new AutopilotPlanner.Charges(
                BreakerCharges.charges(breaker), BreakerCharges.max(), BreakerCharges.perSecond(), Map.copyOf(digsIn));
    }

    /** Secret Then Clear (not Party) with a secret still to get in {@code open} or {@code behindDoors}; a trap's are not counted. */
    static boolean secretsLeft(boolean party, AutoSecretConfig.Mode mode, List<AutopilotPlanner.Candidate> open,
                               List<AutopilotPlanner.Candidate> behindDoors) {
        return !party && mode == AutoSecretConfig.Mode.SECRET_THEN_CLEAR
                && java.util.stream.Stream.concat(open.stream(), behindDoors.stream()).anyMatch(c ->
                c.kind() == AutopilotPlanner.Kind.SECRET && c.gain() > 0 && !trapRooms.contains(c.room()));
    }

    /** Work left in another room than {@code room}: a secret route of {@code take} (null: any), a trap, a clear, a puzzle, a room to explore. */
    private static boolean otherWork(List<AutopilotPlanner.Candidate> open, List<AutopilotPlanner.Candidate> behindDoors,
                                     String room, Set<String> take) {
        return java.util.stream.Stream.concat(open.stream(), behindDoors.stream()).anyMatch(k -> k.gain() > 0
                && !k.room().equals(room) && k.kind() != AutopilotPlanner.Kind.KEY
                && (k.kind() == AutopilotPlanner.Kind.SECRET && !trapRooms.contains(k.room())
                ? take == null || take.contains(k.room()) : !k.teammateInside()));
    }

    /**
     * Save Room Before Blood: {@code out} loses the secret visit of {@code room} while another room has work left, open or {@code later}.
     * @return that visit, or null
     */
    static AutopilotPlanner.Candidate holdBackPreBlood(List<AutopilotPlanner.Candidate> out, List<AutopilotPlanner.Candidate> later,
                                                       String room) {
        AutopilotPlanner.Candidate held = !otherWork(out, later, room, null) ? null : out.stream().filter(k ->
                k.kind() == AutopilotPlanner.Kind.SECRET && k.room().equals(room)).findFirst().orElse(null);
        out.remove(held);
        return held;
    }

    /** Nothing else can be done: the held-back visit begins now (null: none, or no way to it from here). */
    static Order beginHeldBack(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        return heldBack == null || AutoSecretFeature.noPathFromHere(heldBack.room()) ? null
                : begin(layout, "[Autopilot] nothing else it can do", new AutopilotPlanner.Choice(heldBack,
                "the room before Blood, saved for last", List.of(heldBack)), rooms);
    }

    /** {@code cands} with the held-back visit, once the work plan wants it and nothing in another room. */
    private static List<AutopilotPlanner.Candidate> withLastRoom(List<AutopilotPlanner.Candidate> cands) {
        if (skipPlan == null || heldBack == null || !skipPlan.contains(heldBack.room())
                || !cands.isEmpty() && AutoSecretFeature.noPathFromHere(heldBack.room())
                || otherWork(cands, laterWork, heldBack.room(), skipPlan)) {
            return cands;
        }
        List<AutopilotPlanner.Candidate> out = new ArrayList<>(cands);
        out.add(planGain(heldBack));
        return out;
    }

    /** The trap candidates (Kind.SECRET, routes through Auto Trap) read as clears, so a fixed order plans them with the clears. */
    private static List<AutopilotPlanner.Candidate> trapsAsClears(List<AutopilotPlanner.Candidate> cands) {
        return cands.stream().map(k -> k.kind() == AutopilotPlanner.Kind.SECRET && trapRooms.contains(k.room())
                ? new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.CLEAR, k.room(), k.gain(), k.seconds(),
                k.teammateInside(), k.rushIndex(), k.goBack()) : k).toList();
    }

    /** {@code c} planned over {@link #trapsAsClears}: its trap rooms are the original candidates again ({@code orig} empty: as is). */
    private static AutopilotPlanner.Choice backToTraps(AutopilotPlanner.Choice c, List<AutopilotPlanner.Candidate> orig) {
        if (c == null || orig.isEmpty()) {
            return c;
        }
        Map<String, AutopilotPlanner.Candidate> trap = new java.util.HashMap<>();
        for (AutopilotPlanner.Candidate k : orig) {
            if (k.kind() == AutopilotPlanner.Kind.SECRET && trapRooms.contains(k.room())) {
                trap.put(k.room(), k);
            }
        }
        java.util.function.UnaryOperator<AutopilotPlanner.Candidate> back = k -> k.kind() == AutopilotPlanner.Kind.CLEAR
                && trap.containsKey(k.room()) ? trap.get(k.room()) : k;
        return new AutopilotPlanner.Choice(back.apply(c.pick()), c.why(), c.ranked().stream().map(back).toList(),
                c.tour().stream().map(back).toList());
    }

    /** The trap candidates of the last decision, by {@link #keyOf}. */
    private static final Set<String> trapRooms = new HashSet<>();
    /** The room score in each trap candidate's gain (an uncleared trap is a room 300 needs), by {@link #keyOf}. */
    private static final Map<String, Double> trapRoomPart = new java.util.HashMap<>();

    /**
     * A trap room as a route target through Auto Trap: worth the room (if not cleared yet) plus its crypt nodes.
     */
    private static void trapCandidate(List<AutopilotPlanner.Candidate> out, RoomStatus.Room r, String key, double travel,
                                      AutopilotScore.State s, boolean party, boolean routes, Set<String> secreted,
                                      boolean mate, int rushIndex, double offStart) {
        if (!routes || secreted.contains(r.name()) && !trapAgain(r) || !com.killer560.hub.autotrap.AutoTrap.plays(r.name())) {
            return;
        }
        // A trap route stopped by an item he lacks strands him inside the trap: not taken.
        String lacks = com.killer560.hub.autotrap.AutoTrap.missingItem(r.name());
        if (lacks != null) {
            if (trapItemSaid.add(r.name() + ":" + lacks)) {
                LOGGER.info("[Autopilot] trap {}: its path needs {}, not in the hotbar - not taking it", r.name(), lacks);
            }
            return;
        }
        com.killer560.hub.autoroutes.Route route = com.killer560.hub.autotrap.AutoTrap.routeFor(r.name());
        if (route == null || route.startNode() == null) {
            return;
        }
        int crypts = 0;
        for (com.killer560.hub.autoroutes.RouteNode n : route.nodes()) {
            crypts += n.type() == com.killer560.hub.autoroutes.RouteNode.Type.CRYPT ? 1 : 0;
        }
        double gain = (r.cleared() ? 0 : AutopilotScore.roomValue(s)) + AutopilotScore.cryptGain(s, crypts);
        if (gain <= 0) {
            return;
        }
        trapRooms.add(key);
        digsIn.put(key, RouteTimes.digs(route, route.nodes()));
        if (!r.cleared()) {
            trapRoomPart.put(key, AutopilotScore.roomValue(s));
        }
        out.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.SECRET, key, gain,
                travel + AutopilotEstimates.trapRouteWork(r.name(), route, offStart), mate, rushIndex));
    }

    /**
     * A trap room whose route already ran is gone to once more only in Solo's sweep from 300 and only while the map still
     * shows it uncleared: the route was cut short (killer560's rule stands otherwise: a trap room's route takes the one
     * secret that clears it, never a trip back for the rest; afterblood-1203).
     */
    static boolean trapAgain(RoomStatus.Room r) {
        return AutopilotScore.sweeping() && !r.cleared() && !AutoSecretFeature.sweptAgain(r.name());
    }

    /** Blocks from him to the start node of {@code r}'s route while he is inside {@code r} (2 with no route), else -1. */
    private static double offStart(DungeonLayout layout, RoomStatus.Room r) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || layout.currentRoom() != r.room()) {
            return -1;
        }
        com.killer560.hub.autoroutes.AutoRoutesFeature.RoomRoute rr =
                com.killer560.hub.autoroutes.AutoRoutesFeature.roomRoute(layout, r.room());
        BlockPos g = rr == null ? null : rr.goal();
        return g == null ? 2.0 : mc.player.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(g.above()));
    }

    // ---- Allow Insta Clearing, Skip Unnecessary Secrets' floor plan ----

    /** Odds that an etherwarp into a room the map has not shown insta clears it: 26 of 41 credited rooms in 37 clears on
     *  2026-12-29 and 30. */
    static final double INSTA_ODDS = 0.65;
    /** What an insta cleared room still takes of the clear's own time (3 ticks). */
    private static final double INSTA_WORK_SECONDS = 0.15;
    /** Seconds from that landing to the room reading cleared (median of the 42 etherwarp insta clears there, 537 ms). */
    static final double INSTA_FLIP_SECONDS = 0.55;
    /** Decision calls held so far for the dungeon map to be read ({@link #waitForMap}). */
    private static int mapWaitCalls;
    /** At most this many held decision calls (one or two a tick) before deciding without the map. */
    private static final int MAP_WAIT_CALLS = 60;

    /**
     * Allow Insta Clearing reads which rooms the map has not shown ({@link #unshown}), and the map item comes with Mort's
     * first line at the run's start and is read a few ticks later (instaquiz-1129, his 11-29 F7s: in 3 of 5 starts the
     * first decision came before "Dungeon map calibrated", so no room was credited an insta clear and Quiz First warped
     * through Pit, 23-29 starred mobs, killed by hand later). True while that first decision should wait for the map;
     * the first warp waits for the Entrance gate anyway.
     */
    static boolean waitForMap() {
        if (!AutoSecretConfig.getInstance().isInstaClear() || mapRead() || mapWaitCalls >= MAP_WAIT_CALLS) {
            if (mapWaitCalls > 0 && mapWaitCalls < Integer.MAX_VALUE) {
                LOGGER.info("[Autopilot] {} after {} held decision(s) - deciding now", mapRead()
                        ? "the dungeon map is read" : "no dungeon map read", mapWaitCalls);
                mapWaitCalls = Integer.MAX_VALUE;
            }
            return false;
        }
        if (mapWaitCalls++ == 0) {
            LOGGER.info("[Autopilot] waiting for the dungeon map before the first decision (insta clears are read off it)");
        }
        setHud("Waiting for the map", "insta clears are read off the dungeon map");
        return true;
    }

    /** The map can say which rooms are not shown yet: the map item is read, or (sim) the sim's map is not held back. */
    static boolean mapRead() {
        return com.killer560.hub.dungeon.SimHooks.isActive() ? !com.killer560.hub.dungeon.SimHooks.mapHeldForTest()
                : com.killer560.hub.dungeon.DungeonModel.hasRoomStates();
    }

    private static final Set<String> instaSaid = new HashSet<>();
    /** "room:item" a trap route was passed over for, said once a run. */
    private static final Set<String> trapItemSaid = new HashSet<>();
    /** Skip Unnecessary Secrets: the rooms whose secrets this decision's floor plan takes (null: no plan), and the trap it leaves. */
    private static Set<String> skipPlan;
    private static String skipTrap;
    /** The room that plan ends in (null: any). */
    private static String skipLast;
    /** The secret visit {@link #holdBackPreBlood} took out of this decision (null: none); the work plan counts on it. */
    private static AutopilotPlanner.Candidate heldBack;
    private static double planValue;
    /** Secrets each route or go-back of the last decision would find, by {@link #keyOf}. */
    private static final Map<String, Integer> secretsIn = new java.util.HashMap<>();
    /** The breaker nodes of each room's route in this decision. */
    private static final Map<String, List<RouteTimes.Dig>> digsIn = new java.util.HashMap<>();

    /** What {@link AutopilotPlanner#visits} needs beyond the candidates: the door graph, insta savings, the skip plan. */
    private static AutopilotPlanner.Shape shape(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                List<AutopilotPlanner.Candidate> cands, AutopilotScore.State s, boolean party,
                                                Set<String> plan) {
        Map<Integer, String> keyById = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            keyById.put(r.room(), keyOf(r));
        }
        Map<String, List<String>> neighbours = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            List<String> next = new ArrayList<>();
            for (int[] n : DungeonMapPathfinder.neighbours(layout, r.room(), true)) {
                String k = keyById.get(n[0]);
                if (k != null && !next.contains(k)) {
                    next.add(k);
                }
            }
            neighbours.put(keyOf(r), next);
        }
        Map<String, Double> insta = AutoSecretConfig.getInstance().isInstaClear() ? instaSavings(layout, rooms, cands) : Map.of();
        credited = insta;
        return new AutopilotPlanner.Shape(neighbours, insta, plan);
    }

    /**
     * Allow Insta Clearing: for each clear whose room the map has not shown yet, the seconds its first entry by etherwarp
     * saves ({@link #instaSave} of its clear's price), so big slow rooms count most. Never a room
     * on the blood rush path (killer560 2026-11-26: never insta clear a blood rush room) and never a key room (an insta
     * clear loses its key).
     */
    private static Map<String, Double> instaSavings(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                    List<AutopilotPlanner.Candidate> cands) {
        Map<String, RoomStatus.Room> byKey = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            byKey.put(keyOf(r), r);
        }
        Map<String, Double> out = new java.util.HashMap<>();
        for (AutopilotPlanner.Candidate c : cands) {
            RoomStatus.Room r = byKey.get(c.room());
            if (c.kind() != AutopilotPlanner.Kind.CLEAR || r == null || !unshown(layout, r)) {
                continue;
            }
            String no = !AutopilotPlanner.instaType(r.type()) ? "a " + r.type() + " room can never insta clear"
                    : InstaClearStore.excludedRoom(r.name()) ? "it never insta clears"
                    : c.rushIndex() >= 0 ? "a blood rush room"
                    : com.killer560.hub.autoclear.KeyRooms.guardOf(layout, r.room()) != null ? "its key would be lost" : null;
            if (no != null) {
                if (instaSaid.add(c.room())) {
                    LOGGER.info("[Autopilot] insta clear: {} left out - {}", c.room(), no);
                }
                continue;
            }
            out.put(c.room(), instaSave(clearTicks(r) / 20.0));
        }
        return out;
    }

    /** Intentionally Insta Clear Bad Rooms: the bad room being insta cleared now (a candidate key), else null. */
    private static String badTry;
    /** Bad rooms whose insta clear missed this run: never tried again (the Mode clears them). */
    private static final Set<String> badMissed = new HashSet<>();
    /** Per bad room, the last reason logged for it (a line is written again only when the reason changes). */
    private static final Map<String, String> badSaid = new java.util.HashMap<>();
    /** Missed rooms to take back out of Auto Secret's clearsDone at the next decision. */
    private static final Set<String> badUnclear = new HashSet<>();
    /** Solo 300 only: a bad room further than this (seconds of trip) is left to the plan (it must not cost it a lot). */
    static final double BAD_ROOM_SOLO_MAX_TRIP = 30;

    /**
     * Why a bad room is not insta cleared now, or null when it is. {@code state}: the map state word of its most progressed
     * tile ({@link InstaClearTracker#stateName}); only "undiscovered" can insta clear (his insta-clear.json, Auto Secret
     * etherwarps: 106 flips against 15 kills undiscovered, 32 against 128 unopened, a room the map shows even on one tile).
     */
    static String badRoomReason(String state, boolean rush, boolean keyRoom, boolean behindDoor, boolean candidate,
                                boolean credited, boolean missed, double trip, boolean solo300) {
        if (missed) {
            return "its insta clear missed earlier this run";
        }
        if (rush) {
            return "a blood rush room (the rush clears it)";
        }
        if (!"undiscovered".equals(state)) {
            return "nomap".equals(state) ? "no map state yet" : "the map already shows it (" + state
                    + ("unopened".equals(state) ? ", only 1 in 5 insta cleared" : "") + ")";
        }
        if (keyRoom) {
            return "its key would be lost, or a key room on the way is cleared first (standing next door shows it)";
        }
        if (behindDoor) {
            return "behind a shut wither door";
        }
        if (!candidate) {
            return "not a room to clear now (cleared, a teammate in it or the Mode has it)";
        }
        if (!credited) {
            return "no insta clear is credited for it";
        }
        if (solo300 && trip > BAD_ROOM_SOLO_MAX_TRIP) {
            return String.format(Locale.US, "Solo 300: its trip is %.0f s", trip);
        }
        return null;
    }

    /** Whether {@code room} is the bad room being insta cleared now (AutoSecretFeature gives up on it when its mobs load). */
    static boolean badRoomTry(String room) {
        return badTry != null && badTry.equals(room);
    }

    /**
     * Intentionally Insta Clear Bad Rooms (acbadrooms-1202): after Blood First and before the Mode's own work, the next bad
     * room ({@link BadRooms}) that can still be insta cleared, in the order that shows the fewest others
     * ({@link AutopilotPlanner#badRoomFirst}); null when the setting is off or none is left. Solo 300 keeps its score
     * need: a room whose trip is over {@link #BAD_ROOM_SOLO_MAX_TRIP} is left to the plan. Both times are logged.
     */
    private static AutopilotPlanner.Choice badRoomChoice(DungeonLayout layout, List<RoomStatus.Room> rooms,
                                                         List<AutopilotPlanner.Candidate> cands, AutopilotScore.State s,
                                                         boolean party) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (!cfg.isBadRoomsInsta()) {
            return null;
        }
        if (!cfg.isInstaClear()) {
            if (badSaid.put("", "off") == null) {
                LOGGER.info("[Autopilot] bad rooms: Intentionally Insta Clear Bad Rooms is on, but Allow Insta Clearing is off");
            }
            return null;
        }
        AutopilotPlanner.Shape sh = shape(layout, rooms, cands, s, party, null);
        boolean solo300 = !party && cfg.getMode() == AutoSecretConfig.Mode.SOLO_300;
        Set<String> bad = new HashSet<>();
        List<Integer> rush = null;
        int seen = 0;
        for (RoomStatus.Room r : rooms) {
            if (!BadRooms.is(r.name(), r.tiles().length, r.type())) {
                continue;
            }
            seen++;
            String key = keyOf(r);
            rush = rush == null ? AutoClearFeature.bloodRushRooms(layout) : rush;
            boolean isRush = rush != null && rush.contains(r.room());
            boolean candidate = cands.stream().anyMatch(c -> c.kind() == AutopilotPlanner.Kind.CLEAR && c.room().equals(key));
            String why = badRoomReason(InstaClearTracker.stateName(InstaClearTracker.roomState(layout, r.room(), r.name())), isRush,
                    com.killer560.hub.autoclear.KeyRooms.guardOf(layout, r.room()) != null
                            || com.killer560.hub.autoclear.KeyRooms.unenteredKeyRoomOnTheWay(layout, layout.currentRoom(), r.room()) >= 0,
                    lastDist != null && !lastDist.containsKey(r.room()), candidate, sh.instaSaving().containsKey(key),
                    badMissed.contains(key), travelByKey.getOrDefault(key, 0.0), solo300);
            if (!String.valueOf(why).equals(badSaid.put(key, String.valueOf(why)))) {
                LOGGER.info("[Autopilot] bad room {}: {}", r.name(), why == null ? "can be insta cleared, goes first" : "skipped - " + why);
            }
            if (why == null) {
                bad.add(key);
            }
        }
        if (seen == 0 && badSaid.put("", "none") == null) {
            LOGGER.info("[Autopilot] bad rooms: none on this floor");
        }
        AutopilotPlanner.Candidate k = bad.isEmpty() ? null
                : AutopilotPlanner.badRoomFirst(cands, bad, tourTravel(), sh, hereKey(layout, rooms));
        if (k == null) {
            return null;
        }
        double trip = travelByKey.getOrDefault(k.room(), 0.0);
        String why = String.format(Locale.US, "bad room %s insta clear first (Intentionally Insta Clear Bad Rooms): ~%.1f s"
                + " (trip %.1f + flip %.1f) against ~%.1f s to kill it, %d bad room(s) left", k.room(),
                trip + INSTA_FLIP_SECONDS, trip, INSTA_FLIP_SECONDS, k.seconds(), bad.size());
        return new AutopilotPlanner.Choice(k, why, cands);
    }

    /** The bad room's attempt is over: cleared (the insta worked) or still uncleared (its mobs loaded: left to the Mode). */
    private static void badRoomOutcome(AutopilotPlanner.Candidate c, double took) {
        badTry = null;
        boolean cleared = false;
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            if (keyOf(r).equals(c.room())) {
                cleared = r.cleared();
            }
        }
        if (!cleared) {
            badMissed.add(c.room());
            badUnclear.add(c.room());
        }
        LOGGER.info(String.format(Locale.US, "[Autopilot] bad room %s: %s after %.1f s (the kill clear was estimated at %.1f s)",
                c.room(), cleared ? "insta cleared" : "insta clear missed, left to the Mode", took, c.seconds()));
    }

    /** What an insta clear is expected to save of the {@code clearSeconds} the plan charges for the room's clear. Never nothing:
     *  a credited room still goes before a neighbour that would show it. */
    public static double instaSave(double clearSeconds) {
        return Math.max(0.05, clearSeconds - INSTA_WORK_SECONDS) * INSTA_ODDS;
    }

    /** Room tiles the sim's per-tile mob count is measured against (its floors average about two and a half). */
    private static final double SIM_MEAN_TILES = 2.5;

    /** A room's clear seconds: its own learned median (Learned Room Costs, 3+ clears), else this run's learned clear
     *  time shaped by where the room's mobs spawn ({@link com.killer560.hub.autoclear.RoomClearTable}). The sim spawns
     *  its mobs per tile ({@code SimMobFloor.PER_TILE}), not where Hypixel does, so there the shape is the room's tiles. */
    static double clearEstimate(RoomStatus.Room r) {
        double shaped = com.killer560.hub.dungeon.SimHooks.isActive()
                ? clearSeconds * r.tiles().length / SIM_MEAN_TILES
                : com.killer560.hub.autoclear.RoomClearTable.scaled(r.name(), clearSeconds);
        return com.killer560.hub.autoclear.RoomCosts.seconds(r.name(), shaped);
    }

    /** {@link #clearEstimate} in ticks, corrected by what his own clears of the room took. */
    static double clearTicks(RoomStatus.Room r) {
        return clearEstimate(r) * AutopilotEstimates.factor(AutopilotPlanner.Kind.CLEAR + ":" + keyOf(r)) * 20.0;
    }

    /** The mana that comes back a second while he waits, null with none shown. */
    private static Double manaResting() {
        return com.killer560.hub.modules.Modules.installed("playerstats") && com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxNow() > 0
                ? com.killer560.hub.playerstats.PlayerStatsFeature.manaMaxWaiting() * RunPlan.REGEN : null;
    }

    /** Ticks to wait until his mana covers the warps of {@code ticks} of trips and the casts of {@code clear} ticks of clearing; 0 when he shows none. */
    static double manaWait(double ticks, double clear) {
        AutopilotPlanner.Mana m = mana();
        Double resting = manaResting();
        double missing = RunPlan.tripMana(ticks / 20.0, m.warp())
                + RunPlan.warpsPerSecond(AutopilotPlanner.Kind.CLEAR) * clear / 20.0 * m.warp() - m.now();
        return m.max() <= 0 || resting == null || missing <= 0 ? 0 : Math.ceil(missing / resting) * 20;   // a pulse a second
    }

    /**
     * {@link Playout#doorSaves} in ticks for the wither door {@code door}, {@code trip} ticks away, by the plan just made in a wait of {@code left}
     * ticks. With no plan played out: 0 for a trip that comes back late, else its fall, less all the trip's mana unless half the bar is there.
     */
    static double doorSaves(DungeonLayout layout, List<RoomStatus.Room> rooms, int door, double trip, double answer, double left) {
        Set<String> behind = new HashSet<>();
        for (RoomStatus.Room r : rooms) {
            if (laterWork.stream().anyMatch(k -> k.room().equals(keyOf(r))) && witherDoorToward(layout, r.room()) == door) {
                behind.add(keyOf(r));
            }
        }
        Double saves = weighed == null ? null : weighed.doorSaves(weighedSteps, behind, trip / 20, answer / 20, DOOR_FALL_TICKS / 20.0,
                Playout.DOUBT);
        if (saves != null) {
            return 20 * saves;
        }
        if (2 * trip + answer > left) {
            return 0;
        }
        AutopilotPlanner.Mana m = mana();
        Double resting = manaResting();
        double back = m.max() <= 0 || resting == null || m.now() >= m.max() / 2.0 ? 0
                : 20 * 2 * RunPlan.tripMana(trip / 20, m.warp()) / resting + 2 * trip;
        return DOOR_FALL_TICKS + answer - back;
    }

    /** The map has not shown this room yet (sim: an insta room nobody has stood next to), so an etherwarp in insta clears it. */
    static boolean unshown(DungeonLayout layout, RoomStatus.Room r) {
        if (com.killer560.hub.dungeon.SimHooks.isActive()) {
            return com.killer560.hub.dungeon.SimHooks.keyRoomInstaReady(r.name());
        }
        int[] tiles = layout.tiles(r.room());
        for (int t : tiles) {
            if (com.killer560.hub.livemap.LiveMapFeature.mapStateAt(t) != com.killer560.hub.livemap.LiveMapFeature.MAP_UNDISCOVERED) {
                return false;
            }
        }
        return tiles.length > 0;
    }

    /** Secrets a map tile not identified yet should hold, and the route seconds one takes by fifths of the rooms (his 12-23 floors). */
    private static final double UNSEEN_SECRETS = 1.5;
    private static final double[] UNSEEN_SECONDS = {0.42, 0.55, 0.64, 0.75, 0.95};

    /**
     * Skip Unnecessary Secrets (Solo): this decision's plan of which rooms' secrets to take ({@link AutopilotPlanner#workPlan}), made over every
     * room known, here and behind shut wither doors, and what the rest of the floor should hold. {@code leaveTrap}: it may leave the trap undone.
     * {@code order}: the whole run by the plan just taken, which decides between it and the one under way ({@link WorkChoice}); null: no choice.
     * {@code wait}: the puzzle's board he stands at, where no other set of rooms is tried; null: none. The run played on may win over both
     * ({@link #playOn}); its steps are then in {@link #played} and the plan's rooms are its.
     * @return the order of the plan taken, null when it was not planned out
     */
    private static AutopilotPlanner.Choice workPlan(DungeonLayout layout, List<RoomStatus.Room> rooms, List<AutopilotPlanner.Candidate> cands,
                                                    AutopilotScore.State s, boolean off, boolean leaveTrap,
                                                    java.util.function.Supplier<AutopilotPlanner.Choice> order, Wait wait) {
        played = null;
        weighed = null;
        decided = true;
        Set<String> before = skipPlan;
        String trapBefore = skipTrap;
        skipPlan = null;
        skipTrap = null;
        skipLast = null;
        AutopilotScore.setUndone(0);
        AutopilotPlanner.WorkPlan kept = workUnderWay;
        workUnderWay = null;
        if (off || AutopilotScore.sweeping() || s.currentTotal() < 0 || rooms.isEmpty()) {
            ahead = new Playout.Ahead();
            return null;
        }
        int tiles = 0;
        int known = 0;
        Map<String, Integer> size = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            size.put(keyOf(r), r.tiles().length);
            if (!"Unknown".equals(r.name())) {
                tiles += r.tiles().length;
                known += r.secrets();
            }
        }
        // The tab's percentage gives the floor's total from the first secret on; until then the unseen tiles are guessed.
        int floorTiles = s.completedRooms() > 0 ? Math.min(AutopilotScore.MAP_TILES, s.totalRooms()) : AutopilotScore.MAP_TILES;
        double unseen = Math.max(0, s.secretsFound() > 0 ? s.totalSecrets() - known : UNSEEN_SECRETS * (floorTiles - tiles));
        AutopilotScore.State t = s.withTotalSecrets((int) Math.round(Math.max(s.totalSecrets(), known + unseen)));
        double value = AutopilotScore.secretValue(t);
        planValue = value;
        List<AutopilotPlanner.Candidate> all = new ArrayList<>(cands);
        all.addAll(laterWork);
        if (heldBack != null) {
            all.add(heldBack);
        }
        if (AutoCrypt.princeRoom() != null) {
            all.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.PRINCE, AutoCrypt.princeRoom(),
                    ScoreCalculator.PRINCE_BONUS, AutoCrypt.PRINCE_SECONDS, false, -1));   // its secrets cost no trip of their own
        }
        all.replaceAll(Autopilot::planGain);
        List<AutopilotPlanner.Candidate> hidden = new ArrayList<>();
        int parts = unseen < 0.5 ? 0 : (int) Math.max(UNSEEN_SECONDS.length, Math.round(unseen / 2));
        for (int i = 0; i < parts; i++) {
            hidden.add(new AutopilotPlanner.Candidate(AutopilotPlanner.Kind.SECRET, "?" + i, unseen / parts * value,
                    unseen / parts * UNSEEN_SECONDS[i % UNSEEN_SECONDS.length], false, -1));
        }
        java.util.function.Function<String, Double> need = trap -> {
            int n = AutopilotScore.secretsFor(t, trap == null ? 0 : AutopilotScore.pointsLost(s, size.getOrDefault(trap, 1)));
            return n >= 0 && (trap == null || leaveTrap) ? n * value : trap == null ? 40.0 : Double.NaN;
        };
        List<AutopilotPlanner.WorkPlan> byTrap = new ArrayList<>();
        AutopilotPlanner.WorkPlan plan = AutopilotPlanner.workPlan(all, hidden, tourTravel(), need, Map.copyOf(trapRoomPart),
                AutopilotScore.CRYPT_CAP - Math.clamp(s.crypts(), 0, AutopilotScore.CRYPT_CAP), lastHere, value, byTrap);
        Map<AutopilotPlanner.WorkPlan, AutopilotPlanner.Choice> orders = new java.util.IdentityHashMap<>();
        Playout now = order == null || heldBack != null || AutoSecretConfig.getInstance().isClearBeforeSecret() ? null
                : playout(layout, rooms, all, hidden, need, s, wait);
        boolean ready = now == null || ahead.ready(now, System.nanoTime() + WEIGH_NANOS, System.nanoTime() + PLAY_NANOS);
        List<AutopilotPlanner.WorkPlan> ways = order == null || !ready ? List.of()
                : WorkChoice.ways(plan, kept, all, leaveTrap ? trapRoomPart.keySet() : Set.of());
        AutopilotPlanner.WorkPlan other = order == null || !ready || wait != null ? null
                : WorkChoice.swap(plan, all, need.apply(plan.undone()), trapRoomPart.keySet(), tourTravel());
        if (other != null) {
            WorkChoice.add(ways, other);
        }
        if (order != null && ready && wait == null) {
            byTrap.forEach(p -> WorkChoice.add(ways, p));
        }
        if (ways.size() > 1) {
            plan = WorkChoice.soonest(ways, plan, way -> {
                take(way);
                AutopilotPlanner.Choice c = order.get();
                orders.put(way, c);
                return WorkChoice.end(c, plannedSecrets(s, all), need.apply(way.undone()), hidden, tourTravel(),
                        value, trapRoomPart.keySet());
            });
        }
        take(plan);
        workUnderWay = plan;
        if (now != null) {
            playOn(now, ready ? orders.containsKey(plan) ? orders.get(plan) : order.get() : null, layout, rooms, cands, s, wait, ready);
        }
        if (skipTrap != null) {
            AutopilotScore.setUndone(AutopilotScore.pointsLost(s, size.getOrDefault(skipTrap, 1)));
        }
        if (!skipPlan.equals(before) || !java.util.Objects.equals(skipTrap, trapBefore)) {
            LOGGER.info("[Autopilot] work plan: secrets in {}{}{} | {} | {} secrets in {} rooms known, {} expected in the rest",
                    skipPlan.isEmpty() ? "no room" : String.join(", ", new java.util.TreeSet<>(skipPlan)),
                    skipTrap == null ? "" : ", " + skipTrap + " left undone",
                    skipLast == null ? "" : ", ending in " + skipLast, plan.why(), known, rooms.size(), Math.round(unseen));
        }
        return played != null && wait != null ? played(planned(cands), wait.room()) : orders.get(plan);
    }

    /** A puzzle's board he waits at: its room, the seconds until each step left and the rooms the wait may go to. */
    private record Wait(String room, double[] waits, java.util.function.Predicate<String> gap) {
    }

    /** Nanoseconds a run's first decision may spend playing the run on, and up to which it still searches the plan's own order after it. */
    private static final long PLAY_NANOS = 4_000_000;
    private static final long WEIGH_NANOS = 2_000_000;
    /** The run played on between the decisions ({@link Playout}). */
    private static Playout.Ahead ahead = new Playout.Ahead();
    /** The steps this decision goes by when the run played on beats the plan, or null. */
    private static List<Playout.Step> played;
    /** The run from this decision on and the steps it goes by, for {@link #doorSaves}; null before the first. */
    private static Playout weighed;
    private static List<Playout.Step> weighedSteps;
    /** A plan was made since the last {@link #playAhead}. */
    private static boolean decided;

    /** Plays the run one decision on, in a tick that decided nothing itself. */
    static void playAhead() {
        if (!decided) {
            ahead.play();
        }
        decided = false;
    }

    /** The run from here, everything of it as it is now. */
    private static Playout playout(DungeonLayout layout, List<RoomStatus.Room> rooms, List<AutopilotPlanner.Candidate> all,
                                   List<AutopilotPlanner.Candidate> hidden, java.util.function.Function<String, Double> need,
                                   AutopilotScore.State s, Wait wait) {
        Map<String, Double> insta = credited;   // what the order under way counts on stays what it was
        AutopilotPlanner.Shape shape = shape(layout, rooms, all, s, false, Set.of());
        credited = insta;
        Map<String, Double> guess = new java.util.HashMap<>();
        for (RoomStatus.Room r : rooms) {
            if (shape.instaSaving().containsKey(keyOf(r))) {
                double table = com.killer560.hub.dungeon.SimHooks.isActive() ? Double.NaN
                        : com.killer560.hub.autoclear.RoomClearTable.seconds(r.name());
                guess.put(keyOf(r), Playout.guess(table, clearEstimate(r)));
            }
        }
        Map<String, Double> needs = new java.util.HashMap<>();
        double gives = 0;   // short of the score with every secret, the run takes all there are, as the plan does
        for (AutopilotPlanner.Candidate c : all) {
            gives += c.kind() != AutopilotPlanner.Kind.SECRET ? 0 : c.gain() - (c.goBack() ? 0 : trapRoomPart.getOrDefault(c.room(), 0.0));
        }
        gives += hidden.stream().mapToDouble(AutopilotPlanner.Candidate::gain).sum();
        needs.put(null, Math.min(need.apply(null), gives));
        trapRoomPart.keySet().forEach(k -> needs.put(k, need.apply(k)));
        return new Playout(new Playout.Start(List.copyOf(all), hidden, tourTravel(), k -> needs.getOrDefault(k, Double.NaN),
                Map.copyOf(trapRoomPart), AutopilotScore.CRYPT_CAP - Math.clamp(s.crypts(), 0, AutopilotScore.CRYPT_CAP), planValue,
                lastHere, wait == null ? null : wait.room(), wait == null ? null : wait.waits(), shape,
                new AutopilotPlanner.Shape(shape.neighbours(), guess, Set.of()), AutoSecretConfig.getInstance().isQuizFirst(),
                wait == null ? k -> !AutopilotPlanner.TTT.equals(k) && !AutopilotPlanner.QUIZ.equals(k) && !"Water Board".equals(k) : wait.gap()));
    }

    /** Sets {@link #played} and the plan's rooms when the run played on ends sooner than {@code mine} (null while there is nothing to compare). */
    private static void playOn(Playout now, AutopilotPlanner.Choice mine, DungeonLayout layout, List<RoomStatus.Room> rooms,
                               List<AutopilotPlanner.Candidate> cands, AutopilotScore.State s, Wait wait, boolean ready) {
        if (mine != null && wait == null) {
            List<AutopilotPlanner.Candidate> work = withLastRoom(planned(cands));
            mine = AutopilotPlanner.hereFirst(mine, work, hereSecrets(work, planned(laterWork), lastHere),
                    AutopilotPlanner.endingIn(tourTravel(), skipLast), shape(layout, rooms, work, s, false, skipPlan), "");
        }
        List<Playout.Step> own = now.steps(mine, skipPlan);
        List<Playout.Step> best = ahead.choose(now, own);
        weighed = now;
        weighedSteps = best == null ? own : best;
        boolean mineStays = best == null || best.equals(own) || wait != null && !best.get(0).room().equals(wait.room())
                && !wait.gap().test(best.get(0).room()) || wait == null && cryptTrips(rooms, best, cands, s);
        LOGGER.info("[Autopilot] {}: {} | {}", mineStays ? "the plan's own order stays" : "the run played on ends sooner", best == null ? "none"
                : String.join(" > ", best.stream().map(Playout.Step::room).toList()), !ready ? "not played to its end yet" : best == null ? ""
                : String.format(Locale.US, "all in %.1f s, the plan's order %.1f s", now.end(best), own == null ? Double.NaN : Math.min(999, now.end(own))));
        if (mineStays) {
            return;
        }
        played = best;
        Set<String> take = new HashSet<>(ready ? Set.of() : skipPlan);
        for (Playout.Step k : best) {
            if (k.kind() == AutopilotPlanner.Kind.SECRET) {
                take.add(k.room());
            }
        }
        skipPlan = take;
        skipTrap = ready ? now.undone(best) : best.get(0).room().equals(skipTrap) ? null : skipTrap;
        skipLast = null;
    }

    /** Auto Crypt still has trips to add to {@code steps}, which only the plan counts in. */
    private static boolean cryptTrips(List<RoomStatus.Room> rooms, List<Playout.Step> steps, List<AutopilotPlanner.Candidate> cands,
                                      AutopilotScore.State s) {
        if (!AutoSecretConfig.getInstance().isAutoCrypt() || AutopilotScore.pointsShort(s) <= 0 || unreachedRooms(rooms, lastDist) != null) {
            return false;
        }
        int give = Math.max(0, s.crypts());
        for (AutopilotPlanner.Candidate k : cands) {
            give += k.kind() == AutopilotPlanner.Kind.SECRET && steps.stream().anyMatch(z -> z.room().equals(k.room())) ? k.crypts() : 0;
        }
        return give < AutopilotScore.CRYPT_CAP;
    }

    /**
     * {@link #played} as the plan of this decision; at a {@code board} (null: none) without a pick when its step is the first of those
     * that can be done: one with no candidate must never hide it behind itself.
     */
    private static AutopilotPlanner.Choice played(List<AutopilotPlanner.Candidate> cands, String board) {
        List<AutopilotPlanner.Candidate> tour = new ArrayList<>();
        boolean stay = false;
        for (Playout.Step k : played) {
            stay |= tour.isEmpty() && k.room().equals(board);
            java.util.stream.Stream.concat(cands.stream(), laterWork.stream()).filter(z -> z.kind() == k.kind() && z.room().equals(k.room())
                    && !tour.contains(z)).findFirst().ifPresent(tour::add);
        }
        return tour.isEmpty() && !stay ? null : new AutopilotPlanner.Choice(stay ? null : tour.get(0), "Solo: the run played on ends soonest",
                cands, tour, played.stream().map(Playout.Step::room).toList(), 0);
    }

    private static void take(AutopilotPlanner.WorkPlan plan) {
        skipPlan = plan.take();
        skipTrap = plan.undone();
        skipLast = plan.last();
    }

    /** {@code cands} as the plan has them: without the trap room it leaves undone, each room it takes worth all its secrets. */
    private static List<AutopilotPlanner.Candidate> planned(List<AutopilotPlanner.Candidate> cands) {
        return skipPlan == null ? cands : cands.stream().filter(k -> !k.room().equals(skipTrap)).map(Autopilot::planGain).toList();
    }

    private static AutopilotPlanner.Candidate planGain(AutopilotPlanner.Candidate c) {
        Integer n = c.kind() == AutopilotPlanner.Kind.SECRET && (skipPlan == null || skipPlan.contains(c.room()))
                ? secretsIn.get(c.room()) : null;
        return n == null ? c : c.withGain(n * planValue + c.crypts());
    }

    /** The secret score to cover: with a plan all its rooms here give (the rest is in rooms not seen yet), else what an S+ needs. */
    @SafeVarargs
    private static double plannedSecrets(AutopilotScore.State s, List<AutopilotPlanner.Candidate>... sides) {
        // The one rule the route's own stop goes by (routeDoneAtNeed): with no useful secret left a work plan's rooms ask for none.
        if (skipPlan == null || AutopilotScore.usefulSecrets(s) <= 0) {
            return AutopilotScore.usefulSecrets(s) * AutopilotScore.secretValue(s);
        }
        double sum = 0;
        for (List<AutopilotPlanner.Candidate> side : sides) {
            for (AutopilotPlanner.Candidate c : side) {
                sum += c.kind() == AutopilotPlanner.Kind.SECRET && skipPlan.contains(c.room())
                        ? Math.max(0, c.gain() - (c.goBack() ? 0 : trapRoomPart.getOrDefault(c.room(), 0.0))) : 0;
            }
        }
        return sum;
    }

    /** A room's key in a candidate: its name, or its main tile for an unidentified one (several share "Unknown"). */
    static String keyOf(RoomStatus.Room r) {
        return "Unknown".equals(r.name()) ? "Unknown@" + r.mainTile() : r.name();
    }

    static boolean teammateInside(RoomStatus.Room r) {
        return teammateOverride.contains(r.name()) || RoomStatus.teammateInside(r.cells());
    }

    /** The Interactive Map's trip by the straight distance to the room's nearest tile and the rooms crossed. Zero inside the room. */
    static double travelSeconds(DungeonLayout layout, RoomStatus.Room r, int steps) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || layout.currentRoom() == r.room()) {
            return 0;
        }
        double best = Double.MAX_VALUE;
        for (int t : r.tiles()) {
            BlockPos c = DungeonLayout.cellCenter(t);
            double dx = client.player.getX() - (c.getX() + 0.5);
            double dz = client.player.getZ() - (c.getZ() + 0.5);
            best = Math.min(best, Math.sqrt(dx * dx + dz * dz));
        }
        return tripSeconds(best, steps);
    }

    /** A map trip over {@code blocks} straight and {@code steps} rooms. */
    static double tripSeconds(double blocks, int steps) {
        return TripPrice.away(TripPrice.awayWarps(blocks), steps) / 20.0;
    }

    /** A trip of {@code steps} map rooms (32 blocks a room) by {@link #tripSeconds}; NaN for no way. */
    private static double stepsSeconds(int steps) {
        return steps == Integer.MAX_VALUE ? Double.NaN : tripSeconds(steps * 32, steps);
    }

    /**
     * Quiz before Ice Fill (killer560 2026-11-26: "it should always open quiz before icefill if both are on"): while the
     * floor's Quiz is still to do by its auto and Oruo has not begun, Ice Fill is not begun, in every mode,
     * so Ice Fill fills the Quiz's first wait instead of the Quiz being stood through after it. Lifts once the Quiz has
     * started, is done or failed, or was given up.
     */
    static boolean iceFillWaitsForQuiz(List<RoomStatus.Room> rooms, boolean pilot) {
        // The Autopilot does the Quiz as a puzzle (Do Puzzles + Auto Quiz) or by Quiz First; plain Auto Secret only by Quiz First.
        boolean quizComing = QuizPlan.wanted() || pilot && AutoSecretConfig.getInstance().isDoPuzzles() && autoFor("quiz");
        if (!quizComing || QuizPlan.gaveUp() || com.killer560.hub.puzzlesolvers.QuizState.started()
                || com.killer560.hub.puzzlesolvers.QuizState.done()) {
            return false;
        }
        for (RoomStatus.Room r : rooms) {
            if ("Quiz".equals(r.name()) && !puzzleFinished(r)) {
                if (!quizWaitSaid) {
                    quizWaitSaid = true;
                    LOGGER.info("[Autopilot] Ice Fill waits: the Quiz is started first (Quiz before Ice Fill)");
                }
                return true;
            }
        }
        return false;
    }

    private static boolean quizWaitSaid;

    /** The longest each Auto Puzzles auto is given credit for, standing in the room: only the base of
     *  {@link #puzzleTimeoutSeconds} now; the estimate is {@link AutopilotEstimates#puzzleSeconds}. */
    static double puzzleSeconds(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "ice fill" -> 12;
            case "ice path" -> 20;
            case "higher blaze", "lower blaze" -> 20;
            case "creeper beams" -> 15;
            case "boulder" -> 25;
            case "water board" -> 30;
            case "tic tac toe" -> 10;
            case "teleport maze" -> 10;
            case "quiz" -> 25;
            case "three weirdos" -> 6;
            default -> 30;
        };
    }

    /** How long to stand in a puzzle for its auto before moving on. */
    static int puzzleTimeoutSeconds(String name) {
        return (int) Math.min(120, Math.max(30, puzzleSeconds(name) * 3));
    }

    /** An empty quiver and an auto that only shoots: Blaze, and Creeper Beams unless it hits. Ice Path hits its fish. */
    static boolean noArrowsFor(String name) {
        return com.killer560.hub.util.Quiver.empty() && (name.regionMatches(true, name.length() - 5, "blaze", 0, 5)
                || "Creeper Beams".equalsIgnoreCase(name) && !AutoPuzzlesConfig.getInstance().isAutoBeamsMelee());
    }

    /** Whether Auto Puzzles has this puzzle's auto switched on (the master toggle included). */
    static boolean autoFor(String name) {
        AutoPuzzlesConfig a = AutoPuzzlesConfig.getInstance();
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "ice fill" -> a.isAutoIceFillEnabled();
            case "ice path" -> a.isAutoIcePathEnabled();
            case "higher blaze", "lower blaze" -> a.isAutoBlazeEnabled() && !noArrowsFor(name);
            case "creeper beams" -> a.isAutoBeamsEnabled() && !noArrowsFor(name);
            case "boulder" -> a.isAutoBoulderEnabled();
            case "water board" -> a.isAutoWaterEnabled()
                    && !com.killer560.hub.autopuzzles.AutoPuzzleActivity.gaveUpTwice("Water Board");
            case "tic tac toe" -> a.isAutoTicTacToeEnabled();
            case "teleport maze" -> a.isAutoTeleportMazeEnabled();
            case "quiz" -> a.isAutoQuizEnabled();
            case "three weirdos" -> a.isAutoWeirdosEnabled();
            default -> false;
        } && a.isAutoPuzzlesMasterEnabled();
    }

    /** An unfinished puzzle this run does: its auto is on and nobody else is at it. */
    static boolean puzzleOpen(RoomStatus.Room r) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        return r.isType("PUZZLE") && cfg.isDoPuzzles() && !rushOwed() && !puzzleFinished(r)
                && autoFor(r.name()) && !teammateInside(r)
                && com.killer560.hub.autopuzzles.PartyOccupancy.heldByOther(r.name()) == null
                && !PartyLoop.takenByOther("PUZZLE:" + keyOf(r));
    }

    /** Done or failed: the map's check or cross, or the tab list's ✔ / ✖. */
    static boolean puzzleFinished(RoomStatus.Room r) {
        char tab = ScoreCalculatorFeature.puzzleState(r.name());
        // Hypixel's "PUZZLE SOLVED!" line for him comes the tick the server solves it; the map's checkmark and the tab
        // list's tick come a refresh later.
        return r.cleared() || r.failed() || tab == '✔' || tab == '✖'
                || com.killer560.hub.autopuzzles.AutoPuzzleActivity.solvedByHim(r.name())
                // Oruo's last line is the finish: waiting for the map's check picked the Quiz a second time.
                || "Quiz".equals(r.name()) && com.killer560.hub.puzzlesolvers.QuizState.done();
    }

    /** The run's score inputs: the score calculator's, with the map filling anything it has not read yet. */
    /** The run's score state as the planner reads it (Auto Secret's Fastest Total asks what an S+ still needs). */
    static AutopilotScore.State scoreState(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        return state(layout, rooms);
    }

    private static AutopilotScore.State state(DungeonLayout layout, List<RoomStatus.Room> rooms) {
        ScoreCalculator.Result res = ScoreCalculatorFeature.currentResult();
        ScoreCalculator.Inputs in = ScoreCalculatorFeature.currentInputs();
        int mapSecrets = 0;
        int mapFound = 0;
        int mapCleared = 0;
        for (RoomStatus.Room r : rooms) {
            mapSecrets += r.secrets();
            mapFound += r.secrets() - r.unfound();
            mapCleared += r.cleared() ? 1 : 0;
        }
        if (res == null || in == null) {
            if (!noScoreSaid) {
                noScoreSaid = true;
                AutoSecretFeature.sayAutopilot("Score Calculator has no reading - the 300 check is off, so it does everything");
            }
            return new AutopilotScore.State(DungeonState.getFloor(), Math.max(1, layout.roomCount()), mapCleared, mapSecrets,
                    mapFound, 0, 0, 0, 100, -1, 0);
        }
        int totalRooms = res.totalRooms() > 0 ? res.totalRooms() : Math.max(1, layout.roomCount());
        int totalSecrets = Math.max(res.totalSecrets(), mapSecrets);
        int deathPenalty = Math.max(0, in.deaths() * 2 - (in.assumeSpiritPet() ? 1 : 0));
        // The Prince Auto Crypt still takes counts as had: he replaces a secret or a crypt on the way to 300.
        // A crypt whose kill was heard counts too: a trip planned before the tab has it opens a tomb for nothing.
        int crypt = AutoCrypt.cryptsAhead(in.crypts(), AutoCrypt.cryptOwed(in));
        return new AutopilotScore.State(in.floor(), totalRooms, Math.max(in.completedRooms(), mapCleared), totalSecrets,
                Math.max(in.secretsFound(), mapFound), res.bonus() + AutoCrypt.princeOwed(in) + crypt, deathPenalty,
                in.puzzlesFailed(), res.speed(), res.total(), in.crypts() + crypt);
    }
}
