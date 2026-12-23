package com.killer560.hub.warpout;

import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.social.BestFriendsStore;
import com.killer560.hub.social.FriendsListConfig;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PlayerKind;
import com.killer560.hub.util.ServerCommands;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * /warpout &lt;ign&gt;: one guild chat line ("!warpout ign") asking the guild's bridge account to invite that player, in the
 * guild or not, to a party and warp them out; the bridge answers in a private message. The line goes out only when the player
 * runs the command: never on a timer, never queued, and not within {@link #COOLDOWN_MS} of the last one. A bare /warpout sends
 * nothing and prints the usage.
 */
public final class WarpOutCommand {

    private static final String FEATURE = "Warp Out";
    private static final String USAGE = "Usage: /warpout <ign> (the guild bridge invites that player to a party and warps them out)";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    /** Hypixel's answer to a guild chat line from a player in no guild. */
    private static final Pattern NO_GUILD = Pattern.compile("^You(?: must be| are not| aren't|'re not) in a guild\\b.*");
    /** The bridge takes one "!" line per player in this time; a faster one would only be noise in guild chat. */
    private static final long COOLDOWN_MS = 5_000L;
    /** A "not in a guild" line this soon after a send is the answer to it. */
    private static final long REPLY_MS = 3_000L;
    /** The chat box shows ten rows at a time and typing narrows them: a longer list helps nobody. */
    private static final int MAX_NAMES = 200;
    private static final int RECENT_KEEP = 20;

    /** When the last line went out (0: none, or Hypixel refused it). */
    private static long sentAtMs;
    /** The names asked for this session, newest first. */
    private static final Deque<String> RECENT = new ArrayDeque<>();

    private WarpOutCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("warpout")
                        .executes(c -> ModChat.usage(FEATURE, USAGE))
                        .then(ClientCommands.argument("ign", StringArgumentType.greedyString())
                                .suggests((c, b) -> CompletableFuture.completedFuture(names(b)))
                                .executes(c -> ask(StringArgumentType.getString(c, "ign").trim())))));
        ChatObserver.subscribe(WarpOutCommand::onChat);
    }

    /**
     * The names that start with what is typed, the likeliest first: your own, the lobby's, the party's, your friends', then
     * the last ones asked for. Only what the mod already holds, and in this order: the builder's own list sorts by letter.
     */
    private static Suggestions names(SuggestionsBuilder b) {
        Minecraft mc = Minecraft.getInstance();
        String typed = b.getRemaining();
        StringRange range = StringRange.between(b.getStart(), b.getInput().length());
        List<Suggestion> out = new ArrayList<>();
        Consumer<String> add = n -> {
            if (n != null && out.size() < MAX_NAMES && n.regionMatches(true, 0, typed, 0, typed.length())
                    && NAME.matcher(n).matches() && out.stream().noneMatch(s -> s.getText().equalsIgnoreCase(n))) {
                out.add(new Suggestion(range, n));
            }
        };
        add.accept(mc.getUser().getName());
        int lobby = out.size();
        if (mc.getConnection() != null) {
            for (PlayerInfo p : mc.getConnection().getOnlinePlayers()) {
                if (PlayerKind.isPersonId(p.getProfile().id())) {
                    add.accept(p.getProfile().name());
                }
            }
            out.subList(lobby, out.size()).sort(Suggestion::compareToIgnoreCase);
        }
        if (Modules.installed("lib-dungeon")) {
            PartyTracker.chatNames().forEach(add);
        }
        if (Modules.installed("lib-social")) {
            FriendsListConfig.getInstance().friends().forEach(f -> add.accept(f.name));
            BestFriendsStore.names(add);
        }
        RECENT.forEach(add);
        return new Suggestions(range, out);
    }

    private static int ask(String ign) {
        if (!NAME.matcher(ign).matches()) {
            return ModChat.usage(FEATURE, "That is not a Minecraft name. " + USAGE);
        }
        if (!AttackCooldown.onHypixel(Minecraft.getInstance())) {
            return ModChat.usage(FEATURE, "/warpout only works on Hypixel.");
        }
        long now = System.currentTimeMillis();
        long wait = COOLDOWN_MS - (now - sentAtMs);
        if (wait > 0) {
            return ModChat.usage(FEATURE, "Wait " + (wait + 999) / 1000 + " s before asking again; nothing was sent.");
        }
        if (!ServerCommands.toServer("gc !warpout " + ign)) {
            return ModChat.usage(FEATURE, "The guild chat line could not be sent.");
        }
        sentAtMs = now;
        RECENT.removeIf(ign::equalsIgnoreCase);
        RECENT.addFirst(ign);
        if (RECENT.size() > RECENT_KEEP) {
            RECENT.removeLast();
        }
        ModChat.send(FEATURE, ModChat.text("Sent "), ModChat.value("!warpout " + ign), ModChat.text(
                " to guild chat. The Killer560s Tavern bridge invites them to a party; they have 60 seconds to accept, and it messages you if that fails."));
        return 1;
    }

    private static void onChat(Component message) {
        if (sentAtMs == 0 || System.currentTimeMillis() - sentAtMs > REPLY_MS
                || !NO_GUILD.matcher(ChatObserver.strip(message)).matches()) {
            return;
        }
        sentAtMs = 0;
        ModChat.send(FEATURE, ModChat.text("You are not in a guild, so nothing was asked. /warpout works in the guild chat of Killer560s Tavern."));
    }
}
