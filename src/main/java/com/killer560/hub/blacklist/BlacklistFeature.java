package com.killer560.hub.blacklist;

import com.killer560.hub.autokick.AutoKickFeature;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;

/** Player Blacklist: a red line, and a kick when that switch is on, for a listed player in the party; and {@code /blacklist}. */
final class BlacklistFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-blacklist");
    private static final String CHAT = "Blacklist";

    private BlacklistFeature() {
    }

    static void register() {
        if (Modules.installed("autokick")) {
            AutoKickFeature.kickedElsewhere = name -> PlayerBlacklist.CFG.isEnabled() && PlayerBlacklist.CFG.on("kickOnJoin")
                    && PlayerBlacklist.match(name, null) != null;
        }
        // Later on this thread: the party's own chat line shows first, and every reader of it is done.
        PartyTracker.onMember((name, joined) -> Minecraft.getInstance().execute(() -> met(name, joined)));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("blacklist")
                        .executes(ctx -> ModChat.usage(CHAT, "Usage: /blacklist add NAME [reason], /blacklist remove NAME"))
                        .then(ClientCommands.literal("add").then(ClientCommands.argument("name", StringArgumentType.word())
                                .executes(ctx -> add(StringArgumentType.getString(ctx, "name"), ""))
                                .then(ClientCommands.argument("reason", StringArgumentType.greedyString())
                                        .executes(ctx -> add(StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "reason"))))))
                        .then(ClientCommands.literal("remove").then(ClientCommands.argument("name", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        PlayerBlacklist.entries().stream().map(PlayerBlacklist.Entry::name), builder))
                                .executes(ctx -> remove(StringArgumentType.getString(ctx, "name")))))));
    }

    private static void met(String name, boolean joined) {
        if (!PlayerBlacklist.CFG.isEnabled() || PlayerBlacklist.entries().isEmpty()) return;
        boolean[] warned = {false};
        // Answers with the account known now, then again if a lookup finds one: a listed player with a new name.
        PlayerNames.resolveAsync(name, id -> {
            PlayerBlacklist.Entry e = warned[0] || !PartyTracker.isMember(name) ? null : PlayerBlacklist.match(name, id);
            if (e != null) {
                warned[0] = true;
                warn(name, e, joined);
            }
        });
    }

    private static void warn(String name, PlayerBlacklist.Entry e, boolean joined) {
        MutableComponent line = ModChat.value(name).append(ModChat.bad(" is on your blacklist"));
        if (!e.name().equalsIgnoreCase(name)) line.append(ModChat.dim(" as " + e.name()));
        if (!e.reason().isEmpty()) line.append(ModChat.text(": " + e.reason()));
        if (joined && PlayerBlacklist.CFG.on("kickOnJoin") && Modules.installed("autokick") && !DungeonState.isInDungeon()) {
            boolean kicked = AutoKickFeature.queueKick(name, () -> PlayerBlacklist.CFG.isEnabled() && PlayerBlacklist.CFG.on("kickOnJoin"));
            line.append(ModChat.dim(kicked ? " - kicking." : " - not kicked, you are not the party leader."));
        }
        LOGGER.info("[Blacklist] {}", line.getString());
        ModChat.send(CHAT, line);
        if (PlayerBlacklist.CFG.on("sound")) Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 0.6f);
    }

    private static int add(String name, String reason) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && name.equalsIgnoreCase(mc.player.getGameProfile().name())) {
            ModChat.send(CHAT, ModChat.text("That is you."));
            return 0;
        }
        PlayerBlacklist.Entry e = PlayerBlacklist.add(name, reason);
        if (e == null) {
            ModChat.send(CHAT, ModChat.value(name), ModChat.text(PlayerNames.isName(name)
                    ? " was not added: the list is full (" + PlayerBlacklist.MAX + ")." : " is not a player name."));
            return 0;
        }
        ModChat.send(CHAT, ModChat.value(e.name()), ModChat.text(e.reason().isEmpty() ? " is on your blacklist."
                : " is on your blacklist: " + e.reason()), ModChat.dim(e.reason().isEmpty()
                ? " Say why with /blacklist add " + e.name() + " REASON." : ""), ModChat.dim(PlayerBlacklist.CFG.isEnabledRaw() ? ""
                : " Player Blacklist is off, so nothing warns you yet."));
        return 1;
    }

    private static int remove(String name) {
        boolean was = PlayerBlacklist.remove(name);
        ModChat.send(CHAT, ModChat.value(name), ModChat.text(was ? " is off your blacklist." : " is not on your blacklist."));
        return was ? 1 : 0;
    }
}
