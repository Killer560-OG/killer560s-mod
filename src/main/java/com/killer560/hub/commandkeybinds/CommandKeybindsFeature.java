package com.killer560.hub.commandkeybinds;

import com.killer560.hub.commandshortcuts.CommandShortcutsConfig;
import com.killer560.hub.commandshortcuts.CommandShortcutsFeature;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Chat Keybinds: a key (or mouse button) plus the exact line to send ("/" sends a command, anything else chat). Fires
 * only on the player's own press. It also owns Command Shortcuts ({@code CommandShortcutsFeature}) under one switch.
 */
public final class CommandKeybindsFeature {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-commandkeybinds");

    /** Edge-detect state, index-aligned with the bind list; resized whenever the list changes. */
    private static boolean[] wasDown = new boolean[0];
    /** The same for the custom shortcuts' keys (one per custom row, by position). */
    private static boolean[] customWasDown = new boolean[0];

    private CommandKeybindsFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("CommandKeybindsFeature.tick", CommandKeybindsFeature::tick));
    }

    private static void tick(Minecraft client) {
        CommandKeybindsConfig cfg = CommandKeybindsConfig.getInstance();
        List<CommandKeybindsConfig.Bind> binds = cfg.binds();
        List<CommandShortcutsConfig.CustomShortcut> customs = cfg.shortcuts().customs();
        if (wasDown.length != binds.size()) {
            wasDown = new boolean[binds.size()];
        }
        if (customWasDown.length != customs.size()) {
            customWasDown = new boolean[customs.size()];
        }
        boolean keysOn = cfg.isEnabled();
        boolean customOn = cfg.shortcuts().isEnabledRaw() && com.killer560.hub.util.SkyblockGate.allows();
        if (!keysOn && !customOn || client.player == null) {
            java.util.Arrays.fill(wasDown, false);
            java.util.Arrays.fill(customWasDown, false);
            return;
        }
        // With a screen open nothing fires, but the held state is still tracked: a key that closed the screen (a bind on E
        // while the inventory is open) is still down on the first free tick and must not read as a fresh press.
        boolean fire = McCompat.screen(client) == null && !com.killer560.hub.util.OutgoingChat.held.getAsBoolean();

        for (int i = 0; i < binds.size(); i++) {
            CommandKeybindsConfig.Bind bind = binds.get(i);
            boolean isDown = keysOn && bind.enabled && isBindDown(client, bind.key);
            if (fire && isDown && !wasDown[i]) {
                send(client, bind.text);
            }
            wasDown[i] = isDown;
        }

        for (int i = 0; i < customs.size(); i++) {
            CommandShortcutsConfig.CustomShortcut c = customs.get(i);
            // The key is polled first: isKeyLive trims the command string, which is wasted work on every tick a key is up.
            boolean isDown = customOn && c.key() != -1 && isBindDown(client, c.key()) && CommandShortcutsFeature.isKeyLive(c);
            if (fire && isDown && !customWasDown[i]) {
                String cmd = CommandShortcutsFeature.commandOf(c);
                if (ServerCommands.toServer(cmd)) {
                    LOGGER.info("[CommandKeybinds] sent /{}", cmd);
                }
            }
            customWasDown[i] = isDown;
        }
    }

    private static void send(Minecraft client, String text) {
        String line = text == null ? "" : com.killer560.hub.util.OutgoingChat.sendable(text).trim();
        if (line.isEmpty()) {
            return;
        }
        if (line.charAt(0) == '/') {
            String command = line.substring(1);
            if (!command.isEmpty()) {
                if (!com.killer560.hub.dungeon.SimHooks.dispatchCommand(command)) client.player.connection.sendCommand(command);
                LOGGER.info("[CommandKeybinds] sent /{}", command);
            }
            return;
        }
        client.player.connection.sendChat(line);
        LOGGER.info("[CommandKeybinds] sent chat line");
    }

    /** Polls a keyboard code through {@code KeyUtil} (GLFW's keyboard-only range) or a mouse code through {@code glfwGetMouseButton}. */
    static boolean isBindDown(Minecraft client, int code) {
        if (code == -1 || client.getWindow() == null) {
            return false;
        }
        if (CommandKeybindsConfig.isMouseCode(code)) {
            return com.killer560.hub.util.KeyUtil.isMouseDown(client.getWindow(), CommandKeybindsConfig.mouseButton(code));
        }
        return com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), code);
    }
}
