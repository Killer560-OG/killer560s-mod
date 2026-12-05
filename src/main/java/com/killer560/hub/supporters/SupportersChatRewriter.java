package com.killer560.hub.supporters;

import com.killer560.hub.util.ChatObserver;
import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites a chat line's sender token through {@link ChatObserver#addRewriter}: Hypixel chat is unstructured text.
 * {@link #SENDER} is anchored at the line start so a name merely mentioned later is never touched, and the token must
 * equal a supporter's CURRENT ign ({@link SupportersFeature#findChatSender}) before only that span is spliced.
 */
final class SupportersChatRewriter {

    // Optional channel prefix, "[rank] " tags, sender, ": ". A superset of the known formats: a miss only shows the
    // real IGN, and the exact-ign check keeps a false match harmless.
    private static final Pattern SENDER = Pattern.compile(
            "^(?:(?:Guild|Party|Co-op|Officer) > |From |To )?(?:\\[[^\\]]{1,24}] )*(\\w{1,16}): ");

    private SupportersChatRewriter() {
    }

    static void register() { ChatObserver.addRewriter(SupportersChatRewriter::rewrite); }

    private static Component rewrite(Component message, String plain) {
        if (plain.isEmpty() || !SupportersFeature.cosmeticsActive()) return null;
        Matcher m = SENDER.matcher(plain);
        if (!m.find()) return null;
        String displayText = PlayerNameDisplay.findChatSender(m.group(1));
        if (displayText == null) return null;
        try {
            return NameSplice.splice(message, new int[]{m.start(1)}, new int[]{m.end(1)}, new String[]{displayText});
        } catch (RuntimeException e) {
            return null; // a cosmetic must never break chat
        }
    }
}
