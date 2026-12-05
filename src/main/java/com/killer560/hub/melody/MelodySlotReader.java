package com.killer560.hub.melody;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.StainedGlassPaneBlock;

import java.util.List;
import com.killer560.hub.compat.McItems;

/**
 * Read-only F7 Melody board parsing: a per-tick scan of the container's items, never a click. A deliberate DUPLICATE of
 * the read half of {@code TerminalSolverFeature#tickMelodyAutoClick}, whose fields are private and only filled while the
 * cheat-only Auto Melody runs. Lime pane row {@code limeSlot / 9}, column {@code limeSlot % 9 - 1}; target pane
 * ({@code DyeColor.MAGENTA} or a distinct purple, see {@code isMelodyEndpointColor}) column {@code targetSlot % 9 - 1},
 * both in the 0-4 range of {@code BridgeTables}. Completed rows: a clay button turning {@code McItems.LIME_TERRACOTTA} is
 * scanned each tick and the highest lit row reported (not verified live).
 */
final class MelodySlotReader {

    // The clay buttons are read off the board each scan (TerminalLayouts.melodyButtonSlots, as TerminalSolverFeature clicks through).

    /** @param highestLitClayRow 1-4 (1-3 on the 3-row layout; the clay row numbering), or -1 if none is lit yet.
     *  @param target            0-4 target/purple column, or -1 if no target pane is visible this scan.
     *  @param current           0-4 moving/lime column, or -1 if no lime pane is visible this scan. */
    record Result(int highestLitClayRow, int target, int current) { static final Result EMPTY = new Result(-1, -1, -1); }

    private MelodySlotReader() {
    }

    static Result read(List<ItemStack> items) {
        Integer limeSlot = null;
        Integer targetSlot = null;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (stack.getItem() == McItems.LIME_STAINED_GLASS_PANE) {
                limeSlot = i;
                continue;
            }
            DyeColor pane = paneDyeColor(stack);
            if (pane != null && isEndpointColor(pane)) {
                targetSlot = i;
            }
        }
        int current = limeSlot == null ? -1 : limeSlot % 9 - 1;
        int target = targetSlot == null ? -1 : targetSlot % 9 - 1;

        int highestLit = -1;
        int[] buttons = com.killer560.hub.terminals.TerminalLayouts.melodyButtonSlots(items);
        if (buttons.length > 0 && com.killer560.hub.terminals.TerminalLayouts.isTerracotta(items.get(buttons[0]))) {
            com.killer560.hub.terminals.TerminalLayouts.noteMelodyRows(buttons.length);
        }
        for (int slot : buttons) {
            if (items.get(slot).getItem() == McItems.LIME_TERRACOTTA) {
                highestLit = slot / 9; // The clay value: the lit terracotta's slot / 9 (row 1 = first button row).
            }
        }
        return new Result(highestLit, target, current);
    }

    /** Same ambiguity {@code TerminalSolverFeature#isMelodyEndpointColor} documents. */
    private static boolean isEndpointColor(DyeColor pane) { return pane == DyeColor.MAGENTA || pane == DyeColor.PURPLE; }

    private static DyeColor paneDyeColor(ItemStack item) {
        if (!(item.getItem() instanceof BlockItem blockItem)) return null;
        if (!(blockItem.getBlock() instanceof StainedGlassPaneBlock pane)) return null;
        return pane.getColor();
    }
}
