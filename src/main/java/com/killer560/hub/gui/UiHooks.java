package com.killer560.hub.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * What core's menu and HUD ask of optional features. A feature sets its field when it registers; each field keeps its
 * default (nothing drawn, nothing hidden) in a jar without that feature.
 */
public final class UiHooks {

    private UiHooks() {
    }

    public interface ItemBox {
        void draw(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, int size);
    }

    public interface KeepAbove {
        double y(Screen screen, double x, double y, double w, double h);
    }

    public interface CoverRect {
        void cover(String owner, double x0, double y0, double x1, double y1);
    }

    /** The Menu Theme box's main menu scene chip. */
    public interface SceneChip {
        String[] labels();

        String label();

        void step(int dir);
    }

    /** Home's Check Updates button and its "Updates:" line. */
    public interface Updates {
        void checkNow();

        String statusLine();
    }

    /** Fonts: bumped when the menu font setting changes. */
    public static IntSupplier fontVersion = () -> 0;
    /** Bumped when a font's glyphs are rebuilt. */
    public static IntSupplier glyphGeneration = () -> 0;
    /** Streamer Mode: cheat-only tabs and the build name are hidden. */
    public static BooleanSupplier hidesCheatUi = () -> false;
    /** The menu colors of a previewed title screen look, or null. */
    public static Supplier<int[]> titleColours = () -> null;
    /** Item Rarity's box behind an item. */
    public static ItemBox rarityBox = (graphics, stack, x, y, size) -> {
    };
    /** Inventory Search: a panel's y moved up clear of the search bar. */
    public static KeepAbove keepAbove = (screen, x, y, w, h) -> y;
    /** Slots under a drawn panel take no hover or click. */
    public static CoverRect coverRect = (owner, x0, y0, x1, y1) -> {
    };
    /** True for the title of a Hypixel terminal container. */
    public static Predicate<String> terminalTitle = title -> false;
    public static SceneChip sceneChip;
    public static Updates updates;
}
