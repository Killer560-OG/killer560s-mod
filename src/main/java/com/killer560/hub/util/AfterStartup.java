package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * Background work with nothing to wait for at startup (the room library read, AP3's planner warm-up), started once the
 * game has finished loading instead of alongside its resource loading. Neither is needed before the first world: their
 * users wait on {@code RoomLibrary.isReady()} or start the load themselves.
 *
 * <p>Client thread only. A task registered after that point runs on the next tick.
 */
public final class AfterStartup {

    private static final List<Runnable> PENDING = new ArrayList<>();
    private static boolean registered;

    private AfterStartup() {
    }

    /** Runs {@code task} (which should hand its work to its own thread) once loading has finished. */
    public static void run(Runnable task) {
        PENDING.add(task);
        if (!registered) {
            registered = true;
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AfterStartup.tick", AfterStartup::tick));
        }
    }

    private static void tick(Minecraft client) {
        // The first screen is only set once the initial resource load has finished (Minecraft.getOverlay() is gone in 26.2).
        if (PENDING.isEmpty() || (com.killer560.hub.compat.McCompat.screen(client) == null && client.level == null)) return;
        List<Runnable> now = new ArrayList<>(PENDING);
        PENDING.clear();
        for (Runnable r : now) {
            try {
                r.run();
            } catch (RuntimeException e) {
                ModLog.get("killer560smod").warn("A startup task failed", e);
            }
        }
    }
}
