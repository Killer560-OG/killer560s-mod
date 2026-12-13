package com.killer560.hub.rngmeter;

import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draws the coins-per-meter-point ranking over Hypixel's own RNG Meter menus, from
 * {@link com.killer560.hub.rngmeter.mixin.AbstractContainerScreenMixin}.
 *
 * <p>Rewards are read live from the menu's slots: each lore holds either {@code "Dungeon Score: 5,000/2,105"}
 * (denominator = pity requirement) or, for the selected item, a {@code "Progress: 62.5%"} line followed by a bare
 * {@code "5,000/8k"} line. The items carry no SkyBlock ID NBT, so they are identified by display name
 * ({@link RngItemNames}).
 */
public final class RngMeterOverlay {

    // Every meter labels its progress line differently ("Dungeon Score:", "Slayer XP:", ...), so match any "XP:" or
    // "Score:" directly before "current/required". A gear tooltip's "Combat XP: 61.8M §7/ 1M" does not match.
    // The current side may be abbreviated ("1.2M/5M").
    private static final Pattern DUNGEON_SCORE_LINE = Pattern.compile("(?:XP|Score):\\s*\\d[\\d,]*(?:\\.\\d+)?[kKmMbB]?\\s*/\\s*(\\d[\\d,]*(?:\\.\\d+)?[kKmM]?)");
    private static final Pattern PROGRESS_LABEL_LINE = Pattern.compile("^Progress:");
    private static final Pattern BARE_FRACTION_LINE = Pattern.compile("^(\\d[\\d,]*)\\s*/\\s*(\\d[\\d,]*(?:\\.\\d+)?[kKmM]?)$");
    /** How often an open RNG Meter page is scanned again after its first commit (see {@link #rescanCommitted}). */
    private static final long RESCAN_MS = 250L;
    private static long lastRescanAtMs = 0L;
    /** Names already reported by the "no price mapping" / "no score line" diagnostics, so a rescan never repeats them. */
    private static final java.util.Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static final String ELEMENT_ID = "rng_meter_ranking";
    private static final Logger LOGGER = ModLog.get("killer560smod-rngmeter-overlay");
    // Committed scan: updated only once a candidate matched the previous frame's STABLE_FRAMES_REQUIRED times in a row
    // (or after MAX_UNSTABLE_FRAMES). Slot data right after a screen change can be unsynced (too few items) or still
    // the previous screen's (phantom rewards on picker screens).
    private static volatile String committedTitle = null;
    private static volatile List<RngItem> committedScan = List.of();
    private static volatile SelectedDropInfo committedSelected = null;
    private static String pendingTitle = null;
    private static List<RngItem> pendingScan = null;
    private static SelectedDropInfo pendingSelected = null;
    private static int pendingStableCount = 0;
    private static int pendingFrameCount = 0;
    private static final int STABLE_FRAMES_REQUIRED = 3;
    private static final int MAX_UNSTABLE_FRAMES = 40;
    private static final int VISIBLE_ROWS = 8;

    /** The HUD editor's sample ranking: as many rows as the real panel shows at most. */
    private static final List<RngMeterEngine.RankedItem> PREVIEW_ROWS = previewRows();
    private static final SelectedDropInfo PREVIEW_SELECTED = new SelectedDropInfo("Example Item A", 42.0, 4_200, 10_000);

    private static List<RngMeterEngine.RankedItem> previewRows() {
        List<RngMeterEngine.RankedItem> out = new ArrayList<>();
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            String name = "Example Item " + (char) ('A' + i);
            out.add(new RngMeterEngine.RankedItem(new RngItem("", name, "", RngSource.BAZAAR, 10_000 * (i + 1), false),
                    5_000_000L / (i + 1), 500.0 / (i + 1), i + 1));
        }
        return List.copyOf(out);
    }
    private static volatile int scrollOffset = 0;
    /** Rows the panel was last drawn with; scrolling clamps against this, not the logged scan. */
    private static volatile int shownRowCount = 0;

    /** The largest scroll offset that still shows a full page of {@code rowCount} rows. */
    static int maxScrollOffset(int rowCount) { return Math.max(0, rowCount - VISIBLE_ROWS); }

    private RngMeterOverlay() {
    }

    public static void register() {
        HudElementRegistry.register(new HudElement() {
            @Override
            public String id() { return ELEMENT_ID; }

            @Override
            public String displayName() { return "RNG Meter Ranking"; }

            @Override
            public int defaultX() { return Minecraft.getInstance().getWindow().getGuiScaledWidth() - 230; }

            @Override
            public int defaultY() { return 20; }

            @Override
            public int width() { return liveInEditor() ? memoSize[0] : previewSize()[0]; }

            @Override
            public int height() { return liveInEditor() ? memoSize[1] : previewSize()[1]; }

            @Override
            public boolean isEnabledInSettings() {
                // Editable only if the RNG Meter menu was open within HudSeen.GRACE_MS (the draw stamp).
                return RngMeterConfig.getInstance().isEnabled();
            }

            @Override
            public void render(GuiGraphicsExtractor graphics, int x, int y) {
                if (liveInEditor()) {
                    drawLines(graphics, x, y, memoLines);
                    editorDraws++;
                    return;
                }
                editorDraws++;
                renderRanking(graphics, x, y, "RNG Meter", PREVIEW_ROWS, PREVIEW_SELECTED);
            }
        });

        RngItemLog.load();

        // Once-per-open price refresh; drawing happens in the mixin.
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            try {
                String title = screen.getTitle().getString();
                if (title.toLowerCase(Locale.US).contains("rng")) {
                    RngMeterEngine.PRICES.refreshIfStale();
                }
            } catch (Exception e) {
                LOGGER.error("Failed to process screen open for RNG Meter overlay", e);
            }
        });
    }

    private static Component memoTitle;
    private static String memoTitleText = "";
    private static boolean memoTitleRng;

    private static void memoTitle(Component title) {
        if (title != memoTitle) {
            String text = title.getString();
            memoTitleRng = text.toLowerCase(Locale.US).contains("rng");
            memoTitleText = text;
            memoTitle = title;
        }
    }

    /** Whether a menu title names an RNG meter. Asked every frame, so memoized per title object. Render thread only. */
    public static boolean isRngTitle(Component title) {
        memoTitle(title);
        return memoTitleRng;
    }

    public static void onContainerScreenRender(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
        try {
            if (!isRngTitle(screen.getTitle())) return;
            if (!RngMeterConfig.getInstance().isEnabled()) return;
            String title = memoTitleText;
            if (!title.equals(committedTitle)) {
                advanceScanStability(screen, title);
                // Never draw an uncommitted scan: it may be the previous screen's.
                return;
            }
            rescanCommitted(screen, title);
            List<RngItem> scanned = committedScan;
            if (scanned.isEmpty()) {
                // A category-picker screen: no rewards, no panel; only the meter holding the best is marked.
                pickMeter(screen);
                return;
            }
            HudElement element = java.util.Objects.requireNonNull(HudElementRegistry.byId(ELEMENT_ID));
            int[] pos = HudElementRegistry.resolvePosition(element);
            float scale = HudElementRegistry.resolveScale(element);
            HudSeen.markDrawn(ELEMENT_ID);
            graphics.pose().pushMatrix();
            graphics.pose().translate(pos[0], pos[1]);
            graphics.pose().scale(scale, scale);
            // Rank, format and measure only when an input changed or 250 ms passed.
            long now = System.currentTimeMillis();
            if (memoScan != scanned || memoSel != committedSelected || memoScroll != scrollOffset || now - memoAt > 250) {
                List<RngMeterEngine.RankedItem> shown = withUnpricedDyesFirst(RngMeterEngine.rankAll(scanned));
                shownRowCount = shown.size();
                scrollOffset = Math.min(scrollOffset, maxScrollOffset(shown.size()));
                pickBest(screen, title, shown);
                memoLines = rankingLines(shown, committedSelected);
                memoSize = sizeOf(memoLines);
                memoScan = scanned;
                memoSel = committedSelected;
                memoScroll = scrollOffset;
                memoAt = now;
            }
            if (com.killer560.hub.hud.HudEditorScreen.drawingParent) {
                liveAtMs = now; // the editor draws this panel itself, from these lines
            } else {
                drawLines(graphics, 0, 0, memoLines);
                liveDraws++;
            }
            graphics.pose().popMatrix();
            int[] size = memoSize;
            com.killer560.hub.containercover.ContainerCover.coverRect(screen, "rngmeter.ranking",
                    pos[0], pos[1], pos[0] + size[0] * scale, pos[1] + size[1] * scale);
        } catch (Exception e) {
            logThrottled("Failed to render RNG Meter overlay", e);
        }
    }

    /** The most coins per point, a tie to the first name; null when nothing is priced. */
    private static RngMeterEngine.RankedItem top(List<RngMeterEngine.RankedItem> rows) {
        RngMeterEngine.RankedItem top = null;
        for (RngMeterEngine.RankedItem r : rows) {
            if (r.coinsPerPity() == null) continue;
            int c = top == null ? 1 : Double.compare(r.coinsPerPity(), top.coinsPerPity());
            if (c > 0 || (c == 0 && r.item().name().compareTo(top.item().name()) < 0)) top = r;
        }
        return top;
    }

    /** Marks the one best reward over every logged page, or on another page the arrow leading to it. */
    private static void pickBest(AbstractContainerScreen<?> screen, String title, List<RngMeterEngine.RankedItem> shown) {
        RngMeterEngine.RankedItem top = RngMeterConfig.getInstance().isHighlightBest() ? top(shown) : null;
        bestName = top == null ? null : top.item().name();
        Integer slot = null;
        if (bestName != null) {
            slot = visibleSlots.get(bestName);
            if (slot == null) slot = visibleSlots.get(towards(title, bestName));
        }
        bestSlot = slot == null ? -1 : slot;
        bestScreen = screen;
    }

    /** The arrow to click for a reward not on this page: toward its page if seen, else toward pages not yet seen. */
    private static String towards(String title, String name) {
        int[] page = pageOf(title);
        Map<Integer, java.util.Set<String>> pages = PAGES.getOrDefault(normalizeGroupKey(title), Map.of());
        for (Map.Entry<Integer, java.util.Set<String>> e : pages.entrySet()) {
            if (e.getValue().contains(name)) return e.getKey() > page[0] ? "Next Page" : "Previous Page";
        }
        for (int p = page[0] + 1; p <= page[1]; p++) {
            if (!pages.containsKey(p)) return "Next Page";
        }
        return "Previous Page";
    }

    private static long meterPickedAtMs;

    /** On a list of meters (Catacombs floors, slayers): marks the one whose logged best pays most per point. */
    private static void pickMeter(AbstractContainerScreen<?> screen) {
        long now = System.currentTimeMillis();
        if (screen == bestScreen && now - meterPickedAtMs < RESCAN_MS) return;
        meterPickedAtMs = now;
        int best = -1;
        double bestCpp = 0;
        if (RngMeterConfig.getInstance().isHighlightBest()) {
            for (Map.Entry<String, Integer> e : visibleSlots.entrySet()) {
                // The top row is the menu's own header icon.
                if (e.getValue() < 9 || RngItemLog.get(e.getKey()).isEmpty()) continue;
                RngMeterEngine.RankedItem top = top(RngMeterEngine.rankAll(itemsFromLog(e.getKey())));
                if (top != null && top.coinsPerPity() > bestCpp) {
                    bestCpp = top.coinsPerPity();
                    best = e.getValue();
                }
            }
        }
        bestSlot = best;
        bestScreen = screen;
    }

    /** Pulse period of the best-slot highlight in ms. */
    private static final long PULSE_MS = 1000L;
    /** Test hook: when 0 or more, the pulse reads this time instead of the wall clock. */
    public static volatile long pulseClockForTest = -1L;

    private static long now() {
        return pulseClockForTest >= 0 ? pulseClockForTest : System.currentTimeMillis();
    }

    /** Strength 0..1 of the highlight at {@code ms}. */
    public static double pulse(long ms) {
        return 0.5 + 0.5 * Math.sin(2 * Math.PI * (ms % PULSE_MS) / PULSE_MS);
    }

    /** Called from extractSlot (slot-local pose): a pulsing theme fill, a 2 px border pulsing toward white and an outer glow. */
    public static void drawBestSlot(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        if (slot.index != bestSlot || screen != bestScreen || !RngMeterConfig.getInstance().isHighlightBest()
                || !RngMeterConfig.getInstance().isEnabled()) return;
        double f = pulse(now());
        int c = com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00);
        int fill = ((int) (255 * (0.25 + 0.6 * f)) << 24) | (c & 0xFFFFFF);
        int edge = 0xFF000000 | lerpToWhite(c, f);
        int x = slot.x, y = slot.y;
        graphics.fill(x, y, x + 16, y + 16, fill);
        graphics.fill(x - 1, y - 1, x + 17, y + 1, edge);
        graphics.fill(x - 1, y + 15, x + 17, y + 17, edge);
        graphics.fill(x - 1, y + 1, x + 1, y + 15, edge);
        graphics.fill(x + 15, y + 1, x + 17, y + 15, edge);
        int glow = ((int) (255 * f) << 24) | (c & 0xFFFFFF);
        graphics.fill(x - 3, y - 3, x + 19, y - 1, glow);
        graphics.fill(x - 3, y + 17, x + 19, y + 19, glow);
        graphics.fill(x - 3, y - 1, x - 1, y + 17, glow);
        graphics.fill(x + 17, y - 1, x + 19, y + 17, glow);
    }

    private static int lerpToWhite(int c, double f) {
        int r = (int) (((c >> 16) & 0xFF) + (255 - ((c >> 16) & 0xFF)) * f);
        int g = (int) (((c >> 8) & 0xFF) + (255 - ((c >> 8) & 0xFF)) * f);
        int b = (int) ((c & 0xFF) + (255 - (c & 0xFF)) * f);
        return r << 16 | g << 8 | b;
    }

    private static long lastErrorLogMs = 0L;
    /** Item name (rewards, page arrows, meter icons) to menu slot index, from the last scan of the open page. */
    private static volatile Map<String, Integer> visibleSlots = Map.of();
    private static volatile AbstractContainerScreen<?> bestScreen;
    private static volatile int bestSlot = -1;
    private static volatile String bestName;

    /** Logs a failure at most every 5 s (a draw that throws does so every frame). */
    public static void logThrottled(String what, Exception e) {
        long now = System.currentTimeMillis();
        if (now - lastErrorLogMs >= 5_000L) {
            lastErrorLogMs = now;
            LOGGER.error(what, e);
        }
    }

    /** Scans this frame against the previous candidate for this title and commits once it is stable (see the fields above). */
    private static void advanceScanStability(AbstractContainerScreen<?> screen, String title) {
        ScanResult scanResult = scanMenu(screen);
        visibleSlots = scanResult.slots();
        List<RngItem> candidate = scanResult.items();
        if (!title.equals(pendingTitle) || !candidate.equals(pendingScan)) {
            pendingTitle = title;
            pendingScan = candidate;
            pendingSelected = scanResult.selected();
            pendingStableCount = 1;
            pendingFrameCount = 1;
        } else {
            pendingSelected = scanResult.selected();
            pendingStableCount++;
            pendingFrameCount++;
        }
        if (pendingStableCount >= STABLE_FRAMES_REQUIRED || pendingFrameCount >= MAX_UNSTABLE_FRAMES) {
            String groupKey = normalizeGroupKey(title);
            Map<String, Long> toMerge = new LinkedHashMap<>();
            for (RngItem item : candidate) {
                toMerge.put(item.name(), item.pityXp());
            }
            RngItemLog.merge(groupKey, toMerge);
            notePage(title, candidate);

            committedTitle = title;
            committedScan = itemsFromLog(groupKey);
            committedSelected = pendingSelected;
            noteSelected(title, committedSelected);
            scrollOffset = 0;

            // A resolved id with no price is a real market gap or an id mismatch; log which.
            List<String> unpriced = new ArrayList<>();
            for (RngItem item : committedScan) {
                if (!item.id().isEmpty() && RngMeterEngine.PRICES.getPrice(item) == null) {
                    unpriced.add(item.name() + "(id=" + item.id() + ")");
                }
            }
            if (!unpriced.isEmpty()) {
                LOGGER.warn("Menu \"{}\": {} item(s) have a resolved id but no price yet: {}",
                        groupKey, unpriced.size(), unpriced);
            }
        }
    }

    /**
     * Keeps reading an open page every {@link #RESCAN_MS}: three stable frames are under one server tick, so rewards
     * arriving in a later packet would otherwise never be read. New ones are merged into the log and shown at once.
     */
    private static void rescanCommitted(AbstractContainerScreen<?> screen, String title) {
        long now = System.currentTimeMillis();
        if (now - lastRescanAtMs < RESCAN_MS) return;
        lastRescanAtMs = now;
        ScanResult scan = scanMenu(screen);
        visibleSlots = scan.slots();
        if (scan.selected() != null) {
            committedSelected = scan.selected();
            noteSelected(title, committedSelected);
        }
        String groupKey = normalizeGroupKey(title);
        Map<String, Long> logged = RngItemLog.get(groupKey);
        Map<String, Long> toMerge = new LinkedHashMap<>();
        for (RngItem item : scan.items()) {
            Long before = logged.get(item.name());
            if (before == null || before != item.pityXp()) {
                toMerge.put(item.name(), item.pityXp());
            }
        }
        if (!toMerge.isEmpty()) {
            RngItemLog.merge(groupKey, toMerge);
        }
        if (notePage(title, scan.items()) || !toMerge.isEmpty()) {
            committedScan = itemsFromLog(groupKey);
            if (!toMerge.isEmpty()) {
                LOGGER.info("RNG Meter \"{}\": {} more reward(s) read after the page settled: {}", groupKey,
                        toMerge.size(), toMerge.keySet());
            }
        }
    }

    /** Hands a slayer meter's selected drop and fill to How Lucky Are You (it raises that drop's odds per kill). */
    private static void noteSelected(String title, SelectedDropInfo sel) {
        if (sel != null && com.killer560.hub.modules.Modules.installed("luck")) {
            com.killer560.hub.luck.LuckDetector.onMeterMenu(normalizeGroupKey(title), sel.name(), sel.current(), sel.required());
        }
    }

    /** Test hook: how many rewards the open page's committed scan holds (testkit 7xx). */
    public static int committedCount() { return committedScan.size(); }

    private static final Pattern PAGE_PREFIX = Pattern.compile("^\\((\\d+)/(\\d+)\\)\\s*");

    /** Reward names per page of each meter opened this session (render thread only). */
    private static final Map<String, Map<Integer, java.util.Set<String>>> PAGES = new java.util.HashMap<>();

    /** {page, pages} from a "(2/3) " title prefix; {1, 1} without one. */
    private static int[] pageOf(String title) {
        Matcher m = PAGE_PREFIX.matcher(title);
        return m.find() ? new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))} : new int[]{1, 1};
    }

    /** Remembers this page's rewards and, once every page was seen, forgets logged ones on none of them. True when changed. */
    private static boolean notePage(String title, List<RngItem> items) {
        if (items.isEmpty()) return false;
        int[] page = pageOf(title);
        String group = normalizeGroupKey(title);
        Map<Integer, java.util.Set<String>> pages = PAGES.computeIfAbsent(group, k -> new java.util.HashMap<>());
        java.util.Set<String> names = new java.util.HashSet<>();
        for (RngItem item : items) names.add(item.name());
        if (names.equals(pages.put(page[0], names))) return false;
        if (pages.size() >= page[1]) {
            java.util.Set<String> all = new java.util.HashSet<>();
            pages.values().forEach(all::addAll);
            RngItemLog.retain(group, all);
        }
        return true;
    }

    /** Strips a leading "(1/2) " pagination marker so every page of one floor/menu shares the same log key. */
    private static String normalizeGroupKey(String title) { return PAGE_PREFIX.matcher(title).replaceFirst(""); }

    /** Rebuilds a live {@link RngItem} list from every item ever logged for this menu, across all its pages. */
    private static List<RngItem> itemsFromLog(String groupKey) {
        List<RngItem> result = new ArrayList<>();
        for (Map.Entry<String, Long> e : RngItemLog.get(groupKey).entrySet()) {
            String name = e.getKey();
            long score = e.getValue();
            String id = resolveId(name);
            result.add(new RngItem("", name, id != null ? id : "", RngSource.BAZAAR, score, false));
        }
        return result;
    }

    /** Scrolls the ranking when the cursor is over its box; false (untouched) otherwise. */
    public static boolean handleScroll(double mouseX, double mouseY, double scrollY) {
        if (!RngMeterConfig.getInstance().isEnabled()) return false;
        if (shownRowCount <= VISIBLE_ROWS || scrollY == 0) return false;
        HudElement element = HudElementRegistry.byId(ELEMENT_ID);
        if (element == null) return false;
        int[] pos = HudElementRegistry.resolvePosition(element);
        float scale = HudElementRegistry.resolveScale(element);
        int w = Math.round(element.width() * scale);
        int h = Math.round(element.height() * scale);
        if (mouseX < pos[0] || mouseX > pos[0] + w || mouseY < pos[1] || mouseY > pos[1] + h) return false;
        int delta = scrollY > 0 ? -1 : 1;
        scrollOffset = Math.max(0, Math.min(maxScrollOffset(shownRowCount), scrollOffset + delta));
        return true;
    }

    /** The selected reward and live progress toward it; not persisted. */
    public record SelectedDropInfo(String name, double percent, long current, long required) {
    }

    private record ScanResult(List<RngItem> items, SelectedDropInfo selected, Map<String, Integer> slots) {
    }

    /** Reads every reward slot (not the last 36, the player's inventory) into {@link RngItem}s, plus the selected drop ({@link #parseSelectedInfo}). */
    private static ScanResult scanMenu(AbstractContainerScreen<?> screen) {
        List<RngItem> found = new ArrayList<>();
        Map<String, Integer> slotOf = new LinkedHashMap<>();
        List<String> unparsedSamples = new ArrayList<>();
        SelectedDropInfo selected = null;
        var client = Minecraft.getInstance();
        var slots = screen.getMenu().slots;
        int topSlotCount = Math.max(0, slots.size() - 36);
        int nonEmptySeen = 0;
        for (Slot slot : slots) {
            if (slot.index >= topSlotCount) break;
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) continue;
            nonEmptySeen++;
            List<String> lore = Screen.getTooltipFromItem(client, stack).stream()
                    .map(Component::getString)
                    .toList();
            String name = cleanItemName(stack.getHoverName().getString());
            slotOf.putIfAbsent(name, slot.index);
            if (selected == null) {
                selected = parseSelectedInfo(lore);
            }
            Long requiredScore = parseRequiredScore(lore);
            if (requiredScore == null) {
                // Skip blank filler panes.
                if (unparsedSamples.size() < 5 && !name.isBlank() && isRealReward(name)) {
                    unparsedSamples.add(name + " lore=" + lore);
                }
                // A button, or a reward in an unknown lore format: logged once per name.
                if (!name.isBlank() && lore.size() > 2 && isRealReward(name) && WARNED.add("noscore:" + name)) {
                    LOGGER.info("RNG Meter item with no score line: \"{}\" lore={}", name, lore);
                }
                continue;
            }
            if (!isRealReward(name) || isExcludedReward(name)) continue;
            String id = resolveId(name);
            if (id == null && WARNED.add("noid:" + name)) {
                LOGGER.warn("No price mapping for RNG Meter reward \"{}\" (required score {})", name, requiredScore);
            }
            found.add(new RngItem("", name, id != null ? id : "", RngSource.BAZAAR, requiredScore, false));
        }
        // Real items but no known score anchor: probably a new menu format; log the raw lore.
        if (found.isEmpty() && nonEmptySeen > 0 && !unparsedSamples.isEmpty()) {
            LOGGER.warn("Menu had {} non-empty item(s) but none matched a known score format - samples: {}",
                    nonEmptySeen, unparsedSamples);
        }
        return new ScanResult(found, selected, slotOf);
    }

    private static final Pattern PROGRESS_PERCENT_LINE = Pattern.compile("^Progress:\\s*([\\d.]+)%$");

    /**
     * Reads the selected drop from a "Selected Drop" lore label on the menu's category icon, which is on every page
     * (the reward item itself shows on one page only).
     */
    private static SelectedDropInfo parseSelectedInfo(List<String> loreLines) {
        for (int i = 0; i + 1 < loreLines.size(); i++) {
            if (!loreLines.get(i).trim().equals("Selected Drop")) continue;
            String dropName = cleanItemName(loreLines.get(i + 1));
            for (int j = i + 1; j < loreLines.size(); j++) {
                Matcher percentMatch = PROGRESS_PERCENT_LINE.matcher(loreLines.get(j).trim());
                if (percentMatch.find() && j + 1 < loreLines.size()) {
                    Matcher fracMatch = BARE_FRACTION_LINE.matcher(loreLines.get(j + 1).trim());
                    if (fracMatch.find()) {
                        double percent = Double.parseDouble(percentMatch.group(1));
                        long current = parseAbbreviatedNumber(fracMatch.group(1));
                        long required = parseAbbreviatedNumber(fracMatch.group(2));
                        return new SelectedDropInfo(dropName, percent, current, required);
                    }
                }
            }
        }
        return null;
    }

    /**
     * Strips leading icon glyphs: private-use codepoints (e.g. U+E007 on gemstones, which trim() keeps) and "◆" on
     * runes. Not any non-letter prefix, which would eat the "[" of "[Lvl 1] Guardian".
     */
    public static String cleanItemName(String raw) {
        int i = 0;
        while (i < raw.length()) {
            int cp = raw.codePointAt(i);
            if (Character.getType(cp) == Character.PRIVATE_USE || cp == '◆') {
                i += Character.charCount(cp);
            } else {
                break;
            }
        }
        return raw.substring(i).trim();
    }

    /** False for a picker screen's own button icon ("Catacombs (F1) RNG Meter"), whose lore also has a score line. */
    private static boolean isRealReward(String name) { return !name.toLowerCase(Locale.US).contains("rng meter"); }

    // Hidden entirely: soulbound crystals can never be sold; the potion is not on the AH; the egg is hidden by choice.
    private static final java.util.Set<String> SOULBOUND_EXCLUDED = java.util.Set.of(
            "Ruby Crystal", "Jasper Crystal", "Opal Crystal", "Citrine Crystal",
            "Onyx Crystal", "Peridot Crystal", "Aquamarine Crystal",
            "Recall Potion",
            "Prehistoric Egg"
    );

    /** True for rewards never shown in the ranking or tooltip: the set above and every Rune. */
    private static boolean isExcludedReward(String name) {
        return SOULBOUND_EXCLUDED.contains(name) || RUNE_NAME.matcher(name).find();
    }

    private static final Pattern ENCHANTED_BOOK_NAME = Pattern.compile("^Enchanted Book \\((.+) (I|II|III|IV|V|VI|VII|VIII|IX|X)\\)$");
    private static final Pattern BARE_ENCHANT_NAME = Pattern.compile("^(.+) (I|II|III|IV|V|VI|VII|VIII|IX|X)$");
    private static final Pattern RUNE_NAME = Pattern.compile("^(.+) Rune (I|II|III|IV|V|VI|VII|VIII|IX|X)$");
    private static final java.util.Map<String, Integer> ROMAN_NUMERALS = java.util.Map.ofEntries(
            java.util.Map.entry("I", 1), java.util.Map.entry("II", 2), java.util.Map.entry("III", 3), java.util.Map.entry("IV", 4),
            java.util.Map.entry("V", 5), java.util.Map.entry("VI", 6), java.util.Map.entry("VII", 7), java.util.Map.entry("VIII", 8),
            java.util.Map.entry("IX", 9), java.util.Map.entry("X", 10)
    );

    /**
     * Resolves a menu item's SkyBlock ID: {@link RngItemNames}, then {@code ENCHANTMENT_<NAME>_<TIER>} for
     * "Enchanted Book (X)" and bare enchant names. Some enchants show without their "Ultimate " prefix, so the id
     * that exists as a Bazaar product wins; the bare id is the fallback before prices load.
     */
    private static String resolveId(String name) {
        String id = RngItemNames.BY_NAME.get(name);
        if (id != null) return id;
        // Runes first: "Snake Rune I" also ends in a roman numeral. Rune auctions share the id "RUNE" (see
        // HypixelMarketPrices.extractItemId), so this builds "RUNE_<TYPE>_<LEVEL>".
        Matcher rune = RUNE_NAME.matcher(name);
        if (rune.find()) {
            Integer tier = ROMAN_NUMERALS.get(rune.group(2));
            if (tier == null) return null;
            String runeType = rune.group(1).toUpperCase(Locale.US).replace(" ", "_").replace("'", "");
            return "RUNE_" + runeType + "_" + tier;
        }
        Matcher wrapped = ENCHANTED_BOOK_NAME.matcher(name);
        if (wrapped.find()) return resolveEnchantId(wrapped.group(1), wrapped.group(2));
        // The Experimentation Table shows enchants bare ("Cleave VI"); a wrong guess just leaves the item unpriced.
        Matcher bare = BARE_ENCHANT_NAME.matcher(name);
        if (bare.find()) return resolveEnchantId(bare.group(1), bare.group(2));
        return null;
    }

    private static String resolveEnchantId(String enchantNameRaw, String romanTier) {
        Integer tier = ROMAN_NUMERALS.get(romanTier);
        if (tier == null) return null;
        // Hyphens too ("Triple-Strike" is ENCHANTMENT_TRIPLE_STRIKE_5).
        String enchantName = enchantNameRaw.toUpperCase(Locale.US).replace(" ", "_").replace("-", "_").replace("'", "");
        String bareId = "ENCHANTMENT_" + enchantName + "_" + tier;
        String ultimateId = "ENCHANTMENT_ULTIMATE_" + enchantName + "_" + tier;
        if (!RngMeterEngine.PRICES.hasBazaarProduct(bareId) && RngMeterEngine.PRICES.hasBazaarProduct(ultimateId)) {
            return ultimateId;
        }
        return bareId;
    }

    /** The pity requirement from an item's lore (see the class doc for the two formats); null when it has neither. */
    public static Long parseRequiredScore(List<String> loreLines) {
        for (int i = 0; i < loreLines.size(); i++) {
            String line = loreLines.get(i);
            Matcher scoreMatch = DUNGEON_SCORE_LINE.matcher(line);
            if (scoreMatch.find()) return parseAbbreviatedNumber(scoreMatch.group(1));
            if (PROGRESS_LABEL_LINE.matcher(line.trim()).find() && i + 1 < loreLines.size()) {
                Matcher fracMatch = BARE_FRACTION_LINE.matcher(loreLines.get(i + 1).trim());
                if (fracMatch.find()) return parseAbbreviatedNumber(fracMatch.group(2));
            }
        }
        return null;
    }

    private static long parseAbbreviatedNumber(String raw) {
        String cleaned = raw.replace(",", "");
        if (cleaned.endsWith("k") || cleaned.endsWith("K")) {
            return Math.round(Double.parseDouble(cleaned.substring(0, cleaned.length() - 1)) * 1_000);
        }
        if (cleaned.endsWith("m") || cleaned.endsWith("M")) {
            return Math.round(Double.parseDouble(cleaned.substring(0, cleaned.length() - 1)) * 1_000_000);
        }
        return Math.round(Double.parseDouble(cleaned));
    }

    /** The "coins/pt" tooltip line for a hovered reward; null only for a non-reward, an unpriced one still gets a flagged line. */
    public static String buildProfitLine(String name, long requiredScore) {
        if (!isRealReward(name) || isExcludedReward(name)) return null;
        String id = resolveId(name);
        if (id == null) return "§c§lKiller560's Mod: §cUnknown item (no price mapping yet)";
        Long price = RngMeterEngine.PRICES.getPrice(new RngItem("", name, id, RngSource.BAZAAR, requiredScore, false));
        if (price == null) return "§c§lKiller560's Mod: §cNo price found";
        double cpp = price / (double) requiredScore;
        return String.format(Locale.US, "§b§lKiller560's Mod: §b%,.1f coins/pt", cpp);
    }

    /** The "Value" tooltip line: the same price the ranking uses (no new lookup), "Value: unknown" when none. */
    public static String buildValueLine(String name, long requiredScore) {
        String id = resolveId(name);
        Long price = id == null ? null : RngMeterEngine.PRICES.getPrice(new RngItem("", name, id, RngSource.BAZAAR, requiredScore, false));
        return "§b§lKiller560's Mod: §" + (price == null ? "7Value: unknown"
                : "bValue: " + (com.killer560.hub.modules.Modules.installed("pricetooltip") ? com.killer560.hub.pricetooltip.PriceTooltipFeature.coins(price) : String.valueOf(price)) + " coins");
    }

    /** One line of the ranking panel: text, color, and its offset below the panel's top. */
    private record RankLine(String text, int color, int dy, boolean best) {
        RankLine(String text, int color, int dy) { this(text, color, dy, false); }
    }

    private static List<RngItem> memoScan;
    private static SelectedDropInfo memoSel;
    private static int memoScroll;
    private static long memoAt;
    private static List<RankLine> memoLines = List.of();
    /** Panels drawn over the real menu / by the editor's element (testkit reads them: one picture, never both). */
    public static int liveDraws, editorDraws;
    /** Last frame the editor's parent RNG menu computed the live panel (0: never). */
    private static long liveAtMs;

    /** The editor is open over the RNG menu, which has just ranked its rows: show those, not the sample. */
    private static boolean liveInEditor() {
        return System.currentTimeMillis() - liveAtMs < 500 && com.killer560.hub.hud.HudVisibility.editorOpen();
    }
    private static int[] memoSize = {1, 1};

    private static void renderRanking(GuiGraphicsExtractor graphics, int x, int y, String title, List<RngMeterEngine.RankedItem> rows, SelectedDropInfo selected) {
        drawLines(graphics, x, y, rankingLines(rows, selected));
    }

    private static void drawLines(GuiGraphicsExtractor graphics, int x, int y, List<RankLine> lines) {
        var font = Minecraft.getInstance().font;
        for (RankLine line : lines) {
            if (line.best()) {
                int accent = com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00) & 0xFFFFFF;
                graphics.fill(x - 2, y + line.dy() - 1, x + font.width(line.text()) + 2, y + line.dy() + 9,
                        ((int) (255 * (0.2 + 0.5 * pulse(now()))) << 24) | accent);
            }
            graphics.text(font, line.text(), x, y + line.dy(), line.color());
        }
    }

    /** The sample panel's size per price-line state (none / fetching / no data): the rows and selected drop never change. */
    private static final int[][] PREVIEW_SIZE = new int[3][];

    private static int[] previewSize() {
        HypixelMarketPrices prices = RngMeterEngine.PRICES;
        int state = prices.isRefreshing() ? 1 : prices.getLastRefreshedAtMs() == 0 ? 2 : 0;
        int[] size = PREVIEW_SIZE[state];
        if (size == null) {
            size = rankingSize(PREVIEW_ROWS, PREVIEW_SELECTED);
            PREVIEW_SIZE[state] = size;
        }
        return size;
    }

    /** {width, height} of the ranking panel for these rows - what renderRanking draws, measured. */
    private static int[] rankingSize(List<RngMeterEngine.RankedItem> rows, SelectedDropInfo selected) {
        return sizeOf(rankingLines(rows, selected));
    }

    private static int[] sizeOf(List<RankLine> lines) {
        var font = Minecraft.getInstance().font;
        int w = 1;
        int h = 1;
        for (RankLine line : lines) {
            w = Math.max(w, font.width(line.text()));
            h = Math.max(h, line.dy() + font.lineHeight);
        }
        return new int[]{w, h};
    }

    /** The ranking panel's lines, placed; renderRanking draws exactly these and rankingSize measures them. */
    private static List<RankLine> rankingLines(List<RngMeterEngine.RankedItem> rows, SelectedDropInfo selected) {
        List<RankLine> out = new ArrayList<>();
        int cursorY = 0;

        String header = "§6§lRNG Meter";
        if (rows.size() > VISIBLE_ROWS) {
            int from = Math.min(scrollOffset, maxScrollOffset(rows.size())) + 1;
            int to = Math.min(rows.size(), from + VISIBLE_ROWS - 1);
            header += String.format(Locale.US, " §7(%d-%d of %d, scroll for more)", from, to, rows.size());
        }
        out.add(new RankLine(header, 0xFFFFFFFF, cursorY));
        cursorY += 12;

        if (selected != null) {
            String selectedLine = String.format(Locale.US, "§dSelected: %s §7(%.1f%%, %,d/%,d)",
                    selected.name(), selected.percent(), selected.current(), selected.required());
            out.add(new RankLine(selectedLine, 0xFFFFFFFF, cursorY));
            cursorY += 11;
        }

        HypixelMarketPrices prices = RngMeterEngine.PRICES;
        if (prices.isRefreshing()) {
            out.add(new RankLine("§7Fetching live prices...", 0xFFAAAAAA, cursorY));
            cursorY += 11;
        } else if (prices.getLastRefreshedAtMs() == 0) {
            out.add(new RankLine("§7No price data yet.", 0xFFAAAAAA, cursorY));
            cursorY += 11;
        }

        int start = Math.min(scrollOffset, maxScrollOffset(rows.size()));
        int shown = 0;
        for (int i = start; i < rows.size() && shown < VISIBLE_ROWS; i++) {
            RngMeterEngine.RankedItem r = rows.get(i);
            String line;
            boolean best = r.item().name().equals(bestName);
            if (r.price() == null && isDye(r.item().name())) {
                // A dye with no AH listing is called out, not shown as a pricing gap.
                line = String.format(Locale.US, "§6%s: 0 listings", r.item().name());
            } else {
                String color = r.rank() == 1 ? "§a" : r.rank() == 0 ? "§c" : "§f";
                String cpp = r.coinsPerPity() != null ? String.format(Locale.US, "%,.1f", r.coinsPerPity()) : "N/A";
                line = String.format(Locale.US, "%s%s: %s coins/pt", color, r.item().name(), cpp);
            }
            out.add(new RankLine(best ? "§e§l» " + line : line, 0xFFFFFFFF, cursorY, best));
            cursorY += 10;
            shown++;
        }
        return out;
    }

    private static boolean isDye(String name) { return name.endsWith(" Dye"); }

    /** Moves dyes with no AH listing to the front of the ranking; priced dyes keep their place. */
    private static List<RngMeterEngine.RankedItem> withUnpricedDyesFirst(List<RngMeterEngine.RankedItem> rows) {
        List<RngMeterEngine.RankedItem> unpricedDyes = new ArrayList<>();
        List<RngMeterEngine.RankedItem> rest = new ArrayList<>();
        for (RngMeterEngine.RankedItem r : rows) {
            if (r.price() == null && isDye(r.item().name())) {
                unpricedDyes.add(r);
            } else {
                rest.add(r);
            }
        }
        if (unpricedDyes.isEmpty()) return rows;
        List<RngMeterEngine.RankedItem> reordered = new ArrayList<>(unpricedDyes);
        reordered.addAll(rest);
        return reordered;
    }
}
