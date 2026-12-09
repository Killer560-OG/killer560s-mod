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

    /** The themed main menu (title screen, pause menu icons, backgrounds); the defaults are a jar without it. */
    public interface MainMenu {
        /** The module is in this jar. */
        default boolean installed() {
            return false;
        }

        /** The themed title screen is on and has not failed this session. */
        default boolean active() {
            return false;
        }

        default void drawBackground(GuiGraphicsExtractor g, int w, int h) {
        }

        default void fail(String where, Throwable t) {
        }

        /** The title screen's "Swap Accounts" button, or null. */
        default net.minecraft.client.gui.components.Button swapAccountsButton(net.minecraft.client.gui.components.Button.OnPress press) {
            return null;
        }

        /** The Themed Main Menu ON/OFF row, or null. */
        default net.minecraft.client.gui.components.AbstractWidget themedSwitch(int x, int y, int w) {
            return null;
        }

        /** Starts the download of the chosen look's picture and music. */
        default void requestLook() {
        }

        default boolean hidePauseIcons() {
            return false;
        }

        /** Sets and saves. */
        default void setHidePauseIcons(boolean on) {
        }

        /** The main menu styles (Fancy, Simple, ...), empty without the module. */
        default String[] styles() {
            return new String[0];
        }

        /** The chosen style, or -1 when the title screen is Minecraft's own. */
        default int style() {
            return -1;
        }

        /** Chooses a style (turns the themed main menu on), saved, and starts its download. */
        default void pickStyle(int i) {
        }

        /** Minecraft's own title screen, saved. */
        default void pickVanilla() {
        }
    }

    /** The on-demand theme asset store (pictures, music, recorded turns). */
    public interface Assets {
        void request(String name);

        /** The cached file once downloaded, else null. */
        java.nio.file.Path ready(String name);

        java.nio.file.Path cachedNow(String name);

        void runInBackground(Runnable task);
    }

    /** One section of the Menu Theme page; returns the next y. */
    public interface ThemeSection {
        int build(java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets, int x, int y, int w, Runnable requestRebuild);
    }

    public static volatile MainMenu mainMenu = new MainMenu() {
    };
    /** Null without the main menu module. */
    public static volatile Assets assets;
    /** Menu Theme page sections, in order, added by modules. */
    public static final java.util.List<ThemeSection> themeSections = new java.util.concurrent.CopyOnWriteArrayList<>();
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
