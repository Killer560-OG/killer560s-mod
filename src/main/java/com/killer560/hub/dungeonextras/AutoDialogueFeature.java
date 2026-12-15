package com.killer560.hub.dungeonextras;

import com.killer560.hub.util.ChatColors;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.OutgoingChat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Auto Dialogue (cheat build). Hypixel's NPC dialogue is one system message: a question lead ending in ':' or '?'
 * ("Select an option: ", "...?\nClick an option: ") followed by bracketed options, each clickable through an answer
 * channel (the skyblock:dialogue_response custom click, /selectnpcoption, /chatprompt). Options are colored by meaning:
 * green goes ahead, gold asks for more, red declines. It clicks the green option, the only option, or (uncolored
 * options) the first; a colored choice with no green option is a real decision and is left to the player.
 */
public final class AutoDialogueFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonextras");
    private static final Pattern NPC_LINE = Pattern.compile("^\\[NPC] ([^:]+): (.*)$");
    private static final Pattern NPC_OPTION_COMMAND = Pattern.compile("^/selectnpcoption \\S+ \\S+$");
    private static final Pattern PROMPT_COMMAND = Pattern.compile("^/chatprompt [0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12} \\w+$");
    private static final Identifier DIALOGUE_RESPONSE = Identifier.fromNamespaceAndPath("skyblock", "dialogue_response");
    private static final long NPC_CONTEXT_MS = 10_000L;
    private static final long SAME_CLICK_GUARD_MS = 3_000L;
    // Applied to the picked option, its answer key and its hover, and for a real choice to the NPC's question: never to
    // the other options, and never to the NPC's talk before a lone option (nothing is decided there).
    private static final Pattern UNSAFE = Pattern.compile("\\b(buy|buying|purchase|pay|paying|sell|selling|trade|trading|spend"
            + "|cost|costs|price|fee|faction|coins?|bits|gems|motes|copper|confirm|donate|sacrifice|salvage|delete|reset|destroy)\\b"
            + "|\\b\\d+(?:\\.\\d+)?[kmb]\\b|\\b\\d{1,3}(?:,\\d{3})+\\b");

    private static final Pattern TRAILING_LAYOUT = Pattern.compile("[^\\p{L}\\p{N}:?]+$");

    enum Tone { GO, PLAIN, MORE, DECLINE }

    record Option(ClickEvent click, String text, Tone tone, String hover) { }

    private static String lastNpcName;
    private static long lastNpcAtMs;
    /** The NPC's lines since its last options (at most 8, 10 s): the question an option answers. */
    private static final java.util.ArrayDeque<String> question = new java.util.ArrayDeque<>();

    private static ClickEvent pendingClick;
    private static String pendingNpc;
    private static int pendingTicks;
    private static Object pendingLevel;
    private static ClickEvent lastSentClick;
    private static long lastSentAtMs;

    private AutoDialogueFeature() {
    }

    static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ChatObserver.subscribe(AutoDialogueFeature::onChat);
    }

    private static void onChat(Component message) {
        if (!DungeonExtrasConfig.getInstance().isAutoDialogueEnabledRaw()) {
            return;
        }
        String plain = ChatObserver.strip(message).trim();
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastNpcAtMs > NPC_CONTEXT_MS) {
            question.clear();
        }
        if (plain.startsWith("[NPC] ")) {
            Matcher npc = NPC_LINE.matcher(plain);
            if (npc.matches()) {
                String name = npc.group(1).trim();
                // The NPC went on: the dialogue moved past the options still waiting (he clicked one himself).
                if (pendingClick != null && name.equals(pendingNpc)) {
                    pendingClick = null;
                }
                lastNpcName = name;
                lastNpcAtMs = nowMs;
                question.addLast(npc.group(2));
                if (question.size() > 8) question.pollFirst();
            }
            return;
        }
        if (!DungeonExtrasConfig.getInstance().isAutoDialogueEnabled() || plain.indexOf('[') < 0) {
            return;
        }
        boolean recentNpc = nowMs - lastNpcAtMs <= NPC_CONTEXT_MS;
        if (recentNpc && lastNpcName != null && lastNpcName.startsWith("Carnival ")) {
            return; // the Carnival Games row answers those
        }
        StringBuilder lead = new StringBuilder();
        List<Option> options = new ArrayList<>();
        collect(message, lead, options);
        Option pick = choose(lead.toString(), options, recentNpc);
        if (pick == null) {
            return;
        }
        String npcName = recentNpc ? lastNpcName : null;
        String q = String.join(" ", question);
        question.clear();
        String judged = pick.text() + " " + describe(pick.click()) + " " + pick.hover() + (options.size() > 1 ? " " + q : "");
        Matcher unsafe = UNSAFE.matcher(judged.toLowerCase(Locale.US));
        if (unsafe.find()) {
            LOGGER.info("[DungeonExtras] Auto Dialogue left '{}' to you: '{}' (npc='{}').", pick.text(), unsafe.group(), npcName);
            return;
        }
        int delay = DungeonExtrasConfig.getInstance().getAutoDialogueDelayTicks();
        pendingClick = pick.click();
        pendingNpc = npcName;
        pendingTicks = delay + ThreadLocalRandom.current().nextInt(delay / 2 + 3);
        pendingLevel = Minecraft.getInstance().level;
    }

    /**
     * The option to click, or null. A dialogue message is a question lead (its text before the first option, ending in
     * ':' or '?', with no "Name: text" speech in it) and bracketed options on an answer channel; a command channel also
     * needs the NPC to have just spoken. A standalone button such as [GIVE ITEM] has no lead and is never a choice.
     */
    static Option choose(String lead, List<Option> options, boolean recentNpc) {
        if (options.isEmpty()) return null;
        // Trailing arrows and bullets ("Select an option: ▶ ") are layout, not part of the question.
        String l = TRAILING_LAYOUT.matcher(ChatObserver.stripCodes(lead)).replaceAll("");
        if (!(l.endsWith(":") || l.endsWith("?"))) return null;
        for (String line : l.split("\n")) {
            if (line.strip().contains(": ")) return null;
        }
        for (Option o : options) {
            if (o.click() instanceof ClickEvent.RunCommand && !recentNpc) return null;
        }
        Option first = options.get(0);
        if (options.size() == 1 || options.stream().allMatch(o -> o.tone() == Tone.PLAIN)) return first;
        return options.stream().filter(o -> o.tone() == Tone.GO).findFirst().orElse(null);
    }

    /** Depth first: text before the first option goes in {@code lead}, each bracketed answer-channel node is an option. */
    private static void collect(Component c, StringBuilder lead, List<Option> out) {
        TextColor own = c.getStyle().getColor();
        String text = textOf(c);
        ClickEvent click = c.getStyle().getClickEvent();
        if (click != null && isAnswer(click)) {
            String label = c.getString();
            String bare = ChatObserver.stripCodes(label).strip();
            if (bare.startsWith("[") && bare.endsWith("]")) {
                out.add(new Option(click, bare, tone(own != null ? own : colorIn(c), label), hoverOf(c)));
            }
            return;
        }
        if (out.isEmpty()) lead.append(text);
        for (Component s : c.getSiblings()) {
            collect(s, lead, out);
        }
    }

    private static String textOf(Component c) {
        StringBuilder sb = new StringBuilder();
        c.getContents().visit(s -> {
            sb.append(s);
            return java.util.Optional.empty();
        });
        return sb.toString();
    }

    private static boolean isAnswer(ClickEvent click) {
        if (click instanceof ClickEvent.Custom custom) return DIALOGUE_RESPONSE.equals(custom.id());
        if (click instanceof ClickEvent.RunCommand run) {
            return NPC_OPTION_COMMAND.matcher(run.command()).matches() || PROMPT_COMMAND.matcher(run.command()).matches();
        }
        return false;
    }

    /** The option's own color: its style, a child's style, else the first legacy color code in its text. */
    private static TextColor colorIn(Component c) {
        for (Component s : c.getSiblings()) {
            if (s.getStyle().getColor() != null) return s.getStyle().getColor();
        }
        return null;
    }

    static Tone tone(TextColor color, String label) {
        ChatFormatting f = null;
        if (color != null) {
            for (ChatFormatting c : ChatFormatting.values()) {
                if (ChatColors.isColor(c) && ChatColors.RGB[c.ordinal()] == color.getValue()) {
                    f = c;
                    break;
                }
            }
        } else {
            for (int i = 0; i + 1 < label.length(); i++) {
                ChatFormatting code = label.charAt(i) == '§' ? ChatFormatting.getByCode(label.charAt(i + 1)) : null;
                if (code != null && ChatColors.isColor(code)) {
                    f = code;
                    break;
                }
            }
        }
        if (f == null) return Tone.PLAIN;
        return switch (f) {
            case GREEN, DARK_GREEN -> Tone.GO;
            case GOLD, YELLOW -> Tone.MORE;
            case RED, DARK_RED -> Tone.DECLINE;
            default -> Tone.PLAIN;
        };
    }

    private static String hoverOf(Component c) {
        return c.getStyle().getHoverEvent() instanceof HoverEvent.ShowText t && t.value() != null ? t.value().getString() : "";
    }

    /** The command, or the custom click's answer key spelled as words. */
    private static String describe(ClickEvent click) {
        if (click instanceof ClickEvent.RunCommand run) {
            return run.command();
        }
        return ((ClickEvent.Custom) click).payload()
                .map(tag -> tag instanceof CompoundTag data ? data.getStringOr("responseKey", "") : "")
                .orElse("").replace('_', ' ');
    }

    static void onClientTick(Minecraft client) {
        if (pendingClick == null) {
            return;
        }
        if (client.player == null || client.getConnection() == null || client.level != pendingLevel
                || !DungeonExtrasConfig.getInstance().isAutoDialogueEnabled()) {
            pendingClick = null;
            return;
        }
        if (pendingTicks > 0) {
            pendingTicks--;
            return;
        }
        ClickEvent click = pendingClick;
        boolean command = click instanceof ClickEvent.RunCommand;
        // A command waits for him to stand still (experimental Grim's ChatC): until then the options stay live, and
        // only the NPC going on, newer options or a world change take them away.
        if (command && !OutgoingChat.standingStill()) {
            return;
        }
        pendingClick = null;
        long now = System.currentTimeMillis();
        if (click.equals(lastSentClick) && now - lastSentAtMs < SAME_CLICK_GUARD_MS) {
            return;
        }
        lastSentClick = click;
        lastSentAtMs = now;
        if (command) {
            OutgoingChat.command(((ClickEvent.RunCommand) click).command().substring(1));
        } else {
            ClickEvent.Custom custom = (ClickEvent.Custom) click;
            client.getConnection().send(new ServerboundCustomClickActionPacket(custom.id(), custom.payload()));
        }
        LOGGER.info("[DungeonExtras] Auto Dialogue chose '{}' (npc='{}').", describe(click), pendingNpc);
    }
}
