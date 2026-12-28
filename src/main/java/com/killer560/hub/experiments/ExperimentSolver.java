package com.killer560.hub.experiments;

import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Solves the Experimentation Table's three minigames (Chronomatron, Ultrasequencer, Superpairs): pure logic, no Minecraft
 * classes (see {@link ExperimentsFeature} for the screen reading and clicking). Ported from the MIT-licensed
 * <a href="https://github.com/AzureSky0116/astrail-experiment">astrail-experiment</a> mod, cross-checked against the
 * container-title regex and per-tier slot ranges.
 * <ul>
 *   <li><b>Chronomatron</b>: slot 49 is the control slot: {@code glowstone} means get ready (reset this round's click
 *   progress), {@code clock} means your turn. The newly revealed note is the one enchant-glinting item in slots 10-43;
 *   append it to the memorized sequence once per reveal (latched), then click back the WHOLE sequence in order, one
 *   click per call.</li>
 *   <li><b>Ultrasequencer</b>: slot 49 is the control too, but the whole sequence is shown at once: on {@code glowstone}
 *   every dye/lapis/bone-meal item in slots 9-44 is a note and its stack count minus 1 is its position; on
 *   {@code clock}, click them back in that order.</li>
 *   <li><b>Superpairs</b>: a real memory match; tile identities stay hidden behind a covering glass pane until clicked.
 *   Scans slots 9-44 in snake order (row 1 left to right, row 2 right to left, ...) and remembers every identity
 *   learned. A discovered but unactivated bonus tile ({@code isPowerupTile}) is activated first; else two known tiles
 *   with one identity are queued as a pair; else one covered tile is clicked to learn it. {@code superpairsValuableOnly}
 *   skips the plain Experience rewards (always a dye-family item). When everything is discovered it falls back to the
 *   highest-count skipped dye pairs. It plays in turns of two clicks (a pair starts only when no tile is turned over),
 *   reads claimed tiles and "Remaining Clicks" off the board, orders rewards money, then skipped kinds, then XP by
 *   amount, and counts the board to deduce where a partner or powerup must be: see {@code BoardFacts}.</li>
 * </ul>
 * <p>
 * Chronomatron and Ultrasequencer get an extra one-time delay ({@code firstClickDelayMs}) before the FIRST click of every
 * newly revealed round; later clicks in the round use {@code delayMillis}.
 * <p>
 * Observing and deciding are kept apart: the {@code observe*} methods learn what is on screen, the {@code decide*}
 * methods pick the click. {@link #nextClick} runs both for the auto-clicking path; {@link #observe} alone serves
 * Solver-Only's highlight mode, which must never click itself.
 */
final class ExperimentSolver {

    private static final Logger LOGGER = ModLog.get("killer560smod-experiments-solver");

    enum Mode { NONE, CHRONOMATRON, ULTRASEQUENCER, SUPERPAIRS }

    record Cell(int slot, String itemId, int count, boolean foil, String name, boolean empty, String lore) {
    }

    private Mode mode = Mode.NONE;
    private final List<Integer> chronomatron = new ArrayList<>();
    private boolean chronomatronRevealLatched;
    private int chronomatronClickIndex;
    private long chronomatronRoundReadyAtMs;
    /** Chronomatron rounds the server ACCEPTED in full: set when slot 49 turns back to glowstone after every click of the
     *  latched round went out. The chain only grows when the NEXT round's playback ends, so its length is too late a stop signal. */
    private int chronomatronRoundsCompleted;
    private final Map<Integer, Integer> ultrasequencer = new HashMap<>();
    private int ultrasequencerClickIndex;
    private boolean ultrasequencerReady;
    private long ultrasequencerRoundReadyAtMs;
    private final java.util.Deque<Integer> pairClicks = new ArrayDeque<>();
    /** The FIRST click of a pair whose partner waits in {@link #pairClicks}, or null. If it timed out with the tile still
     *  covered it did not land, and clicking the partner anyway turns a sure pair into a miss. */
    private Integer superpairsPairFirstSlot;
    private final Map<Integer, Integer> superpairsPairRetries = new HashMap<>();
    /** Re-clicks allowed for a pair's first tile; a re-click on a tile that did turn over costs nothing. */
    private static final int SUPERPAIRS_PAIR_FIRST_RETRIES = 2;
    private final Set<Integer> queuedPairSlots = new HashSet<>();
    /** Every slot whose real identity has been learned (revealed by a click or visible), kept across ticks. Superpairs tiles
     *  stay hidden behind a covering item until clicked. Every known tile is kept; priority is decided in {@link #isValuablePair}. */
    private final Map<Integer, Cell> knownSuperpairsCells = new HashMap<>();
    /** Slots already clicked once to reveal them, skipped by later reveal attempts even if they never became a real item
     *  (decorative border glass), so the solver never loops on a dead slot. */
    private final Set<Integer> superpairsRevealAttempted = new HashSet<>();
    /**
     * Instant Finds turned over and not yet spent: each makes one click an automatic match (that tile and its partner are
 * claimed). Turning a powerup over arms it (there is no activation click); it never takes a turn's click slot, and
 * Instant Finds stack, hence a count. Powerups other than Instant Find ("+N Clicks", the big XP lapis, lore "Instant
 * powerup!") apply on the spot and arm nothing.
     */
    private int superpairsInstantFinds;
    /** The armed (Instant Find) click in flight, so a click that never landed gives its Instant Find back. */
    private Integer superpairsArmedClickSlot;
    /** Slots seen covered on this board: a powerup there was turned over in front of us, so an Instant Find is
     *  counted only once and never for a tile that was already face up when the solver first saw the board. */
    private final Set<Integer> superpairsSeenCovered = new HashSet<>();
    /** The slot spent by {@link #clickAnyRemainingKnownTile}, a last-resort click with no real partner in mind. It is still
     *  added to {@link #queuedPairSlots}, so {@link #observeSuperpairs} frees it when its click resolves, confirmed or not,
     *  or it would block the slot's real pairing for the round. */
    private Integer superpairsSingleSpendSlot;
    /** Every slot ever seen showing a powerup, so a powerup tile that covers back up is never counted as a
     *  hidden reward tile by {@link #readBoard}. */
    private final Set<Integer> superpairsPowerupSlotsSeen = new HashSet<>();
    /** What each powerup tile seen on this board said (its name), for the Superpairs HUD. */
    private final Map<Integer, String> superpairsPowerupNames = new java.util.TreeMap<>();
    /** When each slot was last clicked by the solver - picks which of a kind's revealed tiles is the turn's open
     *  one when a kind has three revealed (a claimed pair plus one just turned over). */
    private final Map<Integer, Long> superpairsClickedAtMs = new HashMap<>();
    /** Since when two unpaired tiles have been showing at once (a missed pair waiting to cover back up), or 0. */
    private long superpairsTwoOpenSinceMs;
    /** How long to wait for a missed pair to cover back up before acting anyway, so a board this solver misreads
     *  can slow it down but never stop it. Hypixel covers them back within a tick or two; the testkit's table in 10. */
    private static final long SUPERPAIRS_TWO_OPEN_MAX_WAIT_MS = 2500;
    /** Diagnostics already logged this board (a kind known twice but not queued, a deduction that fired), so each
     *  is logged once rather than every tick. */
    private final Set<String> superpairsLoggedOnce = new HashSet<>();
    /** True once the "two unpaired tiles stayed up" warning was logged for the current wait. */
    private boolean superpairsTwoOpenWarned;
    /** Superpairs scan order: a snake (boustrophedon), row 1 left to right, row 2 right to left, so pairs queue in that visible order. */
    private static final List<Integer> SUPERPAIRS_SNAKE_ORDER = buildSuperpairsSnakeOrder();
    /** The slot last clicked by the auto-click path, with a snapshot of how it looked, to detect when Hypixel's reveal/resolve
     *  animation has finished instead of using a fixed delay. Null while nothing is pending; {@link #observeSuperpairs} clears
     *  it when the slot changes and {@link #decideSuperpairsClick} refuses to click while it is set. */
    private Integer superpairsAwaitingConfirmSlot;
    private Cell superpairsAwaitingConfirmPriorCell;
    /** Set when a Superpairs click is SENT ({@link #superpairsClickSent}), not decided: the click first goes through
     *  {@code ExperimentsFeature.scheduleAction}'s jitter, so timing from the decision would give up on unsent clicks. */
    private boolean superpairsClickSent;
    /** When {@link #superpairsAwaitingConfirmSlot} was set. Past {@link #SUPERPAIRS_CONFIRM_TIMEOUT_MS} the solver stops
     *  waiting, so one dropped click cannot idle it for the rest of the round. */
    private long superpairsAwaitingConfirmSinceMs;
    // Confirmed reveals resolve within about 1 s and timed-out clicks never changed state, so 1000 ms trims dead waits.
    // Adaptive Timeout ADDS the server stall time; see #superpairsConfirmTimeoutMs.
    private static final long SUPERPAIRS_CONFIRM_TIMEOUT_MS = 1000;
    /** Ceiling on the lag Adaptive Timeout adds, so a dead connection (no pings at all, every millisecond
     *  of which reads as stall) still gives up eventually rather than waiting forever. */
    private static final long SUPERPAIRS_MAX_LAG_EXTENSION_MS = 5000;
    /** {@link com.killer560.hub.util.ServerLag#lagMs()} at the moment the awaited click was sent; the difference from the
     *  current reading is how long the server has stalled while this click waited. */
    private long superpairsLagAtSendMs;
    /** When the last SENT Superpairs click went out: keeps the minimum Click Delay (plus jitter) between clicks, keyed off
     *  send time via {@link #superpairsClickSent} so it cannot race the jitter queue. */
    private long superpairsLastClickSentAtMs;

    private static List<Integer> buildSuperpairsSnakeOrder() {
        List<Integer> order = new ArrayList<>();
        for (int row = 1; row <= 4; row++) {
            boolean leftToRight = row % 2 == 1;
            if (leftToRight) {
                for (int col = 0; col <= 8; col++) order.add(row * 9 + col);
            } else {
                for (int col = 8; col >= 0; col--) order.add(row * 9 + col);
            }
        }
        return List.copyOf(order);
    }

    Mode select(String title) {
        Mode selected;
        if (title.contains("Chronomatron") && !title.contains("Sta")) selected = Mode.CHRONOMATRON;
        else if (title.contains("Ultrasequencer") && !title.contains("Sta")) selected = Mode.ULTRASEQUENCER;
        else if (title.startsWith("Superpairs (")) selected = Mode.SUPERPAIRS;
        else selected = Mode.NONE;
        if (selected != mode) reset(selected);
        return mode;
    }

    /** Current memorized chain length for Chronomatron/Ultrasequencer (0 for Superpairs/NONE) -
     *  lets {@link ExperimentsFeature} know when autonomous mode should stop grinding a round and
     *  back out instead of continuing to solve it. */
    int currentChainLength() {
        return switch (mode) {
            case CHRONOMATRON -> chronomatron.size();
            case ULTRASEQUENCER -> ultrasequencer.size();
            case SUPERPAIRS, NONE -> 0;
        };
    }

    /** Chronomatron rounds whose every click the server accepted (0 for the other games) - see
     *  {@link #chronomatronRoundsCompleted}. */
    int chronomatronRoundsCompleted() {
        return mode == Mode.CHRONOMATRON ? chronomatronRoundsCompleted : 0;
    }

    /** Updates internal knowledge from the current game state only - never decides on or returns a
     *  click. Shared by both {@link #nextClick} (the real auto-clicking bot path) and Solver-Only's
     *  highlight-only path (see class doc), so highlighting always reflects the exact same tested
     *  state-tracking the bot itself relies on. */
    void observe(List<Cell> cells, boolean superpairsValuableOnly, long now) {
        switch (mode) {
            case CHRONOMATRON -> observeChronomatron(cells, now);
            case ULTRASEQUENCER -> observeUltrasequencer(cells, now);
            case SUPERPAIRS -> observeSuperpairs(cells, superpairsValuableOnly, now);
            case NONE -> {
            }
        }
    }

    /** @return the next slot the bot will click for Chronomatron, or -1 if none (round not latched or sequence done); for the
     *  green highlight, which shows the next click and the one after. */
    int chronomatronNextClickSlot() {
        if (!chronomatronRevealLatched || chronomatronClickIndex >= chronomatron.size()) {
            return -1;
        }
        return chronomatron.get(chronomatronClickIndex);
    }

    /** @return the slot to click AFTER {@link #chronomatronNextClickSlot()} - for the highlight overlay
     *  to show one step ahead (orange), or -1 if there isn't one yet. */
    int chronomatronFollowingClickSlot() {
        if (!chronomatronRevealLatched || chronomatronClickIndex + 1 >= chronomatron.size()) {
            return -1;
        }
        return chronomatron.get(chronomatronClickIndex + 1);
    }

    /** @return the next slot the bot will click for Ultrasequencer, or -1 if none is known yet. Unlike
     *  {@link #decideUltrasequencerClick} it does not need the clock: the whole sequence is shown up front. */
    int ultrasequencerNextClickSlot() {
        return ultrasequencer.getOrDefault(ultrasequencerClickIndex, -1);
    }

    /** @return the slot to click AFTER {@link #ultrasequencerNextClickSlot()}, or -1 if there isn't one
     *  known yet. */
    int ultrasequencerFollowingClickSlot() {
        return ultrasequencer.getOrDefault(ultrasequencerClickIndex + 1, -1);
    }

    /** Solver-Only's counterpart of the index advance in {@link #decideChronomatronClick}, called from a real click (see
     *  {@code ExperimentsFeature#shouldBlockManualMisclick}). Matches by item (color) within the expected slot's COLUMN, since a
     *  note can be a multi-row run of identical blocks. @return true and advances the index on a match, else false. */
    boolean confirmManualChronomatronClick(int slot, List<Cell> cells) {
        if (!chronomatronRevealLatched || chronomatronClickIndex >= chronomatron.size()) {
            return false;
        }
        int expectedSlot = chronomatron.get(chronomatronClickIndex);
        Cell expected = cell(cells, expectedSlot);
        Cell clicked = cell(cells, slot);
        if (expectedSlot % 9 != slot % 9) {
            return false;
        }
        if (expected == null || clicked == null || expected.empty() || clicked.empty()) {
            return false;
        }
        if (!expected.itemId().equals(clicked.itemId())) {
            return false;
        }
        chronomatronClickIndex++;
        return true;
    }

    /** Ultrasequencer equivalent of {@link #confirmManualChronomatronClick}: each position maps to one slot, so it matches
     *  the exact slot, and only while the control slot shows the clock (numbers are filled during glowstone, not yet solvable). */
    boolean confirmManualUltrasequencerClick(int slot, List<Cell> cells) {
        Cell control = cell(cells, 49);
        if (control == null || !control.itemId().equals("minecraft:clock")) {
            return false;
        }
        Integer expected = ultrasequencer.get(ultrasequencerClickIndex);
        if (expected == null || expected != slot) {
            return false;
        }
        ultrasequencerClickIndex++;
        return true;
    }

    /** @return every known Superpairs match, trusting {@link #knownSuperpairsCells} as PERMANENT memory (a tile flipping back to
     *  hidden is not forgotten); only a slot that is EMPTY now (claimed) is excluded. XP/dye matches are included: display
     *  never filters by {@code superpairsValuableOnly}, only click priority does. */
    List<int[]> superpairsKnownMatches(List<Cell> cells) {
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        Map<String, List<Integer>> byKey = new HashMap<>();
        for (Map.Entry<Integer, Cell> entry : knownSuperpairsCells.entrySet()) {
            int slot = entry.getKey();
            Cell current = bySlot.get(slot);
            if (current == null || current.empty()) continue;
            Cell known = entry.getValue();
            byKey.computeIfAbsent(pairKey(known), k -> new ArrayList<>()).add(slot);
        }
        List<int[]> matches = new ArrayList<>();
        for (List<Integer> slots : byKey.values()) {
            if (slots.size() >= 2) {
                matches.add(new int[]{slots.get(0), slots.get(1)});
            }
        }
        return matches;
    }

    /** @return the subset of {@link #superpairsKnownMatches} that is LINKED, not just known. Both tiles of a remembered match are
     *  revealed at once only when the pair was just completed (a missed peek covers back up), so that is a reliable proxy. */
    List<int[]> superpairsConfirmedMatches(List<Cell> cells) {
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        List<int[]> confirmed = new ArrayList<>();
        for (int[] match : superpairsKnownMatches(cells)) {
            Cell a = bySlot.get(match[0]);
            Cell b = bySlot.get(match[1]);
            if (a != null && b != null && isRevealedPair(a) && isRevealedPair(b)) {
                confirmed.add(match);
            }
        }
        return confirmed;
    }

    /** @return every slot whose identity is known (matched or not, covered or not) mapped to its display name, so a human can
     *  grab something specific. Same permanent-memory trust and XP/dye inclusion as {@link #superpairsKnownMatches}. */
    Map<Integer, String> superpairsKnownItemNames(List<Cell> cells) {
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        Map<Integer, String> names = new HashMap<>();
        for (Map.Entry<Integer, Cell> entry : knownSuperpairsCells.entrySet()) {
            int slot = entry.getKey();
            Cell current = bySlot.get(slot);
            if (current == null || current.empty()) continue;
            Cell known = entry.getValue();
            // XP/dye tiles show just the XP number: strips the trailing "Enchanting Exp"/"Enchanting XP" from the display name ("131k ...").
            names.put(slot, isSuperpairsXpTile(known) ? xpAmountLabel(known.name()) : itemLabel(known));
        }
        return names;
    }

    private static final java.util.regex.Pattern BOOK_WRAPPER =
            java.util.regex.Pattern.compile("^Enchanted Book \\((.+)\\)$");
    /** An enchant line from a book's lore: "Power VI", "Ultimate Wise V", "Turbo-Wheat 5". */
    private static final java.util.regex.Pattern ENCHANT_LINE =
            java.util.regex.Pattern.compile("^([A-Za-z][A-Za-z' -]{0,40}?) ([IVXLC]{1,7}|\\d{1,2})$");

    /** The label worth showing for a non-XP tile: a book shows its enchant from the lore (its name is just "Enchanted Book"),
     *  with the level as a number; anything else shows its whole name, which the overlay scales to fit. */
    static String itemLabel(Cell cell) {
        String name = SECTION_CODE.matcher(cell.name()).replaceAll("").trim();
        java.util.regex.Matcher wrapped = BOOK_WRAPPER.matcher(name);
        if (wrapped.matches()) {
            String enchant = enchantLabel(wrapped.group(1).trim());
            return enchant != null ? enchant : wrapped.group(1).trim();
        }
        if (!name.toLowerCase(java.util.Locale.ROOT).startsWith("enchanted book")) {
            // A tile can also be named for its enchant directly ("Power VI"): same numeric level, so books and these read alike.
            String enchant = enchantLabel(name);
            return enchant != null ? enchant : name;
        }
        for (String line : cell.lore().split("\n")) {
            String enchant = enchantLabel(SECTION_CODE.matcher(line).replaceAll("").trim());
            if (enchant != null) {
                return enchant;
            }
        }
        return name;
    }

    /** "Power VI" -> "Power 6"; null if {@code text} is not an enchant-and-level line. */
    private static String enchantLabel(String text) {
        java.util.regex.Matcher m = ENCHANT_LINE.matcher(text);
        if (!m.matches()) {
            return null;
        }
        String level = m.group(2);
        if (!Character.isDigit(level.charAt(0))) {
            int value = ExperimentsProfitTracker.romanToInt(level);
            if (value <= 0) {
                return null;
            }
            level = String.valueOf(value);
        }
        return m.group(1) + " " + level;
    }

    static final java.util.regex.Pattern SECTION_CODE = java.util.regex.Pattern.compile("§.");
    private static final java.util.regex.Pattern XP_AMOUNT =
            java.util.regex.Pattern.compile("^([\\d.,]+[kKmM]?)\\b");

    /** The leading amount token (e.g. "131k") of an XP tile's name like "131k Enchanting Exp"; the full name if it does not match. */
    private static String xpAmountLabel(String name) {
        // Hoisted: called per board tile per solver pass, so no per-call regex compile.
        String stripped = SECTION_CODE.matcher(name).replaceAll("").trim();
        java.util.regex.Matcher m = XP_AMOUNT.matcher(stripped);
        return m.find() ? m.group(1) : stripped;
    }

    /** Solver-Only's Superpairs suggestion: the next still-covered tile in snake order, so the highlight is never blank.
     *  READ-ONLY: never touches {@code queuedPairSlots} or {@code superpairsRevealAttempted}, so it cannot corrupt a real
     *  solve. @return the suggested slot, or -1 if the board is fully explored. */
    int superpairsSuggestedExploreSlot(List<Cell> cells) {
        if (mode != Mode.SUPERPAIRS) {
            return -1;
        }
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (superpairsRevealAttempted.contains(slot) || knownSuperpairsCells.containsKey(slot)) continue;
            Cell cell = bySlot.get(slot);
            if (cell == null) continue;
            // A blank display name (e.g. a black glass pane) is border filler whose state never changes: never worth exploring.
            if (isRevealedPair(cell) || isDyeFamilyItem(cell) || isPowerupTile(cell) || cell.name().isBlank()) continue;
            return slot;
        }
        return -1;
    }

    OptionalInt nextClick(List<Cell> cells, boolean superpairsEnabled, boolean superpairsValuableOnly,
            long nowMillis, long lastClickMillis, long delayMillis, long firstClickDelayMs) {
        observe(cells, superpairsValuableOnly, nowMillis);
        return switch (mode) {
            case CHRONOMATRON -> decideChronomatronClick(nowMillis, lastClickMillis, delayMillis, firstClickDelayMs);
            case ULTRASEQUENCER -> decideUltrasequencerClick(cells, nowMillis, lastClickMillis, delayMillis, firstClickDelayMs);
            // The PRIMARY gate: no click until the previous click's effect was observed (superpairsAwaitingConfirmSlot). delayMillis
            // is enforced too (superpairsLastClickSentAtMs), with ExperimentsFeature's jitter on top as for every other click.
            case SUPERPAIRS -> superpairsEnabled ? decideSuperpairsClick(cells, superpairsValuableOnly, nowMillis, delayMillis) : OptionalInt.empty();
            case NONE -> OptionalInt.empty();
        };
    }

    private void observeChronomatron(List<Cell> cells, long now) {
        Cell control = cell(cells, 49);
        if (control == null) return;
        if (control.itemId().equals("minecraft:glowstone")) {
            if (chronomatronRevealLatched && !chronomatron.isEmpty() && chronomatronClickIndex >= chronomatron.size()) {
                chronomatronRoundsCompleted = Math.max(chronomatronRoundsCompleted, chronomatron.size());
            }
            chronomatronRevealLatched = false;
            chronomatronClickIndex = 0;
            return;
        }
        if (!control.itemId().equals("minecraft:clock")) return;
        List<Cell> foils = cells.stream().filter(c -> c.slot() >= 10 && c.slot() <= 43 && c.foil()).toList();
        if (!chronomatronRevealLatched && !foils.isEmpty()) {
            // A note is a tile two or more slots tall, one item all the way down, and Hypixel foils all of it: its top slot is the note.
            // A leftover foil of the previous round's note is dropped when another tile is lit; only a tie that survives both is logged.
            List<Cell> lit = foils;
            foils = lit.stream().filter(f -> lit.stream().noneMatch(o -> o.slot() == f.slot() - 9 && o.itemId().equals(f.itemId()))).toList();
            if (foils.size() > 1 && !chronomatron.isEmpty()) {
                int prev = chronomatron.get(chronomatron.size() - 1);
                List<Cell> fresh = foils.stream().filter(f -> f.slot() != prev && f.slot() != prev + 9 && f.slot() != prev - 9).toList();
                if (!fresh.isEmpty()) foils = fresh;
            }
            if (foils.size() > 1) {
                LOGGER.warn("Chronomatron: {} different tiles foiled on reveal ({}) - picking slot {}",
                        foils.size(), foils.stream().map(Cell::slot).toList(), foils.get(0).slot());
            }
            chronomatron.add(foils.get(0).slot());
            chronomatronRevealLatched = true;
            chronomatronClickIndex = 0;
            chronomatronRoundReadyAtMs = now;
        }
    }

    /** Whether the wait since the round became ready (the first click) or since the last click has passed. */
    private static boolean clickDue(boolean firstOfRound, long now, long roundReadyAtMs, long lastClickMillis, long delayMillis,
                                    long firstClickDelayMs) {
        return firstOfRound ? now - roundReadyAtMs >= firstClickDelayMs : now - lastClickMillis >= delayMillis;
    }

    private OptionalInt decideChronomatronClick(long now, long lastClickMillis, long delayMillis, long firstClickDelayMs) {
        if (!chronomatronRevealLatched || chronomatronClickIndex >= chronomatron.size()) {
            return OptionalInt.empty();
        }
        if (!clickDue(chronomatronClickIndex == 0, now, chronomatronRoundReadyAtMs, lastClickMillis, delayMillis, firstClickDelayMs)) return OptionalInt.empty();
        return OptionalInt.of(chronomatron.get(chronomatronClickIndex++));
    }

    private void observeUltrasequencer(List<Cell> cells, long now) {
        Cell control = cell(cells, 49);
        if (control == null) return;
        if (control.itemId().equals("minecraft:clock")) {
            ultrasequencerReady = false;
            return;
        }
        if (control.itemId().equals("minecraft:glowstone") && !ultrasequencerReady) {
            ultrasequencer.clear();
            cells.stream()
                    .filter(c -> c.slot() >= 9 && c.slot() <= 44)
                    .filter(ExperimentSolver::isSequenceItem)
                    .sorted(Comparator.comparingInt(Cell::count))
                    .forEach(c -> ultrasequencer.put(c.count() - 1, c.slot()));
            ultrasequencerClickIndex = 0;
            ultrasequencerReady = true;
            ultrasequencerRoundReadyAtMs = now;
        }
    }

    /** Re-checks the control slot rather than a latched flag: a click is only considered while slot 49 shows the clock,
     *  not because {@code ultrasequencer} still holds data from a previous round. */
    private OptionalInt decideUltrasequencerClick(List<Cell> cells, long now, long lastClickMillis, long delayMillis, long firstClickDelayMs) {
        Cell control = cell(cells, 49);
        if (control == null || !control.itemId().equals("minecraft:clock")) {
            return OptionalInt.empty();
        }
        if (!ultrasequencer.containsKey(ultrasequencerClickIndex)) {
            return OptionalInt.empty();
        }
        if (!clickDue(ultrasequencerClickIndex == 0, now, ultrasequencerRoundReadyAtMs, lastClickMillis, delayMillis, firstClickDelayMs)) return OptionalInt.empty();
        return OptionalInt.of(ultrasequencer.get(ultrasequencerClickIndex++));
    }

    private void observeSuperpairs(List<Cell> cells, boolean valuableOnly, long now) {
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }

        // Uses isRevealedPair, the same covered/revealed test as the rest of the class: covered -> revealed, or revealed ->
        // empty/claimed. (Raw itemId never flips between covered and revealed.)
        if (superpairsAwaitingConfirmSlot != null) {
            Cell current = bySlot.get(superpairsAwaitingConfirmSlot);
            boolean changed = superpairsSlotChanged(superpairsAwaitingConfirmPriorCell, current);
            long confirmTimeoutMs = superpairsConfirmTimeoutMs();
            // Safety net: a dropped click would leave this gate stuck, and a match-completing click may never change anything.
            // Counts down only once the click was sent (superpairsClickSent); an unsent click has no effect to wait on.
            boolean timedOut = superpairsClickSent
                    && now - superpairsAwaitingConfirmSinceMs > confirmTimeoutMs;
            if (changed || timedOut) {
                if (timedOut && !changed) {
                    LOGGER.warn("Superpairs click on slot {} never confirmed within {}ms - prior=[itemId={}, "
                            + "empty={}, name='{}'] current={} - giving up waiting and letting the next decision proceed",
                            superpairsAwaitingConfirmSlot, confirmTimeoutMs,
                            superpairsAwaitingConfirmPriorCell.itemId(), superpairsAwaitingConfirmPriorCell.empty(),
                            superpairsAwaitingConfirmPriorCell.name(),
                            current == null ? "null (slot missing from snapshot!)"
                                    : "[itemId=" + current.itemId() + ", empty=" + current.empty()
                                            + ", name='" + current.name() + "']");
                    // A timed-out reveal click is retried on a later pass (lag, dropped click); only blank-named border filler, which
                    // can never be revealed (see isRevealedPair), is given up on for good.
                    if (current != null && !current.name().isBlank()) {
                        superpairsRevealAttempted.remove(superpairsAwaitingConfirmSlot);
                    }
                    // A pair-completing click that timed out must leave queuedPairSlots, or the slot blocks every later pairing attempt
                    // for the round; removing it lets pairing reconsider it, as a timed-out reveal click is retried above.
                    if (superpairsAwaitingConfirmSlot.equals(superpairsArmedClickSlot) && current != null
                            && !isRevealedPair(current)) {
                        // The armed click never landed, so its Instant Find is still there.
                        superpairsInstantFinds++;
                        LOGGER.info("Superpairs: Instant Find click on slot {} did not land - {} Instant Find(s) armed",
                                superpairsAwaitingConfirmSlot, superpairsInstantFinds);
                    }
                    int retries = superpairsPairRetries.getOrDefault(superpairsAwaitingConfirmSlot, 0);
                    if (superpairsAwaitingConfirmSlot.equals(superpairsPairFirstSlot) && current != null
                            && !isRevealedPair(current) && retries < SUPERPAIRS_PAIR_FIRST_RETRIES) {
                        // The pair's first tile never turned over: click it again before its partner.
                        // It stays in queuedPairSlots - the pair is still ours.
                        superpairsPairRetries.put(superpairsAwaitingConfirmSlot, retries + 1);
                        pairClicks.addFirst(superpairsAwaitingConfirmSlot);
                        LOGGER.info("Superpairs: first click of a pair on slot {} did not land (still '{}') - "
                                + "re-clicking it before its partner {} (retry {}/{})",
                                superpairsAwaitingConfirmSlot, current.name(), pairClicks.size() > 1
                                        ? java.util.List.copyOf(pairClicks).get(1) : "?",
                                retries + 1, SUPERPAIRS_PAIR_FIRST_RETRIES);
                    } else {
                        queuedPairSlots.remove(superpairsAwaitingConfirmSlot);
                    }
                }
                if (superpairsAwaitingConfirmSlot.equals(superpairsArmedClickSlot)) {
                    // The armed click turned over a powerup: a free space, the Instant Find still applies to the next click.
                    if (current != null && isRevealedPair(current) && isPowerupTile(current)) {
                        superpairsInstantFinds++;
                        LOGGER.info("Superpairs: Instant Find click on slot {} turned over a powerup - still armed ({})",
                                superpairsAwaitingConfirmSlot, superpairsInstantFinds);
                    }
                    superpairsArmedClickSlot = null;
                }
                // A last-resort single-spend click (see superpairsSingleSpendSlot) has no partner, so it is freed from queuedPairSlots
                // when its confirm resolves EITHER way; re-revealing a known tile usually changes, so the timeout path would not free it.
                if (superpairsAwaitingConfirmSlot.equals(superpairsSingleSpendSlot)) {
                    queuedPairSlots.remove(superpairsAwaitingConfirmSlot);
                    superpairsSingleSpendSlot = null;
                }
                superpairsAwaitingConfirmSlot = null;
                superpairsAwaitingConfirmPriorCell = null;
                superpairsClickSent = false;
            }
        }

        // Learn from whatever is showing, revealed by us or already visible; EVERY tile is remembered (XP/dye included), and
        // whether a pair is worth prioritizing is asked later, inline (see isValuablePair). The bonus tile has no partner and is
        // tracked separately; it is matched by the "powerup" keyword its lore always has, since wording and amount vary.
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = bySlot.get(slot);
            if (cell == null) continue;
            if (!isRevealedPair(cell)) {
                if (!cell.empty() && !cell.name().isBlank()) {
                    superpairsSeenCovered.add(slot);
                }
                continue;
            }
            if (isPowerupTile(cell)) {
                superpairsPowerupNames.putIfAbsent(slot, powerupName(cell));
                // Turned over in front of us: an Instant Find arms the next click (stacking), whichever click of
                // a turn it was; any other powerup has already applied. Counted once per tile.
                if (superpairsPowerupSlotsSeen.add(slot) && superpairsSeenCovered.contains(slot) && armsNextClick(cell)) {
                    superpairsInstantFinds++;
                    LOGGER.info("Superpairs: Instant Find turned over on slot {} - {} armed", slot, superpairsInstantFinds);
                }
                continue;
            }
            knownSuperpairsCells.put(slot, cell);
        }
    }

    /** Entry point for the auto-click path: gated on {@link #superpairsAwaitingConfirmSlot} (see {@link #observeSuperpairs}) and
     *  the minimum Click Delay, then {@link #decideSuperpairsClickInternal}, recording the slot as pending. The timers start
     *  in {@link #superpairsClickSent}, since the click still goes through the caller's jittered scheduling. */
    private OptionalInt decideSuperpairsClick(List<Cell> cells, boolean valuableOnly, long now, long minDelayMs) {
        if (superpairsAwaitingConfirmSlot != null) {
            return OptionalInt.empty();
        }
        if (now - superpairsLastClickSentAtMs < minDelayMs) {
            return OptionalInt.empty();
        }
        OptionalInt click = decideSuperpairsClickInternal(cells, valuableOnly, now);
        if (click.isPresent()) {
            int slot = click.getAsInt();
            superpairsClickedAtMs.put(slot, now);
            superpairsAwaitingConfirmSlot = slot;
            superpairsAwaitingConfirmPriorCell = cell(cells, slot);
            superpairsAwaitingConfirmSinceMs = now;
            superpairsClickSent = false;
        }
        return click;
    }

    /** "Changed" as {@link #observeSuperpairs}'s confirm gate means it: covered -> revealed, or revealed -> empty/claimed. */
    private static boolean superpairsSlotChanged(Cell prior, Cell current) {
        return prior != null && current != null
                && (isRevealedPair(current) != isRevealedPair(prior) || current.empty() != prior.empty());
    }

    /** @return the Superpairs confirm timeout: {@link #SUPERPAIRS_CONFIRM_TIMEOUT_MS}, plus with Adaptive Timeout the server
     *  stall since the click was sent (capped at {@link #SUPERPAIRS_MAX_LAG_EXTENSION_MS}); no lag, no extension. */
    private long superpairsConfirmTimeoutMs() {
        long timeout = SUPERPAIRS_CONFIRM_TIMEOUT_MS;
        if (ExperimentsConfig.getInstance().isSuperpairsAdaptiveTimeout()) {
            long lagSinceSend = com.killer560.hub.util.ServerLag.lagMs() - superpairsLagAtSendMs;
            timeout += Math.max(0, Math.min(SUPERPAIRS_MAX_LAG_EXTENSION_MS, lagSinceSend));
        }
        return timeout;
    }

    /** A run stopped between deciding a click and sending it: the decide step already counted it, so the sequence index goes
     *  back one step and a Superpairs tile is no longer waited on. */
    void rewindUnsentClick() {
        switch (mode) {
            case CHRONOMATRON -> chronomatronClickIndex = Math.max(0, chronomatronClickIndex - 1);
            case ULTRASEQUENCER -> ultrasequencerClickIndex = Math.max(0, ultrasequencerClickIndex - 1);
            case SUPERPAIRS -> {
                if (superpairsAwaitingConfirmSlot != null && !superpairsClickSent) {
                    if (superpairsAwaitingConfirmSlot.equals(superpairsSingleSpendSlot)) {
                        queuedPairSlots.remove(superpairsAwaitingConfirmSlot);
                        superpairsSingleSpendSlot = null;
                    }
                    superpairsAwaitingConfirmSlot = null;
                    superpairsAwaitingConfirmPriorCell = null;
                }
            }
            default -> {
            }
        }
    }

    /** The Chronomatron / Ultrasequencer step the solver expects next (testkit). */
    int sequenceClickIndex() {
        return mode == Mode.CHRONOMATRON ? chronomatronClickIndex
                : mode == Mode.ULTRASEQUENCER ? ultrasequencerClickIndex : -1;
    }

    /** Called by {@code ExperimentsFeature} when a decided Superpairs click is sent: starts the confirm timeout from send time. No-op for any other slot. */
    void superpairsClickSent(int slot, long sentAtMs) {
        if (superpairsAwaitingConfirmSlot != null && superpairsAwaitingConfirmSlot == slot) {
            superpairsClickSent = true;
            superpairsAwaitingConfirmSinceMs = sentAtMs;
            superpairsLastClickSentAtMs = sentAtMs;
            superpairsLagAtSendMs = com.killer560.hub.util.ServerLag.lagMs();
        }
    }

    /** Superpairs decision. Priority: money first, then skipped kinds (Grand bottles, Guardians; they still sell), then plain XP,
     *  highest amount first. The board is read every call ({@link #readBoard}); clicks come in turns of two, decided by
     *  {@link #firstClickOfTurn} and {@link #secondClickOfTurn}. */
    private OptionalInt decideSuperpairsClickInternal(List<Cell> cells, boolean valuableOnly, long now) {
        superpairsPairFirstSlot = null;
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        BoardFacts board = readBoard(bySlot);
        int remaining = superpairsRemainingClicks(cells);

        // An armed Instant Find makes this click an automatic match. Only the KIND with lore "Powerup for next click!" arms;
        // "Instant powerup!" tiles apply on the spot. "Next button is instantly rewarded!" on covered tiles also says one is armed
        // (that alone never decrements the count). Not while a missed pair is still up (the game ignores clicks then).
        if ((superpairsInstantFinds > 0 || board.armedText) && board.open.size() < 2) {
            OptionalInt target = armedTarget(bySlot, board, valuableOnly);
            if (target.isPresent()) {
                int slot = target.getAsInt();
                if (superpairsInstantFinds > 0) {
                    superpairsInstantFinds--;
                }
                superpairsArmedClickSlot = slot;
                queuedPairSlots.add(slot);
                superpairsRevealAttempted.add(slot);
                Cell known = knownSuperpairsCells.get(slot);
                LOGGER.info("Superpairs: Instant Find spent on slot {} ({}) - {} left armed", slot,
                        known == null ? "unknown tile" : "name='" + known.name() + "'", superpairsInstantFinds);
                return target;
            }
        }

        // A queued pair's second click; dropped if that tile is already claimed (an armed Instant Find claims both at once).
        while (!pairClicks.isEmpty()) {
            int next = pairClicks.poll();
            if (board.claimed.contains(next)) {
                LOGGER.info("Superpairs: slot {} is already claimed - dropping its queued click", next);
                continue;
            }
            superpairsPairFirstSlot = pairClicks.isEmpty() ? null : next;
            return OptionalInt.of(next);
        }

        // Two unpaired tiles up at once is a missed pair about to cover back up, and a click now is ignored. Wait, but only
        // so long, so a misread board slows the solver, never stops it.
        if (board.open.size() >= 2) {
            if (superpairsTwoOpenSinceMs == 0) {
                superpairsTwoOpenSinceMs = now;
            }
            if (now - superpairsTwoOpenSinceMs < SUPERPAIRS_TWO_OPEN_MAX_WAIT_MS) {
                return OptionalInt.empty();
            }
            if (!superpairsTwoOpenWarned) {
                superpairsTwoOpenWarned = true;
                LOGGER.warn("Superpairs: slots {} stayed turned over unpaired for {}ms - carrying on as if a new turn",
                        board.open, SUPERPAIRS_TWO_OPEN_MAX_WAIT_MS);
            }
            board.open.clear();
        } else {
            superpairsTwoOpenSinceMs = 0;
            superpairsTwoOpenWarned = false;
        }
        if (board.open.size() == 1) {
            return secondClickOfTurn(board.open.get(0), bySlot, board, valuableOnly);
        }
        return firstClickOfTurn(bySlot, board, valuableOnly, remaining);
    }

    /**
     * What one look at the board says, recomputed on every decision ({@link #readBoard}).
     * <p>
     * The counting rule the deductions rest on: every reward tile has exactly one partner, and a powerup has none.
     * Which powerups a board has varies (Instant Find, "+N Clicks", the big XP lapis), and there are at most two
     * ({@link #MAX_SUPERPAIRS_POWERUPS}). The deductions below do not use that cap: it bounds
     * powerups from above, so it can prove a hidden pair exists but never that no money is left, and the one case it
     * settles for the solver (two powerups seen, so two hidden tiles are a pair) is the pair exploring finds with the
     * same clicks. The HUD uses it ({@link SuperpairsSummary}). So each covered tile whose face was never seen ({@link #unknown}) is one of three things: the partner
     * of a known single (a kind seen an odd number of times and not yet claimed), a member of a pair neither of
     * whose tiles has been seen, or a powerup. Every known single's partner must be among the unknown tiles, so
     * {@code hidden() = unknown - singles} is the number of unknown tiles that are NOT a known single's partner:
     * hidden pairs (two each) plus hidden powerups. From that:
     * <ul>
     *   <li>{@code hidden() < 0} cannot happen on a board read correctly, so every deduction switches off
     *       ({@link #consistent}) and the solver plays exactly as it would without them.</li>
     *   <li>{@code hidden() == 0}: every unknown tile is some single's partner. No powerup and no new kind is left
     *       to find, so revealing a tile as a turn's second click, when it cannot match the open tile, learns
     *       nothing that revealing it as a later turn's first click (where it can be matched at once) would not.</li>
     *   <li>{@code hidden() <= 1}: no pair can be wholly hidden (that takes two tiles), so the only rewards left
     *       to find are partners of known singles; with no money single among them, no money is left to find.</li>
     *   <li>one unknown tile and one single: that tile is the single's partner.</li>
     *   <li>one unknown tile and no single: it is a powerup.
     *       It cannot be a reward whose partner was claimed, because a claim always takes both tiles - an Instant
     *       Find claim turns both over too.</li>
     * </ul>
     */
    private static final class BoardFacts {
        /** Covered tiles whose face was never seen, in snake order. */
        final List<Integer> unknown = new ArrayList<>();
        /** Known tiles that are covered right now (unclaimed). */
        final Set<Integer> coveredKnown = new HashSet<>();
        /** Tiles showing their face as part of a claimed pair. */
        final Set<Integer> claimed = new HashSet<>();
        /** Tiles showing their face with no partner showing: the current turn's first click (or, two at once, a
         *  missed pair about to cover back up). */
        final List<Integer> open = new ArrayList<>();
        /** One tile per kind seen an odd number of times and not claimed - its partner is still unseen. */
        final List<Cell> singles = new ArrayList<>();
        /** A covered tile reads "Next button is instantly rewarded!": an Instant Find is armed. */
        boolean armedText;
        final Set<String> singleKeys = new HashSet<>();

        int hidden() {
            return unknown.size() - singles.size();
        }

        boolean consistent() {
            return hidden() >= 0;
        }

        /** A single of money whose partner is still out there. Explore Before Claiming's held-back kinds count: they are money
         *  claimed late, so turning their partners over still comes before the skipped kinds and XP. */
        boolean anyMoneySingle() {
            for (Cell single : singles) {
                if (isMoney(single) || isLowValueDeferred(single)) {
                    return true;
                }
            }
            return false;
        }

        /** The one unknown tile when it can only be a powerup, else null. */
        Integer deducedPowerup() {
            return consistent() && singles.isEmpty() && unknown.size() == 1 ? unknown.get(0) : null;
        }
    }

    /**
     * The Superpairs HUD's numbers, read from the same board facts the solver plays by:
     * {@code found} is every reward kind seen, with how many of its two tiles were seen and whether it is claimed;
     * {@code halfFound} counts kinds with one tile seen (the partner is certainly still covered); {@code unseen} counts
     * covered tiles never seen, which are those partners, whole pairs never seen, or powerups. Which powerups a board
     * holds varies, but never more than {@link #MAX_SUPERPAIRS_POWERUPS}, so with the powerups
     * already turned over ({@code powerups}, one per tile) and the parity of {@link SuperpairsSummary#hidden} the split
     * of the unseen tiles is usually exact - see {@link SuperpairsSummary#coveredPowerupsMax}.
     */
    record SuperpairsSummary(List<FoundKind> found, List<String> powerups, int halfFound, int unseen, boolean consistent) {
        /** Unseen tiles that are not a known kind's partner: whole pairs (two tiles each) or powerups. */
        int hidden() {
            return Math.max(0, unseen - halfFound);
        }

        /** Powerup tiles already turned over on this board. */
        int powerupsSeen() {
            return powerups == null ? 0 : powerups.size();
        }

        /**
         * Whether the at-most-two-powerups cap fits this board: no more than two seen, and an odd {@link #hidden} (which
         * needs an odd number of covered powerups, so one) with a powerup still allowed. When it does not fit, the board
         * was misread or the cap is wrong, and the numbers fall back to the counting rule alone rather than claim
         * anything from a cap the board contradicts.
         */
        boolean capFits() {
            int left = MAX_SUPERPAIRS_POWERUPS - powerupsSeen();
            return left >= 0 && (hidden() % 2 == 0 || left >= 1);
        }

        /** Covered powerups, at least: an odd {@link #hidden} needs one (pairs take two tiles each). */
        int coveredPowerupsMin() {
            return hidden() % 2;
        }

        /** Covered powerups, at most: the most the cap still allows (two less those seen), no more than {@link #hidden}
         *  and of the same parity as it. Without the cap ({@link #capFits} false), {@link #hidden} itself. */
        int coveredPowerupsMax() {
            int h = hidden();
            int max = capFits() ? Math.min(h, MAX_SUPERPAIRS_POWERUPS - powerupsSeen()) : h;
            return max % 2 == h % 2 ? max : max - 1;
        }

        /** Pairs neither of whose tiles was seen, at least: the unseen tiles left once the most powerups allowed are
         *  taken out. */
        int newPairsMin() {
            return (hidden() - coveredPowerupsMax()) / 2;
        }

        /** Pairs neither of whose tiles was seen, at most. */
        int newPairsMax() {
            return (hidden() - coveredPowerupsMin()) / 2;
        }

        /** Pairs still to find at least one tile of, at least: every half-found kind's partner. */
        int undiscoveredPairsMin() {
            return halfFound;
        }

        /** Powerups still covered, when the board says exactly: an odd {@link #hidden} with a powerup still allowed is
         *  one, an even one with fewer than two allowed is none, and none once every unseen tile is a partner. -1 when
         *  it cannot be told yet (an even {@link #hidden} of two or more with no powerup seen: none or two). */
        int powerupsExact() {
            if (!consistent) {
                return -1;
            }
            int min = coveredPowerupsMin();
            return min == coveredPowerupsMax() ? min : -1;
        }
    }

    /** The most powerup tiles one Superpairs board holds. Used only by the HUD's counts ({@link SuperpairsSummary}), not the solver. */
    static final int MAX_SUPERPAIRS_POWERUPS = 2;

    /** One reward kind seen on the board: its name, tiles of it seen (1 or 2), and whether the pair is claimed. */
    record FoundKind(String name, int seen, boolean claimed) {
    }

    /** @return the HUD's summary of the board in {@code cells}, or null when Superpairs is not the open game. */
    SuperpairsSummary superpairsSummary(List<Cell> cells) {
        if (mode != Mode.SUPERPAIRS || cells == null || cells.isEmpty()) {
            return null;
        }
        Map<Integer, Cell> bySlot = new HashMap<>();
        for (Cell cell : cells) {
            bySlot.put(cell.slot(), cell);
        }
        BoardFacts board = readBoard(bySlot);
        Map<String, int[]> counts = new java.util.LinkedHashMap<>(); // key -> {seen, claimed tiles}
        Map<String, String> names = new HashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = bySlot.get(slot);
            Cell known = knownSuperpairsCells.get(slot);
            Cell face = cell != null && isRevealedPair(cell) && !isPowerupTile(cell) ? cell : known;
            if (face == null || isPowerupTile(face)) continue;
            String key = pairKey(face);
            int[] c = counts.computeIfAbsent(key, k -> new int[2]);
            c[0]++;
            if (board.claimed.contains(slot)) {
                c[1]++;
            }
            names.putIfAbsent(key, face.name());
        }
        List<FoundKind> found = new ArrayList<>();
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            int seen = Math.min(2, e.getValue()[0]);
            found.add(new FoundKind(names.get(e.getKey()), seen, e.getValue()[1] >= 2));
        }
        return new SuperpairsSummary(found, new ArrayList<>(superpairsPowerupNames.values()), board.singles.size(),
                board.unknown.size(), board.consistent());
    }

    private static String powerupName(Cell cell) {
        String name = cell.name() == null ? "" : cell.name().replaceAll("§.", "").trim();
        String lore = cell.lore() == null ? "" : cell.lore().toLowerCase(Locale.ROOT);
        if (lore.contains("powerup for next click") || name.toLowerCase(Locale.ROOT).contains("instant find")) {
            return "Instant Find";
        }
        return name.isEmpty() ? "Powerup" : name;
    }

    private BoardFacts readBoard(Map<Integer, Cell> bySlot) {
        BoardFacts b = new BoardFacts();
        Map<String, List<Integer>> revealedByKey = new java.util.LinkedHashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = bySlot.get(slot);
            if (cell == null || cell.empty() || cell.name().isBlank()) continue;
            if (isRevealedPair(cell)) {
                if (!isPowerupTile(cell)) {
                    revealedByKey.computeIfAbsent(pairKey(cell), k -> new ArrayList<>()).add(slot);
                }
                continue;
            }
            if (cell.name().startsWith("Next button is instantly rewarded")) {
                b.armedText = true;
            }
            if (knownSuperpairsCells.containsKey(slot)) {
                b.coveredKnown.add(slot);
            } else if (!superpairsPowerupSlotsSeen.contains(slot) && !isDyeFamilyItem(cell) && !isPowerupTile(cell)) {
                b.unknown.add(slot);
            }
        }
        // Two face-up tiles of one kind are a claimed pair (both stay up only on a match). An odd one out is the current
        // turn's first click: the most recently clicked of them.
        Map<String, Integer> unclaimed = new HashMap<>();
        Map<String, Cell> sample = new HashMap<>();
        for (Map.Entry<String, List<Integer>> entry : revealedByKey.entrySet()) {
            List<Integer> slots = entry.getValue();
            Integer open = null;
            if (slots.size() % 2 == 1) {
                open = slots.get(0);
                for (int slot : slots) {
                    if (superpairsClickedAtMs.getOrDefault(slot, 0L) > superpairsClickedAtMs.getOrDefault(open, 0L)) {
                        open = slot;
                    }
                }
                b.open.add(open);
                unclaimed.merge(entry.getKey(), 1, Integer::sum);
                sample.putIfAbsent(entry.getKey(), bySlot.get(open));
            }
            for (int slot : slots) {
                if (open == null || slot != open) {
                    b.claimed.add(slot);
                }
            }
        }
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (!b.coveredKnown.contains(slot)) continue;
            Cell known = knownSuperpairsCells.get(slot);
            String key = pairKey(known);
            unclaimed.merge(key, 1, Integer::sum);
            sample.putIfAbsent(key, known);
        }
        for (Map.Entry<String, Integer> entry : unclaimed.entrySet()) {
            if (entry.getValue() % 2 == 1) {
                b.singles.add(sample.get(entry.getKey()));
                b.singleKeys.add(entry.getKey());
            }
        }
        return b;
    }

    /** The next covered tile never clicked or seen, in snake order, or null once there is none. */
    private Integer nextExploreSlot(Map<Integer, Cell> bySlot) {
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (superpairsRevealAttempted.contains(slot) || queuedPairSlots.contains(slot) || knownSuperpairsCells.containsKey(slot)) continue;
            Cell cell = bySlot.get(slot);
            if (cell == null) continue;
            // Same border-filler exclusion as superpairsSuggestedExploreSlot - never worth a click.
            if (isRevealedPair(cell) || isDyeFamilyItem(cell) || isPowerupTile(cell) || cell.name().isBlank()) continue;
            return slot;
        }
        return null;
    }

    /** Neither plain XP nor a kind he skips nor held back by Explore Before Claiming ({@link #isLowValueDeferred}):
     *  books, Titanic bottles, items, pets other than Guardians. */
    private static boolean isMoney(Cell cell) {
        return !isSuperpairsXpTile(cell) && !isUserSkipped(cell) && !isLowValueDeferred(cell);
    }

    /**
     * Whether the deferred rewards may be taken now. Skipped kinds and, with
     * Skip Plain XP on, XP wait for this. It opens when every tile has been turned over, or when the counting says no
     * money can still be found: at most one unknown tile that is not a known single's partner (so no hidden pair,
     * see {@link BoardFacts}) and no money single whose partner is still out there. What is left to find then is
     * only partners of skipped/XP singles and a powerup, so turning those over first would only spend the clicks the
     * deferred rewards need.
     */
    private static boolean deferredMayGo(BoardFacts board, boolean explored) {
        return explored || (board.consistent() && board.hidden() <= 1 && !board.anyMoneySingle());
    }

    /**
     * A turn's FIRST click (no tile turned over). In order: a known money pair; with "Every Pair" XP only when the
     * clicks left are down to what the known XP pairs need (money over XP, and a known XP pair is risked only by
     * Explore Before Claiming, {@link #exploreBeatsSmallestPair}); a new tile while money may still be found; then
     * the end: the deduced powerup, skipped pairs, XP pairs (highest first), the remaining tiles, and finally the
     * last-resort spend.
     */
    private OptionalInt firstClickOfTurn(Map<Integer, Cell> bySlot, BoardFacts board, boolean valuableOnly, int remaining) {
        Integer reveal = nextExploreSlot(bySlot);
        boolean deferredGo = deferredMayGo(board, reveal == null);
        // One click left finishes no pair; a new tile might still be a "+N Clicks" powerup.
        if (remaining == 1 && reveal != null) {
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        OptionalInt t7 = t7FirstClick(board, reveal);
        if (t7.isPresent()) {
            return t7;
        }
        OptionalInt money = matchKnownPair(board, ExperimentSolver::isMoney, "money");
        if (money.isPresent()) {
            return money;
        }
        // Every unknown tile is the partner of a known single and every single is money (one square left and one
        // single is the smallest case): whatever tile turns over, the second click claims money. As sure as a
        // known money pair, so it goes ahead of XP.
        if (reveal != null && board.consistent() && board.hidden() == 0 && !board.singles.isEmpty()
                && board.singles.stream().allMatch(ExperimentSolver::isMoney)) {
            if (board.unknown.size() == 1 && !logOnce("deduced-pair:" + reveal)) {
                LOGGER.info("Superpairs: slot {} is the last unknown tile and '{}' the only single - it is its partner",
                        reveal, board.singles.get(0).name());
            }
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        if (!deferredGo) {
            // Explore Before Claiming's held-back money is still money: once the clicks left no longer cover every
            // known held-back pair (and, in "Every Pair", every known XP pair) plus a full exploring turn, the most
            // valuable held-back pair is claimed now, ahead of any XP - "then goes back for them" must not mean losing
            // them to the click count.
            int heldPairs = countKnownPairs(board, ExperimentSolver::isLowValueDeferred);
            int wantedXpPairs = valuableOnly ? 0 : countKnownPairs(board, ExperimentSolver::isSuperpairsXpTile);
            if (heldPairs > 0 && remaining >= 0 && remaining < 2 * (heldPairs + wantedXpPairs) + 2) {
                OptionalInt held = matchBestLowValuePair(board);
                if (held.isPresent()) {
                    return held;
                }
            }
        }
        if (!valuableOnly && !deferredGo) {
            // "Every Pair": XP is wanted, after money. With the clicks left unreadable, as before: take it at once.
            // Otherwise keep exploring while the clicks left cover every known XP pair plus a full exploring turn
            // (a turn's first click commits its second), and take the best XP pair once they no longer would: a board
            // has more tiles than clicks, so waiting for the last tile would lose every pair found.
            // Once nothing better is left to find this is skipped and the end order below (skipped, then XP) runs.
            int xpPairs = countKnownPairs(board, ExperimentSolver::isSuperpairsXpTile);
            int heldPairs = countKnownPairs(board, ExperimentSolver::isLowValueDeferred);
            if (xpPairs > 0 && (remaining < 0 || remaining < 2 * (xpPairs + heldPairs) + 2)
                    && !exploreBeatsSmallestPair(board, remaining)) {
                OptionalInt xp = matchHighestValueDyePair(board);
                if (xp.isPresent()) {
                    return xp;
                }
            }
        }
        if (reveal != null && !deferredGo) {
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        if (reveal != null && board.unknown.size() > 0 && !logOnce("explored-by-count")) {
            LOGGER.info("Superpairs: no money left to find - {} unknown tile(s), {} known single(s) {} - taking the "
                    + "deferred rewards before turning the rest over", board.unknown.size(), board.singles.size(),
                    board.singles.stream().map(Cell::name).toList());
        }
        // The one unknown tile is a powerup: turn it over first when that cannot cost a deferred pair - it may be
        // "+N Clicks", which pays for itself.
        Integer powerup = board.deducedPowerup();
        if (powerup != null && powerup.equals(reveal)) {
            int deferredPairs = countKnownPairs(board, ExperimentSolver::isUserSkipped)
                    + countKnownPairs(board, ExperimentSolver::isSuperpairsXpTile)
                    + countKnownPairs(board, ExperimentSolver::isLowValueDeferred);
            if (remaining < 0 || remaining - 1 >= 2 * deferredPairs) {
                LOGGER.info("Superpairs: slot {} is the last unknown tile and every known tile is paired - it can only "
                        + "be a powerup; turning it over", powerup);
                superpairsRevealAttempted.add(powerup);
                return OptionalInt.of(powerup);
            }
        }
        // Explore Before Claiming: the money it held back goes first, most valuable first.
        OptionalInt lowValueMatch = matchBestLowValuePair(board);
        if (lowValueMatch.isPresent()) {
            return lowValueMatch;
        }
        OptionalInt skippedMatch = matchSkippedPair(board);
        if (skippedMatch.isPresent()) {
            return skippedMatch;
        }
        OptionalInt dyeMatch = matchHighestValueDyePair(board);
        if (dyeMatch.isPresent()) {
            return dyeMatch;
        }
        if (reveal != null) {
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        // A click could be left unspent (e.g. one leftover known tile whose partner was claimed elsewhere): spend it.
        return clickAnyRemainingKnownTile(board);
    }

    /**
     * A turn's SECOND click: {@code open} is turned over, and this click either matches it or covers both back up.
     * The open tile's partner, when known (or deduced: the only unknown tile left), is claimed if its kind may be
     * taken now. A deferred kind is still claimed when the count says a reveal here would learn nothing
     * ({@code hidden() == 0}: no powerup or new kind left; the reveal could not match the open tile, and its partner's
     * claim would cost a full turn later anyway) - this click is spent either way, so the claim costs nothing. Otherwise
     * a new tile is turned over (it may be the open tile's partner); with none left and no partner, the open tile's
     * partner was claimed already and the turn is closed on a harmless known tile.
     */
    private OptionalInt secondClickOfTurn(int open, Map<Integer, Cell> bySlot, BoardFacts board, boolean valuableOnly) {
        Cell openCell = bySlot.get(open);
        // The dye (always) or a T7 (T7 Drops First) is known and the open tile is another kind - claim nothing. Turn a
        // new tile over (it may be the partner), or with none left close the turn on the focused tile itself.
        Integer t7Reveal = nextExploreSlot(bySlot);
        Integer t7Slot = activeT7(board, t7Reveal);
        if (t7Slot != null && pairKey(knownSuperpairsCells.get(t7Slot)).equals(pairKey(openCell))) {
            t7Slot = null;
        }
        if (t7Slot != null) {
            if (t7Reveal != null) {
                superpairsRevealAttempted.add(t7Reveal);
                return OptionalInt.of(t7Reveal);
            }
            LOGGER.info("Superpairs: slot {} is turned over but '{}' (slot {}) comes first; closing the turn on it",
                    open, knownSuperpairsCells.get(t7Slot).name(), t7Slot);
            return OptionalInt.of(t7Slot);
        }
        String key = pairKey(openCell);
        Integer partner = null;
        // Queued slots count here: a tile of the open one's kind can only match it, so a pair that failed once
        // (its first click never landed) is finished now rather than left blocked.
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (slot == open || !board.coveredKnown.contains(slot)) continue;
            if (pairKey(knownSuperpairsCells.get(slot)).equals(key)) {
                partner = slot;
                break;
            }
        }
        boolean deduced = false;
        if (partner == null && board.consistent() && board.unknown.size() == 1 && board.singleKeys.contains(key)
                && board.singles.size() == 1) {
            partner = board.unknown.get(0);
            deduced = true;
        }
        Integer reveal = nextExploreSlot(bySlot);
        if (partner != null) {
            boolean wanted = isMoney(openCell)
                    || (isSuperpairsXpTile(openCell) && !valuableOnly)
                    || deferredMayGo(board, reveal == null);
            boolean nothingToLearn = board.consistent() && board.hidden() == 0;
            if (wanted || nothingToLearn || reveal == null || deduced) {
                queuedPairSlots.add(open);
                queuedPairSlots.add(partner);
                if (deduced) {
                    superpairsRevealAttempted.add(partner);
                }
                LOGGER.info("Superpairs: slot {} is turned over - matching it with {}slot {} (name='{}'){}", open,
                        deduced ? "the last unknown tile, " : "", partner, openCell.name(),
                        wanted ? "" : " - a deferred kind, but this click is spent either way and a reveal would learn nothing");
                return OptionalInt.of(partner);
            }
        }
        if (reveal != null) {
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        // Its partner is gone (claimed with an Instant Find): close the turn on another kind so nothing is claimed.
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (!board.coveredKnown.contains(slot) || queuedPairSlots.contains(slot)) continue;
            Cell known = knownSuperpairsCells.get(slot);
            if (pairKey(known).equals(key)) continue;
            queuedPairSlots.add(slot);
            superpairsSingleSpendSlot = slot;
            LOGGER.info("Superpairs: slot {} (name='{}') has no partner left - closing the turn on slot {} (name='{}')",
                    open, openCell.name(), slot, known.name());
            return OptionalInt.of(slot);
        }
        return OptionalInt.empty();
    }

    private boolean logOnce(String what) {
        return !superpairsLoggedOnce.add(what);
    }

    /**
     * The covered, unqueued tile the board is focused on, or null: the Nadeshiko Dye always
     * ({@link #isPriorityDye}, "the most important drop"), else a T7 book while T7 Drops First is on.
     */
    private Integer activeT7(BoardFacts board, Integer reveal) {
        Integer dye = focusSlot(board, reveal, ExperimentSolver::isPriorityDye);
        return dye != null ? dye : t7First() ? focusSlot(board, reveal, ExperimentSolver::isT7Drop) : null;
    }

    /**
     * The covered, unqueued tile of a kind {@code kind} accepts, to focus, or null. Snake order, a kind whose pair is
     * already known first. Only while it can still be had: its pair is known, a new tile is left to turn over
     * ({@code reveal}), or it is the only single and one unknown tile is left (that tile is its partner). Otherwise
     * null, so a drop whose partner cannot be found never stalls the board.
     */
    private Integer focusSlot(BoardFacts board, Integer reveal, java.util.function.Predicate<Cell> kind) {
        Map<String, Integer> firstOfKind = new HashMap<>();
        Integer single = null;
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (!board.coveredKnown.contains(slot) || queuedPairSlots.contains(slot)) continue;
            Cell known = knownSuperpairsCells.get(slot);
            if (!kind.test(known)) continue;
            Integer first = firstOfKind.putIfAbsent(pairKey(known), slot);
            if (first != null) {
                return first;
            }
            if (single == null) {
                single = slot;
            }
        }
        if (single == null) {
            return null;
        }
        String key = pairKey(knownSuperpairsCells.get(single));
        boolean deducible = board.consistent() && board.unknown.size() == 1 && board.singles.size() == 1
                && board.singleKeys.contains(key);
        return reveal != null || deducible ? single : null;
    }

    /**
     * A turn's first click under T7 Drops First: a known T7 pair is queued; while a lone T7's partner is hidden, a new
     * tile is turned over (the second click claims the T7 if that was its partner, else explores again); only when no
     * new tile is left (its partner deduced) is the lone T7 itself turned over. Empty when the setting is off or no T7
     * is in play.
     */
    private OptionalInt t7FirstClick(BoardFacts board, Integer reveal) {
        Integer slot = activeT7(board, reveal);
        if (slot == null) {
            return OptionalInt.empty();
        }
        Cell t7 = knownSuperpairsCells.get(slot);
        OptionalInt pair = matchKnownPair(board, c -> pairKey(c).equals(pairKey(t7)), "T7");
        if (pair.isPresent()) {
            return pair;
        }
        // Partner still hidden: the first click turns over a NEW tile, not the known T7. If it is the partner, the second
        // click claims the T7; if not, the second click explores again (secondClickOfTurn). Two new tiles a turn, where
        // reopening the T7 first searched only one.
        if (reveal != null) {
            if (!logOnce("t7-search:" + pairKey(t7))) {
                LOGGER.info("Superpairs: '{}' at slot {} comes first - searching for its partner with both clicks",
                        t7.name(), slot);
            }
            superpairsRevealAttempted.add(reveal);
            return OptionalInt.of(reveal);
        }
        if (!logOnce("t7-focus:" + pairKey(t7))) {
            LOGGER.info("Superpairs: '{}' at slot {} is claimed before anything else", t7.name(), slot);
        }
        return OptionalInt.of(slot);
    }

    /** The group of two or more members whose first member is worth the most (the earliest on a tie), or null. */
    private static <T> List<T> bestGroup(java.util.Collection<List<T>> groups, java.util.function.ToDoubleFunction<T> value) {
        List<T> best = null;
        double bestValue = -1;
        for (List<T> group : groups) {
            if (group.size() < 2) continue;
            double v = value.applyAsDouble(group.get(0));
            if (v > bestValue) {
                bestValue = v;
                best = group;
            }
        }
        return best;
    }

    /** Queues a known pair: {@code first} is clicked now, {@code second} after it. */
    private void queuePair(int first, int second) {
        queuedPairSlots.add(first);
        queuedPairSlots.add(second);
        pairClicks.add(second);
        superpairsPairFirstSlot = first;
    }

    /** Explore Before Claiming's held-back money: the known pair worth the most coins, queued like any pair. */
    private OptionalInt matchBestLowValuePair(BoardFacts board) {
        Map<String, List<Integer>> byKey = new java.util.LinkedHashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = knownSuperpairsCells.get(slot);
            if (cell == null || queuedPairSlots.contains(slot) || !board.coveredKnown.contains(slot)
                    || !isLowValueDeferred(cell)) continue;
            byKey.computeIfAbsent(pairKey(cell), k -> new ArrayList<>()).add(slot);
        }
        List<Integer> best = bestGroup(byKey.values(), slot -> coinValue(knownSuperpairsCells.get(slot)));
        if (best == null) {
            return OptionalInt.empty();
        }
        int first = best.get(0);
        int second = best.get(1);
        queuePair(first, second);
        LOGGER.info("Superpairs: collecting held-back pair slot {} with slot {} (name='{}', {} coins)",
                first, second, knownSuperpairsCells.get(first).name(), Math.round(coinValue(knownSuperpairsCells.get(first))));
        return OptionalInt.of(first);
    }

    /** Known, covered, unqueued pairs whose kind passes {@code kind}. */
    private int countKnownPairs(BoardFacts board, java.util.function.Predicate<Cell> kind) {
        Map<String, Integer> counts = new HashMap<>();
        for (int slot : board.coveredKnown) {
            Cell known = knownSuperpairsCells.get(slot);
            if (queuedPairSlots.contains(slot) || !kind.test(known)) continue;
            counts.merge(pairKey(known), 1, Integer::sum);
        }
        int pairs = 0;
        for (int n : counts.values()) {
            pairs += n / 2;
        }
        return pairs;
    }

    /** Queues the first known, covered, unqueued pair (snake order) whose kind passes {@code kind}. */
    private OptionalInt matchKnownPair(BoardFacts board, java.util.function.Predicate<Cell> kind, String what) {
        Map<String, Integer> firstSeenThisPass = new HashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (queuedPairSlots.contains(slot) || !board.coveredKnown.contains(slot)) continue;
            Cell known = knownSuperpairsCells.get(slot);
            if (!kind.test(known)) continue;
            String key = pairKey(known);
            Integer first = firstSeenThisPass.putIfAbsent(key, slot);
            if (first != null) {
                queuePair(first, slot);
                // Diagnostic: logs both slots' full remembered identity, to tell a key collision from something else.
                LOGGER.info("Superpairs queuing {} pair: slot {} (itemId={}, name='{}') with slot {} "
                                + "(itemId={}, name='{}') on key '{}'", what,
                        first, knownSuperpairsCells.get(first).itemId(), knownSuperpairsCells.get(first).name(),
                        slot, known.itemId(), known.name(), key);
                return OptionalInt.of(first);
            }
        }
        // Diagnostic: a kind known twice, unclaimed, with no pair queued; logs why once per kind per board.
        Map<String, List<Integer>> byKey = new HashMap<>();
        for (int slot : board.coveredKnown) {
            Cell known = knownSuperpairsCells.get(slot);
            if (kind.test(known)) {
                byKey.computeIfAbsent(pairKey(known), k -> new ArrayList<>()).add(slot);
            }
        }
        for (Map.Entry<String, List<Integer>> entry : byKey.entrySet()) {
            if (entry.getValue().size() >= 2 && !logOnce("unqueued:" + entry.getKey())) {
                LOGGER.warn("Superpairs: key '{}' known at slots {} but no pair was queued - queuedPairSlots={}",
                        entry.getKey(), entry.getValue(), queuedPairSlots);
            }
        }
        return OptionalInt.empty();
    }

    /** Last-resort fallback once nothing else is left to explore or match: spends a click that would go unused on any
     *  still-available known tile (valuable or dye). */
    private OptionalInt clickAnyRemainingKnownTile(BoardFacts board) {
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (queuedPairSlots.contains(slot)) continue;
            // Covered only: a claimed tile ignores clicks, and spending on one looped forever (no click used, the
            // confirm timed out, the slot was freed and picked again).
            if (board.coveredKnown.contains(slot)) {
                queuedPairSlots.add(slot);
                // See superpairsSingleSpendSlot: no known partner, so observeSuperpairs frees this slot when the click resolves.
                superpairsSingleSpendSlot = slot;
                Cell known = knownSuperpairsCells.get(slot);
                LOGGER.info("Superpairs: last-resort single-spend on slot {} (itemId={}, name='{}') - "
                                + "no known partner, spending an otherwise-unused click",
                        slot, known.itemId(), known.name());
                return OptionalInt.of(slot);
            }
        }
        return OptionalInt.empty();
    }

    /** A known pair of a skipped reward kind ({@link #isUserSkipped}), queued exactly like a normal pair - used only
     *  once {@link #deferredMayGo}. */
    private OptionalInt matchSkippedPair(BoardFacts board) {
        Map<String, List<Cell>> byKey = new java.util.LinkedHashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = knownSuperpairsCells.get(slot);
            if (cell == null || queuedPairSlots.contains(slot) || !board.coveredKnown.contains(slot) || !isUserSkipped(cell)) continue;
            byKey.computeIfAbsent(pairKey(cell), k -> new ArrayList<>()).add(cell);
        }
        for (List<Cell> group : byKey.values()) {
            if (group.size() < 2) continue;
            int first = group.get(0).slot();
            int second = group.get(1).slot();
            queuePair(first, second);
            LOGGER.info("Superpairs: board explored, collecting skipped reward pair slot {} with slot {} (name='{}')",
                    first, second, group.get(0).name());
            return OptionalInt.of(first);
        }
        return OptionalInt.empty();
    }

    /** Matches the known, unclaimed XP pair worth the most XP (by the amount in its name, see {@link #xpValue}),
     *  last in the priority order. */
    private OptionalInt matchHighestValueDyePair(BoardFacts board) {
        List<Cell> bestPair = bestGroup(knownXpTiles(board).values(), ExperimentSolver::xpValue);
        if (bestPair == null) {
            return OptionalInt.empty();
        }
        int first = bestPair.get(0).slot();
        int second = bestPair.get(1).slot();
        queuePair(first, second);
        LOGGER.info("Superpairs: matching XP pair slot {} with slot {} (name='{}'), {} tile(s) still unknown",
                first, second, bestPair.get(0).name(), board.unknown.size());
        return OptionalInt.of(first);
    }

    /** Known, covered, unqueued XP tiles by kind, in snake order. */
    private Map<String, List<Cell>> knownXpTiles(BoardFacts board) {
        Map<String, List<Cell>> byKey = new java.util.LinkedHashMap<>();
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            Cell cell = knownSuperpairsCells.get(slot);
            if (cell == null || !board.coveredKnown.contains(slot) || !isSuperpairsXpTile(cell) || queuedPairSlots.contains(slot)) continue;
            byKey.computeIfAbsent(pairKey(cell), k -> new ArrayList<>()).add(cell);
        }
        return byKey;
    }

    /**
     * Explore Before Claiming, once the clicks left no longer cover an exploring turn on top of the known XP pairs:
     * whether one more turn is still worth the pair it costs. Its first click lands on any unknown tile alike; on the
     * partner of a known XP single the second click claims that single, and the pair given up is the smallest one the
     * clicks left would have covered. So the singles' XP, spread over the unknown tiles, is weighed against that pair.
     * A new kind, a powerup and any other partner count as nothing, which only understates the turn.
     */
    private boolean exploreBeatsSmallestPair(BoardFacts board, int remaining) {
        if (remaining < 2 || board.unknown.isEmpty() || !ExperimentsConfig.getInstance().isSuperpairsExploreFirst()) {
            return false;
        }
        List<Double> pairs = new ArrayList<>();
        double singles = 0;
        for (List<Cell> kind : knownXpTiles(board).values()) {
            double xp = xpValue(kind.get(0));
            for (int i = 0; i < kind.size() / 2; i++) {
                pairs.add(xp);
            }
            if (kind.size() % 2 == 1) {
                singles += xp;
            }
        }
        if (pairs.isEmpty()) {
            return false;
        }
        pairs.sort(Comparator.reverseOrder());
        double stake = pairs.get(Math.min(remaining / 2, pairs.size()) - 1);
        boolean explore = singles > board.unknown.size() * stake;
        if (explore && !logOnce("explore-turn:" + remaining)) {
            LOGGER.info("Superpairs: {} click(s) left, exploring one more turn - known singles worth {} XP over {} unknown "
                    + "tile(s) beat the {} XP pair it may cost", remaining, Math.round(singles), board.unknown.size(), Math.round(stake));
        }
        return explore;
    }

    /** @return the best target for a guaranteed-match bonus click: ANY known non-dye single in snake order (no whitelist, see
     *  {@link #isValuablePair}). Money before XP; among money a tile whose partner is unseen first, among XP the largest.
     *  Covered, unclaimed tiles only; the rewards Explore Before Claiming holds back ({@link #bestHeldBackTarget}) and then
     *  the top dye only when pairing everything. Empty if nothing is known. */
    private OptionalInt bestKnownSingleTarget(boolean valuableOnly, BoardFacts board, String openKey) {
        Integer moneyPairMember = null;
        Integer openPartner = null;
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (queuedPairSlots.contains(slot) || !board.coveredKnown.contains(slot)) continue;
            Cell known = knownSuperpairsCells.get(slot);
            // A powerup's matched click CLAIMS the reward, so a skipped kind must never be its target.
            if (!isMoney(known)) continue;
            String key = pairKey(known);
            // The turned-over tile's own partner last: a plain second click claims that pair anyway, so the
            // automatic match is worth more on any other pair.
            if (key.equals(openKey)) {
                if (openPartner == null) {
                    openPartner = slot;
                }
                continue;
            }
            if (board.singleKeys.contains(key)) {
                return OptionalInt.of(slot);
            }
            if (moneyPairMember == null) {
                moneyPairMember = slot;
            }
        }
        if (moneyPairMember != null) {
            return OptionalInt.of(moneyPairMember);
        }
        if (openPartner != null) {
            return OptionalInt.of(openPartner);
        }
        if (!valuableOnly) {
            Integer heldBack = bestHeldBackTarget(board, openKey);
            if (heldBack != null) {
                return OptionalInt.of(heldBack);
            }
            Integer bestDyeSlot = null;
            double bestDyeValue = -1;
            for (int slot : SUPERPAIRS_SNAKE_ORDER) {
                Cell cell = knownSuperpairsCells.get(slot);
                if (cell == null || !board.coveredKnown.contains(slot) || !isSuperpairsXpTile(cell) || queuedPairSlots.contains(slot)) continue;
                if (xpValue(cell) > bestDyeValue) {
                    bestDyeValue = xpValue(cell);
                    bestDyeSlot = slot;
                }
            }
            if (bestDyeSlot != null) {
                return OptionalInt.of(bestDyeSlot);
            }
        }
        return OptionalInt.empty();
    }

    /** The most valuable covered tile Explore Before Claiming holds back, one whose partner is unseen before a known pair, or
     *  null. Never the turned-over tile's own partner ({@code openKey}): a plain second click claims that pair anyway. */
    private Integer bestHeldBackTarget(BoardFacts board, String openKey) {
        Integer best = null;
        boolean bestIsSingle = false;
        for (int slot : SUPERPAIRS_SNAKE_ORDER) {
            if (queuedPairSlots.contains(slot) || !board.coveredKnown.contains(slot)) continue;
            Cell cell = knownSuperpairsCells.get(slot);
            if (!isLowValueDeferred(cell) || pairKey(cell).equals(openKey)) continue;
            boolean single = board.singleKeys.contains(pairKey(cell));
            if (best == null || (single == bestIsSingle ? coinValue(cell) > coinValue(knownSuperpairsCells.get(best)) : single)) {
                best = slot;
                bestIsSingle = single;
            }
        }
        return best;
    }

    /**
     * Where an armed Instant Find's click goes: the best known target ({@link #bestKnownSingleTarget}: money whose
     * partner is unseen, then a known money pair, then - "Every Pair" - the best held-back reward and the biggest XP),
     * except that the turned-over tile's own partner gives way to an unknown tile (a plain second click claims that
     * pair anyway, and the match on an unknown tile claims whatever pair it is). Then an unknown tile; then, once
     * {@link #deferredMayGo}, a held-back reward, a skipped kind and XP; empty if nothing at all is covered.
     */
    private OptionalInt armedTarget(Map<Integer, Cell> bySlot, BoardFacts board, boolean valuableOnly) {
        String openKey = board.open.size() == 1 ? pairKey(bySlot.get(board.open.get(0))) : null;
        Integer reveal = nextExploreSlot(bySlot);
        // The automatic match claims the dye (always), else a T7 (T7 Drops First), whatever else is known. When the
        // focused drop is the turned-over tile and its partner is unseen, the match goes on a new tile, the only click
        // that can still claim it: a known tile of another kind would claim that kind while the dye waits.
        Cell openCell = board.open.size() == 1 ? bySlot.get(board.open.get(0)) : null;
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1 && !t7First()) break;
            for (int slot : SUPERPAIRS_SNAKE_ORDER) {
                if (!board.coveredKnown.contains(slot) || queuedPairSlots.contains(slot)) continue;
                Cell known = knownSuperpairsCells.get(slot);
                if (pass == 0 ? isPriorityDye(known) : isT7Drop(known)) {
                    return OptionalInt.of(slot);
                }
            }
            boolean openIsFocus = openCell != null && (pass == 0 ? isPriorityDye(openCell) : isT7Drop(openCell));
            if (openIsFocus && reveal != null) {
                return OptionalInt.of(reveal);
            }
        }
        OptionalInt best = bestKnownSingleTarget(valuableOnly, board, openKey);
        if (best.isPresent()) {
            boolean openPartner = openKey != null && pairKey(knownSuperpairsCells.get(best.getAsInt())).equals(openKey);
            if (!openPartner || reveal == null) {
                return best;
            }
        }
        if (reveal != null) {
            return OptionalInt.of(reveal);
        }
        if (deferredMayGo(board, true)) {
            Integer heldBack = bestHeldBackTarget(board, null);
            if (heldBack != null) {
                return OptionalInt.of(heldBack);
            }
            for (int slot : SUPERPAIRS_SNAKE_ORDER) {
                if (board.coveredKnown.contains(slot) && !queuedPairSlots.contains(slot) && isUserSkipped(knownSuperpairsCells.get(slot))) {
                    return OptionalInt.of(slot);
                }
            }
            Integer bestXp = null;
            for (int slot : SUPERPAIRS_SNAKE_ORDER) {
                Cell cell = knownSuperpairsCells.get(slot);
                if (cell == null || !board.coveredKnown.contains(slot) || queuedPairSlots.contains(slot) || !isSuperpairsXpTile(cell)) continue;
                if (bestXp == null || xpValue(cell) > xpValue(knownSuperpairsCells.get(bestXp))) {
                    bestXp = slot;
                }
            }
            if (bestXp != null) {
                return OptionalInt.of(bestXp);
            }
        }
        return OptionalInt.empty();
    }

    /** The Superpairs board's "Remaining Clicks: N" (slot 4 on Hypixel), or -1 when no such item is showing. */
    private static int superpairsRemainingClicks(List<Cell> cells) {
        for (Cell cell : cells) {
            if (cell.slot() >= 9 && cell.slot() <= 44) continue;
            int remaining = ExperimentsProfitTracker.parseRemainingClicks(cell.name());
            if (remaining >= 0) {
                return remaining;
            }
        }
        return -1;
    }

    /**
     * The identity two tiles must share to be a pair: item and name, plus for a tile named just "Enchanted Book"
     * the enchant from its lore ({@link #itemLabel}) - the name alone would make Power VI and Sharpness V one kind,
     * which pairs two different books and throws off every count in {@link #readBoard}.
     */
    static String pairKey(Cell cell) {
        String key = cell.itemId() + "|" + cell.name();
        if (SECTION_CODE.matcher(cell.name()).replaceAll("").trim().equals("Enchanted Book")) {
            key += "|" + itemLabel(cell);
        }
        return key;
    }

    /** "+479,095 XP" or "144k Enchanting Exp" -> the amount, digits bounded; "1.5M" reads as 1,500,000. */
    private static final Pattern XP_VALUE = Pattern.compile("^\\+?([\\d,]{1,15})(\\.\\d{1,3})?\\s?([kKmM]?)");

    /** The XP a tile is worth, from its name; its stack count when the name carries no amount. */
    static double xpValue(Cell cell) {
        java.util.regex.Matcher m = XP_VALUE.matcher(SECTION_CODE.matcher(cell.name()).replaceAll("").trim());
        if (m.find()) {
            String digits = m.group(1).replace(",", "");
            if (!digits.isEmpty()) {
                double value = Double.parseDouble(digits + (m.group(2) == null ? "" : m.group(2)));
                String unit = m.group(3).toLowerCase(Locale.ROOT);
                return unit.equals("k") ? value * 1_000 : unit.equals("m") ? value * 1_000_000 : value;
            }
        }
        return cell.count();
    }

    /** The bonus tile's wording and amount vary, so this matches the one word both variants share ("powerup"). */
    private static boolean isPowerupTile(Cell cell) {
        return cell.lore() != null && cell.lore().toLowerCase(Locale.ROOT).contains("powerup");
    }

    /** Reward tiles vary in item type, so valuable is not whitelisted: the plain "Experience" reward always renders as a
     *  dye-family item ({@link #isDyeFamilyItem}), so this blacklists those and treats everything else as valuable. */
    private static boolean isValuablePair(Cell cell) {
        return !isSuperpairsXpTile(cell);
    }

    /**
     * A reward tile the player chose never to claim (two separate switches). LAST priority, not forbidden:
     * never paired or a powerup's target while the board is being explored, then collected by
     * {@link #matchSkippedPair} once everything is unveiled if clicks are left.
     * An unpaired reveal claims nothing, so revealing it while exploring is fine.
     * By NAME, color codes already stripped: "Grand Experience Bottle" (a Titanic is "Titanic Experience
     * Bottle", so it can't match), and any pet tile whose name holds "Guardian" (every rarity shares the name).
     */
    private static boolean isUserSkipped(Cell cell) {
        if (cell == null || cell.name() == null) {
            return false;
        }
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        String name = cell.name();
        if (cfg.isSkipGrandExpBottles() && name.contains("Grand Experience Bottle")) {
            return true;
        }
        if (cfg.isSkipGuardianPets() && name.contains("Guardian")) {
            return true;
        }
        return cfg.isSkipMetaphysicalSerums() && name.contains("Metaphysical Serum");
    }

    /** The Superpairs drop the T7 rule counts as T7 besides the books: the Experimentation Table's mega-rare dye
     *  (rngmeter/RngItemData EXPERIMENTATION_TABLE "Tier 5", DYE_NADESHIKO; armourdye/HypixelDyes; the wiki's
     *  Nadeshiko Dye page lists Superpairs at Supreme, Transcendent and Metaphysical as its only source). */
    static final String T7_DYE_NAME = "Nadeshiko Dye";

    private static boolean t7First() {
        return ExperimentsConfig.getInstance().isSuperpairsT7First();
    }

    /** The {@link #T7_DYE_NAME} tile, the most important drop: whenever the board shows it,
     *  every other choice stops until it is claimed, whatever the settings. */
    static boolean isPriorityDye(Cell cell) {
        return cell != null && cell.name() != null
                && SECTION_CODE.matcher(cell.name()).replaceAll("").contains(T7_DYE_NAME);
    }

    /** What the board is focused on claiming: the dye always, a T7 book while T7 Drops First is on. */
    private static boolean isFocusDrop(Cell cell) {
        return isPriorityDye(cell) || (t7First() && isT7Drop(cell));
    }

    /** The enchant on a book tile as printed ("Power VII"), from its name or lore; null for anything else. */
    private static String enchantText(Cell cell) {
        String name = SECTION_CODE.matcher(cell.name()).replaceAll("").trim();
        java.util.regex.Matcher wrapped = BOOK_WRAPPER.matcher(name);
        if (wrapped.matches()) {
            String inner = wrapped.group(1).trim();
            return ENCHANT_LINE.matcher(inner).matches() ? inner : null;
        }
        if (!name.toLowerCase(Locale.ROOT).startsWith("enchanted book")) {
            return ENCHANT_LINE.matcher(name).matches() ? name : null;
        }
        if (cell.lore() == null) {
            return null;
        }
        for (String line : cell.lore().split("\n")) {
            String stripped = SECTION_CODE.matcher(line).replaceAll("").trim();
            if (ENCHANT_LINE.matcher(stripped).matches()) {
                return stripped;
            }
        }
        return null;
    }

    /**
     * A T7 drop: a book whose enchant is at its true max and that max is VII - the level Enchant
     * Colors paints Perfect ({@code EnchantColorsDefaults.TIERS}, level >= maxLevel) - or the {@link #T7_DYE_NAME}.
     * Max-V enchants (Life Steal V, Chance V, Drain V) are Perfect too but are not T7, so they are left out.
     */
    static boolean isT7Drop(Cell cell) {
        if (cell == null || cell.name() == null) {
            return false;
        }
        if (isPriorityDye(cell)) {
            return true;
        }
        String enchant = enchantText(cell);
        if (enchant == null) {
            return false;
        }
        java.util.regex.Matcher m = ENCHANT_LINE.matcher(enchant);
        if (!m.matches()) {
            return false;
        }
        String levelText = m.group(2);
        int level = Character.isDigit(levelText.charAt(0)) ? Integer.parseInt(levelText) : romanLevel(levelText);
        String key = m.group(1).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        int[] tier = com.killer560.hub.enchantcolors.EnchantColorsDefaults.TIERS.get(key);
        return tier != null && tier[1] >= 7 && level >= tier[1];
    }

    /** "VII" -> 7 for the at most seven numerals {@link #ENCHANT_LINE} allows. Here rather than the profit tracker's
     *  copy so the T7 test needs no tracker (whose class setup reads the config folder). */
    private static int romanLevel(String roman) {
        int total = 0;
        int prev = 0;
        for (int i = roman.length() - 1; i >= 0; i--) {
            int v = switch (roman.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                case 'L' -> 50;
                case 'C' -> 100;
                default -> 0;
            };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    /** Coin values by pair key, for the Explore Before Claiming threshold. Only real prices are kept, so a tile
     *  read before the prices arrived is priced again later. Cleared with every board. */
    private static final Map<String, Double> VALUE_CACHE = new HashMap<>();

    /** One of this reward's coin value ({@link ExperimentsProfitTracker#unitPriceOf}), 0 when it cannot be priced. */
    static double coinValue(Cell cell) {
        String key = pairKey(cell);
        Double cached = VALUE_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String enchant = enchantText(cell);
        Double price = ExperimentsProfitTracker.unitPriceOf(
                enchant != null ? enchant : SECTION_CODE.matcher(cell.name()).replaceAll("").trim());
        if (price == null) {
            return 0;
        }
        VALUE_CACHE.put(key, price);
        return price;
    }

    /**
     * Explore Before Claiming: ignore what it would grab until enough of the board is seen, then go back for it.
     * A reward worth no more than the threshold waits exactly like a
     * skipped kind ({@link #deferredMayGo}), and is collected before the skipped kinds and XP at the end. Worth more
     * than the threshold, it is money as before. A T7 drop never waits while T7 Drops First is on. An unpriced reward
     * counts as 0 coins.
     */
    static boolean isLowValueDeferred(Cell cell) {
        if (cell == null || cell.name() == null) {
            return false;
        }
        ExperimentsConfig cfg = ExperimentsConfig.getInstance();
        if (!cfg.isSuperpairsExploreFirst() || isSuperpairsXpTile(cell) || isUserSkipped(cell)) {
            return false;
        }
        if (isFocusDrop(cell)) {
            return false;
        }
        return coinValue(cell) <= cfg.getSuperpairsSkipValueCoins();
    }

    /** "Powerup for next click!" - the lore of Instant Find, the one powerup that matches the next click. */
    private static boolean armsNextClick(Cell cell) {
        return cell.lore() != null && cell.lore().toLowerCase(Locale.ROOT).contains("next click");
    }

    private static final Pattern SUPERPAIRS_XP_NAME = Pattern.compile("\\+[\\d,]+ XP");

    /** A plain Experience reward: mostly a dye-family item named like "144k Enchanting Exp", but the big one is a lapis block
     *  named "+479,095 XP", which {@link #isDyeFamilyItem} does not cover. Kept apart because Ultrasequencer uses that one. */
    private static boolean isSuperpairsXpTile(Cell cell) {
        // The Nadeshiko Dye is a dye item and would read as XP below. It is the board's most valuable drop, in every
        // mode.
        if (isPriorityDye(cell)) {
            return false;
        }
        // By NAME first: every XP tile is named "<n>k Enchanting Exp", whatever item draws it (cocoa beans were missed by the item check).
        return cell.name().endsWith("Enchanting Exp")
                || isDyeFamilyItem(cell)
                || cell.itemId().equals("minecraft:cocoa_beans")
                || cell.itemId().equals("minecraft:lapis_block")
                || SUPERPAIRS_XP_NAME.matcher(cell.name()).matches();
    }

    private void reset(Mode selected) {
        mode = selected;
        chronomatron.clear();
        chronomatronRevealLatched = false;
        chronomatronClickIndex = 0;
        chronomatronRoundReadyAtMs = 0;
        chronomatronRoundsCompleted = 0;
        ultrasequencer.clear();
        ultrasequencerClickIndex = 0;
        ultrasequencerReady = false;
        ultrasequencerRoundReadyAtMs = 0;
        pairClicks.clear();
        superpairsPairFirstSlot = null;
        superpairsPairRetries.clear();
        queuedPairSlots.clear();
        knownSuperpairsCells.clear();
        superpairsRevealAttempted.clear();
        superpairsInstantFinds = 0;
        superpairsArmedClickSlot = null;
        superpairsSeenCovered.clear();
        superpairsSingleSpendSlot = null;
        superpairsPowerupSlotsSeen.clear();
        superpairsPowerupNames.clear();
        superpairsClickedAtMs.clear();
        superpairsTwoOpenSinceMs = 0;
        superpairsLoggedOnce.clear();
        VALUE_CACHE.clear();
        superpairsTwoOpenWarned = false;
        superpairsAwaitingConfirmSlot = null;
        superpairsAwaitingConfirmPriorCell = null;
        superpairsAwaitingConfirmSinceMs = 0;
        superpairsClickSent = false;
        // Seeded with the current time, not 0: "now - 0" is huge, which would skip the minimum-delay gate for a board's first click.
        superpairsLastClickSentAtMs = System.currentTimeMillis();
    }

    private static Cell cell(List<Cell> cells, int slot) {
        return cells.stream().filter(c -> c.slot() == slot).findFirst().orElse(null);
    }

    private static boolean isSequenceItem(Cell cell) {
        return isDyeFamilyItem(cell);
    }

    /** Dyes plus their vanilla equivalents (lapis = blue dye, bone meal = white dye): Ultrasequencer's notes, and always
     *  the form of Superpairs' plain "Experience" reward tiles, unlike every other reward category. */
    private static boolean isDyeFamilyItem(Cell cell) {
        return cell.itemId().contains("_dye")
                || cell.itemId().equals("minecraft:lapis_lazuli")
                || cell.itemId().equals("minecraft:bone_meal");
    }

    /** A covered tile is told by DISPLAY NAME against Hypixel's placeholder texts ("?", "Click any button!", "Click a second
     *  button!", "Next button is instantly rewarded!"), not item type, which does not reliably flip. {@code Cell.name()} is
     *  plain text already, so the legacy color-code prefix is not in the pattern. */
    private static final Pattern SUPERPAIRS_HIDDEN_PATTERN = Pattern.compile(
            "\\?|(?:Click a(?: seco)?n[dy]|Next) button(?: is instantly rewarded)?!?");

    // Package-private (not private) so ExperimentsFeature can reuse the exact same classification to
    // decide when to cache/overlay a real item icon over a covered slot (see its superpairsIconCache).
    static boolean isRevealedPair(Cell cell) {
        if (cell.empty() || cell.name().isBlank()) return false;
        return !SUPERPAIRS_HIDDEN_PATTERN.matcher(cell.name()).matches();
    }
}
