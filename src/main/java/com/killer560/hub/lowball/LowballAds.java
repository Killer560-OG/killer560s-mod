package com.killer560.hub.lowball;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.SkyblockGate;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * Lowball Ads: the Send Key or {@code /lowballad} sends one saved ad line as one chat line, the next saved line each time,
 * with {@code {purse}} filled from the scoreboard. Nothing is sent later: a press inside the chat cooldown sends nothing
 * and says so. In the cheat build {@link AutoLowballAds} also sends one by itself in each new hub.
 */
public final class LowballAds {

    public static final String FEATURE = "Lowball Ads";
    public static final String PURSE = "{purse}";
    /** Hypixel's gap between chat lines without a rank; its own refusal line sets the real one. */
    private static final long DEFAULT_COOLDOWN_MS = 3000;
    static final String REFUSAL = "You can only chat once every ";

    private static long cooldownMs = DEFAULT_COOLDOWN_MS;
    /** When this client last sent any chat line (typed or an ad). */
    private static long lastChatMs;
    private static boolean wasDown;

    private LowballAds() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LowballAds.tick", LowballAds::tick));
        ClientSendMessageEvents.CHAT.register(message -> lastChatMs = System.currentTimeMillis());
        ChatObserver.subscribe(m -> onChat(ChatObserver.strip(m)));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("lowballad")
                        .executes(c -> {
                            send(-1);
                            return 1;
                        })
                        .then(ClientCommands.argument("line", IntegerArgumentType.integer(1, LowballConfig.MAX_AD_LINES))
                                .executes(c -> {
                                    send(IntegerArgumentType.getInteger(c, "line") - 1);
                                    return 1;
                                }))));
    }

    private static void tick(Minecraft client) {
        LowballConfig cfg = LowballConfig.getInstance();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            AutoLowballAds.tick(client, cfg);
        }
        int key = cfg.getAdKey();
        if (!cfg.isAds() || key == KeyUtil.NONE || client.player == null) {
            wasDown = false;
            return;
        }
        // Tracked under a screen too: a key still down from closing one is not a fresh press.
        boolean down = KeyUtil.isBindDown(client.getWindow(), key);
        if (down && !wasDown && McCompat.screen(client) == null) {
            send(-1);
        }
        wasDown = down;
    }

    /** "You can only chat once every 3 seconds! ...": a longer gap named by the server replaces the default. */
    static void onChat(String plain) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            AutoLowballAds.onChat(plain);
        }
        if (!plain.startsWith(REFUSAL)) {
            return;
        }
        int end = REFUSAL.length();
        while (end < plain.length() && end < REFUSAL.length() + 3 && Character.isDigit(plain.charAt(end))) {
            end++;
        }
        if (end > REFUSAL.length()) {
            cooldownMs = Math.max(DEFAULT_COOLDOWN_MS, Integer.parseInt(plain.substring(REFUSAL.length(), end)) * 1000L);
        }
    }

    /** Sends saved line {@code index} (the next one in turn for -1) now, or nothing with the reason in chat. */
    static void send(int index) {
        LowballConfig cfg = LowballConfig.getInstance();
        if (!cfg.isAds()) {
            ModChat.send(FEATURE, ModChat.bad("Lowball Ads is off (Items > Lowball Ads)."));
            return;
        }
        if (SkyblockGate.blocksCommand()) {
            return;
        }
        List<String> lines = cfg.adLines();
        int at = index < 0 ? turn(cfg) : index;
        if (at < 0 || at >= lines.size() || lines.get(at).isBlank()) {
            ModChat.send(FEATURE, ModChat.bad(index < 0 ? "No ad line saved yet (Items > Lowball Ads)."
                    : "Ad line " + (index + 1) + " is empty."));
            return;
        }
        long wait = cooldownLeft();
        if (wait > 0) {
            ModChat.send(FEATURE, ModChat.bad("Chat cooldown: nothing sent. Press again in " + (wait + 999) / 1000 + " s."));
            return;
        }
        String line = fill(lines.get(at));
        if (line == null) {
            ModChat.send(FEATURE, ModChat.bad("Your purse is not on the scoreboard, so {purse} has no value: nothing sent."));
        } else if (OutgoingChat.typed(line)) {
            if (index < 0) {
                sent(cfg, at);
            }
            if (BuildVariant.CHEAT_FEATURES_ENABLED) {
                AutoLowballAds.sentHere();
            }
        }
    }

    /** The saved line whose turn it is, blank ones skipped, or -1. */
    static int turn(LowballConfig cfg) {
        List<String> lines = cfg.adLines();
        for (int i = 0; i < lines.size(); i++) {
            int at = (cfg.getAdTurn() + i) % lines.size();
            if (!lines.get(at).isBlank()) {
                return at;
            }
        }
        return -1;
    }

    /** The line as it goes to chat, or null while it needs a purse the scoreboard does not show. */
    static String fill(String line) {
        if (line.contains(PURSE)) {
            Double purse = BazaarFlipFeature.readPurse();
            if (purse == null) {
                return null;
            }
            line = line.replace(PURSE, shortCoins((long) Math.floor(purse)));
        }
        return OutgoingChat.chatSafe(line, "").replaceAll("\\s+", " ");
    }

    /** Milliseconds until Hypixel takes another chat line; 0 or less when it does now. */
    static long cooldownLeft() {
        return cooldownMs - (System.currentTimeMillis() - lastChatMs);
    }

    /** Line {@code at} went out in turn: the cooldown starts and the next line is up, also after a restart. */
    static void sent(LowballConfig cfg, int at) {
        lastChatMs = System.currentTimeMillis();
        cfg.setAdTurn(at + 1);
        SharedWriter.submit(() -> LowballConfig.getInstance().save());
    }

    /** Coins as an ad says them, never rounded up: 512m, 45.3m, 1.2b, 950k. */
    static String shortCoins(long coins) {
        long unit = coins >= 1_000_000_000L ? 1_000_000_000L : coins >= 1_000_000L ? 1_000_000L : coins >= 1_000L ? 1_000L : 1;
        if (unit == 1) {
            return Long.toString(Math.max(0, coins));
        }
        String suffix = unit == 1_000L ? "k" : unit == 1_000_000L ? "m" : "b";
        long tenths = coins / (unit / 10);
        return tenths >= 1000 || tenths % 10 == 0 ? tenths / 10 + suffix : tenths / 10 + "." + tenths % 10 + suffix;
    }

    // Testkit hooks.
    /** Forgets the last chat line, the learned gap and whose turn it is. */
    public static void resetForTest() {
        lastChatMs = 0;
        cooldownMs = DEFAULT_COOLDOWN_MS;
        LowballConfig.getInstance().setAdTurn(0);
        AutoLowballAds.resetForTest();
    }

    public static long cooldownMsForTest() {
        return cooldownMs;
    }
}
