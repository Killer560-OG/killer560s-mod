package com.killer560.hub.warpout;

import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCommands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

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

    /** When the last line went out (0: none, or Hypixel refused it). */
    private static long sentAtMs;

    private WarpOutCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("warpout")
                        .executes(c -> ModChat.usage(FEATURE, USAGE))
                        .then(ClientCommands.argument("ign", StringArgumentType.greedyString())
                                .executes(c -> ask(StringArgumentType.getString(c, "ign").trim())))));
        ChatObserver.subscribe(WarpOutCommand::onChat);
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
