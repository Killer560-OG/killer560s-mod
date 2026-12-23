package com.killer560.hub.warpout;

import com.google.gson.JsonObject;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.relay.RelayCalls;
import com.killer560.hub.social.BestFriendsStore;
import com.killer560.hub.social.FriendsListConfig;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PlayerKind;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.StringRange;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * /warpout &lt;ign&gt; [reason]: asks the relay to have the Killer560s Tavern bridge account invite that player, in the guild or
 * not, to a party and warp them out. Nothing is typed in the game, so it works without a guild too. The relay knows the asker by the
 * account the call is signed in with; it decides who may ask, how often and what a reason may say, and its line is shown as it
 * is. One request per typed command: never on a timer, never repeated. A bare /warpout asks nothing and prints the usage.
 */
public final class WarpOutCommand {

    /** The ModNet key a harness may point at a fake. */
    public static final String SERVICE = "warpout-relay";
    private static final String FEATURE = "Warp Out";
    private static final String USAGE = "Usage: /warpout <ign> [reason] (the guild bridge invites that player to a party and warps them out; the reason goes to them in a private message)";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    /** Longer than any request takes: 60 s to accept, and the waits before and after. */
    private static final long FOLLOW_MS = 120_000L;
    /** The chat box shows ten rows at a time and typing narrows them: a longer list helps nobody. */
    private static final int MAX_NAMES = 200;
    private static final int RECENT_KEEP = 20;

    /** The names asked for this session, newest first. */
    private static final Deque<String> RECENT = new ArrayDeque<>();

    private WarpOutCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("warpout")
                        .executes(c -> ModChat.usage(FEATURE, USAGE))
                        .then(ClientCommands.argument("ign", StringArgumentType.word())
                                .suggests((c, b) -> CompletableFuture.completedFuture(names(b)))
                                .executes(c -> ask(StringArgumentType.getString(c, "ign"), ""))
                                .then(ClientCommands.argument("reason", StringArgumentType.greedyString())
                                        .executes(c -> ask(StringArgumentType.getString(c, "ign"),
                                                StringArgumentType.getString(c, "reason").trim()))))));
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

    private static int ask(String ign, String reason) {
        if (!NAME.matcher(ign).matches()) {
            return ModChat.usage(FEATURE, "That is not a Minecraft name. " + USAGE);
        }
        JsonObject body = new JsonObject();
        body.addProperty("ign", ign);
        if (!reason.isEmpty()) {
            body.addProperty("reason", reason);
        }
        RelayCalls.call(SERVICE, "POST", "/warpout", body).thenAcceptAsync(r -> {
            String said = string(r, "text");
            String id = string(r, "id");
            say(!said.isEmpty() ? said : r.status() == 404 // a relay without the route
                    ? "Nothing was asked: the mod's server does not take warp outs from the mod yet. Type !warpout " + ign
                            + " in the guild chat of Killer560s Tavern, or use /warpout in the Discord."
                    : "The mod's server gave no clear answer (" + r.error()
                            + "), so nothing may have been asked. If no party invite comes in a few seconds, try again.");
            if (r.ok() && !id.isEmpty()) {
                RECENT.removeIf(ign::equalsIgnoreCase);
                RECENT.addFirst(ign);
                if (RECENT.size() > RECENT_KEEP) {
                    RECENT.removeLast();
                }
                follow(ign, id, System.currentTimeMillis() + FOLLOW_MS);
            }
        }, Minecraft.getInstance());
        return 1;
    }

    /** Says how request {@code id} ended, once. The relay answers each call at the end of the request, or empty after 6 s. */
    private static void follow(String ign, String id, long until) {
        RelayCalls.call(SERVICE, "GET", "/warpout?id=" + id, null).thenAcceptAsync(r -> {
            String said = string(r, "text");
            if (!said.isEmpty()) {
                say(said);
            } else if (r.status() == 404 || System.currentTimeMillis() > until) { // 404: the relay restarted and forgot it
                say("There is no word on how the warp out of " + ign + " ended.");
            } else {
                CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS).execute(() -> follow(ign, id, until));
            }
        }, Minecraft.getInstance());
    }

    private static String string(RelayCalls.Reply r, String key) {
        return r.body().has(key) && r.body().get(key).isJsonPrimitive() ? r.body().get(key).getAsString() : "";
    }

    private static void say(String text) {
        ModChat.send(FEATURE, ModChat.text(text));
    }
}
