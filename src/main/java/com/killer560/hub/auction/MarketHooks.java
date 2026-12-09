package com.killer560.hub.auction;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** What the market library asks of the features around it; legacy sets each (docs/MODULES.md, "Market library"). */
public final class MarketHooks {

    /** Price Tooltip drops its cached prices when the AH feed changes. */
    public static Runnable pricesChanged = () -> { };
    /** Croesus's Include Essence and its price mode (sell offer) for chest values. */
    public static BooleanSupplier chestEssence = () -> true;
    public static BooleanSupplier chestSellOffer = () -> false;
    /** The custom scoreboard's Mayor line is on (the election is fetched only then). */
    public static BooleanSupplier mayorShown = () -> false;
    /** The sidebar's Bits value and the three powders (-1 unknown), as the custom scoreboard reads them. */
    public static Supplier<String> bitsRaw = () -> null;
    public static Supplier<long[]> powder = () -> new long[] {-1L, -1L, -1L};
    /** The SkyBlock profile changed (the fairy soul store moves its records). */
    public static ProfileChanged profileChanged = (oldKey, newKey, name, id) -> { };

    public interface ProfileChanged {
        void changed(String oldKey, String newKey, String name, String id);
    }

    private MarketHooks() {
    }
}
