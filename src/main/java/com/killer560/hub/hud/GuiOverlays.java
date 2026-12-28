package com.killer560.hub.hud;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.notify.ModOverlayMessage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

/**
 * The always-on overlays, formerly seven {@code Gui.extractRenderState} TAIL mixins, now Fabric HUD layers added after
 * every vanilla one (on 26.2 that method has no graphics argument, so the mixins failed to apply). Registered in the
 * order the mixin configs listed them, so what drew on top still does.
 */
public final class GuiOverlays {

    /** The theme orange, forced onto every {@link ModOverlayMessage} popup. */
    private static final int THEME_ORANGE = 0xFFCC6600;

    private GuiOverlays() {
    }

    /** A screen that is not a container menu but hides GIFs and DVD boxes like one. */
    public interface CountsAsContainer {
    }

    private static java.util.Map<String, java.util.function.Consumer<GuiGraphicsExtractor>> pending =
            new java.util.LinkedHashMap<>();

    /** A feature's always-on layer. Those added before {@link #register} draw between the overlay message and the
     *  Dungeon Info HUD, in the order added; a later one draws on top. */
    public static void overlay(String path, java.util.function.Consumer<GuiGraphicsExtractor> draw) {
        if (pending != null) {
            pending.put(path, draw);
        } else {
            add(path, draw);
        }
    }

    /** True while an inventory, chest, storage page or any other container menu (or the Storage Search screen) is
     *  open. GIFs and DVD boxes are not drawn then. */
    public static boolean containerOpen() {
        net.minecraft.client.gui.screens.Screen screen = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        return screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>
                || screen instanceof CountsAsContainer;
    }

    public static void register() {
        add("overlay_message", GuiOverlays::drawOverlayMessage);
        pending.forEach(GuiOverlays::add);
        pending = null;
        // "experiments_status" draws nothing and has no layer here; the element stays registered.
        add("dungeon_info", graphics -> {
            HudElement element = HudElementRegistry.byId("dungeon_info");
            // Off: draws nothing, so skip drawAt's position and pose work too.
            if (!HudVisibility.menuOpen() && !com.killer560.hub.compat.McCompat.hudHidden(Minecraft.getInstance()) && element != null && com.killer560.hub.util.SkyblockGate.isOnSkyblock() && HudElementRegistry.isEnabledInSettings(element)) {
                HudElementRegistry.drawAt(graphics, element);
            }
        });
    }

    private static void add(String path, java.util.function.Consumer<GuiGraphicsExtractor> draw) {
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath("killer560smod", path), (graphics, deltaTracker) -> {
                    HudTextCache.begin();
                    try {
                        draw.accept(graphics);
                    } finally {
                        HudTextCache.end();
                    }
                });
    }

    /** {@link ModOverlayMessage}, centered and word-wrapped to two thirds of its width, in the theme color with the
     *  caller's formatting codes stripped. */
    private static void drawOverlayMessage(GuiGraphicsExtractor graphics) {
        String message = ModOverlayMessage.current();
        if (message == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        // Auto Scale: laid out on a canvas 1/f the GUI area and drawn scaled by f, so it stays the same fraction of the window.
        float f = AutoScale.menuFactor();
        int canvasW = AutoScale.layoutSize(graphics.guiWidth(), f);
        int canvasH = AutoScale.layoutSize(graphics.guiHeight(), f);
        int wrapWidth = canvasW * 2 / 3;
        List<FormattedCharSequence> lines = wrappedLines(font, message, wrapWidth);
        int totalHeight = lines.size() * font.lineHeight;
        int centerX = canvasW / 2;
        int startY = (canvasH - totalHeight) / 2;
        graphics.pose().pushMatrix();
        try {
            graphics.pose().scale(f, f);
            for (int i = 0; i < lines.size(); i++) {
                graphics.centeredText(font, lines.get(i), centerX, startY + i * font.lineHeight, ThemeAccent.onDark(ThemeAccent.accent(THEME_ORANGE)));
            }
        } finally {
            graphics.pose().popMatrix();
        }
    }

    /**
     * The message stripped of its formatting and split to {@code wrapWidth}, recomputed only when the message, width,
     * font or its glyphs change. Render thread only.
     */
    private static List<FormattedCharSequence> wrappedLines(Font font, String message, int wrapWidth) {
        int gen = com.killer560.hub.gui.UiHooks.glyphGeneration.getAsInt();
        if (wrapLines == null || !message.equals(wrapMessage) || wrapWidth != wrapWidthUsed || font != wrapFont
                || gen != wrapFontGen) {
            String plain = ChatFormatting.stripFormatting(message);
            if (plain == null) {
                plain = message;
            }
            wrapLines = font.split(Component.literal(plain), wrapWidth);
            wrapMessage = message;
            wrapWidthUsed = wrapWidth;
            wrapFont = font;
            wrapFontGen = gen;
        }
        return wrapLines;
    }

    private static List<FormattedCharSequence> wrapLines;
    private static String wrapMessage;
    private static int wrapWidthUsed;
    private static Font wrapFont;
    private static int wrapFontGen;
}
