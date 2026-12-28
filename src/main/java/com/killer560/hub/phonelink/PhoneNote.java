package com.killer560.hub.phonelink;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** The line at the top of the game, over every menu too, for as long as a phone gets the picture. */
final class PhoneNote {

    static final String TEXT = "Your phone is watching and can play. Press End to stop.", PC = "You are playing. Your phone waits. Press End to stop it.";

    private PhoneNote() {
    }

    static void register() {
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("killer560smod", "phone_note"), (g, delta) -> {
            if (PhoneDirect.watched() && McCompat.screen(Minecraft.getInstance()) == null) draw(g);
        });
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, delta) -> {
            if (PhoneDirect.watched()) draw(g);
        }));
    }

    private static void draw(GuiGraphicsExtractor g) {
        Font font = Minecraft.getInstance().font;
        String line = PhoneInput.playing() ? TEXT : PC;
        int w = font.width(line), x = (g.guiWidth() - w) / 2;
        g.fill(x - 4, 1, x + w + 4, 13, 0xC0000000);
        g.text(font, line, x, 3, ThemeAccent.accent(0xFFFFAA00), true);
    }
}
