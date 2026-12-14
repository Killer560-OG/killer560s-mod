package com.killer560.hub.inventoryequipment;

import com.killer560.hub.armorhud.ArmorHudFeature;
import com.killer560.hub.inventorytheme.InventoryThemeFeature;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Optional;

/**
 * Inventory Equipment: four slots (necklace, cloak, belt, gloves/bracelet) in the player inventory's empty column between
 * the player model and the crafting grid, drawn from Armor HUD's worn-equipment cache. The column takes the offhand
 * slot's place (SkyBlock keeps the offhand empty; the Inventory Theme hides it too), so the offhand is not drawn,
 * hovered or clicked while it shows. Hover shows the item's tooltip, a left click sends /stats.
 */
public final class InventoryEquipmentFeature {

    private static final String[] NAMES = {"necklace", "cloak", "belt", "gloves or bracelet"};
    /** Item position of the top slot, in units from leftPos/topPos: the armor column's row, the offhand's column. */
    private static final int COL_X = 77;
    private static final int TOP_Y = 8;
    private static final int CELL = 18;
    private static final Identifier INVENTORY = Identifier.withDefaultNamespace("textures/gui/container/inventory.png");
    private static final Identifier HIGHLIGHT_BACK = Identifier.withDefaultNamespace("container/slot_highlight_back");
    private static final Identifier HIGHLIGHT_FRONT = Identifier.withDefaultNamespace("container/slot_highlight_front");
    private static final List<Component> NOT_LOADED = List.of(Component.literal("Open /equipment once to load your equipment"));

    private static int framesDrawn = 0;
    private static int iconsLastFrame = 0;

    private InventoryEquipmentFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof InventoryScreen) {
                ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
                    if (slotAt(s, event.x(), event.y()) < 0) {
                        return true;
                    }
                    if (com.killer560.hub.compat.McInput.button(event) == 0) {
                        ServerCommands.toServer("stats");
                    }
                    return false;
                });
            }
        });
    }

    /** Whether the column is in {@code screen}. Only on SkyBlock: elsewhere the offhand it covers stays. */
    public static boolean shows(Screen screen) {
        return screen instanceof InventoryScreen && InventoryEquipmentConfig.getInstance().isEnabled()
                && com.killer560.hub.util.SkyblockGate.isOnSkyblock();
    }

    /** The offhand slot of a screen the column covers. Slot test first: ~45 slots a frame fail it. */
    public static boolean hidesSlot(Screen screen, Slot slot) {
        return slot != null && InventoryThemeFeature.isOffhandSlot(slot) && shows(screen);
    }

    /** The slot under (mx, my), or -1. Vanilla's own slot hover test, so an open recipe book over the inventory wins. */
    private static int slotAt(Screen s, double mx, double my) {
        if (!shows(s)) {
            return -1;
        }
        AbstractContainerScreenAccessor a = (AbstractContainerScreenAccessor) s;
        for (int i = 0; i < 4; i++) {
            if (a.killer560smod$isHovering(COL_X, TOP_Y + i * CELL, 16, 16, mx, my)) {
                return i;
            }
        }
        return -1;
    }

    /** Called at the end of the inventory's background (after its texture or theme panel), so items and the carried
     *  stack draw over the column like over any slot. */
    public static void drawColumn(InventoryScreen s, GuiGraphicsExtractor g, int mx, int my) {
        if (!shows(s)) {
            return;
        }
        AbstractContainerScreenAccessor a = (AbstractContainerScreenAccessor) s;
        int left = a.killer560smod$getLeftPos();
        int top = a.killer560smod$getTopPos();
        boolean themed = InventoryThemeFeature.shouldTheme(s);
        int hover = slotAt(s, mx, my);
        int icons = 0;
        for (int i = 0; i < 4; i++) {
            int x = left + COL_X;
            int y = top + TOP_Y + i * CELL;
            if (themed) {
                InventoryThemeFeature.drawSlotAt(g, x, y);
            } else {
                // The armor slot's own square from the inventory texture, so a resource pack's look carries over.
                g.blit(RenderPipelines.GUI_TEXTURED, INVENTORY, x - 1, y - 1, 7f, 7f, CELL, CELL, 256, 256);
                if (i == hover) {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, HIGHLIGHT_BACK, x - 4, y - 4, 24, 24);
                }
            }
            ItemStack st = ArmorHudFeature.equipmentAt(i);
            if (st != null && !st.isEmpty()) {
                g.item(st, x, y);
                icons++;
            }
            if (i == hover) {
                if (themed) {
                    InventoryThemeFeature.drawHighlightAt(g, x, y);
                } else {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, HIGHLIGHT_FRONT, x - 4, y - 4, 24, 24);
                }
            }
        }
        iconsLastFrame = icons;
        framesDrawn++;
        if (hover >= 0 && s.getMenu().getCarried().isEmpty()) {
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

    /** The slot's {x, y, size} (its 18-unit square) on the open inventory screen, or null when the column is not drawn. */
    public static int[] slotBoxForTest(int i) {
        Screen s = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        if (!shows(s)) {
            return null;
        }
        AbstractContainerScreenAccessor a = (AbstractContainerScreenAccessor) s;
        return new int[]{a.killer560smod$getLeftPos() + COL_X - 1, a.killer560smod$getTopPos() + TOP_Y - 1 + i * CELL, CELL};
    }
}
