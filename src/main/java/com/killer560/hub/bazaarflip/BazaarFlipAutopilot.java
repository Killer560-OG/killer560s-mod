package com.killer560.hub.bazaarflip;

import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarOrderParser;
import com.killer560.hub.auction.BazaarProduct;
import com.killer560.hub.bazaar.BazaarPages;
import com.killer560.hub.bazaaradvisor.BazaarAdvisorConfig;
import com.killer560.hub.bazaaradvisor.BazaarAdvisorFeature;
import com.killer560.hub.bazaarflip.autopilot.FlipAction;
import com.killer560.hub.bazaarflip.autopilot.FlipAutopilot;
import com.killer560.hub.bazaarflip.autopilot.FlipOrder;
import com.killer560.hub.bazaarflip.autopilot.FlipPricing;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Bazaar Flipper's autopilot (cheat build only, reached through {@link BazaarFlipFeature#start()} when
 * {@link BazaarFlipConfig#isAutopilot()}). {@link FlipAutopilot#decide} chooses what to do; this class carries it out
 * through Hypixel's Bazaar GUI (pages classified by {@link BazaarPages}, buttons found by name, never by slot) and
 * keeps the books: what the session holds, what each unit cost, which open orders are its own. A page the action does
 * not expect stops the session with "unknown menu". Orders already in Manage Orders at the start and products the
 * player carries are never touched, but for the coins of his own sell offers while Claim My Sell Offers is on. Pacing,
 * gate, click cap and stop are the cycle's ({@link BazaarFlipFeature}).
 */
final class BazaarFlipAutopilot {

    private static final Logger LOGGER = ModLog.get("killer560smod-bazaarflip");
    private static final String CHAT = "Bazaar Flip";

    /** How long one page may take to come up, or a click to show its effect, before the session stops. */
    private static final long STEP_TIMEOUT_MS = 6_000L;
    /** A whole action (several pages) may take this long. */
    private static final long ACTION_TIMEOUT_MS = 30_000L;
    /** A claim that changes nothing visible on the page is taken as done after this. */
    private static final long CLAIM_SOFT_MS = 2_000L;
    /** Bazaar prices are refreshed this often while running (the cycle's "every minute"). */
    private static final long PRODUCTS_REFRESH_MS = 60_000L;
    /** Manage Orders is re-read this often while the session has orders open, so fills and outbids are seen. */
    private static final long ORDERS_REFRESH_MS = 60_000L;
    /**
     * No trade is started on a Bazaar snapshot older than this ({@link BazaarApi#getProductsUpdatedMs}): three refresh
     * intervals, so two failed refreshes are survived. A failed refresh keeps the old products in place.
     */
    static final long MAX_SNAPSHOT_AGE_MS = 3 * PRODUCTS_REFRESH_MS;
    /** With nothing to do, the next decision waits this long. */
    private static final long IDLE_WAIT_MS = 5_000L;
    /** An order that is claimed instead of opening its options is clicked again at most this often. */
    private static final int MAX_ORDER_CLICKS = 3;
    /** A wrong page is closed and the way back taken at most this often per action. */
    private static final int MAX_REOPENS = 2;

    /** "Unit price: 4.7 coins" on the two price pages, "Price per unit: 4.7 coins" on the two confirm pages. */
    private static final Pattern PRICE_PER_UNIT = Pattern.compile("^(?:Price per unit|Unit price): ([\\d,.]{1,20}) coins?$");
    /** "Order amount: 2,000x" / "Offer amount: 50x" - BazaarOrderParser's amount line. */
    private static final Pattern ORDER_AMOUNT = Pattern.compile("^(?:Order|Offer) amount: ([\\d,]{1,15})x$");

    /** What the current step is waiting for after its last click. */
    private enum Expect {
        NONE,
        /** Custom Amount was clicked: Hypixel's sign. */
        SIGN,
        /** A purchase or a returned offer: the product's units in the inventory to rise. */
        CARRIED_UP,
        /** A sale or a listing: the product's units in the inventory to fall. */
        CARRIED_DOWN,
        /** A confirm or cancel: the page to change or close. */
        PAGE_CHANGE,
        /** A claim: items arriving, the page changing, or (coins) a short wait. */
        CLAIM
    }

    /** One order the session placed: when, and how often it was relisted. */
    private record Mine(long placedAtMs, int relists) {
    }

    /** An order just placed, waiting to be seen in Manage Orders so it can be adopted. */
    private record Pending(boolean buy, String name, long atMs, int relists) {
    }

    private static FlipAction action;
    /** True while the current job is reading Manage Orders (no core action). */
    private static boolean refresh;
    private static String refreshWhy = "";
    private static long actionSinceMs;
    private static long commandSentAtMs;
    private static int reopens;
    private static Expect expect = Expect.NONE;
    private static long expectSinceMs;
    private static int expectBaseline;
    private static int expectContainerId = Integer.MIN_VALUE;
    private static String expectSignature = "";
    private static long signAmount;
    private static long signSeenAtMs;
    /** This sell offer's price went out on the sign: the price page again means Hypixel refused it. */
    private static boolean priceTyped;
    private static double quoteEach;
    private static double boughtCoins;
    /** Units the Bought line(s) of the Insta Buy under way said (0: no line yet). */
    private static long boughtUnits;
    /** The carried count CARRIED_UP last saw, and when it last changed: a big buy arrives over several ticks. */
    private static int carriedLast;
    private static long carriedChangedAtMs;
    /** How long the carried count must stay put before a partial delivery is taken as the whole buy. */
    static final long CARRIED_SETTLE_MS = 750L;
    /** Bought, and none in the inventory yet: how long before they count as gone to sacks. */
    static final long NONE_ARRIVED_MS = 3_000L;
    private static int orderClicks;
    /** Set when Cancel Order was clicked (the next Order options page is not a reason to click again). */
    private static boolean cancelClicked;
    /** The second half of a relist, and the relist count the new order carries. */
    private static FlipAction followUp;
    private static int followUpRelists = -1;
    private static int currentRelists = -1;
    private static NpcSale sale;
    /** The Insta Buy's confirm was clicked: Hypixel may show that page again, and a second click buys again. */
    private static boolean confirmClicked;
    /** When the last Bought line of the Insta Buy under way came in. */
    private static long boughtAtMs;
    /** Why the session is ending, while it sells the stock it holds first (null: not ending). */
    private static String endingWhy;
    private static boolean endingIsStop;
    /** Product ids the session bought, by lower-case name, so a late Bought line is still counted. */
    private static final Map<String, String> boughtIds = new HashMap<>();

    /** The Insta Buy under way has bought (or its confirm went out): no click may buy again. */
    private static boolean bought() {
        return confirmClicked || boughtUnits > 0;
    }

    private static final Map<String, Long> holdings = new HashMap<>();
    private static final Map<String, Double> costBasis = new HashMap<>();
    private static final Set<String> avoid = new HashSet<>();
    private static final Set<String> foreignKeys = new HashSet<>();
    private static final Map<String, Mine> mine = new HashMap<>();
    /** The orders an earlier session left open (from the held file): adopted when the first Manage Orders read lists them. */
    private static final Map<String, Mine> earlierMine = new HashMap<>();
    /** The order keys the held file names now. */
    private static Set<String> savedMine = Set.of();
    private static final List<Pending> pending = new ArrayList<>();
    private static List<FlipOrder> orders = List.of();
    /** His own sell offers as Manage Orders last listed them, never a co-op member's. */
    private static final List<HisOffer> hisOffers = new ArrayList<>();
    /** Claims clicked on his offers, by {@link HisOffer#sight}: one that changed nothing is tried once more, then left. */
    private static final Map<String, Integer> hisClaims = new HashMap<>();
    private static final int MAX_HIS_CLAIMS = 2;

    /** One of his sell offers and the slot that shows it. */
    private record HisOffer(FlipOrder offer, int slot) {

        /** How it reads, and how many of his offers read the same: a claim that went through changes one of the two. */
        String sight() {
            return hisOffers.stream().filter(h -> h.offer().equals(offer)).count() + " x " + offer;
        }
    }

    /** The first of his offers whose coins are worth a claim, or null. {@code key}: only offers with it (null: any). */
    private static HisOffer hisToClaim(String key) {
        for (HisOffer h : hisOffers) {
            if ((key == null || key.equals(h.offer().key())) && FlipAutopilot.claimsHis(h.offer(), limits)
                    && hisClaims.getOrDefault(h.sight(), 0) < MAX_HIS_CLAIMS) {
                return h;
            }
        }
        return null;
    }

    private static long ordersReadAtMs;
    private static boolean ordersEverRead;
    private static long productsAskedAtMs;
    private static long idleUntilMs;
    private static int placed;
    private static String lastWaitWhy = "";
    private static FlipAutopilot.Limits limits = FlipAutopilot.Limits.defaults();
    private static double reserve;
    /**
     * Units of a product a live page proved too many this session (its quote or confirm price came out over the purse
     * above the reserve, or no longer beat the sale), by product id: the next decision sizes under it.
     */
    private static final Map<String, Long> unitCap = new HashMap<>();
    /** Times a product's Insta Buy was sized down and tried again this session; past {@link #MAX_RESIZES} it is skipped. */
    private static final Map<String, Integer> resizes = new HashMap<>();
    static final int MAX_RESIZES = 4;
    /** Rounds started this session with Stop At Max Orders off (1 = the first). */
    private static int round = 1;
    /**
     * The purse as the session's own trades leave it, and until when the sidebar is given time to show it: Hypixel
     * redraws the Purse line up to a second after a trade, and a buy sized in that gap spends a fraction of the coins.
     */
    private static double pursePlan;
    private static long purseSettleUntilMs;
    static final long PURSE_SETTLE_MS = 2_500L;

    /** A trade of the session moved the purse by {@code coins} (a sale adds, a Bought line takes). */
    private static void purseMoved(double coins) {
        pursePlan += coins;
        purseSettleUntilMs = System.currentTimeMillis() + PURSE_SETTLE_MS;
    }

    /** True while the sidebar still lacks the session's last trade; past the wait the sidebar is taken as it reads. */
    private static boolean purseSettling(double sidebar, long now) {
        if (now < purseSettleUntilMs && Math.abs(sidebar - pursePlan) > Math.max(2.0, Math.abs(pursePlan) * 0.001)) {
            return true;
        }
        pursePlan = sidebar;
        purseSettleUntilMs = 0L;
        return false;
    }

    private BazaarFlipAutopilot() {
    }

    /** Prepares a session. Null on success, else why it refused. */
    static String begin(Minecraft client, double purse) {
        reset();
        BazaarFlipConfig cfg = BazaarFlipConfig.getInstance();
        reserve = purse * cfg.getAutopilotReservePercent() / 100.0;
        if (purse <= reserve) {
            return String.format(Locale.US, "your purse (%,.0f) is not above the autopilot's reserve (%,.0f).", purse, reserve);
        }
        int orderCap = cfg.isAutopilotMaxOrdersOn() ? cfg.getAutopilotMaxOrders() : Integer.MAX_VALUE;
        pursePlan = purse;
        purseSettleUntilMs = 0L;
        limits = FlipAutopilot.Limits.defaults().withReserve(reserve).withMaxOrdersPerSession(orderCap)
                .withMinCycleProfit(cfg.getMinProfitPerCycle());
        int maxHold = com.killer560.hub.fliphub.FlipHubConfig.getInstance().cutLossHours();
        if (maxHold > 0) {
            limits = limits.withCutLossDays(maxHold / 24.0); // Max Hold Time is also how long stock is held at cost
        }
        // Every Skyblock item he already carries is his: never flipped, so no sale ever takes his own units.
        if (client.player != null) {
            for (int i = 0; i < 36; i++) {
                ItemStack stack = client.player.getInventory().getItem(i);
                String id = com.killer560.hub.autoroutes.ItemIdentity.skyblockId(stack);
                if (id != null && !id.isBlank()) {
                    avoid.add(id);
                }
            }
        }
        BazaarApi.refreshAsync();
        productsAskedAtMs = System.currentTimeMillis();
        BazaarAdvisorConfig adv = BazaarAdvisorConfig.getInstance();
        String npcNote = adv.getMode() == BazaarAdvisorConfig.Mode.NPC ? String.format(Locale.US,
                " NPC sales today %,.0f of %,.0f (resets at 00:00 UTC, in %s).", BazaarFlipNpcLimit.soldToday(),
                BazaarFlipNpcLimit.DAILY_LIMIT, BazaarFlipNpcLimit.resetsIn()) : "";
        String capNote = !cfg.isAutopilotMaxOrdersOn() ? "no cap on new orders"
                : String.format(Locale.US, "at most %d new orders%s", cfg.getAutopilotMaxOrders(),
                cfg.isStopAtMaxOrders() ? "" : " a round");
        String minNote = cfg.getMinProfitPerCycle() > 0
                ? String.format(Locale.US, ", at least %,d profit a cycle", cfg.getMinProfitPerCycle()) : "";
        ModChat.send(CHAT, ModChat.text("Autopilot started - "), ModChat.value(adv.summary()),
                ModChat.dim(String.format(Locale.US, ". Reserve %,.0f, %s%s.%s", reserve, capNote, minNote, npcNote)));
        LOGGER.info("[BazaarFlip] Autopilot start: purse {}, reserve {}, cap {}, answers {}, {} carried item type(s) left alone",
                Math.round(purse), Math.round(reserve), cfg.getAutopilotMaxOrders(), adv.summary(), avoid.size());
        loadHeld(client);
        return null;
    }

    static void reset() {
        action = null;
        refresh = false;
        followUp = null;
        followUpRelists = -1;
        currentRelists = -1;
        expect = Expect.NONE;
        sale = null;
        endingWhy = null;
        holdings.clear();
        owed.clear();
        costBasis.clear();
        boughtIds.clear();
        avoid.clear();
        foreignKeys.clear();
        mine.clear();
        earlierMine.clear();
        pending.clear();
        orders = List.of();
        hisOffers.clear();
        hisClaims.clear();
        ordersReadAtMs = 0L;
        ordersEverRead = false;
        idleUntilMs = 0L;
        placed = 0;
        boughtCoins = 0;
        boughtUnits = 0;
        lastWaitWhy = "";
        chatWarning = null;
        cooldownAskedMs = 0L;
        cooldownSeenAtMs = 0L;
        cooldownUntilMs = 0L;
        lastPlacement = null;
        lastPlacementCounted = false;
        instantRefused = false;
        underHis = false;
        staleAskedAtMs = 0L;
        boughtLines.clear();
        estimatedBuy = null;
        estimatedCost.clear();
        unitCap.clear();
        resizes.clear();
        round = 1;
        slotsFullLine = null;
    }

    /**
     * A Bazaar line that reads like a refusal or a limit. Anchored on "[Bazaar] " at the very start, which no player's
     * chat can produce, and bounded; it goes by the warning's words, so a new success wording does not stop it.
     */
    static final Pattern BAZAAR_WARNING = Pattern.compile(
            "^\\[Bazaar\\] (?=.{0,200}$).{0,200}\\b(?i:cannot|can't|couldn't|could not|not enough|don't have|do not have|"
                    + "too many|limit|maximum|reached|error|failed|unable|invalid|not allowed)\\b.{0,200}$");
    /** Hypixel's command rate limit (unverified wording; harmless if it never matches). */
    static final Pattern COMMANDS_TOO_FAST = Pattern.compile("^You are sending commands too fast!.{0,60}$");
    /** Set from the chat thread, acted on by the next tick. */
    private static volatile String chatWarning;

    /**
     * Hypixel's order cooldown ("[Bazaar] Placing orders is on cooldown for up to 1 minute!"), anchored like
     * {@link #BAZAAR_WARNING} and bounded. It pauses the session instead of stopping it.
     */
    static final Pattern ORDER_COOLDOWN = Pattern.compile("^\\[Bazaar\\] Placing orders is on cooldown(?=.{0,80}$).{0,80}$");
    /** The cooldown's "up to N minute(s)" figure, bounded to three digits so the parse cannot overflow. */
    static final Pattern COOLDOWN_MINUTES = Pattern.compile("\\bup to (\\d{1,3}) minutes?\\b");
    /** Longest pause one cooldown line can ask for, whatever it says. */
    static final long MAX_COOLDOWN_MS = 5 * 60_000L;
    /** Pause when the line names no number. */
    static final long DEFAULT_COOLDOWN_MS = 60_000L;
    /** A buy order "placed" this close before a cooldown line was the attempt Hypixel refused. */
    private static final long COOLDOWN_REFUSAL_WINDOW_MS = STEP_TIMEOUT_MS;

    /** Set from the chat thread (how long, and when the line came), acted on by the next tick. */
    private static volatile long cooldownAskedMs;
    private static volatile long cooldownSeenAtMs;
    /** No new decision before this (wall clock), from the server's own cooldown line. 0: not paused. */
    private static long cooldownUntilMs;
    /** The last placement the session counted, so a cooldown that refused it can take it back. */
    private static Pending lastPlacement;
    private static boolean lastPlacementCounted;
    /** This pause's line answered an Insta trade itself: those wait for its end too. */
    private static boolean instantRefused;

    /** The pause one cooldown line asks for: its "up to N minute(s)", 1 to 5 minutes, 1 minute when it has no number. */
    static long cooldownMs(String line) {
        Matcher m = COOLDOWN_MINUTES.matcher(line);
        if (!m.find()) {
            return DEFAULT_COOLDOWN_MS;
        }
        try {
            long minutes = Long.parseLong(m.group(1));
            return Math.max(DEFAULT_COOLDOWN_MS, Math.min(MAX_COOLDOWN_MS, minutes * 60_000L));
        } catch (NumberFormatException e) {
            return DEFAULT_COOLDOWN_MS;
        }
    }

    /** An order just placed: waits in {@link #pending} to be adopted, counts toward the cap unless it is a relist. */
    private static void notePending(boolean buy, String name) {
        Pending p = new Pending(buy, name, System.currentTimeMillis(), Math.max(0, currentRelists));
        pending.add(p);
        if (currentRelists < 0) {
            placed++;
        }
        lastPlacement = p;
        lastPlacementCounted = currentRelists < 0;
    }

    /**
     * Hypixel's order-slot limit ("[Bazaar] You reached your maximum of 21 Bazaar orders!"), anchored at the start like
     * {@link #BAZAAR_WARNING}; the count is bounded to three digits.
     */
    static final Pattern MAX_ORDERS_LINE = Pattern.compile("^\\[Bazaar\\] You reached your maximum of (\\d{1,3}) Bazaar orders!$");
    /** Set from the chat thread when Stop At Max Orders is off, acted on by the next tick. */
    private static volatile String slotsFullLine;

    /** Color-stripped chat while the autopilot runs (BazaarFlipFeature forward it). Every pattern anchored. */
    static void onChatLine(String line) {
        if (ORDER_COOLDOWN.matcher(line).matches()) {
            cooldownSeenAtMs = System.currentTimeMillis();
            cooldownAskedMs = cooldownMs(line);
            return;
        }
        if (!BazaarFlipConfig.getInstance().isStopAtMaxOrders() && MAX_ORDERS_LINE.matcher(line).matches()) {
            // Stop At Max Orders off: every slot is taken - wait for one to free up instead of stopping.
            slotsFullLine = line;
            return;
        }
        if (BAZAAR_WARNING.matcher(line).matches() || COMMANDS_TOO_FAST.matcher(line).matches()) {
            chatWarning = line;
            return;
        }
        Matcher m = BazaarFlipFeature.BOUGHT_LINE.matcher(line);
        if (m.matches()) {
            try {
                long units = Long.parseLong(m.group(1).replace(",", ""));
                double coins = Double.parseDouble(m.group(3).replace(",", ""));
                if (units > 0 && coins > 0) {
                    boughtLines.add(new Bought(m.group(2), units, coins));
                }
            } catch (NumberFormatException ignored) {
                // a malformed number is no cost information
            }
            return;
        }
        m = BazaarFlipNpcLimit.SOLD_LINE.matcher(line);
        if (m.matches() && action instanceof FlipAction.SellToNpc s && m.group(1).equalsIgnoreCase(s.name())) {
            saleLineUnits += Integer.parseInt(m.group(2).replace(",", ""));
        }
    }

    /** Hypixel's "[Bazaar] Bought Nx NAME for C coins!": what an Insta Buy really cost. */
    private record Bought(String name, long units, double coins) {
    }

    /** Bought lines from the chat listener, taken in by the next tick ({@link #takeBoughtLines}). */
    private static final java.util.concurrent.ConcurrentLinkedQueue<Bought> boughtLines =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** The last Insta Buy whose units arrived before its Bought line: their cost is the page quote's estimate until the
     *  line comes and corrects it. */
    private record EstimatedBuy(String productId, String name, long units, double each) {
    }

    private static EstimatedBuy estimatedBuy;
    /** Products whose cost basis still holds an estimate from a page quote (no Bought line seen for it). */
    private static final Set<String> estimatedCost = new HashSet<>();

    /**
     * The Bought lines since the last tick. One for the Insta Buy under way is its true cost (used when the units
     * arrive); one for the Insta Buy whose units came first replaces that buy's quote estimate in the cost basis.
     */
    private static void takeBoughtLines() {
        for (Bought b; (b = boughtLines.poll()) != null; ) {
            purseMoved(-b.coins());
            if (action instanceof FlipAction.InstaBuy ib && b.name().equalsIgnoreCase(ib.name())) {
                boughtCoins += b.coins();
                boughtUnits += b.units();
                boughtAtMs = System.currentTimeMillis();
                continue;
            }
            EstimatedBuy e = estimatedBuy;
            if (e == null || !b.name().equalsIgnoreCase(e.name())) {
                String id = boughtIds.get(b.name().toLowerCase(Locale.ROOT));
                if (id != null) {
                    // A purchase after its step ended: still the session's stock, sold like the rest.
                    addHolding(id, b.units(), b.coins() / b.units());
                    LOGGER.info("[BazaarFlip] Autopilot: a later Bought line - {}x {} counted as held", b.units(), b.name());
                }
                continue;
            }
            estimatedBuy = null;
            long held = holdings.getOrDefault(e.productId(), 0L);
            long units = Math.min(held, Math.min(b.units(), e.units()));
            double trueEach = b.coins() / b.units();
            if (held > 0 && units > 0) {
                double avg = costBasis.getOrDefault(e.productId(), e.each());
                costBasis.put(e.productId(), avg + (trueEach - e.each()) * units / held);
                estimatedCost.remove(e.productId());
            }
            owe(e.productId(), b.units() - e.units(), trueEach); // bought, not yet arrived when the units were counted
            LOGGER.info("[BazaarFlip] Autopilot: Bought line for {} - {} each, not the quote's {} ({} still held)",
                    e.name(), trueEach, e.each(), held);
        }
    }

    static void tick(Minecraft client, BazaarFlipConfig cfg) {
        long now = System.currentTimeMillis();
        takeBoughtLines();
        if (now - productsAskedAtMs >= PRODUCTS_REFRESH_MS) {
            productsAskedAtMs = now;
            BazaarApi.refreshAsync();
        }
        Screen open = McCompat.screen(client);
        // Stops: a Bazaar warning, the purse under the reserve, a menu nobody asked for.
        String warning = chatWarning;
        if (warning != null) {
            chatWarning = null;
            fail("Hypixel said \"" + warning + "\"");
            return;
        }
        long asked = cooldownAskedMs;
        if (asked > 0) {
            cooldownAskedMs = 0L;
            onCooldown(client, asked, cooldownSeenAtMs, now);
            return;
        }
        String full = slotsFullLine;
        if (full != null) {
            slotsFullLine = null;
            onSlotsFull(client, full, now);
            return;
        }
        if (expect == Expect.NONE && endingWhy == null) {
            // Between steps only: mid-purchase Hypixel holds the quote and refunds the rest a moment later.
            Double purse = BazaarFlipFeature.readPurse();
            if (purse != null && purse < reserve) {
                fail(String.format(Locale.US, "your purse (%,.0f) dropped below the reserve (%,.0f)", purse, reserve));
                return;
            }
        }
        if (!midStep() || BazaarFlipFeature.waitingTurn()) {
            // The AH macros take their turn here, never in the middle of a step (one whose first command waits has not begun).
            if (BazaarFlipFeature.menusLent(now)) {
                lent = true;
                return;
            }
            if (lent) {
                lent = false;
                if (com.killer560.hub.ahflip.AhRelistMacro.auctionPage(open)) {
                    closeMenu(client); // what the AH macro left open
                    return;
                }
            }
        }
        boolean his = hisScreen(open);
        if (his != underHis) {
            underHis = his;
            LOGGER.info("[BazaarFlip] Autopilot {}", his ? "waits: " + open.getClass().getSimpleName() + " is open" : "goes on");
        }
        if (action == null && !refresh && expect == Expect.NONE && open != null && !his && unexpected(open)) {
            fail("an unexpected menu opened: " + (open instanceof AbstractContainerScreen<?> c
                    ? BazaarFlipMenus.describe(c) : open.getClass().getSimpleName()));
            return;
        }
        if (expect == Expect.SIGN) {
            tickSign(open, cfg, now);
            return;
        }
        if (expect != Expect.NONE && !checkExpect(client, open, now)) {
            return;
        }
        if (his) {
            // Nothing starts under it. A step under way waits for the server's next page, which replaces it.
            if (lastStepAtMs == 0 || !midStep()) {
                actionSinceMs = now; // nothing clicked yet: it has all its time left once he closes it
            }
            if (now - actionSinceMs <= ACTION_TIMEOUT_MS) {
                return;
            }
        }
        if (action == null && !refresh) {
            decideNext(client, now);
            return;
        }
        if (now - actionSinceMs > ACTION_TIMEOUT_MS) {
            fail("the " + jobName() + " never finished" + (open instanceof AbstractContainerScreen<?> c
                    ? " - stuck on " + BazaarFlipMenus.describe(c) : ""));
            return;
        }
        if (action instanceof FlipAction.SellToNpc s && sale != null) {
            tickNpcSell(client, open, s, cfg, now); // every tick: Auto Sell's pace, not the menu speed
            return;
        }
        if (!BazaarFlipFeature.paced()) {
            return;
        }
        if (action instanceof FlipAction.SellToNpc s) {
            tickNpcSell(client, open, s, cfg, now);
            return;
        }
        boolean orderJob = refresh || action instanceof FlipAction.Collect || cancelling(action);
        if (!(open instanceof AbstractContainerScreen<?> screen)) {
            if (open != null) {
                fail("an unexpected screen opened: " + open.getClass().getSimpleName());
                return;
            }
            if (lastStepAtMs > 0) {
                // Between two pages of this job (Hypixel closes the menu before the next one): wait for it.
                if (now - lastStepAtMs > STEP_TIMEOUT_MS) {
                    fail("the next Bazaar page never opened after the " + jobName() + "'s last step");
                }
                return;
            }
            // No menu: open the Bazaar - the product's own search for a trade, the Bazaar's front for Manage Orders.
            if (commandGaveUp(now)) {
                fail("the Bazaar menu never opened");
                return;
            }
            if (commandSentAtMs == 0 && BazaarFlipFeature.sendCommand(orderJob ? "bz" : "bz " + action.name())) {
                commandSentAtMs = now;
            }
            return;
        }
        if (!BazaarFlipFeature.settled(screen) || BazaarFlipFeature.stillOnClickedPage(screen)) {
            return;
        }
        commandSentAtMs = 0L;
        if (BazaarFlipFeature.CONFIRM_INSTANT_BUY.equals(BazaarFlipMenus.titleOf(screen))
                && action instanceof FlipAction.InstaBuy b) {
            if (!bought()) {
                confirmInstantBuy(client, screen, b, cfg);
            }
            return;
        }
        BazaarPages.Page page = BazaarFlipMenus.page(screen);
        if (orderJob) {
            tickOrderPages(client, screen, page, cfg, now);
        } else {
            tickProductPages(client, screen, page, cfg, now);
        }
    }

    /** A screen he opened himself (chat, his inventory, a menu of the mod), not a menu or sign of the server. */
    static boolean hisScreen(Screen open) {
        return open != null && !(open instanceof AbstractSignEditScreen)
                && !(open instanceof AbstractContainerScreen<?> c && c.getMenu().containerId != 0);
    }

    /** Whether the last tick found {@link #hisScreen}. */
    private static boolean underHis;

    /** Between steps, any screen but a settled Bazaar page or the Trades menu the last step left open. A page still
     *  loading is not judged yet. */
    private static boolean unexpected(Screen open) {
        if (!(open instanceof AbstractContainerScreen<?> c)) {
            return true;
        }
        if (!BazaarFlipFeature.settled(c)) {
            return false;
        }
        String title = BazaarFlipMenus.titleOf(c);
        return BazaarFlipMenus.page(c).kind() == BazaarPages.Kind.UNKNOWN && !BazaarFlipFeature.TRADES_TITLE.matcher(title).matches()
                && !BazaarFlipFeature.CONFIRM_INSTANT_BUY.equals(title);
    }

    /**
     * Hypixel put order placing on cooldown: the attempt it refused is dropped without counting (a relist's second half is
     * kept for after the pause), and no order is placed until the line's own "up to N minutes" has passed since it
     * arrived; an Insta trade under way goes on. Said once per pause; a second line during the pause only moves the end
     * later if it asks for later.
     */
    private static void onCooldown(Minecraft client, long askedMs, long seenAtMs, long now) {
        onCooldown(client, askedMs, seenAtMs, now, true);
    }

    private static void onCooldown(Minecraft client, long askedMs, long seenAtMs, long now, boolean sayIt) {
        long seen = seenAtMs > 0 ? seenAtMs : now;
        long until = seen + askedMs;
        boolean already = cooldownUntilMs > now;
        cooldownUntilMs = Math.max(cooldownUntilMs, until);
        String refused = null;
        boolean justPlaced = lastPlacement != null && seen - lastPlacement.atMs() <= COOLDOWN_REFUSAL_WINDOW_MS;
        boolean order = action instanceof FlipAction.PlaceBuyOrder || action instanceof FlipAction.PlaceSellOffer;
        if (order || FlipAutopilot.instant(action) && !justPlaced) {
            refused = describe(action);
            instantRefused |= !order;
            if (currentRelists >= 0 && order) {
                followUp = action; // the cancel half already went through: place it again after the pause
                followUpRelists = currentRelists;
            }
            closeMenu(client);
            done("refused by Hypixel's order cooldown: " + refused);
        } else if (justPlaced && lastPlacement.buy() && pending.remove(lastPlacement)) {
            // The buy order "went through" (its page closed) but Hypixel refused it: it never reaches Manage Orders.
            refused = "buy order for " + lastPlacement.name();
            if (lastPlacementCounted && placed > 0) {
                placed--;
            }
        }
        lastPlacement = null;
        idleUntilMs = 0L;
        LOGGER.info("[BazaarFlip] Autopilot paused by Hypixel's order cooldown for {} s{}", askedMs / 1000,
                refused == null ? "" : " (refused, not counted: " + refused + ")");
        if (!already && sayIt) {
            ModChat.log(CHAT, ModChat.text("Hypixel put order placing on cooldown - "),
                    ModChat.dim(String.format(Locale.US, "no new orders for %d s.", askedMs / 1000)));
        }
    }

    /**
     * Hypixel refused an order because every slot is taken, and Stop At Max Orders is off: the slot count it named becomes
     * the session's, the refused attempt is dropped uncounted, and nothing new is placed until an order is done - the
     * pause Hypixel's order cooldown gets, one minute.
     */
    private static void onSlotsFull(Minecraft client, String line, long now) {
        Matcher m = MAX_ORDERS_LINE.matcher(line);
        int slots = m.matches() ? Integer.parseInt(m.group(1)) : limits.maxOpenOrders();
        limits = limits.withMaxOpenOrders(slots);
        onCooldown(client, DEFAULT_COOLDOWN_MS, now, now, false);
        LOGGER.info("[BazaarFlip] Autopilot: every Bazaar order slot ({}) is taken - waiting for one to free up", slots);
        ModChat.log(CHAT, ModChat.text("All " + slots + " Bazaar order slots are taken - "),
                ModChat.dim("waiting for an order to finish, then carrying on."));
    }

    private static void decideNext(Minecraft client, long now) {
        boolean cooling = now < cooldownUntilMs; // Hypixel's order cooldown: nothing that places an order meanwhile
        if (cooldownUntilMs > 0 && !cooling) {
            cooldownUntilMs = 0L;
            instantRefused = false;
            LOGGER.info("[BazaarFlip] Autopilot order cooldown over - carrying on");
            ModChat.log(CHAT, ModChat.dim("Order cooldown over - carrying on."));
        }
        if (!snapshotFresh(now)) {
            return;
        }
        if (followUp != null && !cooling) {
            currentRelists = followUpRelists;
            FlipAction next = followUp;
            followUp = null;
            followUpRelists = -1;
            // Decide afresh instead: an ending session buys nothing, and a relisted sell offer whose items went to the stash
            // has nothing to list.
            if (isSale(next) ? holdings.getOrDefault(next.productId(), 0L) < 1 : endingWhy != null) {
                LOGGER.info("[BazaarFlip] Autopilot: dropped {} - {}", next, isSale(next) ? "nothing held to list" : "ending");
            } else if (!saleBlocked(client, next)) {
                begin(next, now);
                return;
            } else {
                return;
            }
        }
        currentRelists = -1;
        BazaarFlipConfig cfg = BazaarFlipConfig.getInstance();
        boolean claimsHis = cfg.isClaimMyOffers() && endingWhy == null; // an ending session only sells its stock
        boolean watching = orders.stream().anyMatch(FlipOrder::ours) || !pending.isEmpty()
                || claimsHis && !hisOffers.isEmpty();
        if (!ordersEverRead || (watching && now - ordersReadAtMs > ORDERS_REFRESH_MS)) {
            beginRefresh(ordersEverRead ? "checking the open orders" : "reading your orders before anything else", now);
            return;
        }
        if (now < idleUntilMs) {
            return;
        }
        List<BazaarProduct> products = BazaarApi.peekProducts();
        if (products == null || products.isEmpty()) {
            idleUntilMs = now + IDLE_WAIT_MS;
            return;
        }
        Double purse = BazaarFlipFeature.readPurse();
        if (purse == null) {
            fail("lost the Purse line off the scoreboard");
            return;
        }
        if (now >= purseSettleUntilMs) {
            pursePlan = purse;
        }
        if (endingWhy == null && cfg.getTargetPurse() > 0 && purse >= cfg.getTargetPurse()) {
            end(String.format(Locale.US, "target purse reached (%,.0f of %,d)", purse, cfg.getTargetPurse()), false);
            return;
        }
        if (endingWhy != null && !holdsStock()) {
            end(endingWhy, endingIsStop);
            return;
        }
        HisOffer his = claimsHis ? hisToClaim(null) : null;
        if (his != null) {
            begin(new FlipAction.Collect(his.offer(), String.format(Locale.US, "%,.0f coins wait on your own sell offer",
                    his.offer().claimableCoins())), now);
            return;
        }
        FlipPricing.Answers answers = BazaarAdvisorFeature.answers(BazaarAdvisorConfig.getInstance());
        FlipPricing.Lookups look = capped(BazaarAdvisorFeature.lookups(client.player == null ? null : client.player.inventoryMenu));
        if (!cfg.isStopAtMaxOrders() && placed >= limits.maxOrdersPerSession() && pending.isEmpty()
                && orders.stream().noneMatch(FlipOrder::ours)
                && holdings.values().stream().noneMatch(v -> v != null && v > 0)) {
            // Stop At Max Orders off: the round's orders are all done - start the next round.
            round++;
            placed = 0;
            LOGGER.info("[BazaarFlip] Autopilot: round {} - the last round's {} new orders are done", round,
                    limits.maxOrdersPerSession());
            ModChat.log(CHAT, ModChat.text("Round " + round + ": "),
                    ModChat.dim("the last round's orders are done - placing new ones."));
        }
        if (!answers.instaBuy() && products != volumeLoggedFor) {
            logUnknownVolume(products);
        }
        double open = 0;
        for (FlipOrder o : orders) {
            open += o.buy() && o.ours() ? o.unfilled() * o.price() : 0;
        }
        com.killer560.hub.fliphub.FlipHub.bazaarOpen(open);
        double plan = com.killer560.hub.fliphub.FlipHub.bazaarPurse(purse, limits.reserve());
        if (followUp instanceof FlipAction.PlaceBuyOrder b) {
            plan -= b.price() * b.amount(); // a relist waiting out the pause: an Insta Buy leaves it its coins
        }
        FlipAutopilot.Situation situation = new FlipAutopilot.Situation(products, plan, holdings, costBasis, orders,
                answers, look, limits, placed, avoid);
        FlipAction next = FlipAutopilot.decide(situation, cooling);
        // Ending with stock only a sell offer can take: it is listed once the pause is over.
        boolean listsLater = endingWhy != null && cooling && !isSale(next) && isSale(FlipAutopilot.decide(situation));
        if (endingWhy != null && !isSale(next) && !listsLater) {
            end(endingWhy, endingIsStop); // nothing more it can sell: what is left is named
            return;
        }
        if (listsLater || cooling && (!FlipAutopilot.runsOnCooldown(next) || instantRefused && FlipAutopilot.instant(next))) {
            idleUntilMs = Math.min(now + IDLE_WAIT_MS, cooldownUntilMs);
            return;
        }
        if ((next instanceof FlipAction.InstaBuy || next instanceof FlipAction.PlaceBuyOrder) && purseSettling(purse, now)) {
            idleUntilMs = now + 100L; // sized again once the sidebar shows the last trade's coins
            return;
        }
        if (next instanceof FlipAction.Wait w) {
            if (!w.why().equals(lastWaitWhy)) {
                lastWaitWhy = w.why();
                ModChat.log(CHAT, ModChat.dim("Waiting: " + w.why()));
            }
            idleUntilMs = now + IDLE_WAIT_MS;
            return;
        }
        if (next instanceof FlipAction.Stop s) {
            if (!pending.isEmpty()) {
                // An order it just placed is not in Manage Orders yet: wait as for any open order (the regular
                // Manage Orders read adopts it, or forgets it after three reads), then decide again.
                idleUntilMs = now + IDLE_WAIT_MS;
                return;
            }
            String why = s.why();
            if (why.startsWith(FlipAutopilot.STOP_NOTHING_PROFITABLE) && cfg.getMinProfitPerCycle() > 0) {
                FlipAction any = FlipAutopilot.decide(new FlipAutopilot.Situation(products, plan, holdings, costBasis,
                        orders, answers, look, limits.withMinCycleProfit(0), placed, avoid));
                why = any instanceof FlipAction.InstaBuy || any instanceof FlipAction.PlaceBuyOrder
                        ? String.format(Locale.US, "no flip makes the minimum profit per cycle (%,d) with the %,.0f coins"
                        + " above the reserve (the best: %s)", cfg.getMinProfitPerCycle(), purse - reserve, describe(any))
                        : why + String.format(Locale.US, " (at least %,d profit a cycle)", cfg.getMinProfitPerCycle());
            }
            if (why.startsWith(FlipAutopilot.STOP_NPC_LIMIT)) {
                why += String.format(Locale.US, " (it resets at 00:00 UTC, in %s)", BazaarFlipNpcLimit.resetsIn());
            }
            end(why, false);
            return;
        }
        lastWaitWhy = "";
        if (!saleBlocked(client, next)) {
            begin(next, now);
        }
    }

    /** Units a claim or an Insta Buy counted that had not reached the inventory, by product: adopted if they arrive. */
    private static final Map<String, Owed> owed = new HashMap<>();

    private record Owed(long units, double each) {
    }

    private static void owe(String id, long units, double each) {
        if (id != null && units > 0) {
            owed.merge(id, new Owed(units, each), (a, b) -> new Owed(a.units() + b.units(),
                    (a.units() * a.each() + b.units() * b.each()) / (a.units() + b.units())));
        }
    }

    /**
     * True when the sale {@code next} must not start now: the books are put right with what is carried first (late
     * units of a claim adopted, units that never arrived set aside), or the carried units are not all the session's.
     */
    private static boolean saleBlocked(Minecraft client, FlipAction next) {
        if (!isSale(next) || client.player == null) {
            return false;
        }
        String id = next.productId();
        long have = carried(client, id);
        long held = holdings.getOrDefault(id, 0L);
        if (carriesProtected(client, id)) {
            avoid.add(id);
            forget(id);
            ModChat.send(CHAT, ModChat.bad("Not selling " + next.name() + ": "),
                    ModChat.text("Item Protect protects one you carry."));
            return true;
        }
        Owed late = owed.get(id);
        if (have > held && late != null) {
            long take = Math.min(have - held, late.units());
            addHolding(id, take, late.each());
            held += take;
            if (late.units() > take) {
                owed.put(id, new Owed(late.units() - take, late.each()));
            } else {
                owed.remove(id);
            }
        }
        if (have > held) {
            // Sell Instantly, a Sell Offer and the NPC take every unit: never his own. Leave the stock with him.
            avoid.add(id);
            forget(id);
            ModChat.send(CHAT, ModChat.bad("Not selling " + next.name() + ": "), ModChat.text("you carry " + have
                    + ", more than the " + held + " the autopilot bought. It is yours to sell now."));
            return true;
        }
        if (have < held) {
            // Counted but not carried (sacks, stash): only carried units can be sold; the rest are adopted if they arrive.
            owe(id, held - have, costBasis.getOrDefault(id, 0.0));
            takeHolding(id, held - have);
            ModChat.send(CHAT, ModChat.bad(String.format(Locale.US, "%,d %s not in your inventory", held - have,
                    next.name())), ModChat.text(have > 0 ? String.format(Locale.US, " - selling the %,d carried.", have)
                    : " (your sacks may have taken them) - sold if they come back."));
            return true; // decided again on the carried count
        }
        return false;
    }

    /** {@code base} with every product's inventory room capped by what a live page proved too many ({@link #unitCap}). */
    private static FlipPricing.Lookups capped(FlipPricing.Lookups base) {
        if (unitCap.isEmpty()) {
            return base;
        }
        return new FlipPricing.Lookups() {
            @Override
            public Double npcPrice(String productId) {
                return base.npcPrice(productId);
            }

            @Override
            public int stackSize(String productId) {
                return base.stackSize(productId);
            }

            @Override
            public long room(String productId, String displayName, int stackSize) {
                long room = base.room(productId, displayName, stackSize);
                Long cap = unitCap.get(productId);
                return cap == null ? room : room < 0 ? cap : Math.min(room, cap);
            }

            @Override
            public double npcRemaining() {
                return base.npcRemaining();
            }

            @Override
            public long orderLimit(String productId) {
                return base.orderLimit(productId);
            }
        };
    }

    /**
     * A live page proved {@code tried} units of the current Insta Buy too many: the next decision sizes this product under
     * {@code fits}, the action is dropped without skipping the product, and after {@link #MAX_RESIZES} it is skipped.
     */
    private static void resize(Minecraft client, long tried, long fits, String why) {
        String id = action == null ? null : action.productId();
        if (id == null) {
            abandon(client, why);
            return;
        }
        int n = resizes.merge(id, 1, Integer::sum);
        long next = Math.min(fits, tried - 1);
        if (next < 1 || n > MAX_RESIZES) {
            abandon(client, why);
            return;
        }
        unitCap.merge(id, next, Math::min);
        ModChat.log(CHAT, ModChat.text("Buying fewer " + action.name() + ": " + why),
                ModChat.dim(String.format(Locale.US, " - trying %,d instead of %,d.", next, tried)));
        LOGGER.info("[BazaarFlip] Autopilot resized {}: {} -> {} ({})", action, tried, next, why);
        closeMenu(client);
        done("resized");
    }

    /** When a refresh was asked for because the snapshot was too old (0: it is fresh). */
    private static long staleAskedAtMs;

    /**
     * Whether the Bazaar snapshot is young enough to trade on ({@link #MAX_SNAPSHOT_AGE_MS}, by the snapshot's own
     * timestamp). When it is not, a refresh is asked for at once and nothing is decided until it has answered; if the
     * snapshot is still too old (the refresh failed, or brought an old copy back), the session stops and says so.
     */
    private static boolean snapshotFresh(long now) {
        List<BazaarProduct> products = BazaarApi.peekProducts();
        long updated = BazaarApi.getProductsUpdatedMs();
        long age = updated > 0 ? Math.max(0, now - updated) : -1;
        if (products != null && !products.isEmpty() && age >= 0 && age <= MAX_SNAPSHOT_AGE_MS) {
            if (staleAskedAtMs > 0) {
                staleAskedAtMs = 0L;
                LOGGER.info("[BazaarFlip] Autopilot: Bazaar prices refreshed ({} s old) - carrying on", age / 1000);
            }
            return true;
        }
        String old = age < 0 ? "there are no Bazaar prices yet" : "the Bazaar prices are " + ageText(age) + " old";
        if (staleAskedAtMs == 0L) {
            staleAskedAtMs = now;
            productsAskedAtMs = now;
            BazaarApi.refreshAsync();
            LOGGER.info("[BazaarFlip] Autopilot: {} - refreshing before the next trade", old);
            ModChat.log(CHAT, ModChat.dim(Character.toUpperCase(old.charAt(0)) + old.substring(1)
                    + " - refreshing them before the next trade."));
            return false;
        }
        if (BazaarApi.isRefreshing() || BazaarApi.getLastFetchedMs() < staleAskedAtMs) {
            return false; // the refresh asked for has not answered yet
        }
        String error = BazaarApi.getLastError();
        fail(old + " and refreshing them failed" + (error == null || error.isBlank() ? "" : " (" + error + ")")
                + " - not trading on them");
        return false;
    }

    private static String ageText(long ms) {
        long s = ms / 1000;
        return s < 120 ? s + " s" : s < 7200 ? (s / 60) + " min" : (s / 3600) + " h";
    }

    /** The snapshot whose unknown volumes were last logged (once per snapshot, not per decision). */
    private static List<BazaarProduct> volumeLoggedFor;

    /** Logs the products a buy order cannot be ranked for: no instant-sell volume in the API, so they count as filling
     *  nothing and never win on margin (FlipPricing.expectedBuyOrderFillsPerDay). */
    private static void logUnknownVolume(List<BazaarProduct> products) {
        volumeLoggedFor = products;
        List<String> unknown = products.stream().filter(p -> !FlipPricing.instaSellVolumeKnown(p)).map(BazaarProduct::productId).toList();
        if (!unknown.isEmpty()) {
            LOGGER.info("[BazaarFlip] Autopilot: {} of {} products have no instant-sell volume (sellMovingWeek) - counted as "
                            + "filling nothing for buy orders: {}{}", unknown.size(), products.size(),
                    String.join(", ", unknown.subList(0, Math.min(20, unknown.size()))), unknown.size() > 20 ? ", ..." : "");
        }
    }

    private static boolean cancelling(FlipAction a) {
        return a instanceof FlipAction.Cancel || a instanceof FlipAction.Relist;
    }

    private static boolean isSale(FlipAction a) {
        return a instanceof FlipAction.InstaSell || a instanceof FlipAction.PlaceSellOffer || a instanceof FlipAction.SellToNpc;
    }

    private static void begin(FlipAction next, long now) {
        if (next instanceof FlipAction.InstaBuy) {
            boughtIds.put(next.name().toLowerCase(Locale.ROOT), next.productId());
        }
        action = next;
        refresh = false;
        startJob(now);
        LOGGER.info("[BazaarFlip] Autopilot: {} ({})", next, next.why());
        if (next.why().startsWith(FlipAutopilot.BELOW_COST)) {
            ModChat.send(CHAT, ModChat.bad(describe(next)), ModChat.text(" - " + next.why()));
        } else {
            ModChat.log(CHAT, ModChat.text(describe(next)), ModChat.dim(" - " + next.why()));
        }
    }

    private static void beginRefresh(String why, long now) {
        action = null;
        refresh = true;
        refreshWhy = why;
        startJob(now);
        LOGGER.info("[BazaarFlip] Autopilot: Manage Orders ({})", why);
    }

    private static void startJob(long now) {
        actionSinceMs = now;
        commandSentAtMs = 0L;
        commandRetried = false;
        lastStepAtMs = 0L;
        reopens = 0;
        expect = Expect.NONE;
        orderClicks = 0;
        cancelClicked = false;
        boughtCoins = 0;
        boughtUnits = 0;
        boughtAtMs = 0L;
        confirmClicked = false;
        priceTyped = false;
        sale = null;
        saleLineUnits = 0;
    }

    /** Units a Bought line reported for the Insta Buy under way that are not counted yet: held now, whatever ends it. */
    private static void settleBought() {
        if (action instanceof FlipAction.InstaBuy b && boughtUnits > 0) {
            LOGGER.info("[BazaarFlip] Autopilot: {} {} bought - held", boughtUnits, b.name());
            addHolding(b.productId(), boughtUnits, boughtCoins / boughtUnits);
            boughtUnits = 0;
            placed++;
        }
    }

    /**
     * A command whose menu has not opened. Hypixel drops one now and then, so after {@link #COMMAND_RETRY_MS} it is
     * cleared to be sent once more; true once the second has gone unanswered too.
     */
    private static boolean commandGaveUp(long now) {
        if (commandSentAtMs == 0 || now - commandSentAtMs <= (commandRetried ? STEP_TIMEOUT_MS : COMMAND_RETRY_MS)) {
            return false;
        }
        if (commandRetried) {
            return true;
        }
        commandRetried = true;
        commandSentAtMs = 0L;
        LOGGER.info("[BazaarFlip] Autopilot: no menu {} ms after the command - sending it once more", COMMAND_RETRY_MS);
        return false;
    }

    private static final long COMMAND_RETRY_MS = 3_000L;
    private static boolean commandRetried;

    /** Between two steps: an AH macro has asked for the menus, or the menu it left open is still up. */
    private static boolean lent;

    static boolean midStep() {
        return action != null || refresh || expect != Expect.NONE;
    }

    private static void done(String what) {
        settleBought();
        LOGGER.info("[BazaarFlip] Autopilot done: {}", what);
        action = null;
        refresh = false;
        expect = Expect.NONE;
        commandSentAtMs = 0L;
    }

    /** The live page refused what the snapshot promised: leave the product alone this session, carry on. */
    private static void abandon(Minecraft client, String why) {
        String id = action == null ? null : action.productId();
        if (id != null) {
            avoid.add(id);
        }
        ModChat.log(CHAT, ModChat.text("Skipping " + (action == null ? "it" : action.name()) + ": " + why));
        LOGGER.info("[BazaarFlip] Autopilot skipped {}: {}", action, why);
        closeMenu(client);
        done("skipped");
    }

    /** Abandons the job, and says so, when the live price on {@code it} no longer sells at a profit. */
    private static boolean abandonedUnprofitable(Minecraft client, String productId, BazaarPages.Item it, String what) {
        double live = lorePerUnit(it.lore());
        double sale = saleEach(client, productId);
        if (live > 0 && sale > 0 && live >= sale) {
            abandon(client, String.format(Locale.US, what + " (%,.1f) no longer sells at a profit (%,.1f)", live, sale));
            return true;
        }
        return false;
    }

    /** The job as {@code type}, or null after failing with "unknown menu" when it is another kind of job. */
    private static <T extends FlipAction> T actionAs(Class<T> type, AbstractContainerScreen<?> screen) {
        if (type.isInstance(action)) {
            return type.cast(action);
        }
        failUnknown(screen);
        return null;
    }

    /** The named item of {@code page}, or null after failing with "unknown menu: no NAME". */
    private static BazaarPages.Item menuItem(BazaarPages.Page page, String name, AbstractContainerScreen<?> screen) {
        BazaarPages.Item it = BazaarFlipMenus.item(page, name);
        if (it == null) {
            fail("unknown menu: no " + name + " on " + BazaarFlipMenus.describe(screen));
        }
        return it;
    }

    private static void failUnknown(AbstractContainerScreen<?> screen) {
        fail("unknown menu for the " + jobName() + ": " + BazaarFlipMenus.describe(screen));
    }

    private static void fail(String why) {
        LOGGER.info("[BazaarFlip] Autopilot stopping: {} (job {})", why, jobName());
        settleBought();
        if (action instanceof FlipAction.SellToNpc s && sale != null && sale.sold() > 0) {
            logSale(s.productId(), s.name(), sale.sold(), s.npcEach());
            takeHolding(s.productId(), sale.sold());
            sale = null;
        }
        if (endingWhy == null && holdsStock()) {
            // Stock bought this session is sold before it stops (a sale cut short starts again); a second failure stops.
            endingWhy = why;
            endingIsStop = true;
            ModChat.log(CHAT, ModChat.text("Stopping (" + why + ") - "), ModChat.dim("selling the stock it holds first."));
            closeMenu(Minecraft.getInstance());
            done("stopping after the sale");
            return;
        }
        BazaarFlipFeature.stopFromAutopilot(why);
    }

    /** Asked to stop ({@code why}): true while it still sells the stock it holds first, false when it may stop now. */
    static boolean endSoon(String why) {
        if (endingWhy != null) {
            return true;
        }
        if (!holdsStock()) {
            return false;
        }
        endingWhy = why;
        endingIsStop = true;
        ModChat.log(CHAT, ModChat.text("Stopping (" + why + ") - "), ModChat.dim("selling the stock it holds first."));
        return true;
    }

    static double reserve() {
        return reserve;
    }

    /** Ends the session ({@code stop}: as a stop, else as a finish), once the stock it holds is sold. */
    private static void end(String why, boolean stop) {
        if (!stop && endingWhy == null && holdsStock()) {
            endingWhy = why;
            endingIsStop = false;
            return; // the next decisions sell it, then end here again
        }
        endingWhy = null;
        if (stop) {
            BazaarFlipFeature.stopFromAutopilot(why);
        } else {
            BazaarFlipFeature.finishFromAutopilot(why);
        }
    }

    private static boolean holdsStock() {
        return holdings.values().stream().anyMatch(v -> v != null && v > 0);
    }

    /** Called as a session ends: every unit it bought and did not sell, named once (kept for the next start to sell). */
    static void reportUnsold() {
        settleBought();
        if (!holdsStock()) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        holdings.forEach((id, n) -> {
            if (n != null && n > 0) {
                sb.append(sb.isEmpty() ? "" : ", ").append(String.format(Locale.US, "%,d %s", n, nameOrId(id)));
            }
        });
        LOGGER.info("[BazaarFlip] Autopilot ended holding {}", sb);
        ModChat.send(CHAT, ModChat.bad("Not sold: "), ModChat.text(sb.toString()),
                ModChat.dim(" - the next start sells them first, or sell them yourself."));
    }

    private static void closeMenu(Minecraft client) {
        Screen open = McCompat.screen(client);
        if (client.player != null && open != null && !hisScreen(open)) {
            client.player.closeContainer();
        }
        BazaarFlipFeature.forgetPage();
    }

    /** A wrong page for this step: close it and take the way back, a bounded number of times. */
    private static void reopen(Minecraft client, String why) {
        if (++reopens > MAX_REOPENS) {
            fail(why);
            return;
        }
        LOGGER.info("[BazaarFlip] Autopilot reopening: {}", why);
        closeMenu(client);
        commandSentAtMs = 0L;
        lastStepAtMs = 0L;
    }

    private static void expect(Expect e, int baseline, AbstractContainerScreen<?> screen) {
        expect = e;
        expectSinceMs = System.currentTimeMillis();
        expectBaseline = baseline;
        expectContainerId = screen == null ? Integer.MIN_VALUE : screen.getMenu().containerId;
        expectSignature = screen == null ? "" : BazaarFlipMenus.signature(screen.getMenu());
        carriedLast = baseline;
        carriedChangedAtMs = expectSinceMs;
    }

    /** True once what the last click should cause has happened (the step goes on), false while still waiting. */
    private static boolean checkExpect(Minecraft client, Screen open, long now) {
        String id = action == null ? null : action.productId();
        boolean timedOut = now - expectSinceMs > STEP_TIMEOUT_MS;
        switch (expect) {
            case CARRIED_UP -> {
                int have = carried(client, id);
                if (have != carriedLast) {
                    carriedLast = have;
                    carriedChangedAtMs = now;
                }
                if (action instanceof FlipAction.InstaBuy && boughtUnits > 0) {
                    // The Bought line is the purchase: wait for its units (or for the count to stand still, the rest
                    // went to sacks), whatever page is still up, then count what the line said.
                    boolean whole = have - expectBaseline >= boughtUnits;
                    boolean still = now - Math.max(carriedChangedAtMs, boughtAtMs)
                            >= (have > expectBaseline ? CARRIED_SETTLE_MS : NONE_ARRIVED_MS);
                    if (whole || still) {
                        expect = Expect.NONE;
                        onCarriedUp(client, Math.max(0, have - expectBaseline));
                    }
                    return false;
                }
                if (have > expectBaseline) {
                    // Units with no Bought line yet: wait for the count to stand still, so a partial delivery is not
                    // taken as the buy.
                    boolean still = !(action instanceof FlipAction.InstaBuy) || now - carriedChangedAtMs >= CARRIED_SETTLE_MS;
                    if (!still) {
                        return false;
                    }
                    expect = Expect.NONE;
                    onCarriedUp(client, have - expectBaseline);
                    return false;
                }
                // Hypixel asked to confirm: the dispatch handles that page once. After a confirm click, the page shown
                // again is never a new question (a second click buys again).
                if (action instanceof FlipAction.InstaBuy && !confirmClicked && open instanceof AbstractContainerScreen<?> c
                        && c.getMenu().containerId != expectContainerId
                        && BazaarFlipFeature.CONFIRM_INSTANT_BUY.equals(BazaarFlipMenus.titleOf(c))) {
                    expect = Expect.NONE;
                    return true;
                }
                if (timedOut) {
                    if (cancelling(action)) {
                        // A canceled sell offer's items can go to the stash when the inventory is full.
                        expect = Expect.NONE;
                        onCancelled(client, 0);
                        return false;
                    }
                    fail("nothing arrived in your inventory after the " + jobName());
                }
                return false;
            }
            case CARRIED_DOWN -> {
                int have = carried(client, id);
                if (have < expectBaseline) {
                    expect = Expect.NONE;
                    onCarriedDown(client, expectBaseline - have);
                    return false;
                }
                if (open instanceof AbstractContainerScreen<?> c && c.getMenu().containerId != expectContainerId
                        && BazaarFlipFeature.settled(c)) {
                    BazaarPages.Page page = BazaarFlipMenus.page(c);
                    if (page.kind() != BazaarPages.Kind.PRODUCT && page.kind() != BazaarPages.Kind.SEARCH) {
                        fail("unknown menu after the " + jobName() + ": " + BazaarFlipMenus.describe(c));
                        return false;
                    }
                }
                if (timedOut) {
                    fail("the " + jobName() + " did not take the items out of your inventory");
                }
                return false;
            }
            case PAGE_CHANGE, CLAIM -> {
                boolean changed = !(open instanceof AbstractContainerScreen<?> c)
                        || c.getMenu().containerId != expectContainerId
                        || !BazaarFlipMenus.signature(c.getMenu()).equals(expectSignature);
                int have = id == null ? 0 : carried(client, id);
                boolean arrived = expect == Expect.CLAIM && id != null && have > expectBaseline;
                boolean soft = expect == Expect.CLAIM && now - expectSinceMs > CLAIM_SOFT_MS;
                if (changed || arrived || soft) {
                    Expect was = expect;
                    expect = Expect.NONE;
                    onPageChanged(client, was, id == null ? 0 : Math.max(0, have - expectBaseline));
                    return false;
                }
                if (timedOut) {
                    fail("the page never changed after the " + jobName());
                }
                return false;
            }
            default -> {
                return true;
            }
        }
    }

    private static void onCarriedUp(Minecraft client, int delta) {
        if (action instanceof FlipAction.InstaBuy b) {
            // The true cost is Hypixel's Bought line. When the units come first, the Instant Buy page's quote (rounded to
            // whole coins, and the book plus Hypixel's margin) stands in until the line arrives (takeBoughtLines).
            boolean known = boughtCoins > 0;
            // The Bought line's count is what was bought; the inventory only says how many arrived.
            long units = known ? boughtUnits : delta;
            double each = known ? boughtCoins / units : quoteEach / (1 + FlipAutopilot.INSTANT_BUY_QUOTE_MARGIN);
            if (units > delta) {
                // Only carried units can be sold; the rest (sacks) are adopted if they come to the inventory later.
                LOGGER.info("[BazaarFlip] Autopilot: {} of the {} {} bought reached the inventory (the rest went to sacks)",
                        delta, units, b.name());
                ModChat.send(CHAT, ModChat.bad(String.format(Locale.US, "%,d of the %,d %s bought went to your sacks",
                        units - delta, units, b.name())), ModChat.text(" - sold only if they come back to your inventory."));
                owe(b.productId(), units - delta, each);
            }
            addHolding(b.productId(), Math.min(units, delta), each);
            boughtUnits = 0;
            if (known) {
                estimatedBuy = null;
            } else {
                estimatedBuy = new EstimatedBuy(b.productId(), b.name(), delta, each);
                estimatedCost.add(b.productId());
            }
            placed++;
            closeMenu(client);
            done("bought " + units + " " + b.name());
        } else if (cancelling(action)) {
            onCancelled(client, delta);
        }
    }

    private static void onCarriedDown(Minecraft client, int delta) {
        if (action instanceof FlipAction.InstaSell s) {
            logSale(s.productId(), s.name(), delta, s.expectedEach());
            takeHolding(s.productId(), delta);
            done("insta-sold " + delta + " " + s.name());
        } else if (action instanceof FlipAction.PlaceSellOffer s) {
            takeHolding(s.productId(), delta);
            notePending(false, s.name());
            ordersReadAtMs = 0L;
            closeMenu(client);
            done("listed " + delta + " " + s.name() + " at " + s.price());
        }
    }

    private static void onPageChanged(Minecraft client, Expect was, int arrived) {
        if (action instanceof FlipAction.PlaceBuyOrder b) {
            notePending(true, b.name());
            ordersReadAtMs = 0L; // read Manage Orders before the next decision: it must see this order
            closeMenu(client);
            com.killer560.hub.fliphub.FlipSpeed.started(com.killer560.hub.fliphub.FlipHub.Side.BAZAAR, b.productId(), b.name());
            done("buy order for " + b.amount() + " " + b.name());
        } else if (action instanceof FlipAction.Collect c && !c.order().ours()) {
            purseMoved(c.order().claimableCoins()); // the next buy waits for them; they are his, no flip of the session's
            ordersReadAtMs = 0L;
            // The page changes with the click itself: whether the coins came is what the next read of the orders says.
            done("clicked your own sell offer of " + c.order().name() + " to claim it");
        } else if (action instanceof FlipAction.Collect c) {
            if (arrived > 0 && c.order().buy()) {
                addHolding(c.order().productId(), arrived, c.order().price());
            }
            if (c.order().buy()) {
                // Units that land after the page settled are this claim's: the next sale adopts them.
                owe(c.order().productId(), c.order().claimableItems() - arrived, c.order().price());
            }
            if (!c.order().buy()) {
                long units = c.order().claimableCoins() > 0 && c.order().price() > 0
                        ? Math.round(c.order().claimableCoins() / (c.order().price() * (1 - FlipPricing.SELL_TAX))) : 0;
                if (units > 0) {
                    logSale(c.order().productId(), c.order().name(), units, c.order().price() * (1 - FlipPricing.SELL_TAX));
                }
            }
            ordersReadAtMs = 0L; // re-read the orders before the next decision
            done("collected " + c.order().name());
        } else if (cancelling(action) && cancelClicked) {
            FlipOrder o = cancelled();
            if (!o.buy()) {
                // A sell offer's items come back: wait for them (CARRIED_UP's timeout covers the stash case).
                expect(Expect.CARRIED_UP, carried(client, o.productId()), null);
                return;
            }
            onCancelled(client, arrived);
        } else if (cancelling(action)) {
            // Clicking the order opened its options (the dispatch clicks Cancel Order next) or claimed what had filled
            // (the dispatch clicks it again): claimed items join the books at the order's price.
            FlipOrder o = cancelled();
            if (arrived > 0 && o.buy()) {
                addHolding(o.productId(), arrived, o.price());
            }
        }
    }

    /** The order of the current cancel or relist. */
    private static FlipOrder cancelled() {
        return action instanceof FlipAction.Cancel c ? c.order() : ((FlipAction.Relist) action).order();
    }

    /** A cancel went through: the books, and for a relist the new order queued. {@code delta} units came back. */
    private static void onCancelled(Minecraft client, int delta) {
        FlipOrder o = cancelled();
        mine.remove(o.key());
        if (action instanceof FlipAction.Cancel && o.buy() && o.productId() != null) {
            avoid.add(o.productId()); // given up on: not bid on again this session
        }
        if (delta > 0) {
            // A buy order's filled part or a sell offer's unsold part.
            addHolding(o.productId(), delta, o.buy() ? o.price() : costBasis.getOrDefault(o.productId(), 0.0));
        }
        if (action instanceof FlipAction.Relist r) {
            if (o.buy()) {
                followUp = new FlipAction.PlaceBuyOrder(o.productId(), o.name(), r.newPrice(), o.unfilled(), "relist of " + o.key());
            } else {
                followUp = new FlipAction.PlaceSellOffer(o.productId(), o.name(), r.newPrice(),
                        holdings.getOrDefault(o.productId(), 0L), "relist of " + o.key());
            }
            followUpRelists = o.relists() + 1;
        }
        ordersReadAtMs = 0L;
        closeMenu(client);
        com.killer560.hub.fliphub.FlipSpeed.struggled(com.killer560.hub.fliphub.FlipHub.Side.BAZAAR, o.productId());
        done((action instanceof FlipAction.Relist ? "canceled for a relist: " : "canceled: ") + o.key());
    }

    private static void tickProductPages(Minecraft client, AbstractContainerScreen<?> screen, BazaarPages.Page page,
                                         BazaarFlipConfig cfg, long now) {
        if (action instanceof FlipAction.InstaBuy && bought()) {
            return; // its purchase is counted from the Bought line; a click here could buy again
        }
        String name = action.name();
        String id = action.productId();
        switch (page.kind()) {
            case SEARCH, GROUP, CATEGORY -> {
                BazaarPages.Item product = BazaarFlipMenus.contentItem(page, name);
                if (product == null) {
                    reopen(client, "\"" + name + "\" is not on the Bazaar page " + BazaarFlipMenus.describe(screen));
                    return;
                }
                click(client, screen, product.slot(), ContainerInput.PICKUP, cfg, true);
            }
            case PRODUCT -> {
                if (BazaarFlipMenus.item(page, name) == null) {
                    reopen(client, "the product page is not " + name + ": " + BazaarFlipMenus.describe(screen));
                    return;
                }
                String button = action instanceof FlipAction.InstaBuy ? "Buy Instantly"
                        : action instanceof FlipAction.InstaSell ? "Sell Instantly"
                        : action instanceof FlipAction.PlaceBuyOrder ? "Create Buy Order" : "Create Sell Offer";
                BazaarPages.Item it = menuItem(page, button, screen);
                if (it == null) {
                    return;
                }
                if (action instanceof FlipAction.InstaSell) {
                    int have = carried(client, id);
                    if (click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, false)) {
                        expect(Expect.CARRIED_DOWN, have, screen);
                    }
                    return;
                }
                click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, true);
            }
            case INSTANT_BUY -> {
                if (!(action instanceof FlipAction.InstaBuy b) || !BazaarPages.isInstantBuyTitleFor(
                        BazaarFlipMenus.titleOf(screen), name)) {
                    failUnknown(screen);
                    return;
                }
                instantBuyStep(client, screen, page, b, cfg);
            }
            case ORDER_AMOUNT -> {
                FlipAction.PlaceBuyOrder b = actionAs(FlipAction.PlaceBuyOrder.class, screen);
                if (b == null) {
                    return;
                }
                // A preset stating exactly the amount (lore "Amount: Nx", else its name: "Buy only one!", "Buy 32!");
                // Confirm Buy Order re-checks the amount before anything is placed.
                BazaarPages.Item exact = BazaarPages.exactAmountPreset(page, b.amount());
                if (exact != null) {
                    click(client, screen, exact.slot(), ContainerInput.PICKUP, cfg, true);
                    return;
                }
                BazaarPages.Item custom = menuItem(page, "Custom Amount", screen);
                if (custom == null) {
                    return;
                }
                if (click(client, screen, custom.slot(), ContainerInput.PICKUP, cfg, false)) {
                    signAmount = b.amount();
                    signSeenAtMs = 0L;
                    expect(Expect.SIGN, 0, screen);
                }
            }
            case ORDER_PRICE -> {
                FlipAction.PlaceBuyOrder b = actionAs(FlipAction.PlaceBuyOrder.class, screen);
                if (b == null) {
                    return;
                }
                BazaarPages.Item it = menuItem(page, "Top Order +0.1", screen);
                if (it == null) {
                    return;
                }
                // When the top order is already one of the session's own (a second offer on the product, or a relist
                // after its sibling), match it with Same as Top Order: the session never outbids itself.
                BazaarPages.Item same = BazaarFlipMenus.item(page, "Same as Top Order");
                if (same != null && ownAt(true, b.productId(), b.price(), lorePerUnit(same.lore()))) {
                    it = same;
                }
                if (abandonedUnprofitable(client, b.productId(), it, "the live bid")) {
                    return;
                }
                click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, true);
            }
            case CONFIRM_BUY -> {
                FlipAction.PlaceBuyOrder b = actionAs(FlipAction.PlaceBuyOrder.class, screen);
                if (b == null) {
                    return;
                }
                BazaarPages.Item it = menuItem(page, "Buy Order", screen);
                if (it == null) {
                    return;
                }
                long amount = loreOrderAmount(it.lore());
                if (amount > 0 && amount != b.amount()) {
                    fail("Confirm Buy Order says " + amount + ", not the " + b.amount() + " ordered - not confirming");
                    return;
                }
                if (abandonedUnprofitable(client, b.productId(), it, "the order's price")) {
                    return;
                }
                if (click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, false)) {
                    expect(Expect.PAGE_CHANGE, 0, screen);
                }
            }
            case OFFER_PRICE -> {
                FlipAction.PlaceSellOffer s = actionAs(FlipAction.PlaceSellOffer.class, screen);
                if (s == null) {
                    return;
                }
                BazaarPages.Item it = menuItem(page, "Best Offer -0.1", screen);
                if (it == null) {
                    return;
                }
                BazaarPages.Item same = BazaarFlipMenus.item(page, "Same as Best Offer");
                if (same != null && ownAt(false, s.productId(), s.price(), lorePerUnit(same.lore()))) {
                    it = same; // never under his own offer either
                }
                if (!under(lorePerUnit(it.lore()), leastOffer(s))) {
                    click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, true);
                    return;
                }
                // The best offer is under what this stock may go for: it goes up at that price instead, and waits there.
                if (priceTyped) {
                    avoid.add(s.productId());
                    dropHolding(s.productId(), s.name(), carried(client, s.productId()), "Hypixel did not take "
                            + signText(s) + " each");
                    closeMenu(client);
                    done("price refused");
                    return;
                }
                BazaarPages.Item custom = menuItem(page, "Custom Price", screen);
                if (custom != null && click(client, screen, custom.slot(), ContainerInput.PICKUP, cfg, false)) {
                    signSeenAtMs = 0L;
                    expect(Expect.SIGN, 0, screen);
                }
            }
            case CONFIRM_SELL -> {
                FlipAction.PlaceSellOffer s = actionAs(FlipAction.PlaceSellOffer.class, screen);
                if (s == null) {
                    return;
                }
                BazaarPages.Item it = menuItem(page, "Sell Offer", screen);
                if (it == null) {
                    return;
                }
                double listed = lorePerUnit(it.lore());
                if (under(listed, leastOffer(s))) {
                    reopen(client, String.format(Locale.US, "Confirm Sell Offer says %,.1f each, under the %s it may go for",
                            listed, signText(s))); // undercut since the price page, which takes Custom Price now
                    return;
                }
                int have = carried(client, s.productId());
                if (click(client, screen, it.slot(), ContainerInput.PICKUP, cfg, false)) {
                    expect(Expect.CARRIED_DOWN, have, screen);
                }
            }
            default -> failUnknown(screen);
        }
    }

    /**
     * The Instant Buy page: the amount the decision sized, capped by the room and Custom Amount's "Buy up to", bought
     * through a preset stating exactly that amount, or Custom Amount. The presets' quotes bound the price (the book is
     * eaten cheapest first): if that bound, less Hypixel's 4% quote margin, no longer beats the sale, the product is
     * skipped; the quote must fit the purse above the reserve.
     */
    private static void instantBuyStep(Minecraft client, AbstractContainerScreen<?> screen, BazaarPages.Page page,
                                       FlipAction.InstaBuy b, BazaarFlipConfig cfg) {
        var menu = screen.getMenu();
        int stack = Math.max(1, BazaarAdvisorFeature.lookups(menu).stackSize(b.productId()));
        long room = BazaarFlipMenus.roomFor(menu, b.productId(), b.name(), stack);
        // "Fill my inventory!" is Hypixel's own count of the room for this item, stacking by its rules: never ask for more.
        BazaarPages.Item fill = BazaarFlipMenus.item(page, "Fill my inventory!");
        long fillAmount = fill == null ? -1 : BazaarPages.presetAmount(fill);
        if (fillAmount > 0) {
            int learned = BazaarStackSizes.learn(b.productId(), fillAmount, BazaarFlipMenus.emptySlots(menu));
            if (learned != stack) {
                LOGGER.info("[BazaarFlip] Autopilot: {} stacks to {} (Fill my inventory! offers {}), not {}", b.name(),
                        learned, fillAmount, stack);
            }
            room = Math.min(room, fillAmount);
        }
        long want = Math.min(b.amount(), room);
        Long learnedCap = unitCap.get(b.productId());
        if (learnedCap != null) {
            want = Math.min(want, learnedCap);
        }
        BazaarPages.Item custom = BazaarFlipMenus.item(page, "Custom Amount");
        long upTo = custom == null ? -1 : BazaarFlipFeature.loreBuyUpTo(custom.lore());
        if (upTo > 0) {
            want = Math.min(want, upTo);
        }
        if (want < 1) {
            abandon(client, "no room in your inventory");
            return;
        }
        double sale = saleEach(client, b.productId());
        Double purse = BazaarFlipFeature.readPurse();
        double spendable = purse == null ? 0 : purse - reserve;
        // The page's presets are the live price. The biggest one at or under the amount is a floor on the price per unit
        // (the book is eaten cheapest first): if even that no longer beats the sale, the product is done. A preset ABOVE
        // the amount says nothing about it, since it averages in dearer levels.
        BazaarPages.Item exact = null;
        double exactPrice = -1;
        long floorAmount = 0;
        double floorEach = -1;
        for (BazaarPages.Item it : BazaarPages.amountPresets(page)) {
            long amount = BazaarPages.presetAmount(it);
            double price = BazaarFlipMenus.lorePrice(it.lore());
            if (amount == want) {
                exact = it;
                exactPrice = price;
            }
            if (amount > 0 && amount <= want && price > 0 && amount > floorAmount) {
                floorAmount = amount;
                floorEach = price / amount;
            }
        }
        double margin = 1 + FlipAutopilot.INSTANT_BUY_QUOTE_MARGIN;
        if (floorEach > 0 && sale > 0 && floorEach / margin >= sale) {
            abandon(client, String.format(Locale.US, "the live price (%,.1f each) no longer beats the sale (%,.1f)",
                    floorEach / margin, sale));
            return;
        }
        // The quote for the whole amount: exact when a preset states it, else the snapshot's book walked to it plus 4%
        // (never under the live floor); the top of the book alone under-counts a big buy.
        double quote = exact != null && exactPrice > 0 ? exactPrice / want : estimateQuoteEach(b, want, floorEach);
        if (want * quote > spendable) {
            BazaarProduct p = product(b.productId());
            long fits = p != null && floorEach <= 0 ? FlipAutopilot.affordableUnits(p, want, spendable)
                    : (long) Math.floor(spendable / quote);
            if (fits < 1) {
                abandon(client, "the purse above the reserve does not cover even one");
                return;
            }
            want = Math.min(want - 1, fits);
            exact = null;
            quote = estimateQuoteEach(b, want, floorEach);
        }
        if (sale > 0 && cfg.getMinProfitPerCycle() > 0 && (sale - quote / margin) * want < cfg.getMinProfitPerCycle()) {
            abandon(client, String.format(Locale.US, "%,d at the live price make about %,.0f, under the minimum profit per"
                    + " cycle (%,d)", want, (sale - quote / margin) * want, cfg.getMinProfitPerCycle()));
            return;
        }
        quoteEach = quote;
        int have = carried(client, b.productId());
        if (exact != null) {
            if (click(client, screen, exact.slot(), ContainerInput.PICKUP, cfg, false)) {
                signAmount = want; // a Confirm Instant Buy page, if one follows, must state this amount
                unitsBefore = have;
                expect(Expect.CARRIED_UP, have, screen);
            }
            return;
        }
        if (custom == null) {
            fail("unknown menu: no Custom Amount on " + BazaarFlipMenus.describe(screen));
            return;
        }
        if (click(client, screen, custom.slot(), ContainerInput.PICKUP, cfg, false)) {
            signAmount = want;
            signSeenAtMs = 0L;
            unitsBefore = have;
            expect(Expect.SIGN, have, screen);
        }
    }

    /** The carried count when Custom Amount was clicked, for the purchase the sign starts. */
    private static int unitsBefore;

    /** The snapshot's product by id, or null. */
    private static BazaarProduct product(String id) {
        List<BazaarProduct> all = BazaarApi.peekProducts();
        return all == null || id == null ? null : all.stream().filter(p -> id.equals(p.productId())).findFirst().orElse(null);
    }

    /** The Instant Buy quote per unit for {@code units}: the snapshot's book walked to that many, plus Hypixel's 4%, never
     *  under the live page's floor ({@code floorEach}, already a quote; -1 when the page gave none). */
    private static double estimateQuoteEach(FlipAction.InstaBuy b, long units, double floorEach) {
        BazaarProduct p = product(b.productId());
        double walked = p != null && units > 0 ? FlipAutopilot.walkCost(p, units) / units : b.expectedEach();
        return Math.max(walked * (1 + FlipAutopilot.INSTANT_BUY_QUOTE_MARGIN), floorEach);
    }

    /** Confirm Instant Buy: the one item stating exactly the typed amount, at a price that still beats the sale. */
    private static void confirmInstantBuy(Minecraft client, AbstractContainerScreen<?> screen, FlipAction.InstaBuy b,
                                          BazaarFlipConfig cfg) {
        Slot match = null;
        int matches = 0;
        double price = -1;
        for (Slot slot : BazaarFlipMenus.menuSlots(screen.getMenu())) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            List<String> lore = com.killer560.hub.croesus.DungeonChestValuer.cleanLore(stack);
            if (BazaarFlipMenus.loreAmount(lore) == signAmount && BazaarFlipMenus.lorePrice(lore) > 0) {
                match = slot;
                price = BazaarFlipMenus.lorePrice(lore);
                matches++;
            }
        }
        if (matches != 1) {
            fail("couldn't find one confirm button for " + signAmount + " on " + BazaarFlipMenus.describe(screen));
            return;
        }
        double sale = saleEach(client, b.productId());
        double each = price / signAmount / (1 + FlipAutopilot.INSTANT_BUY_QUOTE_MARGIN);
        if (sale > 0 && each >= sale) {
            // The average of this many no longer pays: fewer may (the dear part is the last levels). Half, then retry.
            resize(client, signAmount, signAmount / 2, String.format(Locale.US,
                    "the confirm price (%,.1f each) no longer beats the sale (%,.1f)", each, sale));
            return;
        }
        // The exact quote against the purse above the reserve.
        Double purse = BazaarFlipFeature.readPurse();
        double spendable = purse == null ? 0 : purse - reserve;
        if (price > spendable) {
            long fits = (long) Math.floor(signAmount * (spendable / price));
            resize(client, signAmount, fits, String.format(Locale.US,
                    "the confirm price (%,.0f) is more than the purse above the reserve (%,.0f)", price, Math.max(0, spendable)));
            return;
        }
        if (sale > 0 && cfg.getMinProfitPerCycle() > 0 && (sale - each) * signAmount < cfg.getMinProfitPerCycle()) {
            abandon(client, String.format(Locale.US, "the confirm price makes about %,.0f, under the minimum profit per"
                    + " cycle (%,d)", (sale - each) * signAmount, cfg.getMinProfitPerCycle()));
            return;
        }
        if (click(client, screen, match.index, ContainerInput.PICKUP, cfg, true)) {
            confirmClicked = true;
            expect(Expect.CARRIED_UP, unitsBefore, screen);
        }
    }

    /** Whether a price read off a page (-1: none there) is under {@code least}. */
    private static boolean under(double price, double least) {
        return price > 0 && price < least - FlipAutopilot.PRICE_EPS;
    }

    /**
     * The lowest price this stock may be listed at: what it cost, or the decided price when the decision already went
     * under that. A best offer that still pays is undercut as it is now, not as the snapshot had it.
     */
    private static double leastOffer(FlipAction.PlaceSellOffer s) {
        return Math.min(s.price(), FlipAutopilot.atCost(costBasis.get(s.productId())));
    }

    /** What the sign that just opened asks for: a sell offer's price, else {@link #signAmount}. */
    private static String signText(FlipAction a) {
        return a instanceof FlipAction.PlaceSellOffer s
                ? java.math.BigDecimal.valueOf(leastOffer(s)).stripTrailingZeros().toPlainString() : Long.toString(signAmount);
    }

    /** Custom Amount or Custom Price was clicked: type the number on line 1 and press Done, in one tick (as the cycle does). */
    private static void tickSign(Screen open, BazaarFlipConfig cfg, long now) {
        boolean price = action instanceof FlipAction.PlaceSellOffer;
        String kind = price ? "price" : "amount";
        String button = price ? "Custom Price" : "Custom Amount";
        if (!(open instanceof AbstractSignEditScreen sign)) {
            if (open instanceof AbstractContainerScreen<?> c && c.getMenu().containerId != expectContainerId) {
                fail(button + " opened " + BazaarFlipMenus.describe(c) + " instead of the " + kind + " sign");
            } else if (open != null && !(open instanceof AbstractContainerScreen<?>)) {
                fail(button + " opened " + open.getClass().getSimpleName() + " instead of the " + kind + " sign");
            } else if (now - expectSinceMs > STEP_TIMEOUT_MS) {
                fail("the " + button + " sign never opened");
            }
            return;
        }
        if (signSeenAtMs == 0L) {
            signSeenAtMs = now;
            BazaarFlipFeature.delayNext(BazaarFlipFeature.randomDelay(cfg));
            return;
        }
        if (!BazaarFlipFeature.paced()) {
            return;
        }
        String text = signText(action);
        if (!BazaarFlipFeature.typeNumber(sign, price, text, BazaarFlipAutopilot::fail)) {
            return;
        }
        lastStepAtMs = now;
        priceTyped = price;
        LOGGER.info("[BazaarFlip] Autopilot typed {} into the {} sign", text, kind);
        BazaarFlipFeature.delayNext(BazaarFlipFeature.randomDelay(cfg));
        if (action instanceof FlipAction.InstaBuy) {
            expect(Expect.CARRIED_UP, unitsBefore, null);
        } else {
            expect = Expect.NONE; // the price page comes after a buy order's amount, the confirm page after a price
        }
    }

    private static void tickOrderPages(Minecraft client, AbstractContainerScreen<?> screen, BazaarPages.Page page,
                                       BazaarFlipConfig cfg, long now) {
        if (page.kind() == BazaarPages.Kind.ORDERS) {
            Map<String, Integer> slots = readOrders(screen);
            if (refresh) {
                done("read " + orders.size() + " order(s) (" + refreshWhy + ")");
                // Leave Manage Orders before the next decision so the buy starts from the product page; closing it sends
                // the next step back through /bz without counting toward the reopen cap.
                closeMenu(client);
                commandSentAtMs = 0L;
                lastStepAtMs = 0L;
                return;
            }
            FlipOrder target = action instanceof FlipAction.Collect c ? c.order()
                    : action instanceof FlipAction.Cancel c ? c.order() : ((FlipAction.Relist) action).order();
            Integer slot = slots.get(target.key());
            HisOffer his = null;
            if (action instanceof FlipAction.Collect && !target.ours()) {
                // Only a slot that names coins right now: a click on any other opens that order's options.
                his = cfg.isClaimMyOffers() ? hisToClaim(target.key()) : null;
                slot = his == null ? null : his.slot();
            }
            if (slot == null) {
                // Filled, claimed or canceled since the decision: nothing left to do for it.
                done("the order " + target.key() + " is no longer listed");
                return;
            }
            if (orderClicks >= MAX_ORDER_CLICKS) {
                fail("clicking the order " + target.key() + " " + MAX_ORDER_CLICKS + " times did not open its options");
                return;
            }
            int have = target.productId() == null ? 0 : carried(client, target.productId());
            if (click(client, screen, slot, ContainerInput.PICKUP, cfg, false)) {
                orderClicks++; // only what went out: the gate holds clicks for some ticks after a teleport
                if (action instanceof FlipAction.Collect) {
                    if (his != null) {
                        hisClaims.merge(his.sight(), 1, Integer::sum);
                    }
                    expect(Expect.CLAIM, have, screen);
                } else {
                    unitsBefore = have; // the units before the cancel, for what comes back
                    expect(Expect.PAGE_CHANGE, have, screen);
                }
            }
            return;
        }
        if (page.kind() == BazaarPages.Kind.ORDER_OPTIONS) {
            if (cancelling(action) && !cancelClicked) {
                BazaarPages.Item cancel = page.content().stream().filter(it -> it.name().contains("Cancel Order"))
                        .reduce((a, b) -> b).orElse(null);
                if (cancel == null) {
                    fail("unknown menu: no Cancel Order on " + BazaarFlipMenus.describe(screen));
                    return;
                }
                if (click(client, screen, cancel.slot(), ContainerInput.PICKUP, cfg, false)) {
                    cancelClicked = true;
                    expect(Expect.PAGE_CHANGE, unitsBefore, screen);
                }
                return;
            }
            // Not a page this step clicks on (a collect found nothing to claim): close it and go round again.
            reopen(client, "Order options opened for the " + jobName());
            return;
        }
        BazaarPages.Item manage = page.kind() == BazaarPages.Kind.UNKNOWN ? null : BazaarFlipMenus.item(page, "Manage Orders");
        if (manage == null) {
            if (page.kind() == BazaarPages.Kind.UNKNOWN) {
                fail("unknown menu: " + BazaarFlipMenus.describe(screen));
                return;
            }
            // /bz can reopen the page he was last on (a product page has no Manage Orders): Go Back toward the front.
            BazaarPages.Item back = BazaarFlipMenus.item(page, "Go Back");
            if (back != null && orderClicks < MAX_ORDER_CLICKS) {
                if (click(client, screen, back.slot(), ContainerInput.PICKUP, cfg, true)) {
                    orderClicks++;
                }
                return;
            }
            reopen(client, "no Manage Orders on " + BazaarFlipMenus.describe(screen));
            return;
        }
        click(client, screen, manage.slot(), ContainerInput.PICKUP, cfg, true);
    }

    /**
     * Reads Your Bazaar Orders into {@link #orders} and {@link #hisOffers} (each item through {@link BazaarOrderParser},
     * as {@code BazaarOrders.readContainer} does) and adopts the session's new orders.
     *
     * @return the key of each order of his own to the slot that shows it
     */
    private static Map<String, Integer> readOrders(AbstractContainerScreen<?> screen) {
        Map<String, Integer> slots = new HashMap<>();
        List<FlipOrder> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        hisOffers.clear();
        String self = Minecraft.getInstance().getUser().getName();
        long now = System.currentTimeMillis();
        for (Slot slot : BazaarFlipMenus.menuSlots(screen.getMenu())) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            BazaarOrderParser.Order o = BazaarOrderParser.parse(stack.getHoverName().getString(),
                    com.killer560.hub.croesus.DungeonChestValuer.cleanLore(stack));
            if (o == null) {
                continue;
            }
            String key = o.key();
            boolean buy = o.type() == BazaarOrderParser.Type.BUY;
            // An order names its owner only in a co-op. A member's is never the session's, even one that reads the same.
            boolean his = o.owner() == null || o.owner().equalsIgnoreCase(self);
            if (his) {
                seen.add(key);
                slots.putIfAbsent(key, slot.index);
            }
            Mine m = his ? mine.get(key) : null;
            if (his && m == null && !foreignKeys.contains(key)) {
                Pending p = ordersEverRead ? takePending(buy, o.productName()) : null;
                Mine earlier = earlierMine.remove(key);
                if (p != null || earlier != null) {
                    m = p != null ? new Mine(p.atMs(), p.relists()) : earlier;
                    mine.put(key, m);
                    LOGGER.info("[BazaarFlip] Autopilot adopted its order {}{}", key, p != null ? "" : " (an earlier session's)");
                } else {
                    foreignKeys.add(key); // his own (there before the session, or placed by hand)
                }
            }
            FlipOrder order = new FlipOrder(buy, o.productId(), o.productName(), o.amount(), o.filled(), o.pricePerUnit(),
                    o.claimableItems(), o.claimableCoins(), o.claimable(), o.expired(),
                    m == null ? -1 : now - m.placedAtMs(), m == null ? 0 : m.relists(), m != null && o.productId() != null);
            out.add(order);
            if (his && m == null && FlipAutopilot.hisOffer(order)) {
                hisOffers.add(new HisOffer(order, slot.index));
            }
        }
        mine.keySet().removeIf(k -> !seen.contains(k));
        earlierMine.clear(); // an earlier session's order not listed now is done
        if (!mine.keySet().equals(savedMine)) {
            saveHeld();
        }
        orders = List.copyOf(out);
        ordersReadAtMs = now;
        ordersEverRead = true;
        // A placement that never showed up within two refreshes is forgotten (it failed, or filled and was claimed).
        pending.removeIf(p -> now - p.atMs() > ORDERS_REFRESH_MS * 3);
        return slots;
    }

    private static Pending takePending(boolean buy, String name) {
        for (Iterator<Pending> it = pending.iterator(); it.hasNext(); ) {
            Pending p = it.next();
            if (p.buy() == buy && p.name().equalsIgnoreCase(name)) {
                it.remove();
                return p;
            }
        }
        return null;
    }

    private static void tickNpcSell(Minecraft client, Screen open, FlipAction.SellToNpc s, BazaarFlipConfig cfg, long now) {
        if (open instanceof AbstractContainerScreen<?> screen && !BazaarFlipFeature.TRADES_TITLE.matcher(
                BazaarFlipMenus.titleOf(screen)).matches()) {
            if (commandSentAtMs == 0) {
                closeMenu(client); // a Bazaar page left open: /trades replaces nothing, so close it first
                return;
            }
            if (now - commandSentAtMs > STEP_TIMEOUT_MS) {
                fail("/trades opened \"" + BazaarFlipMenus.titleOf(screen) + "\", not the Trades menu");
            }
            return;
        }
        if (!(open instanceof AbstractContainerScreen<?> screen)) {
            if (open != null) {
                fail("an unexpected screen opened: " + open.getClass().getSimpleName());
                return;
            }
            if (commandGaveUp(now)) {
                fail("the /trades NPC menu never opened");
                return;
            }
            if (commandSentAtMs > 0) {
                return;
            }
            if (BazaarFlipFeature.sendCommand("trades")) {
                commandSentAtMs = now;
            }
            return;
        }
        if (sale == null) {
            sale = new NpcSale(s.productId(), s.name(), s.amount());
            saleCarriedAtStart = carried(client, s.productId());
            saleNpcSoldAtStart = BazaarFlipNpcLimit.soldToday();
        }
        boolean limit = BazaarFlipNpcLimit.remaining() <= 0;
        NpcSale.Result r = sale.tick(client, screen, !limit && (sale.started() || BazaarFlipFeature.paced()), now);
        switch (r) {
            case MENU_CHANGED -> fail("the Trades menu changed while selling " + s.name());
            case NO_SELL_SLOT -> { // never fail(): it would open /trades again to sell the stock first
                closeMenu(client);
                BazaarFlipFeature.stopFromAutopilot(NpcSale.NO_SELL_SLOT_WHY);
            }
            // The NPC stopped taking it (its daily limit): keep what is left.
            case REFUSED -> finishNpcSell(client, s, "the NPC stopped taking " + s.name());
            case DONE -> {
                // Every clicked stack is gone, but only by the click's prediction until the "You sold" lines cover them.
                boolean confirmed = BazaarFlipNpcLimit.soldToday() - saleNpcSoldAtStart >= sale.sold() * s.npcEach() * 0.99;
                if (confirmed || now - sale.lastClickMs() > SALE_CONFIRM_MS) {
                    finishNpcSell(client, s, "sold " + sale.sold());
                }
            }
            default -> {
                if (limit && !sale.pending()) {
                    finishNpcSell(client, s, "the daily NPC sell limit is reached");
                }
            }
        }
    }

    /** How long a finished NPC sale waits for the "You sold" lines of its last clicks before it trusts the inventory. */
    private static final long SALE_CONFIRM_MS = 1_000L;
    /** What the player carried of the product when its NPC sale began. */
    private static int saleCarriedAtStart;
    /** Today's counted NPC coins when the sale began: the units that left the inventory count even if a line was missed. */
    private static double saleNpcSoldAtStart;

    /** Units Hypixel's "You sold" lines named since this job began. */
    private static int saleLineUnits;

    /**
     * Hypixel's daily limit line. It refused the last stack and closed Trades in the same moment, and sends that stack
     * back a few ticks later, so until then neither the clicks nor the inventory say what was sold: only its lines do.
     */
    static void onNpcLimit(Minecraft client) {
        if (action instanceof FlipAction.SellToNpc s) {
            endNpcSale(client, s, saleLineUnits, "the daily NPC sell limit is reached");
            idleUntilMs = System.currentTimeMillis() + SALE_CONFIRM_MS;
        }
    }

    private static void endNpcSale(Minecraft client, FlipAction.SellToNpc s, long sold, String why) {
        if (sold > 0) {
            BazaarFlipNpcLimit.atLeast(saleNpcSoldAtStart + sold * s.npcEach());
            logSale(s.productId(), s.name(), sold, s.npcEach());
            takeHolding(s.productId(), sold);
        }
        sale = null;
        closeMenu(client);
        done("NPC sale of " + s.name() + ": " + why);
    }

    private static void finishNpcSell(Minecraft client, FlipAction.SellToNpc s, String why) {
        endNpcSale(client, s, sale == null ? 0 : Math.max(sale.sold(),
                saleCarriedAtStart - carried(client, s.productId())), why);
        long left = holdings.getOrDefault(s.productId(), 0L);
        if (left > 0 && carried(client, s.productId()) == 0) {
            // Bought, but not in the inventory (sacks): nothing here can sell it.
            dropHolding(s.productId(), s.name(), left, "not in your inventory (your sacks may have taken them)");
        }
    }

    /** Every click of this class: {@link BazaarFlipFeature#click} (gate, pacing, cap), remembering that the job has
     *  moved on, so a moment with no menu between two pages is waited out instead of answered with a new /bz. */
    private static boolean click(Minecraft client, AbstractContainerScreen<?> screen, int slot, ContainerInput input,
                                 BazaarFlipConfig cfg, boolean changesPage) {
        if (!BazaarFlipFeature.click(client, screen, slot, input, cfg, changesPage)) {
            return false;
        }
        lastStepAtMs = System.currentTimeMillis();
        return true;
    }

    /** When this job last clicked or sent the sign (0: not yet, or the way back was just taken). */
    private static long lastStepAtMs;

    private static void addHolding(String id, long n, double each) {
        if (id == null || n <= 0) {
            return;
        }
        long had = holdings.getOrDefault(id, 0L);
        double old = costBasis.getOrDefault(id, each);
        holdings.put(id, had + n);
        costBasis.put(id, (had * old + n * each) / (had + n));
        saveHeld();
    }

    private static void takeHolding(String id, long n) {
        long left = holdings.getOrDefault(id, 0L) - n;
        if (left > 0) {
            holdings.put(id, left);
            saveHeld();
        } else {
            forget(id);
        }
    }

    private static void forget(String id) {
        holdings.remove(id);
        estimatedCost.remove(id);
        saveHeld();
    }

    /** Stock it can no longer sell: named once in chat and no longer counted. */
    private static void dropHolding(String id, String name, long n, String why) {
        forget(id);
        LOGGER.info("[BazaarFlip] Autopilot: {} {} not sold - {}", n, name, why);
        ModChat.send(CHAT, ModChat.bad(String.format(Locale.US, "Not sold: %,d %s", n, name)), ModChat.text(" - " + why + "."));
    }

    private static String nameOrId(String id) {
        String n = nameOf(id);
        return n == null ? id : n;
    }

    private static final java.nio.file.Path HELD_FILE = com.killer560.hub.util.ModPaths.config("killer560smod-bazaarflip-held.json");

    /** The stock held, for this account, so the next start sells what this session could not (written off-thread). */
    private static void saveHeld() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        com.google.gson.JsonObject held = new com.google.gson.JsonObject();
        holdings.forEach((id, n) -> {
            if (n != null && n > 0) {
                com.google.gson.JsonArray a = new com.google.gson.JsonArray();
                a.add(n);
                a.add(costBasis.getOrDefault(id, 0.0));
                held.add(id, a);
            }
        });
        com.google.gson.JsonObject open = new com.google.gson.JsonObject();
        java.util.function.BiConsumer<String, Mine> put = (key, m) -> {
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            a.add(m.placedAtMs());
            a.add(m.relists());
            open.add(key, a);
        };
        earlierMine.forEach(put); // not read yet this session: kept
        mine.forEach(put);
        savedMine = Set.copyOf(mine.keySet());
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        root.addProperty("uuid", mc.player.getUUID().toString());
        root.add("held", held);
        root.add("orders", open);
        com.killer560.hub.shared.SharedWriter.writeFile(HELD_FILE, root.toString());
    }

    /** At start: the last session's unsold stock that is still carried becomes this session's, to be sold first. */
    private static void loadHeld(Minecraft client) {
        if (client.player == null || !java.nio.file.Files.isRegularFile(HELD_FILE)) {
            return;
        }
        try {
            com.google.gson.JsonObject root = com.killer560.hub.util.ConfigJson.read(HELD_FILE);
            if (root == null || !client.player.getUUID().toString().equals(com.killer560.hub.util.ConfigJson.getString(root, "uuid", ""))) {
                return;
            }
            com.google.gson.JsonObject open = com.killer560.hub.util.ConfigJson.getObject(root, "orders");
            if (open != null) {
                for (Map.Entry<String, com.google.gson.JsonElement> e : open.entrySet()) {
                    com.google.gson.JsonArray a = e.getValue().getAsJsonArray();
                    earlierMine.put(e.getKey(), new Mine(a.get(0).getAsLong(), a.get(1).getAsInt()));
                }
            }
            com.google.gson.JsonObject held = com.killer560.hub.util.ConfigJson.getObject(root, "held");
            if (held == null) {
                return;
            }
            for (Map.Entry<String, com.google.gson.JsonElement> e : held.entrySet()) {
                com.google.gson.JsonArray a = e.getValue().getAsJsonArray();
                long units = Math.min(a.get(0).getAsLong(), carried(client, e.getKey()));
                if (units > 0) {
                    holdings.put(e.getKey(), units);
                    costBasis.put(e.getKey(), a.get(1).getAsDouble());
                    avoid.remove(e.getKey());
                    ModChat.log(CHAT, ModChat.text(String.format(Locale.US, "Selling %,d %s left from the last session first.",
                            units, nameOrId(e.getKey()))));
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[BazaarFlip] Couldn't read {}: {}", HELD_FILE.getFileName(), e.toString());
        }
        saveHeld();
    }

    /** One sale to the profit tracker: the units at their cost basis against what they brought (estimated from the
     *  price the sale was made at - Hypixel's Bazaar sale lines are not in the repo). Said in chat (ModChat.log), with
     *  the spent figure marked as an estimate when no Bought line gave the true cost. Call before {@link #takeHolding}. */
    private static void logSale(String id, String name, long units, double receivedEach) {
        double cost = costBasis.getOrDefault(id, 0.0);
        boolean estimated = estimatedCost.contains(id);
        purseMoved(units * receivedEach);
        com.killer560.hub.fliphub.FlipSpeed.finished(com.killer560.hub.fliphub.FlipHub.Side.BAZAAR, id);
        BazaarFlipProfitLog.record(id, name, (int) units, (int) units, units * cost, units * receivedEach, 0, Double.NaN);
        ModChat.log(CHAT, ModChat.text(String.format(Locale.US, "Sold %,d %s: spent %,.0f, received %,.0f, net %,.0f",
                        units, name, units * cost, units * receivedEach, units * (receivedEach - cost))),
                ModChat.dim(estimated ? " - spent is estimated from the Instant Buy page's rounded quote (no Bought line"
                        + " gave the true cost)" : ""));
    }

    /** Units of the product in his own 36 slots, whatever screen is open. */
    private static int carried(Minecraft client, String id) {
        if (client.player == null || id == null) {
            return 0;
        }
        String name = nameOf(id);
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (BazaarFlipMenus.isProduct(stack, id, name)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static boolean carriesProtected(Minecraft client, String id) {
        String name = nameOf(id);
        for (int i = 0; i < 36; i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (BazaarFlipMenus.isProduct(stack, id, name) && com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(stack)) {
                return true;
            }
        }
        return false;
    }

    private static String nameOf(String id) {
        BazaarProduct p = product(id);
        return p == null ? null : p.displayName();
    }

    /** What one unit of the product sells for under the advisor's answers, from the latest snapshot (0 when unknown). */
    private static double saleEach(Minecraft client, String id) {
        BazaarProduct p = product(id);
        return p == null ? 0 : FlipAutopilot.unitSellNet(BazaarAdvisorFeature.answers(BazaarAdvisorConfig.getInstance()),
                BazaarAdvisorFeature.lookups(client.player == null ? null : client.player.inventoryMenu), p);
    }

    /**
     * Whether the best price {@code live} is that of an own order on the product (as Manage Orders last showed): the
     * session's, or one placed by hand when the decision was to match it.
     */
    private static boolean ownAt(boolean buy, String productId, double decided, double live) {
        // mine drops an order the moment it is canceled, so a relist never "matches" the order it replaced.
        return orders.stream().anyMatch(o -> o.buy() == buy && productId != null && productId.equals(o.productId())
                && Math.abs(o.price() - live) <= FlipAutopilot.PRICE_EPS
                && (o.ours() ? mine.containsKey(o.key()) : Math.abs(decided - live) <= FlipAutopilot.PRICE_EPS));
    }

    private static double lorePerUnit(List<String> lore) {
        for (String line : lore) {
            Matcher m = PRICE_PER_UNIT.matcher(line);
            if (m.matches()) {
                try {
                    return Double.parseDouble(m.group(1).replace(",", ""));
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static long loreOrderAmount(List<String> lore) {
        return BazaarFlipFeature.loreLong(lore, ORDER_AMOUNT);
    }

    private static String jobName() {
        if (refresh) {
            return "Manage Orders read";
        }
        if (action == null) {
            return "autopilot";
        }
        return switch (action) {
            case FlipAction.InstaBuy x -> "Insta Buy";
            case FlipAction.InstaSell x -> "Insta Sell";
            case FlipAction.PlaceBuyOrder x -> "buy order";
            case FlipAction.PlaceSellOffer x -> "sell offer";
            case FlipAction.SellToNpc x -> "NPC sale";
            case FlipAction.Collect x -> "collect";
            case FlipAction.Cancel x -> "cancel";
            case FlipAction.Relist x -> "relist";
            case FlipAction.Wait x -> "wait";
            case FlipAction.Stop x -> "stop";
        };
    }

    private static String describe(FlipAction a) {
        return switch (a) {
            case FlipAction.InstaBuy x -> String.format(Locale.US, "Insta Buy %,d %s", x.amount(), x.name());
            case FlipAction.InstaSell x -> String.format(Locale.US, "Insta Sell %,d %s", x.amount(), x.name());
            case FlipAction.PlaceBuyOrder x -> String.format(Locale.US, "Buy order %,d %s at %,.1f", x.amount(), x.name(), x.price());
            case FlipAction.PlaceSellOffer x -> String.format(Locale.US, "Sell offer %,d %s at %,.1f", x.amount(), x.name(), x.price());
            case FlipAction.SellToNpc x -> String.format(Locale.US, "Sell %,d %s to the NPC", x.amount(), x.name());
            case FlipAction.Collect x -> "Collect " + x.order().name();
            case FlipAction.Cancel x -> "Cancel the " + (x.order().buy() ? "buy order" : "sell offer") + " for " + x.order().name();
            case FlipAction.Relist x -> String.format(Locale.US, "Relist %s at %,.1f", x.order().name(), x.newPrice());
            case FlipAction.Wait x -> "Wait";
            case FlipAction.Stop x -> "Stop";
        };
    }
}
