package com.killer560.hub.rngmeter;

import com.killer560.hub.util.ChatObserver;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the player's effective Magic Find off drop messages ("...(+175 Magic Find)") instead of computing it. */
public final class MagicFindTracker {

    // Matches "(164% ... Magic Find)" and "(+175 Magic Find)"; the middle text varies by drop type.
    private static final Pattern MAGIC_FIND_PATTERN =
            Pattern.compile("\\(\\+?(\\d+(?:\\.\\d+)?)%?[^)]*Magic Find\\)");

    private static volatile Integer lastMagicFind = null;

    private MagicFindTracker() {
    }

    public static void register() {
        // ChatObserver, not Fabric events: other mods rewrite drop lines straight into ChatComponent.
        ChatObserver.subscribe(message -> onMessage(ChatObserver.raw(message)));
    }

    /** A line a player typed; drop lines never match. */
    private static final Pattern PLAYER_CHAT = Pattern.compile(
            "^(?:(?:Party|Guild|Officer|Co-op) > |From |To )?(?:\\[[^\\]]{1,24}] )?[A-Za-z0-9_]{1,16}(?: \\[[^\\]]{1,24}])?: ");

    private static void onMessage(String text) {
        if (!text.contains("Magic Find)")) {
            return;
        }
        // A player could type a fake "(99999% Magic Find)".
        String plain = net.minecraft.ChatFormatting.stripFormatting(text);
        if (plain == null || PLAYER_CHAT.matcher(plain.trim()).find()) return;
        Matcher m = MAGIC_FIND_PATTERN.matcher(text);
        if (m.find()) {
            try {
                // Clamped so the int cast cannot wrap.
                lastMagicFind = (int) Math.max(0, Math.min(100_000, Math.round(Double.parseDouble(m.group(1)))));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** Last observed Magic Find, or null before any drop message. */
    public static Integer getLastMagicFind() { return lastMagicFind; }
}
