package com.killer560.hub.bazaar;

import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarCatalog;
import com.killer560.hub.auction.BazaarOrderParser;
import com.killer560.hub.auction.BazaarOrders;
import com.killer560.hub.auction.BazaarProduct;
import com.killer560.hub.itembrowser.SkyblockItemStackFactory;
import com.killer560.hub.util.ChatColors;
import net.minecraft.ChatFormatting;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Numbers, names and live-product lookups shared by the Bazaar screen's views. */
final class BazaarFormat {

    private static List<BazaarProduct> indexedSource;
    private static Map<String, BazaarProduct> byId = Map.of();
    private static Map<String, BazaarProduct> byName = Map.of();

    private BazaarFormat() {
    }

    private static void index() {
        List<BazaarProduct> source = BazaarApi.getProducts();
        if (source == indexedSource) {
            return;
        }
        Map<String, BazaarProduct> ids = new HashMap<>();
        Map<String, BazaarProduct> names = new HashMap<>();
        for (BazaarProduct p : source) {
            ids.put(p.productId(), p);
            String key = p.displayName().toLowerCase(Locale.ROOT);
            BazaarProduct old = names.get(key);
            // Two names belong to two ids each (Enchanted Hay Bale, Enchanted Carrot on a Stick): keep the busier.
            if (old == null || p.weeklyVolume() > old.weeklyVolume()) {
                names.put(key, p);
            }
        }
        byId = ids;
        byName = names;
        indexedSource = source;
    }

    /** The live product with this id, or null. */
    static BazaarProduct byId(String productId) {
        if (productId == null) {
            return null;
        }
        index();
        return byId.get(productId);
    }

    /**
     * The live product a menu item names. By NAME over the live list rather than through {@link BazaarCatalog#idForName},
     * because two names belong to two ids each and the catalog's pick need not be the one the API lists.
     */
    static BazaarProduct byName(String name) {
        if (name == null) {
            return null;
        }
        index();
        return byName.get(BazaarOrderParser.strip(name).trim().toLowerCase(Locale.ROOT));
    }

    /** The product's display name: live, else the bundled table's, else the id. */
    static String displayName(String productId) {
        BazaarProduct p = byId(productId);
        if (p != null) {
            return p.displayName();
        }
        BazaarCatalog.Entry e = BazaarCatalog.isLoaded() ? BazaarCatalog.get(productId) : null;
        return e != null && e.name() != null ? e.name() : productId;
    }

    static int nameColor(BazaarProduct p) {
        if (p.ultimate()) {
            return 0xFFFF55FF;
        }
        String code = SkyblockItemStackFactory.tierColorCode(p.tier());
        char c = code.length() >= 2 ? code.charAt(1) : 'f';
        ChatFormatting cf = ChatFormatting.getByCode(c);
        Integer rgb = cf != null ? ChatColors.color(cf) : null;
        return 0xFF000000 | (rgb != null ? rgb : 0xFFFFFF);
    }

    /** Coins, compact enough for a column: 4.4, 1,234.5, 123.4k, 12.35M, 1.23B. */
    static String price(double v) {
        // Drawn for every visible row every frame, and prices only change when the API refreshes: formatted once.
        return PRICES.computeIfAbsent(Double.doubleToLongBits(v), k -> formatPrice(v));
    }

    private static final Map<Long, String> PRICES = new BoundedCache<>();
    private static final Map<Long, String> NUMBERS = new BoundedCache<>();
    private static final Map<Long, String> PERCENTS = new BoundedCache<>();

    /** A map that forgets everything when it grows past a few thousand entries (the live list is about 1,800 products). */
    private static final class BoundedCache<K, V> extends java.util.concurrent.ConcurrentHashMap<K, V> {
        @Override
        public V computeIfAbsent(K key, java.util.function.Function<? super K, ? extends V> fn) {
            if (size() > 6000) {
                clear();
            }
            V cached = get(key);
            return cached != null ? cached : super.computeIfAbsent(key, fn);
        }
    }

    private static String formatPrice(double v) {
        double a = Math.abs(v);
        if (a >= 1e9) {
            return String.format(Locale.US, "%.2fB", v / 1e9);
        }
        if (a >= 1e6) {
            return String.format(Locale.US, "%.2fM", v / 1e6);
        }
        return a >= 1e5 ? String.format(Locale.US, "%.1fk", v / 1e3) : String.format(Locale.US, "%,.1f", v);
    }

    static String shortNumber(long n) {
        return NUMBERS.computeIfAbsent(n, k -> formatNumber(n));
    }

    private static String formatNumber(long n) {
        if (n >= 1_000_000_000L) {
            return String.format(Locale.US, "%.2fB", n / 1e9);
        }
        if (n >= 1_000_000L) {
            return String.format(Locale.US, "%.2fM", n / 1e6);
        }
        return n >= 10_000L ? String.format(Locale.US, "%.1fk", n / 1e3) : String.format(Locale.US, "%,d", n);
    }

    static String percent(double v) {
        return PERCENTS.computeIfAbsent(Double.doubleToLongBits(v), k -> formatPercent(v));
    }

    /** "12.3%" up to 9999.9%, then "16.0k%", "16.0M%", "1.6B%", so a margin always fits its column. */
    private static String formatPercent(double v) {
        double a = Math.abs(v);
        if (!Double.isFinite(v)) {
            return "-";
        }
        if (a >= 1e12) {
            return v > 0 ? ">999B%" : "<-999B%";
        }
        if (a >= 1e9) {
            return String.format(Locale.US, "%.1fB%%", v / 1e9);
        }
        if (a >= 1e6) {
            return String.format(Locale.US, "%.1fM%%", v / 1e6);
        }
        return a >= 1e4 ? String.format(Locale.US, "%.1fk%%", v / 1e3) : String.format(Locale.US, "%.1f%%", v);
    }

    static String standingText(BazaarOrderParser.Order o, BazaarProduct live) {
        if (o.full()) {
            return o.claimable() ? "Filled - claim" : "Filled";
        }
        if (o.expired()) {
            return "Expired";
        }
        if (o.claimable()) {
            return "Claimable";
        }
        return switch (BazaarOrders.standing(o, live)) {
            case TOP -> "Top order";
            case MATCHED -> "Matched top";
            case OUTBID -> (o.type() == BazaarOrderParser.Type.BUY ? "Outbid: " : "Undercut: ")
                    + price(o.type() == BazaarOrderParser.Type.BUY ? live.topBuyOrderPrice() : live.topSellOfferPrice());
            case UNKNOWN -> "No live price";
        };
    }

    static int statusColor(BazaarTheme t, BazaarOrderParser.Order o, BazaarProduct live) {
        if (o.full()) {
            return t.green();
        }
        if (o.expired()) {
            return t.red();
        }
        if (o.claimable()) {
            return t.green();
        }
        return switch (BazaarOrders.standing(o, live)) {
            case TOP -> t.green();
            case MATCHED -> t.gold();
            case OUTBID -> t.red();
            case UNKNOWN -> t.faint();
        };
    }

    static String ago(long ms) {
        long s = Math.max(0, (System.currentTimeMillis() - ms) / 1000);
        if (s < 60) {
            return s + "s ago";
        }
        if (s < 3600) {
            return (s / 60) + "m ago";
        }
        return s < 86400 * 2 ? (s / 3600) + "h ago" : (s / 86400) + "d ago";
    }
}
