package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Send a command to the SERVER and nowhere else.
 * <p>
 * {@code ClientPacketListener.sendCommand} is not that. Fabric's command API mixes into it
 * ({@code handler$…$fabric-command-api-v2$onSendCommand}), so a command whose name this mod has registered
 * client-side is caught there and dispatched back into our own handler. When the handler that sent it IS that
 * handler, the result is unbounded recursion and a StackOverflowError.
 * <p>
 * That crashed real instances ({@code AuctionHouseFeature.forwardToServer} -> {@code sendCommand} -> Fabric's
 * {@code onSendCommand} -> {@code executeCommand} -> the same handler again).
 * <p>
 * {@link ServerboundChatCommandPacket} is what vanilla itself puts on the wire for a command with nothing to sign,
 * so this is the same bytes Hypixel would have received - it simply leaves from below the client dispatcher, where
 * nothing can catch it on the way out.
 * <p>
 * Use this whenever the intent is "Hypixel handles this". Keep using {@code sendCommand} where a command is meant
 * to be able to reach this mod's own client commands - a keybind or chat shortcut the player pointed at
 * {@code /ap3}, say.
 */
public final class ServerCommands {

    private static final List<Predicate<String>> BLOCKERS = new CopyOnWriteArrayList<>();
    /** A local server that answers a mod-sent command itself (the dungeon sim); the command then never goes out. */
    public static Predicate<String> localServer = command -> false;

    private ServerCommands() {
    }

    /** A feature that refuses some mod-sent commands (no leading slash). */
    public static void blocker(Predicate<String> blocks) {
        BLOCKERS.add(blocks);
    }

    /**
     * @param command the command WITHOUT its leading slash, exactly as {@code sendCommand} takes it.
     * @return true if it went.
     */
    public static boolean toServer(String command) {
        if (command == null || command.isBlank()) return false;
        command = OutgoingChat.sendable(command);
        // Mod-sent commands leave here, below Fabric's ALLOW_COMMAND that catches typed ones.
        for (Predicate<String> blocker : BLOCKERS) {
            if (blocker.test(command)) return false;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || player.connection == null) return false;
        if (localServer.test(command)) return true;
        player.connection.send(new ServerboundChatCommandPacket(command));
        return true;
    }
}
