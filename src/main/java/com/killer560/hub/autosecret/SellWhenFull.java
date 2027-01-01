package com.killer560.hub.autosecret;

import com.killer560.hub.autoclear.ClearHooks;
import com.killer560.hub.autoclear.DefendMelee;
import com.killer560.hub.autopuzzles.AutoWater;
import com.killer560.hub.autoroutes.MissedSecrets;
import com.killer560.hub.autoroutes.RouteExecutor;
import com.killer560.hub.autosell.AutoSellConfig;
import com.killer560.hub.autosell.AutoSellFeature;
import com.killer560.hub.autosell.SellSpace;
import com.killer560.hub.cheatutils.SecretAuraFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.scorecalc.ScoreCalculatorFeature;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.BeforeMove;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModScreens;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.PlaceRotationGuard;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.ServerLag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;

/**
 * Sell When Nearly Full (cheat build, the Dungeons Autopilot card, off by default): with Free Slots Left or fewer slots open
 * (or no more than the next room's item secrets need) and something of the sell list on him, the next step waits while {@code /trades} is opened, Auto Sell sells his list in it
 * (his lists and pace, with its own switch off too) and it is closed again.
 * <p>
 * Asked by every decision between two steps ({@link AutoSecretFeature}) and while Dungeons Autopilot waits for the run to
 * start, so never in a route, a moving puzzle, a trip or the boss; also in the Quiz's countdown, from {@link #WAIT_SLOTS}
 * free slots. Not once the full clear is finished; and not while the Blood Rush owes the Blood door, in the air or under a
 * screen of his. A mob near that sees him puts it off only while he still has room: the next decision asks again. {@code /trades} opens in a dungeon
 * but sells only with the Cookie Buff. No menu is tried once more at a later step; after that, or a menu that sold nothing,
 * one chat line and no more this run. Between two steps it sells no more than the secrets left can fill ({@link #slotsForTheRest}).
 * <p>
 * Sell at Run Start (its own switch, off by default): once per dungeon, while Dungeons Autopilot waits for the start, the
 * same sale with any free slots; {@link GreenRoomStart} holds its walk or warp until it is through. A sale before the start
 * stops while the countdown still leaves time for that walk, and what is left is sold later.
 */
public final class SellWhenFull {
    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");

    /** CLOSE: the menu only waits to be closed. LATE: nothing waits for the menu any more, but it is closed should it still open. */
    private enum State { IDLE, STILL, OPEN, SELL, CLOSE, LATE }

    private static final int STILL_TICKS = 20;
    /** Past his ping: Hypixel opened it 1 to 6 ticks after the command. */
    private static final int OPEN_TICKS = 20;
    private static final int LATE_TICKS = 40;
    /** Auto Sell starts in the tick it first sees the menu; a visit past the second is cut (a full inventory at its slowest pace). */
    private static final int START_TICKS = 3;
    private static final int SELL_TICKS = 600;
    /** Past his ping, from Auto Sell's last tick: the longest its last click's answer is waited for. */
    private static final int ANSWER_TICKS = 3;
    private static final int RETRY_TICKS = 100;
    /** The longest the walk to the door waits for a run start sale that cannot begin. */
    private static final int WALK_HOLD_TICKS = 100;
    /** Past his ping: the last click's answer, the close and the walk's first key. */
    private static final int WRAP_TICKS = 10;
    /** The same server this soon after a run start sale is that dungeon again (a reconnect). */
    private static final long SAME_DUNGEON_MS = 300_000;
    /** A mob this near that sees him is a fight. */
    private static final double MOB_RANGE = 16;
    /** A wait this long holds a whole sale, so one costs nothing there: it sells already at {@link #WAIT_SLOTS} free. */
    private static final int WAIT_TICKS = 140;
    private static final int WAIT_SLOTS = 10;
    /** Slots a sale in the middle of the run opens past the secrets and rooms left: other drops and the boss's reward chest. */
    private static final int DROP_SLOTS = 12;
    /** Fewer stacks than this left unsold save less than a second sale would cost. */
    private static final int WORTH_LEAVING = 4;

    private static State state = State.IDLE;
    private static int ticks;
    private static long lag;
    /** The Trades menu this opened, or null. */
    private static AbstractContainerScreen<?> menu;
    private static boolean sawSale;
    /** {@link #ticks} when Auto Sell was last at work. */
    private static int sellingTick;
    /** Begun before the run's start, so its start ends it. */
    private static boolean armed;
    private static boolean cut;
    private static long begunAt;

    /** The world (identity hash) the fields below are for: a new run starts them over. */
    private static int world;
    private static boolean off;
    private static int misses;
    /** Listed stacks the last sale left unsold: no reason to open the menu again. */
    private static int refused;
    private static long retryAt;
    private static int free;
    private static int listed;
    /** Free slots this sale stops at: each stack past them only holds the run up. */
    private static int enough;
    /** Free slots the next room's item secrets need. */
    private static int need;
    private static String nextRoomForTest;
    /** The run start sale of this world was asked for, on which server and when, and since when the walk waits for it. */
    private static boolean startDone;
    private static String startServer;
    private static long startAt;
    private static long walkHeldSince;

    // For the testkit: menus asked for, sales finished, stacks sold.
    private static int asked;
    private static int sales;
    private static int sold;

    private SellWhenFull() {
    }

    /** The next step is held while it sells (Auto Secret's tick and START return at once). */
    public static boolean holding() {
        return state != State.IDLE && state != State.LATE;
    }

    /**
     * Every decision asks first. @return true when the step waits for a sale. While something of the room is still being
     * {@code taken} the sale waits for it, except with no slot left: then it could not be picked up anyway.
     */
    static boolean holdsStep(Minecraft client, boolean taken) {
        LocalPlayer p = client.player;
        // Sells at any score until the full clear is finished (his call, 12-27), then no new sale.
        return holding() || p != null && due(p, 0) && !AutoSecretFeature.fullClearDone()
                && (taken && free > 0 || begin(client, p, false, false));
    }

    /** A wait with {@code left} ticks of nothing to do (the Quiz's countdown). @return true when a sale began in it. */
    public static boolean holdsWait(Minecraft client, long left) {
        LocalPlayer p = client.player;
        return state == State.IDLE && left >= WAIT_TICKS + PingTracker.automationMs() / 50 && p != null && due(p, WAIT_SLOTS)
                && !AutoSecretFeature.fullClearDone() && still(client, p) && begin(client, p, false, true) && holding();
    }

    /** A puzzle restart's draft needs a slot: sells now, while that puzzle's auto holds. @return true when a sale began. */
    public static boolean sellForDraft(Minecraft client) {
        LocalPlayer p = client.player;
        if (p == null || state != State.IDLE || !AutoSecretConfig.getInstance().isSellWhenFull() || !Modules.installed("autosell")) {
            return holding();
        }
        newWorld(p);
        need = 0;
        free = SellSpace.free(p);
        listed = SellSpace.listed(p);
        return !off && listed > refused && begin(client, p, false, true) && holding();
    }

    /** Item secrets still to get in {@code room}, its Redstone Key too: what picking them up takes in slots. */
    public static int itemsIn(String room) {
        var entry = RoomDatabase.lookupByName(room);
        boolean key = entry != null && entry.secretCoords != null && entry.secretCoords.redstoneKey != null
                && !entry.secretCoords.redstoneKey.isEmpty();
        return (key ? 1 : 0) + (int) MissedSecrets.left(room).stream().filter(s -> s.kind() == MissedSecrets.Kind.ITEM).count();
    }

    /** Dungeons Autopilot's END tick while it waits for the run to start: the same sale, at no cost to the run. */
    static void whileArmed(Minecraft client) {
        LocalPlayer p = client.player;
        long now = ClearExecutor.clientTick();
        if (state == State.IDLE && p != null && !GreenRoomStart.lastSecond(client) && !noTimeLeft(client)
                && (now % 5 == 0 && startDue(p) || now % 10 == 0 && due(p, 0)) && still(client, p)) {
            begin(client, p, true, false);
        }
    }

    /** GreenRoomStart asks before it walks or warps: a sale is under way, or the run start's is about to begin. */
    static boolean holdsWalk(Minecraft client) {
        LocalPlayer p = client.player;
        if (holdsRunStart()) {
            return true;
        }
        if (p == null || !DungeonsAutopilot.isArmed() || GreenRoomStart.lastSecond(client) || noTimeLeft(client) || !startDue(p)) {
            return false;
        }
        long now = ClearExecutor.clientTick();
        if (walkHeldSince == 0 || ModScreens.blocksAutomation(client)) {
            walkHeldSince = now;
        }
        return now - walkHeldSince < WALK_HOLD_TICKS;
    }

    /** The countdown leaves no more than the walk to the door needs: nothing is sold past this. */
    private static boolean noTimeLeft(Minecraft client) {
        long left = GreenRoomStart.ticksToStart(client);
        return left != Long.MAX_VALUE
                && left <= GreenRoomStart.ticksNeeded(client) + WRAP_TICKS + PingTracker.automationMs() / 50;
    }

    /** No more clicks: the menu closes once the one in flight is answered. */
    private static void wrapUp() {
        if (state != State.SELL) {
            cancel("no time left before the start");
        } else if (!cut) {
            LOGGER.info("[SellWhenFull] stopping for the walk to the door, {} stack(s) left", SellSpace.listed(Minecraft.getInstance().player));
            cut = true;
            AutoSellFeature.order(null);
        }
    }

    /** The run may not start moving: a sale's menu is open, or was canceled with its {@code /trades} still unanswered. */
    static boolean holdsRunStart() {
        return holding() || state == State.LATE && cut && ticks <= OPEN_TICKS + PingTracker.automationMs() / 50;
    }

    /** Sell at Run Start still to do in this dungeon, with something of the list on him. */
    private static boolean startDue(LocalPlayer p) {
        // The sim has no /trades.
        if (!AutoSecretConfig.getInstance().isSellAtRunStart() || !Modules.installed("autosell")
                || !DungeonState.isInDungeon() || DungeonState.isRoomSim()) {
            return false;
        }
        newWorld(p);
        String server = DungeonRun.server();
        if (off || startDone || ClearExecutor.clientTick() < retryAt
                || server != null && server.equals(startServer) && System.currentTimeMillis() - startAt < SAME_DUNGEON_MS) {
            return false;
        }
        need = 0;
        free = SellSpace.free(p);
        listed = SellSpace.listed(p);
        return listed > 0;
    }

    private static void newWorld(LocalPlayer p) {
        int now = System.identityHashCode(p.level());
        if (now != world) {
            world = now;
            off = false;
            misses = 0;
            refused = 0;
            retryAt = 0;
            startDone = false;
            walkHeldSince = 0;
        }
    }

    private static boolean due(LocalPlayer p, int atLeast) {
        AutoSecretConfig cfg = AutoSecretConfig.getInstance();
        if (!cfg.isSellWhenFull() || !Modules.installed("autosell")) {
            return false;
        }
        newWorld(p);
        if (off || ClearExecutor.clientTick() < retryAt) {
            return false;
        }
        var next = Autopilot.nextInTour();
        String room = nextRoomForTest != null ? nextRoomForTest : next == null ? null : next.room();
        need = room == null ? 0 : itemsIn(room);
        if ((free = SellSpace.free(p)) > Math.max(Math.max(cfg.getSellFreeSlots(), need), atLeast)) {
            return false;
        }
        listed = SellSpace.listed(p);
        refused = Math.min(refused, listed);
        return listed > refused;
    }

    /** @return true when the step waits: a sale began, or a screen of his holds everything anyway. */
    private static boolean begin(Minecraft client, LocalPlayer p, boolean beforeRun, boolean inWait) {
        if (ModScreens.blocksRoute(client)) {
            return true;
        }
        // chestLeft: that decision is made in the middle of Water Board (AutoSecretFeature.leaveForChest).
        // In the Quiz's countdown its auto only waits, and waits out the menu too.
        if (ModScreens.blocksAutomation(client) || Activities.isRunning("autoroutes")
                || !inWait && (Activities.isRunning("autopuzzles") || QuizPlan.running())
                || AutoSecretFeature.gapAway() || AutoWater.chestLeft() != null
                || !beforeRun && !inWait && AutoSecretFeature.rushFirst(DungeonLayout.capture())
                || (inWait || free > Math.max(1, need)) && DefendMelee.mobNear(p, MOB_RANGE)) {
            return false;
        }
        LOGGER.info("[SellWhenFull] {} free slot(s), {} stack(s) on the sell list: selling before the {}", free, listed,
                beforeRun ? "run" : inWait ? "wait is over" : "next step");
        enough = beforeRun || inWait ? Integer.MAX_VALUE : slotsForTheRest();
        armed = beforeRun;
        cut = false;
        begunAt = ClearExecutor.clientTick();
        to(State.STILL);
        if (HotbarSelect.inTick() && still(client, p)) {
            BeforeMove.queue(SellWhenFull::ask);   // decided at a tick's START: the command goes in that tick
        }
        return true;
    }

    /**
     * Free slots the rest of the run can fill: one for each secret and each uncleared room of the whole floor (the tab's totals,
     * so unexplored rooms count, at any score), and {@link #DROP_SLOTS}. Everything is sold while those are unknown, and unless
     * this run began with a run start sale: without one the stacks left over only cost a menu visit in the next run.
     */
    private static int slotsForTheRest() {
        var in = ScoreCalculatorFeature.currentInputs();
        var score = ScoreCalculatorFeature.currentResult();
        if (!startDone || !AutoSecretConfig.getInstance().isSellAtRunStart() || in == null || score == null
                || in.secretsFound() <= 0 || in.secretsPercent() <= 0 || score.totalRooms() <= 0) {
            return Integer.MAX_VALUE;
        }
        int slots = Math.max(0, score.totalSecrets() - in.secretsFound())
                + Math.max(0, score.totalRooms() - in.completedRooms()) + DROP_SLOTS
                + Math.max(AutoSecretConfig.getInstance().getSellFreeSlots(), need);
        return free + listed - slots < WORTH_LEAVING ? Integer.MAX_VALUE : slots;
    }

    private static void to(State next) {
        state = next;
        ticks = 0;
        lag = ServerLag.mark();
    }

    /** He stands, and the server has heard it (a command beside an input, sneak or sprint is GrimAC's ChatC), with no click due. */
    private static boolean still(Minecraft client, LocalPlayer p) {
        var o = client.options;
        return p.onGround() && OutgoingChat.standingStill() && !p.input.keyPresses.jump() && AutoHooks.serverStill.getAsBoolean()
                && !ClearExecutor.isBusy() && !ClearExecutor.warpInFlight() && RouteExecutor.endLandingUnreached() == null
                && !o.keyUse.isDown() && !o.keyAttack.isDown() && !ActionGate.hisClickQueued(o.keyUse)
                && !ActionGate.hisClickQueued(o.keyAttack) && !SecretAuraFeature.clickDue(client);
    }

    /** START of every tick, from Auto Secret's handler: ahead of Auto Sell's in the same tick. */
    static void tickStart(Minecraft client) {
        if (state == State.IDLE) {
            return;
        }
        LocalPlayer p = client.player;
        if (p == null || client.level == null) {
            end();
            return;
        }
        if (armed && (ClearHooks.runStarted() || GreenRoomStart.lastSecond(client))) {
            cancel("the run starts");
        } else if (armed && holding() && noTimeLeft(client)) {
            wrapUp();
        }
        ticks++;
        Screen screen = McCompat.screen(client);
        boolean over = ticks > ServerLag.ticksSince(lag) + switch (state) {
            case OPEN -> OPEN_TICKS + PingTracker.automationMs() / 50;
            case LATE -> LATE_TICKS;
            default -> STILL_TICKS;
        };
        switch (state) {
            case STILL -> {
                if (over || ModScreens.blocksAutomation(client)) {
                    LOGGER.info("[SellWhenFull] not sold: {}", ModScreens.blocksAutomation(client) ? "a screen opened" : "he did not come to a stand");
                    retryAt = ClearExecutor.clientTick() + RETRY_TICKS;
                    end();
                } else if (still(client, p)) {
                    BeforeMove.queue(SellWhenFull::ask);
                }
            }
            case OPEN, LATE -> {
                if (screen instanceof AbstractContainerScreen<?> c && p.containerMenu != p.inventoryMenu
                        && AutoSellFeature.isSellScreen(c, AutoSellConfig.getInstance())) {
                    opened(c);
                } else if (over) {
                    noMenu();
                }
            }
            default -> {
                if (screen == menu) {
                    BeforeMove.queue(SellWhenFull::closeWhenSold);
                } else {
                    finish(p, false);
                }
            }
        }
    }

    /** Head of this tick's movement packet, behind any click of his: all of it asked again, his keys were read since. */
    private static void ask() {
        Minecraft client = Minecraft.getInstance();
        if (state != State.STILL || client.player == null || ModScreens.blocksAutomation(client) || !still(client, client.player)
                || PlaceRotationGuard.acceptSinceMove() || !ActionGate.tryAct(ActionGate.Actor.AUTO_SELL_CMD)) {
            return;
        }
        asked++;
        if (armed && AutoSecretConfig.getInstance().isSellAtRunStart()) {
            startDone = true;
            startServer = DungeonRun.server();
            startAt = System.currentTimeMillis();
        }
        to(State.OPEN);
        if (!ServerCommands.toServer("trades")) {
            noMenu();
        }
    }

    private static void opened(AbstractContainerScreen<?> c) {
        menu = c;
        sawSale = false;
        cut = state == State.LATE;
        if (!cut) {
            misses = 0;
            AutoSellFeature.order(c, enough);
        }
        to(cut ? State.CLOSE : State.SELL);
    }

    private static void noMenu() {
        if (state == State.LATE) {
            end();
            return;
        }
        LOGGER.info("[SellWhenFull] /trades did not open within {} tick(s) (try {})", ticks, misses + 1);
        retryAt = ClearExecutor.clientTick() + RETRY_TICKS;
        if (++misses > 1) {
            giveUp("/trades did not open");
        }
        to(State.LATE);
    }

    private static void giveUp(String why) {
        off = true;
        ModChat.send("Autopilot", ModChat.bad("Nothing sold"), ModChat.dim(" - " + why + ". Not tried again this run"));
    }

    /** The tick Auto Sell is through (its START has run): the menu closes in it, so the next step is decided at its end. */
    private static void closeWhenSold() {
        Minecraft client = Minecraft.getInstance();
        if (menu == null || McCompat.screen(client) != menu || client.player == null) {
            return;
        }
        boolean selling = !cut && Activities.isRunning("autosell");
        if (selling) {
            sawSale = true;
            sellingTick = ticks;
        }
        if (state == State.SELL && ticks < SELL_TICKS
                && (selling || (sawSale ? answerDue(client.player) : !cut && ticks < START_TICKS))
                || !ActionGate.tryAct(ActionGate.Actor.AUTO_SELL, menu)) {
            return;
        }
        AutoSellFeature.order(null);   // ahead of the close, or its visit ends as "screen closed"
        client.player.closeContainer();
        finish(client.player, true);
    }

    /**
     * Auto Sell is through but a stack of the list is still here: it can take the answer to the click before for its last
     * one's, and an answer that comes after the close is dropped, so a sold stack would stay in his inventory.
     */
    private static boolean answerDue(LocalPlayer p) {
        return ticks <= sellingTick + ANSWER_TICKS + PingTracker.automationMs() / 50 + ServerLag.ticksSince(lag)
                && SellSpace.free(p) < enough && SellSpace.listed(p) > 0;
    }

    /** The menu is gone: closed here ({@code ours}), by him or by the server. */
    private static void finish(LocalPlayer p, boolean ours) {
        int left = SellSpace.listed(p);
        int gone = listed - left;
        LOGGER.info("[SellWhenFull] {} stack(s) sold in {} tick(s){}, {} free slot(s) now", gone,
                ClearExecutor.clientTick() - begunAt, cut ? " (cut short)" : "", SellSpace.free(p));
        if (!cut) {
            sales++;
            sold += gone;
            refused = SellSpace.free(p) >= enough ? 0 : left;
            if (ours && gone <= 0) {
                giveUp("the Trades menu took none of it (it needs a Booster Cookie)");
            }
        }
        end();
    }

    private static void end() {
        state = State.IDLE;
        if (menu != null) {
            menu = null;
            AutoSellFeature.order(null);
        }
    }

    /** The run part it belongs to stopped, hides or starts: what is open is closed at the next safe tick, nothing is said. */
    static void cancel(String why) {
        if (!holding()) {
            return;
        }
        LOGGER.info("[SellWhenFull] canceled ({}): {}", state, why);
        cut = true;
        armed = false;
        if (state == State.STILL) {
            end();
        } else if (state == State.OPEN) {
            retryAt = ClearExecutor.clientTick() + LATE_TICKS;
            to(State.LATE);
        } else {
            AutoSellFeature.order(null);
            to(State.CLOSE);
        }
    }

    // ------------------------------------------------------------------------------------------------- testkit only

    /** Testkit: sells where he stands as if a decision had asked, whatever the slots; false when nothing begins. */
    public static boolean testSellHere() {
        Minecraft client = Minecraft.getInstance();
        if (state != State.IDLE || client.player == null) {
            return false;
        }
        free = SellSpace.free(client.player);
        listed = SellSpace.listed(client.player);
        return begin(client, client.player, false, false) && holding();
    }

    /** Testkit: the next room planned (null: the Autopilot's own). */
    public static void nextRoomForTest(String room) {
        nextRoomForTest = room;
    }

    public static int asked() {
        return asked;
    }

    public static int sales() {
        return sales;
    }

    public static int sold() {
        return sold;
    }

    public static String state() {
        return state.name();
    }
}
