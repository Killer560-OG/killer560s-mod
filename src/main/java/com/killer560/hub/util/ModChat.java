package com.killer560.hub.util;

import com.killer560.hub.gui.ThemeAccent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/**
 * Themed client-side chat, in the mod menu's accent ({@code 0xCC6600}). Use {@link #send} for every local-only message: an accent "[Feature]" prefix,
 * then body parts built with {@link #text} (neutral), {@link #value} (light orange - numbers, names, times),
 * {@link #good}/{@link #bad} (green/red, only where the color itself carries meaning), {@link #dim}.
 */
public final class ModChat {

    public static final int ORANGE = 0xCC6600;
    public static final int LIGHT_ORANGE = 0xFFA040;
    public static final int TEXT = 0xF0E6DC;
    public static final int DIM = 0x9A8C80;
    public static final int GOOD = 0x55FF55;
    public static final int BAD = 0xFF5555;

    private ModChat() {
    }

    public static MutableComponent prefix(String feature) { return colored("[" + feature + "] ", ThemeAccent.onDark(ThemeAccent.accent(ORANGE))); }

    public static MutableComponent text(String s) { return colored(s, TEXT); }

    public static MutableComponent value(String s) { return colored(s, ThemeAccent.onDark(ThemeAccent.light(LIGHT_ORANGE))); }

    public static MutableComponent dim(String s) { return colored(s, DIM); }

    public static MutableComponent good(String s) { return colored(s, GOOD); }

    public static MutableComponent bad(String s) { return colored(s, BAD); }

    public static MutableComponent colored(String s, int rgb) {
        return Component.literal(s).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb)));
    }

    /** Builds "[feature] " + parts. */
    public static MutableComponent line(String feature, Component... parts) {
        MutableComponent out = prefix(feature);
        for (Component part : parts) {
            out.append(part);
        }
        return out;
    }

    /** Makes a click anywhere on {@code line} run {@code command}, hovering it on every part. */
    public static MutableComponent runs(MutableComponent line, String command) {
        return line.withStyle(s -> s.withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(command))));
    }

    /**
     * Sends a local-only (client-side) message: "[feature] " + parts. No-op without a player.
     *
     * <p>Callable from any thread: the chat lists belong to the render thread, so off it the line is handed over.
     */
    public static void send(String feature, Component... parts) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            client.execute(() -> send(feature, parts));
            return;
        }
        if (client.player != null) {
            client.player.sendSystemMessage(line(feature, parts));
        }
    }

    /** A command's usage line, in chat so it can be copied. Returns 0, a command's "did nothing". */
    public static int usage(String feature, String text) {
        send(feature, text(text));
        return 0;
    }

    /** Like {@link #send} but with no "[feature]" prefix, for lines that read as the game's own (Chest Loot Compact). */
    public static void sendBare(Component line) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            client.execute(() -> sendBare(line));
            return;
        }
        if (client.player != null) {
            client.player.sendSystemMessage(line);
        }
    }

    private static final org.slf4j.Logger QUIET = ModLog.get("killer560smod-chat");

    /**
     * Logs "[feature] " + parts as plain text instead of showing it (any thread), for the automation's progress lines.
     */
    public static void log(String feature, Component... parts) { QUIET.info(line(feature, parts).getString()); }
}
