package com.killer560.hub.streamer;

import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;

/** {@code /streamer} and {@code /streamermode} (cheat build only - the caller registers this only there). */
public final class StreamerCommands {

    private static final String FEATURE = "Streamer Mode";
    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-streamer");

    private StreamerCommands() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("streamer").executes(context -> {
                toggle();
                return 1;
            }));
            dispatcher.register(ClientCommands.literal("streamermode").executes(context -> {
                toggle();
                return 1;
            }));
        });
    }

    /** No chat line: it would show on stream. The new state goes to the log only. */
    private static void toggle() {
        boolean on = StreamerMode.toggle();
        LOGGER.info("[{}] {} by command", FEATURE, on ? "on" : "off");
    }
}
