package com.killer560.hub.inventoryequipment;

import com.killer560.hub.armorhud.ArmorHudFeature;
import com.killer560.hub.experiments.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.util.ServerCommands;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;

/**
 * Inventory Equipment (killer560, 2026-11-30: "add in a new thing for our inventory. It will show the equipment you are
 * wearing. If you click on it then it opens your /stats. It only shows in the inventory just like the armor"). Four
 * slots (necklace, cloak, belt, gloves/bracelet) in a column left of the player's own inventory screen, drawn from the
 * worn-equipment cache the Armor HUD already keeps (read whenever an equipment or stats menu opens; nothing is ever
 * requested on its own). Hover shows the item's tooltip, a click sends /stats. Nothing is drawn in any other screen.
 */
public final class InventoryEquipmentFeature {

    private static final String[] NAMES = {"necklace", "cloak", "belt", "gloves or bracelet"};
    private static final int CELL = 18;
    /** Gap between the panel and the inventory's left edge. */
    private static final int GAP = 4;
    private static final int PAD = 3;
    private static final int BG = 0x90101010;
    private static final int BORDER = 0xCCCC6600;
    private static final int SLOT_BG = 0x50000000;
    private static final List<Component> NOT_LOADED = List.of(Component.literal("Open /equipment once to load your equipment"));

    private static int framesDrawn = 0;
    private static int iconsLastFrame = 0;

    private InventoryEquipmentFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof InventoryScreen) || !InventoryEquipmentConfig.getInstance().isEnabled()) {
                return;
            }
            ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> draw(s, g, mx, my));
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
                if (!InventoryEquipmentConfig.getInstance().isEnabled() || slotAt(s, event.x(), event.y()) < 0) {
                    return true;
                }
                if (com.killer560.hub.compat.McInput.button(event) == 0) {
                    ServerCommands.toServer("stats");
                }
                return false;
            });
        });
    }

    /** Panel's left x and top y for this screen. */
    private static int[] origin(Screen s) {
        AbstractContainerScreenAccessor a = (AbstractContainerScreenAccessor) s;
        return new int[]{a.killer560smod$getLeftPos() - GAP - (CELL + PAD * 2), a.killer560smod$getTopPos() + 8 - PAD};
    }

    /** The slot under (mx, my), or -1. */
    private static int slotAt(Screen s, double mx, double my) {
        int[] o = origin(s);
        int x = o[0] + PAD;
        int y = o[1] + PAD;
        if (mx < x || mx >= x + CELL || my < y || my >= y + CELL * 4) {
            return -1;
        }
        return (int) ((my - y) / CELL);
    }

    private static void draw(Screen s, GuiGraphicsExtractor g, int mx, int my) {
        if (!InventoryEquipmentConfig.getInstance().isEnabled()) {
            return;
        }
        int[] o = origin(s);
        int w = CELL + PAD * 2;
        int h = CELL * 4 + PAD * 2;
        GuiRects rects = GuiRects.begin(g);
        rects.fill(o[0], o[1], o[0] + w, o[1] + h, BG);
        rects.outline(o[0], o[1], w, h, ThemeAccent.accent(BORDER));
        for (int i = 0; i < 4; i++) {
            int x = o[0] + PAD;
            int y = o[1] + PAD + i * CELL;
            rects.fill(x, y, x + CELL, y + CELL, SLOT_BG);
        }
        rects.submit();
        int icons = 0;
        for (int i = 0; i < 4; i++) {
            ItemStack st = ArmorHudFeature.equipmentAt(i);
            if (st != null && !st.isEmpty()) {
                g.item(st, o[0] + PAD + 1, o[1] + PAD + i * CELL + 1);
                icons++;
            }
        }
        iconsLastFrame = icons;
        framesDrawn++;
        int hover = slotAt(s, mx, my);
        if (hover >= 0) {
            g.setTooltipForNextFrame(Minecraft.getInstance().font, tipFor(hover), Optional.empty(), mx, my);
        }
    }

    /** The hover text of slot {@code i}: the item's own tooltip, or what to do when nothing is known. */
    private static List<Component> tipFor(int i) {
        ItemStack st = ArmorHudFeature.equipmentAt(i);
        return st == null ? NOT_LOADED
                : st.isEmpty() ? List.of(Component.literal("No " + NAMES[i] + " equipped"))
                : Screen.getTooltipFromItem(Minecraft.getInstance(), st);
    }

    // Testkit hooks.
    public static int framesDrawn() {
        return framesDrawn;
    }

    public static int iconsLastFrame() {
        return iconsLastFrame;
    }

    /** Slot {@code i}'s hover text, one line each. */
    public static List<String> tipForTest(int i) {
        return tipFor(i).stream().map(Component::getString).toList();
    }

    /** The slot's {x, y, size} on the open inventory screen, or null when the panel is not drawn. */
    public static int[] slotBoxForTest(int i) {
        Screen s = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        if (!(s instanceof InventoryScreen) || !InventoryEquipmentConfig.getInstance().isEnabled()) {
            return null;
        }
        int[] o = origin(s);
        return new int[]{o[0] + PAD, o[1] + PAD + i * CELL, CELL};
    }
}
