package com.killer560.hub.bazaaradvisor;

import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarProduct;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.bazaarflip.BazaarFlipMenus;
import com.killer560.hub.bazaarflip.BazaarFlipNpcLimit;
import com.killer560.hub.bazaarflip.autopilot.FlipPricing;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.List;
import java.util.Locale;

/**
 * Bazaar Advisor: from the answers in {@link BazaarAdvisorConfig}, prints one recommendation in chat each time a Bazaar
 * menu opens. Prices, quantities and the one-day sellable volume are worked out by {@link FlipPricing}.
 */
public final class BazaarAdvisorFeature {

    private static final String CHAT = "Bazaar Advisor";

    /** The screen the advice was last given for: one line per menu open, not one per tick. */
    private static AbstractContainerScreen<?> advisedScreen;

    private BazaarAdvisorFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("BazaarAdvisorFeature.tick", BazaarAdvisorFeature::tick));
        BazaarApi.FEED.neededBy("Bazaar Advisor", () -> BazaarAdvisorConfig.getInstance().isEnabled());
    }

    private static void tick(Minecraft client) {
        try {
            if (!BazaarAdvisorConfig.getInstance().isEnabled() || !(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) {
                return;
            }
            if (screen == advisedScreen) {
                return;
            }
            // Marked first so a screen is looked at once, even when the read throws.
            advisedScreen = screen;
            if (!BazaarFlipMenus.titleOf(screen).startsWith("Bazaar")) {
                return;
            }
            advise(screen.getMenu());
        } catch (RuntimeException e) {
            // A bad read must never stop the game's tick; the advisor just says nothing for this menu.
        }
    }

    /** Prints the current recommendation for the open Bazaar menu. Also used by the setup screen's summary. */
    public static void advise(AbstractContainerMenu menu) {
        List<BazaarProduct> products = BazaarApi.getProducts();
        if (products == null || products.isEmpty()) {
            ModChat.send(CHAT, ModChat.dim("No Bazaar prices loaded yet - open the menu again in a moment."));
            return;
        }
        BazaarAdvisorConfig cfg = BazaarAdvisorConfig.getInstance();
        Double purse = BazaarFlipFeature.readPurse();
        if (purse == null) {
            // No Purse line here (a dungeon, Kuudra): the last one seen sizes the pick. Unknown is never unlimited.
            purse = BazaarFlipFeature.lastPurse();
            if (purse == null) {
                ModChat.send(CHAT, ModChat.dim("No pick: your purse has not been on the scoreboard yet."));
                return;
            }
            ModChat.log(CHAT, ModChat.text("No Purse line on the scoreboard here: sized by the last purse it showed, "
                    + money(purse) + "."));
        }
        Recommendation r = recommend(products, cfg, menu, purse);
        if (r == null) {
            ModChat.send(CHAT, ModChat.text("Nothing is worth buying with your settings right now ("),
                    ModChat.dim(cfg.summary() + ")."));
            return;
        }
        ModChat.send(CHAT, ModChat.text("Buy "), ModChat.value(String.format(Locale.US, "%,d", r.units()) + " " + r.name()),
                ModChat.text(" - " + r.buyLabel() + " at ~" + money(r.buy()) + " each, " + r.sellLabel() + " at ~" + money(r.sell())
                        + " for +" + money(r.profitEach()) + " each (" + String.format(Locale.US, "%.1f", r.profitPercent()) + "%)."));
        ModChat.send(CHAT, ModChat.dim("Spend ~" + money(r.spend()) + ". Expected profit ~" + money(r.expectedProfit())
                + " from ~" + String.format(Locale.US, "%,d", r.expectedSold()) + " sold in a day. " + r.capNote()
                + " Settings: " + cfg.summary() + "."));
    }

    /**
     * The best product for these answers, or null when nothing is profitable under them. A null {@code purse} sizes with
     * no purse cap: for a caller that is not about the purse, never for a purse that could not be read.
     */
    public static Recommendation recommend(List<BazaarProduct> products, BazaarAdvisorConfig cfg, AbstractContainerMenu menu, Double purse) {
        // The Reserve and Min Profit Per Cycle rows of the Advisor's card, kept in the Flipper's file.
        com.killer560.hub.bazaarflip.BazaarFlipConfig limits = com.killer560.hub.bazaarflip.BazaarFlipConfig.getInstance();
        Double budget = purse == null ? null : purse * (100 - limits.getAutopilotReservePercent()) / 100.0;
        FlipPricing.Pick p = FlipPricing.best(products, answers(cfg), lookups(menu), budget, null,
                limits.getMinProfitPerCycle());
        if (p == null) {
            return null;
        }
        return new Recommendation(p.productId(), p.name(), p.units(), p.buy(), p.sell(), p.profitEach(), p.profitPercent(),
                p.expectedProfit(), p.expectedSold(), p.buyLabel(), p.sellLabel(), p.capNote() + holdNote(products, cfg, p));
    }

    /** ";  ~3h hold, 40,000/h" while Hold Time Scoring is on, else "". */
    private static String holdNote(List<BazaarProduct> products, BazaarAdvisorConfig cfg, FlipPricing.Pick p) {
        if (!com.killer560.hub.fliphub.FlipSpeed.on()) {
            return "";
        }
        for (BazaarProduct bp : products) {
            if (bp.productId().equals(p.productId())) {
                return ";" + com.killer560.hub.fliphub.FlipSpeed.note(com.killer560.hub.fliphub.FlipSpeed.verdict(com.killer560.hub.fliphub.FlipHub.Side.BAZAAR, p.productId(), p.expectedProfit(),
                        FlipPricing.holdHours(bp, answers(cfg), p)));
            }
        }
        return "";
    }

    /** The stored /bzflip answers as the pricing model's flags. */
    public static FlipPricing.Answers answers(BazaarAdvisorConfig cfg) {
        return new FlipPricing.Answers(cfg.getMode() == BazaarAdvisorConfig.Mode.NPC,
                cfg.getGoal() == BazaarAdvisorConfig.Goal.PROFIT_PERCENT,
                cfg.getBuyMethod() == BazaarAdvisorConfig.BuyMethod.INSTA_BUY,
                cfg.getSellMethod() == BazaarAdvisorConfig.SellMethod.INSTA_SELL);
    }

    /** NPC price and stack size from the item repository, inventory room from {@code menu} (no cap when null), the
     *  NPC room from {@link BazaarFlipNpcLimit}. */
    public static FlipPricing.Lookups lookups(AbstractContainerMenu menu) {
        return new FlipPricing.Lookups() {
            @Override
            public Double npcPrice(String productId) {
                SkyblockItemEntry entry = SkyblockItemRepository.findById(productId);
                return entry == null ? null : entry.npcSellPrice();
            }

            @Override
            public int stackSize(String productId) {
                // Hypixel's own stacking, not the vanilla material's: BazaarStackSizes.
                return com.killer560.hub.bazaarflip.BazaarStackSizes.of(productId);
            }

            @Override
            public long orderLimit(String productId) {
                return com.killer560.hub.bazaarflip.BazaarStackSizes.orderLimitOf(productId);
            }

            @Override
            public long room(String productId, String displayName, int stackSize) {
                return menu == null ? -1 : Math.max(0, BazaarFlipMenus.roomFor(menu, productId, displayName, stackSize));
            }

            @Override
            public double npcRemaining() {
                return BazaarFlipNpcLimit.remaining();
            }
        };
    }

    private static String money(double coins) {
        return String.format(Locale.US, "%,.1f", coins);
    }

    /** One recommendation: what to buy, how many, both prices, the profit, and what the sales can absorb in a day. */
    public record Recommendation(String productId, String name, long units, double buy, double sell, double profitEach,
                                 double profitPercent, double expectedProfit, long expectedSold, String buyLabel,
                                 String sellLabel, String capNote) {

        public double spend() {
            return units * buy;
        }
    }
}
