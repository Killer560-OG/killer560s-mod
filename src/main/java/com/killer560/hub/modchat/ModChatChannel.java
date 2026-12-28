package com.killer560.hub.modchat;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code /kc}: {@code /kc <message>} to every mod user, {@code /kc msg <name> <message>}, {@code /kc r <message>},
 * {@code /kc ignore <name>} and {@code /kc unignore <name>} ({@link ModChatIgnore}). Typed chat is only ever redirected here while Hypixel has him muted and When Muted Send To Mod Chat is on.
 * <p>
 * <b>Never a fallback to Hypixel.</b> A line that cannot go to the relay is dropped with a red line saying so.
 */
public final class ModChatChannel {

    private static boolean registered;

    private ModChatChannel() {
    }

    static void register() {
        if (registered) return;
        registered = true;
        ClientSendMessageEvents.ALLOW_CHAT.register(ModChatChannel::allowChat);
        // Runs on the Netty thread (CLAUDE.md); it only clears a flag, nothing in the world.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (muteUntil == Long.MAX_VALUE) muteUntil = 0;
        });
        com.killer560.hub.util.ChatObserver.subscribe(m -> onServerLine(com.killer560.hub.util.ChatObserver.strip(m)));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("kc")
                        .executes(context -> {
                            ModChat.send("ModChat", ModChat.dim("/kc <message>  |  /kc msg <name> <message>  |  /kc r <message>  |  /kc ignore <name>"));
                            return 1;
                        })
                        .then(ClientCommands.literal("msg")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .then(ClientCommands.argument("text", StringArgumentType.greedyString())
                                                .executes(context -> {
                                                    ModChatDm.send(StringArgumentType.getString(context, "name"),
                                                            StringArgumentType.getString(context, "text"));
                                                    return 1;
                                                }))))
                        .then(ClientCommands.literal("r")
                                .then(ClientCommands.argument("text", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            ModChatDm.reply(StringArgumentType.getString(context, "text"));
                                            return 1;
                                        })))
                        .then(ignoreWord("ignore", true))
                        .then(ignoreWord("unignore", false))
                        .then(ClientCommands.argument("message", com.killer560.hub.util.ExceptWords.of(StringArgumentType.greedyString(), "msg", "r", "ignore", "unignore"))
                                .executes(context -> {
                                    sendLine(StringArgumentType.getString(context, "message"));
                                    return 1;
                                })), () -> ModChatConfig.getInstance().isEnabled())));
    }

    /** {@code /kc ignore|unignore <name>}, alone the list. More than a name after it is a message that starts with the word. */
    private static LiteralArgumentBuilder<FabricClientCommandSource> ignoreWord(String word, boolean ignore) {
        return ClientCommands.literal(word)
                .executes(context -> {
                    ModChatIgnore.list();
                    return 1;
                })
                .then(ClientCommands.argument("name", StringArgumentType.greedyString()).executes(context -> {
                    String rest = StringArgumentType.getString(context, "name");
                    if (ModChatDm.NAME.matcher(rest.trim()).matches()) ModChatIgnore.set(rest.trim(), ignore);
                    else sendLine(word + " " + rest);
                    return 1;
                }));
    }

    /** Fabric's ALLOW_CHAT: an all-chat line while Hypixel has him muted and the muted switch is on goes to Mod Chat. */
    static boolean allowChat(String message) {
        if (!ModChatFeature.inAllChannel.getAsBoolean()) return true;
        ModChatConfig cfg = ModChatConfig.getInstance();
        if (muted() && cfg.isMutedToModChat() && cfg.isEnabled()) {
            sendLine(message);
            return false;
        }
        lastAllLine = message;
        lastAllAt = System.currentTimeMillis();
        return true;
    }

    /** Hypixel's own lines for a muted player (anchored: a player's chat line never starts with "You"). */
    private static final Pattern MUTED = Pattern.compile("^You are currently muted\\b.{0,200}$");
    private static final Pattern EXPIRES = Pattern.compile("^Your mute will expire in ((?:\\d{1,5}[dhms]\\s*){1,4})$");
    private static final Pattern PART = Pattern.compile("(\\d{1,5})([dhms])");
    /** 0 = not muted; Long.MAX_VALUE = muted, end unknown (until he leaves the server). */
    private static volatile long muteUntil;
    private static volatile String lastAllLine;
    private static volatile long lastAllAt;

    static boolean muted() { return muteUntil > System.currentTimeMillis(); }

    /** A server line: a mute notice starts the redirect and sends the all-chat line Hypixel just refused to Mod Chat. */
    static void onServerLine(String plain) {
        if (plain == null || !plain.startsWith("You")) return;
        String s = plain.trim();
        Matcher e = EXPIRES.matcher(s);
        if (e.matches()) {
            long ms = 0;
            for (Matcher p = PART.matcher(e.group(1)); p.find(); ) {
                ms += Long.parseLong(p.group(1)) * switch (p.group(2)) {
                    case "d" -> 86_400_000L;
                    case "h" -> 3_600_000L;
                    case "m" -> 60_000L;
                    default -> 1_000L;
                };
            }
            muteUntil = System.currentTimeMillis() + ms;
            return;
        }
        if (!MUTED.matcher(s).matches()) return;
        boolean fresh = !muted();
        if (fresh) muteUntil = Long.MAX_VALUE;
        ModChatConfig cfg = ModChatConfig.getInstance();
        if (!cfg.isMutedToModChat() || !cfg.isEnabled()) return;
        if (fresh) {
            ModChat.send("ModChat", ModChat.dim("You are muted on Hypixel: what you type in all chat goes to "),
                    ModChat.value("Mod Chat"), ModChat.dim(" until the mute ends."));
        }
        String bounced = lastAllLine;
        lastAllLine = null;
        if (bounced != null && System.currentTimeMillis() - lastAllAt < 5_000) sendLine(bounced);
    }

    /**
     * One line into Mod Chat, exactly as {@code /kc <message>} sends it: to the relay or, when it cannot go, a red line
     * saying so - never to Hypixel. Also the send path for every generated line routed to Mod Chat (Auto Meow's reply,
     * {@code /cringe kc}, Party Commands' reply, Spotify and Voice To Text set to Mod Chat, a translated {@code /kc}).
     */
    public static void sendLine(String message) {
        if (message == null || message.isBlank()) return;
        // With Log To Chat on, the relay's echo of the line is the confirmation; without it, say it went.
        if (ModChatDm.chat(message) && !ModChatConfig.getInstance().isLogToChat()) {
            com.killer560.hub.notify.ModOverlayMessage.show("[ModChat] Sent.", 3000);
        }
    }
}
