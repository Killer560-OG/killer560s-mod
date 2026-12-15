package com.killer560.hub.chestvalue;

import com.killer560.hub.hud.SidePanel;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.ContainerOverlayElement;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.util.ItemNbt;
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
    private static final Pattern TITLE = Pattern.compile("You\\s+\\w+");
    private static final Pattern COINS = Pattern.compile("(\\d[\\d,]*(?:\\.\\d+)?)\\s*([kKmMbB])?");
    private static final int PAD = SidePanel.PAD, LINE = 11;
    private static final List<String> SAMPLE = List.of("§lTrade Total", "§7You give: §61.20M", "§7You get: §61.50M",
            "§7Difference: §a+300.0k");

    /** One side's offer: items and coins priced, and how many item stacks had no price. */
    public record Side(double items, long coins, int unpriced) {
        public double total() {
            return items + coins;
        }
    }

    public record Result(Side mine, Side theirs) {
    }

    private static ContainerOverlayElement element;
    private static List<String> lines = List.of();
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

    public static boolean isTradeTitle(String title) {
        return title != null && TITLE.matcher(ChatFormatting.stripFormatting(title).trim()).matches();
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
                || !isTradeTitle(screen.getTitle().getString())) {
            return;
        }
        builtKey = 0;
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            try {
                render(client, container, g);
            } catch (RuntimeException e) {
                LOGGER.error("[TradeTotal] render failed", e);
            }
        });
        ScreenEvents.remove(screen).register(s -> {
            lines = List.of();
            last = null;
        });
    }

    private static void render(Minecraft client, AbstractContainerScreen<?> screen, GuiGraphicsExtractor g) {
        TradeTotalConfig cfg = TradeTotalConfig.getInstance();
        if (!cfg.isEnabled() || !SkyblockGate.allows()) {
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
        key = key * 31 + System.identityHashCode(menu);
        if (key != builtKey) {
            builtKey = key;
            last = compute(menu.slots.subList(0, top).stream().map(sl -> sl.getItem()).toList());
            lines = format(last, cfg.isDifference());
            Font font = client.font;
            int w = 0;
            for (String l : lines) {
                w = Math.max(w, font.width(l));
            }
            panelWidth = w + PAD * 2;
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
        double[] items = new double[2];
        long[] coins = new long[2];
        int[] unpriced = new int[2];
        for (int i = 0; i < slots.size(); i++) {
            ItemStack s = slots.get(i);
            int col = i % 9;
            int side = col < 4 ? 0 : col > 4 ? 1 : -1;
            if (s.isEmpty() || side < 0) {
                continue;
            }
            if (i < 36) {
                double unit = ChestValue.unitValue(s);
                if (unit > 0) {
                    items[side] += unit * s.getCount();
                } else {
                    CompoundTag tag = ItemNbt.view(s);
                    if (tag != null && ItemKeys.id(tag) != null) {
                        unpriced[side] += s.getCount();
                    }
                }
            } else if (coins[side] == 0) {
                coins[side] = coinsOf(s);
            }
        }
        return new Result(new Side(items[0], coins[0], unpriced[0]), new Side(items[1], coins[1], unpriced[1]));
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

    static long parseCoins(String text) {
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

    static List<String> format(Result r, boolean difference) {
        List<String> out = new java.util.ArrayList<>(5);
        out.add("§lTrade Total");
        out.add("§7You give: §6" + coins(r.mine().total()));
        out.add("§7You get: §6" + coins(r.theirs().total()));
        if (difference) {
            double d = r.theirs().total() - r.mine().total();
            out.add("§7Difference: " + (d < 0 ? "§c" : "§a+") + coins(d));
        }
        int unpriced = r.mine().unpriced() + r.theirs().unpriced();
        if (unpriced > 0) {
            out.add("§8" + unpriced + " unpriced");
        }
        return out;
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
