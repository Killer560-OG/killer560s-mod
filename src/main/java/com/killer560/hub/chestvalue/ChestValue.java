package com.killer560.hub.chestvalue;

import com.killer560.hub.hud.SidePanel;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.ContainerOverlayElement;
import com.killer560.hub.hud.RowHover;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.pricetooltip.ItemValueCalc;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.pricetooltip.PriceTooltipConfig;
import com.killer560.hub.storageoverlay.StoragePages;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chest Value (killer560, 2026-11-18: "a thing for chests that shows the value of the chest and all items in it"): over a
 * plain item container (island chest, Ender Chest page, Backpack, optionally any other) a panel lists what is inside with
 * each line's value, highest first, and the total on top. A stack is worth what the Price Tooltip's Est. Item Value says
 * ({@link ItemValueCalc}, its Value Mode) times its count. Computed only when a slot's stack, the prices or a setting
 * changed, never per frame. Edit HUD places "Chest Value (Chests)" and "Chest Value (Storage)"; beside the container by default.
 */
public final class ChestValue {

    private static final Logger LOGGER = ModLog.get("killer560smod-chestvalue");
    private static final String ELEMENT_ID = "chest_value_panel";
    /** Ender Chest and backpack pages; starts at the first box's saved spot. */
    private static final String STORAGE_ELEMENT_ID = "chest_value_storage";
    private static final int PAD = SidePanel.PAD, LINE = 11, NAME_PX = 120;
    private static final int CHESTS = 0, ENDER = 1, BACKPACK = 2, OTHER = 3, MINION = 4;

    /** One merged line: the same item (and the same worth) with the stacks added; slots = their indexes in the stacks. */
    public record Line(String name, int count, double value, List<Integer> slots) {
    }

    /** What a container is worth: lines sorted and cut, the total of the priced ones, how many were unpriced or cut. */
    public record Result(double total, List<Line> lines, int unpriced, int more, List<Line> all) {
    }

    private static final List<String> SAMPLE = List.of("§lChest Value: §r§6125.4k", "§712x §fEnchanted Diamond  §632k",
            "§71x §fHyperion  §690k", "§724x §fOak Log  §6120");
    private static ContainerOverlayElement element;
    private static ContainerOverlayElement storageElement;
    private static List<String> lines = List.of();
    /** Per line, the menu slots it stands for. */
    private static List<List<Integer>> rowSlots = List.of();
    private static int panelWidth;
    private static String builtKey = "";
    private static long lastTouchMs;
    private static Result last;
    private static MinionValue.Result minion;
    private static int computes;
    private static int scroll;
    private static int panelX, panelY;

    private ChestValue() {
    }

    public static void register() {
        element = ContainerOverlayElement.register(ELEMENT_ID, "Chest Value (Chests)", 150, 40, 10, 30,
                () -> ChestValueConfig.getInstance().isEnabled(), ChestValue::drawPanel)
                .previewSize(() -> new int[]{shownWidth(), panelHeight()}).clampOnScreen();
        storageElement = ContainerOverlayElement.register(STORAGE_ELEMENT_ID, "Chest Value (Storage)", 150, 40, 10, 30,
                () -> ChestValueConfig.getInstance().isEnabled(), ChestValue::drawPanel)
                .previewSize(() -> new int[]{shownWidth(), panelHeight()}).clampOnScreen().startFrom(element);
        ScreenEvents.AFTER_INIT.register(ChestValue::onScreenInit);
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

    /** The container kind for a screen title, or -1 for a menu this never covers. */
    private static int kind(String title) {
        if (title.equals("Chest") || title.equals("Large Chest")) {
            return CHESTS;
        }
        if (StoragePages.storageKeyForTitle(title) != null) {
            return title.startsWith("Ender Chest") ? ENDER : BACKPACK;
        }
        if (MinionValue.isTitle(title)) {
            return MINION;
        }
        return title.equals("Storage") ? -1 : OTHER;
    }

    private static boolean shows(ChestValueConfig cfg, int kind) {
        return switch (kind) {
            case CHESTS -> cfg.isChests();
            case ENDER -> cfg.isEnderChest();
            case BACKPACK -> cfg.isBackpacks();
            case MINION -> cfg.isMinions();
            default -> cfg.isOther();
        };
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> container) || !(container.getMenu() instanceof ChestMenu)) {
            return;
        }
        int kind = kind(screen.getTitle().getString());
        if (kind < 0) {
            return;
        }
        builtKey = "";
        scroll = 0;
        ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, sx, sy) -> !onScroll(client, mx, my, sy));
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            try {
                render(client, container, kind, g, mouseX, mouseY);
            } catch (RuntimeException e) {
                LOGGER.error("[ChestValue] render failed", e);
            }
        });
        ScreenEvents.remove(screen).register(s -> {
            lines = List.of();
            last = null;
            minion = null;
        });
    }

    private static void render(Minecraft client, AbstractContainerScreen<?> screen, int kind, GuiGraphicsExtractor g,
                               int mouseX, int mouseY) {
        ChestValueConfig cfg = ChestValueConfig.getInstance();
        if (!cfg.isEnabled() || !shows(cfg, kind) || !SkyblockGate.allows()) {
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
        String key = sig + "/" + ChestValueConfig.version() + "/" + PriceData.generation() + "/"
                + PriceTooltipConfig.getInstance().getValueMode() + "/" + System.identityHashCode(menu) + "/" + MinionValue.arrivals();
        if (!key.equals(builtKey)) {
            builtKey = key;
            List<ItemStack> stacks = new ArrayList<>(top);
            for (int i = 0; i < top; i++) {
                stacks.add(menu.slots.get(i).getItem());
            }
            minion = kind == MINION ? MinionValue.compute(screen.getTitle().getString(), stacks, cfg) : null;
            last = minion != null ? minion.storage() : kind == OTHER && !plain(stacks) ? null
                    : compute(stacks, cfg.getSort(), cfg.getMaxLines());
            scroll = 0;
            rebuildLines(client);
        }
        if (lines.isEmpty()) {
            RowHover.show(screen, g, List.of(), true);
            return;
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int x = acc.killer560smod$getLeftPos() - panelWidth - 4;
        if (x < 0) {
            x = acc.killer560smod$getLeftPos() + 176 + 4;
        }
        panelX = x;
        panelY = acc.killer560smod$getTopPos();
        g.nextStratum();
        // Minion boxes keep the normal position; Ender Chest and backpack pages (overlay on or off) have their own.
        ContainerOverlayElement box = kind == ENDER || kind == BACKPACK ? storageElement : element;
        box.draw(g, x, acc.killer560smod$getTopPos(), panelWidth, panelHeight(), ChestValue::drawPanel);
        int row = RowHover.row(box, PAD + SidePanel.RULE, LINE, rowSlots.size(), mouseX, mouseY);
        RowHover.show(screen, g, row < 0 ? List.of() : rowSlots.get(row), StoragePages.overlayHides(screen.getTitle()));
    }

    private static void rebuildLines(Minecraft client) {
        rowSlots = new ArrayList<>();
        lines = minion != null ? MinionValue.format(minion, scroll, rowSlots)
                : last == null ? List.of() : format(last, scroll, rowSlots);
        int w = 0;
        for (String l : lines) {
            w = Math.max(w, client.font.width(l));
        }
        panelWidth = w + PAD * 2;
    }

    /** The wheel over the panel while the list is longer than its window moves the window one line per notch; true = consumed. */
    private static boolean onScroll(Minecraft client, double mx, double my, double dy) {
        if (last == null || last.more() <= 0 || lines.isEmpty() || dy == 0 || mx < panelX || mx >= panelX + panelWidth
                || my < panelY || my >= panelY + panelHeight()) {
            return false;
        }
        int next = Math.max(0, Math.min(last.all().size() - last.lines().size(), scroll - (int) Math.signum(dy)));
        if (next != scroll) {
            scroll = next;
            rebuildLines(client);
        }
        return true;
    }

    /** A plain "other" container holds only Skyblock items: a button menu (panes, arrows, close) has stacks with no id. */
    private static boolean plain(List<ItemStack> stacks) {
        boolean any = false;
        for (ItemStack s : stacks) {
            if (s.isEmpty()) {
                continue;
            }
            CompoundTag tag = ItemNbt.view(s);
            if (tag == null || ItemKeys.id(tag) == null) {
                return false;
            }
            any = true;
        }
        return any;
    }

    /** Values the stacks (empty and id-less ones are skipped), merges the same item and sorts; pure, no screen needed. */
    public static Result compute(List<ItemStack> stacks, ChestValueConfig.Sort sort, int maxLines) {
        computes++;
        record Acc(String name, int[] count, double[] value, boolean priced, List<Integer> slots) {
        }
        Map<String, Acc> merged = new LinkedHashMap<>();
        double total = 0;
        int unpriced = 0;
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack s = stacks.get(i);
            if (s.isEmpty()) {
                continue;
            }
            CompoundTag tag = ItemNbt.view(s);
            String id = tag == null ? null : ItemKeys.id(tag);
            if (id == null) {
                continue;
            }
            String name = s.getHoverName().getString();
            double unit = unitValue(s);
            boolean priced = unit > 0;
            Acc a = merged.computeIfAbsent(id + "|" + name + "|" + Math.round(unit) + "|" + priced,
                    k -> new Acc(name, new int[1], new double[1], priced, new ArrayList<>()));
            a.slots.add(i);
            a.count[0] += s.getCount();
            a.value[0] += unit * s.getCount();
            if (priced) {
                total += unit * s.getCount();
            } else {
                unpriced += s.getCount();
            }
        }
        List<Line> all = new ArrayList<>(merged.size());
        for (Acc a : merged.values()) {
            all.add(new Line(a.name, a.count[0], a.priced ? a.value[0] : -1, List.copyOf(a.slots)));
        }
        Comparator<Line> byName = Comparator.comparing(l -> l.name().toLowerCase(java.util.Locale.ROOT));
        all.sort(sort == ChestValueConfig.Sort.NAME ? byName : Comparator.comparingDouble(Line::value).reversed().thenComparing(byName));
        int shown = Math.min(maxLines, all.size());
        return new Result(total, List.copyOf(all.subList(0, shown)), unpriced, all.size() - shown, List.copyOf(all));
    }

    private static String coins(double v) {
        return DungeonChestValuer.formatCoins(Math.round(v));
    }

    /** One unit's Est. Item Value (the Price Tooltip's Value Mode), 0 for no price or no Skyblock id. */
    static double unitValue(ItemStack s) {
        CompoundTag tag = s.isEmpty() ? null : ItemNbt.view(s);
        String name = s.getHoverName().getString();
        return tag == null || ItemKeys.id(tag) == null || com.killer560.hub.util.LegacyTrade.is(s) ? 0
                : ItemValueCalc.compute(tag, ItemKeys.priceKey(tag, name), PriceTooltipConfig.getInstance().getValueMode()).total();
    }

    /** An item name cut to the panel's name width with "...". */
    static String clip(String name) {
        Font font = Minecraft.getInstance().font;
        return font.width(name) <= NAME_PX ? name : font.plainSubstrByWidth(name, NAME_PX - font.width("...")) + "...";
    }

    /** The panel's lines; {@code rows} gets one entry per line, the stack indexes it stands for. */
    static List<String> format(Result r, int offset, List<List<Integer>> rows) {
        List<String> out = new ArrayList<>();
        out.add("§lChest Value: §r§6" + coins(r.total()));
        rows.add(List.of());
        int n = r.lines().size();
        for (Line l : r.all().subList(offset, offset + n)) {
            out.add("§7" + l.count() + "x §f" + clip(l.name()) + "  " + (l.value() < 0 ? "§8?" : "§6" + coins(l.value())));
            rows.add(l.slots());
        }
        if (r.more() > 0) {
            int below = r.all().size() - offset - n;
            out.add("§8" + (below > 0 ? "+" + below + " more" : "") + (below > 0 && offset > 0 ? ", " : "")
                    + (offset > 0 ? offset + " above" : ""));
        }
        if (r.unpriced() > 0) {
            out.add("§8" + r.unpriced() + " unpriced");
        }
        while (rows.size() < out.size()) {
            rows.add(List.of());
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

    public static MinionValue.Result minionForTest() {
        return minion;
    }

    public static List<String> linesForTest() {
        return lines;
    }

    /** Testkit: the wheel as the screen event sees it (mouse in GUI pixels); true when the panel took it. */
    public static boolean scrollForTest(double mx, double my, double dy) {
        return onScroll(Minecraft.getInstance(), mx, my, dy);
    }

    public static int[] panelRectForTest() {
        return new int[]{panelX, panelY, panelWidth, panelHeight()};
    }

    public static int computesForTest() {
        return computes;
    }
}
