package com.killer560.hub.lowball;

import com.killer560.hub.ahflip.AhFlipPricing;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.pricetooltip.ItemValueCalc;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import com.killer560.hub.pricetooltip.PriceTooltipFeature;
import com.killer560.hub.util.CoinText;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.LegacyTrade;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.item.ItemStack;

/**
 * Lowball Calculator: {@code /lowball} prices the held item (or a typed price) and prints the offer range, what a resale
 * leaves after tax and the profit at each end; an optional Price Tooltip line shows the range on hover. Information only.
 */
public final class LowballCalc {

    public static final String FEATURE = "Lowball";
    private static final double BAZAAR_TAX = 0.0125;
    private static final long MAX_PRICE = 1_000_000_000_000L;

    /** The offers at the low and high percent of {@code market}, what a resale at market leaves, and the profit at each offer. */
    public record Quote(double market, long low, long high, long resale) {
        public long profitLow() {
            return resale - low;
        }

        public long profitHigh() {
            return resale - high;
        }
    }

    private LowballCalc() {
    }

    public static void register() {
        PriceTooltipFeature.addExtra(LowballCalc::tooltipLine);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("lowball")
                        .executes(c -> {
                            held();
                            return 1;
                        })
                        .then(ClientCommands.argument("price", StringArgumentType.greedyString()).executes(c -> {
                            typed(StringArgumentType.getString(c, "price"));
                            return 1;
                        }))));
    }

    /** {@code bazaar}: the resale is a Bazaar sell offer (1.25% tax) instead of a BIN (listing fee and collection tax). */
    public static Quote quote(double market, int lowPercent, int highPercent, boolean bazaar) {
        long whole = Math.round(market);
        long resale = bazaar ? Math.round(market * (1 - BAZAAR_TAX)) : AhFlipPricing.netOfSale(whole);
        return new Quote(market, Math.round(market * lowPercent / 100.0), Math.round(market * highPercent / 100.0), resale);
    }

    /** One unit's market value on {@code basis}, 0 for no Skyblock id or no price. */
    public static double market(CompoundTag tag, String key, LowballConfig.Basis basis) {
        if (basis == LowballConfig.Basis.REAL_SALES) {
            return RealSales.value(tag, key);
        }
        double value = ItemValueCalc.compute(tag, key, PriceTooltipConfig.getInstance().getValueMode()).total();
        if (basis == LowballConfig.Basis.ITEM_VALUE) {
            return value;
        }
        Double bin = PriceData.lowestBin(key), avg = PriceData.average(key, 3);
        double b = bin == null ? 0 : bin, a = avg == null ? 0 : avg;
        if (basis == LowballConfig.Basis.SAFE && a > 0 && b > 0) {
            return Math.min(a, b);
        }
        return b > 0 ? b : a > 0 && basis == LowballConfig.Basis.SAFE ? a : value;
    }

    private static Component tooltipLine(ItemStack stack, CompoundTag tag) {
        LowballConfig cfg = LowballConfig.getInstance();
        if (!cfg.isCalculator() || !cfg.isTooltipLine() || LegacyTrade.is(stack) || ItemNbt.isSoulbound(stack)) {
            return null;
        }
        String key = ItemKeys.priceKey(tag, stack.getHoverName().getString());
        double market = market(tag, key, cfg.getBasis()) * Math.max(1, stack.getCount());
        if (market <= 0) {
            return null;
        }
        Quote q = quote(market, cfg.getLowPercent(), cfg.getHighPercent(), PriceData.isBazaarProduct(key));
        return Component.literal("§eLowball " + cfg.getLowPercent() + "-" + cfg.getHighPercent() + "%: §b" + coins(q.low())
                + " - " + coins(q.high()) + " Coins");
    }

    private static void held() {
        Minecraft mc = Minecraft.getInstance();
        if (!ready() || mc.player == null) {
            return;
        }
        ItemStack s = mc.player.getMainHandItem();
        CompoundTag tag = s.isEmpty() ? null : ItemNbt.view(s);
        if (tag == null || ItemKeys.id(tag) == null || LegacyTrade.is(s)) {
            ModChat.send(FEATURE, ModChat.bad("Hold a Skyblock item, or type a price: /lowball 120m"));
            return;
        }
        if (ItemNbt.isSoulbound(s)) {
            ModChat.send(FEATURE, ModChat.bad(s.getHoverName().getString() + " is soulbound and cannot be traded."));
            return;
        }
        PriceData.touchFromOtherFeature();
        if (LowballConfig.getInstance().getBasis() == LowballConfig.Basis.REAL_SALES) {
            // Valued once first: that asks for the recent sales, so the offer waits for them instead of printing without.
            market(tag, ItemKeys.priceKey(tag, s.getHoverName().getString()), LowballConfig.Basis.REAL_SALES);
            RealSales.ready(tag).thenRun(() -> mc.execute(() -> offer(s, tag)));
        } else {
            offer(s, tag);
        }
    }

    private static void offer(ItemStack s, CompoundTag tag) {
        LowballConfig cfg = LowballConfig.getInstance();
        String key = ItemKeys.priceKey(tag, s.getHoverName().getString());
        double market = market(tag, key, cfg.getBasis()) * s.getCount();
        if (market <= 0) {
            ModChat.send(FEATURE, ModChat.bad("No price known for " + s.getHoverName().getString() + " yet."));
            return;
        }
        print(s.getHoverName().getString() + (s.getCount() > 1 ? " x" + s.getCount() : ""), cfg.getBasis().label,
                quote(market, cfg.getLowPercent(), cfg.getHighPercent(), PriceData.isBazaarProduct(key)));
    }

    private static void typed(String text) {
        if (!ready()) {
            return;
        }
        Long price = CoinText.parse(text.trim(), MAX_PRICE);
        if (price == null || price <= 0) {
            ModChat.send(FEATURE, ModChat.bad("Not a price: " + text + " (try 120m, 2.5b or 850k)"));
            return;
        }
        LowballConfig cfg = LowballConfig.getInstance();
        print(coins(price), "typed", quote(price, cfg.getLowPercent(), cfg.getHighPercent(), false));
    }

    private static boolean ready() {
        if (!LowballConfig.getInstance().isCalculator()) {
            ModChat.send(FEATURE, ModChat.bad("Lowball Calculator is off (Items > Lowball Calculator)."));
            return false;
        }
        return SkyblockGate.allows();
    }

    private static void print(String what, String basis, Quote q) {
        LowballConfig cfg = LowballConfig.getInstance();
        ModChat.send(FEATURE, ModChat.text(what + ": market "), ModChat.value(coins(Math.round(q.market()))),
                ModChat.dim(" (" + basis + ")"));
        ModChat.send(FEATURE, ModChat.text("Offer " + cfg.getLowPercent() + "%: "), copies(q.low()),
                ModChat.text("  " + cfg.getHighPercent() + "%: "), copies(q.high()));
        ModChat.send(FEATURE, ModChat.text("Resale after tax "), ModChat.value(coins(q.resale())), ModChat.text(": profit "),
                signed(q.profitLow()), ModChat.text(" to "), signed(q.profitHigh()));
    }

    /** The amount, copied whole to the clipboard on a click (to paste into the coin sign). */
    private static Component copies(long amount) {
        String plain = Long.toString(amount);
        return ModChat.value(coins(amount)).withStyle(st -> st.withClickEvent(new ClickEvent.CopyToClipboard(plain))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to copy " + plain))));
    }

    static Component signed(long v) {
        return v < 0 ? ModChat.bad(coins(v)) : ModChat.good("+" + coins(v));
    }

    static String coins(long v) {
        return DungeonChestValuer.formatCoins(v);
    }
}
