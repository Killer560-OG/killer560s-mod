package com.killer560.hub.terminals;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.mixin.SlotClickInvoker;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.StainedGlassPaneBlock;

import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McItems;

/** Highlights the correct slot(s) to click in Floor 7 terminals (outlines plus number/click-count labels); the
 *  solver itself never clicks. Auto Terminals and friends click from its results. See {@link TerminalSolverConfig}. */
public final class TerminalSolverFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoterminal");

    private static final int SLOT_SIZE = 16;

    // Custom GUI grid cell size (16px item + 2px gap); the Scale setting enlarges it via a pose transform.
    private static final int CELL_SIZE = 18;
    private static final int GRID_COLUMNS = 9;
    private static final int PANEL_PADDING = 6;

    // A container GUI appends the player's 36 inventory+hotbar slots; subtracting them isolates the terminal grid.
    private static final int PLAYER_INVENTORY_SIZE = 36;

    // Overlay colors live in TerminalSolverConfig.OverlayColor; read fresh on every draw so the color picker updates live.
    /** The panel behind a terminal's custom GUI: the Panel Background Color setting, or on a Menu Theme the theme's panel. */
    private static int panelBackground() {
        com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.TERMINAL_SOLVER);
        return menu == null ? color(TerminalSolverConfig.OverlayColor.PANEL_BACKGROUND) : menu.panel();
    }

    private static int panelBorder() {
        com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.TERMINAL_SOLVER);
        return menu == null ? color(TerminalSolverConfig.OverlayColor.PANEL_BORDER) : menu.accent();
    }

    private static int color(TerminalSolverConfig.OverlayColor key) { return TerminalSolverConfig.color(key); }

    // Rubix: each click advances a pane ONE step through this 5-color cycle; no neighbor coupling.
    private static final List<DyeColor> RUBIX_COLOR_ORDER =
            List.of(DyeColor.ORANGE, DyeColor.YELLOW, DyeColor.GREEN, DyeColor.BLUE, DyeColor.RED);

    private static final Map<DyeColor, List<String>> SELECT_PREFIXES = Map.ofEntries(
            Map.entry(DyeColor.BLACK, List.of("black", "ink")),
            Map.entry(DyeColor.BLUE, List.of("blue", "lapis")),
            Map.entry(DyeColor.BROWN, List.of("brown", "cocoa")),
            Map.entry(DyeColor.WHITE, List.of("white", "bone", "wool")),
            Map.entry(DyeColor.GREEN, List.of("green", "cactus")),
            Map.entry(DyeColor.RED, List.of("red", "rose")),
            Map.entry(DyeColor.YELLOW, List.of("yellow", "dandelion")),
            Map.entry(DyeColor.LIGHT_GRAY, List.of("silver", "light gray"))
    );

    private static TerminalType currentType;
    // Wall-clock time the tracked terminal was first detected; reset when a different terminal opens, reported when tracking stops.
    private static long terminalOpenedAtMs = 0L;
    private static Map<Integer, SlotHighlight> currentHighlights = Map.of();
    private static int currentTerminalSlotCount;
    private static boolean wasHoldingCarriedItem;
    // A terminal's items can read as unpopulated for a frame or two after opening, which made computeGridBounds
    // guess 9 wide and flash a big panel. The last real bounds are reused for that frame; cleared per terminal.
    private static GridBounds lastGoodBounds;
    // Container data keeps settling for several frames after open. Nothing is drawn until the item data has been
    // identical for two frames (hasStabilizedOnce), then never re-checked for that terminal; a fixed timer flashed or lagged.
    private static boolean hasStabilizedOnce;
    // Hypixel sends two "Screen opened" packets back to back; a first click landing between them goes to a container
    // id about to be replaced and is dropped. A short settle window (from clickContentStabilized, re-armed by a quick reopen) avoids it.
    private static long stabilizedAtMs;
    public static final long INITIAL_CLICK_SETTLE_MS = 500;
    // Auto-click's own stability gate, separate from the render-only hasStabilizedOnce: a quick reopen swaps in a
    // fresh container, so clicking re-stabilizes against it without blanking the drawn Custom GUI panel.
    private static boolean clickContentStabilized;
    private static List<ItemStack> clickStabilitySnapshot = List.of();
    private static List<ItemStack> previousItemsSnapshot = List.of();

    // --- Auto Terminals (cheat only), clicking from the per-frame solve() results; see tickAutoClick. ---
    // The delay is rolled once after each click and stored as the next-eligible timestamp, so the gate does not jitter per frame.
    private static long nextAutoClickAllowedAtMs;
    // Per-slot pending set: a sent click stays pending until its slot is seen to change (checkPendingClicks); order-free
    // types pick another non-pending highlight meanwhile, and an unconfirmed click is retried after retryTimeoutMs.
    /** {@code left}: clicks sent on this slot whose answers are still due (a Rubix pane burst several times), so the pane
     *  stays pending until its last answer and is never clicked again from a half-answered color. */
    private record PendingClick(int slot, long firstSentAtMs, long sentAtMs, ItemStack snapshot, int attempt, int left) {
        PendingClick(int slot, long firstSentAtMs, long sentAtMs, ItemStack snapshot, int attempt) {
            this(slot, firstSentAtMs, sentAtMs, snapshot, attempt, 1);
        }
    }

    private static final Map<Integer, PendingClick> pendingClicks = new LinkedHashMap<>();

    /** A Rubix PICKUP click predicts locally: the slot reads EMPTY until the server answers, and a dropped click never
     *  sends it back. Each predicted slot keeps its pre-click stack; the server's update wins, and once the answer is
     *  overdue the last server stack is put back. */
    private record PredictedSlot(ItemStack before, long sentAtMs) {
    }

    private static final Map<Integer, PredictedSlot> predictedSlots = new LinkedHashMap<>();

    /** Called BEFORE a click that may predict locally; remembers what the server last said about the slot. */
    static void notePredictedPickup(AbstractContainerScreen<?> screen, int slotIndex, long now) {
        List<Slot> slots = screen.getMenu().slots;
        if (slotIndex < 0 || slotIndex >= slots.size()) return;
        ItemStack stack = slots.get(slotIndex).getItem();
        if (stack.isEmpty()) return;
        PredictedSlot old = predictedSlots.get(slotIndex);
        predictedSlots.put(slotIndex, new PredictedSlot(old != null ? old.before() : stack.copy(), now));
    }

    /** How long a predicted slot may read empty before the server's last state is restored: a round trip plus a few ticks. */
    static long predictionTimeoutMs() {
        return Math.max(250L, 2L * Math.max(0, com.killer560.hub.util.PingTracker.bestMs()) + 150L);
    }

    /** Per frame: drops entries the server has answered, restores the overdue ones. */
    private static void resyncPredictedSlots(AbstractContainerScreen<?> screen, long now) {
        if (predictedSlots.isEmpty()) return;
        List<Slot> slots = screen.getMenu().slots;
        long timeout = predictionTimeoutMs();
        var it = predictedSlots.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (e.getKey() >= slots.size()) {
                it.remove();
                continue;
            }
            Slot slot = slots.get(e.getKey());
            if (!slot.getItem().isEmpty()) {
                it.remove();
            } else if (now - e.getValue().sentAtMs() >= timeout) {
                slot.set(e.getValue().before().copy());
                LOGGER.info("{} slot {} still empty {} ms after a click (server never answered): put its last server state back",
                        DIAG_TAG, e.getKey(), now - e.getValue().sentAtMs());
                it.remove();
            }
        }
    }
    // Set once another mod's slotClicked mixin has thrown on this terminal (see invokeSlotClicked); both click loops stand down.
    private static boolean foreignClickFailed;
    /** Container clicks that reached {@code MultiPlayerGameMode.handleContainerInput} (TerminalClickSentMixin), and terminal
     *  clicks another mod canceled before that (the testkit reads it). */
    public static int containerInputs;
    static int swallowedClicks;
    /** Slots whose last click another mod canceled, and when: the paced clicker picks another slot for {@link #REFUSED_MS}
     *  when one is free, so a refused Rubix pane cannot hold the clicker while other panes wait. */
    private static final Map<Integer, Long> refusedAtMs = new HashMap<>();
    private static final long REFUSED_MS = 300;
    // 600 not 400: a lag spike past a shorter floor re-clicked correct Panes back to wrong before the confirm arrived.
    private static final long MIN_RETRY_TIMEOUT_MS = 600;
    private static final long MAX_LATENCY_BASED_RETRY_TIMEOUT_MS = 1500;

    // ---- Hypixel's click limit: a terminal takes at most 5 clicks in 10 server ticks and drops the rest silently.
    // Every send is noted here; a paced click waits for room and Burst Finish waits until its burst (at most 5) fits.
    // The window carries one tick of margin for server tick jitter. ----
    static final int CLICK_LIMIT = 5;
    static final long CLICK_LIMIT_WINDOW_MS = 550;
    private static final long[] recentClickAtMs = new long[CLICK_LIMIT];
    private static int recentClickIndex;

    /** @return how many more terminal clicks may go at {@code now} without the server dropping one. */
    static int clickBudget(long now) {
        int n = CLICK_LIMIT;
        for (long at : recentClickAtMs) {
            if (now - at < CLICK_LIMIT_WINDOW_MS) n--;
        }
        return n;
    }

    /** @return whether a terminal click sent now would be over Hypixel's limit (the auto paths wait instead). */
    public static boolean clickLimited() { return clickBudget(System.currentTimeMillis()) <= 0; }

    // Session-wide moving average of send -> confirm latency, so a retry cannot fire before a slow confirm lands and flip a Panes pane back.
    private static double confirmLatencyEmaMs = -1;
    // refreshState only runs while a screen renders, so a close to no screen is caught by ensureCloseWatcherRegistered.
    private static boolean closeWatcherRegistered;
    private static int noScreenTicks;
    private static final int CLOSE_CONFIRM_TICKS = 2;
    // Melody state is not derived from currentHighlights; it is tracked each frame from the lime/magenta marker panes.
    private static Integer melodyButtonRow;
    private static Integer melodyCurrentColumn;
    private static Integer melodyCorrectColumn;
    private static int lastMelodyClickedRow = -1;
    /** Rows (bit per index into melodyButtons) Auto Melody has clicked on this board and not seen MISSED since; neither
     *  the live nor the lookahead path clicks a row whose bit is set. A bit clears only when the pane is seen MOVING on
     *  that row after the click ({@link #melodyClickedColumn}): the click missed and the row is due again. A lookahead
     *  click's row counts as seen only from its first frame on that row, since a fresh row's pane may start anywhere. */
    private static int melodyRowsClicked;
    /** Per clicked row: the pane's column when the row was clicked (live or lookahead; a burst's early click goes before its row shows). */
    private static final int[] melodyClickedColumn = new int[8];
    /** How long after a live click that finished a row the next row first showed (client ms; Hypixel adds ~400 ms to the
     *  trip, the sim none), 0 until seen; logged, and read by the testkit. */
    private static long melodyRowShowDelayMs;
    private static long melodyLiveClickAtMs;
    private static int melodyLiveClickRow = -1;
    /** Rows clicked EARLY by a burst (before the board showed them active) whose result is not known yet, and when. */
    private static int melodyEarlyRows;
    private static final long[] melodyEarlyAtMs = new long[8];
    /** Early burst clicks sent, and those the board then showed as taken. Read by the testkit. */
    static int melodyEarlyFired, melodyEarlyTaken;
    /** The slot the moving pane was last seen in. */
    private static int melodyPaneSlot = -1;
    /** When the Melody board was last scanned (every frame while it is open). */
    private static long melodyLastScanMs;
    /** When the pane last STEPPED (moved column on one row), and on which chest row: the server's step clock. A row
     *  change is not a step: the clock keeps running on the next row. The board's first position starts it at open. */
    private static long melodyLastStepAtMs;
    private static int melodyLastStepChestRow = -1;
    /** The last few times between two pane steps on one row (ms); their median is the board's step time. */
    private static final long[] melodyStepSamples = new long[5];
    private static int melodyStepCount;
    /** A live click goes out only if the server will still have the pane on the target when it arrives: the pane's
     *  time on the target so far, plus a round trip, plus this (a server tick), must be under one step. */
    static final long MELODY_LATE_MARGIN_MS = 50;
    /** Live matches let go because the pane had stood there too long for the click to reach it (testkit reads it). */
    static int melodyLateSkips;
    /** Lookahead clicks dropped because they would have arrived after the pane stepped (testkit reads it). */
    static int melodyLookaheadDropped;
    private static boolean melodyPingDemand;
    /** Lookahead clicks actually sent since the game started. Read by the testkit (275-277); nothing in the mod reads it. */
    static int melodyLookaheadFired;
    /** Lookahead clicks queued (each is then fired or dropped). Read by the testkit; nothing in the mod reads it. */
    static int melodyLookaheadQueued;
    private static long lastMelodyClickAtMs;
    // Lookahead clicks queued by tickMelodyAutoClick, one a tick; re-validated against the terminal still being open.
    private record ScheduledMelodyClick(int row) {
    }
    private static final Deque<ScheduledMelodyClick> scheduledMelodyClicks = new ArrayDeque<>();
    /** The open Melody board's row buttons, top row first, re-read every frame ({@link TerminalLayouts#melodyButtonSlots});
     *  a row index in this class indexes this array. */
    private static int[] melodyButtons = {16, 25, 34, 43};
    /** Set once per terminal when a settled "Click in order!" board's number count has been recorded. */
    private static boolean numbersCountNoted;

    // Public: TermismPracticeScreen (another package) reuses this record via the public solve entry point.
    public record SlotHighlight(int color, String label, boolean primary) {
        /** The 2-arg form every solver except Numbers uses; {@code primary} only matters for Numbers
         *  (see {@link #pickAutoClickTarget}), marking the ONE slot to click next. */
        public SlotHighlight(int color, String label) { this(color, label, false); }
    }

    private TerminalSolverFeature() {
    }

    // Identity of the tracked terminal: refreshState compares the live container id and screen to spot a quick reopen.
    private static final String DIAG_TAG = "[AutoTerms]";

    private static int diagContainerId = -1;
    private static int diagScreenIdentity;

    /** @return how long a sent click may stay unconfirmed before it is re-sent: 3x Max Delay floored at
     *  {@link #MIN_RETRY_TIMEOUT_MS}, never below 3x the measured confirm latency (capped). */
    private static long retryTimeoutMs(TerminalSolverConfig cfg) {
        long timeout = Math.max(3L * cfg.getAutoClickMaxDelayMs(), MIN_RETRY_TIMEOUT_MS);
        if (confirmLatencyEmaMs > 0) {
            timeout = Math.max(timeout, Math.min(Math.round(confirmLatencyEmaMs * 3), MAX_LATENCY_BASED_RETRY_TIMEOUT_MS));
        }
        return timeout;
    }

    /** Per frame, O(pending): a sent click stays in {@link #pendingClicks} until its slot changes (the server's answer).
     *  An EMPTY slot is not a confirmation (Rubix predicts the pickup locally); only a replacement item counts. An
     *  unchanged slot the solver no longer highlights is released too, so it cannot pin the set forever. */
    private static void checkPendingClicks(List<ItemStack> items, long now) {
        if (pendingClicks.isEmpty()) return;
        var it = pendingClicks.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            PendingClick pending = entry.getValue();
            if (pending.slot() < 0 || pending.slot() >= items.size()) {
                it.remove();
                continue;
            }
            ItemStack current = items.get(pending.slot());
            if (current.isEmpty()) continue;
            boolean changed = !ItemStack.matches(current, pending.snapshot());
            boolean highlighted = currentHighlights.containsKey(pending.slot());
            // A burst's later numbers are not highlighted yet (only the next few are), but they wait for their answer too.
            if (!changed && (highlighted || (currentType == TerminalType.NUMBERS && now - pending.sentAtMs() < 1500))) continue;
            if (changed && highlighted && pending.left() > 1) {
                // One of several clicks on a Rubix pane answered: wait for the rest from the color it shows now.
                entry.setValue(new PendingClick(pending.slot(), pending.firstSentAtMs(), pending.sentAtMs(), current.copy(),
                        pending.attempt(), pending.left() - 1));
                continue;
            }
            it.remove();
            if (!changed) continue;
            long latency = now - pending.sentAtMs();
            confirmLatencyEmaMs = confirmLatencyEmaMs < 0 ? latency : confirmLatencyEmaMs * 0.7 + latency * 0.3;
        }
    }

    /** Sends the local-only "X took Y.Ys to complete" message if a terminal was tracked. Called right before
     *  {@link #currentType}/{@link #terminalOpenedAtMs} are overwritten, so it reports the terminal just finished;
     *  a close to no screen is posted on the first tick after it ({@link #ensureCloseWatcherRegistered}). */
    /** True while the solver is timing a terminal (it reports that one's close itself). */
    public static boolean timing() { return currentType != null && terminalOpenedAtMs > 0; }

    private static void reportTerminalCompletion() {
        if (currentType == null || terminalOpenedAtMs <= 0) return;
        double seconds = (System.currentTimeMillis() - terminalOpenedAtMs) / 1000.0;
        // Reset even with the toggle below off, so a stale opened-at time never gives a bogus duration later.
        terminalOpenedAtMs = 0L;
        // Posted by Terminal Timers once the "completed a terminal!" line confirms a real solve.
        if (com.killer560.hub.modules.Modules.installed("splittimers")) {
            com.killer560.hub.splittimers.TerminalTimersFeature.onTerminalClosed(currentType.displayName(), seconds);
        }
    }

    /** {@link #refreshState} only runs in a screen's render pass, so a close to NO screen was unseen and a same-type
     *  terminal opened next inherited the old one's state. Registered lazily from the first refreshState, this tick
     *  hook ends tracking after {@link #CLOSE_CONFIRM_TICKS} screenless ticks; the debounce keeps a close+reopen across
     *  a tick boundary a quick reopen, never a bogus "took 0.1s". */
    private static void ensureCloseWatcherRegistered() {
        if (closeWatcherRegistered) return;
        closeWatcherRegistered = true;
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("TerminalSolverFeature", client -> {
            if (currentType == null || McCompat.screen(client) != null) {
                noScreenTicks = 0;
                return;
            }
            if (++noScreenTicks >= CLOSE_CONFIRM_TICKS) {
                noScreenTicks = 0;
                refreshState();
            }
        }));
    }

    /** Resets all per-terminal state for a new terminal: a different type, or a new instance of the same type. */
    private static void beginTerminal(TerminalType type, String title, ContainerScreen screen, long now) {
        terminalOpenedAtMs = now;
        TerminalExtras.begin();
        QueueTermsFeature.reset();
        lastGoodBounds = null;
        // Old highlights belong to a different board; none may show while the new data arrives.
        currentHighlights = Map.of();
        rubixTargetColorIndex = -1;
        emptySinceMs = 0;
        hasStabilizedOnce = false;
        previousItemsSnapshot = List.of();
        clickContentStabilized = false;
        clickStabilitySnapshot = List.of();
        wasHoldingCarriedItem = false;
        numbersCountNoted = false;
        resetAutoClickState();
        FakeCursor.beginTerminal();
        diagContainerId = screen.getMenu().containerId;
        diagScreenIdentity = System.identityHashCode(screen);
        if (type == TerminalType.MELODY) {
            maybeSendMelodyCoords();
        }
    }

    // ---- "Send Mel Coords On Open": hooked into beginTerminal so it fires once per open, not on the duplicate
    // "Screen opened" packet (refreshState routes that elsewhere). ----

    /** Where the last Melody callout was sent from; a re-open of the same terminal must not spam the party. */
    private static net.minecraft.world.phys.Vec3 lastMelodySendPos = null;
    private static Object lastMelodySendLevel = null;
    /** Melody terminals in one run are tens of blocks apart, so within this many blocks means the same terminal. */
    private static final double MELODY_RESEND_RADIUS = 6.0;

    private static void maybeSendMelodyCoords() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isMelodySendCoordsOnOpen()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || !com.killer560.hub.util.SkyblockGate.allows()) return;
        // Melody only exists in the F7/M7 boss fight; same gate Posmsg uses.
        if (!com.killer560.hub.fastleap.Floor7Tracker.inF7Boss()) return;
        net.minecraft.world.phys.Vec3 pos = client.player.position();
        if (lastMelodySendLevel == client.level && lastMelodySendPos != null
                && lastMelodySendPos.distanceTo(pos) <= MELODY_RESEND_RADIUS) {
            return;
        }
        String text = "Mel at " + client.player.getBlockX() + ", " + client.player.getBlockY() + ", "
                + client.player.getBlockZ();
        // Straight to party chat via sendCommand (like PosmsgFeature#dispatch), so Translate / Auto Correct can't rewrite it.
        com.killer560.hub.util.OutgoingChat.command("pc " + text);
        lastMelodySendPos = pos;
        lastMelodySendLevel = client.level;
    }

    /** Stops tracking entirely (no covered terminal showing). */
    private static void endTracking() {
        if (currentType != null) TerminalExtras.closed();
        endAutoClicks();
        reportTerminalCompletion();
        currentType = null;
        currentHighlights = Map.of();
        wasHoldingCarriedItem = false;
        lastGoodBounds = null;
        clickContentStabilized = false;
        resetAutoClickState();
    }

    /** Refreshes tracking state every frame, from the head of the screen's render pass
     *  ({@code TerminalSolverStateRefreshMixin}), so no frame shows stale state (a vanilla flash on open). Also called
     *  from a tick hook when no screen is open ({@link #ensureCloseWatcherRegistered}). */
    public static void refreshState() {
        ensureCloseWatcherRegistered();
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isMachineryOn() || !(McCompat.screen(Minecraft.getInstance()) instanceof ContainerScreen screen)) {
            endTracking();
            return;
        }
        // Cached per title object and enabled-type set: this runs at the head of every container's draw, and
        // the String, normalized copy and regex Matchers are pure functions of those inputs.
        net.minecraft.network.chat.Component titleComponent = screen.getTitle();
        int mask = enabledMask(cfg);
        if (titleComponent != matchedTitleFor || mask != matchedMask || matchedRaw == null) {
            matchedRaw = titleComponent.getString();
            // Normalized (color codes and resource-pack glyphs out); Starts With / Select read their letter / color from it.
            matchedNorm = TerminalType.normalizeTitle(matchedRaw);
            matchedType = matchType(matchedNorm, cfg);
            matchedTitleFor = titleComponent;
            matchedMask = mask;
        }
        String rawTitle = matchedRaw;
        String title = matchedNorm;
        TerminalType type = matchedType;
        if (type == null) {
            noteUnmatchedTerminalTitle(rawTitle, title);
            endTracking();
            return;
        }
        long now = System.currentTimeMillis();
        int containerIdNow = screen.getMenu().containerId;
        int screenIdentityNow = System.identityHashCode(screen);
        if (type != currentType) {
            reportTerminalCompletion();
            beginTerminal(type, title, screen, now);
        } else if (containerIdNow != diagContainerId || screenIdentityNow != diagScreenIdentity) {
            // The close watcher ends tracking on a real close, so a container change while tracking is the SAME terminal
            // reopened. Clicks to the old id are dropped server-side: click state resets and re-stabilizes, but
            // timing/panel state stays (no bogus "took 0.0s", no Custom GUI flash).
            resetAutoClickState();
            clickContentStabilized = false;
            clickStabilitySnapshot = List.of();
            diagContainerId = containerIdNow;
            diagScreenIdentity = screenIdentityNow;
        }
        currentType = type;
        resyncPredictedSlots(screen, now);
        List<ItemStack> items = terminalItems(screen.getMenu());
        currentTerminalSlotCount = items.size();
        boolean realContent = hasRealContent(items) && boardLoaded(containerIdNow, items.size(), now);
        if (!hasStabilizedOnce) {
            if (realContent && ItemStack.listMatches(items, previousItemsSnapshot)) {
                hasStabilizedOnce = true;
            }
            previousItemsSnapshot = realContent ? List.copyOf(items) : List.of();
        }
        if (!clickContentStabilized) {
            if (realContent && ItemStack.listMatches(items, clickStabilitySnapshot)) {
                clickContentStabilized = true;
                stabilizedAtMs = now;
            }
            clickStabilitySnapshot = realContent ? List.copyOf(items) : List.of();
        }
        // Melody has no solving logic, so currentHighlights stays empty; its panel (renderMelodyCustomGui) redraws every grid item as-is.
        if (type == TerminalType.MELODY) {
            currentHighlights = Map.of();
            // Old (4 rows) or new (3 rows) layout, read off this frame's terracotta buttons; all Melody code indexes rows through it.
            melodyButtons = TerminalLayouts.melodyButtonSlots(items);
            if (melodyButtons.length > 0 && TerminalLayouts.isTerracotta(items.get(melodyButtons[0]))) {
                TerminalLayouts.noteMelodyRows(melodyButtons.length);
            }
        } else if (realContent) {
            // Items can be incomplete for a frame or two after open: trust a fresh solve() only once real,
            // non-filler content is present, else keep what was showing (no wrong-slot flash).
            currentHighlights = solve(type, title, items);
            if (!currentHighlights.isEmpty()) {
                lastHighlightScreen = screen;
                emptySinceMs = 0;
            } else if (hasStabilizedOnce) {
                // Nothing to click: logged at once if the screen never had anything, else after 2.5 s empty
                // (a finished board closes sooner; a wrongly-done board does not, and its dump is the evidence).
                if (emptySinceMs == 0) emptySinceMs = now;
                if (lastHighlightScreen != screen || now - emptySinceMs >= 2500L) noteEmptySolve(type, rawTitle, items);
            }
            if (type == TerminalType.NUMBERS && hasStabilizedOnce && !numbersCountNoted) {
                // 14 numbers (old) or 10 (new): records which layout is live; the solver is count-agnostic.
                numbersCountNoted = true;
                TerminalLayouts.noteNumbersCount(countNumberPanes(items));
            }
        }
        checkPendingClicks(items, now);
        maybeClearAccidentalCarriedItem(screen);
        boolean autoThisType = cfg.isAutoTerminalsEnabled() && isAutoTypeEnabled(type, cfg);
        FakeCursor.setShowing(streamSafeHand(cfg, type) && autoThisType);
        if (hasStabilizedOnce && clickContentStabilized) {
            tickAutoClick(screen, type, items);
            // Hover Terminals: same two gates as Auto Terminals (content stabilized, then the settle window), so
            // it never fires into a container about to be replaced; stands down while Auto Terminals runs for this type.
            if (now - stabilizedAtMs >= INITIAL_CLICK_SETTLE_MS && !foreignClickFailed) {
                HoverTerminalFeature.tick(screen, type, items, currentHighlights, autoThisType);
                // Hold To Click: same gates and stand-down as hover.
                HoldToClickFeature.tick(screen, type, items, currentHighlights, autoThisType);
                QueueTermsFeature.tick(screen, type, items, currentHighlights, autoThisType);
            }
        }
    }

    // ---- All-slots-loaded gate: a board counts as loaded only when the server has described every window slot;
    // a half-filled board read as an empty solve and clicked nothing. ----
    private static final long BOARD_LOAD_TIMEOUT_MS = 3000L;
    private static int loadedContainerId = -1;
    private static final java.util.BitSet loadedSlots = new java.util.BitSet();

    /** When the last open-screen packet arrived: on the netty thread, or on the render thread if it ran there alone. */
    private static volatile long boardArrivedAtMs;

    public static void onBoardArrived() {
        long now = System.currentTimeMillis();
        if (!Minecraft.getInstance().isSameThread() || now - boardArrivedAtMs > 1000) boardArrivedAtMs = now;
    }

    /** A new window opened: nothing in it is described yet. Only this window is tracked; a packet for window 0 (the
     *  player's inventory, updated while a terminal is open) must not reset it. */
    public static void onBoardOpen(int containerId) {
        loadedContainerId = containerId;
        loadedSlots.clear();
    }

    /** A whole-window contents packet: every slot is described, unless it carries nothing at all. */
    public static void onBoardContents(int containerId, List<ItemStack> contents) {
        if (containerId != loadedContainerId) return;
        for (ItemStack stack : contents) {
            if (!stack.isEmpty()) {
                loadedSlots.set(0, contents.size());
                return;
            }
        }
    }

    /** One slot packet: that slot is described. */
    public static void onBoardSlot(int containerId, int slot) {
        if (containerId == loadedContainerId && slot >= 0) loadedSlots.set(slot);
    }

    /** @return whether all {@code count} window slots of container {@code containerId} are described. A container no packet was
     *  seen for (a sim filling the menu directly) passes, and so does one still incomplete after 3 s, so a window that never
     *  fills is solved as before. */
    static boolean boardLoaded(int containerId, int count, long now) {
        return containerId != loadedContainerId || loadedSlots.nextClearBit(0) >= count
                || now - terminalOpenedAtMs >= BOARD_LOAD_TIMEOUT_MS;
    }

    /** @return whether {@code items} has at least one non-empty, non-filler slot (as {@link #computeGridBounds}). */
    private static boolean hasRealContent(List<ItemStack> items) {
        for (ItemStack stack : items) {
            if (!stack.isEmpty() && stack.getItem() != McItems.BLACK_STAINED_GLASS_PANE) return true;
        }
        return false;
    }


    /** Hypixel can echo a clicked pane into the cursor as click feedback however the click was sent (Rubix needs a real
     *  PICKUP, see {@link #handleCustomGuiClick}), so this reacts: a carried item while Custom GUI shows is cleared
     *  with a PICKUP at slot -999. Called every frame from {@link #refreshState()}. */
    private static void maybeClearAccidentalCarriedItem(ContainerScreen screen) {
        if (!isCustomGuiActive()) {
            wasHoldingCarriedItem = false;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        ItemStack carried = screen.getMenu().getCarried();
        boolean holdingNow = carried != null && !carried.isEmpty() && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(carried);
        if (holdingNow && !wasHoldingCarriedItem && client.player != null && client.gameMode != null) {
            // Returning without updating wasHoldingCarriedItem is deliberate: the clear is retried until the gate lets it through.
            if (!ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
            client.gameMode.handleContainerInput(screen.getMenu().containerId, -999, 0, ContainerInput.PICKUP, client.player);
        }
        wasHoldingCarriedItem = holdingNow;
    }

    private static void resetAutoClickState() {
        nextAutoClickAllowedAtMs = 0;
        pendingClicks.clear();
        refusedAtMs.clear();
        predictedSlots.clear();
        foreignClickFailed = false;
        melodyButtonRow = null;
        melodyCurrentColumn = null;
        melodyCorrectColumn = null;
        lastMelodyClickedRow = -1;
        melodyRowsClicked = 0;
        melodyLiveClickRow = -1;
        if (melodyEarlyRows != 0) {
            LOGGER.info("[Melody] burst result: the board closed {} ms after the last early click (rows bitmask {}): taken if"
                    + " the terminal completed", System.currentTimeMillis() - lastMelodyClickAtMs, melodyEarlyRows);
            melodyEarlyRows = 0;
        }
        java.util.Arrays.fill(melodyClickedColumn, -1);
        melodyPaneSlot = -1;
        melodyLastScanMs = 0;
        melodyLastStepAtMs = 0;
        melodyLastStepChestRow = -1;
        // melodyStepSamples stay: the step time is the server's, so a new board starts with the last one's.
        lastMelodyClickAtMs = 0;
        scheduledMelodyClicks.clear();
        hoverMelodyCorrectColumn = null;
        // Hover shares every reset point here; a dwell must not survive its terminal.
        HoverTerminalFeature.reset();
        HoldToClickFeature.reset();
        HumanClickOrder.resetClicks();
        lastAutoSlot = -1;
        stickySlot = -1;
    }

    /** Auto Terminals (cheat only, see {@link TerminalSolverConfig#isAutoTerminalsEnabled}): sends a click for the slot
     *  {@link #currentHighlights} says is next (a {@code ContainerInput.CLONE} no-op click; a real left/right PICKUP
     *  for Rubix). Melody is separate ({@link #tickMelodyAutoClick}).
     *  <p>The rolled Min/Max delay is the minimum gap between sends; each sent click stays in {@link #pendingClicks}
     *  until the server's answer is seen on its slot. Order-free types pick another non-pending slot meanwhile
     *  (cadence is the delay, not ping). Numbers needs strict order, so its confirm releases the next click
     *  (cadence max(delay, ping)); no optimistic next-number click, since a dropped one would put later clicks out of
     *  order. A click unconfirmed after {@link #retryTimeoutMs} is re-sent. */
    private static void tickAutoClick(ContainerScreen screen, TerminalType type, List<ItemStack> items) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isAutoTerminalsEnabled()) return;
        // First Click Delay replaces the fixed 500 ms settle (still timed from stabilizedAtMs, re-armed by a container or screen change).
        if (!(type == TerminalType.MELODY && cfg.isNoFirstClickDelayMelody())
                && System.currentTimeMillis() - stabilizedAtMs < cfg.getFirstClickDelayMs()) {
            // See stabilizedAtMs: lets the double-open finish before the first click. Stream Safe's hand sets off meanwhile.
            if (streamSafeHand(cfg, type) && isAutoTypeEnabled(type, cfg)) {
                preAimStreamSafe(screen, type);
            }
            return;
        }
        stallNet(type, cfg);
        if (type == TerminalType.MELODY) {
            if (cfg.isAutoMelodyEnabled()) {
                tickMelodyAutoClick(screen, items);
            }
            return;
        }
        if (!isAutoTypeEnabled(type, cfg)) return;
        if (foreignClickFailed) {
            // See invokeSlotClicked: the click path throws for this terminal, so further attempts would too.
            return;
        }
        if (currentHighlights.isEmpty()) return;
        if (cfg.isBurstMode()) {
            tickBurstMode(screen, type, items, cfg);
            return;
        }
        if (cfg.isAutoStreamSafe()) {
            // Stream Safe: the human cursor is the clock; the Min/Max delays do not apply.
            tickHumanAutoClick(screen, type, items, cfg);
            return;
        }
        long now = System.currentTimeMillis();
        long retryTimeout = retryTimeoutMs(cfg);
        if (cfg.isBurstFinish()) {
            int left = clicksLeft(type, items);
            // Clicks in flight count as done: a single click sent while others await would drop the board below the burst size.
            int inFlight = 0;
            for (PendingClick p : pendingClicks.values()) {
                if (now - p.sentAtMs() < retryTimeout && currentHighlights.containsKey(p.slot())) inFlight++;
            }
            if (left > 0 && left - inFlight <= cfg.getBurstSize()) {
                // At the burst size every click left goes in ONE tick once the server has answered the earlier clicks;
                // a dropped click is overdue after the retry timeout and goes out in the next burst.
                for (PendingClick p : pendingClicks.values()) {
                    if (now - p.sentAtMs() < retryTimeout) return;
                }
                if (left <= cfg.getBurstSize()) {
                    // Only once Hypixel's limit takes the whole burst (up to 5): fired into a full window, its clicks were dropped.
                    if (clickBudget(now) < Math.min(left, CLICK_LIMIT)) return;
                    if (clickedThisWireTick() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
                    sendBurst(screen, type, items, now, Integer.MAX_VALUE, retryTimeout);
                    nextAutoClickAllowedAtMs = now + cfg.rollAutoClickDelayMs();
                    return;
                }
            }
        }
        if (now < nextAutoClickAllowedAtMs) return;
        AutoClickTarget target = null;
        PendingClick retryOf = null;
        if (stickySlot >= 0) {
            // A slot that still needs clicks (a Rubix pane needing 2) is finished first: wait for its last answer, then click again.
            SlotHighlight sticky = currentHighlights.get(stickySlot);
            PendingClick waiting = pendingClicks.get(stickySlot);
            boolean unanswered = waiting != null && now - waiting.sentAtMs() < retryTimeout;
            if (unanswered) {
                // Its last click is not answered yet (a Rubix click can even leave the slot reading empty until then).
                return;
            }
            if (sticky == null) {
                stickySlot = -1;
            } else {
                target = pickAutoClickTarget(type, Map.of(stickySlot, sticky), Set.of());
                retryOf = waiting;
            }
        }
        if (target == null) {
            target = pickAutoClickTarget(type, currentHighlights, skipRefused(now), cfg.getAutoClickOrder(), lastAutoSlot);
            if (target == null && !refusedAtMs.isEmpty()) {
                target = pickAutoClickTarget(type, currentHighlights, pendingClicks.keySet(), cfg.getAutoClickOrder(), lastAutoSlot);
            }
        }
        if (target == null) {
            // Every clickable highlight awaits its confirm; only an overdue one (the oldest) is re-sent.
            for (PendingClick pending : pendingClicks.values()) {
                SlotHighlight highlight = currentHighlights.get(pending.slot());
                if (highlight == null || now - pending.sentAtMs() < retryTimeout) continue;
                AutoClickTarget candidate = pickAutoClickTarget(type, Map.of(pending.slot(), highlight), Set.of());
                if (candidate != null && (retryOf == null || pending.sentAtMs() < retryOf.sentAtMs())) {
                    retryOf = pending;
                    target = candidate;
                }
            }
        }
        if (target == null || clickBudget(now) <= 0) return;
        // One-interaction-per-tick gate: this runs per render frame, so a 200+ FPS client could otherwise send several
        // clicks in one tick. Checked before any state moves (delay, pendingClicks), so a denied frame costs nothing.
        if (clickedThisWireTick() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
        ItemStack snapshot = target.slot() >= 0 && target.slot() < items.size() ? items.get(target.slot()).copy() : ItemStack.EMPTY;
        int rolledDelay = cfg.rollAutoClickDelayMs();
        nextAutoClickAllowedAtMs = now + rolledDelay;
        if (retryOf != null) {
            pendingClicks.put(target.slot(), new PendingClick(target.slot(), retryOf.firstSentAtMs(), now, retryOf.snapshot(), retryOf.attempt() + 1));
        } else {
            pendingClicks.put(target.slot(), new PendingClick(target.slot(), now, now, snapshot, 1));
        }
        if (!sendTerminalClick(screen, target.slot(), target.button(), target.clickType())) {
            // The click never left: drop its pending entry so the retry loop does not wait on it.
            pendingClicks.remove(target.slot());
            noteRefused(type, items, target.slot(), now);
            if (stickySlot == target.slot()) {
                stickySlot = -1;
            }
            return;
        }
        refusedAtMs.remove(target.slot());
        stickySlot = needsMoreClicks(type, currentHighlights.get(target.slot())) ? target.slot() : -1;
        noteAutoClick(target.slot(), now);
    }

    /** The slots the paced clicker skips: those awaiting an answer, plus those another mod refused in the last
     *  {@link #REFUSED_MS}. */
    private static Set<Integer> skipRefused(long now) {
        if (refusedAtMs.isEmpty()) {
            return pendingClicks.keySet();
        }
        refusedAtMs.values().removeIf(at -> now - at >= REFUSED_MS);
        Set<Integer> skip = new HashSet<>(pendingClicks.keySet());
        skip.addAll(refusedAtMs.keySet());
        return skip;
    }

    /** {@code item}'s place in {@link #RUBIX_COLOR_ORDER}, or -1 (no pane; the list refuses a null lookup). */
    private static int rubixColorIndex(ItemStack item) {
        DyeColor color = paneDyeColor(item);
        return color == null ? -1 : RUBIX_COLOR_ORDER.indexOf(color);
    }

    /** Another mod refused a click on {@code slot}. Such a solver never moves a Rubix pane at the board's most common
     *  color, so a color outnumbering our committed target becomes the target (with nine panes no other can finish). */
    private static void noteRefused(TerminalType type, List<ItemStack> items, int slot, long now) {
        refusedAtMs.put(slot, now);
        // Only a refusal no timing gate explains: past the opening window and over 150 ms after the last click sent.
        long lastSent = recentClickAtMs[(recentClickIndex + CLICK_LIMIT - 1) % CLICK_LIMIT];
        if (type != TerminalType.RUBIX || rubixTargetColorIndex < 0 || slot >= items.size()
                || now - terminalOpenedAtMs < 600 || now - lastSent < 150) {
            return;
        }
        int refused = rubixColorIndex(items.get(slot));
        if (refused < 0 || refused == rubixTargetColorIndex) {
            return;
        }
        int[] count = new int[RUBIX_COLOR_ORDER.size()];
        for (ItemStack item : items) {
            int c = rubixColorIndex(item);
            if (c >= 0) count[c]++;
        }
        if (count[refused] > count[rubixTargetColorIndex]) {
            rubixTargetColorIndex = refused;
            refusedAtMs.clear();
        }
    }

    /** Stall net: no click out for 2.5 s while clicks remain drops the pacing and pending state, so the next frame
     *  re-solves and clicks again. Not for Melody: it waits on the moving pane (up to ~4 s) and finds a missed click
     *  from the pane itself ({@link #tickMelodyAutoClick}). */
    private static final long STALL_MS = 2500L;
    static long lastClickProgressMs;
    static int stallResets;

    private static void stallNet(TerminalType type, TerminalSolverConfig cfg) {
        long now = System.currentTimeMillis();
        if (now - Math.max(lastClickProgressMs, stabilizedAtMs) < STALL_MS) return;
        if (type == TerminalType.MELODY || !isAutoTypeEnabled(type, cfg) || currentHighlights.isEmpty()) return;
        lastClickProgressMs = now;
        stallResets++;
        nextAutoClickAllowedAtMs = 0;
        pendingClicks.clear();
        predictedSlots.clear();
        stickySlot = -1;
        lastMelodyClickAtMs = 0;
        scheduledMelodyClicks.clear();
        LOGGER.info("{} no click for 2.5 s with clicks left: pacing dropped, re-solving ({})", DIAG_TAG, type);
    }

    /** Bursts sent and the clicks in the last one, since the game started (the testkit reads them). */
    static int burstsSent;
    static int lastBurstClicks;
    /** {@link com.killer560.hub.util.ClickGap#tickEndsSent} at the last auto click. The server reads a tick as
     *  the packets between two tick-end packets, but frames after a tick's end packet still count as that ActionGate
     *  tick, so a click there and one in the next tick would share one server tick. */
    private static int clickWireTick = Integer.MIN_VALUE;

    private static boolean clickedThisWireTick() {
        return com.killer560.hub.util.ClickGap.tickEndsSent() == clickWireTick;
    }

    /** @return the clicks still needed on this board: every red pane for Numbers (its highlights show only the next few),
     *  each Rubix pane's click count, one per highlight otherwise. */
    private static int clicksLeft(TerminalType type, List<ItemStack> items) {
        int n = 0;
        if (type == TerminalType.NUMBERS) {
            for (ItemStack stack : items) {
                if (stack.getItem() == McItems.RED_STAINED_GLASS_PANE) n++;
            }
            return n;
        }
        if (type != TerminalType.RUBIX) return currentHighlights.size();
        for (SlotHighlight h : currentHighlights.values()) n += Math.max(1, Math.abs(rubixClicks(h)));
        return n;
    }

    /** A Rubix highlight's signed click count (negative: right clicks), 0 if it has none. */
    private static int rubixClicks(SlotHighlight h) {
        try {
            return h == null || h.label() == null ? 0 : Integer.parseInt(h.label().trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Stream Safe's drawn hand runs this type: always in Normal mode, only Melody in Burst mode. */
    private static boolean streamSafeHand(TerminalSolverConfig cfg, TerminalType type) {
        return cfg.isAutoStreamSafe() && (type == TerminalType.MELODY || !cfg.isBurstMode());
    }

    /** Mode: Burst: no single paced click. Once the board is loaded and solved, up to Max Clicks Per Burst go out in one
     *  wire tick, Delay Between Bursts after the last (0 = the next tick). Order-free types leave slots still awaiting
     *  an answer to the next burst; Numbers waits for every answer. An answer overdue past the retry timeout goes again. */
    private static void tickBurstMode(ContainerScreen screen, TerminalType type, List<ItemStack> items, TerminalSolverConfig cfg) {
        long now = System.currentTimeMillis();
        if (now < nextAutoClickAllowedAtMs) return;
        int budget = clickBudget(now);
        if (budget == 0) return;
        long retryTimeout = retryTimeoutMs(cfg);
        if (type == TerminalType.NUMBERS) {
            for (PendingClick p : pendingClicks.values()) {
                if (now - p.sentAtMs() < retryTimeout) return;
            }
        } else {
            boolean any = false;
            for (int slot : currentHighlights.keySet()) {
                PendingClick p = pendingClicks.get(slot);
                if (p == null || now - p.sentAtMs() >= retryTimeout) {
                    any = true;
                    break;
                }
            }
            if (!any) return;
        }
        // never past Hypixel's limit: a burst takes only the room left in the window
        if (clickedThisWireTick() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
        sendBurst(screen, type, items, now, Math.min(cfg.getBurstClicks(), budget), retryTimeout);
        // At least 75 ms (1.5 server ticks) even at delay 0: catch-up ticks under 50 ms apart put two bursts in one server tick.
        nextAutoClickAllowedAtMs = now + Math.max(cfg.getBurstDelayMs(), MIN_BURST_GAP_MS);
    }

    private static final long MIN_BURST_GAP_MS = 75;

    /** One burst, in one tick, through the one click path: up to {@code limit} clicks. Numbers in their order, a Rubix pane as
     *  many times as it needs (right clicks for a negative count), every other type one click per highlight. A slot whose
     *  click still awaits its answer is skipped; an overdue one goes again. Each slot is pending as usual, so a lost click is
     *  re-sent after the retry timeout. */
    private static void sendBurst(ContainerScreen screen, TerminalType type, List<ItemStack> items, long now, int limit, long retryTimeout) {
        int sent = 0;
        List<Integer> slots = type == TerminalType.NUMBERS ? numberOrder(items) : new ArrayList<>(currentHighlights.keySet());
        for (int slot : slots) {
            if (sent >= limit) break;
            PendingClick before = pendingClicks.get(slot);
            if (before != null && now - before.sentAtMs() < retryTimeout) continue;
            int times = 1;
            int button = 0;
            ContainerInput input = ContainerInput.CLONE;
            if (type == TerminalType.RUBIX) {
                int n = rubixClicks(currentHighlights.get(slot));
                times = Math.min(Math.max(1, Math.abs(n)), limit - sent);
                button = n < 0 ? 1 : 0;
                input = ContainerInput.PICKUP;
            }
            ItemStack snapshot = slot < items.size() ? items.get(slot).copy() : ItemStack.EMPTY;
            pendingClicks.put(slot, before != null
                    ? new PendingClick(slot, before.firstSentAtMs(), now, before.snapshot(), before.attempt() + 1, times)
                    : new PendingClick(slot, now, now, snapshot, 1, times));
            for (int i = 0; i < times; i++) {
                if (!sendTerminalClick(screen, slot, button, input)) {
                    pendingClicks.remove(slot);
                    noteRefused(type, items, slot, now);
                    break;
                }
                sent++;
            }
            noteAutoClick(slot, now);
        }
        stickySlot = -1;
        burstsSent++;
        lastBurstClicks = sent;
        LOGGER.info("{} burst: {} clicks in one tick ({})", DIAG_TAG, sent, type);
    }

    /** Stream Safe during the opening settle: the hand heads for the first slot it will click (Melody: the current row's
     *  button, or the first row's) without clicking anything. */
    private static void preAimStreamSafe(ContainerScreen screen, TerminalType type) {
        if (type == TerminalType.MELODY) {
            if (melodyButtons.length > 0) {
                int row = melodyButtonRow != null && melodyButtonRow >= 0 && melodyButtonRow < melodyButtons.length ? melodyButtonRow : 0;
                FakeCursor.aimQuick(screen, melodyButtons[row]);
            }
            return;
        }
        if (currentHighlights.isEmpty()) return;
        int slot = HumanClickOrder.next(type, currentHighlights, s -> false);
        if (slot >= 0) {
            FakeCursor.aim(screen, slot);
        }
    }

    /** Auto Terminals' slot that still needs clicks after its last one (Min/Max mode), or -1. */
    private static int stickySlot = -1;

    /** @return whether {@code highlight}'s slot needs another click after the one about to be sent: a Rubix pane whose
     *  remaining count is 2 or more. Every other type takes one click per slot. */
    static boolean needsMoreClicks(TerminalType type, SlotHighlight highlight) {
        return type == TerminalType.RUBIX && Math.abs(rubixClicks(highlight)) > 1;
    }

    /** Stream Safe Auto Terminals: {@link HumanClickOrder} picks a valid unanswered highlight like a person would, the
     *  {@link FakeCursor} travels there, and the click goes out when it arrives and presses. The rest (correctness
     *  check, one click a tick through ActionGate, pending set) is Auto Terminals' own. */
    private static void tickHumanAutoClick(ContainerScreen screen, TerminalType type, List<ItemStack> items, TerminalSolverConfig cfg) {
        long now = System.currentTimeMillis();
        long retryTimeout = retryTimeoutMs(cfg);
        int slot = HumanClickOrder.next(type, currentHighlights, s -> {
            PendingClick p = pendingClicks.get(s);
            return p != null && now - p.sentAtMs() < retryTimeout;
        });
        if (slot < 0) return;
        FakeCursor.aim(screen, slot);
        SlotHighlight highlight = currentHighlights.get(slot);
        if (highlight == null) return;
        AutoClickTarget target = pickAutoClickTarget(type, Map.of(slot, highlight), Set.of());
        if (target == null) {
            // Numbers: the cursor is reading ahead to the next number while the current one's click is answered.
            return;
        }
        PendingClick waiting = pendingClicks.get(slot);
        if (waiting != null && now - waiting.sentAtMs() < retryTimeout) return;
        if (!FakeCursor.ready(slot) || clickLimited()) return;
        if (clickedThisWireTick() || !ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) return;
        ItemStack snapshot = slot < items.size() ? items.get(slot).copy() : ItemStack.EMPTY;
        pendingClicks.put(slot, waiting != null
                ? new PendingClick(slot, waiting.firstSentAtMs(), now, waiting.snapshot(), waiting.attempt() + 1)
                : new PendingClick(slot, now, now, snapshot, 1));
        boolean more = needsMoreClicks(type, highlight);
        // A pane needing another click keeps the hand on it; any other click lets it glide on toward the next slot.
        FakeCursor.expectRepeat(more);
        if (!sendTerminalClick(screen, slot, target.button(), target.clickType())) {
            FakeCursor.expectRepeat(false);
            pendingClicks.remove(slot);
            return;
        }
        noteAutoClick(slot, now);
        HumanClickOrder.clicked(slot, more);
    }

    public static boolean isAutoTypeEnabled(TerminalType type, TerminalSolverConfig cfg) {
        return switch (type) {
            case PANES -> cfg.isAutoPanesEnabled();
            case RUBIX -> cfg.isAutoRubixEnabled();
            case NUMBERS -> cfg.isAutoNumbersEnabled();
            case STARTS_WITH -> cfg.isAutoStartsWithEnabled();
            case SELECT -> cfg.isAutoSelectEnabled();
            case MELODY -> cfg.isAutoMelodyEnabled();
        };
    }

    /** Public: {@link com.killer560.hub.termism.TermismPracticeScreen} reuses this to auto-click its own {@link #solve} result. */
    public record AutoClickTarget(int slot, int button, ContainerInput clickType) {
    }

    /** @return which highlighted slot to click next, and how. Numbers must be the current primary entry, never the
     *  muted "following" tier; other types have no order. Rubix uses the signed click direction its label encodes
     *  (see {@link #solveRubix}). Public and parameterized so Termism can pass its own highlights (its local clicks
     *  apply instantly, so it uses this no-exclusion form). */
    public static AutoClickTarget pickAutoClickTarget(TerminalType type, Map<Integer, SlotHighlight> highlights) {
        return pickAutoClickTarget(type, highlights, Set.of());
    }

    /** {@code awaitingConfirm} slots (see {@link #pendingClicks}) are skipped for every order-free type. Numbers keeps
     *  strict order: if its in-order slot awaits confirm, returns null (wait) rather than jumping ahead.
     *  @return null if nothing is clickable right now (no valid highlight, or all excluded). */
    public static AutoClickTarget pickAutoClickTarget(TerminalType type, Map<Integer, SlotHighlight> highlights,
                                                      Set<Integer> awaitingConfirm) {
        return pickAutoClickTarget(type, highlights, awaitingConfirm, TerminalSolverConfig.ClickOrder.FIRST, -1);
    }

    /** As above, choosing among the order-free types' clickable slots by {@code order}, measured from {@code fromSlot}
     *  (Closest / Furthest; -1 is the top-left corner). Numbers ignores both: it has one fixed order. */
    public static AutoClickTarget pickAutoClickTarget(TerminalType type, Map<Integer, SlotHighlight> highlights,
                                                      Set<Integer> awaitingConfirm, TerminalSolverConfig.ClickOrder order, int fromSlot) {
        if (type == TerminalType.NUMBERS) {
            for (Map.Entry<Integer, SlotHighlight> entry : highlights.entrySet()) {
                if (entry.getValue().primary()) {
                    return awaitingConfirm.contains(entry.getKey()) ? null : new AutoClickTarget(entry.getKey(), 0, ContainerInput.CLONE);
                }
            }
            return null;
        }
        int slot = chooseSlot(highlights, awaitingConfirm, order, Math.max(fromSlot, 0));
        if (slot < 0) return null;
        if (type == TerminalType.RUBIX) {
            String label = highlights.get(slot).label();
            return new AutoClickTarget(slot, label != null && label.startsWith("-") ? 1 : 0, ContainerInput.PICKUP);
        }
        return new AutoClickTarget(slot, 0, ContainerInput.CLONE);
    }

    /** The slot {@code order} picks among the highlighted slots not awaiting a server answer, or -1. Grid distance (9 columns). */
    private static int chooseSlot(Map<Integer, SlotHighlight> highlights, Set<Integer> awaitingConfirm,
                                  TerminalSolverConfig.ClickOrder order, int from) {
        int pick = -1;
        int eligible = 0;
        double bestDistance = 0;
        for (int slot : highlights.keySet()) {
            if (awaitingConfirm.contains(slot)) continue;
            eligible++;
            switch (order) {
                case FIRST -> {
                    return slot;
                }
                case RANDOM -> {
                    if (java.util.concurrent.ThreadLocalRandom.current().nextInt(eligible) == 0) pick = slot;
                }
                default -> {
                    double d = Math.hypot(slot % 9 - from % 9, slot / 9 - from / 9);
                    if (pick < 0 || (order == TerminalSolverConfig.ClickOrder.CLOSEST ? d < bestDistance : d > bestDistance)) {
                        pick = slot;
                        bestDistance = d;
                    }
                }
            }
        }
        return pick;
    }

    /** Sends one click for {@code slot} like {@link #handleCustomGuiClick}, through {@link SlotClickInvoker} so it takes
     *  a genuine click's path (sounds, carried-item bookkeeping) whether or not Custom GUI mode is on. */
    static boolean sendTerminalClick(ContainerScreen screen, int slotIndex, int button, ContainerInput clickType) {
        List<Slot> slots = screen.getMenu().slots;
        if (slotIndex < 0 || slotIndex >= slots.size()) {
            LOGGER.warn("{} click NOT sent: slot {} out of range (menu has {} slots, containerId={})",
                    DIAG_TAG, slotIndex, slots.size(), screen.getMenu().containerId);
            return false;
        }
        Slot slot = slots.get(slotIndex);
        if (clickType == ContainerInput.PICKUP) {
            notePredictedPickup(screen, slotIndex, System.currentTimeMillis());
        }
        if (!invokeSlotClicked(screen, slot, button, clickType)) {
            predictedSlots.remove(slotIndex);
            return false;
        }
        lastClickProgressMs = System.currentTimeMillis();
        clickWireTick = com.killer560.hub.util.ClickGap.tickEndsSent();
        if (clickType == ContainerInput.PICKUP) {
            // A real PICKUP predicts the pickup locally during the call above (see handleCustomGuiClick's matching comment).
            screen.getMenu().setCarried(ItemStack.EMPTY);
        }
        return true;
    }

    /** {@code slotClicked} is the shared click path (see {@link #sendTerminalClick}), so it also runs other installed
     *  mods' slot-click mixins, and one that throws would crash the game from this call. Another mod's solver can be
     *  left half-initialized because {@link com.killer560.hub.terminals.mixin.TerminalSolverSlotMixin} cancels
     *  {@code extractTooltip} while Custom GUI shows. So the path is non-fatal: report it, treat the click as never
     *  sent, and let the caller stand down.
     *  @return whether the click actually reached the server. */
    static boolean invokeSlotClicked(AbstractContainerScreen<?> screen, Slot slot, int button, ContainerInput clickType) {
        try {
            int sentBefore = containerInputs;
            ((SlotClickInvoker) (Object) screen).killer560smod$slotClicked(slot, slot.index, button, clickType);
            if (containerInputs == sentBefore) {
                // Another mod canceled it at slotClicked: send through the vanilla container path instead, so a co-installed terminal solver cannot block it.
                if (swallowedClicks++ == 0) LOGGER.info("{} slotClicked was canceled by another mod: sending the click directly", DIAG_TAG);
                Minecraft mc = Minecraft.getInstance();
                if (mc.gameMode == null || mc.player == null) return false;
                mc.gameMode.handleContainerInput(screen.getMenu().containerId, slot.index, button, clickType, mc.player);
                if (containerInputs == sentBefore) return false;
            }
            recentClickAtMs[recentClickIndex] = System.currentTimeMillis();
            recentClickIndex = (recentClickIndex + 1) % CLICK_LIMIT;
            return true;
        } catch (Throwable t) {
            boolean first = !foreignClickFailed;
            foreignClickFailed = true;
            LOGGER.error("{} click on slot {} ABORTED: another mod's slotClicked mixin threw. Auto/Hover Terminals stand down for the rest of this terminal.",
                    DIAG_TAG, slot.index, t);
            if (first) {
                ModChat.send("Terminals",
                        ModChat.bad("A terminal click was aborted: another mod threw on the click path. "),
                        ModChat.text("Auto Terminals is standing down for this terminal - see the log. "),
                        ModChat.dim("If Skyblocker is installed, turn its own terminal solvers off (Dungeons > Terminals) - Custom GUI hides the screen they initialize from."));
            }
            return false;
        }
    }

    /** Melody's real-time auto-click, not driven by {@link #currentHighlights}/{@link #solve}. Each frame it finds the
     *  moving lime-pane indicator and the target-marker pane and derives:
     *  <ul>
     *  <li>{@code buttonRow}: index into {@link #melodyButtons} of the button sharing the lime slot's chest row.
     *  <li>{@code current}: the indicator's column in that row ({@code limeSlot%9 - 1}).
     *  <li>{@code correct}: the target column ({@code targetSlot - 1}), kept from the last frame a target was found.
     *  </ul>
     *  When {@code current == correct}, that row's button is clicked, guarded against re-firing for the same row
     *  (a match can stay true for several frames). See {@link #queueMelodyLookaheadClicks} for the click-ahead burst.
     *  <p>The marker pane can be MAGENTA or PURPLE, so the scan uses {@link #paneDyeColor}/{@link #isMelodyEndpointColor}
     *  as the rendering does, not a single Item check. */
    private static void tickMelodyAutoClick(ContainerScreen screen, List<ItemStack> items) {
        long scanAt = System.currentTimeMillis();
        long prevScan = melodyLastScanMs;
        melodyLastScanMs = scanAt;
        if (prevScan > 0 && scanAt - prevScan > 1000) {
            LOGGER.info("[Melody] board not scanned for {} ms (click gates upstream held it)", scanAt - prevScan);
        }

        Integer limeSlot = null;
        Integer targetSlot = null;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.getItem() == McItems.LIME_STAINED_GLASS_PANE) {
                limeSlot = i;
                continue;
            }
            DyeColor pane = paneDyeColor(stack);
            if (pane != null && isMelodyEndpointColor(pane)) {
                targetSlot = i;
            }
        }
        // The target must be reduced to a column with % 9 like currentColumn, not left an absolute slot index.
        if (targetSlot != null) {
            melodyCorrectColumn = targetSlot % 9 - 1;
        }
        if (limeSlot != null) {
            // The button row whose chest row holds the lime pane, an index into melodyButtons (3- and 4-row boards).
            melodyButtonRow = melodyButtonIndexForChestRow(limeSlot / 9);
            melodyCurrentColumn = limeSlot % 9 - 1;
            if (limeSlot != melodyPaneSlot) {
                // The pane moved sometime after the previous scan; the EARLIEST time is taken, since after a frame hitch the step may be old.
                long seenAt = prevScan > 0 && scanAt - prevScan < 3000 ? prevScan + 1 : scanAt;
                if (melodyPaneSlot < 0) {
                    // The board's first position has stood since the server opened it, not since this scan (which
                    // follows settling and the First Click Delay), so it is at least as old as the open's arrival.
                    // The stay's clock runs from there across row changes, as from a seen step.
                    long opened = scanAt - boardArrivedAtMs < 3000 ? boardArrivedAtMs : terminalOpenedAtMs;
                    melodyLastStepAtMs = opened > 0 ? Math.min(seenAt, opened) : seenAt;
                }
                int chestRow = limeSlot / 9;
                if (melodyPaneSlot >= 0 && chestRow == melodyPaneSlot / 9) {
                    // A step on one row. Sampled only against the previous step on this same row.
                    if (melodyLastStepChestRow == chestRow && melodyLastStepAtMs > 0) {
                        long step = seenAt - melodyLastStepAtMs;
                        if (step >= 40 && step <= 3000) {
                            melodyStepSamples[melodyStepCount % melodyStepSamples.length] = step;
                            melodyStepCount++;
                        }
                    }
                    melodyLastStepAtMs = seenAt;
                    melodyLastStepChestRow = chestRow;
                } else if (melodyPaneSlot >= 0 && limeSlot % 9 != melodyPaneSlot % 9) {
                    // A new row with the pane on another column: a fresh position (not sampled as a step).
                    melodyLastStepAtMs = seenAt;
                }
                melodyPaneSlot = limeSlot;
                melodyHeldSlot = -1;
                melodyLateSkippedSlot = -1; // a later pass over this slot is a new stay: logged and counted again
            }
        }
        if (melodyButtonRow == null || melodyCurrentColumn == null || melodyCorrectColumn == null) {
            // Nothing to time yet: the Stream Safe hand still goes to the first row's button, so it is there before the first match.
            if (melodyButtons.length > 0 && scheduledMelodyClicks.isEmpty()) {
                int row = melodyButtonRow != null && melodyButtonRow >= 0 && melodyButtonRow < melodyButtons.length ? melodyButtonRow : 0;
                FakeCursor.aimQuick(screen, melodyButtons[row]);
            }
            return;
        }
        int buttonRow = melodyButtonRow;
        if (buttonRow < 0 || buttonRow >= melodyButtons.length) {
            melodyHeld(buttonRow, "the pane's row has no button; buttons:", melodyButtons.length);
            return;
        }
        if (melodyLiveClickRow >= 0 && buttonRow > melodyLiveClickRow) {
            long shown = scanAt - melodyLiveClickAtMs;
            if (shown > 0 && shown < 3000) {
                melodyRowShowDelayMs = shown;
                LOGGER.info("[Melody] row {} showed {} ms after the click that finished row {} (ping {} ms)", buttonRow, shown,
                        melodyLiveClickRow, com.killer560.hub.util.PingTracker.automationMs());
            }
            melodyLiveClickRow = -1;
        }
        if (melodyEarlyRows != 0) {
            // The board now shows a row past an early click's row: the server took that click.
            for (int row = 0; row < buttonRow && row < melodyButtons.length; row++) {
                if ((melodyEarlyRows & (1 << row)) != 0) {
                    melodyEarlyRows &= ~(1 << row);
                    melodyEarlyTaken++;
                    LOGGER.info("[Melody] burst result: the early click on row {} was TAKEN (row {} is active {} ms after it,"
                            + " pane at column {}, target {})", row, buttonRow, scanAt - melodyEarlyAtMs[row],
                            melodyCurrentColumn, melodyCorrectColumn);
                }
            }
        }
        if (limeSlot != null && buttonRow < melodyClickedColumn.length && (melodyRowsClicked & (1 << buttonRow)) != 0
                && melodyClickedColumn[buttonRow] != melodyCurrentColumn) {
            // The pane is still on this row and has moved since the click: the server never took it; the row is due again.
            if ((melodyEarlyRows & (1 << buttonRow)) != 0) {
                LOGGER.info("[Melody] burst result: the early click on row {} at column {} was NOT taken (the row is active"
                        + " {} ms after it, pane now at column {}, its target is {}) - due again", buttonRow,
                        melodyClickedColumn[buttonRow], scanAt - melodyEarlyAtMs[buttonRow], melodyCurrentColumn,
                        melodyCorrectColumn);
            } else {
                LOGGER.info("[Melody] row {} click with the pane at column {} was missed (pane now at {}, target {}) - due again",
                        buttonRow, melodyClickedColumn[buttonRow], melodyCurrentColumn, melodyCorrectColumn);
            }
            // Early clicks on the rows after it went to rows the server never reached: those rows are due again too.
            melodyRowsClicked &= ((1 << buttonRow) - 1) | ~melodyEarlyRows;
            melodyEarlyRows = 0;
            melodyRowsClicked &= ~(1 << buttonRow);
            // Its burst gambled on this click: drop it. Left queued, the next row's entry kept the hand on that row's button every frame.
            melodyLookaheadDropped += scheduledMelodyClicks.size();
            scheduledMelodyClicks.clear();
        }
        fireDueMelodyLookaheadClicks(screen, buttonRow);
        if (scheduledMelodyClicks.isEmpty()) {
            // Fake Cursor rests on the row being played, due or not.
            FakeCursor.aimQuick(screen, melodyButtons[buttonRow]);
        }
        if (!melodyCurrentColumn.equals(melodyCorrectColumn)) return;
        for (ScheduledMelodyClick queued : scheduledMelodyClicks) {
            if (queued.row() == buttonRow) {
                // A lookahead click for this row is already due; a live click too would click the row twice.
                melodyHeld(buttonRow, "a lookahead click for it is queued", "");
                return;
            }
        }
        if ((melodyRowsClicked & (1 << buttonRow)) != 0) {
            // Already clicked (live or lookahead) and not seen missed: one click per row.
            melodyHeld(buttonRow, HELD_CLICKED, buttonRow < melodyClickedColumn.length ? melodyClickedColumn[buttonRow] : -1);
            return;
        }
        if (!FakeCursor.ready(melodyButtons[buttonRow])) {
            melodyHeld(buttonRow, "the hand is not on the button", "");
            return;
        }
        long now = System.currentTimeMillis();
        if (buttonRow == lastMelodyClickedRow && now - lastMelodyClickAtMs < 250) {
            melodyHeld(buttonRow, "clicked under 250 ms ago", "");
            return;
        }
        if (!melodyPingDemand) {
            melodyPingDemand = true;
            com.killer560.hub.util.PingTracker.addDemand(() -> currentType == TerminalType.MELODY);
        }
        long step = melodyStepMs();
        long age = melodyPaneAge(now);
        int rtt = com.killer560.hub.util.PingTracker.automationMs();
        if (melodyTooLate(now)) {
            // TOO LATE IN THE PANE'S STAY: judged where the SERVER's pane is on arrival (it has stood a one-way trip
            // longer than seen here, and the click needs another one-way trip). Let this pass go; the pane comes back.
            if (melodyLateSkippedSlot != melodyPaneSlot) {
                melodyLateSkippedSlot = melodyPaneSlot;
                melodyLateSkips++;
                LOGGER.info("[Melody] row {} match let go: the pane has stood {} ms of a {} ms step, ping {} ms - too late"
                        + " for the click to reach it", buttonRow, age, step, rtt);
            }
            return;
        }
        // Tick gate, before the same-row guard moves: a denied frame must not arm the 250 ms guard.
        if (!ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) {
            melodyHeld(buttonRow, "the action gate held it:", null);
            return;
        }
        lastMelodyClickedRow = buttonRow;
        lastMelodyClickAtMs = now;
        melodyLiveClickRow = buttonRow;
        melodyLiveClickAtMs = now;
        melodyRowsClicked |= 1 << buttonRow;
        heldAfterClick(buttonRow);
        if (buttonRow < melodyClickedColumn.length) {
            melodyClickedColumn[buttonRow] = melodyCurrentColumn;
        }
        LOGGER.info("[Melody] live click row {} at column {} (target {}), pane there {} ms of a {} ms step, ping {} ms",
                buttonRow, melodyCurrentColumn, melodyCorrectColumn, age, step, rtt);
        if (sendTerminalClick(screen, melodyButtons[buttonRow], 0, ContainerInput.CLONE)) {
            noteAutoClick(melodyButtons[buttonRow], now);
        }
        queueMelodyLookaheadClicks(buttonRow, melodyCorrectColumn);
    }

    /** @return the index into {@link #melodyButtons} of the button on chest row {@code chestRow}, or -1. */
    private static int melodyButtonIndexForChestRow(int chestRow) {
        for (int i = 0; i < melodyButtons.length; i++) {
            if (melodyButtons[i] / GRID_COLUMNS == chestRow) return i;
        }
        return -1;
    }

    /** A match at {@code matchedRow} gambles that the SAME column stays correct for the rows queued, clicking them
     *  ahead one tick (~50 ms) further out per row; each is re-validated right before it fires
     *  ({@link #fireDueMelodyLookaheadClicks}) since the board can close or change mid-burst.
     *  <p>{@link TerminalSolverConfig.MelodySkipMode#EDGES} (default) bursts only when the matched target is the FIRST or
     *  LAST track slot ({@code matchedColumn} {@value #MELODY_FIRST_TRACK_COLUMN} or {@value #MELODY_LAST_TRACK_COLUMN})
     *  and then clicks {@link TerminalSolverConfig#getMelodyLookaheadClicks} extra rows; a middle-slot match clicks live,
     *  one row at a time. {@link TerminalSolverConfig.MelodySkipMode#ALL} fires from any match, ignores the lookahead
     *  count and bursts every remaining row. */
    private static void queueMelodyLookaheadClicks(int matchedRow, int matchedColumn) {
        int extraRows = melodyLookaheadRows(matchedRow, matchedColumn, melodyButtons.length - 1);
        if (extraRows <= 0) {
            if (matchedRow < melodyButtons.length - 1) {
                TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
                LOGGER.info("[Melody] no burst after row {}: {}", matchedRow,
                        cfg.getMelodySkipMode() == TerminalSolverConfig.MelodySkipMode.ALL || isMelodyEdgeSlot(matchedColumn)
                                ? "Lookahead is 0" : "Skip Mode is Edges and column " + matchedColumn + " is not an edge");
            }
            return;
        }
        LOGGER.info("[Melody] burst after row {} at column {}: {} more row(s) follow, one a tick, while the pane is still there",
                matchedRow, matchedColumn, extraRows);
        melodyLookaheadQueued += extraRows;
        for (int i = 1; i <= extraRows; i++) {
            scheduledMelodyClicks.add(new ScheduledMelodyClick(matchedRow + i));
        }
    }

    /** How many rows after {@code matchedRow} a proper click on {@code matchedColumn} (0-4) bursts, by Skip Mode and
     *  Lookahead (see {@link #queueMelodyLookaheadClicks}); Termism's practice Melody asks the same rule. */
    static int melodyLookaheadRows(int matchedRow, int matchedColumn, int lastRow) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (cfg.getMelodySkipMode() == TerminalSolverConfig.MelodySkipMode.ALL) return Math.max(0, lastRow - matchedRow);
        if (!isMelodyEdgeSlot(matchedColumn)) return 0;
        // Lookahead N = the proper click plus N more rows.
        int lookahead = cfg.getMelodyLookaheadClicks();
        return lookahead <= 0 ? 0 : Math.max(0, Math.min(lookahead, lastRow - matchedRow));
    }

    private static int melodyLateSkippedSlot = -1;
    private static int melodyHeldSlot = -1, melodyHeldRow = -1;
    private static String melodyHeldWhy;
    private static final String HELD_CLICKED = "already clicked at column";

    /** The row's own click is not a hold: only a later pane position still showing it clicked is logged. */
    private static void heldAfterClick(int row) {
        melodyHeldSlot = melodyPaneSlot;
        melodyHeldRow = row;
        melodyHeldWhy = HELD_CLICKED;
    }

    /** One log line per distinct reason a live match on {@code row} was not clicked, per pane position. {@code why} is a
     *  constant; {@code detail} null = the action gate's last denial. Nothing is built unless a line is written. */
    private static void melodyHeld(int row, String why, Object detail) {
        if (melodyHeldSlot == melodyPaneSlot && melodyHeldRow == row && melodyHeldWhy == why) return;
        melodyHeldSlot = melodyPaneSlot;
        melodyHeldRow = row;
        melodyHeldWhy = why;
        LOGGER.info("[Melody] row {} on target at column {} not clicked: {} {}", row, melodyCurrentColumn, why,
                detail != null ? detail : ActionGate.lastDenial(ActionGate.Actor.TERMINAL_SOLVER));
    }

    /** How long the server's pane has stood where it is: since the last step seen, or for the board's first position since
     *  the board opened (a row change keeping the column is not a step, so the clock runs on across it).
     *  Not wrapped by the step time: past a step, the server has stepped and this client has not seen it yet. */
    private static long melodyPaneAge(long now) {
        return now - melodyLastStepAtMs;
    }

    /** Whether a click sent now reaches the server after its pane has stepped off the column it is on (see
     *  {@link #MELODY_LATE_MARGIN_MS}). False until the board's step time is known. */
    private static boolean melodyTooLate(long now) {
        long step = melodyStepMs();
        return step > 0 && melodyPaneAge(now) + com.killer560.hub.util.PingTracker.automationMs() + MELODY_LATE_MARGIN_MS > step;
    }

    /** The board's pane step time (median of the last few seen on one row), or 0 before two steps were seen. */
    private static long melodyStepMs() {
        int n = Math.min(melodyStepCount, melodyStepSamples.length);
        if (n == 0) return 0;
        long[] sorted = java.util.Arrays.copyOf(melodyStepSamples, n);
        java.util.Arrays.sort(sorted);
        return sorted[n / 2];
    }

    /** Melody's track is chest columns 1-5, columns 0-4 as {@link #melodyCorrectColumn} counts them. */
    static final int MELODY_FIRST_TRACK_COLUMN = 0;
    static final int MELODY_LAST_TRACK_COLUMN = 4;

    /** Whether a Melody target column is the first or last slot of the track - Skip Mode EDGES' only burst spots. */
    static boolean isMelodyEdgeSlot(int column) {
        return column == MELODY_FIRST_TRACK_COLUMN || column == MELODY_LAST_TRACK_COLUMN;
    }

    /** Fires the burst's next row, one click a tick, while the pane is still seen on the column the burst started on and a
     *  click sent now still reaches it there. A row the board does not show active yet is clicked EARLY (the edge skip):
     *  Hypixel starts the next row at the click and only draws it at the pane's next step, so an early click is taken
     *  when that row's target is the same column. A row already shown is clicked only with the pane on ITS target.
     *  Runs after the frame's scan; {@code shownRow} is the row the board shows now. */
    private static void fireDueMelodyLookaheadClicks(ContainerScreen screen, int shownRow) {
        long now = System.currentTimeMillis();
        while (!scheduledMelodyClicks.isEmpty()) {
            ScheduledMelodyClick due = scheduledMelodyClicks.peekFirst();
            if (currentType != TerminalType.MELODY || due.row() < shownRow || due.row() >= melodyButtons.length
                    || (melodyRowsClicked & (1 << due.row())) != 0) {
                // Housekeeping, not an interaction: drop it without asking the gate.
                scheduledMelodyClicks.pollFirst();
                continue;
            }
            FakeCursor.aimQuick(screen, melodyButtons[due.row()]);
            boolean early = due.row() > shownRow;
            // An early click only follows a click on the row before it; the hand must be on the button either way.
            if (early && (melodyRowsClicked & (1 << (due.row() - 1))) == 0 || !FakeCursor.ready(melodyButtons[due.row()])) break;
            if (melodyTooLate(now) || melodyCurrentColumn == null || !melodyCurrentColumn.equals(melodyCorrectColumn)) {
                // The gamble only wins while the server's pane is still on the target column (a pane seen stepping off
                // has lost it): a click arriving after the step is a sure wrong click. Drop the rest; live play takes those rows.
                LOGGER.info("[Melody] lookahead burst dropped at row {}: the pane is at column {} (target {}), stood {} ms"
                        + " of a {} ms step - it would not reach the target", due.row(), melodyCurrentColumn,
                        melodyCorrectColumn, melodyPaneAge(now), melodyStepMs());
                melodyLookaheadDropped += scheduledMelodyClicks.size();
                scheduledMelodyClicks.clear();
                break;
            }
            // One-interaction-per-tick gate: an entry leaves the queue only once the gate accepts it, so a denial
            // keeps the burst queued, and after a send we break (at most one click per call).
            if (!ActionGate.tryAct(ActionGate.Actor.TERMINAL_SOLVER, screen)) break;
            scheduledMelodyClicks.pollFirst();
            lastMelodyClickedRow = due.row();
            lastMelodyClickAtMs = now;
            melodyRowsClicked |= 1 << due.row();
            heldAfterClick(due.row());
            if (due.row() < melodyClickedColumn.length) {
                melodyClickedColumn[due.row()] = melodyCurrentColumn;
            }
            melodyLookaheadFired++;
            if (early && due.row() < melodyEarlyAtMs.length) {
                melodyEarlyRows |= 1 << due.row();
                melodyEarlyAtMs[due.row()] = now;
                melodyEarlyFired++;
            }
            LOGGER.info("[Melody] lookahead click row {} (target column {}), pane there {} ms of a {} ms step, slot {}, ping {} ms, {}",
                    due.row(), melodyCorrectColumn, melodyPaneAge(now), melodyStepMs(), melodyButtons[due.row()],
                    com.killer560.hub.util.PingTracker.automationMs(), early ? "EARLY (row not shown yet)" : "row shown");
            if (sendTerminalClick(screen, melodyButtons[due.row()], 0, ContainerInput.CLONE)) {
                noteAutoClick(melodyButtons[due.row()], now);
            }
            break;
        }
    }

    /** @return whether real mouse/keyboard input to the terminal screen should be swallowed: a stray manual click
     *  mid-auto-click could undo its progress (a wrong-direction Rubix click). Only true while Auto Terminals is
     *  clicking for the current type. */
    public static boolean shouldBlockInput() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return currentType != null && cfg.isAutoTerminalsEnabled() && cfg.isBlockInputWhileAutoClicking()
                && isAutoTypeEnabled(currentType, cfg);
    }

    /** @return whether the given real slot index should be hidden: true for every type, Melody included, while Custom GUI shows. */
    public static boolean shouldHideSlot(int slotIndex) { return isCustomGuiActive(); }

    /** @return whether the vanilla background and title/"Inventory" labels should be hidden (every type while Custom GUI is on). */
    public static boolean shouldHideBackgroundAndLabels() { return isCustomGuiActive(); }

    /** @return whether Custom GUI mode should show (feature and toggle on, and a covered terminal open). */
    public static boolean isCustomGuiActive() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return solverShows() && cfg.isCustomGuiEnabled();
    }

    public static void renderOverlay(GuiGraphicsExtractor graphics) {
        melodyDrawnMovingSlot = -1;
        if (currentType == null) return;
        if (!(McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?> screen)) return;
        if (!isCustomGuiActive()) {
            // Melody has no solving logic, so no vanilla-overlay outlines outside Custom GUI mode.
            if (currentType != TerminalType.MELODY && !currentHighlights.isEmpty() && solverShows()) {
                renderVanillaHighlights(graphics, screen);
            }
            return;
        }
        if (withinOpenGracePeriod()) return;
        if (currentType == TerminalType.MELODY) {
            renderMelodyCustomGui(graphics, screen);
        } else {
            // Always draw the panel, even with zero highlights (after the last click, before Hypixel closes the
            // terminal), or it vanishes for a moment as a flash.
            renderCustomGui(graphics, screen);
        }
    }

    /** @return whether this terminal's data has not stabilized yet ({@link #hasStabilizedOnce}); Custom GUI shows nothing until it has. */
    private static boolean withinOpenGracePeriod() { return !hasStabilizedOnce; }

    /** Opens a Custom GUI frame: the layout (null when none), a new stratum, the pose translated and scaled, and the panel drawn. */
    private static CustomGuiLayout beginCustomGuiPanel(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        CustomGuiLayout layout = computeCustomGuiLayout(screen);
        if (layout == null) return null;

        graphics.nextStratum();
        graphics.pose().pushMatrix();
        graphics.pose().translate(layout.originX, layout.originY);
        graphics.pose().scale(layout.scale, layout.scale);

        graphics.fill(-PANEL_PADDING, -PANEL_PADDING, layout.panelWidth + PANEL_PADDING, layout.panelHeight + PANEL_PADDING,
                panelBackground());
        graphics.outline(-PANEL_PADDING, -PANEL_PADDING, layout.panelWidth + PANEL_PADDING * 2, layout.panelHeight + PANEL_PADDING * 2,
                panelBorder());
        return layout;
    }

    /** Melody has no solving logic, so this redraws every terminal-grid item bare (no fill/outline) in the same
     *  panel style as the other types' Custom GUI. */
    private static void renderMelodyCustomGui(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        CustomGuiLayout layout = beginCustomGuiPanel(graphics, screen);
        if (layout == null) return;

        List<Slot> slots = screen.getMenu().slots;
        int movingSlot = findMelodyMovingSlot(slots, currentTerminalSlotCount);
        for (int slotIndex = 0; slotIndex < currentTerminalSlotCount && slotIndex < slots.size(); slotIndex++) {
            ItemStack stack = slots.get(slotIndex).getItem();
            if (!isMelodyButtonSlot(stack)) continue;
            int col = slotIndex % GRID_COLUMNS - layout.minCol();
            int row = slotIndex / GRID_COLUMNS - layout.minRow();
            if (col < 0 || row < 0) continue;
            int x0 = col * CELL_SIZE;
            int y0 = row * CELL_SIZE;
            boolean moving = slotIndex == movingSlot;
            graphics.fill(x0, y0, x0 + SLOT_SIZE, y0 + SLOT_SIZE, melodySlotColor(stack, moving));
            if (moving) {
                melodyDrawnMovingSlot = slotIndex;
            }
        }
        graphics.pose().popMatrix();
    }

    /** @return whether the item is a real Melody button, not a black filler pane (the rule of {@link #solveSelect}),
     *  so rendered and clickable cells agree. */
    private static boolean isMelodyButtonSlot(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() != McItems.BLACK_STAINED_GLASS_PANE;
    }

    /** The slot the Custom GUI last drew as Melody's moving piece, or -1 when the last frame drew none. Read by the
     *  testkit (218-menu-term-melody-jump) to tell "drawn" from "computed"; nothing in the mod reads it. */
    static int melodyDrawnMovingSlot = -1;

    /** @return the slot of Melody's moving piece (the lime pane on the row being played), or -1 if none. Recomputed from
     *  the slots every frame, so a board that jumps rows, a resend or a reopen draws right on the next frame.
     *  <p>Found by position, not color: the row being played is the last row whose button is lime terracotta, and its
     *  lime pane is the piece; with no lit button, the last lime pane. A finished row keeps its marker, so no pane
     *  color is a singleton. Only that one slot is colored as moving. */
    static int findMelodyMovingSlot(List<Slot> slots, int slotCount) {
        int limit = Math.min(slotCount, slots.size());
        int activeRow = -1;
        for (int buttonSlot : melodyButtons) {
            if (buttonSlot < limit && slots.get(buttonSlot).getItem().getItem() == McItems.LIME_TERRACOTTA) {
                activeRow = buttonSlot / GRID_COLUMNS;
            }
        }
        int lastLime = -1;
        for (int slotIndex = 0; slotIndex < limit; slotIndex++) {
            if (slots.get(slotIndex).getItem().getItem() != McItems.LIME_STAINED_GLASS_PANE) continue;
            if (activeRow >= 0 && slotIndex / GRID_COLUMNS == activeRow) return slotIndex;
            lastLime = slotIndex;
        }
        return lastLime;
    }

    /** Per-role coloring:
     *  <ul>
     *  <li>The two purple pieces (fixed track endpoints) -&gt; same color as the panel border.
     *  <li>The moving piece ({@link #findMelodyMovingSlot}) -&gt; its own color, MELODY_MOVING.
     *  <li>The real buttons (full block items, not panes) -&gt; same color as the endpoints/mover.
     *  <li>Everything else (the static track base) -&gt; a light orange.
     *  </ul> */
    private static int melodySlotColor(ItemStack stack, boolean moving) {
        DyeColor pane = paneDyeColor(stack);
        if (pane == null) return color(TerminalSolverConfig.OverlayColor.MELODY_BUTTON);
        if (isMelodyEndpointColor(pane)) return color(TerminalSolverConfig.OverlayColor.MELODY_ENDPOINT);
        if (moving) return color(TerminalSolverConfig.OverlayColor.MELODY_MOVING);
        return color(TerminalSolverConfig.OverlayColor.MELODY_TRACK);
    }

    // The endpoint pane can be PURPLE or MAGENTA (distinct DyeColors); both count.
    private static boolean isMelodyEndpointColor(DyeColor pane) { return pane == DyeColor.PURPLE || pane == DyeColor.MAGENTA; }

    private static void renderVanillaHighlights(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int left = accessor.killer560smod$getLeftPos();
        int top = accessor.killer560smod$getTopPos();
        float scale = TerminalSolverConfig.getInstance().getScale();
        int inflate = Math.max(1, Math.round(scale));

        graphics.nextStratum();
        for (Slot slot : screen.getMenu().slots) {
            SlotHighlight highlight = currentHighlights.get(slot.index);
            if (highlight == null || !SlotHighlights.claim(SlotHighlights.Layer.TERMINAL, slot)) continue;
            int x0 = left + slot.x;
            int y0 = top + slot.y;
            if (SlotStyles.outlines(SlotHighlights.Layer.TERMINAL)) {
                graphics.outline(x0 - inflate, y0 - inflate, SLOT_SIZE + inflate * 2, SLOT_SIZE + inflate * 2, highlight.color());
            }
            if (SlotStyles.fills(SlotHighlights.Layer.TERMINAL)) {
                SlotStyles.wash(graphics, x0, y0, highlight.color());
            }
            if (highlight.label() != null) {
                float textScale = 0.5f * scale;
                graphics.pose().pushMatrix();
                graphics.pose().translate(x0, y0 + SLOT_SIZE - 7);
                graphics.pose().scale(textScale, textScale);
                graphics.text(Minecraft.getInstance().font, highlight.label(), 1, 1,
                        color(TerminalSolverConfig.OverlayColor.LABEL_TEXT), true);
                graphics.pose().popMatrix();
            }
        }
    }

    /** Custom GUI mode: a big standalone panel showing ONLY the solution slots, at each item's real row/column in the
     *  9-wide grid, scaled by the Scale setting. The real slots are hidden ({@code TerminalSolverSlotMixin}); a click
     *  on a cell redirects to the real slot by index via {@link SlotClickInvoker}. */
    private static void renderCustomGui(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen) {
        CustomGuiLayout layout = beginCustomGuiPanel(graphics, screen);
        if (layout == null) return;

        List<Slot> slots = screen.getMenu().slots;
        for (Map.Entry<Integer, SlotHighlight> entry : currentHighlights.entrySet()) {
            int slotIndex = entry.getKey();
            if (slotIndex >= slots.size()) continue;
            SlotHighlight highlight = entry.getValue();
            int x0 = (slotIndex % GRID_COLUMNS - layout.minCol()) * CELL_SIZE;
            int y0 = (slotIndex / GRID_COLUMNS - layout.minRow()) * CELL_SIZE;

            // Every type is a flat colored box (no icon, no outline); Rubix also centers its click-count text.
            graphics.fill(x0, y0, x0 + SLOT_SIZE, y0 + SLOT_SIZE, highlight.color());
            if (currentType == TerminalType.RUBIX && highlight.label() != null) {
                // centeredText has no shadow-off overload, so the text is centered by hand with shadow=false,
                // nudged down/right a touch since the missing shadow made the offset visible.
                Font font = Minecraft.getInstance().font;
                int textY = y0 + (SLOT_SIZE - font.lineHeight) / 2 + 1;
                int textX = x0 + SLOT_SIZE / 2 - Math.round(font.width(highlight.label()) / 2f) + 1;
                graphics.text(font, highlight.label(), textX, textY,
                        color(TerminalSolverConfig.OverlayColor.RUBIX_COUNT_TEXT), false);
            }
        }
        graphics.pose().popMatrix();
    }

    /** @return whether the click was consumed: Custom GUI swallows every click while showing (redirecting those on a
     *  real cell), since the hidden slots underneath must not be reachable. */
    public static boolean handleCustomGuiClick(AbstractContainerScreen<?> screen, double mouseX, double mouseY, int button) {
        if (!isCustomGuiActive()) return false;
        if (withinOpenGracePeriod()) {
            // Nothing is drawn yet (see renderOverlay); still swallow the click.
            return true;
        }
        // A click outside the cropped panel grid has nothing to redirect to; still consumed below.
        int slotIndex = customGuiSlotAt(screen, mouseX, mouseY);
        if (slotIndex < 0) return true;

        List<Slot> slots = screen.getMenu().slots;
        // Melody has no solved set: any real button cell (isMelodyButtonSlot, as rendered) is clickable.
        boolean validCell = currentType == TerminalType.MELODY
                ? slotIndex < currentTerminalSlotCount && slotIndex < slots.size() && isMelodyButtonSlot(slots.get(slotIndex).getItem())
                : currentHighlights.containsKey(slotIndex);
        if (validCell && slotIndex >= 0 && slotIndex < slots.size()) {
            Slot slot = slots.get(slotIndex);
            // Every type but Rubix needs only an undirected "click this slot" signal, so CLONE (a no-op for item
            // movement in survival) is sent. Rubix needs a real left/right PICKUP to set the cycle direction.
            boolean needsRealClick = currentType == TerminalType.RUBIX;
            if (needsRealClick) {
                // A highlighted Rubix cell shows its direction (see renderCustomGui); the opposite button would undo
                // progress, so a wrong-direction click on a valid cell is swallowed, not redirected.
                SlotHighlight highlight = currentHighlights.get(slotIndex);
                boolean needsRightClick = highlight != null && highlight.label() != null && highlight.label().startsWith("-");
                int expectedButton = needsRightClick ? 1 : 0;
                if (button != expectedButton) return true;
            }
            ContainerInput clickType = needsRealClick ? ContainerInput.PICKUP : ContainerInput.CLONE;
            int effectiveButton = needsRealClick ? button : 0;
            if (needsRealClick) {
                notePredictedPickup(screen, slotIndex, System.currentTimeMillis());
            }
            boolean sent = invokeSlotClicked(screen, slot, effectiveButton, clickType);
            if (!sent) {
                predictedSlots.remove(slotIndex);
            }
            if (sent && needsRealClick) {
                // A real PICKUP predicts locally during the call above (menu.clicked() moves the item into the carried
                // stack); clearing it now, not in maybeClearAccidentalCarriedItem next frame, avoids a visible flash.
                screen.getMenu().setCarried(ItemStack.EMPTY);
            }
        }
        return true;
    }

    /** The Custom GUI panel's hit-test (shared with {@link #handleCustomGuiClick}): which real grid slot the panel cell
     *  at these coordinates maps to. With Custom GUI on, {@code hoveredSlot} points at an invisible slot, so this is
     *  the only correct hover answer.
     *  @return the real slot index, or -1 if the panel is not laid out yet or the point is outside its cropped grid. */
    static int customGuiSlotAt(AbstractContainerScreen<?> screen, double mouseX, double mouseY) {
        CustomGuiLayout layout = computeCustomGuiLayout(screen);
        if (layout == null) return -1;
        double localX = (mouseX - layout.originX) / layout.scale;
        double localY = (mouseY - layout.originY) / layout.scale;
        int localCol = (int) Math.floor(localX / CELL_SIZE);
        int localRow = (int) Math.floor(localY / CELL_SIZE);
        int panelColumns = layout.panelWidth / CELL_SIZE;
        int panelRows = layout.panelHeight / CELL_SIZE;
        if (localCol < 0 || localCol >= panelColumns || localRow < 0 || localRow >= panelRows) return -1;
        return (localRow + layout.minRow()) * GRID_COLUMNS + (localCol + layout.minCol());
    }

    static TerminalType currentType() { return currentType; }

    static Map<Integer, SlotHighlight> highlights() { return currentHighlights; }

    /** Whether any click of ours is still waiting for the server's answer (a stale one, past the retry time, does not count). */
    static boolean hasUnansweredClick(long now) {
        long timeout = retryTimeoutMs(TerminalSolverConfig.getInstance());
        for (PendingClick p : pendingClicks.values()) {
            if (now - p.sentAtMs() < timeout) return true;
        }
        return false;
    }

    /** Whether Auto Terminals is clicking this terminal type right now. */
    static boolean autoClicking(TerminalType type) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return cfg.isAutoTerminalsEnabled() && isAutoTypeEnabled(type, cfg);
    }

    /** Whether a terminal is open and tracked right now. */
    static boolean isTracking() { return currentType != null; }

    /** Whether clicking {@code slot} now is a right answer: any Melody cell, else a highlighted slot (Numbers: only the next one). */
    static boolean isCorrectSlot(int slot) {
        if (currentType == TerminalType.MELODY) return true;
        SlotHighlight h = currentHighlights.get(slot);
        return h != null && (currentType != TerminalType.NUMBERS || h.primary());
    }

    /** @return how many slots of the open container are the terminal's own grid (everything before the player's
     *  inventory, see {@link #terminalItems}), so the grid is exactly indices {@code [0, this)}. Public for Hover
     *  Terminals, which rejects a hover over the player's inventory with it. */
    public static int getCurrentTerminalSlotCount() { return currentTerminalSlotCount; }

    /** Hover Terminals' dedupe gate. @return true when {@code slot} has a click in flight the server has not answered,
     *  from the shared {@link #pendingClicks}. Goes stale after {@link #retryTimeoutMs} so a dropped click cannot lock
     *  a slot out; hover then clicks it again on the next dwell. */
    static boolean isHoverClickBlocked(int slot, long now) {
        PendingClick pending = pendingClicks.get(slot);
        return pending != null && now - pending.sentAtMs() < retryTimeoutMs(TerminalSolverConfig.getInstance());
    }

    /** Records a hover click in {@link #pendingClicks} so {@link #checkPendingClicks} confirms it and feeds the latency
     *  average. Call immediately BEFORE {@link #sendTerminalClick}, so the snapshot is the pre-click content. */
    static void registerHoverClick(int slot, ItemStack snapshot, long now) {
        PendingClick previous = pendingClicks.get(slot);
        pendingClicks.put(slot, previous == null
                ? new PendingClick(slot, now, now, snapshot, 1)
                : new PendingClick(slot, previous.firstSentAtMs(), now, previous.snapshot(), previous.attempt() + 1));
    }

    /** Melody's live "is a row button correct right now" question for Hover Terminals, on the same mechanic as
     *  {@link #tickMelodyAutoClick} (lime indicator -> row/column, magenta or purple endpoint -> target column). It
     *  keeps its own last-seen target column, since Auto Melody's is only updated while Auto Terminals runs.
     *  @return the clay button slot to click this frame, or -1. */
    static int melodyMatchedButtonSlot(List<ItemStack> items) {
        Integer limeSlot = null;
        Integer targetSlot = null;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.getItem() == McItems.LIME_STAINED_GLASS_PANE) {
                limeSlot = i;
                continue;
            }
            DyeColor pane = paneDyeColor(stack);
            if (pane != null && isMelodyEndpointColor(pane)) {
                targetSlot = i;
            }
        }
        if (targetSlot != null) {
            hoverMelodyCorrectColumn = targetSlot % 9 - 1;
        }
        melodyLastLimeSlot = limeSlot == null ? -1 : limeSlot;
        if (limeSlot == null || hoverMelodyCorrectColumn == null) return -1;
        // The button on the lime pane's own chest row, from this board's buttons (3 or 4 rows, see melodyButtons).
        int[] buttons = TerminalLayouts.melodyButtonSlots(items);
        int chestRow = limeSlot / 9;
        for (int button : buttons) {
            if (button / 9 == chestRow) return limeSlot % 9 - 1 == hoverMelodyCorrectColumn ? button : -1;
        }
        return -1;
    }

    private static Integer hoverMelodyCorrectColumn;
    /** The lime pane's slot the last time {@link #melodyMatchedButtonSlot} looked, or -1. */
    static int melodyLastLimeSlot = -1;

    private static long lastAutoClickAtMs;
    /** The slot Auto Terminals clicked last in this terminal, or -1: Closest / Furthest click order measure from it. */
    private static int lastAutoSlot = -1;

    /** An Auto Terminals click went out: Fake Cursor records where it was, Hide Mouse Cursor counts from now. */
    static void noteAutoClick(int slot, long now) {
        lastAutoClickAtMs = now;
        lastAutoSlot = slot;
        FakeCursor.clicked(slot);
    }

    /** @return whether Auto Terminals clicked within the last 3 s (Hide Mouse Cursor's window). */
    static boolean autoClickedRecently(long now) { return lastAutoClickAtMs > 0 && now - lastAutoClickAtMs <= 3000L; }

    /** A terminal ended (solved, closed, tracking dropped): the pointer Hide Mouse Cursor hid comes back now, not 3 s after the last click. */
    static void endAutoClicks() { lastAutoClickAtMs = 0L; }

    /** Where {@code slotIndex} of the open terminal is DRAWN right now, in GUI units: {@code out[0]}/{@code out[1]} the
     *  center, {@code out[2]} the drawn cell width. The Custom GUI panel when it is showing (the same layout its render
     *  and click hit test use), the vanilla slot otherwise. Fake Cursor aims with it.
     *  @return false when the slot cannot be placed (no layout yet, or out of range). */
    static boolean slotCenterGui(AbstractContainerScreen<?> screen, int slotIndex, float[] out) {
        if (isCustomGuiActive()) {
            CustomGuiLayout layout = computeCustomGuiLayout(screen);
            if (layout == null) return false;
            int col = slotIndex % GRID_COLUMNS - layout.minCol();
            int row = slotIndex / GRID_COLUMNS - layout.minRow();
            out[0] = layout.originX() + (col * CELL_SIZE + SLOT_SIZE / 2f) * layout.scale();
            out[1] = layout.originY() + (row * CELL_SIZE + SLOT_SIZE / 2f) * layout.scale();
            out[2] = SLOT_SIZE * layout.scale();
            return true;
        }
        List<Slot> slots = screen.getMenu().slots;
        if (slotIndex < 0 || slotIndex >= slots.size()) return false;
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        Slot slot = slots.get(slotIndex);
        out[0] = acc.killer560smod$getLeftPos() + slot.x + 8f;
        out[1] = acc.killer560smod$getTopPos() + slot.y + 8f;
        out[2] = SLOT_SIZE;
        return true;
    }

    private record CustomGuiLayout(int originX, int originY, float scale, int panelWidth, int panelHeight, int minCol, int minRow) {
    }

    /** Crops the panel to the bounding box of every non-filler item slot (the rule of {@link #solveSelect}), for every type. */
    private static CustomGuiLayout computeCustomGuiLayout(AbstractContainerScreen<?> screen) {
        GridBounds bounds = computeGridBounds(screen);
        if (bounds == null) return null;
        float scale = TerminalSolverConfig.getInstance().getScale();
        int panelWidth = bounds.columns() * CELL_SIZE;
        int panelHeight = bounds.rows() * CELL_SIZE;
        int scaledWidth = Math.round(panelWidth * scale);
        int scaledHeight = Math.round(panelHeight * scale);
        int originX = (Minecraft.getInstance().getWindow().getGuiScaledWidth() - scaledWidth) / 2;
        int originY = (Minecraft.getInstance().getWindow().getGuiScaledHeight() - scaledHeight) / 2;
        return new CustomGuiLayout(originX, originY, scale, panelWidth, panelHeight, bounds.minCol(), bounds.minRow());
    }

    private record GridBounds(int minCol, int minRow, int columns, int rows) {
    }

    private static GridBounds computeGridBounds(AbstractContainerScreen<?> screen) {
        List<ItemStack> items = terminalItems(screen.getMenu());
        int minCol = GRID_COLUMNS;
        int maxCol = -1;
        int minRow = Integer.MAX_VALUE;
        int maxRow = -1;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty() || stack.getItem() == McItems.BLACK_STAINED_GLASS_PANE) continue;
            int col = i % GRID_COLUMNS;
            int row = i / GRID_COLUMNS;
            minCol = Math.min(minCol, col);
            maxCol = Math.max(maxCol, col);
            minRow = Math.min(minRow, row);
            maxRow = Math.max(maxRow, row);
        }
        if (maxCol < 0) {
            // No puzzle items this frame (transient after open): reuse the last real size (see lastGoodBounds), or
            // return null with no previous size so the caller skips one frame instead of drawing a wrong-size panel.
            return lastGoodBounds;
        }
        GridBounds bounds = new GridBounds(minCol, minRow, maxCol - minCol + 1, maxRow - minRow + 1);
        lastGoodBounds = bounds;
        return bounds;
    }

    // ---- Diagnostics for a terminal the solver cannot read: the evidence goes in the log, once each, at INFO.

    /** The terminal phrases, for spotting a title that is clearly a terminal but matched no pattern. */
    private static final String[] TERMINAL_PHRASES = {"Correct all the panes", "Change all to same color", "Click in order",
            "What starts with", "Select all the", "Click the button on time"};
    private static String lastUnmatchedTitle;
    private static Object lastEmptySolveScreen;
    private static long emptySinceMs;
    private static Object lastHighlightScreen;

    private static void noteUnmatchedTerminalTitle(String rawTitle, String normalized) {
        if (rawTitle.equals(lastUnmatchedTitle)) return;
        for (String phrase : TERMINAL_PHRASES) {
            if (normalized.contains(phrase)) {
                lastUnmatchedTitle = rawTitle;
                StringBuilder cps = new StringBuilder();
                rawTitle.codePoints().limit(80).forEach(cp -> cps.append(String.format(Locale.ROOT, "%04X ", cp)));
                TerminalType known = null;
                for (TerminalType t : TYPES) if (t.titlePattern().matcher(normalized).matches()) known = t;
                String why = known == null ? "matched no pattern" : known + " is off (solver and auto)";
                LOGGER.info("{} title looks like a terminal but {}: '{}' normalized '{}' code points {}",
                        DIAG_TAG, why, rawTitle, normalized, cps.toString().trim());
                return;
            }
        }
    }

    /** A settled, non-Melody board the solver found nothing to click on: logs the board once per screen. */
    private static void noteEmptySolve(TerminalType type, String rawTitle, List<ItemStack> items) {
        Object screen = McCompat.screen(Minecraft.getInstance());
        if (screen == null || screen == lastEmptySolveScreen) return;
        lastEmptySolveScreen = screen;
        StringBuilder board = new StringBuilder();
        for (int i = 0; i < items.size() && i < 54; i++) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty()) continue;
            board.append(i).append('=').append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath())
                    .append('x').append(stack.getCount()).append(stack.hasFoil() ? "*" : "")
                    .append('|').append(stripColor(stack.getHoverName().getString())).append("; ");
        }
        LOGGER.info("{} {} '{}' nothing to click (never had, or empty 2.5 s while open) - board: {}", DIAG_TAG, type, rawTitle, board);
    }

    /** {@code TerminalType.values()} once (each call clones the array). */
    private static final TerminalType[] TYPES = TerminalType.values();
    private static net.minecraft.network.chat.Component matchedTitleFor;
    private static int matchedMask = -1;
    private static String matchedRaw;
    private static String matchedNorm;
    private static TerminalType matchedType;

    /** Which terminal types are switched on, one bit each (the other input of {@link #matchType}). */
    private static int enabledMask(TerminalSolverConfig cfg) {
        int m = 0;
        for (TerminalType type : TYPES) {
            if (isDetected(type, cfg)) {
                m |= 1 << type.ordinal();
            }
        }
        return m;
    }

    private static TerminalType matchType(String title, TerminalSolverConfig cfg) {
        for (TerminalType type : TYPES) {
            if (!isDetected(type, cfg)) continue;
            if (type.titlePattern().matcher(title).matches()) return type;
        }
        return null;
    }

    /** A type is tracked when the solver shows it or Auto Terminals clicks it: auto runs without the solver. */
    private static boolean isDetected(TerminalType type, TerminalSolverConfig cfg) {
        return isTypeEnabled(type, cfg) || cfg.isAutoTerminalsEnabled() && isAutoTypeEnabled(type, cfg);
    }

    /** The solver's own drawing for the open terminal: its master and that type's switch (tracking alone is not enough). */
    public static boolean solverShows() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return currentType != null && cfg.isEnabled() && isTypeEnabled(currentType, cfg);
    }

    private static boolean isTypeEnabled(TerminalType type, TerminalSolverConfig cfg) {
        return switch (type) {
            case PANES -> cfg.isPanesEnabled();
            case RUBIX -> cfg.isRubixEnabled();
            case NUMBERS -> cfg.isNumbersEnabled();
            case STARTS_WITH -> cfg.isStartsWithEnabled();
            case SELECT -> cfg.isSelectEnabled();
            // No solving logic: this only turns detection on/off (Custom GUI's hide treatment, see shouldHideSlot).
            case MELODY -> cfg.isMelodyEnabled();
        };
    }

    private static List<ItemStack> terminalItems(AbstractContainerMenu menu) {
        List<ItemStack> all = menu.getItems();
        int terminalSlotCount = Math.max(0, all.size() - PLAYER_INVENTORY_SIZE);
        return terminalSlotCount == 0 ? all : all.subList(0, terminalSlotCount);
    }

    /** Public so {@code TermismPracticeScreen} can feed its practice board through the real solving logic.
     *  {@code title} only matters for Starts With/Select (parsed via {@link TerminalType#titlePattern()}); Termism
     *  builds a synthetic title matching it. */
    public static Map<Integer, SlotHighlight> solve(TerminalType type, String title, List<ItemStack> items) {
        return switch (type) {
            case PANES -> solvePanes(items);
            case RUBIX -> solveRubix(items);
            case NUMBERS -> solveNumbers(items);
            case STARTS_WITH -> solveStartsWith(type, title, items);
            case SELECT -> solveSelect(type, title, items);
            // refreshState() never calls solve() for Melody - see its own doc.
            case MELODY -> Map.of();
        };
    }

    /** "Correct all the panes!" - click every red pane once (any order, no sequencing). */
    private static Map<Integer, SlotHighlight> solvePanes(List<ItemStack> items) {
        Map<Integer, SlotHighlight> result = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).getItem() == McItems.RED_STAINED_GLASS_PANE) {
                result.put(i, new SlotHighlight(color(TerminalSolverConfig.OverlayColor.PANES), null));
            }
        }
        return result;
    }

    /** "Click in order!": red-pane detection as Panes, but the order is each pane's stack COUNT. No label of our own
     *  (vanilla draws the count). Only the next click (bright) and the one after (muted) are highlighted; an optional
     *  fainter 3rd tier is {@link TerminalSolverConfig#isNumbersThreeTierReveal()}. Self-correcting each frame: a
     *  clicked pane stops being red, so the re-sorted list advances. */
    /** @return how many numbered panes (red = still to click, lime = clicked) a "Click in order!" board holds. */
    private static int countNumberPanes(List<ItemStack> items) {
        int count = 0;
        for (ItemStack stack : items) {
            if (stack.getItem() == McItems.RED_STAINED_GLASS_PANE || stack.getItem() == McItems.LIME_STAINED_GLASS_PANE) {
                count++;
            }
        }
        return count;
    }

    /** The red (unclicked) number panes, lowest number first. */
    private static List<Integer> numberOrder(List<ItemStack> items) {
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).getItem() == McItems.RED_STAINED_GLASS_PANE) {
                slots.add(i);
            }
        }
        slots.sort(Comparator.comparingInt(i -> items.get(i).getCount()));
        return slots;
    }

    private static Map<Integer, SlotHighlight> solveNumbers(List<ItemStack> items) {
        List<Integer> slots = numberOrder(items);
        Map<Integer, SlotHighlight> result = new LinkedHashMap<>();
        if (!slots.isEmpty()) {
            result.put(slots.get(0), new SlotHighlight(color(TerminalSolverConfig.OverlayColor.NUMBERS_NEXT), null, true));
        }
        if (slots.size() > 1) {
            result.put(slots.get(1), new SlotHighlight(color(TerminalSolverConfig.OverlayColor.NUMBERS_AFTER_NEXT), null));
        }
        if (slots.size() > 2 && TerminalSolverConfig.getInstance().isNumbersThreeTierReveal()) {
            result.put(slots.get(2), new SlotHighlight(color(TerminalSolverConfig.OverlayColor.NUMBERS_THIRD), null));
        }
        return result;
    }

    /** Hypixel marks a picked item by making it glint. An item that glints by itself (Enchanted Book, Enchanted Golden
     *  Apple, End Crystal, Bottle o' Enchanting) counts as picked only once it carries enchantments; skipping every
     *  glinting item left a Starts With 'E' board with no highlights. */
    static boolean selected(ItemStack item) {
        if (!item.hasFoil()) return false;
        return !item.getItem().getDefaultInstance().hasFoil() || item.isEnchanted();
    }

    /** "What starts with: '<letter>'?": select every item whose color-stripped name starts with the letter, ignoring
     *  case. Already-selected items glint and are excluded, with a Golden Apple allowlist. */
    private static Map<Integer, SlotHighlight> solveStartsWith(TerminalType type, String title, List<ItemStack> items) {
        Matcher matcher = type.titlePattern().matcher(title);
        if (!matcher.matches()) return Map.of();
        String letter = matcher.group(1);
        Map<Integer, SlotHighlight> result = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            ItemStack item = items.get(i);
            if (item.isEmpty()) continue;
            if (selected(item)) continue;
            String name = stripColor(item.getHoverName().getString());
            if (name.isEmpty()) continue;
            if (name.regionMatches(true, 0, letter, 0, letter.length())) {
                result.put(i, new SlotHighlight(color(TerminalSolverConfig.OverlayColor.STARTS_WITH), null));
            }
        }
        return result;
    }

    /** "Select all the '<color>' items!": select every item whose name starts with one of that color's aliases
     *  (e.g. "Rose" for red, see {@link #SELECT_PREFIXES}), excluding glinted items and black filler panes. */
    private static Map<Integer, SlotHighlight> solveSelect(TerminalType type, String title, List<ItemStack> items) {
        Matcher matcher = type.titlePattern().matcher(title);
        if (!matcher.matches()) return Map.of();
        String colorText = matcher.group(1).trim().toLowerCase(Locale.ROOT);
        DyeColor color = parseSelectColor(colorText);
        // Not getOrDefault: its eager default allocated a List.of per call, and this re-solves every frame.
        List<String> mapped = color != null ? SELECT_PREFIXES.get(color) : null;
        List<String> prefixes = mapped != null ? mapped : List.of(colorText);

        Map<Integer, SlotHighlight> result = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            ItemStack item = items.get(i);
            if (item.isEmpty() || selected(item) || item.getItem() == McItems.BLACK_STAINED_GLASS_PANE) continue;
            String name = stripColor(item.getHoverName().getString()).toLowerCase(Locale.ROOT);
            for (String prefix : prefixes) {
                if (name.startsWith(prefix)) {
                    result.put(i, new SlotHighlight(color(TerminalSolverConfig.OverlayColor.SELECT), null));
                    break;
                }
            }
        }
        return result;
    }

    // Hypixel's title says "SILVER" (the old wool-color name) for DyeColor LIGHT_GRAY.
    private static DyeColor parseSelectColor(String lowerCaseText) {
        if (lowerCaseText.equals("silver")) return DyeColor.LIGHT_GRAY;
        try {
            return DyeColor.valueOf(lowerCaseText.replace(' ', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // Once a target color is picked for the CURRENT puzzle, later frames keep it instead of re-searching (a misclick
    // or state sync could pick a different target and flash every pane). -1 = none committed; reset on a new terminal
    // (refreshState) or a new Termism puzzle (TermismPracticeScreen#resetRubixTarget).
    private static int rubixTargetColorIndex = -1;

    /** "Change all to same color!": each click cycles a pane forward one step through {@link #RUBIX_COLOR_ORDER}. The
     *  first run for a puzzle tries every target color and commits to the fewest total clicks (a "3 or 4 forward"
     *  pane is cheaper clicked backward); later frames reuse it ({@link #rubixTargetColorIndex}). Each label is the
     *  signed click count: positive = normal clicks, negative = backward. */
    private static Map<Integer, SlotHighlight> solveRubix(List<ItemStack> items) {
        List<int[]> panes = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            DyeColor color = paneDyeColor(items.get(i));
            if (color == null || color == DyeColor.BLACK) continue;
            int colorIndex = RUBIX_COLOR_ORDER.indexOf(color);
            if (colorIndex < 0) continue;
            panes.add(new int[]{i, colorIndex});
        }
        if (panes.isEmpty()) return Map.of();

        int cycleLength = RUBIX_COLOR_ORDER.size();
        int target = rubixTargetColorIndex;
        if (target < 0 || target >= cycleLength) {
            target = cheapestRubixTarget(panes, cycleLength);
            rubixTargetColorIndex = target;
        }

        Map<Integer, SlotHighlight> result = new LinkedHashMap<>();
        for (int[] pane : panes) {
            int forward = Math.floorMod(target - pane[1], cycleLength);
            if (forward == 0) continue;
            int clicksRequired = forward <= 2 ? forward : forward - cycleLength;
            result.put(pane[0], new SlotHighlight(rubixColorFor(clicksRequired), String.valueOf(clicksRequired)));
        }
        return result;
    }

    private static int cheapestRubixTarget(List<int[]> panes, int cycleLength) {
        int best = 0;
        int bestCost = Integer.MAX_VALUE;
        for (int target = 0; target < cycleLength; target++) {
            int cost = 0;
            for (int[] pane : panes) {
                int forward = Math.floorMod(target - pane[1], cycleLength);
                if (forward == 0) continue;
                int clicksRequired = forward <= 2 ? forward : forward - cycleLength;
                cost += Math.abs(clicksRequired);
            }
            if (cost < bestCost) {
                bestCost = cost;
                best = target;
            }
        }
        return best;
    }

    /** Lets {@code TermismPracticeScreen} clear the committed Rubix target for a fresh puzzle;
     *  {@link #rubixTargetColorIndex} is shared static state, not scoped to a board. */
    public static void resetRubixTarget() { rubixTargetColorIndex = -1; }

    private static int rubixColorFor(int clicksRequired) {
        return clicksRequired > 0
                ? color(TerminalSolverConfig.OverlayColor.RUBIX_LEFT_CLICK)
                : color(TerminalSolverConfig.OverlayColor.RUBIX_RIGHT_CLICK);
    }

    private static DyeColor paneDyeColor(ItemStack item) {
        if (!(item.getItem() instanceof BlockItem blockItem)) return null;
        if (!(blockItem.getBlock() instanceof StainedGlassPaneBlock pane)) return null;
        return pane.getColor();
    }

    /** Strips Minecraft color codes by hand: runs per item per frame, and replaceAll would compile a pattern each call. */
    private static String stripColor(String s) {
        if (s == null || s.isEmpty()) return "";
        if (s.indexOf('§') < 0) return s.trim();
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) {
                i++;   // skip the code character too
                continue;
            }
            out.append(c);
        }
        return out.toString().trim();
    }
}
