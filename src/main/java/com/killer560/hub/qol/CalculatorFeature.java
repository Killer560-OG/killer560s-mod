package com.killer560.hub.qol;

import com.killer560.hub.util.mixin.SignEditScreenAccessor;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.CalcParser;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.slf4j.Logger;

import java.util.Arrays;

/**
 * Calculator: {@code /calc <expression>} answers in chat, and while a sign is being edited (Hypixel's Bazaar, Auction House
 * and amount prompts are signs) an expression on a line - "2.5m*3", "64*1,250", "(1b-250m)/4" - shows its value above the
 * sign. What you typed is sent exactly as typed; the preview only reads it. With the feature or its Command switch off,
 * there is no {@code /calc} command. The sign preview is only drawn while a sign screen is open.
 */
public final class CalculatorFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-qol");
    private static final String FEATURE = "Calculator";

    private static volatile String lastPreview;
    private static volatile int answered;
    /** The sign lines {@link #preview} last looked at, and what it found on them. */
    private static String[] previewLines;
    private static String previewAnswer;

    private CalculatorFeature() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("calc")
                        .executes(c -> run(null))
                        .then(ClientCommands.argument("expression", StringArgumentType.greedyString())
                                .executes(c -> run(StringArgumentType.getString(c, "expression")))), () -> {
                    CalculatorConfig cfg = CalculatorConfig.getInstance();
                    return cfg.isEnabled() && cfg.isCommand();
                })));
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
        if (expression == null || expression.isBlank()) {
            ModChat.send(FEATURE, ModChat.text("Usage: "), ModChat.value("/calc <expression>"),
                    ModChat.dim(" (+ - * / ^ ! %, sqrt, brackets, k m b t)"));
            return 1;
        }
        CalcParser.Result r = CalcParser.eval(expression, CalcParser.Style.CHAT);
        if (r.answer() == null) {
            ModChat.send(FEATURE, ModChat.bad("Cannot work out "), ModChat.value(expression.length() > 64
                    ? expression.substring(0, 64) + "..." : expression), ModChat.text(": " + r.why()));
            return 1;
        }
        answered++;
        ModChat.send(FEATURE, ModChat.text(expression.trim() + " = "), ModChat.value(r.answer()));
        return 1;
    }

    /** The value of the first sign line holding a sum, or null. Called every frame, worked out when a line changes. */
    private static String preview(String[] lines) {
        if (!Arrays.equals(lines, previewLines)) {
            previewLines = lines.clone();
            previewAnswer = null;
            for (int i = 0; i < lines.length && previewAnswer == null; i++) {
                previewAnswer = CalcParser.eval(lines[i], CalcParser.Style.CHAT).sumAnswer();
            }
        }
        return previewAnswer;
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
