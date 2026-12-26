package com.killer560.hub.chestvalue;

import com.killer560.hub.hud.SidePanel;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.ContainerOverlayElement;
import com.killer560.hub.lowball.LowballCalc;
import com.killer560.hub.lowball.LowballConfig;
import com.killer560.hub.lowball.RealSales;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.MenuTitles;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trade Total: in Hypixel's player trade window (titled "You   Partner") a panel sums what each side offers. Items are
 * worth the Price Tooltip's Est. Item Value times their count ({@link ChestValue#unitValue}, no new data path); coins are
 * read from the coin buttons in the bottom two rows. Layout: rows 0-3, columns 0-3 are yours, columns 5-8 theirs. Computed
 * only when a slot, the prices or a setting changed, never per frame.
 */
public final class TradeTotal {

    private static final Logger LOGGER = ModLog.get("killer560smod-tradetotal");
    private static final String ELEMENT_ID = "trade_total_panel";
    private static final Pattern COINS = Pattern.compile("(\\d[\\d,]*(?:\\.\\d+)?)\\s*([kKmMbB])?");
    private static final int PAD = SidePanel.PAD, LINE = 11;
    private static final List<String> SAMPLE = List.of("§lTrade Total", "§7You give: §61.20M", "§7You get: §61.50M",
            "§7Difference: §a+300.0k");

    /** One side's offer: items and coins priced, how many item stacks had no price, and the items as Deal Rating counts them. */
    public record Side(double items, long coins, int unpriced, double rated) {
        public double total() {
            return items + coins;
        }
    }

    public record Result(Side mine, Side theirs, List<ChestValue.Line> theirItems) {
    }

    /** The last trade window as it stood when it closed, for the Trade Log. */
    public record Closed(Result result, String partner, long atMs) {
    }

    private static final int ITEM_LINES = 6;
    private static java.util.function.BooleanSupplier recorder = () -> false;
    private static Closed closed;

    private static ContainerOverlayElement element;
    private static List<String> lines = List.of();
    private static String partnerLine = "";
    private static int panelWidth;
    private static long builtKey;
    private static long lastTouchMs;
    private static Result last;
    private static int computes;

    private TradeTotal() {
    }

    public static void register() {
        element = ContainerOverlayElement.register(ELEMENT_ID, "Trade Total", 150, 40, 10, 30,
                () -> TradeTotalConfig.getInstance().isEnabled(), TradeTotal::drawPanel)
                .previewSize(() -> new int[]{shownWidth(), panelHeight()}).clampOnScreen();
        ScreenEvents.AFTER_INIT.register(TradeTotal::onScreenInit);
    }

    /** While {@code wanted} holds, trade windows are summed with the panel off too, so {@link #lastClosed} has them. */
    public static void keepClosed(java.util.function.BooleanSupplier wanted) {
        recorder = wanted;
    }

    public static Closed lastClosed() {
        return closed;
    }

    /** What you give as a percent of what you get, or -1 while either side is worth nothing. */
    public static int paidPercent(Result r) {
        double give = r.mine().rated() + r.mine().coins(), get = r.theirs().rated() + r.theirs().coins();
        return give <= 0 || get <= 0 ? -1 : (int) Math.round(give * 100.0 / get);
    }

    /** "Lowball" at or under {@code lowballAt} percent, "Fair" up to 100, else "Overpay". */
    public static String verdict(int percent, int lowballAt) {
        return percent <= lowballAt ? "Lowball" : percent <= 100 ? "Fair" : "Overpay";
    }

    /** The width drawn now: the live list's, or the sample's once the menu has closed. */
    private static int shownWidth() {
        if (panelWidth > 0 && !lines.isEmpty()) {
            return panelWidth;
        }
        return com.killer560.hub.hud.HudText.width(SAMPLE) + PAD * 2;
    }

    private static int panelHeight() {
        return (lines.isEmpty() ? SAMPLE : lines).size() * LINE + SidePanel.RULE + PAD * 2;
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> container) || !(container.getMenu() instanceof ChestMenu)
                || !MenuTitles.isTrade(screen.getTitle().getString())) {
            return;
        }
        builtKey = 0;
        last = null;
        String partner = ChatFormatting.stripFormatting(screen.getTitle().getString()).trim().replaceFirst("^You\\s+", "");
        partnerLine = partnerLine(client, partner);
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            try {
                render(client, container, g);
            } catch (RuntimeException e) {
                LOGGER.error("[TradeTotal] render failed", e);
            }
        });
        ScreenEvents.remove(screen).register(s -> {
            if (last != null) {
                closed = new Closed(last, partner, System.currentTimeMillis());
            }
            lines = List.of();
            last = null;
        });
    }

    private static void render(Minecraft client, AbstractContainerScreen<?> screen, GuiGraphicsExtractor g) {
        TradeTotalConfig cfg = TradeTotalConfig.getInstance();
        if (!(cfg.isEnabled() || recorder.getAsBoolean()) || !SkyblockGate.allows()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastTouchMs > 10_000L) {
            lastTouchMs = now;
            PriceData.touchFromOtherFeature();
        }
        AbstractContainerMenu menu = screen.getMenu();
        int top = Math.max(0, menu.slots.size() - 36);
        long sig = 7;
        for (int i = 0; i < top; i++) {
            ItemStack s = menu.slots.get(i).getItem();
            sig = sig * 31 + System.identityHashCode(s) * 3L + s.getCount();
        }
        long key = sig * 31 + TradeTotalConfig.version();
        key = key * 31 + PriceData.generation();
        key = key * 31 + PriceTooltipConfig.getInstance().getValueMode().ordinal();
        key = key * 31 + (cfg.isLowballValue() ? RealSales.generation() * 31 + LowballConfig.getInstance().getBasis().ordinal() : -1);
        key = key * 31 + System.identityHashCode(menu);
        if (key != builtKey) {
            builtKey = key;
            last = compute(menu.slots.subList(0, top).stream().map(sl -> sl.getItem()).toList());
            lines = format(last, cfg);
            Font font = client.font;
            int w = 0;
            for (String l : lines) {
                w = Math.max(w, font.width(l));
            }
            panelWidth = w + PAD * 2;
        }
        if (!cfg.isEnabled()) {
            return;
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int x = acc.killer560smod$getLeftPos() - panelWidth - 4;
        if (x < 0) {
            x = acc.killer560smod$getLeftPos() + 176 + 4;
        }
        g.nextStratum();
        element.draw(g, x, acc.killer560smod$getTopPos(), panelWidth, panelHeight(), TradeTotal::drawPanel);
    }

    /** Sums both sides of a trade container's slots (index = row * 9 + column); pure, no screen needed. */
    public static Result compute(List<ItemStack> slots) {
        computes++;
        boolean lowball = TradeTotalConfig.getInstance().isLowballValue();
        double[] items = new double[2];
        double[] rated = new double[2];
        long[] coins = new long[2];
        long[] buttonCoins = new long[2];
        int[] unpriced = new int[2];
        List<ItemStack> theirStacks = new java.util.ArrayList<>(16);
        for (int i = 0; i < slots.size(); i++) {
            ItemStack s = slots.get(i);
            int col = i % 9;
            int side = col < 4 ? 0 : col > 4 ? 1 : -1;
            if (s.isEmpty() || side < 0) {
                continue;
            }
            if (i < 36) {
                CompoundTag tag = ItemNbt.view(s);
                boolean hasId = tag != null && ItemKeys.id(tag) != null;
                // Coins offered sit in the grid as an id-less head named "100k coins"; its stack size is only decoration.
                long offered = hasId ? 0 : parseCoins(s.getHoverName().getString());
                if (offered > 0) {
                    coins[side] += offered;
                    continue;
                }
                if (side == 1) {
                    theirStacks.add(s);
                }
                double unit = ChestValue.unitValue(s);
                if (unit > 0) {
                    items[side] += unit * s.getCount();
                    rated[side] += s.getCount() * (!lowball ? unit : LowballCalc.market(tag,
                            ItemKeys.priceKey(tag, s.getHoverName().getString()), LowballConfig.getInstance().getBasis()));
                } else if (hasId) {
                    unpriced[side] += s.getCount();
                }
            } else if (buttonCoins[side] == 0) {
                buttonCoins[side] = coinsOf(s);
            }
        }
        for (int side = 0; side < 2; side++) {
            if (coins[side] == 0) {
                coins[side] = buttonCoins[side];
            }
        }
        return new Result(new Side(items[0], coins[0], unpriced[0], rated[0]), new Side(items[1], coins[1], unpriced[1], rated[1]),
                ChestValue.compute(theirStacks, ChestValueConfig.Sort.VALUE, ITEM_LINES).lines());
    }

    /** The coins a coin button offers: the first number on its name or lore line that mentions coins (1,500 / 2.5k / 1m), else 0. */
    static long coinsOf(ItemStack s) {
        long v = parseCoins(s.getHoverName().getString());
        ItemLore lore = s.get(DataComponents.LORE);
        if (v == 0 && lore != null) {
            for (var line : lore.lines()) {
                v = parseCoins(line.getString());
                if (v > 0) {
                    break;
                }
            }
        }
        return v;
    }

    public static long parseCoins(String text) {
        String t = ChatFormatting.stripFormatting(text);
        if (t == null || !t.toLowerCase(Locale.ROOT).contains("coin")) {
            return 0;
        }
        Matcher m = COINS.matcher(t);
        if (!m.find()) {
            return 0;
        }
        double n = Double.parseDouble(m.group(1).replace(",", ""));
        String u = m.group(2);
        double mult = u == null ? 1 : switch (u.toLowerCase(Locale.ROOT)) {
            case "k" -> 1e3;
            case "m" -> 1e6;
            default -> 1e9;
        };
        return Math.round(n * mult);
    }

    private static String coins(double v) {
        return DungeonChestValuer.formatCoins(Math.round(v));
    }

    static List<String> format(Result r, TradeTotalConfig cfg) {
        List<String> out = new java.util.ArrayList<>(12);
        out.add("§lTrade Total");
        if (cfg.isPartnerInfo() && !partnerLine.isEmpty()) {
            out.add(partnerLine);
        }
        out.add("§7You give: §6" + coins(r.mine().total()));
        out.add("§7You get: §6" + coins(r.theirs().total()));
        if (cfg.isDifference()) {
            double d = r.theirs().total() - r.mine().total();
            out.add("§7Difference: " + (d < 0 ? "§c" : "§a+") + coins(d));
        }
        int pct = paidPercent(r);
        if (cfg.isDealRating() && pct >= 0) {
            String v = verdict(pct, cfg.getLowballPercent());
            String c = v.equals("Lowball") ? "§a" : v.equals("Fair") ? "§e" : "§c";
            String by = cfg.isLowballValue() ? "§8 by " + LowballConfig.getInstance().getBasis().label : "";
            out.add("§7You pay: " + c + pct + "% §7of value §8(" + c + v + by + "§8)");
        }
        if (cfg.isItemValues()) {
            for (ChestValue.Line l : r.theirItems()) {
                out.add("§7" + l.count() + "x §f" + ChestValue.clip(l.name()) + "  " + (l.value() < 0 ? "§8?" : "§6" + coins(l.value())));
            }
        }
        int unpriced = r.mine().unpriced() + r.theirs().unpriced();
        if (unpriced > 0) {
            out.add("§8" + unpriced + " unpriced");
        }
        return out;
    }

    /** Partner Info: who the partner is to him, from what the mod already holds (friends list, party, tab list). */
    private static String partnerLine(Minecraft client, String name) {
        boolean friend = com.killer560.hub.modules.Modules.installed("lib-social")
                && com.killer560.hub.social.FriendsListConfig.getInstance().byName(name) != null;
        boolean party = com.killer560.hub.leapmenu.PartyTracker.teammates().stream().anyMatch(name::equalsIgnoreCase);
        net.minecraft.client.multiplayer.PlayerInfo info = client.getConnection() == null ? null
                : client.getConnection().getPlayerInfo(name);
        return partnerLine(name, friend, party, info != null && info.getProfile().id().version() == 1);
    }

    /** A Hypixel nick carries a version-1 tab id ({@link com.killer560.hub.util.PlayerKind#isPersonId}). */
    public static String partnerLine(String name, boolean friend, boolean party, boolean nicked) {
        List<String> tags = new java.util.ArrayList<>(3);
        if (friend) tags.add("§afriend");
        if (party) tags.add("§bparty");
        if (tags.isEmpty()) tags.add("§7stranger");
        if (nicked) tags.add("§cnicked");
        return "§7Partner: §f" + name + " §8(" + String.join("§8, ", tags) + "§8)";
    }

    private static void drawPanel(GuiGraphicsExtractor g, int x, int y) {
        Font font = Minecraft.getInstance().font;
        List<String> ls = lines.isEmpty() ? SAMPLE : lines;
        int w = shownWidth();
        SidePanel.frame(g, x, y, w, panelHeight());
        SidePanel.rule(g, x, y + PAD + LINE - 1, w);
        int title = ThemeAccent.onDark(ThemeAccent.light(0xFFFFAA00));
        for (int i = 0; i < ls.size(); i++) {
            g.text(font, ls.get(i), x + PAD, y + PAD + i * LINE + (i == 0 ? 0 : SidePanel.RULE), i == 0 ? title : 0xFFFFFFFF, true);
        }
    }

    // Testkit hooks.
    public static Result lastResultForTest() {
        return last;
    }

    public static List<String> linesForTest() {
        return lines;
    }

    public static int computesForTest() {
        return computes;
    }
}
