package com.killer560.hub.qol;

import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chat Mention Alert: a title and a sound when another player's chat line - in party, guild or officer, co-op, a private
 * message or all chat, each its own switch - says your name, or one of your Extra Words, as a whole word. Read with the
 * same anchored player-line shapes as Auto Meow and Party Commands (a real rank, a {@code [A-Za-z0-9_]{1,16}} name, a
 * body of at most 256 characters), so a server line or an NPC never counts, and your own lines never do. Display only:
 * nothing is sent, and nothing from a player's line is logged.
 */
public final class MentionAlertFeature {

    private static final String NAME = "([A-Za-z0-9_]{1,16})";
    private static final String RANK = "(?:\\[[^]]{1,20}] )?";
    private static final String BODY = ": ?(.{1,256})$";

    enum Channel { PARTY, GUILD, COOP, PRIVATE, ALL }

    static final Pattern PARTY_LINE = Pattern.compile("^Party > " + RANK + NAME + "(?: [ቾ⚒])?" + BODY);
    static final Pattern GUILD_LINE = Pattern.compile("^(?:Guild|Officer) > " + RANK + NAME + "(?: \\[[^]]{1,20}])?" + BODY);
    static final Pattern COOP_LINE = Pattern.compile("^Co-op > " + RANK + NAME + "(?: [ቾ⚒])?" + BODY);
    static final Pattern PRIVATE_LINE = Pattern.compile("^From " + RANK + NAME + BODY);
    static final Pattern ALL_LINE = Pattern.compile("^(?:\\[\\d{1,4}] )?(?:[^\\x00-\\x7F]{1,2} )?"
            + "(?:\\[(?:VIP|VIP\\+|MVP|MVP\\+|MVP\\+\\+|YOUTUBE|ADMIN|GM|MOD|HELPER|OWNER|MOJANG|EVENTS|PIG\\+\\+\\+|INNIT)] )?"
            + NAME + ": (.{1,256})$");

    private static final Pattern[] SHAPES = {PARTY_LINE, GUILD_LINE, COOP_LINE, PRIVATE_LINE, ALL_LINE};
    private static final Channel[] CHANNELS = Channel.values();

    private static volatile int mentions;
    private static volatile String lastSender;
    private static volatile String lastTitle;

    private MentionAlertFeature() {
    }

    public static void register() {
        ChatObserver.subscribe(MentionAlertFeature::onChat);
    }

    private static void onChat(Component message) {
        MentionAlertConfig cfg = MentionAlertConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        String[] hit = check(ChatObserver.strip(message), mc.player.getGameProfile().name(), cfg);
        if (hit == null) {
            return;
        }
        mentions++;
        lastSender = hit[0];
        if (cfg.isTitle()) {
            lastTitle = "§eMentioned by §b" + hit[0];
            DungeonAlertsFeature.showTitle(lastTitle, "§7in " + hit[1], 0, 30, 10);
        }
        if (cfg.isSound()) {
            DungeonAlertsFeature.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
        }
    }

    /**
     * {sender, channel name} when {@code plain} is another player's line, in a channel switched on, that names
     * {@code self} or an extra word; else null. Package-private for a harness.
     */
    static String[] check(String plain, String self, MentionAlertConfig cfg) {
        if (plain == null || plain.length() > 400 || self == null) {
            return null;
        }
        for (int i = 0; i < SHAPES.length; i++) {
            Matcher m = SHAPES[i].matcher(plain);
            if (!m.matches()) {
                continue;
            }
            Channel ch = CHANNELS[i];
            if (!on(ch, cfg)) {
                return null;
            }
            String sender = m.group(1);
            if (sender.equalsIgnoreCase(self)) {
                return null;
            }
            String body = m.group(2);
            for (String w : words(self, cfg)) {
                if (containsWord(body, w)) {
                    return new String[]{sender, label(ch)};
                }
            }
            return null;
        }
        return null;
    }

    private static boolean on(Channel ch, MentionAlertConfig cfg) {
        return switch (ch) {
            case PARTY -> cfg.isParty();
            case GUILD -> cfg.isGuild();
            case COOP -> cfg.isCoop();
            case PRIVATE -> cfg.isPrivateMessages();
            case ALL -> cfg.isAllChat();
        };
    }

    private static String label(Channel ch) {
        return switch (ch) {
            case PARTY -> "party chat";
            case GUILD -> "guild chat";
            case COOP -> "co-op chat";
            case PRIVATE -> "a private message";
            case ALL -> "all chat";
        };
    }

    static List<String> words(String self, MentionAlertConfig cfg) {
        List<String> out = new ArrayList<>();
        out.add(self);
        for (String w : cfg.getExtraWords().split(",")) {
            String t = w.trim();
            if (t.length() >= 2 && t.length() <= 32) {
                out.add(t);
            }
        }
        return out;
    }

    /** Case-insensitive whole-word match (letters, digits and _ are word characters). */
    static boolean containsWord(String body, String word) {
        String b = body.toLowerCase(Locale.ROOT);
        String w = word.toLowerCase(Locale.ROOT);
        int i = b.indexOf(w);
        while (i >= 0) {
            boolean startOk = i == 0 || !isWordChar(b.charAt(i - 1));
            int end = i + w.length();
            boolean endOk = end >= b.length() || !isWordChar(b.charAt(end));
            if (startOk && endOk) {
                return true;
            }
            i = b.indexOf(w, i + 1);
        }
        return false;
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Testkit: mentions alerted since the game started. */
    public static int mentions() {
        return mentions;
    }

    public static String lastSender() {
        return lastSender;
    }

    /** Testkit: the last title shown, or null. */
    public static String lastTitle() {
        return lastTitle;
    }
}
