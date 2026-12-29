package com.killer560.hub.ahflip;

import com.killer560.hub.auction.AuctionHouseApi;
import com.killer560.hub.auction.AuctionListing;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.fliphub.FlipHub;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The AH flip scan behind both cards: finds flips, puts them in chat for the AH Advisor (legit, you buy them) and hands
 * them to the AH Flipper's macro (cheat build), each on its own switch.
 *
 * <p>How it finds flips: the full Auction House scan ({@code AuctionHouseApi}, Hypixel's keyless
 * {@code /v2/skyblock/auctions}, every five minutes) gives each item's cheapest BINs ({@link AhMarketIndex}); between scans
 * this polls page 0 (the newest listings) as each rebuild lands ({@link AhPollTimer}) and judges each BIN it has not seen with
 * {@link AhFlipPricing#evaluate}. The API needs no key, so nothing goes through the relay.
 *
 * <p>A click anywhere on the chat line runs {@code /viewauction <id>}.
 */
public final class AhFlipper {

    private static final Logger LOGGER = ModLog.get("killer560smod-ahflip");
    static final String CHAT = "AH Advisor";
    /** A flip older than this is not offered (somebody else has bought it by then). */
    public static final long FLIP_MAX_AGE_MS = 90_000L;
    private static final int SEEN_CAP = 50_000;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-ahflip-poll");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean polling = new AtomicBoolean(false);
    private static final ConcurrentLinkedQueue<Found> FOUND = new ConcurrentLinkedQueue<>();
    /** Auctions already judged, newest last; guarded by itself. */
    private static final Map<UUID, Boolean> SEEN = new LinkedHashMap<>(1024, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
            return size() > SEEN_CAP;
        }
    };

    private static volatile AhPollTimer timer = new AhPollTimer();
    private static volatile long lastUpdated;
    private static volatile String lastModified;
    private static volatile UUID self;
    private static volatile int found;
    /** Read off the sidebar once a second ({@link #readCap}): the most a flip may cost, and whether that is from a purse
     *  the sidebar no longer shows. */
    private static long cap;
    private static boolean capRemembered;
    private static int capTicks;

    /** One flip and when it was found. */
    public record Found(AhFlipPricing.Flip flip, long atMs) {
    }

    private AhFlipper() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("AhFlipper.tick", AhFlipper::tick));
        AuctionHouseApi.FEED.neededBy("AH Advisor, Flipper, Auto Relist or Price Buttons", AhFlipper::readsMarket);
        AuctionHouseApi.FEED.whenIdle(AhMarketIndex::clear);
        AhFlipMacro.register();
        AhPriceCopier.register();
        AhPriceButtons.register();
    }

    /** Whether a feature that prices items by the full Auction House scan is on. */
    private static boolean readsMarket() {
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        return cfg.isPriceButtonsEnabled() || cfg.isAdvisorEnabled() || cfg.isFlipperEnabled() || cfg.isRelistActive();
    }

    private static void tick(Minecraft client) {
        AhFlipConfig cfg = AhFlipConfig.getInstance();
        boolean scan = cfg.isAdvisorEnabled() || cfg.isFlipperEnabled();
        if (!scan) {
            capTicks = 0; // read anew the tick the scan is back
            if (lastModified != null) {
                timer = new AhPollTimer();
                lastModified = null;
            }
        }
        if (!readsMarket()) {
            FOUND.clear();
            return;
        }
        if (client.player == null) {
            return;
        }
        AhMarketIndex.refreshIfStale();
        if (!scan) {
            FOUND.clear();
            return;
        }
        self = client.player.getUUID();
        if (DungeonState.isInDungeon() || IslandDetector.inKuudra()) {
            // Nobody stops a run to buy a flip: nothing is read, fetched, judged or said until it is over.
            capTicks = 0;
            FOUND.clear();
            return;
        }
        if (capTicks-- <= 0) {
            capTicks = 20;
            readCap();
        }
        long now = System.currentTimeMillis();
        AhPollTimer t = timer;
        if (cap > 0 && t.due(now) && AhMarketIndex.size() > 0 && polling.compareAndSet(false, true)) {
            AhFlipPricing.Settings s = AhFlipPricing.Settings.of(cfg);
            long purse = cap;
            boolean remembered = capRemembered;
            WORKER.execute(() -> {
                AhPollTimer.Answer answer = AhPollTimer.Answer.FAILED;
                try {
                    AuctionHouseApi.PageZero page = AuctionHouseApi.fetchPageZero(lastModified);
                    if (page != null) {
                        answer = AhPollTimer.Answer.SAME;
                        // Older than what was judged: another of the API's caches, not a new rebuild.
                        if (page.lastUpdated() > lastUpdated) {
                            answer = AhPollTimer.Answer.CHANGED;
                            lastUpdated = page.lastUpdated();
                            if (judge(page.listings(), s, purse, self, System.currentTimeMillis()) > 0 && remembered) {
                                ModChat.log(CHAT, ModChat.text("No Purse line on the scoreboard here: capped at "
                                        + DungeonChestValuer.formatCoins(purse) + ", from the last purse it showed."));
                            }
                        }
                        lastModified = page.modified();
                    }
                } catch (Exception e) {
                    LOGGER.warn("[AhFlip] Page 0 poll failed: {}", e.toString());
                } finally {
                    t.answered(System.currentTimeMillis(), answer);
                    polling.set(false);
                }
            });
        }
        drain(client, cfg, now);
    }

    /**
     * What a flip may cost here: the purse above the Reserve. Where the sidebar has no Purse line the last purse it showed
     * stands in, and with none seen the cap is 0, so nothing is fetched: an unreadable purse is unknown, never unlimited.
     */
    private static void readCap() {
        Double p = BazaarFlipFeature.readPurse();
        capRemembered = p == null;
        if (capRemembered) {
            p = BazaarFlipFeature.lastPurse();
        }
        cap = p == null ? 0L : FlipHub.ahPurse((long) Math.floor(p));
    }

    /** Judges every BIN not seen before; queues the flips. Returns how many it found. */
    static int judge(List<AuctionListing> listings, AhFlipPricing.Settings s, long purse, UUID self, long now) {
        int n = 0;
        for (AuctionListing l : listings) {
            if (!l.bin() || !l.decoded()) {
                continue;
            }
            synchronized (SEEN) {
                if (SEEN.put(l.uuid(), Boolean.TRUE) != null) {
                    continue;
                }
            }
            if (self != null && self.equals(l.auctioneer())) {
                continue; // his own listing
            }
            String key = AhItemKey.of(l.icon(), l.itemName());
            if (key.isEmpty() || AhItemKey.isPet(key)) {
                continue;
            }
            AhFlipPricing.Flip flip = AhFlipPricing.evaluate(l.uuid(), key, l.itemName(), l.startingBid(),
                    l.icon().getCount(), AhMarketIndex.market(key), s, purse);
            if (flip != null) {
                flip = flip.withItemUuid(com.killer560.hub.itemprotect.ItemProtect.itemUuid(l.icon()));
            }
            if (flip != null && com.killer560.hub.fliphub.FlipSpeed.on()) {
                com.killer560.hub.fliphub.FlipSpeed.Verdict v = com.killer560.hub.fliphub.FlipSpeed.ah(key, flip.profit());
                if (!v.ok() || v.struggled()) {
                    LOGGER.info("[AhFlip] Passed on {} ({}), +{}: {}", flip.name(), key, flip.profit(),
                            v.ok() ? "given up on twice lately" : v.why());
                    flip = null;
                }
            }
            if (flip != null) {
                FOUND.add(new Found(flip, now));
                found++;
                n++;
                LOGGER.info("[AhFlip] Flip: {} ({}) for {}, sells ~{}, +{} ({}%), {} other BINs", flip.name(), key,
                        flip.price(), flip.sellAt(), flip.profit(), String.format(Locale.US, "%.1f", flip.percent()),
                        flip.listings());
            }
        }
        return n;
    }

    private static void drain(Minecraft client, AhFlipConfig cfg, long now) {
        Found f;
        while ((f = FOUND.poll()) != null) {
            if (now - f.atMs() > FLIP_MAX_AGE_MS) {
                continue;
            }
            if (cfg.isAdvisorEnabled()) {
                announce(f.flip());
            }
            if (cfg.isFlipperEnabled()) {
                AhFlipMacro.offer(f);
            }
        }
    }

    /** The chat line: the item, its price, the sale it should make, and a [Open] marker; a click anywhere on it runs /viewauction. */
    static void announce(AhFlipPricing.Flip flip) {
        AhRelistMacro.noteOffered(flip);
        String command = "/viewauction " + undashed(flip.uuid());
        MutableComponent open = Component.literal("[Open]")
                .withStyle(st -> st.withColor(ChatFormatting.GOLD).withUnderlined(true));
        lastOpen = ModChat.runs(ModChat.line(CHAT, ModChat.value(flip.name()), ModChat.text(" for "),
                ModChat.value(DungeonChestValuer.formatCoins(flip.price())),
                ModChat.dim(String.format(Locale.US, " - sells ~%s, +%s (%.1f%%), %d listed%s ",
                        DungeonChestValuer.formatCoins(flip.sellAt()), DungeonChestValuer.formatCoins(flip.profit()),
                        flip.percent(), flip.listings(), com.killer560.hub.fliphub.FlipSpeed.on() ? "," + com.killer560.hub.fliphub.FlipSpeed.note(com.killer560.hub.fliphub.FlipSpeed.ah(flip.key(), flip.profit())) : "")), open), command);
        ModChat.sendBare(lastOpen);
    }

    /** Hypixel's auction id form (32 hex digits, no dashes), as the API gives it and /viewauction takes it. */
    public static String undashed(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    /** Testkit: judges one {@code /v2/skyblock/auctions} page body now against the current index; returns the flips found.
     *  {@code purseCoins} 0 or less judges with no purse cap, for the cases that are not about the purse. */
    public static int judgePageForTest(String body, long purseCoins) {
        AuctionHouseApi.PageZero page = AuctionHouseApi.decodePage(
                com.google.gson.JsonParser.parseString(body).getAsJsonObject());
        return judge(page.listings(), AhFlipPricing.Settings.of(AhFlipConfig.getInstance()),
                purseCoins > 0 ? purseCoins : Long.MAX_VALUE, null, System.currentTimeMillis());
    }

    /** Testkit: forget the auctions already judged and the queue. */
    public static void resetForTest() {
        synchronized (SEEN) {
            SEEN.clear();
        }
        FOUND.clear();
        found = 0;
        lastOpen = null;
        timer = new AhPollTimer();
        lastUpdated = 0;
        lastModified = null;
        capTicks = 0;
    }

    /** The last flip line announced (testkit: its click event). */
    private static volatile Component lastOpen;

    public static Component lastOpenForTest() {
        return lastOpen;
    }

    /** The queued flips (testkit: what the next tick will announce). */
    public static List<Found> queued() {
        return new ArrayList<>(FOUND);
    }
}
