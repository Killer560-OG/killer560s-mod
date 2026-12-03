package com.killer560.hub.qol;

import com.killer560.hub.bazaarflip.mixin.SignEditScreenAccessor;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.slf4j.Logger;

/**
 * Calculator: {@code /calc <expression>} answers in chat, and while a sign is being edited (Hypixel's Bazaar, Auction House
 * and amount prompts are signs) an expression on a line - "2.5m*3", "64*1,250", "(1b-250m)/4" - shows its value above the
 * sign. What you typed is sent exactly as typed; the preview only reads it. With the feature or its Command switch off,
 * {@code /calc} goes to the server as typed. The sign preview is only drawn while a sign screen is open.
 */
public final class CalculatorFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-qol");
    private static final String FEATURE = "Calculator";

    private static volatile String lastPreview;
    private static volatile int answered;

    private CalculatorFeature() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("calc")
                        .executes(c -> run(null))
                        .then(ClientCommands.argument("expression", StringArgumentType.greedyString())
                                .executes(c -> run(StringArgumentType.getString(c, "expression"))))));
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof AbstractSignEditScreen sign) {
                ScreenEvents.afterExtract(screen).register((s, g, mx, my, pt) -> {
                    try {
                        render(sign, g);
                    } catch (RuntimeException e) {
                        LOGGER.warn("[Calculator] sign preview failed: {}", e.toString());
                    }
                });
            }
        });
    }

    private static int run(String expression) {
        CalculatorConfig cfg = CalculatorConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isCommand()) {
            ServerCommands.toServer(expression == null ? "calc" : "calc " + expression);
            return 1;
        }
        if (expression == null || expression.isBlank()) {
            ModChat.send(FEATURE, ModChat.text("Usage: "), ModChat.value("/calc <expression>"),
                    ModChat.dim(" (+ - * / ^, brackets, k m b t)"));
            return 1;
        }
        double v = CalcParser.eval(expression);
        if (Double.isNaN(v)) {
            ModChat.send(FEATURE, ModChat.bad("Cannot work out "), ModChat.value(expression.length() > 64
                    ? expression.substring(0, 64) + "..." : expression));
            return 1;
        }
        answered++;
        ModChat.send(FEATURE, ModChat.text(expression.trim() + " = "), ModChat.value(CalcParser.format(v)));
        return 1;
    }

    /** The value of the first sign line holding an expression, or null. Package-private for a harness. */
    static String preview(String[] lines) {
        if (lines == null) {
            return null;
        }
        for (String line : lines) {
            if (CalcParser.isExpression(line)) {
                return CalcParser.format(CalcParser.eval(line));
            }
        }
        return null;
    }

    private static void render(AbstractSignEditScreen screen, GuiGraphicsExtractor g) {
        CalculatorConfig cfg = CalculatorConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (!cfg.isEnabled() || !cfg.isSignPreview() || McCompat.screen(mc) != screen) {
            lastPreview = null;
            return;
        }
        String p = preview(((SignEditScreenAccessor) screen).killer560smod$getMessages());
        lastPreview = p;
        if (p == null) {
            return;
        }
        String text = "= " + p;
        int x = screen.width / 2 - mc.font.width(text) / 2;
        int y = 22;
        g.fill(x - 4, y - 3, x + mc.font.width(text) + 4, y + 11, 0xC0000000);
        g.text(mc.font, text, x, y, com.killer560.hub.gui.ThemeAccent.accent(0xFFFFAA00), true);
    }

    /** Testkit: the value the open sign's preview showed last frame, or null. */
    public static String lastPreview() {
        return lastPreview;
    }

    /** Testkit: /calc answers given since the game started. */
    public static int answered() {
        return answered;
    }
}
