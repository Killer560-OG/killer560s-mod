package com.killer560.hub.cheatutils;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Shared helpers of the Cheat Utils group (movement library); the group's ticks are {@link CheatUtilsFeatures}. */
public final class CheatUtils {

    public static final Logger LOGGER = ModLog.get("killer560smod-cheatutils");
    public static final String CHAT_TAG = "Cheat Utils";

    private CheatUtils() {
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
            return com.killer560.hub.dungeon.SimHooks.canAct(client);
        }
        // A pure function of the address string, asked per slot per frame: cached for the address object it came from.
        // A guest in another player's sim over LAN (read-only; the host's server does every write).
        if (com.killer560.hub.dungeon.SimHooks.isGuest(client)) {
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
        return com.killer560.hub.util.ItemNbt.skyblockId(stack);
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
