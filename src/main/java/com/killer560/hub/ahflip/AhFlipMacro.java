package com.killer560.hub.ahflip;

import com.killer560.hub.bazaarflip.BazaarFlipMenus;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The AH Flipper (cheat build only, off by default): buys each flip itself.
 *
 * <p>One flip at a time, only while no screen is open and outside a dungeon, so it never takes a menu out from under him:
 * {@code /viewauction <id>}, then "Buy Item Right Now" on Hypixel's "BIN Auction View", then the "Confirm Purchase" button on
 * "Confirm Purchase" (names matches them; the slots are found by name, never by number), and it waits for Hypixel's
 * "You purchased NAME for N coins!". A page it does not know, a missing button or a timeout
 * closes the menu and drops that flip. Every command and click goes through {@link ActionGate} on START_CLIENT_TICK, with a
 * random 250-500 ms between steps. The switch only arms it: it buys from Start (the card's button or the Start Key) until
 * Stop, Max Buys Per Session, three failed buys in a row, or AH Flipper is turned off. An item at Max Unsold Per
 * Item ({@link AhUnsold}) is passed over.
 *
 * <p>After a buy, the relist price is remembered for the AH Price Buttons, so putting the item up by hand offers it as Copy My Last Price, and the
 * item is handed to {@link AhRelistMacro} (Auto Relist, off by default), which claims it from View Bids and lists it.
 * Registered with {@link com.killer560.hub.macrostop.MacroStop} as a click macro: Escape or the Emergency Cancel Key ends
 * the buy in progress and stops buying until Start is pressed again.
 */
public final class AhFlipMacro {

    private static final Logger LOGGER = ModLog.get("killer560smod-ahflip");
    static final String CHAT = "AH Flipper";

    public static final String VIEW_TITLE = "BIN Auction View";
    public static final String CONFIRM_TITLE = "Confirm Purchase";
    public static final String BUY_BUTTON = "Buy Item Right Now";
    public static final String CONFIRM_BUTTON = "Confirm Purchase";
    /** "You purchased Travel Scroll to the Dwarven Forge for 450,000 coins!". Anchored; bounded. */
    public static final Pattern PURCHASED_LINE = Pattern.compile("^You purchased (.{1,80}) for ([\\d,]{1,15}) coins!$");
    /** Hypixel's answer to /viewauction for an auction already bought, canceled or claimed: no page opens. */
    public static final String GONE_LINE = "This auction wasn't found!";
    static final long STEP_TIMEOUT_MS = 5_000L;
    static final long SETTLE_MS = 250L;
    static final int MAX_FAILS_IN_A_ROW = 3;

    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]");

    private enum Step { IDLE, VIEW, CONFIRM, RESULT }

    private static final ArrayDeque<AhFlipper.Found> QUEUE = new ArrayDeque<>();
    private static Step step = Step.IDLE;
    private static AhFlipper.Found current;
    private static long stepSinceMs;
    private static long nextActionAtMs;
    private static int seenContainer = Integer.MIN_VALUE;
    private static String seenSignature = "";
    private static long seenSinceMs;
    private static int clickedContainer = Integer.MIN_VALUE;
    private static int buys;
    private static int failsInARow;
    private static boolean halted;
    private static boolean running;
    private static boolean keyWasDown;
    private static String haltReason = "";
    private static volatile String purchasedLine;
    private static volatile boolean gone;
    /** Coins in the purse when Confirm was clicked (-1: unread): a missing purchase line is judged by the purse. */
    private static double purseAtConfirm = -1;
    /** Purse drop that counts as the buy having gone through, as a share of its price. */
    static final double PAID_SHARE = 0.9;

    private AhFlipMacro() {
    }

    static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientTickEvents.START_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.start("AhFlipMacro.tick",
                AhFlipMacro::tick));
        com.killer560.hub.macrostop.MacroStop.register("AH Flipper", com.killer560.hub.macrostop.MacroStop.Kind.CLICK,
                () -> step != Step.IDLE, why -> {
                    drop(Minecraft.getInstance(), "you pressed " + why);
                    halt("you pressed " + why);
                });
        AhRelistMacro.register();
        com.killer560.hub.util.ChatObserver.subscribe(message -> {
            String line = com.killer560.hub.util.ChatObserver.strip(message).trim();
            if (PURCHASED_LINE.matcher(line).matches()) {
                purchasedLine = line;
            } else if (GONE_LINE.equals(line)) {
                gone = true;
            }
        });
    }

    /** A flip for the macro (the flipper calls it only while {@link AhFlipConfig#isFlipperEnabled}). */
    static void offer(AhFlipper.Found f) {
        if (!running || QUEUE.size() >= 10) {
            return;
        }
        AhRelistMacro.noteOffered(f.flip()); // a purchase line that comes after the macro gave up is still relisted
        if (atMaxUnsold(f.flip())) {
            return; // takes no place in the queue
        }
        QUEUE.addLast(f);
        com.killer560.hub.fliphub.FlipHub.ask(com.killer560.hub.fliphub.FlipHub.Side.AH);
    }

    /** {@code f} is at Max Unsold Per Item: passed over (never while the copies are still being read). */
    private static boolean atMaxUnsold(AhFlipPricing.Flip f) {
        int max = AhFlipConfig.getInstance().getMaxUnsold();
        int held = max == 0 ? -1 : AhUnsold.held(f.key());
        if (held < max) {
            return false;
        }
        ModChat.log(CHAT, ModChat.dim("Skipped " + f.name() + ": " + held + " unsold (Max Unsold Per Item)"));
        return true;
    }

    public static boolean isRunning() {
        return running;
    }

    /** Start or Stop: the card's button and the Start Key. */
    public static void toggle() {
        Minecraft client = Minecraft.getInstance();
        if (running) {
            if (step != Step.IDLE) {
                drop(client, "you stopped the macro");
            }
            running = false;
            QUEUE.clear();
            ModChat.send(CHAT, ModChat.text("Stopped buying."));
        } else if (!AhFlipConfig.getInstance().isFlipperEnabled() || client.player == null) {
            ModChat.send(CHAT, ModChat.bad("Can't start: "), ModChat.text("turn AH Flipper on first, in SkyBlock."));
        } else {
            running = true;
            halted = false;
            haltReason = "";
            buys = 0;
            failsInARow = 0;
            AhUnsold.refresh();
            ModChat.send(CHAT, ModChat.good("Started buying."));
        }
    }

    private static void tick(Minecraft client) {
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        if (!cfg.isFlipperEnabled() || client.player == null) {
            if (step != Step.IDLE) {
                drop(client, "AH Flipper was turned off");
            }
            QUEUE.clear();
            halted = false;
            running = false;
            keyWasDown = false;
            buys = 0;
            failsInARow = 0;
            return;
        }
        Screen screen = McCompat.screen(client);
        // Rising edge with no screen open, so the bind never fires while he types or clicks in a menu.
        int code = cfg.getStartKeyCode();
        boolean down = code != com.killer560.hub.util.KeyUtil.NONE && client.getWindow() != null
                && com.killer560.hub.util.KeyUtil.isBindDown(client.getWindow(), code);
        if (down && !keyWasDown && screen == null) {
            toggle();
        }
        keyWasDown = down;
        long now = System.currentTimeMillis();
        if (step != Step.IDLE) {
            com.killer560.hub.bazaarflip.BazaarFlipFeature.lendMenus(); // Bazaar Flip starts no step under this buy
        }
        if (now < nextActionAtMs) {
            return;
        }
        switch (step) {
            case IDLE -> start(client, cfg, screen, now);
            case VIEW -> onPage(client, screen, VIEW_TITLE, BUY_BUTTON, BUY_BUTTON, Step.CONFIRM, now);
            case CONFIRM -> onPage(client, screen, CONFIRM_TITLE, CONFIRM_BUTTON, "Confirm", Step.RESULT, now);
            case RESULT -> awaitResult(client, cfg, now);
        }
    }

    private static void start(Minecraft client, AhFlipConfig cfg, Screen screen, long now) {
        if (QUEUE.isEmpty()) {
            return;
        }
        if (screen != null || AhRelistMacro.justJoined(now) || com.killer560.hub.secrets.DungeonState.isInDungeon()
                || AhRelistMacro.isRunning()) {
            return; // never over a menu he has open, in a server's first seconds, in a run, or over Auto Relist's cycle
        }
        AhFlipper.Found f = QUEUE.peekFirst();
        if (now - f.atMs() > AhFlipper.FLIP_MAX_AGE_MS || atMaxUnsold(f.flip())) {
            QUEUE.pollFirst();
            return;
        }
        if (cfg.getMaxUnsold() > 0 && AhUnsold.held(f.flip().key()) < 0) {
            return; // the unsold copies are still being read
        }
        if (!com.killer560.hub.fliphub.FlipHub.myTurn(com.killer560.hub.fliphub.FlipHub.Side.AH)) {
            return; // Bazaar Flip goes first
        }
        if (!com.killer560.hub.bazaarflip.BazaarFlipFeature.lendMenus() || !ActionGate.tryAct(ActionGate.Actor.AH_FLIP_CMD)) {
            return; // Bazaar Flip is mid step, or the gate is taken: retried next tick
        }
        QUEUE.pollFirst();
        String id = AhFlipper.undashed(f.flip().uuid());
        if (!ServerCommands.toServer("viewauction " + id)) {
            fail(client, "couldn't send /viewauction");
            return;
        }
        current = f;
        purchasedLine = null;
        gone = false;
        step = Step.VIEW;
        stepSinceMs = now;
        clickedContainer = Integer.MIN_VALUE;
        pace(now);
        LOGGER.info("[AhFlip] Macro: /viewauction {} ({} for {})", id, f.flip().name(), f.flip().price());
    }

    /** On {@code title}, settled: click the slot named exactly {@code button} or {@code alt}, then wait for {@code next}. */
    private static void onPage(Minecraft client, Screen screen, String title, String button, String alt, Step next,
            long now) {
        if (gone && step == Step.VIEW) {
            drop(client, "the auction is gone (bought or taken down)");
            return;
        }
        if (now - stepSinceMs > STEP_TIMEOUT_MS) {
            fail(client, "\"" + title + "\" never came up");
            return;
        }
        if (!(screen instanceof AbstractContainerScreen<?> c)) {
            return; // between pages
        }
        if (c.getMenu().containerId == clickedContainer) {
            return; // the page just clicked, still up while the server answers
        }
        if (!settled(c, now)) {
            return;
        }
        String shown = BazaarFlipMenus.titleOf(c);
        if (!title.equals(shown)) {
            fail(client, "an unexpected menu opened: \"" + shown + "\"");
            return;
        }
        Slot target = null;
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            String name = BazaarFlipMenus.nameOf(slot.getItem());
            if (button.equals(name) || alt.equals(name)) {
                target = slot;
                break;
            }
        }
        if (target == null) {
            // Sold already, his own auction, or not enough coins: Hypixel shows no buy button. Not a failure of the macro.
            drop(client, "no \"" + button + "\" on " + BazaarFlipMenus.describe(c));
            return;
        }
        if (step == Step.VIEW && !showsFlip(c, target)) {
            // An auction he opened himself, not the queued one: never buy it, and leave his menu open.
            LOGGER.info("[AhFlip] Macro dropped {}: another auction is open ({})", current.flip().name(), BazaarFlipMenus.describe(c));
            ModChat.log(CHAT, ModChat.dim("Skipped " + current.flip().name() + ": another auction is open"));
            reset();
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.AH_FLIP_MENU, c)) {
            return;
        }
        client.gameMode.handleContainerInput(c.getMenu().containerId, target.index, 0, ContainerInput.PICKUP, client.player);
        LOGGER.info("[AhFlip] Macro: clicked {} (slot {}) on \"{}\"", button, target.index, shown);
        clickedContainer = c.getMenu().containerId;
        if (next == Step.RESULT) {
            Double purse = com.killer560.hub.bazaarflip.BazaarFlipFeature.readPurse();
            purseAtConfirm = purse == null ? -1 : purse;
        }
        step = next;
        stepSinceMs = now;
        pace(now);
    }

    private static void awaitResult(Minecraft client, AhFlipConfig cfg, long now) {
        String line = purchasedLine;
        if (line != null) {
            purchasedLine = null;
            Matcher m = PURCHASED_LINE.matcher(line);
            long paid = current.flip().price();
            if (m.matches() && !loose(m.group(1)).contains(loose(current.flip().name()))) {
                return; // a purchase of something else
            }
            if (m.matches()) {
                try {
                    paid = Long.parseLong(m.group(2).replace(",", ""));
                } catch (NumberFormatException ignored) {
                    // bounded: cannot overflow
                }
            }
            bought(client, cfg, paid, "");
            return;
        }
        if (now - stepSinceMs <= STEP_TIMEOUT_MS) {
            return;
        }
        // No purchase line: the purse says whether it went through (the line was lost) or not (someone bought it first).
        Double purse = com.killer560.hub.bazaarflip.BazaarFlipFeature.readPurse();
        long price = current.flip().price();
        if (purse == null || purseAtConfirm < 0) {
            fail(client, "Hypixel never said the purchase went through");
        } else if (purseAtConfirm - purse >= price * PAID_SHARE) {
            bought(client, cfg, price, " (no purchase line; the purse shows it was paid)");
        } else {
            drop(client, "not bought - Hypixel sent no purchase line and the purse did not drop (sold to someone else)");
        }
    }

    /** The current flip was bought for {@code paid}: Auto Relist claims and lists it. */
    private static void bought(Minecraft client, AhFlipConfig cfg, long paid, String note) {
        buys++;
        failsInARow = 0;
        AhFlipPricing.Flip f = current.flip();
        AhPriceCopier.remember(f.key(), f.sellEach());
        AhRelistMacro.noteBought(f.key(), f.name(), f.itemUuid(), paid / Math.max(1, f.count()));
        com.killer560.hub.fliphub.FlipHub.ahBought(paid);
        com.killer560.hub.fliphub.FlipSpeed.started(com.killer560.hub.fliphub.FlipHub.Side.AH, f.key(), f.name());
        int max = cfg.getMacroMaxBuys();
        long relistAt = AhPriceCopier.relistPrice(f.key(), f.count(), cfg);
        ModChat.send(CHAT, ModChat.good("Bought "), ModChat.value(f.name()), ModChat.text(" for "),
                ModChat.value(DungeonChestValuer.formatCoins(paid)),
                ModChat.dim(String.format(Locale.US, " - relist at %s (Copy My Last Price has it). Buy %d%s.%s",
                        DungeonChestValuer.formatCoins(relistAt > 0 ? relistAt : f.sellAt()), buys,
                        max == 0 ? "" : " of " + max, note)));
        LOGGER.info("[AhFlip] Macro bought {} for {} (relist at {}){}", f.name(), paid, relistAt, note);
        closeIfOpen(client);
        reset();
        if (max > 0 && buys >= max) {
            halt("bought " + buys + " (Max Buys Per Session)");
        }
    }

    /** The BIN view shows the queued flip: its Buy button's price (when shown) and an item of its name. */
    private static boolean showsFlip(AbstractContainerScreen<?> c, Slot buy) {
        AhFlipPricing.Flip f = current.flip();
        double price = BazaarFlipMenus.lorePrice(DungeonChestValuer.cleanLore(buy.getItem()));
        if (price >= 0 && Math.round(price) != f.price()) {
            return false;
        }
        String want = loose(f.name());
        for (Slot slot : BazaarFlipMenus.menuSlots(c.getMenu())) {
            if (slot != buy && !slot.getItem().isEmpty() && loose(BazaarFlipMenus.nameOf(slot.getItem())).contains(want)) {
                return true;
            }
        }
        return false;
    }

    static String loose(String s) {
        return s == null ? "" : NON_ALNUM.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private static boolean settled(AbstractContainerScreen<?> c, long now) {
        String sig = BazaarFlipMenus.signature(c.getMenu());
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

    /** The flip is gone (sold, his own): not counted against the macro. */
    private static void drop(Minecraft client, String why) {
        LOGGER.info("[AhFlip] Macro dropped {}: {}", current == null ? "?" : current.flip().name(), why);
        if (current != null) {
            ModChat.log(CHAT, ModChat.dim("Skipped " + current.flip().name() + ": " + why));
        }
        closeIfOpen(client);
        reset();
    }

    private static void fail(Minecraft client, String why) {
        failsInARow++;
        LOGGER.info("[AhFlip] Macro failed on {}: {} ({} in a row)", current == null ? "?" : current.flip().name(), why,
                failsInARow);
        ModChat.send(CHAT, ModChat.bad("Couldn't buy " + (current == null ? "it" : current.flip().name()) + ": "),
                ModChat.text(why));
        closeIfOpen(client);
        reset();
        if (failsInARow >= MAX_FAILS_IN_A_ROW) {
            halt(failsInARow + " failed buys in a row");
        }
    }

    private static void halt(String why) {
        halted = true;
        running = false;
        haltReason = why;
        QUEUE.clear();
        ModChat.send(CHAT, ModChat.text("Macro stopped buying: " + why + ". "),
                ModChat.dim("Press Start to buy again."));
    }

    /** Closes the auction it left open; any other menu is the player's and stays. */
    private static void closeIfOpen(Minecraft client) {
        if (client.player != null && AhRelistMacro.auctionPage(McCompat.screen(client))) {
            client.player.closeContainer();
        }
    }

    private static void reset() {
        step = Step.IDLE;
        current = null;
        purseAtConfirm = -1;
        clickedContainer = Integer.MIN_VALUE;
    }

    /** A buy in progress, or flips waiting: Auto Relist does not start over it. */
    static boolean isBusy() {
        return step != Step.IDLE || !QUEUE.isEmpty();
    }

    /** Testkit: buys so far this session, whether it halted, and why. */
    public static String statusForTest() {
        return buys + "|" + halted + "|" + haltReason + "|" + step;
    }
}
