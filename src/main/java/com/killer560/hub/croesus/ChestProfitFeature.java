package com.killer560.hub.croesus;

import com.killer560.hub.util.BoxStyle;
import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.croesus.DungeonChestValuer.ChestType;
import com.killer560.hub.croesus.DungeonChestValuer.ChestValue;
import com.killer560.hub.croesus.DungeonChestValuer.PricedItem;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * Chest Profit overlay + Croesus Profit Logger claim detection (both builds).
 * <ul>
 *   <li>Open dungeon reward chest: a panel next to the container listing each reward's value, the cost and the profit.</li>
 *   <li>Croesus run view: every unopened chest's profit, sorted, the best one's slot highlighted green.</li>
 *   <li>Claim logging: a click on the slot-31 open button of a claimable chest (manual, or Auto Croesus calling
 *   {@link #onClaimClick}) becomes a pending claim, committed once the chest screen changes/closes or the button turns
 *   "Already opened!", and dropped on "You cannot afford this!" / "Whoa! Slow down there!" or after 6 s of no change.</li>
 * </ul>
 */
public final class ChestProfitFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-croesus");

    private static final long CONFIRM_MIN_MS = 1000L;
    private static final long CONFIRM_GIVE_UP_MS = 6000L;
    private static final long RUN_FLOOR_MEMORY_MS = 5 * 60 * 1000L;

    private static final int PANEL_BG = 0xD0141008;
    private static final int PANEL_BORDER = 0xFF663D1A;
    /** Chest view: the free claim / the key chest are filled at this alpha with a 2 px solid border, like the run list's action states. */
    private static final int CHEST_MARK_FILL_ALPHA = 0xA0;
    /** Run heads in the Croesus menu: an unclaimed run gets a light tint and a 1 px border INSIDE its 16x16 slot (slots are 18 apart, so no two borders touch); a claimed run a darker tint, no border. Drawn behind the item from {@code CroesusSlotMixin}. */
    // The two states that need him (unclaimed, needs a key) are near-solid fills with a 2 px border; everything with nothing to do recedes (light tint or an outline with no fill).
    private static final int RUN_UNCLAIMED_FILL_ALPHA = 0xB0;
    private static final int RUN_UNCLAIMED_BORDER_ALPHA = 0xFF;
    private static final int RUN_KEY_FILL_ALPHA = 0xB0;
    /** Key used: the darkest look, a heavier tint than "opened" and no border. */
    private static final int RUN_USED_FILL_ALPHA = 0x48;
    private static final int RUN_KEY_BORDER_ALPHA = 0xFF;
    /** A run head's state: what is left to do in it. */
    static final byte RUN_NONE = 0;
    static final byte RUN_UNCLAIMED = 1;
    /** Claimed, no key used, and a second chest clears Auto Croesus's key floor: go back with a key. Never hidden. */
    static final byte RUN_NEEDS_KEY = 2;
    /** Claimed, no key used, nothing left worth a key. Hidden by Hide Opened Runs. */
    static final byte RUN_OPENED = 3;
    /** "No more chests to open!": a key was used, the run is done. Hidden by Hide Opened Runs. */
    static final byte RUN_DONE = 4;
    /** Claimed, no key used, its chests not looked at this session: drawn as "needs a look" (key color, border only), never hidden, until the run view is opened once. */
    static final byte RUN_UNKNOWN = 5;
    /** The head line once a run is fully used up ("No more chests to open!"), beside "No chests opened yet!" and "Opened Chest: ...". */
    static final String RUN_DONE_LORE = "No more chests to open!";
    /** Each run's unopened chests (type -> profit after a key), by run (name, floor, players), from the run views opened this session; a run not looked at since the game started is RUN_UNKNOWN. Claims live in CroesusRunMemory. */
    private static final java.util.regex.Pattern OPENED_CHEST = java.util.regex.Pattern.compile("^Opened [cC]hests?: (.{1,24})$");
    /** The run whose view is open (or about to be): the head last clicked. Cleared on a world change, so a dungeon's own reward chest is never claimed on it. */
    private static volatile CroesusRunMemory.Run openRun = null;
    /** The remembered run of each slot of the Croesus page read last ({@link #readRunHeads}). */
    private static Map<Integer, CroesusRunMemory.Run> runBySlot = Map.of();
    private static Map<Integer, CroesusRunMemory.Entry> entryBySlot = Map.of();
    /**
     * Claims seen in a reward chest screen, by run key. Hypixel's list head can still say "No chests opened yet!" for a
     * refresh after a claim; for {@link #CLAIM_TRUST_MS} the claim seen here wins over a head that has not caught up.
     */
    static final long CLAIM_TRUST_MS = 60_000L;
    /** Last state logged per run key, and the rate limit on those INFO lines. */
    private static final Map<String, Byte> LOGGED_STATE = new java.util.concurrent.ConcurrentHashMap<>();
    private static long logWindowStartMs = 0L;
    private static int logLinesInWindow = 0;
    /** Croesus keeps up to 60 runs, each expiring after 72 hours; 28 run slots a page. */
    public static final int MAX_STORED_RUNS = 60;
    private static final java.util.regex.Pattern MENU_PAGE = java.util.regex.Pattern.compile("^\\((\\d{1,2})/(\\d{1,2})\\) Croesus$");

    private enum Kind { NONE, CROESUS_MENU, RUN_VIEW, CHEST }

    private record PendingClaim(ChestValue value, String floor, int containerId, long clickedAtMs, String source, String runKey, int score) {
    }

    private static Kind kind = Kind.NONE;
    /** Per run-head slot in the Croesus menu: 0 = not a run, 1 = nothing claimed yet, 2 = already claimed. Built once per tick, not per frame. */
    private static byte[] runHeadState = new byte[0];
    /** The screen and the exact stacks {@link #runHeadState} was read from. The states are worked out in the frame whenever either changes: a tick-only read left frames between the content packet and the next tick drawing the runs unhidden (a flash). */
    private static AbstractContainerScreen<?> runHeadScreen = null;
    private static int runHeadFingerprint = 0;
    /** The container the run states above were read from, so a newer screen never borrows them. */
    private static int runHeadContainerId = Integer.MIN_VALUE;
    private static List<ChestValue> runViewChests = List.of();
    private static ChestValue chestScreenValue = null;
    private static String runViewFloor = null;
    private static String lastKnownRunFloor = null;
    private static long lastKnownRunFloorAtMs = 0L;
    private static PendingClaim pending = null;
    private static volatile boolean pendingFailed = false;

    private ChestProfitFeature() {
    }

    /** The panel's place in Edit HUD: drawn over the menu, moved and scaled like any element. */
    public static final String PANEL_ELEMENT_ID = "croesus_profit_panel";
    private static com.killer560.hub.hud.ContainerOverlayElement panelElement;
    /** The lines last drawn, for Edit HUD's preview over the same menu; a sample until a panel has drawn. */
    private static volatile List<Line> lastLines = List.of(
            new Line("Obsidian Chest", 0xFF000000 | ModChat.ORANGE, null, 0),
            new Line("Necron's Handle", 0xFF000000 | ModChat.TEXT, "12.3M", 0xFF000000 | ModChat.LIGHT_ORANGE),
            new Line("Cost", 0xFF000000 | ModChat.TEXT, "-2M", 0xFF000000 | ModChat.LIGHT_ORANGE),
            new Line("Profit", 0xFF000000 | ModChat.ORANGE, "+10.3M", 0xFF000000 | ModChat.GOOD));

    public static void register() {
        CroesusProfitLog.load();
        com.killer560.hub.rngmeter.HypixelMarketPrices.FEED.neededBy("Croesus", () -> {
            CroesusConfig cfg = CroesusConfig.getInstance();
            return active() || cfg.isRerollProtection() || cfg.isRerollAdvice();
        });
        panelElement = com.killer560.hub.hud.ContainerOverlayElement.register(PANEL_ELEMENT_ID, "Croesus Chest Profit",
                120, panelHeight(lastLines), 10, 30, // no font yet at registration: a width guess until drawn
                () -> CroesusConfig.getInstance().isChestProfitEnabled(),
                (g, x, y) -> drawLines(g, x, y, lastLines))
                .previewSize(() -> new int[]{panelWidth(lastLines), panelHeight(lastLines)});
        ScreenEvents.AFTER_INIT.register(ChestProfitFeature::onScreenInit);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ChestProfitFeature.tick", ChestProfitFeature::tick));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            kind = Kind.NONE;
            runViewChests = List.of();
            chestScreenValue = null;
            runHeadState = new byte[0];
            runHeadContainerId = Integer.MIN_VALUE;
            runHeadScreen = null;
            // The run clicked in Croesus is only the one being claimed while he stays in that world; a dungeon's own reward chest (a world change away) must not be recorded on it.
            openRun = null;
        });
        ChatObserver.subscribe(message -> {
            if (pending == null) {
                return;
            }
            String plain = DungeonChestValuer.strip(message.getString()).trim();
            if (plain.equals("You cannot afford this!") || plain.equals("Whoa! Slow down there!")) {
                pendingFailed = true;
            }
        });
    }

    private static boolean active() {
        CroesusConfig cfg = CroesusConfig.getInstance();
        return cfg.isChestProfitEnabled() || cfg.isLoggerEnabled() || cfg.isAutoCroesusEnabled() || cfg.isHideOpenedRuns();
    }

    public static List<ChestValue> currentRunViewChests() {
        return runViewChests;
    }

    public static String currentRunViewFloor() {
        return runViewFloor;
    }

    public static String titleOf(Screen screen) {
        return screen == null ? "" : DungeonChestValuer.strip(screen.getTitle().getString()).trim();
    }

    public static List<ItemStack> containerStacks(AbstractContainerScreen<?> screen) {
        AbstractContainerMenu menu = screen.getMenu();
        int size = Math.max(0, menu.slots.size() - 36);
        List<ItemStack> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            out.add(menu.slots.get(i).getItem());
        }
        return out;
    }

    /** Values every chest head in a Croesus run view (slots 0-27, named "<Type>[ Chest]", lore has "Contents"). */
    public static List<ChestValue> valueRunView(AbstractContainerScreen<?> screen) {
        List<ItemStack> stacks = containerStacks(screen);
        List<ChestValue> out = new ArrayList<>();
        for (int i = 0; i < Math.min(28, stacks.size()); i++) {
            ItemStack stack = stacks.get(i);
            if (stack.isEmpty()) {
                continue;
            }
            ChestType type = ChestType.fromName(DungeonChestValuer.strip(stack.getHoverName().getString()));
            if (type == null) {
                continue;
            }
            List<String> lore = DungeonChestValuer.cleanLore(stack);
            if (!lore.contains("Contents")) {
                continue;
            }
            out.add(DungeonChestValuer.fromLore(type, i, lore, DungeonChestValuer.loreTiers(stack)));
        }
        out.sort(Comparator.comparingLong(ChestValue::profit).reversed());
        return out;
    }

    /** Floor for a run-view title ("Master Catacombs - Floor VII" -> "M7"), falling back to the last clicked head's floor when the title is truncated. */
    public static String floorFromRunViewTitle(String title) {
        Matcher m = DungeonChestValuer.RUN_VIEW_TITLE.matcher(title);
        if (!m.matches()) {
            return null;
        }
        Integer n = DungeonChestValuer.roman(m.group(2));
        return n == null ? lastKnownRunFloor : (m.group(1) != null ? "M" : "F") + n;
    }

    /** Floor from a Croesus menu run head: name "Master Mode The Catacombs" -> M, lore "Floor VII" (another mod). */
    public static String floorFromCroesusHead(ItemStack stack) {
        String name = DungeonChestValuer.strip(stack.getHoverName().getString()).trim();
        if (!name.equals("The Catacombs") && !name.equals("Master Mode The Catacombs")) {
            return null;
        }
        for (String line : DungeonChestValuer.cleanLore(stack)) {
            if (line.startsWith("Floor ")) {
                Integer n = DungeonChestValuer.roman(line.substring("Floor ".length()).trim());
                if (n != null) {
                    return (name.startsWith("Master") ? "M" : "F") + n;
                }
            }
        }
        return null;
    }

    public static void rememberRunFloor(String floor) {
        if (floor != null) {
            lastKnownRunFloor = floor;
            lastKnownRunFloorAtMs = System.currentTimeMillis();
        }
    }

    private static Object seenScreen = null;
    private static CroesusRunMemory.Run seenRun = null;

    /** How Lucky Are You counts every chest seen: once per opened run page (not per tick), the run's chests are put in the log
     *  with that run's score (-1 when no finished run fits). The write is the log's own async save, never the render thread. */
    private static void noteSeenChests() {
        CroesusRunMemory.Run run = openRun;
        if (run == null || (seenScreen == runViewScreen && seenRun == run) || runViewChests.isEmpty()
                || !CroesusConfig.getInstance().isLoggerEnabled()) {
            return;
        }
        seenScreen = runViewScreen;
        seenRun = run;
        int score = RunScore.of(runViewFloor, run);
        for (ChestValue v : runViewChests) {
            if (!v.items().isEmpty()) {
                CroesusProfitLog.recordSeen(run.id, runViewFloor, v, score);
            }
        }
    }

    public static String floorForChestScreen() {
        if (DungeonState.isInDungeon() && DungeonState.getFloor() != null) {
            return DungeonState.getFloor();
        }
        if (lastKnownRunFloor != null && System.currentTimeMillis() - lastKnownRunFloorAtMs < RUN_FLOOR_MEMORY_MS) {
            return lastKnownRunFloor;
        }
        return "Unknown";
    }

    /** Call right BEFORE a click on slot 31 of a reward chest screen is sent. No-op unless the logger is on and the button is a real claimable chest. */
    public static void onClaimClick(AbstractContainerScreen<?> screen, String source) {
        noteClaim(screen);
        if (!CroesusConfig.getInstance().isLoggerEnabled()) {
            return;
        }
        ChestType type = ChestType.fromName(titleOf(screen));
        if (type == null) {
            return;
        }
        List<ItemStack> stacks = containerStacks(screen);
        if (claimButton(stacks) == null) {
            return;
        }
        ChestValue value = DungeonChestValuer.fromChestScreen(type, stacks);
        String floor = floorForChestScreen();
        CroesusRunMemory.Run run = openRun;
        pending = new PendingClaim(value, floor, screen.getMenu().containerId, System.currentTimeMillis(), source,
                run == null ? null : run.id, RunScore.of(floor, run));
        pendingFailed = false;
    }

    /** The claim button when the container has one and it is claimable, else null. */
    private static ItemStack claimButton(List<ItemStack> stacks) {
        return stacks.size() > DungeonChestValuer.CLAIM_BUTTON_SLOT
                && DungeonChestValuer.isClaimableButton(stacks.get(DungeonChestValuer.CLAIM_BUTTON_SLOT))
                ? stacks.get(DungeonChestValuer.CLAIM_BUTTON_SLOT) : null;
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return;
        }
        com.killer560.hub.gui.BelowTooltip.register(screen, (s, graphics, mouseX, mouseY, partialTick) -> {
            try {
                render(containerScreen, graphics);
            } catch (Exception e) {
                LOGGER.error("[ChestProfit] Render failed", e);
            }
        });
        // Only Escape and the Emergency Cancel Key stop a run (macrostop/MacroStop, raw, ahead of this hook). While one
        // runs every other key is swallowed (a stray number key in a Hypixel menu is a real hotbar-swap packet); Escape still closes the menu.
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
            try {
                // A hidden run takes no hotbar swap or drop either (each is a real click on it); Escape still closes.
                return !AutoCroesusFeature.isBusy() || event.key() == InputConstants.KEY_ESCAPE;
            } catch (Exception e) {
                LOGGER.error("[Croesus] Key hook failed", e);
                return true;
            }
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            try {
                if (AutoCroesusFeature.tryClickStartButton(event.x(), event.y())) {
                    return false;
                }
                if (!active()) {
                    return true;
                }
                Slot hovered = ((AbstractContainerScreenAccessor) containerScreen).killer560smod$getHoveredSlot();
                if (hovered == null) {
                    return true;
                }
                String title = titleOf(containerScreen);
                if (DungeonChestValuer.CROESUS_MENU_TITLE.matcher(title).matches()) {
                    String floor = floorFromCroesusHead(hovered.getItem());
                    rememberRunFloor(floor);
                    rememberRunHead(pageOf(title), hovered.index, hovered.getItem());
                } else if (hovered.index == DungeonChestValuer.CLAIM_BUTTON_SLOT && ChestType.fromName(title) != null) {
                    onClaimClick(containerScreen, "manual");
                }
            } catch (Exception e) {
                LOGGER.error("[ChestProfit] Click hook failed", e);
            }
            return true;
        });
    }

    private static void tick(Minecraft client) {
        resolvePending(client);
        if (!active()) {
            kind = Kind.NONE;
            return;
        }
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) {
            setKind(Kind.NONE, "");
            return;
        }
        String title = titleOf(screen);
        if (DungeonChestValuer.CROESUS_MENU_TITLE.matcher(title).matches()) {
            runViewScreen = null;
            statesFor(screen);
            runViewChests = List.of();
            chestScreenValue = null;
            setKind(Kind.CROESUS_MENU, title);
            return;
        }
        if (DungeonChestValuer.RUN_VIEW_TITLE.matcher(title).matches()) {
            runViewChests = valueRunView(screen);
            noteKeyWorth(runViewChests);
            chestMarks = chestMarks(runViewChests, openRun, screen.getMenu().slots.size());
            runViewScreen = screen;
            runViewFloor = floorFromRunViewTitle(title);
            rememberRunFloor(runViewFloor);
            noteSeenChests();
            chestScreenValue = null;
            setKind(Kind.RUN_VIEW, title);
            return;
        }
        runViewScreen = null;
        ChestType type = ChestType.fromName(title);
        if (type != null) {
            List<ItemStack> stacks = containerStacks(screen);
            if (stacks.size() > DungeonChestValuer.CLAIM_BUTTON_SLOT) {
                chestScreenValue = DungeonChestValuer.fromChestScreen(type, stacks);
                runViewChests = List.of();
                setKind(Kind.CHEST, title);
                return;
            }
        }
        runViewChests = List.of();
        chestScreenValue = null;
        setKind(Kind.NONE, "");
    }

    /**
     * The head's own lore is all the client is told: {@code "No chests opened yet!"} is present on an untouched run and
     * gone once anything is claimed, so this is a two-state answer and cannot tell one chest left from fully emptied.
     */
    /**
     * The run states of {@code screen}'s slots as they are right now, re-read whenever the screen or any run slot's stack
     * changed (an identity fingerprint, 28 comparisons a frame). Empty for anything but a Croesus menu whose items have arrived.
     */
    private static final byte[] NO_STATES = new byte[0];

    private static byte[] statesFor(AbstractContainerScreen<?> screen) {
        // Called per drawn slot per frame in every container: the title test goes through the per-title cache.
        if (screen == null) {
            return NO_STATES;
        }
        frameTitle(screen);
        if (!frameTitleIsCroesus) {
            return NO_STATES;
        }
        List<Slot> slots = screen.getMenu().slots;
        int fp = 31 * CroesusRunMemory.version() + (int) AutoCroesusFeature.keyWorthFloor()
                + 7 * CroesusRunMemory.activeClaims(System.currentTimeMillis(), CLAIM_TRUST_MS);
        for (int slot : DungeonChestValuer.RUN_HEAD_SLOTS) {
            fp = 31 * fp + (slot < slots.size() ? System.identityHashCode(slots.get(slot).getItem()) : 0);
        }
        fp = 31 * fp + (pageComplete(slots) ? 1 : 0);
        if (screen == runHeadScreen && !screen.getMenu().getCarried().isEmpty()) {
            // A click on a run head shows it on the cursor (slot empty) until the server answers; re-reading then would let the next run of the same party take the clicked run's place and memory. Keep what this screen showed before the click.
            return runHeadState;
        }
        if (screen != runHeadScreen || fp != runHeadFingerprint) {
            readRunHeads(screen);
            runHeadScreen = screen;
            runHeadFingerprint = fp;
        }
        return runHeadState;
    }

    /** Every run head of the page has arrived: a slot after the last head (the bottom bar) holds something. */
    private static boolean pageComplete(List<Slot> slots) {
        int last = DungeonChestValuer.RUN_HEAD_SLOTS[DungeonChestValuer.RUN_HEAD_SLOTS.length - 1];
        for (int i = last + 1; i < slots.size() - 36; i++) {
            if (!slots.get(i).getItem().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static void readRunHeads(AbstractContainerScreen<?> screen) {
        List<ItemStack> stacks = containerStacks(screen);
        int headPage = pageOf(titleOf(screen));
        byte[] state = new byte[stacks.size()];
        long now = System.currentTimeMillis();
        List<CroesusRunMemory.Entry> entries = new ArrayList<>();
        List<ItemStack> entryHeads = new ArrayList<>();
        for (int i = 0; i < DungeonChestValuer.RUN_HEAD_SLOTS.length; i++) {
            int slot = DungeonChestValuer.RUN_HEAD_SLOTS[i];
            if (slot >= stacks.size()) {
                break;
            }
            ItemStack head = stacks.get(slot);
            if (head.isEmpty() || floorFromCroesusHead(head) == null) {
                continue;
            }
            List<String> lore = DungeonChestValuer.cleanLore(head);
            entries.add(CroesusRunMemory.entry(slot, (headPage - 1) * DungeonChestValuer.RUN_HEAD_SLOTS.length + i,
                    runSignature(head, lore), lore, now));
            entryHeads.add(head);
        }
        // Hypixel sends the page one set_slot at a time, heads first and the bottom bar last. Matching a half page for good would pair later heads with other runs' memory (fake "needs key", "not looked at").
        boolean complete = pageComplete(screen.getMenu().slots);
        CroesusRunMemory.Run[] matched = CroesusRunMemory.match(entries, complete);
        Map<Integer, CroesusRunMemory.Run> bySlot = new HashMap<>();
        Map<Integer, CroesusRunMemory.Entry> entries2 = new HashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            int slot = entries.get(i).slot();
            ItemStack head = entryHeads.get(i);
            CroesusRunMemory.Run run = matched[i];
            if (run != null) {
                bySlot.put(slot, run);
            }
            entries2.put(slot, entries.get(i));
            byte st = headState(run, head);
            state[slot] = st;
            logTransition(run != null ? run.id : headPage + ":" + slot, st, run);
        }
        runHeadState = state;
        runHeadContainerId = screen.getMenu().containerId;
        runBySlot = bySlot;
        entryBySlot = entries2;
        if (!complete) {
            return; // the page's items have not all arrived: keep what this page held last time
        }
        Matcher m = MENU_PAGE.matcher(titleOf(screen));
        int page = headPage;
        int pages = m.matches() ? Math.max(1, Integer.parseInt(m.group(2))) : 1;
        // Each page as read (each run's expiry and state) is kept with the run memory, saved, so the totals survive a restart.
        List<CroesusRunMemory.PageRun> pageRuns = entries.stream()
                .map(e -> new CroesusRunMemory.PageRun(e.expiresAt(), e.tolMs(), state[e.slot()])).toList();
        CroesusRunMemory.notePage(page, pages, pageRuns, now);
    }

    /** {unclaimed, claimed, pages seen and current, pages, worth a key, not looked at} across every Croesus page read, this session or before a restart (past-expiry runs left out). */
    public static int[] runTotals() {
        return CroesusRunMemory.pageTotals(System.currentTimeMillis(), RUN_UNCLAIMED, RUN_NEEDS_KEY, RUN_UNKNOWN);
    }

    /** A run's state from its head (unclaimed / done / which chest was opened); whether the rest is worth a key comes from the run's chests as last seen in its run view this session. */
    private static byte headState(CroesusRunMemory.Run run, ItemStack head) {
        List<String> lore = DungeonChestValuer.cleanLore(head);
        if (lore.contains(RUN_DONE_LORE)) {
            return RUN_DONE;
        }
        boolean fresh = run != null && run.claimType != null && System.currentTimeMillis() - run.claimAtMs < CLAIM_TRUST_MS;
        if (fresh && run.claimKeyed) {
            return RUN_DONE; // a keyed claim just seen: the head will say "No more chests to open!" in a moment
        }
        String opened = null;
        if (lore.contains(DungeonChestValuer.RUN_UNOPENED_LORE)) {
            if (!fresh) {
                return RUN_UNCLAIMED;
            }
            opened = run.claimType; // the head lags a claim seen in the chest screen
        }
        String shown = openedChest(lore);
        opened = shown != null ? shown : opened;
        Map<String, Long> chests = run == null ? null : run.chests;
        if (chests == null) {
            return RUN_UNKNOWN;
        }
        long floor = AutoCroesusFeature.keyWorthFloor();
        for (Map.Entry<String, Long> e : chests.entrySet()) {
            if (!e.getKey().equals(opened) && e.getValue() >= floor) {
                return RUN_NEEDS_KEY;
            }
        }
        return RUN_OPENED;
    }

    /** The chest a run head's "Opened Chest: X" line names (a ChestType name), or null. */
    static String openedChest(List<String> lore) {
        String opened = null;
        for (String line : lore) {
            Matcher m = OPENED_CHEST.matcher(line);
            if (m.matches()) {
                ChestType t = ChestType.fromName(m.group(1).trim());
                opened = t == null ? null : t.name();
            }
        }
        return opened;
    }

    /** Which run a head is, stable while Croesus keeps it: name (Master or not), floor and players; the expiry, "Completed: x ago" and "Opened Chest" lines change, so they are not used. */
    static String runSignature(ItemStack head, List<String> lore) {
        StringBuilder sb = new StringBuilder(DungeonChestValuer.strip(head.getHoverName().getString()).trim());
        boolean players = false;
        for (String line : lore) {
            if (line.startsWith("Floor ")) {
                sb.append('|').append(line);
            } else if (line.equals("Players:")) {
                players = true;
            } else if (players && line.isBlank()) {
                players = false;
            } else if (players) {
                sb.append('|').append(line.trim());
            }
        }
        return sb.toString();
    }

    static int pageOf(String title) {
        Matcher m = MENU_PAGE.matcher(title == null ? "" : title);
        return m.matches() ? Integer.parseInt(m.group(1)) : 1;
    }

    /**
     * The head the run view about to open belongs to (his click, or Auto Croesus's): the remembered run the last read of
     * that page matched to the slot, or a new one. Runs are known by party, floor and expiry instant, not slot ({@link CroesusRunMemory}).
     */
    public static void rememberRunHead(int page, int slot, ItemStack head) {
        if (head == null || head.isEmpty() || floorFromCroesusHead(head) == null) {
            return;
        }
        CroesusRunMemory.Run run = runBySlot.get(slot);
        CroesusRunMemory.Entry e = entryBySlot.get(slot);
        List<String> lore = DungeonChestValuer.cleanLore(head);
        String sig = runSignature(head, lore);
        if (e == null || !e.sig().equals(sig)) {
            int index = java.util.Arrays.stream(DungeonChestValuer.RUN_HEAD_SLOTS).boxed().toList().indexOf(slot);
            e = CroesusRunMemory.entry(slot, (page - 1) * DungeonChestValuer.RUN_HEAD_SLOTS.length + Math.max(0, index),
                    sig, lore, System.currentTimeMillis());
            run = null;
        }
        openRun = run != null ? run : CroesusRunMemory.create(e);
    }

    /** In a reward chest screen, right before its claim is sent: this run's chest of that type is taken (with a key if the button listed one). Recorded whatever the logger setting. */
    private static void noteClaim(AbstractContainerScreen<?> screen) {
        CroesusRunMemory.Run run = openRun;
        ChestType type = ChestType.fromName(titleOf(screen));
        if (run == null || type == null) {
            return;
        }
        ItemStack button = claimButton(containerStacks(screen));
        if (button == null) {
            return;
        }
        boolean keyed = DungeonChestValuer.cleanLore(button).contains("Dungeon Chest Key");
        CroesusRunMemory.noteClaim(run, type.name(), keyed, System.currentTimeMillis());
        LOGGER.info("[Croesus] Claim seen in the {} chest of run {}{}", type.display, CroesusRunMemory.describe(run),
                keyed ? " (with a key)" : "");
    }

    /** INFO when a run's state changes (at most 20 lines a minute). */
    private static void logTransition(String key, byte st, CroesusRunMemory.Run run) {
        Byte was = LOGGED_STATE.put(key, st);
        if (was == null || was == st) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - logWindowStartMs > 60_000L) {
            logWindowStartMs = now;
            logLinesInWindow = 0;
        }
        if (++logLinesInWindow <= 20) {
            LOGGER.info("[Croesus] Run {} state {} -> {} (view known: {}, claim seen: {})", key, stateName(was),
                    stateName(st), run != null && run.chests != null, run != null && run.claimType != null);
        }
    }

    private static String stateName(byte st) {
        return switch (st) {
            case RUN_UNCLAIMED -> "unclaimed";
            case RUN_NEEDS_KEY -> "needs-key";
            case RUN_OPENED -> "opened";
            case RUN_DONE -> "key-used";
            case RUN_UNKNOWN -> "not-looked-at";
            default -> "none";
        };
    }

    /**
     * In a run view: each chest not opened yet, with what it would make after a key, recorded for the run's head. The
     * head's "Opened Chest: X" then says which one was taken, and the run needs a key while any other clears Auto
     * Croesus's key floor ({@code AutoCroesusFeature.keyWorthFloor()}, read when drawn).
     */
    private static void noteKeyWorth(List<ChestValue> chests) {
        CroesusRunMemory.Run run = openRun;
        if (run == null || chests.isEmpty() || !DungeonChestValuer.pricesReady() || DungeonChestValuer.anyUnknown(chests)) {
            return;
        }
        Map<String, Long> left = new java.util.HashMap<>();
        for (ChestValue c : chests) {
            if (!c.opened() && c.slot() >= 0) {
                left.merge(c.type().name(), DungeonChestValuer.profitWithKey(c), Math::max);
            }
        }
        CroesusRunMemory.noteChests(run, left);
    }


    static final byte CHEST_FREE = 1;
    static final byte CHEST_KEY = 2;
    /** The run view the marks below were worked out for (null when no run view is open). */
    private static volatile AbstractContainerScreen<?> runViewScreen = null;
    /** Per menu slot of {@link #runViewScreen}: 0, {@link #CHEST_FREE} or {@link #CHEST_KEY}. */
    private static volatile byte[] chestMarks = new byte[0];

    /**
     * Nothing claimed yet: GREEN on the most profitable chest at its normal cost (the free claim) when that profit is
     * positive, ORANGE on the best of the rest whose profit after a key clears Auto Croesus's key floor. One chest
     * claimed without a key: no green, the same orange rule over what is left. A key used: nothing. The orange rule
     * is exactly {@link #headState}'s "needs a key", so the list and this view agree.
     */
    static byte[] chestMarks(List<ChestValue> chests, CroesusRunMemory.Run run, int size) {
        byte[] out = new byte[size];
        String claimed = null;
        int opened = 0;
        for (ChestValue c : chests) {
            if (c.opened()) {
                opened++;
                claimed = c.type().name();
            }
        }
        boolean fresh = run != null && run.claimType != null && System.currentTimeMillis() - run.claimAtMs < CLAIM_TRUST_MS;
        if (opened >= 2 || (fresh && run.claimKeyed) || !DungeonChestValuer.pricesReady()
                || DungeonChestValuer.anyUnknown(chests)) {
            return out;
        }
        if (claimed == null && fresh) {
            claimed = run.claimType; // the view lags a claim seen in the chest screen
        }
        ChestValue free = null;
        if (claimed == null) {
            for (ChestValue c : chests) {
                if (!c.opened() && c.slot() >= 0 && (free == null || c.profit() > free.profit())) {
                    free = c;
                }
            }
        }
        long floor = AutoCroesusFeature.keyWorthFloor();
        ChestValue key = null;
        long keyProfit = Long.MIN_VALUE;
        for (ChestValue c : chests) {
            if (c.opened() || c.slot() < 0 || c == free || c.type().name().equals(claimed)) {
                continue;
            }
            long p = DungeonChestValuer.profitWithKey(c);
            if (p >= floor && p > keyProfit) {
                key = c;
                keyProfit = p;
            }
        }
        // Green only on a free claim that makes money; the best chest stays out of the orange pick either way.
        if (free != null && free.profit() > 0 && free.slot() < size) {
            out[free.slot()] = CHEST_FREE;
        }
        if (key != null && key.slot() < size) {
            out[key.slot()] = CHEST_KEY;
        }
        return out;
    }

    public static byte[] chestMarksForTest() {
        return runViewScreen == null ? new byte[0] : chestMarks.clone();
    }

    private static void drawChestSlot(GuiGraphicsExtractor graphics, Slot slot) {
        byte[] marks = chestMarks;
        if (slot.index < 0 || slot.index >= marks.length || marks[slot.index] == 0) {
            return;
        }
        CroesusConfig cfg = CroesusConfig.getInstance();
        boolean free = marks[slot.index] == CHEST_FREE;
        if ((free ? !cfg.isHighlightFreeChest() : !cfg.isHighlightKeyChest())
                || !SlotHighlights.claim(SlotHighlights.Layer.CROESUS_CHEST, slot)) {
            return;
        }
        int rgb = SlotHighlights.drew(SlotHighlights.Layer.CROESUS_CHEST, free ? cfg.getChestFreeColor() : cfg.drawnChestKeyColor());
        int x = slot.x;
        int y = slot.y;
        filledOutline(graphics, x, y, CHEST_MARK_FILL_ALPHA, 0xFF, rgb);
    }

    public static byte[] runStatesForTest() {
        return runHeadState.clone();
    }

    public static void clearKeyWorthForTest() {
        CroesusRunMemory.clearForTest();
        LOGGED_STATE.clear();
        openRun = null;
        runBySlot = Map.of();
        entryBySlot = Map.of();
    }

    public static void reloadRunMemoryForTest() {
        CroesusRunMemory.load();
        LOGGED_STATE.clear();
        openRun = null;
        runBySlot = Map.of();
        entryBySlot = Map.of();
        runHeadScreen = null;
    }

    /** The RUN_* state of a slot of {@code screen} (only the Croesus menu it was read from; RUN_NONE otherwise). */
    private static int runState(AbstractContainerScreen<?> screen, Slot slot) {
        byte[] state = statesFor(screen);
        return slot.index >= 0 && slot.index < state.length ? state[slot.index] : 0;
    }

    public static int runStateForTest(AbstractContainerScreen<?> screen, int slot) {
        return slot >= 0 && slot < screen.getMenu().slots.size() ? runState(screen, screen.getMenu().slots.get(slot)) : 0;
    }

    /** Highlight Runs, behind the item: called at the one {@code Slot.isFake()} call in {@code extractSlot}, where the pose is the container's, so the item, hover highlight and tooltip all cover it. */
    public static void drawRunSlot(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        CroesusConfig cfg = CroesusConfig.getInstance();
        if (!cfg.isChestProfitEnabled()) {
            return;
        }
        if (screen == runViewScreen) {
            drawChestSlot(graphics, slot); // a run's chest view: behind the item, under the tooltip, as in the list
            return;
        }
        if (!cfg.isHighlightRuns()) {
            return;
        }
        int state = runState(screen, slot);
        if (state == 0 || !SlotHighlights.claim(SlotHighlights.Layer.CROESUS_RUN, slot)) {
            return;
        }

        int x = slot.x;
        int y = slot.y;
        switch (state) {
            case RUN_UNCLAIMED -> {
                filledOutline(graphics, x, y, RUN_UNCLAIMED_FILL_ALPHA, RUN_UNCLAIMED_BORDER_ALPHA,
                        SlotHighlights.drew(SlotHighlights.Layer.CROESUS_RUN, cfg.drawnRunUnclaimedColor()));
            }
            case RUN_NEEDS_KEY -> {
                // A stronger fill and a 2 px border, plus the key mark over the item (drawRunGlyph), so the hue is not the only cue.
                filledOutline(graphics, x, y, RUN_KEY_FILL_ALPHA, RUN_KEY_BORDER_ALPHA, cfg.getRunKeyColor());
            }
            // Both blue states are solid 2 px outlines with no fill (the fill keeps unclaimed and needs-a-key louder); teal = not looked at, gray-blue = opened.
            case RUN_UNKNOWN -> lookOf(graphics, x, y, BoxStyle.OUTLINE, 0xFF000000 | cfg.getRunUnknownColor());
            case RUN_OPENED -> lookOf(graphics, x, y, BoxStyle.OUTLINE, 0xFF000000 | cfg.getRunOpenedColor());
            default -> lookOf(graphics, x, y, BoxStyle.FILL, (RUN_USED_FILL_ALPHA << 24) | cfg.getRunClaimedColor());
        }
    }

    /** A run mark whose own look is {@code own}: kept at the default style, else drawn in the player's choice. */
    private static void lookOf(GuiGraphicsExtractor graphics, int x, int y, BoxStyle own, int argb) {
        SlotHighlights.Layer layer = SlotHighlights.Layer.CROESUS_RUN;
        BoxStyle s = SlotStyles.of(layer) == SlotStyles.def(layer) ? own : SlotStyles.of(layer);
        if (s.fill()) {
            graphics.fill(x, y, x + 16, y + 16, argb);
        }
        if (s.outline()) {
            outline(graphics, x, y, own == BoxStyle.FILL ? 0xFF000000 | argb : argb);
        }
    }

    /** The slot filled at {@code fillAlpha} under a 2 px border at {@code borderAlpha}, both in {@code rgb}. */
    private static void filledOutline(GuiGraphicsExtractor graphics, int x, int y, int fillAlpha, int borderAlpha, int rgb) {
        BoxStyle s = SlotStyles.of(SlotHighlights.Layer.CROESUS_CHEST);
        if (s.fill()) {
            graphics.fill(x, y, x + 16, y + 16, (fillAlpha << 24) | rgb);
        }
        if (s.outline()) {
            outline(graphics, x, y, (borderAlpha << 24) | rgb);
        }
    }

    /** A 2 px solid outline, no fill: the not-looked-at and opened runs. */
    private static void outline(GuiGraphicsExtractor graphics, int x, int y, int argb) {
        insetBorder(graphics, x, y, argb);
        insetBorder(graphics, x + 1, y + 1, 14, argb);
    }

    /** A 1 px border inside the 16x16 slot, so neighboring borders never touch. */
    private static void insetBorder(GuiGraphicsExtractor graphics, int x, int y, int argb) {
        insetBorder(graphics, x, y, 16, argb);
    }

    private static void insetBorder(GuiGraphicsExtractor graphics, int x, int y, int size, int argb) {
        graphics.fill(x, y, x + size, y + 1, argb);
        graphics.fill(x, y + size - 1, x + size, y + size, argb);
        graphics.fill(x, y + 1, x + 1, y + size - 1, argb);
        graphics.fill(x + size - 1, y + 1, x + size, y + size - 1, argb);
    }

    /** 5x5 marks, drawn on a dark plate in the slot's top-right corner, so a state reads without its color too. */
    private static final String[] KEY_MARK = {".....", "XX...", "XXXXX", "...XX", "....."};

    /** The corner mark over the item (end of {@code extractSlot}, still under the tooltip): a key on a run worth a key. */
    public static void drawRunGlyph(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        CroesusConfig cfg = CroesusConfig.getInstance();
        if (!cfg.isChestProfitEnabled() || !cfg.isHighlightRuns()) {
            return;
        }
        int state = runState(screen, slot);
        if (state != RUN_NEEDS_KEY) {
            return;
        }
        String[] mark = KEY_MARK;
        int argb = 0xFF000000 | cfg.getRunKeyColor();
        int x0 = slot.x + 11;
        int y0 = slot.y;
        graphics.fill(x0 - 1, y0, x0 + 5, y0 + 6, 0xFF101010);
        for (int r = 0; r < 5; r++) {
            for (int col = 0; col < 5; col++) {
                if (mark[r].charAt(col) == 'X') {
                    graphics.fill(x0 + col, y0 + r, x0 + col + 1, y0 + r + 1, argb);
                }
            }
        }
    }

    /**
     * Hide Opened Runs: a run with nothing left to do (opened with nothing worth a key, or done with a key) is not
     * drawn, only its texture; click, number key, hover and tooltip still work there. A run that needs a key or was not
     * looked at yet is never hidden.
     */
    public static boolean hidesSlot(AbstractContainerScreen<?> screen, Slot slot) {
        if (slot == null || !CroesusConfig.getInstance().isHideOpenedRuns()) {
            return false;
        }
        int st = runState(screen, slot);
        return st == RUN_OPENED || st == RUN_DONE;
    }

    private static void setKind(Kind newKind, String title) {
        kind = newKind;
    }

    private static void resolvePending(Minecraft client) {
        PendingClaim claim = pending;
        if (claim == null) {
            return;
        }
        long elapsed = System.currentTimeMillis() - claim.clickedAtMs();
        if (pendingFailed) {
            LOGGER.info("[Croesus] Claim of {} chest rejected by server chat - not logged", claim.value().type().display);
            pending = null;
            pendingFailed = false;
            return;
        }
        if (elapsed < CONFIRM_MIN_MS) {
            return;
        }
        boolean sameScreen = McCompat.screen(client) instanceof AbstractContainerScreen<?> s
                && s.getMenu().containerId == claim.containerId()
                && ChestType.fromName(titleOf(s)) == claim.value().type();
        boolean stillClaimable = sameScreen
                && claimButton(containerStacks((AbstractContainerScreen<?>) McCompat.screen(client))) != null;
        if (!sameScreen || !stillClaimable) {
            pending = null;
            commit(claim);
            return;
        }
        if (elapsed > CONFIRM_GIVE_UP_MS) {
            LOGGER.info("[Croesus] Claim of {} chest never confirmed (screen unchanged after {}ms) - not logged",
                    claim.value().type().display, elapsed);
            pending = null;
        }
    }

    private static void commit(PendingClaim claim) {
        ChestValue v = claim.value();
        CroesusProfitLog.record(claim.floor(), v, claim.source(), claim.runKey(), claim.score());
        if (!CroesusConfig.getInstance().isLoggerChatSummary()) {
            return;
        }
        Map<String, CroesusProfitLog.Totals> session = CroesusProfitLog.session();
        Map<String, CroesusProfitLog.Totals> allTime = CroesusProfitLog.allTime();
        CroesusProfitLog.Totals s = session.get(CroesusProfitLog.ALL);
        CroesusProfitLog.Totals a = allTime.get(CroesusProfitLog.ALL);
        ModChat.send("Croesus",
                ModChat.text("Claimed "),
                ModChat.value(v.type().display + " Chest"),
                ModChat.dim(" (" + claim.floor() + ") "),
                profitComponent(v.profit()),
                ModChat.dim(" | session "),
                profitComponent(s == null ? 0 : s.profit),
                ModChat.dim(" | all-time "),
                profitComponent(a == null ? 0 : a.profit),
                v.unpricedCount() > 0 ? ModChat.dim(" (" + v.unpricedCount() + " unpriced)") : ModChat.dim(""));
    }

    private static net.minecraft.network.chat.MutableComponent profitComponent(long profit) {
        return profit >= 0 ? ModChat.good(signed(profit)) : ModChat.bad(signed(profit));
    }

    private record Line(String text, int color, String right, int rightColor, Component rich) {
        Line(String text, int color, String right, int rightColor) {
            this(text, color, right, rightColor, null);
        }
    }

    /** The color legend: one line, each state's color swatch (or mark) and a word. */
    private static Line legendLine(CroesusConfig cfg) {
        net.minecraft.network.chat.MutableComponent c = Component.empty();
        legendPart(c, "\u25A0", cfg.drawnRunUnclaimedColor(), "new  ");
        legendPart(c, "\u25A0", cfg.getRunKeyColor(), "key  ");
        legendPart(c, "□", cfg.getRunUnknownColor(), "unchecked  ");
        legendPart(c, "\u25A1", cfg.getRunOpenedColor(), "done  ");
        // The key-used tint is near black: drawn on the dark panel as a lighter gray of the same hue.
        legendPart(c, "\u25A0", lighten(cfg.getRunClaimedColor()), "used");
        return new Line(c.getString(), 0xFF000000 | ModChat.DIM, null, 0, c);
    }

    private static void legendPart(net.minecraft.network.chat.MutableComponent c, String mark, int rgb, String word) {
        c.append(Component.literal(mark).withStyle(net.minecraft.network.chat.Style.EMPTY
                .withColor(net.minecraft.network.chat.TextColor.fromRgb(rgb & 0xFFFFFF))));
        c.append(Component.literal(word).withStyle(net.minecraft.network.chat.Style.EMPTY
                .withColor(net.minecraft.network.chat.TextColor.fromRgb(ModChat.DIM))));
    }

    private static int lighten(int rgb) {
        int r = (rgb >> 16) & 255;
        int g = (rgb >> 8) & 255;
        int b = rgb & 255;
        return r + g + b > 3 * 90 ? rgb : ((r + 96) << 16) | ((g + 96) << 8) | (b + 96);
    }

    // titleOf() and the Croesus title regex for the screen drawn last frame: a Screen's title is final and a Component's text depends only on it and the Language, so keying on the title object (and Language) is exact and saves a String build and regex per frame per container.
    private static net.minecraft.network.chat.Component frameTitleKey;
    private static net.minecraft.locale.Language frameTitleLanguage;
    private static String frameTitle = "";
    private static boolean frameTitleIsCroesus;

    private static String frameTitle(Screen screen) {
        net.minecraft.network.chat.Component key = screen.getTitle();
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (key != frameTitleKey || language != frameTitleLanguage) {
            frameTitle = titleOf(screen);
            frameTitleIsCroesus = DungeonChestValuer.CROESUS_MENU_TITLE.matcher(frameTitle).matches();
            frameTitleKey = key;
            frameTitleLanguage = language;
        }
        return frameTitle;
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
        if (McCompat.screen(Minecraft.getInstance()) != screen) {
            return;
        }
        // Drawn from the container screen's own pass, so it sits over the menu, not under its darkened background (see AutoCroesusFeature.renderStartButton).
        AutoCroesusFeature.renderStartButton(graphics);
        if (!CroesusConfig.getInstance().isChestProfitEnabled()) {
            return;
        }
        String title = frameTitle(screen);
        boolean croesusMenu = frameTitleIsCroesus;
        // Every other container draws nothing: return before the panel's position and lines are built.
        if (!croesusMenu && kind != Kind.RUN_VIEW && kind != Kind.CHEST) {
            return;
        }
        ContainerPos pos = positions(screen);
        List<Line> lines = new ArrayList<>();
        if (croesusMenu) {
            // The run highlight is drawn per slot (drawRunSlot); this is only the info box, drawn once THIS screen's items are in.
            if (!CroesusConfig.getInstance().isHighlightRuns()) {
                return;
            }
            statesFor(screen);
            if (containerStacks(screen).stream().allMatch(ItemStack::isEmpty)) {
                return;
            }
            int[] t = runTotals();
            boolean partial = t[2] < t[3];
            String plus = partial ? "+" : "";
            lines.add(new Line("Croesus", 0xFF000000 | ModChat.ORANGE, null, 0));
            lines.add(new Line("Unclaimed runs", 0xFF000000 | ModChat.TEXT, t[0] + plus + " / " + MAX_STORED_RUNS,
                    0xFF000000 | (t[0] > 0 ? ModChat.GOOD : ModChat.DIM)));
            lines.add(new Line("Already claimed", 0xFF000000 | ModChat.TEXT, t[1] + plus, 0xFF000000 | ModChat.DIM));
            if (t[4] > 0 || t[5] > 0) {
                lines.add(new Line("Worth a key", 0xFF000000 | ModChat.TEXT, t[4] + plus + (t[5] > 0 ? " (" + t[5] + " not looked at)" : ""),
                        0xFF000000 | ModChat.LIGHT_ORANGE));
            }
            if (partial) {
                lines.add(new Line("Pages seen " + t[2] + " of " + t[3], 0xFF000000 | ModChat.DIM, null, 0));
            }
            if (CroesusConfig.getInstance().isShowRunLegend()) {
                lines.add(legendLine(CroesusConfig.getInstance()));
            }
            drawPanel(screen, graphics, pos, lines);
            return;
        }
        // Line index -> the slot it names (run view), or the reward name to find in the chest.
        java.util.Map<Integer, Object> rowOf = new java.util.HashMap<>();
        if (kind == Kind.RUN_VIEW && DungeonChestValuer.RUN_VIEW_TITLE.matcher(title).matches()) {
            lines.add(new Line("Chest Profit" + (runViewFloor != null ? " - " + runViewFloor : ""), 0xFF000000 | ModChat.ORANGE, null, 0));
            if (!DungeonChestValuer.pricesReady()) {
                lines.add(new Line("Fetching prices...", 0xFF000000 | ModChat.DIM, null, 0));
            }
            List<ChestValue> chests = runViewChests;
            byte[] marks = screen == runViewScreen ? chestMarks : new byte[0];
            ChestValue keyChest = null;
            for (ChestValue c : chests) {
                String label = c.type().display + (c.opened() ? " (opened)" : "") + (c.unpricedCount() > 0 ? " *" : "");
                int labelColor = c.opened() ? 0xFF000000 | ModChat.DIM : c.type().color;
                rowOf.put(lines.size(), c.slot());
                lines.add(new Line(label, labelColor, signed(c.profit()), c.opened() ? 0xFF000000 | ModChat.DIM : profitColor(c.profit())));
                if (c.slot() >= 0 && c.slot() < marks.length && marks[c.slot()] == CHEST_KEY) {
                    keyChest = c;
                }
            }
            if (keyChest != null && CroesusConfig.getInstance().isHighlightKeyChest()) {
                long withKey = DungeonChestValuer.profitWithKey(keyChest);
                rowOf.put(lines.size(), keyChest.slot());
                lines.add(new Line("Key: " + keyChest.type().display, 0xFF000000 | ModChat.TEXT, signed(withKey), profitColor(withKey)));
            }
            if (chests.stream().anyMatch(c -> c.unpricedCount() > 0)) {
                lines.add(new Line("* has unpriced items", 0xFF000000 | ModChat.DIM, null, 0));
            }
        } else if (kind == Kind.CHEST && chestScreenValue != null && ChestType.fromName(title) == chestScreenValue.type()) {
            ChestValue v = chestScreenValue;
            lines.add(new Line(v.type().display + " Chest", 0xFF000000 | ModChat.ORANGE, null, 0));
            if (!DungeonChestValuer.pricesReady()) {
                lines.add(new Line("Fetching prices...", 0xFF000000 | ModChat.DIM, null, 0));
            }
            for (PricedItem item : v.items()) {
                String right = item.excluded() ? "excluded" : item.unitPrice() == null ? "?" : DungeonChestValuer.formatCoins(item.total());
                rowOf.put(lines.size(), item.name());
                lines.add(new Line(item.name(), 0xFF000000 | ModChat.TEXT, right,
                        0xFF000000 | (item.unitPrice() == null ? ModChat.DIM : ModChat.LIGHT_ORANGE)));
            }
            lines.add(new Line("Cost", 0xFF000000 | ModChat.TEXT, v.cost() == 0 ? "FREE" : "-" + DungeonChestValuer.formatCoins(v.cost()),
                    0xFF000000 | ModChat.LIGHT_ORANGE));
            lines.add(new Line("Profit", 0xFF000000 | ModChat.ORANGE, signed(v.profit()), profitColor(v.profit())));
        } else {
            return;
        }
        drawPanel(screen, graphics, pos, lines);
        Minecraft mc = Minecraft.getInstance();
        int row = com.killer560.hub.hud.RowHover.row(panelElement, PANEL_PADDING, 10, lines.size(),
                mc.mouseHandler.getScaledXPos(mc.getWindow()), mc.mouseHandler.getScaledYPos(mc.getWindow()));
        com.killer560.hub.hud.RowHover.show(screen, graphics, slotsOf(screen, rowOf.get(row)), false);
    }

    /** The slots of one list line: a chest's own slot, or every reward slot of that name. */
    private static List<Integer> slotsOf(AbstractContainerScreen<?> screen, Object of) {
        if (of instanceof Integer slot) {
            return slot < 0 ? List.of() : List.of(slot);
        }
        List<Integer> out = new ArrayList<>();
        if (of != null) {
            List<ItemStack> stacks = containerStacks(screen);
            for (int i = 0; i < stacks.size(); i++) {
                if (!stacks.get(i).isEmpty()
                        && com.killer560.hub.util.ChatObserver.stripCodes(stacks.get(i).getHoverName().getString()).trim().equals(of)) {
                    out.add(i);
                }
            }
        }
        return out;
    }

    private static String signed(long profit) {
        return (profit >= 0 ? "+" : "") + DungeonChestValuer.formatCoins(profit);
    }

    private static int profitColor(long profit) {
        return 0xFF000000 | (profit >= 0 ? ModChat.GOOD : ModChat.BAD);
    }

    private record ContainerPos(int left, int top, int right) {
    }

    private static ContainerPos positions(AbstractContainerScreen<?> screen) {
        com.killer560.hub.util.mixin.AbstractContainerScreenAccessor acc =
                (com.killer560.hub.util.mixin.AbstractContainerScreenAccessor) screen;
        int left = acc.killer560smod$getLeftPos();
        int top = acc.killer560smod$getTopPos();
        // leftPos = (width - imageWidth) / 2, so the container's right edge mirrors its left edge.
        int right = screen.width - left;
        return new ContainerPos(left, top, right);
    }

    private static void drawPanel(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics,
                                  ContainerPos pos, List<Line> lines) {
        int panelW = panelWidth(lines);
        int panelH = panelHeight(lines);
        // Its own spot beside the container, unless he has placed it in Edit HUD (ContainerOverlayElement).
        int x = pos.right() + 6;
        if (x + panelW > screen.width - 2) {
            x = Math.max(2, pos.left() - panelW - 6);
        }
        int y = Math.max(2, pos.top());
        lastLines = List.copyOf(lines);
        if (panelElement == null) {
            drawLines(graphics, x, y, lines);
            return;
        }
        panelElement.draw(graphics, x, y, panelW, panelH, (g, px, py) -> drawLines(g, px, py, lines));
    }

    private static final int PANEL_GAP = 10;
    private static final int PANEL_PADDING = 4;

    private static int panelWidth(List<Line> lines) {
        Font font = Minecraft.getInstance().font;
        return lines.stream().mapToInt(line -> line.rich() != null ? font.width(line.rich())
                : font.width(line.text()) + (line.right() != null ? PANEL_GAP + font.width(line.right()) : 0))
                .max().orElse(0) + PANEL_PADDING * 2;
    }

    private static int panelHeight(List<Line> lines) {
        return lines.size() * 10 + PANEL_PADDING * 2 - 1;
    }

    /** A line color on a menu theme: the mod's orange, light orange, text and dim map onto the theme's accent, hover accent, text and dim; greens, reds and every other color stay. */
    static int themed(com.killer560.hub.gui.OverlayPalette menu, int argb) {
        int rgb = argb & 0xFFFFFF;
        if (menu == null) {
            return rgb == ModChat.ORANGE ? ThemeAccent.accent(argb) : rgb == ModChat.LIGHT_ORANGE ? ThemeAccent.light(argb) : argb;
        }
        if (rgb == ModChat.ORANGE) {
            return menu.accent();
        }
        if (rgb == ModChat.LIGHT_ORANGE) {
            return menu.accentHover();
        }
        if (rgb == ModChat.TEXT) {
            return menu.text();
        }
        return rgb == ModChat.DIM ? menu.dim() : argb;
    }

    private static void drawLines(GuiGraphicsExtractor graphics, int x, int y, List<Line> lines) {
        Font font = Minecraft.getInstance().font;
        int panelW = panelWidth(lines);
        int panelH = panelHeight(lines);
        // Menu Theme: Default draws exactly the colors below; anything else maps them onto the menu's.
        com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.CHEST_PROFIT);
        graphics.fill(x, y, x + panelW, y + panelH, menu == null ? PANEL_BG : com.killer560.hub.gui.OverlayPalette.alpha(menu.panel(), 0xD0));
        graphics.outline(x, y, panelW, panelH, menu == null ? ThemeAccent.dim(PANEL_BORDER) : menu.border());
        int ty = y + PANEL_PADDING;
        for (Line line : lines) {
            if (line.rich() != null) {
                graphics.text(font, line.rich(), x + PANEL_PADDING, ty, line.color(), !(menu != null && menu.light()));
                ty += 10;
                continue;
            }
            graphics.text(font, line.text(), x + PANEL_PADDING, ty, themed(menu, line.color()), menu == null || !menu.light());
            if (line.right() != null) {
                graphics.text(font, line.right(), x + panelW - PANEL_PADDING - font.width(line.right()), ty,
                        themed(menu, line.rightColor()), menu == null || !menu.light());
            }
            ty += 10;
        }
    }
}
