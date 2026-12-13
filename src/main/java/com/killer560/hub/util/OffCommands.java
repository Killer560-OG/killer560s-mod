package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Keeps a mod command whose feature is off from reaching the server. A client command hidden with
 * {@code requires(...)} is unknown to the client dispatcher while off, so Fabric sends it to the server as typed, where
 * its name shows in the server's log. A root listed here is answered locally instead.
 */
public final class OffCommands {

    private record Gate(String feature, BooleanSupplier on) {
    }

    private static final Map<String, Gate> GATES = new HashMap<>();
    private static boolean hooked;

    private OffCommands() {
    }

    /** {@code root} (no slash) belongs to {@code feature} and exists only while {@code on}. Call beside its {@code requires}. */
    public static void gate(String root, String feature, BooleanSupplier on) {
        GATES.put(root, new Gate(feature, on));
        if (!hooked) {
            hooked = true;
            ClientSendMessageEvents.ALLOW_COMMAND.register(OffCommands::allow);
        }
    }

    /** Fabric's ALLOW_COMMAND (the command without its slash): false keeps a gated root's command off the wire. */
    public static boolean allow(String command) {
        int space = command.indexOf(' ');
        Gate g = GATES.get(space < 0 ? command : command.substring(0, space));
        if (g == null || g.on.getAsBoolean()) {
            return true;
        }
        ModChat.send(g.feature, ModChat.text(g.feature + " is turned off."));
        return false;
    }
}
