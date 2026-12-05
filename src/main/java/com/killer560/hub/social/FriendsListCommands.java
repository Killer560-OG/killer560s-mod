package com.killer560.hub.social;

import com.killer560.hub.util.ModChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/**
 * {@code /fl}: toggles between this mod's Friends List and Hypixel's own.
 * <ul>
 * <li>bare {@code /fl} opens {@link FriendsListScreen} when {@link FriendsListConfig#isEnabled()} is on, otherwise
 * forwards to Hypixel's real {@code /fl} (the setting ships off, so it never hijacks {@code /fl} unasked).</li>
 * <li>{@code /flcustom} always opens our list.</li>
 * </ul>
 * The client {@code fl} literal does not affect Hypixel's separate {@code /f add} and {@code /f remove}.
 * <p>
 * Forwarding goes through {@link com.killer560.hub.util.ServerCommands}, never {@code sendCommand}: Fabric's command
 * API hooks {@code sendCommand}, so forwarding "fl" there looped back into this handler until the stack ran out.
 */
public final class FriendsListCommands {

    private FriendsListCommands() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient}. */
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("fl")
                    .executes(context -> handleFl(""))
                    .then(ClientCommands.argument("args", StringArgumentType.greedyString())
                            .executes(context -> handleFl(StringArgumentType.getString(context, "args")))));

            dispatcher.register(ClientCommands.literal("flcustom")
                    .executes(context -> customSubcommand(""))
                    .then(ClientCommands.argument("args", StringArgumentType.greedyString())
                            .executes(context -> customSubcommand(StringArgumentType.getString(context, "args")))));
        });
    }

    private static int handleFl(String args) {
        return FriendsListConfig.getInstance().isEnabled() ? customSubcommand(args) : forwardToHypixel(args);
    }

    /** Blank opens the menu. {@code add <name>} / {@code remove <name>} are chat shortcuts for the menu's Add box and Remove button. */
    private static int customSubcommand(String args) {
        String trimmed = args == null ? "" : args.trim();
        if (trimmed.isEmpty()) return openCustomScreen();
        String[] parts = trimmed.split("\\s+", 2);
        String sub = parts[0].toLowerCase(Locale.US);
        String name = parts.length > 1 ? parts[1].trim() : "";
        switch (sub) {
            case "add" -> {
                if (name.isEmpty()) {
                    ModChat.send("Friends List", ModChat.bad("Usage: /fl add <name>"));
                    return 0;
                }
                return addByName(name);
            }
            case "remove" -> {
                if (name.isEmpty()) {
                    ModChat.send("Friends List", ModChat.bad("Usage: /fl remove <name>"));
                    return 0;
                }
                return removeByName(name);
            }
            default -> {
                ModChat.send("Friends List", ModChat.bad("Unknown option \"" + sub + "\". "),
                        ModChat.text("Use /fl, /fl add <name>, /fl remove <name>."));
                return 0;
            }
        }
    }

    /** Sends the real {@code /f add <name>}; Hypixel validates the name and the list updates from the next {@code /fl} sync. */
    private static int addByName(String name) { return FriendsListSync.requestAdd(name) ? 1 : 0; }

    private static int removeByName(String name) { return FriendsListSync.requestRemove(name) ? 1 : 0; }

    private static int openCustomScreen() {
        Minecraft client = Minecraft.getInstance();
        // Deferred: the chat screen closing after the command would replace this screen on the same tick.
        client.execute(() -> client.setScreenAndShow(new FriendsListScreen(null)));
        return 1;
    }

    private static int forwardToHypixel(String args) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.player.connection == null) return 0;
        String trimmed = args == null ? "" : args.trim();
        // Below the client dispatcher (see ServerCommands), or "fl" feeds straight back into this handler.
        com.killer560.hub.util.ServerCommands.toServer(trimmed.isEmpty() ? "fl" : "fl " + trimmed);
        return 1;
    }
}
