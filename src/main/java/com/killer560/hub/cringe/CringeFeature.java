package com.killer560.hub.cringe;

import com.killer560.hub.notify.ModOverlayMessage;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Sends a random {@link CringeLines} line through the same Auto Correct/Chat Emotes/Translate pipeline as typed chat, optionally to a chat channel ("/cringe party"). */
public final class CringeFeature {

    /** Alias (as typed after "/cringe") -&gt; the real channel command word to send through. */
    private static final Map<String, String> CHANNEL_ALIASES = buildAliases();

    public static void sendRandom() {
        sendRandom(null);
    }

    public static void sendRandom(String channelCommandWord) {
        if (!CringeConfig.getInstance().isEnabled()) {
            ModOverlayMessage.show("§c[Killer560's Mod] Cringe is off (its switch in the menu)", 3000);
            return;
        }
        com.killer560.hub.util.OutgoingChat.generated.accept(randomLine(), channelCommandWord);
    }

    public static String randomLine() {
        List<String> lines = CringeLines.all();
        return lines.get(ThreadLocalRandom.current().nextInt(lines.size()));
    }

    /** @return the real channel command word for {@code alias} (e.g. "party" -&gt; "pc"), or null. */
    public static String resolveChannel(String alias) {
        return CHANNEL_ALIASES.get(alias.toLowerCase(Locale.US));
    }

    public static Iterable<String> channelAliases() {
        return CHANNEL_ALIASES.keySet();
    }

    /** The /cringe command, with its channel names as suggestions. */
    public static void registerCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            SuggestionProvider<FabricClientCommandSource> channels = (context, builder) -> {
                String remaining = builder.getRemaining().toLowerCase(Locale.US);
                for (String alias : CHANNEL_ALIASES.keySet()) {
                    if (alias.startsWith(remaining)) {
                        builder.suggest(alias);
                    }
                }
                return builder.buildFuture();
            };
            dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("cringe")
                    .executes(context -> {
                        if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
                        sendRandom();
                        return 1;
                    })
                    .then(ClientCommands.argument("channel", StringArgumentType.word())
                            .suggests(channels)
                            .executes(context -> {
                                if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
                                String typed = StringArgumentType.getString(context, "channel");
                                String channel = resolveChannel(typed);
                                if (channel == null) {
                                    ModOverlayMessage.show("§c[Killer560's Mod] Unknown chat channel: " + typed, 3000);
                                    return 0;
                                }
                                sendRandom(channel);
                                return 1;
                            })), () -> CringeConfig.getInstance().isEnabled()));
        });
    }

    private static Map<String, String> buildAliases() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("pc", "pc");
        m.put("party", "pc");
        m.put("p", "pc");
        m.put("gc", "gc");
        m.put("guild", "gc");
        m.put("g", "gc");
        m.put("oc", "oc");
        m.put("officer", "oc");
        m.put("cc", "cc");
        m.put("coop", "cc");
        m.put("ac", "ac");
        m.put("all", "ac");
        m.put("a", "ac");
        // Mod Chat (the mod's own relay channel): TranslateFeature sends "kc" to the relay, never to Hypixel.
        m.put("kc", "kc");
        m.put("mod", "kc");
        m.put("modchat", "kc");
        m.put("r", "r");
        m.put("reply", "r");
        return m;
    }

    private CringeFeature() {
    }
}
