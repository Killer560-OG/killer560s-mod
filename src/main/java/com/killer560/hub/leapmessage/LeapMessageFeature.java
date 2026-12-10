package com.killer560.hub.leapmessage;

import com.killer560.hub.cringe.CringeFeature;
import com.killer560.hub.translate.TranslateFeature;
import com.killer560.hub.util.ChatObserver;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Announces every Spirit Leap to Party Chat, detected off Hypixel's own "You have teleported to X!" line. Two independent
 * message types, each with its own toggle (both on: both are sent):
 * <ul>
 *   <li>Leaping To: the user-typed message ({@link LeapMessageConfig#getCustomMessage()}) with any {@code {name}}
 *   replaced by the target's IGN. Sent first.</li>
 *   <li>Cringe: this mod's random cringe-line generator. Sent after Leaping To.</li>
 * </ul>
 * Both go through {@link com.killer560.hub.util.OutgoingChat}, which sends the first at once and spaces the next by its
 * gap, so Hypixel never refuses either as too fast.
 */
public final class LeapMessageFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-leapmessage");

    private static final Pattern LEAP_MESSAGE = Pattern.compile("^You have teleported to (.+)!$");
    /** The IGN at the end of whatever the line captured, so a rank prefix or a stray formatting code never ends up
     *  in the party message (same trailing-IGN pattern the custom leap menu reads heads with). */
    private static final Pattern IGN = Pattern.compile("([A-Za-z0-9_]{1,16})\\s*$");

    // Matched on the stripped text, through ChatObserver, which sees both paths: Fabric's GAME event never fires for a line
    // another mod cancels via ALLOW_GAME and re-adds itself.
    public static void register() {
        ChatObserver.subscribe(message -> onGameMessage(ChatObserver.strip(message)));
    }

    /** True for Hypixel's own leap line, stripped of formatting ("You have teleported to X!"). Posmsg waits on it. */
    public static boolean isLeapLine(String stripped) {
        return stripped != null && LEAP_MESSAGE.matcher(stripped).matches();
    }

    private static void onGameMessage(String text) {
        LeapMessageConfig cfg = LeapMessageConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        Matcher m = LEAP_MESSAGE.matcher(text);
        if (!m.matches()) {
            if (text.contains("You have teleported to")) {
                // Diagnostic: a leap line the exact regex rejected (e.g. stray formatting).
                LOGGER.warn("[LeapMessage] Leap-like line did NOT match regex (no party message sent): \"{}\"", text);
            }
            return;
        }
        String targetName = ign(m.group(1));

        // Both take their place in util/OutgoingChat in this order; anything asked for after the leap (a Posmsg callout)
        // goes after them.
        if (cfg.isLeapingToEnabled()) {
            sendLeapingTo(targetName);
        }
        if (cfg.isCringeEnabled() && com.killer560.hub.modules.Modules.installed("cringe")) {
            CringeFeature.sendRandom("pc");
        }
    }

    /** @return the plain IGN in {@code captured} (formatting stripped, rank prefix dropped), else the trimmed text. */
    private static String ign(String captured) {
        String plain = ChatObserver.strip(captured);
        Matcher m = IGN.matcher(plain);
        return m.find() ? m.group(1) : plain;
    }

    private static void sendLeapingTo(String targetName) {
        String message = LeapMessageConfig.getInstance().getCustomMessage().replace("{name}", targetName);
        if (!message.isBlank()) {
            TranslateFeature.sendGenerated(message, "pc");
        }
    }

    private LeapMessageFeature() {
    }
}
