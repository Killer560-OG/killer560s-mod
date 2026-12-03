package com.killer560.hub.terminals;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.experiments.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.storageoverlay.mixin.SlotClickInvoker;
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

/** Highlights the correct slot(s) to click in Floor 7 dungeon terminals - Solver Only, per killer560's
 *  explicit "Not auto terminals yet just the solver": this never clicks anything, only draws colored
 *  outlines (plus a number/click-count label where relevant) over the slots the player should click
 *  themselves. Modeled on the Terminal Solver (decompiled for reference, 2026-09-08) - the exact
 *  title regexes, item-matching rules, and the Rubix color-cycle math below are all ported from its real
 *  handler classes, not guessed. Ships disabled by default - see {@link TerminalSolverConfig}. */
public final class TerminalSolverFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoterminal");

    private static final int SLOT_SIZE = 16;

    // Custom GUI mode's own layout constants - a fixed local grid cell size (vanilla's own 16px item
    // plus a 2px gap, same spacing convention as vanilla chest slots) that the shared Scale setting
    // then blows up via a pose transform, same trick StorageOverlayFeature's own grid already uses.
    private static final int CELL_SIZE = 18;
    private static final int GRID_COLUMNS = 9;
    private static final int PANEL_PADDING = 6;

    // A normal Hypixel container GUI always appends the player's own 36 inventory+hotbar slots after
    // the GUI's own content - subtracting this out is a simpler, more robust way to isolate "just the
    // terminal grid" than hardcoding each type's own grid slot count.
    private static final int PLAYER_INVENTORY_SIZE = 36;

    // Overlay colors (2026-09-15, killer560: "add the option to set custom colors for terminal
    // overlays"). Every color this class draws with used to be a hardcoded constant right here
    // (THEME_ORANGE 0xFFFF8C00, BRIGHT_ORANGE 0xFFFFA500, MUTED_ORANGE 0xFFB37744, FAINT_ORANGE
    // 0xFF4D3319, PANEL_BG_COLOR 0xFF241206, the Melody palette, the Rubix left/right split). They now
    // live in TerminalSolverConfig.OverlayColor, whose per-constant defaults are EXACTLY those same
    // values - the tuning history behind each of them (rounds 4-17 of killer560's own screenshot
    // feedback: "having them be bright would be better", "I should barely be able to see the 3rd one",
    // the panel's opaque-not-0xEE fix, Melody's track base walked down 0xFFF2E0 -> 0xCDA775) is written
    // up on the enum constants themselves, so the reasoning didn't get lost by moving them.
    //
    // Read fresh on every draw rather than cached in a field, so dragging the color picker live-updates
    // the terminal that's already open behind it.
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

    // Real Hypixel Rubix mechanic (confirmed via the RubixHandler): each click on a pane
    // advances it ONE step through this 5-color cycle - no adjacency/neighbor coupling despite the name.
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
    // Real wall-clock time the currently-tracked terminal was first detected - killer560's own request:
    // "show how long each individual terminal took... clientside message of 'numbers took 1.8s to
    // complete'." Reset every time a genuinely different (or first) terminal opens; read and reported the
    // moment tracking stops (the screen closes or stops matching a real terminal), which in normal real
    // play means the terminal was actually finished, not just glanced at.
    private static long terminalOpenedAtMs = 0L;
    private static Map<Integer, SlotHighlight> currentHighlights = Map.of();
    private static int currentTerminalSlotCount;
    private static boolean wasHoldingCarriedItem;
    // Per killer560's "quick flash thing" report (2026-09-09, round 8) - a terminal's real items can
    // momentarily be a transient "not yet populated" state on the very first frame or two after opening
    // (e.g. every slot briefly filler/air before Hypixel's real puzzle data arrives), which used to make
    // #computeGridBounds fall back to a full 9-wide guess for that one frame before shrinking down to
    // the real cropped size - a visible flash of the panel briefly being much bigger than it should be.
    // Caching the last real bounds found and reusing them for that one blank frame avoids the flash
    // entirely; cleared whenever a DIFFERENT terminal is detected so it never leaks between terminals.
    private static GridBounds lastGoodBounds;
    // Per killer560's round-12 report that terminals "still flash and quickly resize... making it look
    // still like it opens multiple menus" even after round 11's fixes: rounds 8/9/11 each patched one
    // specific symptom (panel size, then highlight correctness) of the same underlying cause - Hypixel's
    // real container data can keep arriving/settling over several frames after a terminal opens, not just
    // one. Rounds 12-14 tried a blind wall-clock grace period (draw nothing for N ms after a new terminal
    // is detected) - but that's a real tradeoff with no right answer: killer560 kept finding it either
    // still flashed occasionally ("opening a ton of solvers") or felt sluggish, because population time
    // genuinely varies and no fixed constant covers every case without also being slower than necessary
    // the rest of the time. Round 15 replaces the timer entirely with a content-stability check instead:
    // don't draw until this terminal's real item data has been IDENTICAL for two consecutive frames (see
    // #hasStabilizedOnce), then never re-check for the rest of that terminal's lifetime (so a later
    // legitimate change, like a correct click updating a pane, never re-triggers this gate) - this
    // self-adapts to however long the real population actually takes, as fast as truly possible, with no
    // constant to keep re-tuning.
    private static boolean hasStabilizedOnce;
    // Real bug found and fixed (2026-09-10, round 31) per killer560's "sometimes it will not click for a
    // few seconds then go through and click" report: a real log showed Hypixel sending TWO "Screen
    // opened" packets back to back the instant a terminal first activates (a real double-open, not a
    // client-side artifact) - and hasStabilizedOnce can flip true fast enough (real item data often
    // arrives already complete) that Auto Terminals' very first click for that terminal can land in the
    // split second between those two opens, get sent against a container id that's about to be replaced,
    // and get silently dropped by the server. The round 30 same-slot retry timeout recovers from this
    // (so it's no longer a permanent stall), but recovering still means a visible ~1.5s pause. This adds
    // a short extra settle window, timed from the moment hasStabilizedOnce itself flips true, so the
    // FIRST click of a freshly-opened terminal waits out that reopen window instead of racing it.
    // (2026-09-14: now timed from #clickContentStabilized flipping true, which a quick reopen re-arms.)
    private static long stabilizedAtMs;
    public static final long INITIAL_CLICK_SETTLE_MS = 500;
    // Auto-click's own content-stability gate, separate from the render-only #hasStabilizedOnce: a quick
    // same-type reopen (Hypixel's double-open, see #refreshState) swaps in a fresh container whose items
    // may not have arrived yet, so clicking must re-stabilize against THAT container (and restart the
    // settle window TerminalListener restarting its fc delay on every open) without
    // blanking the already-drawn Custom GUI panel for a couple of frames.
    private static boolean clickContentStabilized;
    private static List<ItemStack> clickStabilitySnapshot = List.of();
    private static List<ItemStack> previousItemsSnapshot = List.of();

    // --- Auto Terminals (2026-09-09) - real auto-clicking, cheat build only. Ported from the
    // own AutoTerminal (decompiled 2026-09-09), adapted onto this class's existing per-frame solve()
    // results instead of re-deriving a second copy of the solving logic. See #tickAutoClick. ---
    // Per killer560's explicit "give it a min and max delay and randomly pick between the two" request
    // (2026-09-09) - a fresh random delay in [min, max] is rolled once right after each click fires (see
    // TerminalSolverConfig#rollAutoClickDelayMs), stored here as the actual next-eligible timestamp
    // rather than re-rolling the threshold on every single gate check (which would make the gate itself
    // jitter frame to frame instead of the delay just varying click to click).
    private static long nextAutoClickAllowedAtMs;
    // Real bug found and fixed (2026-09-14, "auto terms really delayed even at max speed"): the old
    // single "never re-click lastAutoClickedSlot" guard (round 30) plus Panes/Select/Starts With always
    // picking the FIRST highlight meant the next click nearly always targeted the slot just clicked
    // (still highlighted until the server's response lands), so the guard silently waited out the full
    // ping round-trip even with other free slots on the board - and a dropped click stalled a flat
    // 1500ms regardless of the configured delay. Replaced by a real per-slot pending set: a sent click
    // stays pending until its slot is actually observed to change (see #checkPendingClicks), order-free
    // types just pick a different, non-pending highlight in the meantime, and a click that never
    // confirms is retried after #retryTimeoutMs (scaled to the user's own delay + measured latency).
    /** {@code left}: clicks sent on this slot whose answers are still due (a Rubix pane burst several times), so the pane
     *  stays pending until its last answer and is never clicked again from a half-answered color. */
    private record PendingClick(int slot, long firstSentAtMs, long sentAtMs, ItemStack snapshot, int attempt, int left) {
        PendingClick(int slot, long firstSentAtMs, long sentAtMs, ItemStack snapshot, int attempt) {
            this(slot, firstSentAtMs, sentAtMs, snapshot, attempt, 1);
        }
    }

    private static final Map<Integer, PendingClick> pendingClicks = new LinkedHashMap<>();

    /** A real PICKUP click (Rubix) predicts the pickup locally: the slot reads EMPTY until the server answers. When the
     *  server rejects or drops the click it never sends the slot back, so the solver saw no pane there, the custom GUI
     *  drew nothing and the terminal looked finished while still open (killer560, 2026-11-03). Each predicted slot is
     *  kept with its pre-click stack; the server's update wins if it arrives, and once the answer is overdue the stack
     *  the server last sent is put back so the pane shows again. */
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
    // Crash fixed 2026-09-20 (killer560's log, 15:39:52, "Rendering screen" / NullPointerException):
    // set once another mod's slotClicked mixin has thrown on this terminal - see #invokeSlotClicked.
    // Both click loops stand down for the rest of the terminal rather than re-throwing on every retry.
    private static boolean foreignClickFailed;
    /** Container clicks that reached {@code MultiPlayerGameMode.handleContainerInput} (TerminalClickSentMixin), and terminal
     *  clicks another mod canceled before that (the testkit reads it). */
    public static int containerInputs;
    static int swallowedClicks;
    /** Slots whose last click another mod canceled, and when: the paced clicker picks another slot for {@link #REFUSED_MS}
     *  when one is free. A solver that refuses a Rubix pane at its most common color would otherwise hold the clicker on
     *  that pane for good while the panes that would change its mind waited (zeeks-simterm-1120). */
    private static final Map<Integer, Long> refusedAtMs = new HashMap<>();
    private static final long REFUSED_MS = 300;
    // 600 not 400 (review pass): other implementations use 500-600ms - a lag spike past a shorter floor re-clicked
    // already-correct Panes back to wrong before the confirm arrived.
    private static final long MIN_RETRY_TIMEOUT_MS = 600;
    private static final long MAX_LATENCY_BASED_RETRY_TIMEOUT_MS = 1500;

    // ---- Hypixel's click limit (friendterms-1119): a terminal takes at most 5 clicks in 10 server ticks and drops the rest
    // with no answer (measured on Hypixel; the boss sim does the same). A Min Delay under 100 ms, or Burst Finish right after
    // paced clicks, sent a 6th click inside the window on every board, and each lost one cost a retry timeout. Every send is
    // noted here; a paced click waits for room, and Burst Finish waits until its burst (up to 5) fits. Burst Mode obeys it too (its size is at most 5).
    // The window carries one tick of margin for the server's tick jitter. ----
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

    // Session-wide (NOT reset per terminal) exponential moving average of real send -> confirm latency -
    // keeps the retry timeout from firing before a genuinely slow (high-ping) confirm can land, since a
    // premature re-click on Panes would toggle an already-correct pane straight back to wrong.
    private static double confirmLatencyEmaMs = -1;
    // Real bug found and fixed (2026-09-14): refreshState only runs while a screen RENDERS, so the moment
    // a terminal closed back to no screen at all was never observed - see #ensureCloseWatcherRegistered.
    private static boolean closeWatcherRegistered;
    private static int noScreenTicks;
    private static final int CLOSE_CONFIRM_TICKS = 2;
    // Melody's own real-time state - NOT derived from #currentHighlights (Melody has no solving logic
    // there, see #solve) - tracked fresh each frame straight from the real lime/magenta marker panes,
    // the same real mechanic the MelodyTerminal#onSlotUpdate uses (decompiled 2026-09-09).
    private static Integer melodyButtonRow;
    private static Integer melodyCurrentColumn;
    private static Integer melodyCorrectColumn;
    private static int lastMelodyClickedRow = -1;
    /** Rows (bit per index into melodyButtons) Auto Melody has clicked on this board and not seen MISSED since. Neither
     *  path clicks a row whose bit is set: a lookahead click for a row the live match already clicked is dropped
     *  (2026-10-26), and since 2026-11-02 the live match no longer clicks a row a lookahead (or an earlier live) click
     *  already went to. Until then the live path had only a 250 ms same-row guard: after a lookahead click on the last
     *  row the client went on seeing the pane on that row's target until the server's answer and close arrived, and once
     *  that took over 250 ms (a loaded 26.2 client) it clicked the row a second time - a wrong click on a real board
     *  (testkit 292, "34=2"). A bit clears only when the pane is seen MOVING on that same row after the click
     *  ({@link #melodyClickedColumn}): the server is still on the row, so the click was a miss and the row is due again.
     *  A lookahead click's row counts as seen only from its first frame on that row, since a fresh row's pane may start
     *  anywhere. */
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
     *  change is not a step - the pane appears on the next row with the server's step clock still running (Hx keeps
     *  the column and the clock; testkit 292 caught a click judged "100 ms into its stay" whose pane had in truth stood
     *  there a whole step on the row before). The board's first position starts it at the board's open. */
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
    // Lookahead clicks queued by #tickMelodyAutoClick (see TerminalSolverConfig#getMelodyLookaheadClicks)
    // - one a tick while the pane is still on the burst's column (early, before its row shows), re-validated against the
    // terminal still being open (a terminal closing/changing mid-burst must not fire a stray click into whatever
    // screen replaced it).
    private record ScheduledMelodyClick(int row) {
    }
    private static final Deque<ScheduledMelodyClick> scheduledMelodyClicks = new ArrayDeque<>();
    /** The open Melody board's row buttons, top row first, re-read from the board every frame
     *  ({@link TerminalLayouts#melodyButtonSlots}): 16/25/34/43 on the old 4-row board, three slots on the
     *  2026-10-06 3-row one. A row index anywhere in this class is an index into this array. */
    private static int[] melodyButtons = {16, 25, 34, 43};
    /** Set once per terminal when a settled "Click in order!" board's number count has been recorded. */
    private static boolean numbersCountNoted;

    // Public - per killer560's round-13 "my solver overlay still isnt happening on [Termism]" request,
    // TermismPracticeScreen (a different package) reuses this exact record via the public #solve entry
    // point below, instead of re-deriving its own approximation of the real highlight logic.
    public record SlotHighlight(int color, String label, boolean primary) {
        /** The 2-arg form every solver except Numbers uses. {@code primary} only means anything for
         *  Numbers (see {@link #pickAutoClickTarget}), where it marks the ONE slot that must be clicked
         *  next; it used to be inferred by comparing the highlight's color against BRIGHT_ORANGE, which
         *  stops working the moment the user is allowed to give two Numbers tiers the same color. */
        public SlotHighlight(int color, String label) { this(color, label, false); }
    }

    private TerminalSolverFeature() {
    }

    // Identity of the tracked terminal instance: #refreshState compares the live container id and screen
    // against these to spot Hypixel's quick same-terminal reopen.
    private static final String DIAG_TAG = "[AutoTerms]";

    private static int diagContainerId = -1;
    private static int diagScreenIdentity;

    /** @return how long a sent click may stay unconfirmed before it's treated as lost and re-sent. Real
     *  bug found and fixed (2026-09-14): this used to be a flat 1500ms (round 30) no matter the user's
     *  own Min/Max Delay, so one dropped click at an 80ms delay cost ~19 clicks' worth of stall. Now
     *  scales with the configured range (3x Max Delay, floored at {@link #MIN_RETRY_TIMEOUT_MS}) - and
     *  never below 3x the measured confirm latency (capped), since re-clicking a Panes pane whose confirm
     *  is merely slow flips it straight back to wrong. */
    private static long retryTimeoutMs(TerminalSolverConfig cfg) {
        long timeout = Math.max(3L * cfg.getAutoClickMaxDelayMs(), MIN_RETRY_TIMEOUT_MS);
        if (confirmLatencyEmaMs > 0) {
            timeout = Math.max(timeout, Math.min(Math.round(confirmLatencyEmaMs * 3), MAX_LATENCY_BASED_RETRY_TIMEOUT_MS));
        }
        return timeout;
    }

    /** Per-frame, O(pending) - the real confirmation signal Auto Terminals' scheduling runs on (2026-09-14):
     *  a sent click stays in {@link #pendingClicks} (so {@link #pickAutoClickTarget} never picks that slot
     *  again) until the first frame its slot actually changes - the server's response landing. A slot that
     *  is EMPTY is not treated as confirmed: Rubix's real PICKUP click predicts the pickup locally (slot
     *  goes empty instantly, before any server round-trip), so only a real replacement item counts. A
     *  non-empty, unchanged slot the solver no longer highlights at all is released too (nothing left to
     *  click there), so it can never pin the pending set forever. */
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

    /** Sends the real "X took Y.Ys to complete" client-side message killer560 asked for, if a terminal
     *  was actually being tracked. Client-side only (sendSystemMessage, same technique this mod's other
     *  features already use for a local-only notice) - a personal timing readout, not a party
     *  announcement. Called right before {@link #currentType}/{@link #terminalOpenedAtMs} get overwritten
     *  by whatever comes next (a different terminal opening, a new instance of the same type, or none at
     *  all), so it always reports on the terminal that just finished being tracked, never the new one
     *  replacing it. Real bug found and fixed (2026-09-14): a terminal closing to NO screen used to only
     *  get noticed (and this message posted) whenever the next screen of any kind rendered, inflating the
     *  reported time by however long that took - now posted on the first client tick after the close,
     *  see {@link #ensureCloseWatcherRegistered}. */
    /** True while the solver is timing a terminal (it reports that one's close itself). */
    public static boolean timing() { return currentType != null && terminalOpenedAtMs > 0; }

    private static void reportTerminalCompletion() {
        if (currentType == null || terminalOpenedAtMs <= 0) return;
        double seconds = (System.currentTimeMillis() - terminalOpenedAtMs) / 1000.0;
        // Reset unconditionally (even if the toggle below is off) so a stale opened-at timestamp from
        // before the toggle was turned off never leaks into a bogus duration if it's turned back on later.
        terminalOpenedAtMs = 0L;
        // Moved into Terminal Timers (2026-09-14, killer560's "a setting called terminal timers..."): the message
        // is only posted there once the player's own "completed a terminal!" line confirms a real solve.
        com.killer560.hub.splittimers.TerminalTimersFeature.onTerminalClosed(currentType.displayName(), seconds);
    }

    /** Real bug found and fixed (2026-09-14, "auto terms really delayed" investigation): {@link #refreshState}
     *  only ever runs from a screen's own render pass, so a terminal closing back to NO screen at all (the
     *  normal case - Hypixel closes a solved terminal) was never observed until the next screen of any
     *  kind rendered. A second terminal of the SAME type opened after that never tripped
     *  {@code type != currentType}, so it inherited the previous one's opened-at time, settle window,
     *  pending clicks/re-click guard, committed Rubix target and highlights - stale-slot clicks or a retry
     *  stall. Registered lazily from the first {@link #refreshState} call (this class has no init entry
     *  point of its own; the very first screen render of the session loads it, long before any terminal),
     *  this client tick hook ends tracking once no screen has been open for {@link #CLOSE_CONFIRM_TICKS}
     *  consecutive ticks - debounced so a close+reopen pair landing across a tick boundary (Hypixel's
     *  real double-open, round 31) is still handled as a quick reopen, never a bogus "took 0.1s". */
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

    /** Fully resets every piece of per-terminal state for a freshly-detected terminal instance - a
     *  different type, or (2026-09-14) a genuinely new instance of the SAME type (see {@link #refreshState}). */
    private static void beginTerminal(TerminalType type, String title, ContainerScreen screen, long now) {
        terminalOpenedAtMs = now;
        TerminalExtras.begin();
        QueueTermsFeature.reset();
        lastGoodBounds = null;
        // A genuinely different terminal (or the very first one) just opened - whatever was
        // highlighted before belongs to a different board entirely, so it must not carry over even
        // for one frame while this new one's own real data is still arriving.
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

    // ---- "Send Mel Coords On Open" (killer560, 2026-09-16: "It should have an option to also send coords
    // on open mel") - replaces the Posmsg "Mel" preset. Hooked into beginTerminal rather than a new
    // detector so it fires exactly when the solver decides a Melody terminal opened, and NOT on Hypixel's
    // duplicate "Screen opened" packet for the same terminal (refreshState routes that elsewhere). ----

    /** Where the last Melody callout was sent from, this level - a re-open of the same terminal (closed
     *  it by accident, Custom GUI flicker) starts a fresh beginTerminal and must not spam the party. */
    private static net.minecraft.world.phys.Vec3 lastMelodySendPos = null;
    private static Object lastMelodySendLevel = null;
    /** Two Melody terminals in one run are always in different sections (tens of blocks apart), so
     *  "within this many blocks of the previous callout" is safely "the same terminal again". */
    private static final double MELODY_RESEND_RADIUS = 6.0;

    private static void maybeSendMelodyCoords() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isMelodySendCoordsOnOpen()) return;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || !com.killer560.hub.util.SkyblockGate.allows()) return;
        // Melody only exists in the F7/M7 boss fight - same gate Posmsg uses, so nothing can leak into
        // party chat from a container that merely shares the title somewhere else.
        if (!com.killer560.hub.fastleap.Floor7Tracker.inF7Boss()) return;
        net.minecraft.world.phys.Vec3 pos = client.player.position();
        if (lastMelodySendLevel == client.level && lastMelodySendPos != null
                && lastMelodySendPos.distanceTo(pos) <= MELODY_RESEND_RADIUS) {
            return;
        }
        // Block coordinates, not the raw double position - a callout is read by a human mid-fight.
        String text = "Mel at " + client.player.getBlockX() + ", " + client.player.getBlockY() + ", "
                + client.player.getBlockZ();
        // Straight to party chat via sendCommand, exactly like PosmsgFeature#dispatch - NOT through
        // TranslateFeature, so Translate / Auto Correct / Chat Emotes can't rewrite a callout mid-run.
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

    /** Real bug found and fixed (2026-09-09), per killer560's report of a real, if brief, flash of the
     *  raw unmodified terminal on open before Custom GUI kicks in: state used to only refresh once per
     *  client TICK (~50ms), but rendering happens far more often than that (every frame, up to several
     *  times before the next tick even fires) - the first few frames after a terminal screen opens
     *  could render with stale (null) state, showing the real vanilla screen for a moment before the
     *  next tick corrected it. Called from {@link com.killer560.hub.terminals.mixin.TerminalSolverBackgroundMixin}
     *  at the very HEAD of {@code extractBackground} - the true first thing a screen's whole render pass
     *  does (confirmed via javap: {@code Screen.extractRenderStateWithTooltipAndSubtitles} calls it
     *  before {@code extractRenderState} even begins) - so every hook downstream of it, every single
     *  frame including the very first, already sees correct, freshly-computed state. Also called from a
     *  client tick hook when no screen is open at all (2026-09-14, see {@link #ensureCloseWatcherRegistered}). */
    public static void refreshState() {
        ensureCloseWatcherRegistered();
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isMachineryOn() || !(McCompat.screen(Minecraft.getInstance()) instanceof ContainerScreen screen)) {
            endTracking();
            return;
        }
        // Read once per title object and set of enabled types, not every frame: this runs at the head of every
        // container's draw, and was a String, a normalized copy and up to six regex Matchers per frame on any chest
        // (95-perf-screens JFR, fps-gui-1015). Same values: all three are pure functions of those inputs.
        net.minecraft.network.chat.Component titleComponent = screen.getTitle();
        int mask = enabledMask(cfg);
        if (titleComponent != matchedTitleFor || mask != matchedMask || matchedRaw == null) {
            matchedRaw = titleComponent.getString();
            // Normalized (color codes and resource-pack glyphs out) for matching AND for Starts With / Select, which
            // read their letter / color out of it.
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
            // Review pass (2026-09-14): the close watcher (ensureCloseWatcherRegistered) already ends tracking on
            // a real close, and a different terminal can't open without that close first - so a container change
            // while still tracking is always the SAME terminal being reopened (Hypixel's real double "Screen
            // opened" packet, round 31; p3sim mid-solve reopens; lag spikes). Clicks sent to the old container id
            // are dropped server-side, so click state resets and clicking re-stabilizes against the new
            // container, but timing/panel state stays (no bogus "took 0.0s", no Custom GUI flash).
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
        // Melody has no solving logic - nothing to mark correct/incorrect - so currentHighlights always
        // stays empty for it. Its Custom GUI panel (see #renderMelodyCustomGui) instead just redraws
        // every real terminal-grid item as-is, decluttered from the rest of the screen.
        if (type == TerminalType.MELODY) {
            currentHighlights = Map.of();
            // Old (4 rows) or new (3 rows) layout, read off this frame's board: the rows are wherever the
            // terracotta buttons are. Everything Melody below - auto click, lookahead, hover, the moving square -
            // indexes rows through this array.
            melodyButtons = TerminalLayouts.melodyButtonSlots(items);
            if (melodyButtons.length > 0 && TerminalLayouts.isTerracotta(items.get(melodyButtons[0]))) {
                TerminalLayouts.noteMelodyRows(melodyButtons.length);
            }
        } else if (realContent) {
            // Per killer560's "flashes incorrect answers for about a frame... like it is opening two
            // menus and one gets closed" report (2026-09-09, round 11) on Numbers/Starts With or Select -
            // same underlying cause as the already-fixed panel-size flash (round 8/9): a terminal's real
            // items can be transiently incomplete for a frame or two right after opening. Round 8/9 only
            // guarded the PANEL SIZE against that (see #lastGoodBounds) - this frame's item list could
            // still feed #solve a partial/stale board and briefly highlight the wrong slot(s). Only
            // trusting a fresh solve() result once real, non-filler content is actually present - and
            // simply keeping whatever was already showing otherwise - closes that same gap for the
            // highlights themselves, not just the panel's dimensions.
            currentHighlights = solve(type, title, items);
            if (!currentHighlights.isEmpty()) {
                lastHighlightScreen = screen;
                emptySinceMs = 0;
            } else if (hasStabilizedOnce) {
                // Nothing to click: logged at once when this screen never had anything, else only once it has stayed
                // empty 2.5 s while open (a finished board closes in well under that; a board the solver wrongly reads
                // as done does not, and its dump is the evidence for it: termdone-1112).
                if (emptySinceMs == 0) emptySinceMs = now;
                if (lastHighlightScreen != screen || now - emptySinceMs >= 2500L) noteEmptySolve(type, rawTitle, items);
            }
            if (type == TerminalType.NUMBERS && hasStabilizedOnce && !numbersCountNoted) {
                // 14 numbers (old) or 10 (new): every numbered pane, clicked (lime) or not (red), on the settled
                // board. The solver itself is count-agnostic (it sorts whatever red panes there are); this only
                // records which layout is live.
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
            // Hover Terminals (2026-09-16) - same frame-driven loop and the same two gates Auto
            // Terminals clicks behind (content stabilized, then the initial settle window that lets
            // Hypixel's real double-open finish), so a hover can never fire into a container that is
            // about to be replaced. Stands fully down whenever Auto Terminals is actually running for
            // this type - see HoverTerminalFeature's own precedence doc for why auto wins.
            if (now - stabilizedAtMs >= INITIAL_CLICK_SETTLE_MS && !foreignClickFailed) {
                HoverTerminalFeature.tick(screen, type, items, currentHighlights, autoThisType);
                // Hold To Click (2026-10-26, both builds): same gates and the same stand-down as hover.
                HoldToClickFeature.tick(screen, type, items, currentHighlights, autoThisType);
                QueueTermsFeature.tick(screen, type, items, currentHighlights, autoThisType);
            }
        }
    }

    // ---- All-slots-loaded gate (termplus-1112): a board counts as loaded only when the server has described every window
    // slot (a contents packet with items in it, or a slot packet each), not when one non-black pane appeared. A half-filled
    // board read as an empty solve, "terminal done", and clicked nothing. ----
    private static final long BOARD_LOAD_TIMEOUT_MS = 3000L;
    private static int loadedContainerId = -1;
    private static final java.util.BitSet loadedSlots = new java.util.BitSet();

    /** When the last open-screen packet arrived: on the netty thread, or on the render thread if it ran there alone. */
    private static volatile long boardArrivedAtMs;

    public static void onBoardArrived() {
        long now = System.currentTimeMillis();
        if (!Minecraft.getInstance().isSameThread() || now - boardArrivedAtMs > 1000) boardArrivedAtMs = now;
    }

    /** A new window opened: nothing in it is described yet. Only this window is tracked: a packet for another window (the
     *  player's own inventory, window 0, which Hypixel updates while a terminal is open) must not reset it, or the board
     *  read "not loaded" for 3 s after every click and the highlights froze on the first pane (clickorder-1116). */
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

    /** @return whether {@code items} contains at least one real, non-filler slot (same "not empty, not a
     *  black filler pane" signal {@link #computeGridBounds} already uses) - used by {@link #refreshState}
     *  to tell a genuinely populated board apart from a transient population gap right after a terminal
     *  opens. */
    private static boolean hasRealContent(List<ItemStack> items) {
        for (ItemStack stack : items) {
            if (!stack.isEmpty() && stack.getItem() != McItems.BLACK_STAINED_GLASS_PANE) return true;
        }
        return false;
    }


    /** Per killer560's explicit "make it so it doesnt pick up panes at all anymore" request (2026-09-09,
     *  round 8) - Custom GUI's redirected clicks already avoid {@code ContainerInput.PICKUP} for every
     *  type except Rubix (which genuinely needs a real left-vs-right click so Hypixel knows which
     *  direction to cycle the pane - see {@link #handleCustomGuiClick}), but that one real click can
     *  still end up with the pane briefly in the cursor. Same real, already-diagnosed bug class
     *  ExperimentsFeature's own Click Protection hit (2026-09-08, see its own doc): Hypixel's server can
     *  briefly grant/echo the item into the cursor as click feedback no matter how the click was sent -
     *  nothing about preventing it client-side actually works. Reacts instead: the instant a carried
     *  item is detected while Custom GUI is showing, clears it the same real way clicking outside any
     *  inventory slot does ({@code ContainerInput.PICKUP} at slot -999, well-established vanilla
     *  behavior) - called every frame from {@link #refreshState()}, fast enough it can't be seen. */
    private static void maybeClearAccidentalCarriedItem(ContainerScreen screen) {
        if (!isCustomGuiActive()) {
            wasHoldingCarriedItem = false;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        ItemStack carried = screen.getMenu().getCarried();
        boolean holdingNow = carried != null && !carried.isEmpty();
        if (holdingNow && !wasHoldingCarriedItem && client.player != null && client.gameMode != null) {
            // Mod-wide one-interaction-per-tick gate. Returning WITHOUT updating wasHoldingCarriedItem is
            // the point: the carried item is still there next frame, so the clear is simply re-attempted
            // until the gate lets it through rather than being marked as done and never sent.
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
        // Hover Terminals shares every one of this method's real reset points (new terminal, quick
        // reopen, tracking ended) - a dwell must never survive the terminal it was started in.
        HoverTerminalFeature.reset();
        HoldToClickFeature.reset();
        HumanClickOrder.resetClicks();
        lastAutoSlot = -1;
        stickySlot = -1;
    }

    /** Auto Terminals - real auto-clicking, cheat build only (see {@link TerminalSolverConfig
     *  #isAutoTerminalsEnabled}). Melody is handled completely separately ({@link #tickMelodyAutoClick})
     *  since it has no solved/correct set at all, unlike the other 5 types which all funnel through the
     *  same {@link #currentHighlights} this class already computes every frame for highlighting - Auto
     *  Terminals just additionally SENDS a real click for whichever slot that highlight says is next,
     *  instead of only drawing it. Ported from the AutoTerminal (decompiled 2026-09-09):
     *  same {@code ContainerInput.CLONE} no-op click every other type uses, same real left/right
     *  {@code PICKUP} click Rubix specifically needs.
     *  <p>Scheduling (2026-09-14, "really delayed even at max speed" fix): the rolled Min/Max delay is the
     *  minimum gap between SENDS (whose delay also runs from its last click); each
     *  sent click then stays in {@link #pendingClicks} until the server's response is actually observed
     *  on its slot. Order-free types (Panes, Select, Starts With, Rubix - every Rubix pane cycles
     *  independently per-slot RubixTerminal#predict) simply pick another
     *  highlighted, non-pending slot meanwhile, so their cadence is the configured delay, not ping.
     *  Numbers (strict click order - the NumberTerminal only accepts {@code solution.first})
     *  waits for its one in-order slot to confirm, so the confirm itself releases the next click: cadence
     *  is max(delay, ping), never delay + a guard stall. A click still unconfirmed after
     *  {@link #retryTimeoutMs} is re-sent. Deliberately still doesn't port the optimistic
     *  predict-and-click-the-next-number-before-confirm for Numbers - a dropped click would make every
     *  later click out of order. */
    private static void tickAutoClick(ContainerScreen screen, TerminalType type, List<ItemStack> items) {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        if (!cfg.isAutoTerminalsEnabled()) return;
        // First Click Delay (2026-11-03): the owner's wait REPLACES the fixed 500 ms settle for Auto Terminals' first click
        // (still timed from stabilizedAtMs, which a container-id or screen change re-arms, so a double-open is re-stabilized).
        if (!(type == TerminalType.MELODY && cfg.isNoFirstClickDelayMelody())
                && System.currentTimeMillis() - stabilizedAtMs < cfg.getFirstClickDelayMs()) {
            // Round 31 - see stabilizedAtMs's own doc. Lets a freshly-opened terminal's real double-open
            // finish before this class ever attempts its first click against it. Stream Safe's hand already sets off
            // meanwhile (killer560, 2026-11-01: "The first click is really slow"): it used to start its reaction and move
            // only once this window had passed, so the first click came a whole reaction plus a move after it.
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
            // See #invokeSlotClicked - the shared click path itself is broken for this terminal, so every
            // further attempt would throw in exactly the same place. Standing down clicks LESS, never
            // more, and never blind.
            return;
        }
        if (currentHighlights.isEmpty()) return;
        if (cfg.isBurstMode()) {
            tickBurstMode(screen, type, items, cfg);
            return;
        }
        if (cfg.isAutoStreamSafe()) {
            // Stream Safe (2026-10-27): the human cursor is the clock; the Min/Max delays do not apply.
            tickHumanAutoClick(screen, type, items, cfg);
            return;
        }
        long now = System.currentTimeMillis();
        long retryTimeout = retryTimeoutMs(cfg);
        if (cfg.isBurstFinish()) {
            int left = clicksLeft(type, items);
            // Clicks still in flight count as done here: a single click sent while others await their answer would take
            // the board below the burst size, and the burst then came out short (7 of 8, 1112-term-burst-size-8-sametick).
            int inFlight = 0;
            for (PendingClick p : pendingClicks.values()) {
                if (now - p.sentAtMs() < retryTimeout && currentHighlights.containsKey(p.slot())) inFlight++;
            }
            if (left > 0 && left - inFlight <= cfg.getBurstSize()) {
                // At the burst size every click left goes in ONE tick, the moment the server has answered the clicks before
                // it (not after the per-click delay): a pane already clicked is never clicked again, and a click the server
                // dropped is overdue after the retry timeout and simply goes out again in the next burst.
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
            // A slot that still needs clicks (a Rubix pane needing 2) is finished before anything else: wait for the
            // server's answer to its last click, then click it again (killer560, 2026-10-27).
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
            // Every clickable highlight is still awaiting its server confirm (for Numbers: its one
            // in-order slot is). Only an overdue one gets re-sent - the oldest, if several are.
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
        // Mod-wide one-interaction-per-tick gate. tickAutoClick runs per RENDER FRAME (see refreshState), so
        // without this a 200+ FPS client could send several clicks inside one client tick once the rolled
        // delay is short. Checked after the target is picked but before ANY state moves - the rolled delay
        // (nextAutoClickAllowedAtMs) and the pendingClicks entry - so a denied
        // frame costs nothing and the identical target is simply re-picked next frame.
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
            // The click never actually left - drop the pending entry just recorded for it so the retry
            // loop does not spend #retryTimeoutMs waiting on a confirm for a click nobody made.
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

    /** Another mod refused a click on {@code slot}. One such solver never lets a Rubix pane at the board's most common
     *  color move, so a pane of a color that outnumbers our committed target switches the target to that color: with
     *  nine panes no other target can finish under that rule (zeeks-simterm-1120). */
    private static void noteRefused(TerminalType type, List<ItemStack> items, int slot, long now) {
        refusedAtMs.put(slot, now);
        // Only a refusal no timing gate explains: past the opening window (first-click protection) and over 150 ms after
        // the last click that went out (a gate that holds the tick after a click). Odin's solver keeps our own target.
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

    /** Stall net (termplus-1112): no click out for 2.5 s while clicks remain drops the pacing and pending state, so the next
     *  frame re-solves the board as it is now and clicks again (a reply the server never sent). Not for Melody (owner's 11-23
     *  F7 log: 8 false "pacing dropped" lines): it waits on the moving pane, up to a whole 8-step bounce (~4 s), and a missed
     *  or ignored click is found from the pane itself ({@link #tickMelodyAutoClick}), so nothing there can be re-solved. */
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
    /** {@link com.killer560.hub.autoroutes.RouteExecutor#tickEndsSent} at the last auto click. ActionGate's tick starts at
     *  START_CLIENT_TICK, but the server reads a tick as the packets between two tick-end packets, and the frames drawn after
     *  a tick's end packet still count as that ActionGate tick: a click there and a click (or a burst) in the next tick would
     *  share one server tick (termship-1115, a 5-burst went out as 7 clicks in one tick with his own click). */
    private static int clickWireTick = Integer.MIN_VALUE;

    private static boolean clickedThisWireTick() {
        return com.killer560.hub.autoroutes.RouteExecutor.tickEndsSent() == clickWireTick;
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

    /** Mode: Burst (termburstonly-1116): no single paced click. Once the board is loaded and solved, a burst of up to Max Clicks
     *  Per Burst goes out in one wire tick, Delay Between Bursts after the last (0 = the next tick). Order-free types (Panes,
     *  Select, Starts With, Rubix) leave the slots still awaiting an answer to the next burst; Numbers waits for every answer,
     *  since a lost click would make the rest out of order. An answer overdue past the retry timeout goes out again. */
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
        // At least 75 ms (1.5 server ticks) even at delay 0: a lagging client runs catch-up ticks under 50 ms apart, and a server tick that ran late took two bursts 50 ms apart, and the server then took
        // two bursts in one of its ticks (Panes at 5 arrived as 9 in one server tick, testkit 1116-term-bmode-panes-5).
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

    /**
     * Stream Safe Auto Terminals (killer560, 2026-10-27). {@link HumanClickOrder} picks the slot the way a person would
     * (always among valid, unanswered highlights, so any order it makes is a valid solve), the {@link FakeCursor} travels
     * there with a human hand, and the click goes out only when it has arrived and pressed. Everything else is Auto
     * Terminals' own: the single-slot correctness check, one click a tick through ActionGate, the pending set (a slot with
     * an unanswered click is not clicked again until the answer or the retry timeout).
     */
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

    /** Public - {@link com.killer560.hub.termism.TermismPracticeScreen} reuses this (2026-09-09, per
     *  killer560's "also make it work in termism" request) to drive auto-clicking against its own
     *  locally-computed {@link #solve} result, the same way it already reuses {@link #solve} itself for
     *  its Custom GUI overlay. */
    public record AutoClickTarget(int slot, int button, ContainerInput clickType) {
    }

    /** @return which highlighted slot to click next, and how - Numbers must always be the current
     *  primary (lowest-count, next-in-order) entry specifically, never the muted "following"
     *  preview tier; every other type has no ordering constraint, so any highlighted entry is fine.
     *  Rubix additionally needs the real signed click direction its own label already encodes (see
     *  {@link #solveRubix}) - reused here rather than re-deriving it, the same "-" prefix check
     *  {@link #handleCustomGuiClick} already uses for its own manual-click redirect. Public and
     *  parameterized (rather than reading {@link #currentHighlights} directly) so Termism can pass its
     *  own board's highlights through the identical decision logic - Termism's local clicks apply
     *  instantly (nothing is ever awaiting a server confirm), so it keeps using this no-exclusion form. */
    public static AutoClickTarget pickAutoClickTarget(TerminalType type, Map<Integer, SlotHighlight> highlights) {
        return pickAutoClickTarget(type, highlights, Set.of());
    }

    /** Real bug found and fixed (2026-09-14, "auto terms really delayed even at max speed"): Panes/
     *  Select/Starts With/Rubix used to always return the FIRST highlight - nearly always the slot just
     *  clicked, which stays highlighted until the server's response lands - so the re-click guard capped
     *  every one of them at ping even with other free slots on the board. {@code awaitingConfirm} slots
     *  (see {@link #pendingClicks}) are now skipped for every order-free type. Numbers keeps its strict
     *  order: if its one in-order primary slot is awaiting confirm, returns null (wait) rather than
     *  ever jumping ahead to the next number.
     *  @return null if nothing is clickable right now (no valid highlight, or all of them excluded). */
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

    /** Sends one real click for {@code slot} the same way {@link #handleCustomGuiClick} already does for
     *  a real mouse click landing on a Custom GUI cell - reusing {@link SlotClickInvoker} rather than
     *  {@code MultiPlayerGameMode.handleContainerInput} directly keeps this on the exact same real code
     *  path a genuine click already takes (sound effects, carried-item bookkeeping included), regardless
     *  of whether Custom GUI mode happens to be on right now. */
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
        clickWireTick = com.killer560.hub.autoroutes.RouteExecutor.tickEndsSent();
        if (clickType == ContainerInput.PICKUP) {
            // Same real-click carried-item flash Rubix's own manual click path already guards against
            // (see #handleCustomGuiClick's matching comment) - a real PICKUP predicts the pickup locally
            // and synchronously as part of the call above, before any server round-trip.
            screen.getMenu().setCarried(ItemStack.EMPTY);
        }
        return true;
    }

    /** Crash fixed 2026-09-20, from killer560's log (15:39:52, on the first auto-click of a "Select all the
     *  LIGHT BLUE items!" terminal): {@code slotClicked} is deliberately the real, shared click path (see
     *  {@link #sendTerminalClick} for why), which means it also runs every OTHER installed mod's slot-click
     *  mixins - and one of them threw, taking the whole game down from inside this mod's own call.
     *  <p>
     *  Root cause, traced through the 26.1.2 jars: the {@code ColorTerminal#onClickSlot}
     *  dereferences a {@code targetColor} that its own {@code isEnabled()} nulls every time the screen
     *  opens and that only ever gets filled in again from {@code ContainerSolverManager#onExtract} - which
     *  the reference injects at the HEAD of {@code AbstractContainerScreen#extractTooltip}, the exact method
     *  {@link com.killer560.hub.terminals.mixin.TerminalSolverSlotMixin} cancels at HEAD while Custom GUI
     *  is showing. Whichever HEAD handler runs first wins; when this mod's does, the solver stays
     *  half-initialized for the whole terminal and the first click into it NPEs. Nothing on this side can
     *  fill in another mod's field, and a real mouse click reaches the same code, so the fix is to make the
     *  click path non-fatal: report it, treat the click as never sent, and let the caller stand down.
     *  @return whether the click actually reached the server. */
    static boolean invokeSlotClicked(AbstractContainerScreen<?> screen, Slot slot, int button, ContainerInput clickType) {
        try {
            int sentBefore = containerInputs;
            ((SlotClickInvoker) (Object) screen).killer560smod$slotClicked(slot, slot.index, button, clickType);
            if (containerInputs == sentBefore) {
                // Another mod's terminal solver canceled it at slotClicked: nothing went out, so the caller tries again after
                // its normal delay instead of waiting the retry timeout for an answer to a click never sent.
                swallowedClicks++;
                return false;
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

    /** Melody's real-time auto-click - NOT driven by {@link #currentHighlights}/{@link #solve} at all
     *  (Melody has no solved/correct set - see that method's own doc). Ported from the
     *  {@code MelodyTerminal#onSlotUpdate}/{@code AutoTerminal}'s Melody-specific click logic (both
     *  decompiled 2026-09-09), adapted from their per-slot-update-PACKET trigger onto this class's own
     *  per-FRAME full-rescan model: every frame, finds whichever slot currently holds the real moving
     *  lime-pane indicator and whichever slot holds the real target-marker pane (there's always at most
     *  one of each on a real board) and derives:
     *  <ul>
     *  <li>{@code buttonRow} - which button row the indicator is currently on: the index into
     *  {@link #melodyButtons} of the button sharing the lime slot's chest row (0-3 on the old 4-row board, 0-2
     *  on the 2026-10-06 3-row one; was {@code limeSlot/9 - 1}, which assumed four rows from chest row 1).
     *  <li>{@code current} - the indicator's column position within that row ({@code limeSlot%9 - 1}).
     *  <li>{@code correct} - the target column ({@code targetSlot - 1}), kept from the last frame a
     *  target pane was actually found if it isn't visible this exact frame.
     *  </ul>
     *  When {@code current == correct}, the real clickable button for that row (the terracotta found on the
     *  board; 16/25/34/43 on the old layout) is clicked - guarded against re-firing
     *  for the same row twice in a row (matching the {@code lastClickedSlot} + 250ms cooldown
     *  pair) since a real match can stay true for several consecutive frames before the indicator moves
     *  on. See {@link #queueMelodyLookaheadClicks} for the optional "click ahead" burst on top of this.
     *  <p>Real bug found and fixed (2026-09-09, round 28) per killer560's "still isnt clicking in melody"
     *  report: the target-marker scan used to check ONLY {@code McItems.MAGENTA_STAINED_GLASS_PANE}. But
     *  this class's OWN Melody rendering code ({@link #isMelodyEndpointColor}, round 14) already
     *  discovered from a real screenshot that a real board's marker pane can be either MAGENTA or
     *  PURPLE - "close enough to purple to read as the same color... but is really MAGENTA, a distinct
     *  DyeColor." A board using purple made {@code magentaSlot} stay null forever, so {@code correct}
     *  never initialized and Melody never clicked at all for that whole run - matching the intermittent
     *  "sometimes works, a lot of the time doesn't" pattern exactly. Now reuses the same proven
     *  {@link #paneDyeColor}/{@link #isMelodyEndpointColor} classification the rendering path already
     *  relies on, instead of a separate, narrower Item check. */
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
        // Real bug found and fixed (2026-09-09, round 29), confirmed from a real log: currentColumn is
        // correctly reduced to a same-row column via `% 9`, but this line used to be `targetSlot - 1`
        // with NO modulo - an absolute slot index across the whole (up to 54-slot) board, not a column.
        // The two could only ever match by pure coincidence (row 0's absolute slots 0-8 happen to already
        // be small numbers), which is exactly why only row 0 ever fired a click and every other row's
        // comparison was comparing a real column (0-7) against a nonsense number like 48 or 49.
        if (targetSlot != null) {
            melodyCorrectColumn = targetSlot % 9 - 1;
        }
        if (limeSlot != null) {
            // The button row whose chest row holds the lime pane - an index into melodyButtons, so a 3-row board
            // (2026-10-06 update) and a 4-row one both map without assuming the band starts at chest row 1.
            melodyButtonRow = melodyButtonIndexForChestRow(limeSlot / 9);
            melodyCurrentColumn = limeSlot % 9 - 1;
            if (limeSlot != melodyPaneSlot) {
                // When the pane moved: some time after the previous scan of the board, so the EARLIEST it can have been
                // is taken - after a frame hitch the step may be most of the hitch old (testkit 292 on a loaded 26.3
                // client: a step seen 144 ms "ago" that the server had made over 500 ms before the click arrived).
                long seenAt = prevScan > 0 && scanAt - prevScan < 3000 ? prevScan + 1 : scanAt;
                if (melodyPaneSlot < 0) {
                    // The board's first position has stood since the server opened it, not since this scan, which comes only
                    // after the board settled and the First Click Delay ran (melody-edges-missed-1126c: every wrong click of
                    // lanes 0122 and 0314 landed just after a board's FIRST step, the client sure the pane had just come and
                    // chaining rows onto a stay that was nearly over): it is at least as old as the open's arrival.
                    // The stay's clock runs from there across row changes, as from a seen step; until 1126c it ran from each
                    // row's own first scan before a step was seen, so the next rows read "pane there 2 ms" (lanes 0122/0314).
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
            // Nothing to time yet: the Stream Safe hand still goes straight to the button side (the first row's button),
            // so it is there before the first match (killer560, 2026-11-01: "It shouldnt get there fast enough to click
            // the first button").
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
            // The pane is still on this row and has moved since the click: the server never took it (the click landed
            // after the pane moved on, or was lost). The row is due again.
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
            // Its burst gambled on this click: drop it. Left queued, the next row's entry kept the Stream Safe hand on
            // that row's button every frame, so this row's live match never found the hand ready (testkit 292, 1126c:
            // a first-board click missed and the board then sat 60 s untouched).
            melodyLookaheadDropped += scheduledMelodyClicks.size();
            scheduledMelodyClicks.clear();
        }
        fireDueMelodyLookaheadClicks(screen, buttonRow);
        if (scheduledMelodyClicks.isEmpty()) {
            // Fake Cursor rests on the row being played, ready for its match: straight there, whether the row is due
            // or not (2026-11-01).
            FakeCursor.aimQuick(screen, melodyButtons[buttonRow]);
        }
        if (!melodyCurrentColumn.equals(melodyCorrectColumn)) return;
        for (ScheduledMelodyClick queued : scheduledMelodyClicks) {
            if (queued.row() == buttonRow) {
                // A lookahead click for this row is already on its way (due within a tick or two): clicking it live too
                // would click the row twice.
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
            // TOO LATE IN THE PANE'S STAY (2026-11-02, ship gate 1102k "34=2"). The click is judged where the SERVER's
            // pane is when it arrives: it has stood there a one-way trip longer than this client has seen it, and the
            // click needs another one-way trip. A click sent late in the stay (the Stream Safe hand pressing, a slow
            // frame) arrived after the pane had stepped on: a wrong click, then the row clicked again on the next pass.
            // Let this pass go; the pane comes back.
            if (melodyLateSkippedSlot != melodyPaneSlot) {
                melodyLateSkippedSlot = melodyPaneSlot;
                melodyLateSkips++;
                LOGGER.info("[Melody] row {} match let go: the pane has stood {} ms of a {} ms step, ping {} ms - too late"
                        + " for the click to reach it", buttonRow, age, step, rtt);
            }
            return;
        }
        // Mod-wide one-interaction-per-tick gate, before the same-row guard fields move. A denied frame must
        // not arm the 250ms guard, or the live match would be swallowed for a click that never happened.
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

    /** Per killer560's explicit request (2026-09-09): "a configurable amount of first row clicks...
     *  0-4 max" - a real match at {@code matchedRow} gambles that the SAME column stays correct for
     *  however many more rows get queued, clicking them ahead of time instead of waiting for the
     *  indicator to actually reach each one. Mirrors the scheduled per-row delay (~1
     *  tick/50ms further out per additional row) - re-validated against the terminal still being the
     *  current Melody handler right before each one actually fires (see
     *  {@link #fireDueMelodyLookaheadClicks}), since the real board can close or change mid-burst.
     *  <p>Per killer560's explicit "add a skip on edges or skip on all section" request (2026-09-10), and his answer of
     *  2026-11-02 ("EDGES means only the first and last slot"): {@link TerminalSolverConfig.MelodySkipMode#EDGES}
     *  (default) allows this burst only when the matched target is the FIRST or LAST slot of the track
     *  ({@code matchedColumn} {@value #MELODY_FIRST_TRACK_COLUMN} or {@value #MELODY_LAST_TRACK_COLUMN}), whatever the
     *  lookahead, and then clicks {@link TerminalSolverConfig#getMelodyLookaheadClicks} extra rows; a match on any
     *  of the three middle slots just clicks live, one row at a time, no burst. Until 2026-11-02 EDGES meant the first
     *  or last ROW, so on the 3-row board a row-1 match with lookahead 2 clicked the whole board whatever the slot.
     *  {@link TerminalSolverConfig.MelodySkipMode#ALL} fires from a match at ANY row and slot and - per killer560's
     *  explicit "click through the whole row anytime it gets a proper click" - ignores the lookahead count entirely,
     *  bursting every remaining row down to the last one. */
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
        // Lookahead N = the proper click plus N more rows (2026-10-26), so N is the extra row count itself.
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

    /** One log line per distinct reason a live match on {@code row} was not clicked, per pane position (a pane on target
     *  held for a whole pass used to leave nothing in the log: melody-edges-missed-1126d). {@code why} is a constant;
     *  {@code detail} null = the action gate's last denial. Nothing is built unless a line is written. */
    private static void melodyHeld(int row, String why, Object detail) {
        if (melodyHeldSlot == melodyPaneSlot && melodyHeldRow == row && melodyHeldWhy == why) return;
        melodyHeldSlot = melodyPaneSlot;
        melodyHeldRow = row;
        melodyHeldWhy = why;
        LOGGER.info("[Melody] row {} on target at column {} not clicked: {} {}", row, melodyCurrentColumn, why,
                detail != null ? detail : ActionGate.lastDenial(ActionGate.Actor.TERMINAL_SOLVER));
    }

    /** How long the server's pane has stood where it is: since the last step seen, or for the board's first position since
     *  the board opened (a row change keeping the column is not a step, so the clock runs on across it - Hx keeps both).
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
     *  click sent now still reaches it there. A row the board does not show active yet is clicked EARLY (the edge skip,
     *  melody-edge-skip-1128): Hypixel starts the next row at the click and only draws it at the pane's next step, so an
     *  early click is taken when that row's target is the same column (his logs 11-10..19 and his own play; the three
     *  first-column rows of 11-28 took 8.25 s without it). A row already shown is clicked only with the pane on ITS target.
     *  Runs after the frame's scan; {@code shownRow} is the row the board shows now. */
    private static void fireDueMelodyLookaheadClicks(ContainerScreen screen, int shownRow) {
        long now = System.currentTimeMillis();
        while (!scheduledMelodyClicks.isEmpty()) {
            ScheduledMelodyClick due = scheduledMelodyClicks.peekFirst();
            if (currentType != TerminalType.MELODY || due.row() < shownRow || due.row() >= melodyButtons.length
                    || (melodyRowsClicked & (1 << due.row())) != 0) {
                // Not an interaction, just housekeeping - drop it without asking the gate for a slot.
                scheduledMelodyClicks.pollFirst();
                continue;
            }
            FakeCursor.aimQuick(screen, melodyButtons[due.row()]);
            boolean early = due.row() > shownRow;
            // An early click only follows a click on the row before it; the hand must be on the button either way.
            if (early && (melodyRowsClicked & (1 << (due.row() - 1))) == 0 || !FakeCursor.ready(melodyButtons[due.row()])) break;
            if (melodyTooLate(now) || melodyCurrentColumn == null || !melodyCurrentColumn.equals(melodyCorrectColumn)) {
                // The gamble only wins while the server's pane is still on the target column (and the column is the one
                // the client sees now: a pane already seen stepping off it has lost the gamble, 2026-11-02 loop 3): a lookahead click that
                // arrives after it stepped is a sure wrong click (testkit 292: the Stream Safe hand reached row 3's
                // button after the step, and the row was then clicked again live). Drop the rest of the burst; live
                // play takes those rows.
                LOGGER.info("[Melody] lookahead burst dropped at row {}: the pane is at column {} (target {}), stood {} ms"
                        + " of a {} ms step - it would not reach the target", due.row(), melodyCurrentColumn,
                        melodyCorrectColumn, melodyPaneAge(now), melodyStepMs());
                melodyLookaheadDropped += scheduledMelodyClicks.size();
                scheduledMelodyClicks.clear();
                break;
            }
            // Mod-wide one-interaction-per-tick gate. This drain used to send EVERY click whose scheduled
            // time had passed in a single pass - the one place in this class that could put several
            // interactions in one tick by design. The entry is only removed from the queue once the gate has
            // accepted it, so a denial leaves the whole burst queued and it resumes on a later tick; and
            // after a successful send we break, so this fires at most one click per call.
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
            break; // one interaction per call - anything else still due fires on a later tick
        }
    }

    /** @return whether real mouse/keyboard input to the terminal screen should be swallowed right now -
     *  per killer560's explicit "add a toggle on by default" (2026-09-09), same real risk
     *  ExperimentsFeature's own Block Input protects against: a stray manual click/keypress landing
     *  mid-auto-click could otherwise fight the bot (e.g. a manual Rubix click in the wrong direction
     *  undoing an auto-click's own progress). Only ever true while Auto Terminals is actually clicking
     *  for the current type - never blocks input for a type that's only being highlighted, not clicked. */
    public static boolean shouldBlockInput() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return currentType != null && cfg.isAutoTerminalsEnabled() && cfg.isBlockInputWhileAutoClicking()
                && isAutoTypeEnabled(currentType, cfg);
    }

    /** @return whether the given real slot index should be hidden right now - true for every type,
     *  Melody included, while Custom GUI mode is showing (each type either draws a full replacement
     *  panel of its own, or - for Melody - a plain redraw of the real terminal items, per killer560's
     *  "follow a similar track to the other one... hide the normal screen and redraw it entirely"
     *  request, 2026-09-09 round 6, which folded Melody into the same unified treatment). */
    public static boolean shouldHideSlot(int slotIndex) { return isCustomGuiActive(); }

    /** @return whether the vanilla background texture and title/"Inventory" labels should be hidden -
     *  same as {@link #shouldHideSlot}, unconditionally true for every type while Custom GUI is on. */
    public static boolean shouldHideBackgroundAndLabels() { return isCustomGuiActive(); }

    /** @return whether Custom GUI mode should currently be showing (feature + that toggle both on,
     *  and a covered terminal is actually open right now). */
    public static boolean isCustomGuiActive() {
        TerminalSolverConfig cfg = TerminalSolverConfig.getInstance();
        return solverShows() && cfg.isCustomGuiEnabled();
    }

    public static void renderOverlay(GuiGraphicsExtractor graphics) {
        melodyDrawnMovingSlot = -1;
        if (currentType == null) return;
        if (!(McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?> screen)) return;
        if (!isCustomGuiActive()) {
            // Melody has nothing to show outside Custom GUI mode - no solving logic means no
            // vanilla-overlay outlines to draw either.
            if (currentType != TerminalType.MELODY && !currentHighlights.isEmpty() && solverShows()) {
                renderVanillaHighlights(graphics, screen);
            }
            return;
        }
        if (withinOpenGracePeriod()) return;
        if (currentType == TerminalType.MELODY) {
            renderMelodyCustomGui(graphics, screen);
        } else {
            // Per killer560's "rubix is still flashing on the last item" report (2026-09-09, round 15) -
            // this used to skip drawing entirely once currentHighlights went empty (the last correct
            // click leaves nothing left to highlight), so the whole panel would abruptly vanish back to
            // the hidden/blank real background for whatever's left of the moment before Hypixel closes
            // the solved terminal - reading as a flash. Now always draws the panel itself (background +
            // border), just with zero highlighted cells when there's nothing left to click, so something
            // stays on screen continuously instead of a sudden gap.
            renderCustomGui(graphics, screen);
        }
    }

    /** @return whether this terminal's data hasn't stabilized yet (see {@link #hasStabilizedOnce}'s own
     *  doc) - Custom GUI deliberately shows nothing at all until it has. */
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

    /** Melody has no solving logic - nothing here is marked correct/incorrect - so this just redraws
     *  every real terminal-grid item, bare (no fill/outline decoration), in the same bigger decluttered
     *  panel style every other type's Custom GUI mode already uses. Per killer560's "follow a similar
     *  track to the other one... hide the normal screen and just redraw it entirely" request
     *  (2026-09-09, round 6) - folds Melody into the same unified hide-and-redraw treatment instead of
     *  the narrower "just hide inventory" special case round 5 had. */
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

    /** @return whether the given real item is one of Melody's actual clickable buttons, as opposed to a
     *  black filler/background pane - same "not a black filler pane" rule every other type already uses
     *  to skip decorative background slots (see {@link #solveSelect}), reused here so Melody's rendered
     *  cells and clickable cells always agree on what counts as a real button. */
    private static boolean isMelodyButtonSlot(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() != McItems.BLACK_STAINED_GLASS_PANE;
    }

    /** The slot the Custom GUI last drew as Melody's moving piece, or -1 when the last frame drew none. Read by the
     *  testkit (218-menu-term-melody-jump) to tell "drawn" from "computed"; nothing in the mod reads it. */
    static int melodyDrawnMovingSlot = -1;

    /** @return the slot of Melody's moving piece - the lime pane on the row being played - or -1 if the board
     *  shows none. Recomputed from the slots every frame, never from a previous frame, so a board that jumps
     *  several rows between two frames (another mod's auto terminal skipping rows), a whole-window resend, or a
     *  reopen under a new container id is drawn correctly on the very next frame.
     *  <p>Real bug found and fixed (2026-10-05), killer560: "if melody is clicked where it gets a large skip it
     *  no longer draws the moving square". This used to color by DyeColor: the one pane color appearing
     *  EXACTLY ONCE on the board was "the mover". Any board holding a second lime pane - a finished row keeping
     *  its marker, which is why the MelodyHandler takes the LAST lime pane and the LAST lime terracotta
     *  (indexOfLast, javap the reference 0.3.1) - has no singleton color, so nothing was drawn as moving until the
     *  terminal closed. The piece is now found by position the way other implementations find it: the row being
     *  played is the last row whose button (slot 16/25/34/43) is lime terracotta, and its lime pane is the
     *  piece; with no lit button, the last lime pane on the board. Only that one slot is colored as moving, so
     *  the round-10 "whole board renders as the mover" failure cannot come back either. */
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

    /** Per killer560's exact per-role coloring request, from his own read of a real screenshot - not
     *  confirmed against a decompiled handler, just his own direct observation of the real board. Round 9
     *  (2026-09-09) first split the board into 4 shades; round 10 tied the endpoint and moving-piece
     *  colors together and lightened the track base; round 10.1 fixed the "whole board renders as the
     *  mover" bug that round 10 exposed (2026-10-05: see {@link #findMelodyMovingSlot});
     *  round 12 tied the buttons to the endpoint/mover color too (they're the actually-important part) and
     *  lightened the track base further:
     *  <ul>
     *  <li>The two purple pieces (fixed track endpoints) -&gt; same color as the panel border.
     *  <li>The "moving piece" (see {@link #findMelodyMovingSlot}) -&gt; its own color, MELODY_MOVING.
     *  <li>The real buttons you click (not a stained glass pane at all - a full block item, distinct from
     *      the flat track panes in the original screenshot) -&gt; same color as the endpoints/mover too.
     *  <li>Everything else (the static track base) -&gt; a light orange.
     *  </ul> */
    private static int melodySlotColor(ItemStack stack, boolean moving) {
        DyeColor pane = paneDyeColor(stack);
        if (pane == null) return color(TerminalSolverConfig.OverlayColor.MELODY_BUTTON);
        if (isMelodyEndpointColor(pane)) return color(TerminalSolverConfig.OverlayColor.MELODY_ENDPOINT);
        if (moving) return color(TerminalSolverConfig.OverlayColor.MELODY_MOVING);
        return color(TerminalSolverConfig.OverlayColor.MELODY_TRACK);
    }

    // Real bug found and fixed (2026-09-09, round 14), per killer560's screenshot comparison against a
    // real vanilla Melody board: the longest column's two tip/endpoint panes weren't getting colored at
    // all, staying the plain track-base shade. Round 9's "the two purple pieces" read was checking only
    // DyeColor.PURPLE - Hypixel's actual endpoint pane is close enough to purple to read as the same
    // color in a screenshot but is really MAGENTA, a distinct DyeColor. Treating both as the endpoint
    // color covers whichever one a given board actually uses without needing to guess further.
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
            if (highlight == null) continue;
            int x0 = left + slot.x;
            int y0 = top + slot.y;
            graphics.outline(x0 - inflate, y0 - inflate, SLOT_SIZE + inflate * 2, SLOT_SIZE + inflate * 2, highlight.color());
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

    /** Custom GUI mode: a big, standalone panel showing ONLY the slots actually in the solution -
     *  "the buttons i have to press are the only things I see in the gui", per killer560's explicit
     *  request (2026-09-09) - laid out at each item's real row/column within the terminal's own 9-wide
     *  grid (every Hypixel chest-style container is 9 columns wide) so the spatial layout still makes
     *  sense, just with every irrelevant slot skipped entirely and everything scaled up via the same
     *  Scale setting the vanilla-overlay mode already uses. The real slots are hidden elsewhere (see
     *  {@code TerminalSolverSlotMixin}) - clicking a cell here redirects to the real underlying slot by
     *  index via {@link SlotClickInvoker}, the same trick Storage Overlay's own custom grid uses. */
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

            // Per killer560's per-type style requests (2026-09-09) - every type is now a flat colored
            // box (no real item icon, no outline) except Rubix, which also centers its click-count text.
            graphics.fill(x0, y0, x0 + SLOT_SIZE, y0 + SLOT_SIZE, highlight.color());
            if (currentType == TerminalType.RUBIX && highlight.label() != null) {
                // Per killer560's "please remove that text shadow" report (2026-09-09, round 14) -
                // #centeredText has no shadow-off overload, so this centers the text by hand instead
                // using the plain #text overload's own explicit shadow=false parameter. Round 15's "the
                // numbers are now off center a little high and left" follow-up - this formula is actually
                // identical to #centeredText's own internal one (confirmed via decompile), so the shadow
                // itself was likely visually masking the same small offset before; nudged down/right a
                // touch since removing the shadow made it more noticeable.
                Font font = Minecraft.getInstance().font;
                int textY = y0 + (SLOT_SIZE - font.lineHeight) / 2 + 1;
                int textX = x0 + SLOT_SIZE / 2 - Math.round(font.width(highlight.label()) / 2f) + 1;
                graphics.text(font, highlight.label(), textX, textY,
                        color(TerminalSolverConfig.OverlayColor.RUBIX_COUNT_TEXT), false);
            }
        }
        graphics.pose().popMatrix();
    }

    /** @return whether the click was consumed - Custom GUI mode swallows every click while it's
     *  showing (redirecting the ones that land on a real cell, discarding the rest), since the real
     *  slots underneath are hidden and shouldn't be reachable by an unrelated click landing on empty
     *  panel background. */
    public static boolean handleCustomGuiClick(AbstractContainerScreen<?> screen, double mouseX, double mouseY, int button) {
        if (!isCustomGuiActive()) return false;
        if (withinOpenGracePeriod()) {
            // Nothing is even drawn yet (see #renderOverlay) - still swallow the click rather than let
            // it fall through to the hidden real slots underneath.
            return true;
        }
        // Clicks landing outside the (now cropped-to-content) panel grid have nothing to redirect to -
        // still consumed below, same as a click on empty panel padding always was.
        int slotIndex = customGuiSlotAt(screen, mouseX, mouseY);
        if (slotIndex < 0) return true;

        List<Slot> slots = screen.getMenu().slots;
        // Melody has no solved/correct set to check against - any real button cell is fair game (matches
        // #isMelodyButtonSlot, the same "not black filler" rule its own rendering already uses so
        // clickable and rendered cells never disagree).
        boolean validCell = currentType == TerminalType.MELODY
                ? slotIndex < currentTerminalSlotCount && slotIndex < slots.size() && isMelodyButtonSlot(slots.get(slotIndex).getItem())
                : currentHighlights.containsKey(slotIndex);
        if (validCell && slotIndex >= 0 && slotIndex < slots.size()) {
            Slot slot = slots.get(slotIndex);
            // Per killer560's "make it so it doesnt pick up panes at all anymore" request (2026-09-09,
            // round 8): every type except Rubix only needs a single undirected "click this slot" signal
            // to register with Hypixel, so CLONE (pick-block) - a genuine no-op for real item movement
            // in survival, same trick ExperimentsFeature's own click redirect already relies on - never
            // actually picks anything up. Rubix is the one real exception: it needs an actual left-vs-
            // right click so Hypixel knows which direction to cycle the pane, so it still sends a real
            // PICKUP with the real button.
            boolean needsRealClick = currentType == TerminalType.RUBIX;
            if (needsRealClick) {
                // Per killer560's "add prevent misclicks" request (2026-09-09, round 16) - a highlighted
                // Rubix cell already tells you which direction to click via its color/label (see
                // #renderCustomGui); clicking it with the OPPOSITE button would otherwise still send a
                // real click that direction, actively undoing progress instead of doing nothing. Swallow
                // a wrong-direction click on an otherwise-valid cell rather than redirecting it - matches
                // this mod's existing click-protection precedent (ExperimentsFeature) of never letting an
                // incorrect action reach the real server.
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
                // Per killer560's "whenever I click in rubix it makes my held item move... please dont
                // make that happen, it is the only term it does that for" report (2026-09-09, round 11):
                // a real PICKUP click predicts the pickup LOCALLY and synchronously as part of the call
                // above (menu.clicked() moves the slot's item into the carried stack itself, before any
                // server round-trip) - #maybeClearAccidentalCarriedItem only caught this reactively on
                // the NEXT frame's refreshState(), a frame too late to stop the visible flash. Clearing
                // it immediately, same call, means the very next render already sees an empty cursor.
                screen.getMenu().setCarried(ItemStack.EMPTY);
            }
        }
        return true;
    }

    /** The Custom GUI panel's own hit-test, extracted verbatim out of {@link #handleCustomGuiClick}
     *  (2026-09-16) so Hover Terminals can ask the same question a real click already asks: which real
     *  terminal-grid slot does the panel cell at these screen coordinates map to? While Custom GUI mode
     *  is on the vanilla slots are hidden and redrawn somewhere else entirely, so
     *  {@code AbstractContainerScreen.hoveredSlot} points at an invisible slot, not at the cell the
     *  player can actually see - this is the only correct hover answer in that mode.
     *  @return the real slot index, or -1 when the panel isn't laid out yet or the point is outside its
     *  (cropped-to-content) grid. */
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

    /** @return how many slots of the open container are the terminal's own grid (i.e. everything before
     *  the player's own inventory rows - see {@link #terminalItems}). Public for Hover Terminals, which
     *  uses it to reject a hover that is really over the player's own inventory: {@code Slot.index} is
     *  the slot's position in {@code menu.slots} (assigned by {@code AbstractContainerMenu.addSlot},
     *  verified via javap), so the grid is exactly indices {@code [0, this)}. */
    public static int getCurrentTerminalSlotCount() { return currentTerminalSlotCount; }

    /** Hover Terminals' dedupe gate. @return true when {@code slot} already has a click in flight that
     *  the server hasn't answered yet - reusing Auto Terminals' own {@link #pendingClicks} set rather
     *  than a second, competing idea of "already clicked", so the two features can never both count a
     *  slot as free. Goes stale after {@link #retryTimeoutMs} so a click the server silently dropped
     *  can't lock a slot out for the rest of the terminal (Auto Terminals re-sends those itself; hover
     *  has no loop of its own, so it just becomes clickable again and the next dwell re-sends it). */
    static boolean isHoverClickBlocked(int slot, long now) {
        PendingClick pending = pendingClicks.get(slot);
        return pending != null && now - pending.sentAtMs() < retryTimeoutMs(TerminalSolverConfig.getInstance());
    }

    /** Records a hover click in the shared {@link #pendingClicks} set, so {@link #checkPendingClicks}
     *  confirms/releases it and feeds the same real latency EMA exactly as if Auto Terminals had sent
     *  it. Must be called immediately BEFORE {@link #sendTerminalClick} so the snapshot is the slot's
     *  pre-click content. */
    static void registerHoverClick(int slot, ItemStack snapshot, long now) {
        PendingClick previous = pendingClicks.get(slot);
        pendingClicks.put(slot, previous == null
                ? new PendingClick(slot, now, now, snapshot, 1)
                : new PendingClick(slot, previous.firstSentAtMs(), now, previous.snapshot(), previous.attempt() + 1));
    }

    /** Melody's live "is a row button correct RIGHT NOW" question, for Hover Terminals - the exact same
     *  real mechanic {@link #tickMelodyAutoClick} runs on (lime indicator slot -> row/column, magenta OR
     *  purple endpoint pane -> target column, real button slots 16/25/34/43), kept here beside it rather
     *  than copied into the hover class so the two can never drift apart. Deliberately keeps its own
     *  last-seen target column: Auto Melody's copy is part of the auto-click state and is only updated
     *  while Auto Terminals is running, which for hover is exactly when this is NOT used.
     *  @return the clay button slot that should be clicked this very frame, or -1. */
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

    /** Per killer560's "if boxes can only spawn in lets say a 2x7 space, then only show the 2x7 space...
     *  i dont need to see the outer border that will never have anything rendered" request (2026-09-09,
     *  round 7) - the panel used to always span the full 9-wide grid regardless of how much of it a
     *  given terminal type actually uses, wasting most of the panel on dead space for types whose real
     *  pattern only occupies a small sub-rectangle. Now crops to the bounding box of every real,
     *  non-filler item slot (same "not a black filler pane" rule {@link #solveSelect} already uses to
     *  skip Select's own background panes) - applies to every type uniformly, Melody included. */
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
            // No real puzzle items found this frame - either a genuinely empty/transient state (e.g. the
            // very first frame or two after opening, before Hypixel's real puzzle data has arrived) or
            // this terminal just doesn't have any right now. Reuse the last real size found instead of
            // guessing (see #lastGoodBounds's own doc for why) - and if there's no previous size to fall
            // back on either (the very first terminal opened this session), return null so the caller
            // just skips drawing for that one frame instead of showing a wrong-size panel that then
            // visibly resizes once real data arrives - killer560's "still a quick load flash... i think
            // is it from before it resizes" report (2026-09-09, round 9) confirmed the old full-grid
            // guess fallback was exactly that residual case.
            return lastGoodBounds;
        }
        GridBounds bounds = new GridBounds(minCol, minRow, maxCol - minCol + 1, maxRow - minRow + 1);
        lastGoodBounds = bounds;
        return bounds;
    }

    // ---- Diagnostics for a terminal the solver cannot read (2026-10-08, "all terminal solvers and auto terminal is
    // broken"). The six titles and the item rules are unchanged in every reference mod's current source, so what
    // changed on Hypixel could not be found offline. These put the evidence in his log, once each, at INFO.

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
            // Has no solving logic of its own - toggling this just turns detection on/off (Custom GUI's
            // hide-inventory treatment, see #shouldHideSlot) - per killer560's "there is no melody toggle
            // in the terminals to solve box" report (2026-09-09, round 11); used to be hardcoded true.
            case MELODY -> cfg.isMelodyEnabled();
        };
    }

    private static List<ItemStack> terminalItems(AbstractContainerMenu menu) {
        List<ItemStack> all = menu.getItems();
        int terminalSlotCount = Math.max(0, all.size() - PLAYER_INVENTORY_SIZE);
        return terminalSlotCount == 0 ? all : all.subList(0, terminalSlotCount);
    }

    /** Public - lets {@code TermismPracticeScreen} feed its own generated practice board through the
     *  exact same solving logic the real terminal uses (per killer560's round-13 "my solver overlay
     *  still isnt happening on it which I want" request), rather than reimplementing an approximation of
     *  it. {@code title} only matters for Starts With/Select (they parse the target letter/color out of
     *  it via each type's own {@link TerminalType#titlePattern()}) - Termism builds a synthetic title
     *  matching that same pattern since it has no real Hypixel container title to read from. */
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

    /** "Click in order!" - same red-pane detection as Panes, but the real order is encoded in each
     *  pane's stack COUNT (not its name/lore) - confirmed via the NumbersHandler. No label of our
     *  own on these - per killer560's report (2026-09-09), vanilla already renders that same count as
     *  a real number in the corner of the item, so our own text just doubled up on top of it.
     *  <p>
     *  Per killer560's follow-up request (2026-09-09, round 4): only ever surfaces the immediate next
     *  click (bright orange) and the one after it (muted orange) - everything else stays completely
     *  unhighlighted, the same "next + following" two-tier reveal Chronomatron/Ultrasequencer's own
     *  Solver Only mode already uses, rather than lighting up every remaining pane's own order at once.
     *  Self-correcting every frame with no extra state: once the real current-lowest pane is clicked,
     *  Hypixel's own server stops it being a red pane, so the freshly re-sorted list naturally advances
     *  on its own.
     *  <p>
     *  Round 11 (2026-09-09): optional 3rd tier, per killer560's "show the one I need to click, the one
     *  after that, then one after that as well" request - a fainter orange again, off by default via
     *  {@link TerminalSolverConfig#isNumbersThreeTierReveal()} since the 2-tier reveal is the one
     *  already confirmed working. */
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
     *  Apple, End Crystal, Bottle o' Enchanting) counts as picked only once it carries enchantments: skipping every
     *  glinting item left a Starts With 'E' board with no highlights at all (killer560 11-13). */
    static boolean selected(ItemStack item) {
        if (!item.hasFoil()) return false;
        return !item.getItem().getDefaultInstance().hasFoil() || item.isEnchanted();
    }

    /** "What starts with: '<letter>'?" - select every item whose (color-code-stripped) name starts
     *  with the given letter, ignoring case. Real items already selected/correct glint (are enchanted)
     *  in Hypixel's own UI - excluded here the same way the StartsWithHandler does, with a Golden
     *  Apple allowlist for the one common item that glints but is still a valid answer. */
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

    /** "Select all the '<color>' items!" - select every item whose name starts with one of that
     *  color's known aliases (Hypixel's real item names don't all literally start with the dye color's
     *  own name - e.g. "Rose" for red, "Cactus" for green - see {@link #SELECT_PREFIXES}), excluding
     *  glinted items and the black filler panes. Highlight color is always the mod's own bright orange
     *  now - a round-4 version briefly used the real target dye's own color instead, but killer560
     *  explicitly asked (round 5, 2026-09-09) for orange regardless of the real target color. */
    private static Map<Integer, SlotHighlight> solveSelect(TerminalType type, String title, List<ItemStack> items) {
        Matcher matcher = type.titlePattern().matcher(title);
        if (!matcher.matches()) return Map.of();
        String colorText = matcher.group(1).trim().toLowerCase(Locale.ROOT);
        DyeColor color = parseSelectColor(colorText);
        // Not getOrDefault: its default is evaluated eagerly, so the one-element List.of was allocated on every
        // call even though SELECT_PREFIXES has an entry for every color that gets here - and refreshState
        // re-solves this every frame a Select terminal is open.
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

    // Hypixel's terminal title says "SILVER" (Minecraft's old wool-color name) for what DyeColor calls
    // LIGHT_GRAY - same special case the TerminalTypes.openHandler handles.
    private static DyeColor parseSelectColor(String lowerCaseText) {
        if (lowerCaseText.equals("silver")) return DyeColor.LIGHT_GRAY;
        try {
            return DyeColor.valueOf(lowerCaseText.replace(' ', '_').toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // Per killer560's "if the rubix gives a pattern and I misclick, dont have it adjust the solver in
    // the sense of trying to find a new pattern, this causes a flash... just have it stay" request
    // (2026-09-09, round 14) - once a target color has been picked for the CURRENT puzzle, every later
    // frame keeps solving toward that exact same target rather than re-running the cheapest-target
    // search from scratch (which a misclick, or just Hypixel's own state syncing mid-solve, could
    // legitimately cause to land on a DIFFERENT target - flashing every remaining pane's color/count to
    // match it). -1 means "no target committed yet" - reset whenever a genuinely new terminal opens (see
    // #refreshState) or a new Termism puzzle generates (see TermismPracticeScreen#resetRubixTarget).
    private static int rubixTargetColorIndex = -1;

    /** "Change all to same color!" - each pane cycles forward one step through
     *  {@link #RUBIX_COLOR_ORDER} per click (no neighbor coupling). The FIRST time this runs for a given
     *  puzzle, tries every possible target color and commits to whichever needs the fewest total clicks
     *  (counting a "3 or 4 forward" pane as cheaper clicked backward instead - real Hypixel lets you
     *  reverse-cycle a pane, same mechanic the RubixHandler relies on) - every later frame reuses that
     *  SAME committed target (see {@link #rubixTargetColorIndex}) instead of re-searching, so a misclick
     *  never suddenly flashes the whole board over to a different target. Each highlighted slot's label
     *  is the signed click count: positive = click normally that many times, negative = click backward. */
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

    /** Lets {@code TermismPracticeScreen} clear the committed Rubix target when a fresh practice puzzle
     *  generates, so it doesn't accidentally inherit whatever a real terminal (or a previous practice
     *  puzzle) last committed to - {@link #rubixTargetColorIndex} is shared static state, not scoped to
     *  any one board. */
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

    /**
     * Strips Minecraft color codes.
     *
     * <p>Was {@code replaceAll}, which COMPILES the pattern on every call - and this runs per item, per
     * terminal, per frame while a terminal is open. A hand-written strip is both faster and allocation-free
     * for the common case of a string with no codes in it.
     */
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
