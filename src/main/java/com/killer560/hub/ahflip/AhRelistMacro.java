package com.killer560.hub.ahflip;

import com.killer560.hub.auction.BoosterCookie;
import com.killer560.hub.bazaarflip.BazaarFlipMenus;
import com.killer560.hub.util.mixin.SignEditScreenAccessor;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AH Flipper's Auto Relist (cheat build only, off by default): claims sold and expired auctions and relists them.
 *
 * <p>One cycle, only while no screen is open, outside dungeons and while the buying macro is idle: {@code /ah}, then
 * <ol>
 *   <li><b>View Bids</b> (Your Bids): Claim All, or each won auction (its BIN Auction View's Collect Auction), so a bought
 *       flip reaches the inventory. A flip the macro bought is collected whatever its status line reads. This step alone
 *       also runs with Auto Relist off after the buying macro buys, and on a timer while Auto Relist is on;</li>
 *   <li><b>Manage Auctions</b>: Claim All, or each Sold / Expired auction's Collect Auction (coins for a sale, the item back
 *       for an expired one - which is then relisted at the current lowest BIN);</li>
 *   <li><b>Create Auction</b>: for each item it has to relist (the flips the macro bought, the expired ones it claimed back),
 *       the item is clicked into Create BIN Auction, Set Price's sign gets Auto Relist's price for it (AhPriceCopier.relistPrice) (the price
 *       the flip was bought to sell at, or the lowest BIN, less the AH Price Buttons' Undercut), the price the menu then shows is
 *       checked against it, and Create BIN Auction, then Confirm, list it. Hypixel's "BIN Auction started for NAME!" counts
 *       it.</li>
 * </ol>
 *
 * <p>Recorded on Hypixel: the main menu's "Manage Bids" (slot 13) and "Manage Auctions" (15), "Your Bids" with its
 * "Claim All" (which closes the menu), "Manage Auctions", "BIN Auction View" with "Collect Auction", and the chat lines
 * in {@link #CLAIMED_LINE}. Your Bids' entry lore and the Create BIN Auction slots 13/29/31 are not from a recording.
 * Every match is tolerant (case, a word inside a longer name, a fixed slot only as the last
 * resort) and logged with the whole page ({@code [AhRelist]} lines). A button it cannot find, a price that reads back
 * wrong or a step that times out closes the menu and ends the cycle; three failed cycles in a row halt it until it is
 * switched off and on (or Relist Now is pressed). A menu that is no page of the cycle (the player's harp, an NPC) ends
 * the cycle too, and is neither clicked nor closed.
 *
 * <p>{@code /ah} needs the Cookie Buff ({@link BoosterCookie#holds}): without it no cycle starts and none goes on. It is
 * never sent in a server's first seconds, and never a second time while the first has brought no page up.
 *
 * <p>Every command and click goes through {@link ActionGate} (its own actors) at START_CLIENT_TICK, 250-500 ms apart at
 * random, and the macro is registered with {@link com.killer560.hub.macrostop.MacroStop} as a click macro: Escape or the
 * Emergency Cancel Key stops it.
 */
public final class AhRelistMacro {

    private static final Logger LOGGER = ModLog.get("killer560smod-ahflip");
    static final String CHAT = "AH Relist";

    /** Where each step of the cycle is. */
    enum Phase { BIDS, OWN, LIST }

    private enum State { IDLE, RUNNING }

    // ---- what is matched (all tolerant: lower case, "contains") -------------------------------------------------------
    /** The main menu's button reads "Manage Bids" (recorded), "View Bids" or "Your Bids". */
    static final String BIDS = "bids";
    /** The Bids button opens nothing when nothing was bid on: after this long the cycle moves on. */
    static final long BIDS_NO_ANSWER_MS = 1_500L;
    /** "You claimed X from Y's auction!", "You claimed X back from your expired auction!", "You collected N coins from selling ...". */
    static final Pattern CLAIMED_LINE = Pattern.compile(
            "^You (?:claimed .{1,80} (?:from .{1,40}'s auction|back from your expired auction)|collected [\\d,]{1,15} coins from selling .{1,120} in an auction)!$");
    static final String MANAGE = "manage auctions";
    static final String CREATE = "create auction";
    static final String CLAIM_ALL = "claim all";
    static final String COLLECT = "collect auction";
    static final String SWITCH_BIN = "switch to bin";
    static final String GO_BACK = "go back";
    /** The Create BIN Auction slots: the item, the create button, the price. */
    static final int ITEM_SLOT = 13;
    static final int CREATE_SLOT = 29;
    static final int PRICE_SLOT = 31;

    /** "Status: Sold!", "Status: Expired!", "Status: Ended!" on a bid page. Anchored, on stripped lore. */
    static final Pattern CLAIMABLE_LORE = Pattern.compile("^Status: (Sold|Expired|Ended)!?$", Pattern.CASE_INSENSITIVE);
    /** A price on the Create BIN Auction page: the "Item price: N coins", the "Buy it now: N coins". */
    static final Pattern PRICE_TEXT = Pattern.compile("^(?:Item price|Buy it now|Price|Starting bid|BIN price)\\s*:\\s*([\\d,]{1,15}) coins?$",
            Pattern.CASE_INSENSITIVE);
    /** "[Auction] Name bought Item for 1,000 coins CLICK" - someone bought his listing: coins to claim. Anchored, bounded. */
    static final String CUSTOM_DURATION = "custom duration";
    /** "Duration: 6 Hours", "Auction duration: 14 Days" on Create BIN Auction. */
    static final Pattern DURATION_TEXT = Pattern.compile("^(?:Auction )?duration:\\s*(\\d{1,3}) (Hour|Day)s?$",
            Pattern.CASE_INSENSITIVE);
    static final Pattern SOLD_LINE = Pattern.compile("^\\[Auction] [A-Za-z0-9_]{1,16} bought (.{1,80}) for ([\\d,]{1,15}) coins CLICK$");

    static final long STEP_TIMEOUT_MS = 6_000L;
    static final long SETTLE_MS = 250L;
    static final long CYCLE_COOLDOWN_MS = 60_000L;
    static final int MAX_FAILS_IN_A_ROW = 3;
    static final int MAX_CLAIM_CLICKS = 30;
    /** Your Bids is looked at this long after Auto Relist comes on, then this often, hint or not. */
    static final long FIRST_BIDS_CHECK_MS = 20_000L;
    static final long BIDS_CHECK_MS = 600_000L;
    /** A timed look waits this long after his last screen: due during a harp song, it opened the Auction House before the next one. */
    static final long AFTER_SCREEN_MS = 5_000L;
    private static long screenSeenAtMs;
    /** Hypixel refuses every command in a server's first 4 s: none is sent until this long after a world change. */
    static final long AFTER_WORLD_MS = 5_000L;

    private static long worldAtMs;
    /** Its last /ah has brought no page up yet: it is never sent twice, the step timeout ends the cycle. */
    private static boolean awaitPage;
    /** No page of this cycle was open since its last click: a menu that comes up now may be the player's own. */
    private static boolean menuClosed;
    private static State state = State.IDLE;
    private static Phase phase = Phase.BIDS;
    /** key -> plain name: the items it is to relist (bought flips, expired listings claimed back). */
    private static final Map<String, String> TO_LIST = new LinkedHashMap<>();
    /** key -> listings still owed: two buys of one item are two listings. */
    private static final Map<String, Integer> OWED = new java.util.HashMap<>();
    /** key -> Skyblock uuids of the copies to list ("" = one of unknown uuid, any copy goes): never his own of that key. */
    private static final Map<String, java.util.Set<String>> COPIES = new java.util.HashMap<>();
    /** Plain name -> flip, of the flips the flipper announced: one bought by hand off its chat line is relisted too. */
    private static final Map<String, AhFlipPricing.Flip> OFFERED = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, AhFlipPricing.Flip> eldest) {
                    return size() > 256;
                }
            });
    /** key -> {coins paid for one, when it was first held at that floor (0: not yet), when bought}: a bought flip is
     *  relisted at or above what it cost until it has sat there {@link #cutLossHours}. Kept 30 days, at most 300. */
    private static final Map<String, long[]> PAID = new java.util.HashMap<>();
    private static final java.nio.file.Path OWED_FILE = com.killer560.hub.util.ModPaths.config("killer560smod-ahflip-relist-owed.json");
    /** The account whose owed relists are in memory (null: not read yet). */
    private static String loadedFor;
    /** Hypixel's claim lines this cycle: Claim All is one click for many items. */
    private static final java.util.concurrent.atomic.AtomicInteger CLAIM_LINES = new java.util.concurrent.atomic.AtomicInteger();
    private static boolean bidsClicked;
    private static boolean requested;
    private static volatile boolean claimHint;
    /** The buying macro bought something no cycle has looked for in Your Bids yet (claimed even with Auto Relist off). */
    private static volatile boolean boughtUnclaimed;
    /** This cycle only empties Your Bids: Auto Relist is off and the buying macro bought. */
    private static boolean claimOnly;
    /** A timed look with nothing known to do: no chat, and a failure does not count toward the halt. */
    private static boolean quiet;
    private static boolean wasRelist;
    private static long nextBidsCheckAtMs = Long.MAX_VALUE;
    private static boolean timedCheckOff;
    /** Your Bids entries opened this cycle that had nothing to collect ("slot:name"), so none is opened twice. */
    private static final java.util.Set<String> TRIED = new java.util.HashSet<>();
    private static boolean collecting;
    private static volatile String startedLine;
    private static long nextActionAtMs;
    private static long nextCycleAtMs;
    private static long progressAtMs;
    private static int seenContainer = Integer.MIN_VALUE;
    private static String seenSignature = "";
    private static long seenSinceMs;
    private static String loggedPage = "";
    private static int clickedContainer = Integer.MIN_VALUE;
    private static String clickedSignature = "";
    private static long clickedAtMs;
    private static int reopens;
    private static int claimClicks;
    private static boolean expectSign;
    private static boolean signTyped;
    /** The open sign asks for the duration in hours, not the price; and the hours were typed for this item. */
    private static boolean signIsDuration;
    private static boolean durationTyped;
    private static boolean awaitStarted;
    private static String currentKey;
    private static String currentName = "";
    private static int currentCount;
    private static String currentUuid;
    private static long currentPrice;
    private static int listedThisCycle;
    private static int claimedThisCycle;
    private static int listedTotal;
    private static int claimedTotal;
    private static int failsInARow;
    private static boolean halted;
    private static String lastReason = "";

    private AhRelistMacro() {
    }

    static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientTickEvents.START_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.start("AhRelistMacro.tick",
                AhRelistMacro::tick));
        com.killer560.hub.macrostop.MacroStop.onEmergency(() -> {
            requested = false;
            claimHint = false;
        });
        com.killer560.hub.macrostop.MacroStop.register("AH Relist", com.killer560.hub.macrostop.MacroStop.Kind.CLICK,
                AhRelistMacro::isRunning, why -> stopByUser("you pressed " + why));
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            worldAtMs = System.currentTimeMillis();
            if (state != State.IDLE) {
                end("the world changed", false);
            }
        });
        com.killer560.hub.shared.SharedRecords.onAccountChange(AhUnsold::refresh);
        com.killer560.hub.util.ChatObserver.subscribe(message -> {
            String line = com.killer560.hub.util.ChatObserver.strip(message).trim();
            if (AhUnsold.COLLECTED_LINE.matcher(line) instanceof Matcher got && got.matches()) {
                AhUnsold.collected(got.group(1));
            }
            if (AhPriceCopier.STARTED_LINE.matcher(line).matches()) {
                startedLine = line;
            } else if (SOLD_LINE.matcher(line) instanceof Matcher sold && sold.matches()) {
                claimHint = true;
                com.killer560.hub.fliphub.FlipHub.ahSold(Long.parseLong(sold.group(2).replace(",", "")));
                AhUnsold.sold(sold.group(1));
            } else if (state != State.IDLE && CLAIMED_LINE.matcher(line).matches()) {
                CLAIM_LINES.incrementAndGet();
            } else if (!AhFlipMacro.isBusy()) { // the macro notes its own buy
                Matcher m = AhFlipMacro.PURCHASED_LINE.matcher(line);
                AhFlipPricing.Flip f = m.matches() ? OFFERED.get(m.group(1)) : null;
                if (f != null) {
                    Minecraft.getInstance().execute(() -> {
                        AhPriceCopier.remember(f.key(), f.sellEach());
                        noteBought(f.key(), f.name(), f.itemUuid(), f.price() / Math.max(1, f.count()));
                        com.killer560.hub.fliphub.FlipSpeed.started(com.killer560.hub.fliphub.FlipHub.Side.AH, f.key(), f.name());
                    });
                }
            }
        });
    }

    public static boolean isRunning() {
        return state != State.IDLE;
    }

    /** In a server's first seconds, where Hypixel answers any command with "You may only use this command after 4s". */
    public static boolean justJoined(long now) {
        return now - worldAtMs < AFTER_WORLD_MS;
    }

    /** The buying macro bought {@code key}: claim it from View Bids and relist it (AhFlipMacro calls this). */
    static void noteBought(String key, String name, String itemUuid) {
        noteBought(key, name, itemUuid, -1);
    }

    /** As {@link #noteBought(String, String, String)}, bought for {@code paidEach} coins an item (-1: unknown, no floor). */
    static void noteBought(String key, String name, String itemUuid, long paidEach) {
        if (key == null || key.isEmpty()) {
            return;
        }
        TO_LIST.put(key, name == null ? key : name);
        OWED.merge(key, 1, Integer::sum);
        noteCopy(key, itemUuid);
        if (name != null) {
            OFFERED.remove(name); // noted once: a late purchase line for it is not a second buy
        }
        AhUnsold.bought(key, name == null ? key : name);
        if (paidEach > 0) {
            long[] was = PAID.get(key);
            PAID.put(key, new long[]{was == null ? paidEach : Math.max(was[0], paidEach), was == null ? 0 : was[1],
                    System.currentTimeMillis()});
        }
        claimHint = true;
        boughtUnclaimed = true;
        save();
    }

    /** Hours a bought flip is held at what it cost before it may go under it: Max Hold Time, else three days. */
    static double cutLossHours() {
        int h = com.killer560.hub.fliphub.FlipHubConfig.getInstance().cutLossHours();
        return h > 0 ? h : 72;
    }

    /** The lowest price {@code count} of a bought flip lists at: its sale nets at least what it cost (-1: no floor). */
    static long floorPrice(String key, int count) {
        long[] p = PAID.get(key);
        if (p == null) {
            return -1;
        }
        long cost = p[0] * Math.max(1, count);
        long price = cost;
        while (AhFlipPricing.netOfSale(price) < cost && price < cost * 2) {
            price += Math.max(1, (cost - AhFlipPricing.netOfSale(price)));
        }
        return price;
    }

    /**
     * The price for {@code count} of {@code key} given the market's {@code market}: never under what it cost until it
     * has been listed at that floor for {@link #cutLossHours}, then the market's (a chat line names the loss).
     */
    static long priceWithFloor(String key, String name, int count, long market, long now) {
        long floor = floorPrice(key, count);
        if (floor <= 0 || market >= floor) {
            return market;
        }
        long[] p = PAID.get(key);
        if (p[1] > 0 && now - p[1] >= cutLossHours() * 3_600_000L) {
            ModChat.send(CHAT, ModChat.bad("Relisting " + name + " below cost: "), ModChat.text(String.format(Locale.US,
                    "%s against %s paid; it sat %s at cost without selling.", DungeonChestValuer.formatCoins(market),
                    DungeonChestValuer.formatCoins(p[0] * Math.max(1, count)),
                    com.killer560.hub.fliphub.FlipSpeed.hoursText((now - p[1]) / 3_600_000.0))));
            return market;
        }
        if (p[1] == 0) {
            p[1] = now;
            save();
        }
        ModChat.log(CHAT, ModChat.dim("Holding " + name + " at what it cost: " + DungeonChestValuer.formatCoins(floor)
                + " (the lowest BIN less the undercut is " + DungeonChestValuer.formatCoins(market) + ")."));
        return floor;
    }

    /** Reads this account's owed relists once (a restart between a buy and its listing keeps them). */
    private static void loadOwed(Minecraft client) {
        String uuid = client.player == null ? null : client.player.getUUID().toString();
        if (uuid == null || uuid.equals(loadedFor)) {
            return;
        }
        loadedFor = uuid;
        TO_LIST.clear();
        OWED.clear();
        COPIES.clear();
        PAID.clear();
        if (!java.nio.file.Files.isRegularFile(OWED_FILE)) {
            return;
        }
        try {
            com.google.gson.JsonObject root = com.killer560.hub.util.ConfigJson.read(OWED_FILE);
            com.google.gson.JsonObject items = root == null || !uuid.equals(com.killer560.hub.util.ConfigJson.getString(root,
                    "uuid", "")) ? null : com.killer560.hub.util.ConfigJson.getObject(root, "items");
            if (items == null) {
                return;
            }
            for (Map.Entry<String, com.google.gson.JsonElement> e : items.entrySet()) {
                com.google.gson.JsonArray a = e.getValue().getAsJsonArray();
                String key = e.getKey();
                TO_LIST.put(key, a.get(0).getAsString());
                OWED.put(key, a.get(1).getAsInt());
                java.util.Set<String> copies = new java.util.HashSet<>();
                a.get(2).getAsJsonArray().forEach(u -> copies.add(u.getAsString()));
                COPIES.put(key, copies);
            }
            com.google.gson.JsonObject paid = com.killer560.hub.util.ConfigJson.getObject(root, "paid");
            if (paid != null) {
                for (Map.Entry<String, com.google.gson.JsonElement> e : paid.entrySet()) {
                    com.google.gson.JsonArray a = e.getValue().getAsJsonArray();
                    PAID.put(e.getKey(), new long[]{a.get(0).getAsLong(), a.get(1).getAsLong(), a.get(2).getAsLong()});
                }
            }
            boughtUnclaimed = root.has("unclaimed") && root.get("unclaimed").getAsBoolean();
            claimHint |= boughtUnclaimed;
        } catch (Exception e) {
            LOGGER.warn("[AhRelist] Couldn't read {}: {}", OWED_FILE.getFileName(), e.toString());
        }
    }

    /** Writes the owed relists for the account (off-thread). */
    private static void save() {
        if (loadedFor == null) {
            return;
        }
        long now = System.currentTimeMillis();
        PAID.values().removeIf(p -> now - p[2] > 30 * 86_400_000L);
        while (PAID.size() > 300) {
            PAID.entrySet().stream().min(java.util.Comparator.comparingLong(e -> e.getValue()[2]))
                    .ifPresent(e -> PAID.remove(e.getKey()));
        }
        com.google.gson.JsonObject paid = new com.google.gson.JsonObject();
        PAID.forEach((key, p) -> {
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            a.add(p[0]);
            a.add(p[1]);
            a.add(p[2]);
            paid.add(key, a);
        });
        com.google.gson.JsonObject items = new com.google.gson.JsonObject();
        TO_LIST.forEach((key, name) -> {
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            a.add(name);
            a.add(OWED.getOrDefault(key, 1));
            com.google.gson.JsonArray copies = new com.google.gson.JsonArray();
            COPIES.getOrDefault(key, java.util.Set.of()).forEach(copies::add);
            a.add(copies);
            items.add(key, a);
        });
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        root.addProperty("uuid", loadedFor);
        root.addProperty("unclaimed", boughtUnclaimed);
        root.add("items", items);
        root.add("paid", paid);
        com.killer560.hub.shared.SharedWriter.writeFile(OWED_FILE, root.toString());
    }

    /** A flip the flipper announced (AhFlipper calls this). */
    static void noteOffered(AhFlipPricing.Flip flip) {
        OFFERED.put(flip.name(), flip);
    }

    private static void noteCopy(String key, String itemUuid) {
        COPIES.computeIfAbsent(key, k -> new java.util.HashSet<>()).add(itemUuid == null || itemUuid.isBlank() ? "" : itemUuid);
    }

    /** True when {@code s} (of {@code key}) is a copy to list: its uuid is one recorded for the key, or none is known. */
    private static boolean isCopyToList(ItemStack s, String key) {
        if (!TO_LIST.containsKey(key)) {
            return false;
        }
        java.util.Set<String> want = COPIES.get(key);
        String u = com.killer560.hub.itemprotect.ItemProtect.itemUuid(s);
        return want == null || want.contains("") || u == null || u.isBlank() || want.contains(u);
    }

    private static int owed() {
        int n = 0;
        for (int v : OWED.values()) {
            n += v;
        }
        return Math.max(n, TO_LIST.size());
    }

    /** Relist Now: one cycle as soon as nothing else is open, cooldown and halt aside. */
    public static void requestNow() {
        com.killer560.hub.macrostop.MacroStop.release("Relist Now was pressed"); // his press or his phone's confirm
        requested = true;
        com.killer560.hub.fliphub.FlipHub.ask(com.killer560.hub.fliphub.FlipHub.Side.AH);
        halted = false;
        failsInARow = 0;
        nextCycleAtMs = 0L;
    }

    private static void tick(Minecraft client) {
        loadOwed(client);
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        boolean relist = cfg.isRelistActive();
        // Auto Relist off: the buying macro's own purchase is still claimed from Your Bids, and nothing else is touched.
        boolean claims = !relist && boughtUnclaimed && cfg.isFlipperEnabled();
        if (!relist && !claims || client.player == null || state != State.IDLE && !relist && !claimOnly) {
            if (state != State.IDLE) {
                end("Auto Relist was turned off", false);
            }
            if (!relist) {
                halted = false;
                failsInARow = 0;
                requested = false;
                wasRelist = false;
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (relist && !wasRelist) {
            wasRelist = true;
            nextBidsCheckAtMs = timedCheckOff ? Long.MAX_VALUE : now + FIRST_BIDS_CHECK_MS;
        }
        Screen screen = McCompat.screen(client);
        if (screen != null) {
            screenSeenAtMs = now;
        }
        if (state != State.IDLE) {
            com.killer560.hub.bazaarflip.BazaarFlipFeature.lendMenus(); // Bazaar Flip starts no step under this cycle
            menuClosed |= screen == null; // seen inside the pace too: a clicked page can close at once
        }
        if (now < nextActionAtMs) {
            return;
        }
        if (state == State.IDLE) {
            maybeStart(client, screen, now, relist);
            return;
        }
        if (menuClosed && !awaitStarted && !ownPage(screen)
                && (screen instanceof AbstractContainerScreen<?> || screen instanceof AbstractSignEditScreen)) {
            leave(screen); // before the settle and the timeout: a harp never settles
            return;
        }
        if (now - progressAtMs > STEP_TIMEOUT_MS) {
            fail(client, "nothing happened for " + STEP_TIMEOUT_MS / 1000 + " s"
                    + (screen instanceof AbstractContainerScreen<?> c ? " on " + BazaarFlipMenus.describe(c) : ""));
            return;
        }
        if (awaitStarted) {
            String line = startedLine;
            if (line != null) {
                startedLine = null;
                onListed(client, line, now);
            }
            return;
        }
        if (screen instanceof AbstractSignEditScreen sign) {
            if (!expectSign) {
                fail(client, "a sign opened that it did not ask for: "
                        + Arrays.toString(((SignEditScreenAccessor) sign).killer560smod$getMessages()));
                return;
            }
            fillSign(sign, now);
            return;
        }
        if (screen instanceof AbstractContainerScreen<?> c) {
            awaitPage = false;
            int id = c.getMenu().containerId;
            String sig = BazaarFlipMenus.signature(c.getMenu());
            if (id == clickedContainer && sig.equals(clickedSignature)) {
                if (!bidsClicked || now - clickedAtMs < BIDS_NO_ANSWER_MS) {
                    return; // the page just clicked, unchanged: the server has not answered yet
                }
                clickedContainer = Integer.MIN_VALUE; // onMain moves on
            }
            if (!settled(c, sig, now)) {
                return;
            }
            onPage(client, c, now);
            return;
        }
        if (screen == null) {
            if (now - clickedAtMs < 1_500L) {
                return; // between pages
            }
            reopen(client, now);
        }
        // Another screen (chat, the pause menu): wait; Escape already stopped it through MacroStop.
    }

    private static void maybeStart(Minecraft client, Screen screen, long now, boolean relist) {
        if (com.killer560.hub.macrostop.MacroStop.emergencyHeld()) {
            return; // starting would read as his own start and end the hold
        }
        if (halted || screen != null || justJoined(now) || com.killer560.hub.secrets.DungeonState.isInDungeon() || AhFlipMacro.isBusy()
                || !requested && now < nextCycleAtMs) {
            return;
        }
        boolean known = requested || claimHint || !relist || anyToListInInventory(client);
        if (!known && (now < nextBidsCheckAtMs || now - screenSeenAtMs < AFTER_SCREEN_MS) || com.killer560.hub.macrostop.MacroStop.otherRunning("AH Relist", "Bazaar Flip")) {
            return;
        }
        if (BoosterCookie.holds(CHAT, "ah", requested)) {
            requested = false; // Relist Now was answered in chat
            nextCycleAtMs = now + CYCLE_COOLDOWN_MS; // asked again a minute on: what it knows to do is kept
            return;
        }
        if (!com.killer560.hub.bazaarflip.BazaarFlipFeature.lendMenus()) { // asked only when a cycle would start
            com.killer560.hub.fliphub.FlipHub.ask(com.killer560.hub.fliphub.FlipHub.Side.AH); // still wants its turn
            return;
        }
        if (!com.killer560.hub.fliphub.FlipHub.myTurn(com.killer560.hub.fliphub.FlipHub.Side.AH)) {
            return; // Priority: Bazaar, and it is sending a command now
        }
        claimOnly = !relist;
        quiet = !known;
        TRIED.clear();
        collecting = false;
        state = State.RUNNING;
        phase = Phase.BIDS;
        reopens = 0;
        claimClicks = 0;
        listedThisCycle = 0;
        claimedThisCycle = 0;
        CLAIM_LINES.set(0);
        bidsClicked = false;
        currentKey = null;
        expectSign = false;
        signTyped = false;
        signIsDuration = false;
        durationTyped = false;
        awaitStarted = false;
        startedLine = null;
        clickedContainer = Integer.MIN_VALUE;
        clickedSignature = "";
        loggedPage = "";
        progressAtMs = now;
        awaitPage = false;
        menuClosed = true;
        boolean byHand = requested;
        requested = false;
        claimHint = false;
        LOGGER.info("[AhRelist] cycle start ({}), to relist: {}", byHand ? "Relist Now" : claimOnly ? "claim the purchase from Your Bids"
                : quiet ? "timed look at Your Bids" : "auto", OWED);
        if (claimOnly || quiet) {
            ModChat.log(CHAT, ModChat.text(claimOnly ? "Claiming the purchase from Your Bids." : "Checking Your Bids."));
        } else {
            ModChat.send(CHAT, ModChat.text("Claiming and relisting"),
                    ModChat.dim(TO_LIST.isEmpty() ? "." : " (" + owed() + " to relist)."));
        }
        reopen(client, now);
    }

    private static boolean anyToListInInventory(Minecraft client) {
        if (TO_LIST.isEmpty() || client.player == null) {
            return false;
        }
        var inv = client.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && TO_LIST.containsKey(AhItemKey.of(s, BazaarFlipMenus.nameOf(s)))) {
                return true;
            }
        }
        return false;
    }

    private static void reopen(Minecraft client, long now) {
        if (BoosterCookie.holds(CHAT, "ah", false)) { // it ran out, or Hypixel refused the last /ah
            putOff("no Cookie Buff");
            return;
        }
        if (awaitPage) {
            return;
        }
        int cap = 6 + 3 * Math.max(1, owed()) + claimClicks;
        if (reopens >= cap) {
            fail(client, "the Auction House was opened " + reopens + " times without finishing");
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.AH_RELIST_CMD)) {
            return; // retried next tick
        }
        if (!ServerCommands.toServer("ah")) {
            fail(client, "couldn't send /ah");
            return;
        }
        reopens++;
        awaitPage = true;
        clickedAtMs = now;
        progressAtMs = now;
        pace(now);
        LOGGER.info("[AhRelist] /ah ({}), phase {}", reopens, phase);
    }

    /** One of the Auction House's menus, by its title. */
    public static boolean auctionPage(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?> c)) {
            return false;
        }
        String t = BazaarFlipMenus.titleOf(c).toLowerCase(Locale.ROOT);
        return t.contains("auction") || t.contains(BIDS) || t.startsWith("confirm");
    }

    /** A page this cycle may have opened: /ah's own, then any page of the Auction House or the sign it asked for. */
    private static boolean ownPage(Screen screen) {
        if (screen instanceof AbstractSignEditScreen) {
            return expectSign;
        }
        return auctionPage(screen) && (!awaitPage || BazaarFlipMenus.titleOf((AbstractContainerScreen<?>) screen)
                .toLowerCase(Locale.ROOT).endsWith("auction house"));
    }

    /** A menu of the player's own (a harp, an NPC, a flip he clicked) came up: it is neither clicked nor closed. */
    private static void leave(Screen screen) {
        LOGGER.info("[AhRelist] \"{}\" is no page of this cycle: left alone", screen.getTitle().getString());
        putOff("another menu opened");
    }

    /** Ends a cycle that cannot go on now; what it knew to do is tried again after the cooldown. */
    private static void putOff(String why) {
        LOGGER.info("[AhRelist] cycle put off in phase {}: {}", phase, why);
        if (!quiet && !claimOnly) { // its start was said in chat
            claimHint = true;
            ModChat.send(CHAT, ModChat.text("Stopped (" + why + "). "), ModChat.dim("It tries again later."));
        }
        end(why, false);
    }

    private static void onPage(Minecraft client, AbstractContainerScreen<?> c, long now) {
        String title = BazaarFlipMenus.titleOf(c);
        String t = title.toLowerCase(Locale.ROOT);
        String page = BazaarFlipMenus.describe(c);
        if (!page.equals(loggedPage)) {
            loggedPage = page;
            LOGGER.info("[AhRelist] phase {} on {}", phase, page);
        }
        boolean collected = collecting;
        collecting = false;
        if (t.endsWith("auction house")) {
            onMain(client, c, now);
        } else if (t.contains("bids")) {
            onBids(client, c, now);
        } else if (t.equals(MANAGE)) {
            onManage(client, c, now);
        } else if (t.endsWith("auction view")) {
            onView(client, c, now);
        } else if (t.equals("create bin auction")) {
            onCreateBin(client, c, now);
        } else if (t.equals("auction duration")) {
            onDuration(client, c, now);
        } else if (t.startsWith(CREATE)) {
            int s = find(c, SWITCH_BIN);
            if (s < 0) {
                fail(client, "no \"Switch to BIN\" on " + page);
                return;
            }
            click(client, c, s, "Switch to BIN", now);
        } else if (t.startsWith("confirm") && collected && currentKey == null) {
            int s = find(c, "confirm"); // Collect Auction asked to be confirmed
            if (s < 0) {
                fail(client, "no Confirm on " + page);
                return;
            }
            collecting = !click(client, c, s, "Confirm (collect)", now);
        } else if (t.startsWith("confirm") && t.contains("auction")) {
            onConfirm(client, c, now);
        } else if (menuClosed) {
            leave(c);
        } else {
            fail(client, "an unexpected menu opened: " + page);
        }
    }

    private static void onMain(Minecraft client, AbstractContainerScreen<?> c, long now) {
        if (phase == Phase.BIDS) {
            int s = find(c, BIDS);
            if (s >= 0 && !bidsClicked) {
                bidsClicked = click(client, c, s, BazaarFlipMenus.nameOf(c.getMenu().slots.get(s).getItem()), now);
                return;
            }
            if (s >= 0 && now - clickedAtMs < BIDS_NO_ANSWER_MS) {
                return; // the server puts the clicked button back before it opens Your Bids
            }
            LOGGER.info("[AhRelist] {} on the Auction House menu: nothing bid on", s >= 0 ? "the Bids button opened nothing" : "no Bids button");
            progressAtMs = now;
            phase = Phase.OWN;
        }
        if (claimOnly) {
            finish(client, now);
            return;
        }
        if (phase == Phase.OWN) {
            int s = find(c, MANAGE);
            if (s >= 0) {
                click(client, c, s, "Manage Auctions", now);
                return;
            }
            LOGGER.info("[AhRelist] no Manage Auctions on the Auction House menu: no listings");
            phase = Phase.LIST;
        }
        if (!anyToListInMenu(c)) {
            finish(client, now);
            return;
        }
        int s = find(c, CREATE);
        if (s < 0) {
            s = find(c, MANAGE);
        }
        if (s < 0) {
            fail(client, "no Create Auction or Manage Auctions on " + BazaarFlipMenus.describe(c));
            return;
        }
        click(client, c, s, BazaarFlipMenus.nameOf(c.getMenu().slots.get(s).getItem()), now);
    }

    private static void onBids(Minecraft client, AbstractContainerScreen<?> c, long now) {
        bidsClicked = false;
        if (phase == Phase.BIDS && claimClicks < MAX_CLAIM_CLICKS) {
            if (claim(client, c, now)) {
                return;
            }
        }
        phase = phase == Phase.BIDS ? Phase.OWN : phase;
        if (claimOnly) {
            finish(client, now);
            return;
        }
        back(client, c, now);
    }

    private static void onManage(Minecraft client, AbstractContainerScreen<?> c, long now) {
        if (claimOnly) {
            finish(client, now);
            return;
        }
        if (phase == Phase.BIDS) {
            phase = Phase.OWN;
        }
        if (phase == Phase.OWN && claimClicks < MAX_CLAIM_CLICKS) {
            if (claim(client, c, now)) {
                return;
            }
        }
        phase = Phase.LIST;
        if (!anyToListInMenu(c)) {
            finish(client, now);
            return;
        }
        int s = find(c, CREATE);
        if (s < 0) {
            fail(client, "no Create Auction on " + BazaarFlipMenus.describe(c));
            return;
        }
        click(client, c, s, "Create Auction", now);
    }

    /** Claim All, or the first claimable listing. False when there is nothing to claim here. */
    private static boolean claim(Minecraft client, AbstractContainerScreen<?> c, long now) {
        int all = find(c, CLAIM_ALL);
        Slot first = null;
        // Per page read, not added up: the page is read again after every claim click.
        Map<String, Integer> expiredHere = new java.util.HashMap<>();
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            ItemStack s = slot.getItem();
            if (s.isEmpty() || BazaarFlipMenus.nameOf(s).toLowerCase(Locale.ROOT).contains(CLAIM_ALL)) {
                continue;
            }
            if (phase == Phase.BIDS && TRIED.contains(slot.index + ":" + BazaarFlipMenus.nameOf(s))) {
                continue;
            }
            String status = claimStatus(s);
            if (status == null && phase == Phase.BIDS && wonBid(s)) {
                status = "won";
            }
            if (status == null) {
                continue;
            }
            if (status.equalsIgnoreCase("expired") && phase == Phase.OWN) {
                // Back to the inventory, then relisted at the CURRENT price: the old one did not sell.
                String name = BazaarFlipMenus.nameOf(s);
                String key = AhItemKey.of(s, name);
                if (!key.isEmpty() && !AhItemKey.isPet(key)) {
                    if (TO_LIST.put(key, name) == null) {
                        com.killer560.hub.fliphub.FlipSpeed.struggled(com.killer560.hub.fliphub.FlipHub.Side.AH, key);
                    }
                    expiredHere.merge(key, 1, Integer::sum);
                    noteCopy(key, com.killer560.hub.itemprotect.ItemProtect.itemUuid(s));
                    AhPriceCopier.forget(key);
                    LOGGER.info("[AhRelist] expired listing {} ({}) will be relisted at the lowest BIN", name, key);
                }
            }
            if (first == null) {
                first = slot;
            }
        }
        expiredHere.forEach((k, n) -> OWED.merge(k, n, Math::max));
        if (!expiredHere.isEmpty()) {
            save();
        }
        if (all >= 0) {
            if (click(client, c, all, "Claim All", now)) {
                claimClicks++;
                claimedThisCycle++;
                if (phase == Phase.BIDS) {
                    phase = Phase.OWN; // Claim All took every won bid: Your Bids is not opened again
                }
            }
            return true;
        }
        if (first != null) {
            String name = BazaarFlipMenus.nameOf(first.getItem()); // read first: the click's prediction empties the slot
            if (click(client, c, first.index, "claim " + name, now)) {
                claimClicks++;
                if (phase == Phase.BIDS) {
                    TRIED.add(first.index + ":" + name);
                }
            }
            return true;
        }
        return false;
    }

    /** A Your Bids entry to collect whatever its status line reads: a flip the macro bought, or lore that says ended / claim / collect. */
    static boolean wonBid(ItemStack stack) {
        if (TO_LIST.containsKey(AhItemKey.of(stack, BazaarFlipMenus.nameOf(stack)))) {
            return true;
        }
        for (String line : DungeonChestValuer.cleanLore(stack)) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("ended!") || l.contains("claim") || l.contains("collect")) {
                return true;
            }
        }
        return false;
    }

    /** "Sold", "Expired", "Ended" from a listing's lore, or null. */
    static String claimStatus(ItemStack stack) {
        for (String line : DungeonChestValuer.cleanLore(stack)) {
            Matcher m = CLAIMABLE_LORE.matcher(line.trim());
            if (m.matches()) {
                return m.group(1);
            }
        }
        return null;
    }

    private static void onView(Minecraft client, AbstractContainerScreen<?> c, long now) {
        int s = BazaarFlipMenus.findMenuSlot(c.getMenu(), COLLECT, "collect", "claim");
        if (s < 0) {
            LOGGER.info("[AhRelist] nothing to collect on {}", BazaarFlipMenus.describe(c));
            back(client, c, now);
            return;
        }
        if (click(client, c, s, "Collect Auction", now)) {
            claimedThisCycle++;
            collecting = true;
            TRIED.clear(); // the page is rebuilt without it: a slot may now hold another flip of the same name
        }
    }

    private static void onCreateBin(Minecraft client, AbstractContainerScreen<?> c, long now) {
        phase = Phase.LIST;
        var slots = c.getMenu().slots;
        if (slots.size() <= Math.max(ITEM_SLOT, PRICE_SLOT)) {
            fail(client, "Create BIN Auction has only " + slots.size() + " slots");
            return;
        }
        ItemStack placed = slots.get(ITEM_SLOT).getItem();
        String placedKey = AhItemKey.of(placed, BazaarFlipMenus.nameOf(placed));
        if (placedKey.isEmpty()) {
            pickNext(client, c, now);
            return;
        }
        if (currentKey == null || !currentKey.equals(placedKey) || placed.getCount() != currentCount) {
            fail(client, "Create BIN Auction holds " + BazaarFlipMenus.nameOf(placed) + " x" + placed.getCount()
                    + ", not what it is listing (" + (currentKey == null ? "nothing" : currentName + " x" + currentCount) + ")");
            return;
        }
        int hours = AhFlipConfig.getInstance().getRelistHours();
        if (hours > 0 && durationShown(c) != hours) {
            int s = find(c, "duration");
            if (durationTyped || s < 0) {
                fail(client, (durationTyped ? "the duration is not " + hours + " hours after typing it"
                        : "no duration button") + " on " + BazaarFlipMenus.describe(c));
                return;
            }
            click(client, c, s, "Duration", now);
            return;
        }
        int priceSlot = priceButton(c);
        long shown = priceShown(c, priceSlot);
        if (shown == currentPrice) {
            int create = createButton(c);
            if (create < 0) {
                fail(client, "no Create BIN Auction button on " + BazaarFlipMenus.describe(c));
                return;
            }
            click(client, c, create, "Create BIN Auction at " + currentPrice, now);
            return;
        }
        if (signTyped) {
            fail(client, "the price reads " + shown + " after typing " + currentPrice + " (" + BazaarFlipMenus.describe(c) + ")");
            return;
        }
        if (priceSlot < 0) {
            fail(client, "no price button on " + BazaarFlipMenus.describe(c));
            return;
        }
        expectSign = true;
        click(client, c, priceSlot, "Set Price", now);
    }

    /** Auction Duration: Custom Duration's sign takes the hours (Hypixel shows 336 as 14 Days). */
    private static void onDuration(Minecraft client, AbstractContainerScreen<?> c, long now) {
        int s = find(c, CUSTOM_DURATION);
        if (durationTyped || currentKey == null) {
            back(client, c, now);
        } else if (s < 0) {
            fail(client, "no Custom Duration on " + BazaarFlipMenus.describe(c));
        } else if (click(client, c, s, "Custom Duration", now)) {
            expectSign = true;
            signIsDuration = true;
        }
    }

    /** Hours of the duration Create BIN Auction shows, or -1. */
    static int durationShown(AbstractContainerScreen<?> c) {
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            ItemStack stack = slot.getItem();
            if (slot.index == ITEM_SLOT || stack.isEmpty()) {
                continue;
            }
            Matcher m = DURATION_TEXT.matcher(BazaarFlipMenus.nameOf(stack).trim());
            for (java.util.Iterator<String> it = DungeonChestValuer.cleanLore(stack).iterator(); !m.matches() && it.hasNext();) {
                m = DURATION_TEXT.matcher(it.next().trim());
            }
            if (m.matches()) {
                return Integer.parseInt(m.group(1)) * (m.group(2).equalsIgnoreCase("Day") ? 24 : 1);
            }
        }
        return -1;
    }

    /** Clicks the next item to relist in his inventory into the item slot. */
    private static void pickNext(Minecraft client, AbstractContainerScreen<?> c, long now) {
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        for (Slot slot : BazaarFlipMenus.playerSlots(c.getMenu())) {
            ItemStack s = slot.getItem();
            if (s.isEmpty() || com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(s)) {
                continue;
            }
            String name = BazaarFlipMenus.nameOf(s);
            String key = AhItemKey.of(s, name);
            if (!isCopyToList(s, key)) {
                continue;
            }
            long price = AhPriceCopier.relistPrice(key, s.getCount(), cfg);
            if (price > 0) {
                price = priceWithFloor(key, name, s.getCount(), price, now);
            }
            if (price <= 0 || price < cfg.getMinSellPrice()) {
                TO_LIST.remove(key);
                OWED.remove(key);
                COPIES.remove(key);
                save();
                LOGGER.info("[AhRelist] not relisting {} ({}): price {}{}", name, key, price,
                        price <= 0 ? " unknown" : " is under Min Sell Price");
                ModChat.send(CHAT, ModChat.bad("Not relisting " + name + ": "), ModChat.text((price <= 0
                        ? "no lowest BIN known" : "under Min Sell Price") + " - it stays in your inventory."));
                continue;
            }
            currentKey = key;
            currentName = name;
            currentCount = s.getCount();
            currentUuid = com.killer560.hub.itemprotect.ItemProtect.itemUuid(s);
            currentPrice = price;
            signTyped = false;
            durationTyped = false;
            click(client, c, slot.index, "put up " + name + " x" + currentCount + " for " + price, now);
            return;
        }
        // Nothing (left) to list in the inventory.
        TO_LIST.keySet().removeIf(k -> !inMenuInventory(c, k));
        OWED.keySet().retainAll(TO_LIST.keySet());
        COPIES.keySet().retainAll(TO_LIST.keySet());
        save();
        finish(client, now);
    }

    private static boolean anyToListInMenu(AbstractContainerScreen<?> c) {
        for (String k : TO_LIST.keySet()) {
            if (inMenuInventory(c, k)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inMenuInventory(AbstractContainerScreen<?> c, String key) {
        for (Slot slot : BazaarFlipMenus.playerSlots(c.getMenu())) {
            ItemStack s = slot.getItem();
            if (!s.isEmpty() && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(s)
                    && key.equals(AhItemKey.of(s, BazaarFlipMenus.nameOf(s))) && isCopyToList(s, key)) {
                return true;
            }
        }
        return false;
    }

    /** The price button: a name about the price, else the slot 31. */
    static int priceButton(AbstractContainerScreen<?> c) {
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            if (slot.index == ITEM_SLOT) {
                continue;
            }
            String n = BazaarFlipMenus.nameOf(slot.getItem()).toLowerCase(Locale.ROOT);
            if (!n.contains("create") && (n.contains("set price") || n.contains("item price") || n.contains("buy it now")
                    || n.startsWith("price") || n.contains("starting bid"))) {
                return slot.index;
            }
        }
        var slots = c.getMenu().slots;
        return slots.size() > PRICE_SLOT && !slots.get(PRICE_SLOT).getItem().isEmpty() ? PRICE_SLOT : -1;
    }

    /** The price the page shows (the price button's name or lore first, then any slot's), or -1. */
    static long priceShown(AbstractContainerScreen<?> c, int priceSlot) {
        var slots = c.getMenu().slots;
        if (priceSlot >= 0) {
            long v = priceIn(slots.get(priceSlot).getItem());
            if (v >= 0) {
                return v;
            }
        }
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            if (slot.index != ITEM_SLOT) {
                long v = priceIn(slot.getItem());
                if (v >= 0) {
                    return v;
                }
            }
        }
        return -1;
    }

    private static long priceIn(ItemStack stack) {
        if (stack.isEmpty()) {
            return -1;
        }
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(BazaarFlipMenus.nameOf(stack));
        lines.addAll(DungeonChestValuer.cleanLore(stack));
        for (String line : lines) {
            Matcher m = PRICE_TEXT.matcher(line.trim());
            if (m.matches()) {
                try {
                    return Long.parseLong(m.group(1).replace(",", ""));
                } catch (NumberFormatException ignored) {
                    // bounded to 15 digits
                }
            }
        }
        return -1;
    }

    /** The create button: named "Create BIN Auction", else a create/confirm name, else the slot 29 if named so. */
    static int createButton(AbstractContainerScreen<?> c) {
        int fallback = -1;
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            if (slot.index == ITEM_SLOT) {
                continue;
            }
            String n = BazaarFlipMenus.nameOf(slot.getItem()).toLowerCase(Locale.ROOT);
            if (n.equals("create bin auction")) {
                return slot.index;
            }
            if (fallback < 0 && n.contains("create") && n.contains("auction")) {
                fallback = slot.index;
            }
        }
        if (fallback >= 0) {
            return fallback;
        }
        var slots = c.getMenu().slots;
        if (slots.size() > CREATE_SLOT) {
            String n = BazaarFlipMenus.nameOf(slots.get(CREATE_SLOT).getItem()).toLowerCase(Locale.ROOT);
            if (n.contains("create") || n.contains("confirm")) {
                return CREATE_SLOT;
            }
        }
        return -1;
    }

    private static void onConfirm(Minecraft client, AbstractContainerScreen<?> c, long now) {
        if (currentKey == null) {
            fail(client, "a confirm page opened with nothing being listed: " + BazaarFlipMenus.describe(c));
            return;
        }
        int s = -1;
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            if (BazaarFlipMenus.nameOf(slot.getItem()).equalsIgnoreCase("confirm")) {
                s = slot.index;
                break;
            }
        }
        if (s < 0) {
            s = find(c, "confirm");
        }
        if (s < 0) {
            fail(client, "no Confirm on " + BazaarFlipMenus.describe(c));
            return;
        }
        if (click(client, c, s, "Confirm (" + currentName + " for " + currentPrice + ")", now)) {
            startedLine = null;
            awaitStarted = true;
        }
    }

    private static void onListed(Minecraft client, String line, long now) {
        awaitStarted = false;
        listedThisCycle++;
        listedTotal++;
        java.util.Set<String> copies = COPIES.get(currentKey);
        if (copies != null && currentUuid != null) {
            copies.remove(currentUuid);
        }
        if (OWED.merge(currentKey, -1, Integer::sum) <= 0) {
            OWED.remove(currentKey);
            TO_LIST.remove(currentKey);
            COPIES.remove(currentKey);
            // Only after the last copy: a second buy of one flip is listed at the same price, not under the first.
            AhPriceCopier.remember(currentKey, Math.max(1, currentPrice / Math.max(1, currentCount)));
        }
        save();
        LOGGER.info("[AhRelist] listed {} x{} at {} ({})", currentName, currentCount, currentPrice, line);
        ModChat.log(CHAT, ModChat.text("Listed "), ModChat.value(currentName),
                ModChat.dim(" for " + DungeonChestValuer.formatCoins(currentPrice)));
        currentKey = null;
        signTyped = false;
        expectSign = false;
        progressAtMs = now;
        pace(now);
        // Hypixel closes the confirm page (or not): the next item starts from /ah again either way.
        if (client.player != null && ownPage(McCompat.screen(client))) {
            client.player.closeContainer();
        }
        clickedAtMs = now;
    }

    private static void fillSign(AbstractSignEditScreen sign, long now) {
        String[] lines = ((SignEditScreenAccessor) sign).killer560smod$getMessages();
        if (!lines[0].isEmpty()) {
            fail(Minecraft.getInstance(), "the price sign's first line already holds \"" + lines[0] + "\"");
            return;
        }
        Button done = null;
        for (GuiEventListener child : sign.children()) {
            if (child instanceof Button b && b.getMessage().getString().equals(CommonComponents.GUI_DONE.getString())) {
                done = b;
            }
        }
        if (done == null) {
            fail(Minecraft.getInstance(), "the price sign has no Done button");
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.AH_RELIST_CMD)) {
            return; // retried next tick
        }
        String text = signIsDuration ? Integer.toString(AhFlipConfig.getInstance().getRelistHours()) : Long.toString(currentPrice);
        for (int i = 0; i < text.length(); i++) {
            sign.charTyped(new CharacterEvent(text.charAt(i)));
        }
        String typed = ((SignEditScreenAccessor) sign).killer560smod$getMessages()[0];
        if (!text.equals(typed)) {
            // Never send a wrong price: end() empties the line before it closes the sign (closing sends its lines).
            fail(Minecraft.getInstance(), "typing " + text + " into the price sign left \"" + typed + "\"");
            return;
        }
        LOGGER.info("[AhRelist] typed {} into the {} sign {}", text, signIsDuration ? "duration" : "price", Arrays.toString(lines));
        done.onPress(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
        expectSign = false;
        if (signIsDuration) {
            durationTyped = true;
        } else {
            signTyped = true;
        }
        signIsDuration = false;
        clickedAtMs = now;
        progressAtMs = now;
        pace(now);
    }

    /** First menu slot whose name contains {@code needle}, ignoring case, or -1. */
    static int find(AbstractContainerScreen<?> c, String needle) {
        return BazaarFlipMenus.findMenuSlot(c.getMenu(), needle);
    }

    private static boolean click(Minecraft client, AbstractContainerScreen<?> c, int slot, String what, long now) {
        if (!ActionGate.tryAct(ActionGate.Actor.AH_RELIST_MENU, c)) {
            return false; // retried next tick
        }
        client.gameMode.handleContainerInput(c.getMenu().containerId, slot, 0, ContainerInput.PICKUP, client.player);
        LOGGER.info("[AhRelist] clicked {} (slot {}) on \"{}\"", what, slot, BazaarFlipMenus.titleOf(c));
        menuClosed = false;
        clickedContainer = c.getMenu().containerId;
        clickedSignature = BazaarFlipMenus.signature(c.getMenu());
        clickedAtMs = now;
        progressAtMs = now;
        pace(now);
        return true;
    }

    private static void back(Minecraft client, AbstractContainerScreen<?> c, long now) {
        int s = find(c, GO_BACK);
        if (s >= 0) {
            click(client, c, s, "Go Back", now);
            return;
        }
        if (client.player != null) {
            client.player.closeContainer();
        }
        clickedAtMs = now;
        progressAtMs = now;
        pace(now);
    }

    private static boolean settled(AbstractContainerScreen<?> c, String sig, long now) {
        if (c.getMenu().containerId != seenContainer || !sig.equals(seenSignature)) {
            seenContainer = c.getMenu().containerId;
            seenSignature = sig;
            seenSinceMs = now;
            return false;
        }
        return !sig.isEmpty() && now - seenSinceMs >= SETTLE_MS;
    }

    private static void pace(long now) {
        nextActionAtMs = now + ThreadLocalRandom.current().nextLong(250, 501);
    }

    private static void finish(Minecraft client, long now) {
        failsInARow = 0;
        claimedThisCycle = Math.max(claimedThisCycle, CLAIM_LINES.get());
        claimedTotal += claimedThisCycle;
        String why = "claimed " + claimedThisCycle + ", listed " + listedThisCycle;
        LOGGER.info("[AhRelist] cycle done: {}", why);
        boughtUnclaimed = false;
        save();
        if (claimOnly || quiet && claimedThisCycle + listedThisCycle == 0) {
            ModChat.log(CHAT, ModChat.good("Done: "), ModChat.text(why + "."));
        } else {
            ModChat.send(CHAT, ModChat.good("Done: "), ModChat.text(why + "."));
        }
        end(why, true);
    }

    private static void fail(Minecraft client, String why) {
        if (quiet && claimedThisCycle + listedThisCycle == 0) {
            LOGGER.info("[AhRelist] timed look at Your Bids ended in phase {}: {}", phase, why);
            end(why, true);
            return;
        }
        boughtUnclaimed &= !claimOnly; // one try a buy: Auto Relist off never loops on a menu it cannot read
        save();
        failsInARow++;
        LOGGER.info("[AhRelist] failed in phase {}: {} ({} in a row)", phase, why, failsInARow);
        ModChat.send(CHAT, ModChat.bad("Stopped: "), ModChat.text(why));
        end(why, true);
        if (failsInARow >= MAX_FAILS_IN_A_ROW) {
            halted = true;
            ModChat.send(CHAT, ModChat.text("Auto Relist halted after " + failsInARow + " failed cycles. "),
                    ModChat.dim("Press Relist Now, or switch it off and on, to try again."));
        }
    }

    private static void stopByUser(String why) {
        LOGGER.info("[AhRelist] stopped: {}", why);
        ModChat.send(CHAT, ModChat.text("Stopped (" + why + "). "), ModChat.dim("Press Relist Now to run it again."));
        halted = true;
        end(why, false);
    }

    /** {@code closeMenu} closes the cycle's own page only: a menu the player opened stays open whatever ended the cycle. */
    private static void end(String why, boolean closeMenu) {
        Minecraft client = Minecraft.getInstance();
        Screen screen = McCompat.screen(client);
        if (client.player != null && ownPage(screen)) {
            if (screen instanceof AbstractSignEditScreen sign) {
                // Never leave a typed price behind: the line is emptied, then the sign closed (which sends its lines).
                ((SignEditScreenAccessor) sign).killer560smod$getMessages()[0] = "";
                McCompat.setScreen(client, null);
            } else if (closeMenu) {
                client.player.closeContainer();
            }
        }
        lastReason = why;
        state = State.IDLE;
        currentKey = null;
        expectSign = false;
        signTyped = false;
        signIsDuration = false;
        awaitStarted = false;
        long now = System.currentTimeMillis();
        nextCycleAtMs = now + CYCLE_COOLDOWN_MS;
        if (nextBidsCheckAtMs != Long.MAX_VALUE) {
            nextBidsCheckAtMs = now + BIDS_CHECK_MS;
        }
    }

    /** listed total|claimed total|halted|state|phase|last reason. */
    public static String statusForTest() {
        return listedTotal + "|" + claimedTotal + "|" + halted + "|" + state + "|" + phase + "|" + lastReason;
    }

    /** Testkit: an item to relist, as if the macro had bought it. */
    public static void noteBoughtForTest(String key, String name) {
        noteBought(key, name, null);
    }

    /** Testkit: as {@link #noteBoughtForTest(String, String)}, of the copy with Skyblock uuid {@code itemUuid}. */
    public static void noteBoughtCopyForTest(String key, String name, String itemUuid) {
        noteBought(key, name, itemUuid);
    }

    /** Testkit: the timed look at Your Bids is due in {@code inMs} (resetForTest switches it off). */
    public static void bidsCheckForTest(long inMs) {
        timedCheckOff = false;
        nextBidsCheckAtMs = System.currentTimeMillis() + inMs;
    }

    /** Testkit: a flip the flipper announced. */
    public static void offeredForTest(String key, String name, long sellAt) {
        noteOffered(new AhFlipPricing.Flip(java.util.UUID.randomUUID(), key, name, 1, sellAt, sellAt, sellAt, 1, 1, 1, null));
    }

    public static void resetForTest() {
        OFFERED.clear();
        TO_LIST.clear();
        OWED.clear();
        COPIES.clear();
        PAID.clear();
        timedCheckOff = true;
        screenSeenAtMs = 0L;
        nextBidsCheckAtMs = Long.MAX_VALUE;
        boughtUnclaimed = false;
        requested = false;
        claimHint = false;
        halted = false;
        failsInARow = 0;
        listedTotal = 0;
        claimedTotal = 0;
        nextCycleAtMs = 0L;
        worldAtMs = 0L;
        lastReason = "";
        if (state != State.IDLE) {
            end("reset", true);
        }
        nextCycleAtMs = 0L;
        save();
    }

    /** Testkit: forget which account's owed relists are in memory, so the next tick reads the file again (a restart). */
    public static void reloadForTest() {
        loadedFor = null;
    }

    /** Testkit: as {@link #noteBoughtForTest(String, String)}, bought for {@code paid}, first listed at cost
     *  {@code floorSinceMs} (0: not yet). */
    public static void noteBoughtPaidForTest(String key, String name, long paid, long floorSinceMs) {
        noteBought(key, name, null, paid);
        PAID.get(key)[1] = floorSinceMs;
        save();
    }

    /** Testkit: owed relists, as "key=owed" joined by ",", in key order. */
    public static String owedForTest() {
        return new java.util.TreeMap<>(OWED).toString();
    }

}
