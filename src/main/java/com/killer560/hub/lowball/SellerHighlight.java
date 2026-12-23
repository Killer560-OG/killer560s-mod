package com.killer560.hub.lowball;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Seller Highlight: a public chat line from another player whose message holds one of the saved words ("selling",
 * "lf lowball") gets its message drawn in the menu theme's color, so a seller stands out in a busy hub. The sender part
 * keeps its look, click and hover. Information only: one check per arriving chat line, nothing per frame.
 */
public final class SellerHighlight {

    /** "[123] * [MVP+] Name: " at the start of a public line (level, emblem and rank each optional); group 1 is the name. */
    private static final Pattern PUBLIC = Pattern.compile("^(?:\\[\\d{1,4}] )?(?:[^\\x00-\\x7F]{1,3} )?"
            + "(?!\\[(?:NPC|BOSS|CROWD|STATUE)])(?:\\[[^\\]]{1,24}] )?([A-Za-z0-9_]{1,16})(?: [^\\x00-\\x7F]{1,2})?: ");
    private static final String CODES = "0123456789abcdefklmnorABCDEFKLMNOR";

    /** The word list the pattern was made from, and the pattern (null for an empty list). */
    private static String compiledFrom;
    private static Pattern words;

    private SellerHighlight() {
    }

    public static void register() {
        ChatObserver.addRewriter(SellerHighlight::rewrite);
    }

    private static Component rewrite(Component message, String plain) {
        LowballConfig cfg = LowballConfig.getInstance();
        if (!cfg.isSellerHighlight() || !SkyblockGate.allows()) {
            return null;
        }
        Matcher m = PUBLIC.matcher(plain);
        if (!m.find() || m.group(1).equals(Minecraft.getInstance().getUser().getName())) {
            return null;
        }
        Pattern p = words(cfg.getSellerWords());
        return p == null || !p.matcher(plain).find(m.end()) ? null : paint(message, m.end());
    }

    /** One pattern for the comma-separated list: each entry at the start of a word, any case, any run of spaces between its words. */
    static Pattern words(String list) {
        if (!list.equals(compiledFrom)) {
            StringBuilder any = new StringBuilder();
            for (String entry : list.split(",")) {
                StringBuilder one = new StringBuilder();
                for (String word : entry.trim().split("\\s+")) {
                    if (!word.isEmpty()) {
                        one.append(one.length() == 0 ? "" : "\\s+").append(Pattern.quote(word));
                    }
                }
                if (one.length() > 0) {
                    any.append(any.length() == 0 ? "" : "|").append(one);
                }
            }
            words = any.length() == 0 ? null : Pattern.compile("(?<![A-Za-z])(?:" + any + ")", Pattern.CASE_INSENSITIVE);
            compiledFrom = list;
        }
        return words;
    }

    /** {@code message} with everything from color-stripped index {@code from} on in the theme's color; styles before it stay. */
    static Component paint(Component message, int from) {
        TextColor color = TextColor.fromRgb(color());
        MutableComponent out = Component.empty();
        int[] seen = {0};
        message.visit((style, text) -> {
            int cut = 0;
            while (cut < text.length() && seen[0] < from) {
                if (text.charAt(cut) == '§' && cut + 1 < text.length() && CODES.indexOf(text.charAt(cut + 1)) >= 0) {
                    cut += 2;
                } else {
                    cut++;
                    seen[0]++;
                }
            }
            if (cut > 0) {
                out.append(Component.literal(text.substring(0, cut)).withStyle(style));
            }
            if (cut < text.length()) {
                out.append(Component.literal(ChatObserver.stripCodes(text.substring(cut))).withStyle(style.withColor(color)));
            }
            return Optional.empty();
        }, Style.EMPTY);
        return out;
    }

    /** The highlight color: the theme's bright accent as the mod's own chat values use it. */
    public static int color() {
        return ThemeAccent.onDark(ThemeAccent.light(ModChat.LIGHT_ORANGE)) & 0xFFFFFF;
    }
}
