package com.killer560.hub.itemhighlight;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.pricetooltip.PriceData;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Salvage Helper and the sell highlight: in the "Salvage Items" and "Trades" menus, marks every slot (menu and inventory)
 * holding cheap dungeon gear (a lore line with "DUNGEON" not followed by " ITEM"; cheap = lowest BIN known and under the
 * Limit). One screen-title check per opened screen and one verdict per stack, kept by identity until the screen changes
 * or prices refresh.
 */
public final class DungeonItemHighlighter {

    private static final Pattern GEAR = Pattern.compile("DUNGEON(?! ITEM)");
    /** For the testkit: the last slot fill drawn (0 = none yet). */
    public static int lastFill;
    private static final int AMBER = 0xFFFFAA00;

    private enum Mode { NONE, SALVAGE, SELL }

    private static AbstractContainerScreen<?> lastScreen;
    private static Mode mode = Mode.NONE;
    private static long verdictsPrices = -1;
    private static final Map<ItemStack, Boolean> VERDICTS = new IdentityHashMap<>();
    private static int marked;

    private DungeonItemHighlighter() {
    }

    /** Called from the slot mixin before vanilla draws a slot's item (slot-local coordinates). */
    public static void drawSlotHighlight(GuiGraphicsExtractor graphics, AbstractContainerScreen<?> screen, Slot slot) {
        DungeonItemHighlightConfig cfg = DungeonItemHighlightConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        refresh(screen, cfg);
        if (mode == Mode.NONE) {
            return;
        }
        ItemStack stack = slot.getItem();
        if (stack.isEmpty()) {
            return;
        }
        if (cheap(stack, cfg) && SlotHighlights.claim(SlotHighlights.Layer.SALVAGE, slot)) {
            marked++;
            int argb = 0xFF000000 | com.killer560.hub.gui.ThemeAccent.accent(AMBER);
            lastFill = com.killer560.hub.util.HighlightPulse.fill(argb);
            if (SlotStyles.fills(SlotHighlights.Layer.SALVAGE)) {
                graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, lastFill);
            }
            if (SlotStyles.outlines(SlotHighlights.Layer.SALVAGE)) {
                SlotStyles.ring(graphics, slot.x, slot.y, argb);
            }
        }
    }

    /** The ONE check the other slot-background renderers consult: true in the Salvage Items menu, with the highlight on, for
     *  an item that is not to be salvaged, so the rarity backgrounds skip it and only the salvage marks show. */
    public static boolean hidesBackground(AbstractContainerScreen<?> screen, ItemStack stack) {
        DungeonItemHighlightConfig cfg = DungeonItemHighlightConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isSalvage()) {
            return false;
        }
        refresh(screen, cfg);
        return mode == Mode.SALVAGE && !stack.isEmpty() && !cheap(stack, cfg);
    }

    private static void refresh(AbstractContainerScreen<?> screen, DungeonItemHighlightConfig cfg) {
        if (screen != lastScreen) {
            lastScreen = screen;
            String title = screen.getTitle().getString();
            mode = cfg.isSalvage() && title.startsWith("Salvage Items") ? Mode.SALVAGE
                    : cfg.isSell() && title.equals("Trades") ? Mode.SELL : Mode.NONE;
            VERDICTS.clear();
            if (mode != Mode.NONE) {
                PriceData.touchFromOtherFeature();
            }
        }
    }

    private static boolean cheap(ItemStack stack, DungeonItemHighlightConfig cfg) {
        long gen = PriceData.generation();
        if (gen != verdictsPrices || VERDICTS.size() > 256) {
            verdictsPrices = gen;
            VERDICTS.clear();
        }
        Boolean cheap = VERDICTS.get(stack);
        if (cheap == null) {
            cheap = cheapGear(stack, cfg.getLimit().coins);
            VERDICTS.put(stack, cheap);
        }
        return cheap;
    }

    /** Dungeon gear whose lowest BIN is known and below {@code limit}. Public for the testkit. */
    public static boolean cheapGear(ItemStack stack, long limit) {
        boolean gear = false;
        for (String line : CheatUtils.lore(stack)) {
            if (GEAR.matcher(line).find()) {
                gear = true;
                break;
            }
        }
        if (!gear) {
            return false;
        }
        Double bin = PriceData.lowestBin(CheatUtils.skyblockId(stack));
        return bin != null && bin > 0 && bin < limit;
    }

    /** Slots filled since start (the testkit asserts the highlight drew). */
    public static int marked() { return marked; }
}
