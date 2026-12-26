package com.killer560.hub.bazaarflip.autopilot;

import com.killer560.hub.auction.BazaarProduct;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Bazaar Flipper autopilot's decision core: given everything the bot knows, the one next action. Pure (no Minecraft
 * type, clock or randomness). Pricing is {@link FlipPricing} under the advisor's /bzflip answers; this adds order
 * bookkeeping, relisting, collecting, capital limits and stop conditions.
 *
 * <h2>Order of business, every decision</h2>
 * <ol>
 *   <li><b>Collect</b> any of the session's orders with something to claim (items need inventory room).</li>
 *   <li><b>Sell</b> what the session bought and still carries: to the NPC (NPC mode), or on the Bazaar by the sell answer.
 *       A sell offer is replaced by an Insta Sell when Insta Sell nets within {@link Limits#instaSellSlack} of the offer,
 *       when the offer would take longer than {@link Limits#maxHoldDays} to fill, or when every order slot is taken.</li>
 *   <li><b>Relist</b> the session's orders that are outbid or expired, at the current best price, once they are
 *       {@link Limits#minRelistAgeMs} old - or <b>cancel</b> them when the new price no longer pays or the order has been
 *       relisted {@link Limits#maxRelistsPerOrder} times (a price war). A buy order is also canceled when its own bid no
 *       longer pays, or when under {@link #STALE_FILL_FRACTION} of it filled in {@link #STALE_ORDER_MS}. A relist matches
 *       the player's other order at the best price instead of beating it.</li>
 *   <li><b>Open</b> a new position on the best product the advisor's model picks, skipping products the session already
 *       has a sell offer or stock in, and (when the answers place orders) products the player has an order of his own
 *       on: an Insta Buy, or a buy order sized by the purse share, the expected fills and the cap.
 *       A product the session already bids on gets more buy orders, at the same price as its own, until they cover the
 *       day's expected fills or number {@link #offersFor} (at most {@link #MAX_OFFERS_PER_PRODUCT}).</li>
 *   <li>Otherwise <b>wait</b>, or <b>stop</b> when nothing is open and nothing more may be opened.</li>
 * </ol>
 *
 * <h2>Fill model</h2>
 * A buy order fills from instant sells ({@code sellMovingWeek / 7} a day), a sell offer from instant buys
 * ({@code buyMovingWeek / 7}); a top order gets a share of that flow that shrinks with its side's competing orders
 * ({@link #fillShare}).
 */
public final class FlipAutopilot {

    /** Orders on a side at which a top order's expected share of the flow halves (the pricing model's). */
    public static final double COMPETITION_HALF = FlipPricing.COMPETITION_HALF;
    /** Floor of {@link #fillShare}. */
    public static final double MIN_FILL_SHARE = FlipPricing.MIN_FILL_SHARE;
    /**
     * Most buy orders the session keeps open on one product at once; how many it puts up follows {@link #offersFor}.
     */
    public static final int MAX_OFFERS_PER_PRODUCT = 5;
    /** Order slots before Hypixel has said how many the player has: no cap of the mod's own. */
    public static final int ORDER_SLOTS_UNKNOWN = 999;
    /** The stop reason when every order slot holds an order the session did not place. */
    public static final String STOP_SLOTS_TAKEN = "every Bazaar order slot is taken by orders it did not place";

    /** What still runs while Hypixel's order cooldown refuses new orders: all that places none. */
    public static boolean runsOnCooldown(FlipAction a) {
        return a instanceof FlipAction.Collect || a instanceof FlipAction.Cancel || a instanceof FlipAction.SellToNpc
                || instant(a);
    }

    /** An Insta Buy or Insta Sell: a trade against the book that places no order. */
    public static boolean instant(FlipAction a) {
        return a instanceof FlipAction.InstaBuy || a instanceof FlipAction.InstaSell;
    }

    /** A buy order this old (since placed or relisted) with under {@link #STALE_FILL_FRACTION} filled is canceled. */
    public static final long STALE_ORDER_MS = 30 * 60_000L;
    /** The share of a buy order that must have filled by {@link #STALE_ORDER_MS} for it to stay. */
    public static final double STALE_FILL_FRACTION = 0.10;
    /** A price this close to the best counts as matching it (Hypixel prices to 0.1). */
    public static final double PRICE_EPS = 0.05;

    /**
     * Session limits. Defaults in {@link #defaults()}.
     *
     * @param reserve              coins never spent: nothing new is opened that would take the purse under it
     * @param maxOpenOrders        the player's order slots: {@link #ORDER_SLOTS_UNKNOWN} until Hypixel's own "maximum of N
     *                             Bazaar orders" line names them (14 was assumed once; his account has 21)
     * @param maxOrdersPerSession  new orders and Insta Buys this session may place; relists do not count
     * @param maxRelistsPerOrder   relists of one order before it is canceled instead (price war guard)
     * @param minRelistAgeMs       an order is left alone this long after it was placed or relisted
     * @param maxOrderUnits        units in one order or one Insta Buy
     * @param maxSpendFraction     share of the spendable purse (purse - reserve) one new buy order may take
     * @param instaSellSlack       Insta Sell is preferred over a sell offer when it nets at least (1 - this) of the offer
     * @param maxHoldDays          stock or an order expected to take longer than this to sell or fill is sized down or sold
     * @param collectMinFraction   a part-filled order is collected once this share of it is waiting (a full one always)
     * @param minCycleProfit       coins one new position (an Insta Buy, or a buy order's expected fills) must be expected to
     *                             make, or it is not opened (0 = any)
     * @param cutLossDays          stock is held at what it cost unless an offer there would take longer than this to sell;
     *                             then it takes the smallest loss that sells within it
     */
    public record Limits(double reserve, int maxOpenOrders, int maxOrdersPerSession, int maxRelistsPerOrder,
                         long minRelistAgeMs, long maxOrderUnits, double maxSpendFraction, double instaSellSlack,
                         double maxHoldDays, double collectMinFraction, double minCycleProfit,
                         double cutLossDays) {

        public static Limits defaults() {
            return new Limits(0, ORDER_SLOTS_UNKNOWN, 50, 5, 60_000L, 71_680L, 0.34, 0.005, 1.0, 0.25, 0, 3.0);
        }

        public Limits withReserve(double coins) {
            return new Limits(Math.max(0, coins), maxOpenOrders, maxOrdersPerSession, maxRelistsPerOrder, minRelistAgeMs,
                    maxOrderUnits, maxSpendFraction, instaSellSlack, maxHoldDays, collectMinFraction, minCycleProfit, cutLossDays);
        }

        public Limits withMaxOrdersPerSession(int n) {
            return new Limits(reserve, maxOpenOrders, Math.max(0, n), maxRelistsPerOrder, minRelistAgeMs, maxOrderUnits,
                    maxSpendFraction, instaSellSlack, maxHoldDays, collectMinFraction, minCycleProfit, cutLossDays);
        }

        /** Hypixel's real order-slot count, as its max-orders line names it. */
        public Limits withMaxOpenOrders(int n) {
            return new Limits(reserve, Math.max(1, n), maxOrdersPerSession, maxRelistsPerOrder, minRelistAgeMs, maxOrderUnits,
                    maxSpendFraction, instaSellSlack, maxHoldDays, collectMinFraction, minCycleProfit, cutLossDays);
        }

        public Limits withCutLossDays(double days) {
            return new Limits(reserve, maxOpenOrders, maxOrdersPerSession, maxRelistsPerOrder, minRelistAgeMs, maxOrderUnits,
                    maxSpendFraction, instaSellSlack, maxHoldDays, collectMinFraction, minCycleProfit, Math.max(0.01, days));
        }

        public Limits withMinCycleProfit(double coins) {
            return new Limits(reserve, maxOpenOrders, maxOrdersPerSession, maxRelistsPerOrder, minRelistAgeMs, maxOrderUnits,
                    maxSpendFraction, instaSellSlack, maxHoldDays, collectMinFraction, Math.max(0, coins), cutLossDays);
        }
    }

    /** An Insta Buy's quote (cheapest offer plus 4%, the unused part refunded) must be in the purse up front. */
    public static final double INSTANT_BUY_QUOTE_MARGIN = 0.04;

    /** Units the sell offers hold below {@code limitEach}, cheapest first; the API gives only the top of the book, so
     *  the buy is capped at what was seen. */
    public static long profitableDepth(BazaarProduct p, double limitEach) {
        long units = 0;
        for (com.killer560.hub.auction.BazaarOrderLevel l : p.topSellOffers()) {
            if (l.pricePerUnit() >= limitEach) {
                break;
            }
            units += l.amount();
        }
        return units;
    }

    /**
     * The most units, up to {@code max}, whose walked cost plus Hypixel's 4% quote fits {@code coins}; the price climbs
     * as the book is eaten, so the top of the book alone under-counts. Binary search: cost only grows with the count.
     */
    public static long affordableUnits(BazaarProduct p, long max, double coins) {
        long lo = 0;
        long hi = Math.max(0, max);
        while (lo < hi) {
            long mid = lo + (hi - lo + 1) / 2;
            if (walkCost(p, mid) * (1 + INSTANT_BUY_QUOTE_MARGIN) <= coins) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    /** Coins an Insta Buy of {@code n} units costs, walking the sell offers cheapest first (the last level seen
     *  repeats past the end of the known book). */
    public static double walkCost(BazaarProduct p, long n) {
        double total = 0;
        long left = n;
        double last = 0;
        for (com.killer560.hub.auction.BazaarOrderLevel l : p.topSellOffers()) {
            long take = Math.min(left, l.amount());
            total += take * l.pricePerUnit();
            left -= take;
            last = l.pricePerUnit();
            if (left == 0) {
                return total;
            }
        }
        return total + left * last;
    }

    /**
     * Everything one decision is made from.
     *
     * @param products      the Bazaar snapshot
     * @param purse         coins in the purse now
     * @param holdings      units the SESSION bought (or got back from a canceled offer) and still carries, by product id.
     *                      Never the player's own items: the bot only sells what it bought.
     * @param costBasis     what each held unit cost, by product id (absent: unknown)
     * @param orders        every open order Manage Orders last showed (the bot's and the player's own)
     * @param placedThisSession new orders and Insta Buys placed so far this session
     * @param avoid         products no new position is opened in: ones the player carries of his own, because Sell
     *                      Instantly and a Sell Offer take every unit of the item, not just the bot's
     */
    public record Situation(List<BazaarProduct> products, double purse, Map<String, Long> holdings,
                            Map<String, Double> costBasis, List<FlipOrder> orders, FlipPricing.Answers answers,
                            FlipPricing.Lookups lookups, Limits limits, int placedThisSession, Set<String> avoid) {
    }

    private FlipAutopilot() {
    }

    /** The share of a side's daily flow an order at the top of that side can expect. */
    public static double fillShare(BazaarProduct p, boolean buyOrder) {
        return FlipPricing.fillShare(p, buyOrder);
    }

    /** Units a top buy order is expected to fill per day. */
    public static double expectedBuyFillsPerDay(BazaarProduct p) {
        return FlipPricing.expectedBuyOrderFillsPerDay(p);
    }

    /**
     * How many buy orders the session puts up on one product: enough orders of {@code unitsPerOrder} to cover what the
     * product fills in the hold window, at most {@link #MAX_OFFERS_PER_PRODUCT}. Under one fill in the window: none.
     */
    public static int offersFor(double fillsPerDay, double holdDays, long unitsPerOrder) {
        long fillable = (long) Math.floor(Math.max(0, fillsPerDay) * holdDays);
        if (fillable < 1 || unitsPerOrder < 1) {
            return 0;
        }
        long n = (fillable + unitsPerOrder - 1) / unitsPerOrder;
        return (int) Math.max(1, Math.min(MAX_OFFERS_PER_PRODUCT, n));
    }

    /** Units a top sell offer is expected to sell per day. */
    public static double expectedOfferFillsPerDay(BazaarProduct p) {
        return FlipPricing.soldPerDay(p, false) * fillShare(p, false);
    }

    public static FlipAction decide(Situation s) {
        return decide(s, false);
    }

    /** {@code cooling}: Hypixel's order cooldown is on, so whatever would place an order is passed over and the next best
     *  thing that {@link #runsOnCooldown} is chosen; its Wait or Stop only says there is none. */
    public static FlipAction decide(Situation s, boolean cooling) {
        Map<String, BazaarProduct> byId = new HashMap<>();
        for (BazaarProduct p : s.products()) {
            byId.put(p.productId(), p);
        }
        FlipAction a = collect(s);
        if (a != null) {
            return a;
        }
        a = sellHoldings(s, byId, cooling);
        if (a != null) {
            return a;
        }
        a = relistOrCancel(s, byId, cooling);
        if (a != null) {
            return a;
        }
        a = open(s, byId, cooling);
        if (a != null) {
            return a;
        }
        int ours = 0;
        for (FlipOrder o : s.orders()) {
            if (o.ours()) {
                ours++;
            }
        }
        if (ours == 0) {
            // Nothing of the session's is open, so waiting would never end.
            long held = 0;
            for (Long v : s.holdings().values()) {
                held += v == null ? 0 : Math.max(0, v);
            }
            FlipPricing.Answers ans = s.answers();
            if (ans.npc() && (held > 0 || s.lookups().npcRemaining() <= 0)) {
                // The NPCs take nothing more today.
                return new FlipAction.Stop(STOP_NPC_LIMIT + (held > 0
                        ? String.format(Locale.US, " - the %,d unit(s) it holds stay with you", held) : ""));
            }
            if (held == 0 && !ans.instaBuy() && s.orders().size() >= s.limits().maxOpenOrders()) {
                return new FlipAction.Stop(STOP_SLOTS_TAKEN + String.format(Locale.US,
                        " (%d of %d) - claim or cancel one", s.orders().size(), s.limits().maxOpenOrders()));
            }
            if (held == 0) {
                return new FlipAction.Stop(STOP_NOTHING_PROFITABLE + (ans.npc() ? String.format(Locale.US,
                        " within the %,.0f coins left on today's NPC sell limit", s.lookups().npcRemaining()) : ""));
            }
        }
        return new FlipAction.Wait(ours + " order(s) open, nothing else worth doing");
    }

    /** The stop reason when the NPC sell limit leaves nothing to sell to (the driver adds when it resets). */
    public static final String STOP_NPC_LIMIT = "the daily NPC sell limit is reached";
    /** The stop reason when no product pays and nothing of the session's is open or held. */
    public static final String STOP_NOTHING_PROFITABLE = "nothing on the Bazaar is profitable right now";


    private static FlipAction collect(Situation s) {
        for (FlipOrder o : s.orders()) {
            if (!o.ours() || !(o.claimable() || o.claimableItems() > 0 || o.claimableCoins() > 0)
                    || !worthATrip(o, s.limits())) {
                continue;
            }
            if (o.buy() && o.claimableItems() != 0) {
                int stack = Math.max(1, s.lookups().stackSize(o.productId()));
                long room = s.lookups().room(o.productId(), o.name(), stack);
                if (room == 0) {
                    continue; // nothing fits; selling the stock first makes room
                }
            }
            return new FlipAction.Collect(o, o.buy() ? "filled items to claim" : "coins to claim");
        }
        return null;
    }

    /** Every claim is a trip to Manage Orders: worth one after a full fill, or once a good part of the order waits. */
    private static boolean worthATrip(FlipOrder o, Limits limits) {
        long waiting = o.buy() ? o.claimableItems()
                : o.claimableCoins() >= 0 && o.price() > 0 ? (long) Math.floor(o.claimableCoins() / o.price()) : -1;
        return o.filled() >= o.amount() || waiting < 0 || waiting >= Math.ceil(o.amount() * limits.collectMinFraction());
    }

    /**
     * Whether an order is a sell offer Claim My Sell Offers looks after: one the session did not place. Not an expired
     * one with items left, whose claim would hand them back into the stock the session counts.
     */
    public static boolean hisOffer(FlipOrder o) {
        return !o.buy() && !o.ours() && (!o.expired() || o.unfilled() == 0);
    }

    /** Whether the coins waiting on such an offer are worth a claim now. */
    public static boolean claimsHis(FlipOrder o, Limits limits) {
        return hisOffer(o) && o.claimableCoins() > 0 && worthATrip(o, limits);
    }


    private static FlipAction sellHoldings(Situation s, Map<String, BazaarProduct> byId, boolean cooling) {
        FlipPricing.Answers ans = s.answers();
        for (Map.Entry<String, Long> e : s.holdings().entrySet()) {
            long units = e.getValue() == null ? 0 : e.getValue();
            if (units < 1) {
                continue;
            }
            String id = e.getKey();
            BazaarProduct p = byId.get(id);
            String name = p != null ? p.displayName() : id;
            Double cost = s.costBasis().get(id);
            if (ans.npc()) {
                Double npc = s.lookups().npcPrice(id);
                if (npc != null && npc > 0) {
                    long amount = Math.min(units, (long) Math.floor(s.lookups().npcRemaining() / npc));
                    if (amount >= 1) {
                        return new FlipAction.SellToNpc(id, name, amount, npc, "sell the stock to the NPC");
                    }
                }
                // The NPC will not take it today: Insta Sell only if that loses nothing against what it cost.
                if (p != null && cost != null && FlipPricing.bazaarSellNet(p, true) >= cost) {
                    return new FlipAction.InstaSell(id, name, units, FlipPricing.bazaarSellNet(p, true),
                            "the NPC limit is reached; Insta Sell covers the cost");
                }
                continue;
            }
            if (p == null) {
                continue; // no price for it: leave it, never sell blind
            }
            double instaNet = FlipPricing.bazaarSellNet(p, true);
            double offerNet = FlipPricing.bazaarSellNet(p, false);
            Floor f = floor(s, p, cost, units);
            double floorNet = f.price() * (1 - FlipPricing.SELL_TAX);
            // Never under what it cost, unless holding there would take longer than cutLossDays (then the smallest loss).
            boolean instaPays = instaNet > 0 && (cost == null || instaNet >= cost || f.belowCost() && instaNet >= floorNet);
            if (ans.instaSell()) {
                if (instaPays) {
                    return new FlipAction.InstaSell(id, name, units, instaNet,
                            lossWhy(f, cost, instaNet, units, "your sell answer is Insta Sell"));
                }
                if (cost == null) {
                    continue;
                }
            }
            if (hasOrder(s, id, false)) {
                continue; // an offer for it is already up; this stock waits for it (or for a relist)
            }
            if (instaPays && instaNet >= offerNet * (1 - s.limits().instaSellSlack())) {
                return new FlipAction.InstaSell(id, name, units, instaNet, lossWhy(f, cost, instaNet, units,
                        String.format(Locale.US, "Insta Sell nets %.1f against the offer's %.1f", instaNet, offerNet)));
            }
            double perDay = expectedOfferFillsPerDay(p);
            boolean slow = perDay <= 0 || units / perDay > s.limits().maxHoldDays();
            boolean noSlot = s.orders().size() >= s.limits().maxOpenOrders();
            if ((slow || noSlot) && instaPays && (noSlot || !f.belowCost() || instaNet >= floorNet)) {
                return new FlipAction.InstaSell(id, name, units, instaNet, lossWhy(f, cost, instaNet, units,
                        noSlot ? "every order slot is taken" : "an offer would take more than a day to fill"));
            }
            double price = Math.max(round1(p.topSellOfferPrice() - FlipPricing.TICK), f.price());
            if (price > 0 && !noSlot && !cooling) {
                double net = price * (1 - FlipPricing.SELL_TAX);
                String why = price > p.topSellOfferPrice() - FlipPricing.TICK + PRICE_EPS && !f.belowCost()
                        ? String.format(Locale.US, "held at what it cost: listed at %.1f, the cheapest offer is %.1f",
                        price, p.topSellOfferPrice())
                        : "list the stock one tick under the cheapest offer";
                return new FlipAction.PlaceSellOffer(id, name, price, units, lossWhy(f, cost, net, units, why));
            }
        }
        return null;
    }

    /** The start of a sale's reason when it sells under what the stock cost (the driver puts it in chat). */
    public static final String BELOW_COST = "below cost";

    /**
     * The lowest offer price stock may go at. {@code price}: what it cost after tax (0 when unknown) or, when an offer
     * there would take longer than {@link Limits#cutLossDays} ({@code belowCost}), the highest price that sells within
     * it (0: only Insta Sell does).
     */
    public record Floor(double price, boolean belowCost, double daysAtCost) {
    }

    /** The lowest offer price that pays back {@code cost} after tax (0 when it is unknown). */
    public static double atCost(Double cost) {
        return cost == null || cost <= 0 ? 0
                : round1(Math.ceil(cost / (1 - FlipPricing.SELL_TAX) / FlipPricing.TICK - 1e-6) * FlipPricing.TICK);
    }

    static Floor floor(Situation s, BazaarProduct p, Double cost, long units) {
        double atCost = atCost(cost);
        if (atCost <= 0) {
            return new Floor(0, false, 0);
        }
        double days = daysToSell(p, atCost, units);
        double limit = s.limits().cutLossDays();
        if (days <= limit) {
            return new Floor(atCost, false, days);
        }
        double perDay = FlipPricing.soldPerDay(p, false);
        double best = 0;
        long ahead = 0;
        for (com.killer560.hub.auction.BazaarOrderLevel l : p.topSellOffers()) {
            if (perDay <= 0 || (ahead + units) / perDay > limit) {
                break;
            }
            best = Math.min(round1(l.pricePerUnit() - FlipPricing.TICK), atCost);
            ahead += l.amount();
        }
        return new Floor(Math.max(0, best), true, days);
    }

    /**
     * Days an offer of {@code units} at {@code price} takes to sell: the offers at or under it go first, then these, at
     * the product's instant-buy volume. The API shows only the top of the book, so past it this is a lower bound.
     */
    public static double daysToSell(BazaarProduct p, double price, long units) {
        double perDay = FlipPricing.soldPerDay(p, false);
        if (perDay <= 0) {
            return Double.POSITIVE_INFINITY;
        }
        long ahead = 0;
        for (com.killer560.hub.auction.BazaarOrderLevel l : p.topSellOffers()) {
            if (l.pricePerUnit() > price + PRICE_EPS) {
                break;
            }
            ahead += l.amount();
        }
        return (ahead + units) / perDay;
    }

    /** {@code why}, or the below-cost reason when {@code netEach} is under {@code cost}. */
    private static String lossWhy(Floor f, Double cost, double netEach, long units, String why) {
        if (cost == null || netEach >= cost) {
            return why;
        }
        String at = Double.isInfinite(f.daysAtCost()) ? "it may never sell at cost"
                : String.format(Locale.US, "at cost it would take ~%.1f days to sell", f.daysAtCost());
        return String.format(Locale.US, "%s: %,.1f each against %,.1f paid (-%,.0f in all); %s", BELOW_COST, netEach,
                cost, (cost - netEach) * units, at);
    }


    private static FlipAction relistOrCancel(Situation s, Map<String, BazaarProduct> byId, boolean cooling) {
        Limits lim = s.limits();
        for (FlipOrder o : s.orders()) {
            if (!o.ours() || o.unfilled() < 1) {
                continue;
            }
            BazaarProduct p = byId.get(o.productId());
            if (p == null) {
                continue;
            }
            boolean old = o.ageMs() < 0 || o.ageMs() >= lim.minRelistAgeMs();
            if (!old && !o.expired()) {
                continue;
            }
            double best = o.buy() ? p.topBuyOrderPrice() : p.topSellOfferPrice();
            if (best <= 0) {
                continue;
            }
            boolean outbid = o.buy() ? o.price() < best - PRICE_EPS : o.price() > best + PRICE_EPS;
            if (o.buy() && !o.expired()) {
                double sellNet = unitSellNet(s, p);
                if (!outbid && sellNet <= o.price()) {
                    return new FlipAction.Cancel(o, String.format(Locale.US,
                            "its bid of %.1f no longer pays (sells for %.1f)", o.price(), sellNet));
                }
                if (o.ageMs() >= STALE_ORDER_MS && o.filled() < o.amount() * STALE_FILL_FRACTION) {
                    return new FlipAction.Cancel(o, String.format(Locale.US,
                            "not filling: %,d of %,d in %d min - freeing its coins", o.filled(), o.amount(), o.ageMs() / 60_000L));
                }
            }
            if (!outbid && !o.expired()) {
                continue;
            }
            // The best price may be another order of his: match it, so his orders never bid against each other.
            double newPrice = round1(hisAt(s, o, best) ? best : o.buy() ? best + FlipPricing.TICK : best - FlipPricing.TICK);
            Double cost = o.buy() ? null : s.costBasis().get(o.productId());
            Floor f = o.buy() ? null : floor(s, p, cost, o.unfilled());
            if (f != null && newPrice < f.price() - PRICE_EPS) {
                if (!o.expired() && o.price() <= f.price() + PRICE_EPS) {
                    continue; // already at its floor: it waits there instead of chasing the undercut
                }
                newPrice = f.price();
            }
            if (o.relists() >= lim.maxRelistsPerOrder()) {
                return new FlipAction.Cancel(o, "relisted " + o.relists() + " times - a price war, giving up on it");
            }
            if (o.buy()) {
                double sellNet = unitSellNet(s, p);
                if (sellNet <= newPrice) {
                    return new FlipAction.Cancel(o, String.format(Locale.US,
                            "outbid, and a bid of %.1f no longer pays (sells for %.1f)", newPrice, sellNet));
                }
            } else {
                double newNet = newPrice * (1 - FlipPricing.SELL_TAX);
                double instaNet = FlipPricing.bazaarSellNet(p, true);
                if (newNet <= instaNet && (cost == null || instaNet >= cost || f.belowCost())) {
                    return new FlipAction.Cancel(o, "undercut below what Insta Sell pays - cancel and Insta Sell");
                }
                if (cost != null && newNet < cost && !cooling) {
                    return new FlipAction.Relist(o, newPrice, lossWhy(f, cost, newNet, o.unfilled(), "outbid"));
                }
            }
            if (cooling) {
                continue; // canceled now, it could not be placed again before the pause is over
            }
            return new FlipAction.Relist(o, newPrice, o.expired() ? "expired" : String.format(Locale.US,
                    "outbid (%.1f against the best %.1f)", o.price(), best));
        }
        return null;
    }

    /** Whether another of the player's orders (the session's or his own) on {@code o}'s side and product is at {@code price}. */
    private static boolean hisAt(Situation s, FlipOrder o, double price) {
        for (FlipOrder other : s.orders()) {
            if (other != o && other.buy() == o.buy() && other.productId() != null
                    && other.productId().equals(o.productId()) && Math.abs(other.price() - price) <= PRICE_EPS) {
                return true;
            }
        }
        return false;
    }

    /** What one unit nets when sold the way the answers say. */
    static double unitSellNet(Situation s, BazaarProduct p) {
        return unitSellNet(s.answers(), s.lookups(), p);
    }

    /** What one unit nets when sold the way the answers say (the driver checks live page prices against it). */
    public static double unitSellNet(FlipPricing.Answers a, FlipPricing.Lookups look, BazaarProduct p) {
        if (a.npc()) {
            Double npc = look.npcPrice(p.productId());
            return npc == null ? 0 : npc;
        }
        return FlipPricing.bazaarSellNet(p, a.instaSell());
    }


    private static FlipAction open(Situation s, Map<String, BazaarProduct> byId, boolean cooling) {
        Limits lim = s.limits();
        FlipPricing.Answers ans = s.answers();
        boolean anythingOpen = !s.orders().isEmpty() && s.orders().stream().anyMatch(FlipOrder::ours);
        boolean anythingHeld = s.holdings().values().stream().anyMatch(v -> v != null && v > 0);
        if (s.placedThisSession() >= lim.maxOrdersPerSession()) {
            return anythingOpen || anythingHeld ? null
                    : new FlipAction.Stop("the session's order cap (" + lim.maxOrdersPerSession() + ") is reached");
        }
        double spendable = s.purse() - lim.reserve();
        if (spendable <= 0) {
            return anythingOpen || anythingHeld ? null : new FlipAction.Stop(String.format(Locale.US,
                    "the purse (%,.0f) is at or under the reserve (%,.0f)", s.purse(), lim.reserve()));
        }
        FlipAction a = cooling && !ans.instaBuy() ? null : openAs(s, byId, lim, ans, spendable);
        if (a == null && ans.instaBuy() && !cooling) {
            // No Insta Buy pays: bid with buy orders rather than end with nothing to do.
            a = openAs(s, byId, lim, new FlipPricing.Answers(ans.npc(), ans.percentGoal(), false, ans.instaSell()), spendable);
        }
        return a;
    }

    private static FlipAction openAs(Situation s, Map<String, BazaarProduct> byId, Limits lim, FlipPricing.Answers ans,
                                     double spendable) {
        if (!ans.instaBuy() && s.orders().size() >= lim.maxOpenOrders()) {
            return null;
        }
        Set<String> busy =new HashSet<>(s.avoid() == null ? Set.of() : s.avoid());
        // The session's buy orders per product: a product with some may still get more, up to offersFor (buy orders only).
        Map<String, Integer> ourBuys = new HashMap<>();
        Map<String, Long> ourUnfilled = new HashMap<>();
        Map<String, Double> ourTopBid = new HashMap<>();
        double npcCommitted = 0;
        boolean placesOrders = !ans.instaBuy() || !(ans.npc() || ans.instaSell());
        for (FlipOrder o : s.orders()) {
            if (o.ours()) {
                if (o.buy() && !ans.instaBuy() && o.productId() != null) {
                    ourBuys.merge(o.productId(), 1, Integer::sum);
                    ourUnfilled.merge(o.productId(), o.unfilled(), Long::sum);
                    ourTopBid.merge(o.productId(), o.price(), Math::max);
                } else {
                    busy.add(o.productId());
                }
                if (o.buy() && ans.npc()) {
                    Double npc = s.lookups().npcPrice(o.productId());
                    npcCommitted += npc == null ? 0 : npc * o.amount();
                }
            } else if (placesOrders && o.productId() != null) {
                busy.add(o.productId()); // his own order is on it: no second one beside or against it
            }
        }
        for (Map.Entry<String, Long> e : s.holdings().entrySet()) {
            if (e.getValue() != null && e.getValue() > 0) {
                busy.add(e.getKey());
                if (ans.npc()) {
                    Double npc = s.lookups().npcPrice(e.getKey());
                    npcCommitted += npc == null ? 0 : npc * e.getValue();
                }
            }
        }
        final double npcLeft = Math.max(0, s.lookups().npcRemaining() - npcCommitted);
        FlipPricing.Lookups base = s.lookups();
        FlipPricing.Lookups look = new FlipPricing.Lookups() {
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
                return base.room(productId, displayName, stackSize);
            }

            @Override
            public double npcRemaining() {
                return npcLeft;
            }
        };
        double budget = ans.instaBuy() ? spendable / (1 + INSTANT_BUY_QUOTE_MARGIN) : spendable * lim.maxSpendFraction();
        // Products whose sized position falls under the minimum profit per cycle: the next best is tried instead.
        Set<String> tooSmall = new HashSet<>();
        for (int attempt = 0; attempt < MAX_MIN_PROFIT_ATTEMPTS; attempt++) {
            FlipAction a = openOne(s, byId, lim, ans, busy, ourBuys, ourUnfilled, ourTopBid, look, spendable, budget, tooSmall);
            if (a != TOO_SMALL) {
                return a;
            }
        }
        return null;
    }

    /** How many products {@link #open} tries before it gives up on the minimum profit per cycle for this decision. */
    static final int MAX_MIN_PROFIT_ATTEMPTS = 64;
    /** {@link #openOne}'s answer when its pick, sized, makes less than the minimum profit per cycle. */
    private static final FlipAction TOO_SMALL = new FlipAction.Wait("under the minimum profit per cycle");

    /** Coins a position of {@code units} is expected to make: walked for an Insta Buy, by the expected fills for a buy
     *  order (what a day can fill and sell). */
    public static double cycleProfit(BazaarProduct p, FlipPricing.Pick pick, long units, double price, boolean instaBuy) {
        if (instaBuy) {
            return units * pick.sell() - walkCost(p, units);
        }
        long fills = Math.min(units, Math.max(0, pick.expectedSold()));
        return fills * (pick.sell() - price);
    }

    private static FlipAction openOne(Situation s, Map<String, BazaarProduct> byId, Limits lim, FlipPricing.Answers ans,
                                      Set<String> busy, Map<String, Integer> ourBuys, Map<String, Long> ourUnfilled,
                                      Map<String, Double> ourTopBid, FlipPricing.Lookups look, double spendable,
                                      double budget, Set<String> tooSmall) {
        // Buy orders: a product is only worth an order if a meaningful part of it can fill in the hold window, and one the
        // session already bids on gets another order only while its orders are fewer than offersFor and leave part of
        // the day's fills uncovered.
        FlipPricing.Pick pick = FlipPricing.best(s.products(), ans, look, budget, id -> {
            if (busy.contains(id) || tooSmall.contains(id)) {
                return true;
            }
            BazaarProduct bp = byId.get(id);
            if (ans.instaBuy() || bp == null) {
                return false;
            }
            double fills = expectedBuyFillsPerDay(bp);
            if (fills * lim.maxHoldDays() < 1) {
                return true;
            }
            int have = ourBuys.getOrDefault(id, 0);
            if (have == 0) {
                return false;
            }
            long left = (long) Math.floor(fills * lim.maxHoldDays()) - ourUnfilled.getOrDefault(id, 0L);
            return left < 1 || have >= offersFor(fills, lim.maxHoldDays(), unitsPerOrder(bp, budget, lim));
        });
        if (pick == null) {
            return null;
        }
        BazaarProduct p = byId.get(pick.productId());
        long units = Math.min(pick.units(), lim.maxOrderUnits());
        if (!ans.npc()) {
            units = Math.min(units, Math.max(1, pick.expectedSold())); // never buy more than sells in the horizon
        }
        if (ans.instaBuy()) {
            // Only the units the offers hold below the sale price, and only what the purse above the reserve covers at the
            // walked price plus Hypixel's 4% quote (the most that fits, not the first halving that does).
            long sized = units;
            long depth = profitableDepth(p, pick.sell());
            units = affordableUnits(p, Math.min(units, depth), spendable);
            if (units < 1) {
                return null;
            }
            if (lim.minCycleProfit() > 0 && cycleProfit(p, pick, units, pick.buy(), true) < lim.minCycleProfit()) {
                tooSmall.add(pick.productId());
                return TOO_SMALL;
            }
            String cap = units < Math.min(sized, depth) ? "the purse"
                    : depth < sized ? "the sell offers seen under the sale price"
                    : sized == lim.maxOrderUnits() ? "one order's limit" : pick.capNote().replace("capped by ", "");
            return new FlipAction.InstaBuy(pick.productId(), pick.name(), units, pick.buy(), String.format(Locale.US,
                    "best flip: +%.1f each (%.2f%%), %,d capped by %s", pick.profitEach(), pick.profitPercent(), units, cap));
        }
        double fills = expectedBuyFillsPerDay(p);
        long fillable = (long) Math.floor(fills * lim.maxHoldDays());
        int have = ourBuys.getOrDefault(pick.productId(), 0);
        // What the session's orders on it do not already cover of the day's fills, and one order's limit.
        units = Math.min(units, fillable - ourUnfilled.getOrDefault(pick.productId(), 0L));
        units = Math.min(units, look.orderLimit(pick.productId()));
        double price = round1(pick.buy());
        Double ourTop = ourTopBid.get(pick.productId());
        if (ourTop != null && ourTop >= p.topBuyOrderPrice() - PRICE_EPS) {
            price = round1(ourTop); // the best bid is already the session's: match it, never outbid its own order
        }
        // Two orders with the same product, price and amount would read as one in Manage Orders: keep the amounts apart.
        for (FlipOrder o : s.orders()) {
            if (o.ours() && o.buy() && units > 1 && o.productId() != null && o.productId().equals(pick.productId())
                    && Math.abs(o.price() - price) <= PRICE_EPS && o.amount() == units) {
                units--;
            }
        }
        if (units < 1) {
            return null;
        }
        if (lim.minCycleProfit() > 0 && cycleProfit(p, pick, units, price, false) < lim.minCycleProfit()) {
            tooSmall.add(pick.productId());
            return TOO_SMALL;
        }
        int offers = offersFor(fills, lim.maxHoldDays(), unitsPerOrder(p, budget, lim));
        return new FlipAction.PlaceBuyOrder(pick.productId(), pick.name(), price, units,
                String.format(Locale.US, "best flip: +%.1f each (%.2f%%), ~%,d fill a day, ~%,.0f expected today, offer %d of %d",
                        pick.profitEach(), pick.profitPercent(), (long) fills, pick.expectedProfit(), have + 1,
                        Math.max(offers, have + 1)));
    }

    /** Units one buy order on {@code p} may take: the purse share at the bid, and Hypixel's per-order cap. */
    static long unitsPerOrder(BazaarProduct p, double budget, Limits lim) {
        double bid = FlipPricing.buyPrice(p, false);
        return bid <= 0 ? 0 : Math.min(lim.maxOrderUnits(), (long) Math.floor(budget / bid));
    }

    private static boolean hasOrder(Situation s, String productId, boolean buy) {
        for (FlipOrder o : s.orders()) {
            if (o.ours() && o.buy() == buy && o.productId() != null && o.productId().equals(productId)) {
                return true;
            }
        }
        return false;
    }

    /** Hypixel prices to one decimal. */
    public static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
