package com.killer560.hub.dungeonextras;

import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Auto Dialogue (cheat build): when a chat line's plain text starts with {@code "Select an option: "} and does not contain
 * {@code "[BARBARIANS] [MAGES]"}, clicks its first option (a command, or Hypixel's dialogue response packet). Safety: a
 * configurable delay, a purchase/trade keyword block-list checked against the option line, the command or response key and
 * the preceding NPC line, and a 3s same-click guard.
 */
public final class AutoDialogueFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonextras");
    private static final String OPTION_PREFIX = "Select an option: ";
    private static final String FACTION_CHOICE = "[BARBARIANS] [MAGES]";
    private static final Pattern NPC_LINE = Pattern.compile("^\\[NPC] ([^:]+): (.*)$");
    /** The only commands ever sent, from the real captures: a numbered NPC option, or the YES/NO prompt of an NPC that just spoke. */
    private static final Pattern NPC_OPTION_COMMAND = Pattern.compile("^/selectnpcoption \\S+ \\S+$");
    private static final Pattern PROMPT_COMMAND = Pattern.compile("^/chatprompt [0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12} \\w+$");
    private static final Identifier DIALOGUE_RESPONSE = Identifier.fromNamespaceAndPath("skyblock", "dialogue_response");
    private static final String PROMPT_MARK = "Click an option: ";
    private static final long NPC_CONTEXT_MS = 10_000L;
    private static final long SAME_COMMAND_GUARD_MS = 3_000L;
    private static final List<String> UNSAFE_KEYWORDS = List.of(
            "buy", "buying", "bought", "purchase", "confirm", "coins", "coin", "sell", "selling", "pay", "paying",
            "trade", "trading", "bits", "gems", "cost", "costs", "price", "spend", "upgrade", "unlock", "faction",
            "reforge", "auction", "bank", "deposit", "withdraw", "give", "giving", "donate", "exchange", "swap",
            "sacrifice", "salvage", "recombobulate", "bid", "offer", "motes", "mote", "copper", "essence",
            "tokens", "token", "pelts", "gold", "fee", "rent", "reset", "delete", "remove", "destroy");
    // One precompiled pattern instead of compiling 18+ regexes per chat line.
    private static final Pattern UNSAFE_PATTERN = Pattern.compile(
            "\\b(" + String.join("|", UNSAFE_KEYWORDS.stream().map(Pattern::quote).toList()) + ")\\b");
    // Costs are often only numbers ("for 5k", "1,250", "x64", "64x") with no keyword.
    private static final Pattern COST_NUMBER = Pattern.compile(
            "\\b\\d+(?:\\.\\d+)?[kmb]\\b|\\b\\d{1,3}(?:,\\d{3})+\\b|\\bx\\d+\\b|\\b\\d+x\\b");

    private static String lastNpcName = null;
    private static long lastNpcAtMs = 0;
    /** Every [NPC] line from the last {@link #NPC_CONTEXT_MS} - a price is often said 2-3 lines before the options. */
    private static final java.util.ArrayDeque<String> recentNpcTexts = new java.util.ArrayDeque<>();
    private static final java.util.ArrayDeque<Long> recentNpcTimes = new java.util.ArrayDeque<>();

    private static ClickEvent pendingClick = null;
    private static int pendingTicks = 0;
    private static ClickEvent lastSentClick = null;
    private static long lastSentAtMs = 0;

    private AutoDialogueFeature() {
    }

    static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return; // legit jar: the feature cannot act, so it listens to nothing
        }
        ChatObserver.subscribe(AutoDialogueFeature::onChat);
    }

    private static void onChat(Component message) {
        // Switched off: no NPC bookkeeping, no regex, no string work for any chat line.
        if (!DungeonExtrasConfig.getInstance().isAutoDialogueEnabledRaw()) {
            return;
        }
        String plain = ChatObserver.strip(message).trim();
        Matcher npc = plain.startsWith("[NPC] ") ? NPC_LINE.matcher(plain) : null; // anchored on it (fps-idle-1015)
        long nowMs = System.currentTimeMillis();
        while (!recentNpcTimes.isEmpty() && nowMs - recentNpcTimes.peekFirst() > NPC_CONTEXT_MS) {
            recentNpcTimes.pollFirst();
            recentNpcTexts.pollFirst();
        }
        if (npc != null && npc.matches()) {
            lastNpcName = npc.group(1).trim();
            lastNpcAtMs = nowMs;
            recentNpcTexts.addLast(npc.group(2));
            recentNpcTimes.addLast(nowMs);
            while (recentNpcTexts.size() > 8) {
                recentNpcTexts.pollFirst();
                recentNpcTimes.pollFirst();
            }
            return;
        }
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        boolean select = plain.startsWith(OPTION_PREFIX);
        if (!cfg.isAutoDialogueEnabled() || !(select || plain.contains(PROMPT_MARK)) || plain.contains(FACTION_CHOICE)) {
            return;
        }
        // Carnival NPCs belong to the "Carnival Games" row (AutoAcceptGame); this feature never answers them.
        if (nowMs - lastNpcAtMs <= NPC_CONTEXT_MS && lastNpcName != null && lastNpcName.startsWith("Carnival ")) {
            return;
        }
        // Hypixel nests the clickable option under plain siblings (a prefix, an arrow, then the option): search depth first.
        ClickEvent click = firstClick(message);
        boolean recentNpc = nowMs - lastNpcAtMs <= NPC_CONTEXT_MS;
        if (click == null || !isDialogueClick(click, select, recentNpc, plain)) {
            return;
        }
        String npcName = recentNpc ? lastNpcName : null;
        String npcText = String.join(" ", recentNpcTexts);
        String command = describe(click);
        // The cost of an option is frequently only in its hover tooltip.
        StringBuilder hover = new StringBuilder();
        collectHover(message, hover);

        String unsafe = findUnsafeKeyword(plain + " " + command + " " + npcText + hover);
        if (unsafe != null) {
            LOGGER.info("[DungeonExtras] Auto Dialogue skipped: blocked keyword '{}' (npc='{}', command='{}').", unsafe, npcName, command);
            return;
        }
        pendingClick = click;
        pendingTicks = cfg.getAutoDialogueDelayTicks();
    }

    /**
     * Allow rule: "Select an option:" answers with /selectnpcoption or the dialogue response custom click; a "Click an option:"
     * question (the Trapper's YES/NO) answers with /chatprompt only right after an [NPC] line and when its first line is a bare
     * question. Every other command and custom click (the [GIVE ITEM] button is not on a "Select an option:" line) is never sent.
     */
    private static boolean isDialogueClick(ClickEvent click, boolean select, boolean recentNpc, String plain) {
        if (click instanceof ClickEvent.Custom custom) {
            return select && DIALOGUE_RESPONSE.equals(custom.id());
        }
        String command = ((ClickEvent.RunCommand) click).command();
        if (select) {
            return NPC_OPTION_COMMAND.matcher(command).matches();
        }
        String first = plain.strip().lines().findFirst().orElse("");
        return recentNpc && PROMPT_COMMAND.matcher(command).matches() && !first.startsWith("[") && !first.contains(": ");
    }

    /** The first run-command or server custom click event in {@code c}, depth first (our own custom clicks are skipped). */
    private static ClickEvent firstClick(Component c) {
        ClickEvent event = c.getStyle().getClickEvent();
        if (event instanceof ClickEvent.RunCommand
                || event instanceof ClickEvent.Custom custom && !custom.id().getNamespace().equals("killer560smod")) {
            return event;
        }
        for (Component sibling : c.getSiblings()) {
            ClickEvent found = firstClick(sibling);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The command, or the custom click's response key spelled as words so the block-list can read it. */
    private static String describe(ClickEvent click) {
        if (click instanceof ClickEvent.RunCommand run) {
            return run.command();
        }
        return ((ClickEvent.Custom) click).payload()
                .map(tag -> tag instanceof CompoundTag data ? data.getStringOr("responseKey", "") : "")
                .orElse("").replace('_', ' ');
    }

    private static void collectHover(Component c, StringBuilder out) {
        if (c.getStyle().getHoverEvent() instanceof HoverEvent.ShowText showText && showText.value() != null) {
            out.append(' ').append(showText.value().getString());
        }
        for (Component sibling : c.getSiblings()) {
            collectHover(sibling, out);
        }
    }

    private static String findUnsafeKeyword(String text) {
        String lower = text.toLowerCase(Locale.US);
        Matcher keyword = UNSAFE_PATTERN.matcher(lower);
        if (keyword.find()) {
            return keyword.group(1);
        }
        Matcher cost = COST_NUMBER.matcher(lower);
        return cost.find() ? cost.group() : null;
    }

    static void onClientTick(Minecraft client) {
        if (pendingClick == null) {
            return;
        }
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        if (client.player == null || client.getConnection() == null || !cfg.isAutoDialogueEnabled()) {
            pendingClick = null;
            return;
        }
        if (pendingTicks > 0) {
            pendingTicks--;
            return;
        }
        ClickEvent click = pendingClick;
        pendingClick = null;
        long now = System.currentTimeMillis();
        if (click.equals(lastSentClick) && now - lastSentAtMs < SAME_COMMAND_GUARD_MS) {
            return;
        }
        lastSentClick = click;
        lastSentAtMs = now;
        if (click instanceof ClickEvent.Custom custom) {
            // What vanilla's own chat click sends.
            client.getConnection().send(new ServerboundCustomClickActionPacket(custom.id(), custom.payload()));
        } else {
            String command = ((ClickEvent.RunCommand) click).command();
            client.getConnection().sendCommand(command.startsWith("/") ? command.substring(1) : command);
        }
        LOGGER.info("[DungeonExtras] Auto Dialogue chose '{}' (npc='{}').", describe(click), lastNpcName);
    }
}
