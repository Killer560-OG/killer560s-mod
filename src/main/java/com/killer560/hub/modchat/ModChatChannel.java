package com.killer560.hub.modchat;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mod Chat as a chat CHANNEL, like Hypixel's party and guild channels.
 * <ul>
 * <li>{@code /kc <message>} sends one line to Mod Chat; {@code /kc} alone switches the channel, like {@code /chat k}.</li>
 * <li>{@code /chat k} (also {@code kc}, {@code mod}, {@code modchat}, {@code killer560}) switches the outgoing channel to
 *     Mod Chat: plain typed lines go to the relay instead of Hypixel. Caught at Fabric's
 *     {@link ClientSendMessageEvents#ALLOW_COMMAND}, never reaches Hypixel.</li>
 * <li>Every other {@code /chat ...} goes to Hypixel as typed and switches this channel off.</li>
 * </ul>
 * {@code /chat} itself is Hypixel's command and is never registered client-side.
 * <p>
 * <b>Never a fallback to Hypixel.</b> While the channel is Mod Chat, a line that cannot go to the relay is dropped with a
 * red line saying so: sending it to Hypixel would leak a message meant for mod users into public chat. The channel lives
 * only for the connection, so a relog never silently routes chat somewhere forgotten.
 */
public final class ModChatChannel {

    private static final Logger LOGGER = ModLog.get("killer560smod-modchat");

    /** The command as Fabric hands it (no leading slash): "chat" and at most one bounded argument. */
    private static final Pattern CHAT_COMMAND = Pattern.compile("^chat(?:\\s+(\\S{1,32}))?\\s*$", Pattern.CASE_INSENSITIVE);
    /** {@code /chat <one of these>} means Mod Chat. Hypixel's own channels (a, all, p, party, g, guild, o, officer,
     *  coop, ...) are deliberately not here. */
    static final Set<String> MOD_CHANNEL_NAMES = Set.of("k", "kc", "mod", "modchat", "killer560");

    private static volatile boolean active;
    private static boolean registered;

    private ModChatChannel() {
    }

    static void register() {
        if (registered) return;
        registered = true;
        ClientSendMessageEvents.ALLOW_COMMAND.register(ModChatChannel::allowCommand);
        ClientSendMessageEvents.ALLOW_CHAT.register(ModChatChannel::allowChat);
        // Runs on the Netty thread (CLAUDE.md); it only clears a flag, nothing in the world.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> active = false);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("kc")
                        .executes(context -> {
                            switchToModChat();
                            return 1;
                        })
                        .then(ClientCommands.literal("msg")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .then(ClientCommands.argument("text", StringArgumentType.greedyString())
                                                .executes(context -> {
                                                    String result = ModChatFeature.whisper(
                                                            StringArgumentType.getString(context, "name"),
                                                            StringArgumentType.getString(context, "text"));
                                                    if (result.startsWith("\u00a7c")) {
                                                        ModChat.send("ModChat", ModChat.bad(result.substring(2)));
                                                    }
                                                    return 1;
                                                }))))
                        .then(ClientCommands.argument("message", com.killer560.hub.util.ExceptWords.of(StringArgumentType.greedyString(), "msg"))
                                .executes(context -> {
                                    sendLine(StringArgumentType.getString(context, "message"));
                                    return 1;
                                }))));
    }

    /** True while plain typed chat goes to Mod Chat. */
    public static boolean isActive() { return active; }

    /** Switches the channel without the chat line (tests, and the channel being turned off from elsewhere). */
    public static void setActive(boolean value) { active = value; }

    /**
     * Fabric's ALLOW_COMMAND: false swallows the command (it never leaves the client). Only {@code /chat <mod name>} is
     * swallowed; any other {@code /chat} switches this channel off and still goes to Hypixel unchanged.
     */
    static boolean allowCommand(String command) {
        if (command == null) return true;
        Matcher m = CHAT_COMMAND.matcher(command.trim());
        if (!m.matches()) return true;
        String arg = m.group(1);
        if (arg != null && MOD_CHANNEL_NAMES.contains(arg.toLowerCase(Locale.ROOT))) {
            switchToModChat();
            return false;
        }
        if (arg != null && active) {
            // "/chat a", "/chat p", ...: Hypixel switches and says so itself.
            active = false;
            LOGGER.info("[ModChat] channel back to Hypixel (/chat {})", arg);
        }
        return true;
    }

    /** Fabric's ALLOW_CHAT: while the channel is Mod Chat, a plain line goes to the relay and never to Hypixel. */
    static boolean allowChat(String message) {
        if (!active) return true;
        sendLine(message);
        return false;
    }

    private static void switchToModChat() {
        if (!ModChatConfig.getInstance().isEnabled()) {
            ModChat.send("ModChat", ModChat.bad("Mod Chat is off"),
                    ModChat.dim(" - turn it on in its settings tab first. Your chat channel did not change."));
            return;
        }
        active = true;
        LOGGER.info("[ModChat] channel set to Mod Chat");
        ModChat.send("ModChat", ModChat.good("You are now in the "), ModChat.value("MOD CHAT"),
                ModChat.good(" channel"), ModChat.dim(" (/chat a, /chat p, /chat g ... to leave)"));
    }

    /**
     * One line into Mod Chat, exactly as {@code /kc <message>} sends it: to the relay or, when it cannot go, a red line
     * saying so - never to Hypixel. Also the send path for every generated line routed to Mod Chat (Auto Meow's reply,
     * {@code /cringe kc}, Spotify and Voice To Text set to Mod Chat, a typed {@code /kc} that went through Translate).
     */
    public static void sendLine(String message) {
        if (message == null || message.isBlank()) return;
        String result = ModChatFeature.send(message.trim());
        boolean failed = result.startsWith("§c");
        if (failed) {
            // Red, in chat: a dropped line must be impossible to miss. Nothing went to Hypixel.
            ModChat.send("ModChat", ModChat.bad(result.substring(2).replaceFirst("^\\[ModChat] ", "")));
        } else if (!ModChatConfig.getInstance().isLogToChat()) {
            // With Log To Chat on, the relay's echo of the line is the confirmation; without it, say it went.
            com.killer560.hub.notify.ModOverlayMessage.show(result, 3000);
        }
    }
}
