package com.killer560.hub.cheatutils;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Single entry point + shared helpers for the cheat-build-only Cheat Utils group: {@link SecretAuraFeature},
 * {@link AutoGfsFeature}, {@link AutoUltFeature}, {@link ChocolateFactoryFeature}. Also ticks {@link WitherEspFeature},
 * which is now only the F7/M7 boss-Wither detection Dungeon Mob Highlight uses (the Wither ESP toggle moved there).
 * Registering is harmless on the legit build - every feature checks its {@link CheatUtilsConfig} master getter,
 * which is hard-gated on {@code BuildVariant.CHEAT_FEATURES_ENABLED}.
 */
public final class CheatUtils {

    public static final Logger LOGGER = ModLog.get("killer560smod-cheatutils");
    public static final String CHAT_TAG = "Cheat Utils";

    private CheatUtils() {
    }

    public static void register() {
        // The three that send interactions go at the START of the tick (ActionGate's class doc): after the tick's
        // own movement packet it is an order no vanilla client produces. A Blink Charge shot's ticks click too.
        com.killer560.hub.blink.BlinkCharge.addShotTickHook(SecretAuraFeature::tick);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("CheatUtils", client -> {
            SecretAuraFeature.tick(client);
            AutoUltFeature.tick(client);
            ChocolateFactoryFeature.tick(client);
        }));
        // These two send no interactions: an ESP that only draws, and a GFS that sends a chat command.
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("CheatUtils", client -> {
            WitherEspFeature.tick(client);
            AutoGfsFeature.tick(client);
        }));
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a server line via ALLOW_GAME and re-add their own
        // copy to ChatComponent, which Fabric listeners never see. Triggers are anchored server-format lines.
        ChatObserver.subscribe(CheatUtils::onChat);
        LOGGER.debug("[CheatUtils] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        if (plain == null) {
            return;
        }
        WitherEspFeature.onChat(plain);
        AutoGfsFeature.onChat(plain);
        AutoUltFeature.onChat(plain);
    }

    /** Connected to p3sim.net (the boss-practice server). Shared by features that hide on it. */
    public static boolean isOnP3Sim() {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(java.util.Locale.ROOT).contains("p3sim");
    }

    /** hypixel.net or p3sim.net (same server gate SecretsFeature uses privately). */
    public static boolean isOnDungeonServer(Minecraft client) {
        if (client == null) {
            return false;
        }
        ServerData server = client.getCurrentServer();
        if (server == null || server.ip == null) {
            // The mod's own dungeon sim (singleplayer, no address) is a dungeon server.
            return com.killer560.hub.roomsim.SimState.canAct(client);
        }
        // A pure function of the address string, asked per slot per frame: cached for the address object it came from.
        // A guest in another player's sim over LAN (read-only; the host's server does every write).
        if (com.killer560.hub.roomsim.SimState.isGuest(client)) {
            return true;
        }
        IpVerdict last = lastIpVerdict;
        if (last != null && last.ip == server.ip) {
            return last.dungeon;
        }
        String ip = server.ip.toLowerCase(Locale.US);
        boolean dungeon = ip.contains("hypixel.net") || ip.contains("p3sim.net") || localTestServerOverride(ip);
        lastIpVerdict = new IpVerdict(server.ip, dungeon);
        return dungeon;
    }

    private record IpVerdict(String ip, boolean dungeon) {
    }

    private static volatile IpVerdict lastIpVerdict;

    /**
     * Whether a LOCAL server should be treated as a dungeon server: only localhost, only in a DEV build, and deliberately
     * not a setting, so nothing a normal user runs can convince the mod that an arbitrary server is Hypixel.
     */
    private static boolean localTestServerOverride(String ip) {
        if (!com.killer560.hub.BuildVariant.DEV_TOOLS) {
            return false;
        }
        return ip.startsWith("localhost") || ip.startsWith("127.0.0.1") || ip.startsWith("[::1]");
    }

    /** Hypixel Skyblock item id from CUSTOM_DATA "id" (same technique as DungeonBreakerFeature), or null. */
    public static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(stack); // read only, no deep copy (held item, every tick)
        return tag == null ? null : tag.contains("id") ? tag.getStringOr("id", null) : null;
    }

    /** Formatting-stripped lore lines (empty list if none). */
    public static List<String> lore(ItemStack stack) {
        List<String> out = new ArrayList<>();
        if (stack == null || stack.isEmpty()) {
            return out;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return out;
        }
        for (Component line : lore.lines()) {
            String s = ChatFormatting.stripFormatting(line.getString());
            out.add(s == null ? "" : s);
        }
        return out;
    }

    public static String plainName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        String s = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        return s == null ? "" : s;
    }
}
