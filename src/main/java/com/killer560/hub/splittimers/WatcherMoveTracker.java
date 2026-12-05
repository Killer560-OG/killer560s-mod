package com.killer560.hub.splittimers;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;

/**
 * Times how long after the blood door opens the Watcher first moves. Movement is only believed 45 server ticks
 * (wall clock here, no tick counter) after the dialogue ends; the Watcher is the entity one id below his nametag stand.
 */
final class WatcherMoveTracker {

    private static final String WATCHER_NAME = "The Watcher";
    private static final long DIALOGUE_SETTLE_MS = 45L * 50L;

    private static long doorOpenMs = 0L;
    private static long dialogueEndMs = 0L;
    private static long moveMs = 0L;
    private static int watcherId = -1;
    private static int searchTicks = 0;

    private WatcherMoveTracker() {
    }

    static void onBloodDoorOpened() {
        if (doorOpenMs == 0L) {
            doorOpenMs = System.currentTimeMillis();
        }
    }

    static void onDialogueEnd() {
        if (dialogueEndMs == 0L) {
            dialogueEndMs = System.currentTimeMillis();
        }
    }

    static void reset() {
        doorOpenMs = 0L;
        dialogueEndMs = 0L;
        moveMs = 0L;
        watcherId = -1;
        searchTicks = 0;
    }

    /** Milliseconds from the blood door opening until the Watcher first moved, or 0 if not measured (yet). */
    static long getMoveMs() { return moveMs > 0L && doorOpenMs > 0L ? moveMs - doorOpenMs : 0L; }

    static void tick() {
        if (moveMs != 0L || doorOpenMs == 0L || dialogueEndMs == 0L
                || !(SplitTimersConfig.getInstance().isWatcherMoveSplit() || WatcherHelperConfig.getInstance().isEnabled())) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - dialogueEndMs < DIALOGUE_SETTLE_MS) return;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return;
        Entity watcher = watcherId == -1 ? null : client.level.getEntity(watcherId);
        if (watcher == null) {
            // The search walks every rendered entity, so it runs every 5th tick.
            if (++searchTicks % 5 != 1) return;
            watcher = findWatcher(client);
            if (watcher == null) return;
            watcherId = watcher.getId();
        }
        if (watcher.xo == watcher.getX() && watcher.yo == watcher.getY() && watcher.zo == watcher.getZ()) return;
        moveMs = now;
    }

    private static Entity findWatcher(Minecraft client) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand stand)) continue;
            String name = ChatFormatting.stripFormatting(stand.getName().getString());
            if (name == null || !name.contains(WATCHER_NAME)) continue;
            Entity below = client.level.getEntity(stand.getId() - 1);
            if (below != null && !(below instanceof ArmorStand)) return below;
        }
        return null;
    }
}
