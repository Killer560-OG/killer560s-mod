package com.killer560.hub.util;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

/**
 * Switch-gated client commands. While the switch is off the root is not tab-completed and a typed line goes to the server,
 * as if the mod had no such command. Fabric copies client commands into the completion tree only when the server's command
 * list arrives (and Brigadier's suggestions ignore {@code requires}), so a flipped switch replays that list.
 */
public final class CommandTreeRefresh {

    private static final Map<Object, BooleanSupplier> GATES = new LinkedHashMap<>();
    private static final Map<Object, Boolean> LAST = new LinkedHashMap<>();
    private static boolean registered;

    private CommandTreeRefresh() {
    }

    /** {@code root}, existing only while {@code on}. */
    public static LiteralArgumentBuilder<FabricClientCommandSource> gated(
            LiteralArgumentBuilder<FabricClientCommandSource> root, BooleanSupplier on) {
        watch(root.getLiteral(), on);
        return root.requires(src -> on.getAsBoolean());
    }

    /** Rebuild tab completion whenever {@code gate} changes while connected. */
    public static void watch(BooleanSupplier gate) {
        watch(gate, gate);
    }

    /** {@link #watch(BooleanSupplier)} under a key, so registering again on the next join replaces the entry. */
    public static synchronized void watch(Object key, BooleanSupplier gate) {
        GATES.put(key, gate);
        LAST.put(key, gate.getAsBoolean());
        if (!registered) {
            registered = true;
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("CommandTreeRefresh.tick", CommandTreeRefresh::tick));
        }
    }

    private static synchronized void tick(Minecraft mc) {
        boolean changed = false;
        for (Map.Entry<Object, BooleanSupplier> e : GATES.entrySet()) {
            boolean now = e.getValue().getAsBoolean();
            changed |= LAST.put(e.getKey(), now) != now;
        }
        if (changed && mc.getConnection() != null) {
            ((CommandTreeReload) mc.getConnection()).killer560smod$reloadCommands();
        }
    }
}
