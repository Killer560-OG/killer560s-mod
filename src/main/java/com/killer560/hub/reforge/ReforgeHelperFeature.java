package com.killer560.hub.reforge;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.containercover.ContainerCover;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.BelowTooltip;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reforge Helper: in the Blacksmith's "Reforge Item" menu, a left panel lists the reforges the item can roll (with stats);
 * grouped by what they boost; a click on a row toggles it wanted. The player's Reforge click is canceled while the item
 * has a wanted one. Rows are cached ({@link #rebuild}); a frame only draws them.
 */
public final class ReforgeHelperFeature {

    static final String COVER = "reforge.helper";
    private static final int SLOT_SIZE = 16;
    private static final int ROW_H = 11;
    private static final int PAD = 4;
    private static final int HEAD_H = 24;
    private static final int GUTTER = 16; // current arrow and wanted check, so names line up
    private static final int COL_GAP = 4;
    private static final int PANEL_BG = 0xD0141008;
    private static final int PANEL_BORDER = 0xFF663D1A;
    private static final int TITLE_COLOR = 0xFFFF9A2E;
    private static final int HOVER_BG = 0x40FF9A2E;
    private static final int HINT_COLOR = 0xFF999999;
    private static final int NAME_COLOR = 0xFFCCCCCC;

    /** Stat key, color code, icon and tooltip name, in column order. */
    private static final String[][] STATS = {
            {"strength", "§c", "❁", "Strength"},
            {"crit_chance", "§9", "☣", "Crit Chance"},
            {"crit_damage", "§9", "☠", "Crit Damage"},
            {"attack_speed", "§e", "⚔", "Bonus Attack Speed"},
            {"intelligence", "§b", "✎", "Intelligence"},
            {"health", "§c", "❤", "Health"},
            {"defense", "§a", "❈", "Defense"},
            {"mining_speed", "§6", "⸕", "Mining Speed"},
            {"mining_fortune", "§6", "☘", "Mining Fortune"},
            {"farming_fortune", "§6", "☘", "Farming Fortune"},
            {"foraging_fortune", "§6", "☘", "Foraging Fortune"},
            {"speed", "§f", "✦", "Speed"}};

    /** A category heading ({@code name} null, {@code label} the category) or a reforge; {@code cells} is one per column. */
    private record Row(String name, String modifier, String label, List<String> cells, List<Component> tip,
                       boolean wanted, boolean current) {
    }

    private static int blocked;
    private static long lastBlockMs;

    // Panel state, render thread only.
    private static ItemStack builtFor;
    private static int builtVersion = -1;
    private static List<Row> rows = List.of();
    private static String hint = "";
    private static String slotText = "";
    private static boolean itemWanted;
    private static int nameW;
    private static int[] colW = new int[0];
    private static int fullW;
    private static int namesW;
    private static int panelW;
    private static boolean showStats;
    private static int panelH;
    private static int panelX = Integer.MIN_VALUE;
    private static int panelY;

    private ReforgeHelperFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(ReforgeHelperFeature::onScreenInit);
    }

    static boolean active() {
        return ReforgeHelperConfig.getInstance().isEnabled();
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> container) || !ReforgeMenu.isTitle(container.getTitle().getString())) {
            return;
        }
        builtFor = null;
        panelX = Integer.MIN_VALUE;
        // Before the tooltip pass so a row's hover tooltip shows.
        BelowTooltip.register(screen, (s, graphics, mouseX, mouseY, partialTick) -> {
            try {
                render(container, graphics, mouseX, mouseY);
            } catch (RuntimeException e) {
                ModLog.get("killer560smod-reforge").error("[Reforge Helper] render failed", e);
            }
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            if (!active() || McInput.button(event) != 0) {
                return true;
            }
            Row row = rowAt(event.x(), event.y());
            if (row == null) {
                return true;
            }
            ReforgeHelperConfig cfg = ReforgeHelperConfig.getInstance();
            cfg.toggleWanted(row.name, row.modifier);
            cfg.save();
            return false;
        });
    }

    private static Row rowAt(double x, double y) {
        if (panelX == Integer.MIN_VALUE || x < panelX || x >= panelX + panelW) {
            return null;
        }
        int i = (int) Math.floor((y - panelY - HEAD_H) / ROW_H);
        return y >= panelY + HEAD_H && i < rows.size() && rows.get(i).name != null ? rows.get(i) : null;
    }

    private static void rebuild(ItemStack item, ReforgeHelperConfig cfg) {
        builtFor = item;
        builtVersion = cfg.version();
        Set<String> wanted = cfg.wantedKeys();
        String current = ReforgeMenu.reforge(item);
        ReforgeTable.Reforge known = current.isEmpty() ? null : ReforgeTable.byKey(current);
        itemWanted = ReforgeMenu.hasWanted(item, wanted);
        String shown = known != null ? known.name()
                : current.isEmpty() ? "" : Character.toUpperCase(current.charAt(0)) + current.substring(1).replace('_', ' ');
        slotText = shown.isEmpty() ? "" : (itemWanted ? "§a" : "§e") + shown;
        String[] rt = item.isEmpty() ? null : ReforgeMenu.rarityAndType(item);
        List<Row> out = new ArrayList<>();
        if (rt != null) {
            // Only the stat columns some reforge of this item has.
            Map<String, List<ReforgeTable.Reforge>> groups = ReforgeTable.grouped(rt[1]);
            List<String[]> cols = new ArrayList<>();
            for (String[] st : STATS) {
                if (groups.values().stream().flatMap(List::stream)
                        .anyMatch(r -> r.stats().getOrDefault(rt[0], Map.of()).containsKey(st[0]))) {
                    cols.add(st);
                }
            }
            groups.forEach((group, reforges) -> {
                out.add(new Row(null, null, group, List.of(), List.of(), false, false));
                for (ReforgeTable.Reforge r : reforges) {
                    boolean isCurrent = r == known;
                    boolean isWanted = wanted.contains(r.modifier()) || wanted.contains(ReforgeHelperConfig.key(r.name()));
                    Map<String, Double> s = r.stats().getOrDefault(rt[0], Map.of());
                    List<String> cells = new ArrayList<>();
                    List<Component> tip = new ArrayList<>();
                    tip.add(Component.literal("§6" + r.name() + (isCurrent ? " §7(current)" : "")));
                    for (String[] st : cols) {
                        Double v = s.get(st[0]);
                        cells.add(v == null ? "" : st[1] + number(v) + st[2]);
                        if (v != null) {
                            tip.add(Component.literal(st[1] + number(v) + " " + st[3]));
                        }
                    }
                    if (s.isEmpty()) {
                        tip.add(Component.literal("§8No stats at this rarity"));
                    }
                    tip.add(Component.literal(isWanted ? "§eClick to stop wanting it" : "§eClick to want it"));
                    out.add(new Row(r.name(), r.modifier(), r.name(), cells, List.copyOf(tip), isWanted, isCurrent));
                }
            });
        }
        hint = item.isEmpty() ? "Put an item in" : out.isEmpty() ? "No reforges for it" : "Click one to want it";
        rows = List.copyOf(out);
        Font font = Minecraft.getInstance().font;
        nameW = 0;
        int headW = Math.max(font.width("Reforges"), font.width(hint));
        colW = new int[rows.isEmpty() ? 0 : rows.stream().mapToInt(r -> r.cells.size()).max().orElse(0)];
        for (Row r : rows) {
            if (r.name == null) {
                headW = Math.max(headW, font.width(r.label));
                continue;
            }
            nameW = Math.max(nameW, GUTTER + font.width(r.label));
            for (int c = 0; c < r.cells.size(); c++) {
                colW[c] = Math.max(colW[c], font.width(r.cells.get(c)));
            }
        }
        int statW = 0;
        for (int w : colW) {
            statW += w + COL_GAP;
        }
        fullW = Math.max(headW, nameW + COL_GAP + statW) + 2 * PAD;
        namesW = Math.max(headW, nameW) + 2 * PAD;
        panelH = HEAD_H + rows.size() * ROW_H + PAD;
    }

    private static String number(double v) {
        String n = v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
        return v >= 0 ? "+" + n : n;
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        ReforgeHelperConfig cfg = ReforgeHelperConfig.getInstance();
        if (!active()) {
            panelX = Integer.MIN_VALUE;
            return;
        }
        ItemStack item = ReforgeMenu.item(screen.getMenu());
        if (item != builtFor || cfg.version() != builtVersion) {
            rebuild(item, cfg);
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int left = acc.killer560smod$getLeftPos();
        int top = acc.killer560smod$getTopPos();
        Font font = Minecraft.getInstance().font;
        graphics.nextStratum();
        if (!item.isEmpty()) {
            Slot slot = screen.getMenu().slots.get(ReforgeMenu.ITEM_SLOT);
            if (itemWanted && SlotHighlights.claim(SlotHighlights.Layer.REFORGE, slot)) {
                if (SlotStyles.outlines(SlotHighlights.Layer.REFORGE)) {
                    graphics.outline(left + slot.x - 1, top + slot.y - 1, SLOT_SIZE + 2, SLOT_SIZE + 2, cfg.getColor() | 0xFF000000);
                }
                if (SlotStyles.fills(SlotHighlights.Layer.REFORGE)) {
                    SlotStyles.wash(graphics, left + slot.x, top + slot.y, cfg.getColor() | 0xFF000000);
                }
            }
            if (!slotText.isEmpty()) {
                graphics.text(font, slotText, left + slot.x + 8 - font.width(slotText) / 2, top + slot.y - 10, 0xFFFFFFFF, true);
            }
        }
        // On a narrow screen the stats move into the hover tooltip so the panel fits.
        showStats = left - 8 >= fullW;
        panelW = showStats ? fullW : namesW;
        int x = Math.max(2, left - panelW - 6);
        // A long list starts higher instead of running off the bottom.
        int y = Math.max(2, Math.min(top, screen.height - panelH - 2));
        panelX = x;
        panelY = y;
        ContainerCover.coverRect(screen, COVER, x, y, x + panelW, y + panelH);
        graphics.fill(x, y, x + panelW, y + panelH, PANEL_BG);
        graphics.outline(x, y, panelW, panelH, ThemeAccent.dim(PANEL_BORDER));
        graphics.text(font, "Reforges", x + PAD, y + PAD, ThemeAccent.light(TITLE_COLOR), true);
        graphics.text(font, hint, x + PAD, y + PAD + 10, HINT_COLOR, true);
        Row hovered = rowAt(mouseX, mouseY);
        int wantedColor = cfg.getColor() | 0xFF000000;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            int ry = y + HEAD_H + i * ROW_H;
            if (r.name == null) {
                graphics.text(font, r.label, x + PAD, ry + 1, ThemeAccent.light(TITLE_COLOR), true);
                graphics.fill(x + PAD + font.width(r.label) + 4, ry + 5, x + panelW - PAD, ry + 6,
                        ThemeAccent.dim(PANEL_BORDER));
                continue;
            }
            if (r.wanted) {
                graphics.fill(x + 1, ry - 1, x + panelW - 1, ry + ROW_H - 1, (wantedColor & 0xFFFFFF) | 0x38000000);
                graphics.text(font, "✔", x + PAD + 7, ry, wantedColor, true);
            }
            if (r == hovered) {
                graphics.fill(x + 1, ry - 1, x + panelW - 1, ry + ROW_H - 1, ThemeAccent.accent(HOVER_BG));
                graphics.outline(x + 1, ry - 1, panelW - 2, ROW_H, ThemeAccent.accent(TITLE_COLOR));
            }
            if (r.current) {
                graphics.text(font, "▸", x + PAD, ry, ThemeAccent.light(TITLE_COLOR), true);
            }
            graphics.text(font, r.label, x + PAD + GUTTER, ry,
                    r.wanted ? wantedColor : r.current ? ThemeAccent.light(TITLE_COLOR) : NAME_COLOR, true);
            if (showStats) {
                int cx = x + PAD + nameW + COL_GAP;
                for (int c = 0; c < r.cells.size(); c++) {
                    cx += colW[c] + COL_GAP;
                    String cell = r.cells.get(c);
                    graphics.text(font, cell, cx - COL_GAP - font.width(cell), ry, 0xFFFFFFFF, true);
                }
            }
        }
        if (hovered != null) {
            graphics.setComponentTooltipForNextFrame(font, hovered.tip, mouseX, mouseY);
        }
    }

    /** Whether the slot click must be cancelled (called from the slot click mixin). */
    public static boolean shouldBlock(AbstractContainerScreen<?> screen, int slotId) {
        if (slotId != ReforgeMenu.BUTTON_SLOT || !active() || !ReforgeMenu.isTitle(screen.getTitle().getString())) {
            return false;
        }
        ItemStack item = ReforgeMenu.item(screen.getMenu());
        if (!ReforgeMenu.hasWanted(item, ReforgeHelperConfig.getInstance().wantedKeys())) {
            return false;
        }
        blocked++;
        long now = System.currentTimeMillis();
        if (now - lastBlockMs > 2_000L) {
            ReforgeTable.Reforge r = ReforgeTable.byKey(ReforgeMenu.reforge(item));
            ModChat.send("Reforge Helper", ModChat.text("It already has "),
                    ModChat.value(r != null ? r.name() : ReforgeMenu.reforge(item)), ModChat.text(", a wanted reforge: click not sent."));
        }
        lastBlockMs = now;
        return true;
    }

    public static int blockedClicks() {
        return blocked;
    }

    /** Harness: reforge rows as "name|stats" without color codes. */
    public static List<String> rowsForTest() {
        List<String> out = new ArrayList<>();
        for (Row r : rows) {
            if (r.name != null) {
                out.add(r.name + "|" + net.minecraft.ChatFormatting.stripFormatting(
                        String.join(" ", r.cells.stream().filter(c -> !c.isEmpty()).toList())));
            }
        }
        return out;
    }

    /** Harness: category headings in order. */
    public static List<String> categoriesForTest() {
        return rows.stream().filter(r -> r.name == null).map(Row::label).toList();
    }

    public static String hintForTest() {
        return hint;
    }

    /** Harness: GUI-space center of {@code name}'s row, or null. */
    public static double[] rowCenterForTest(String name) {
        for (int i = 0; i < rows.size(); i++) {
            if (name.equals(rows.get(i).name) && panelX != Integer.MIN_VALUE) {
                return new double[]{panelX + panelW / 2.0, panelY + HEAD_H + i * ROW_H + ROW_H / 2.0 - 1};
            }
        }
        return null;
    }
}
