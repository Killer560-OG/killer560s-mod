package com.killer560.hub.pricetooltip;

import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Price Tooltip: appends price lines to a Skyblock item's tooltip, hooked at the RETURN of getTooltipFromItem and
 * getTooltipFromContainerItem. A hovered stack's lines are built once and cached against its data tag, count, Shift, the price
 * generation and the settings, so a frame is a few compares and a list copy. Every entry point swallows its throwables.
 */
public final class PriceTooltipFeature {

    private static volatile Boolean shiftOverride = null;

    private record Entry(CompoundTag tag, int count, boolean shift, long gen, long stamp, List<Component> lines) {
    }

    private static final int CACHE_SIZE = 4;
    private static final Entry[] CACHE = new Entry[CACHE_SIZE];
    private static int nextSlot = 0;

    private PriceTooltipFeature() {
    }

    /** Settings or the museum changed: every cached tooltip is rebuilt on its next frame. */
    public static void invalidate() { PriceTooltipConfig.invalidate(); }

    /** {@code lines} with this feature's lines appended, or null to leave the tooltip as it is. */
    public static List<Component> append(ItemStack stack, List<Component> lines) {
        try {
            if (stack == null || stack.isEmpty() || lines == null || lines.isEmpty() || !PriceTooltipConfig.getInstance().isEnabled()) return null;
            CompoundTag tag = ItemNbt.view(stack);
            if (tag == null || !tag.contains("id")) return null;
            PriceData.touch();
            List<Component> mine = linesFor(stack, tag);
            if (mine.isEmpty()) return null;
            // Idempotent: getTooltipFromContainerItem reaches getTooltipFromItem, so both hooks see one list.
            for (Component line : lines) {
                if (line == mine.get(0)) return null;
            }
            List<Component> out = new ArrayList<>(lines.size() + mine.size());
            out.addAll(lines);
            out.addAll(mine);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The lines of the last tooltip a mod screen drew through {@link #drawItemTooltip}; read by the testkit. */
    public static volatile List<Component> lastDrawnLines = List.of();

    /** Draws {@code stack}'s tooltip for a mod screen that shows items itself: vanilla's lines plus this feature's, once, built here so no hook is needed. */
    public static void drawItemTooltip(net.minecraft.client.gui.GuiGraphicsExtractor g, net.minecraft.client.gui.Font font,
                                       ItemStack stack, int x, int y) {
        Minecraft mc = Minecraft.getInstance();
        List<Component> lines = net.minecraft.client.gui.screens.Screen.getTooltipFromItem(mc, stack);
        List<Component> withPrices = append(stack, lines);
        if (withPrices != null) {
            lines = withPrices;
        }
        lastDrawnLines = lines;
        g.setTooltipForNextFrame(font, lines, stack.getTooltipImage(), x, y,
                stack.get(net.minecraft.core.component.DataComponents.TOOLTIP_STYLE));
    }

    private static final List<java.util.function.BiFunction<ItemStack, CompoundTag, Component>> EXTRAS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Another feature's line under the price lines (null for none); it calls {@link #invalidate} when its settings change. */
    public static void addExtra(java.util.function.BiFunction<ItemStack, CompoundTag, Component> line) {
        EXTRAS.add(line);
    }

    /** This feature's lines for a stack (cached), empty when it has none. */
    public static List<Component> linesFor(ItemStack stack, CompoundTag tag) {
        boolean shift = shiftDown();
        long gen = PriceData.generation();
        long stamp = PriceTooltipConfig.stamp();
        int count = stack.getCount();
        synchronized (CACHE) {
            for (Entry e : CACHE) {
                if (e != null && e.tag == tag && e.count == count && e.shift == shift && e.gen == gen && e.stamp == stamp) {
                    return e.lines;
                }
            }
        }
        List<Component> built = build(stack, tag, shift);
        synchronized (CACHE) {
            CACHE[nextSlot] = new Entry(tag, count, shift, gen, stamp, built);
            nextSlot = (nextSlot + 1) % CACHE_SIZE;
        }
        return built;
    }

    private static List<Component> build(ItemStack stack, CompoundTag tag, boolean shift) {
        PriceTooltipConfig cfg = PriceTooltipConfig.getInstance();
        List<Component> out = new ArrayList<>();
        String id = ItemKeys.id(tag);
        if (id == null) return List.of();
        String key = ItemKeys.priceKey(tag, stack.getHoverName().getString());
        PriceData.ItemInfo info = PriceData.item(id);
        // A stack shows the whole price and the unit price on every line, Shift or not.
        int mult = Math.max(1, stack.getCount());

        if (cfg.isNpcPrice() && info != null && info.npcPrice() != null && info.npcPrice() > 0) {
            out.add(price("NPC Sell Price", info.npcPrice(), mult));
        }
        if (com.killer560.hub.util.LegacyTrade.is(stack)) {
            return out; // no market takes it: only /legacytrades does
        }
        boolean bazaar = PriceData.isBazaarProduct(key);
        if (cfg.isBazaar() && bazaar) {
            Double buy = PriceData.bazaarBuy(key);
            Double sell = PriceData.bazaarSell(key);
            out.add(price("Bazaar Buy", buy == null ? 0 : buy, mult));
            out.add(price("Bazaar Sell", sell == null ? 0 : sell, mult));
        }
        if (!bazaar) {
            Double lbin = PriceData.lowestBin(key);
            if (cfg.isLowestBin() && lbin != null) {
                out.add(price("Lowest BIN Price", lbin, mult));
            }
            Double avg = PriceData.average(key, cfg.getAverageDays());
            if (cfg.isAverageBin() && avg != null) {
                out.add(price(cfg.getAverageDays() + " Day Avg. Price", avg, mult));
            }
            if (cfg.isEstimatedValue()) {
                ItemValueCalc.Result r = ItemValueCalc.compute(tag, key, cfg.getValueMode());
                if (r.total() > 0) {
                    out.add(Component.literal("§eEst. Item Value: §b" + coins(r.total()) + " Coins"));
                    boolean showParts = cfg.getBreakdown() == PriceTooltipConfig.When.ALWAYS
                            || (cfg.getBreakdown() == PriceTooltipConfig.When.SHIFT && shift);
                    if (showParts && r.parts().size() > 1) {
                        for (ItemValueCalc.Part p : r.parts()) {
                            out.add(Component.literal(" §8- §7" + p.label() + ": §b" + coins(p.value())));
                        }
                    }
                }
            }
        }
        for (var extra : EXTRAS) {
            Component line = extra.apply(stack, tag);
            if (line != null) {
                out.add(line);
            }
        }
        if (cfg.isObtained()) {
            String date = obtainedDate(tag);
            if (date != null) {
                out.add(Component.literal("§eObtained: §c" + date));
            }
        }
        if (cfg.isMuseum() && info != null && info.museumCategory() != null) {
            String label = "§eMuseum (" + title(info.museumCategory()) + ")";
            Boolean donated = MuseumDonations.isDonated(id, info);
            out.add(Component.literal(donated == null ? label : label + ": " + (!donated ? "§cNot Donated" : MuseumDonations.isBorrowed(id, info) ? "§eBorrowed" : "§bDonated")));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    /** {@code unit} is one item's price; a stack reads "total Coins (64x unit each)". */
    private static Component price(String label, double unit, int mult) {
        String s = "§e" + label + ": §b" + coins(unit * mult) + " Coins";
        return Component.literal(mult > 1 ? s + " §8(" + mult + "x " + coins(unit) + " each)" : s);
    }


    private static final ThreadLocal<DecimalFormat> EXACT = ThreadLocal.withInitial(
            () -> new DecimalFormat("#,##0.0", DecimalFormatSymbols.getInstance(Locale.US)));

    /** "5,900,000.0" (Exact) or "5.9M" (Short). */
    public static String coins(double v) {
        if (PriceTooltipConfig.getInstance().getNumberFormat() == PriceTooltipConfig.NumberFormat.SHORT) return shortCoins(v);
        return EXACT.get().format(v);
    }

    static String shortCoins(double v) {
        double a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 1e9) return sign + trim(a / 1e9) + "B";
        if (a >= 1e6) return sign + trim(a / 1e6) + "M";
        return a >= 1e3 ? sign + trim(a / 1e3) + "k" : sign + trim(a);
    }

    private static String trim(double v) {
        String s = String.format(Locale.US, "%.2f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US);
    private static final DateTimeFormatter LEGACY = DateTimeFormatter.ofPattern("M/d/yy h:mm a", Locale.US);

    /** {@code timestamp} as "April 24, 2026" in this computer's time zone, or null. Items carry epoch milliseconds as a long; very old ones a UTC string. */
    public static String obtainedDate(CompoundTag tag) {
        Tag t = tag.get("timestamp");
        Instant when = null;
        if (t instanceof NumericTag n) {
            long ms = n.longValue();
            if (ms > 0) {
                when = Instant.ofEpochMilli(ms < 100_000_000_000L ? ms * 1000 : ms);
            }
        } else if (t instanceof StringTag s) {
            try {
                when = LocalDateTime.parse(s.value().trim().toUpperCase(Locale.ROOT), LEGACY).toInstant(ZoneOffset.UTC);
            } catch (Exception ignored) {
                // Unknown shape: no line.
            }
        }
        return when == null ? null : SHOWN.format(when.atZone(ZoneId.systemDefault()));
    }

    private static String title(String upper) {
        StringBuilder sb = new StringBuilder();
        for (String w : upper.toLowerCase(Locale.ROOT).split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    private static boolean shiftDown() {
        Boolean o = shiftOverride;
        if (o != null) return o;
        try {
            var window = Minecraft.getInstance().getWindow();
            return KeyUtil.isKeyDown(window, com.killer560.hub.util.Keys.LEFT_SHIFT) || KeyUtil.isKeyDown(window, com.killer560.hub.util.Keys.RIGHT_SHIFT);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Testkit: pretend Shift is (true) or is not (false) held; null goes back to the keyboard. */
    public static void setShiftForTest(Boolean down) { shiftOverride = down; }
}
