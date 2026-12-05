package com.killer560.hub.roomsim;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

/**
 * {@code /reset} (and {@code /reload}): rebuild the solo room being practiced and stand the player back at its spawn
 * ({@link SimBuilder#resetSingleRoom}). Outside the sim the name does not exist:
 * <ul>
 *   <li>Running it: Brigadier skips a node whose {@code requires} is false, so the line goes to the server as typed and a
 *   server's own {@code /reset} still runs.</li>
 *   <li>Seeing it: completion reads the server's command tree, which copies client nodes only if {@code canUse} was true
 *   when the commands packet arrived (possibly before {@link SimState#enter}). {@link #tick} re-applies the last packet
 *   ({@code ClientCommands.refreshCommandCompletions}) whenever {@link SimState#canAct} changes, which covers every
 *   {@code requires(canAct)} sim command.</li>
 * </ul>
 */
public final class SimResetCommand {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** {@link SimState#canAct} as of the last command-tree refresh. */
    private static boolean treeShowsSim;

    private SimResetCommand() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient}, beside the other sim registrations. */
    public static void register() {
        // In the sim /reload shadows vanilla's datapack /reload, which the sim never needs.
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            for (String name : new String[]{"reset", "reload"}) {
                dispatcher.register(ClientCommands.literal(name)
                        .requires(src -> SimState.canAct(Minecraft.getInstance()))
                        .executes(ctx -> {
                            Minecraft mc = Minecraft.getInstance();
                            // After the chat screen has closed, so the loading screen is not closed with it.
                            mc.execute(() -> SimBuilder.resetSingleRoom(mc));
                            return 1;
                        }));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("SimResetCommand.tree", SimResetCommand::tick));
    }

    private static void tick(Minecraft client) {
        if (client.getConnection() == null) {
            treeShowsSim = false;
            return;
        }
        boolean now = SimState.canAct(client);
        if (now == treeShowsSim) return;
        treeShowsSim = now;
        try {
            ClientCommands.refreshCommandCompletions();
            LOGGER.info("[SimReset] command tree refreshed: sim commands {}", now ? "shown" : "hidden");
        } catch (IllegalStateException e) {
            // No commands packet yet; it will be read with the gate as it is now.
            LOGGER.info("[SimReset] command tree not refreshed yet: {}", e.getMessage());
        }
    }
}
