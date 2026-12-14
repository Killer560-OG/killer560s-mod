package com.killer560.hub.doorhelpers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

/**
 * Auto Door Opener (cheat build only;) - owns the shared gating (the reference
 * {@code Island.Dungeon(inClear = true)} + {@code Dungeon.isDead}) and drives {@link DoorScanner} while the
 * feature is on.
 * <p>
 * killer560, 2026-09-27: "Remove look at doors as a setting from door helpers ... And rename it to auto door
 * opener." This used to also own Look At Door (a separate camera-turn feature); that is gone entirely, so this
 * class is just {@link AutoDoorOpenerFeature}'s gate now, not a shared umbrella for two features.
 */
public final class DoorHelpersFeature {

    static final Logger LOGGER = ModLog.get("killer560smod-doorhelpers");

    private static boolean wasInClear = false;

    private DoorHelpersFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("DoorHelpersFeature.onEndTick", DoorHelpersFeature::onEndTick));
        // ChatObserver, not a raw GAME listener: it catches a throw per listener (a throw on the packet path
        // disconnects him), also sees lines another chat mod canceled and re-added, and de-duplicates.
        // Off (or a legit build): nothing is armed, so a key line seen while it is off cannot leave a stale
        // window that clicks a door the moment it is turned on.
        com.killer560.hub.util.ChatObserver.subscribe(message -> {
            if (DoorHelpersConfig.getInstance().isAutoDoorEnabled()) {
                AutoDoorOpenerFeature.onChat(com.killer560.hub.util.ChatObserver.strip(message));
            }
        });
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register(
                    (level, chunk) -> ClearWitherDoors.chunkSent(level, chunk.getPos().x(), chunk.getPos().z()));
        }
        LOGGER.debug("[DoorHelpers] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    private static void onEndTick(Minecraft client) {
        AutoDoorOpenerFeature.turnTick(client); // first, always: a body turned for a door click is given back
        DoorHelpersConfig cfg = DoorHelpersConfig.getInstance();
        boolean anyEnabled = cfg.isAutoDoorEnabled() || ClearWitherDoors.wanted()
                || ClearWitherDoors.particlesWanted();
        String gate = gate(client, anyEnabled);
        boolean inClear = gate == null;
        if (wasInClear && !inClear) {
            DoorScanner.reset();
            if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
                ClearWitherDoors.restore(client);
            }
            AutoDoorOpenerFeature.cancelPending("left clear (" + gate + ")");
        }
        wasInClear = inClear;
        if (!inClear) {
            return;
        }
        DoorScanner.tick(client);
        if (ClearWitherDoors.wanted()) {
            ClearWitherDoors.tick(client);
        } else if (ClearWitherDoors.swapped() > 0) {
            ClearWitherDoors.restore(client); // switched off while another feature keeps the scan running
        }
        if (cfg.isAutoDoorEnabled()) {
            AutoDoorOpenerFeature.tick(client, cfg);
        }
    }

    /** @return null while Door Helpers may run (in a dungeon, clear phase, on Hypixel/p3sim), else the reason. */
    private static String gate(Minecraft client, boolean anyEnabled) {
        if (!anyEnabled) {
            return "disabled";
        }
        if (client.level == null || client.player == null || client.gameMode == null) {
            return "no-player";
        }
        if (!CheatUtils.isOnDungeonServer(client)) {
            return "not on hypixel/p3sim";
        }
        if (!DungeonState.isInDungeon()) {
            return "not in dungeon";
        }
        return DungeonModel.isInBoss() ? "in boss" : null;
    }

    private static ItemStack lastFirst;
    private static boolean lastHaunt;

    /** The reference {@code Dungeon.isDead}: the tab list shows you as DEAD, or hotbar slot 1 is the ghost "Haunt" item.
     *  Route features ask it every tick: the item name is read again only when slot 1 holds a different stack. */
    public static boolean isDead(Minecraft client) {
        if (client.player == null) {
            return true;
        }
        if (PartyTracker.isDead(client.player.getGameProfile().name())) {
            return true;
        }
        ItemStack first = client.player.getInventory().getItem(0);
        if (first != lastFirst) {
            lastFirst = first;
            lastHaunt = !first.isEmpty() && first.getHoverName().getString().contains("Haunt");
        }
        return lastHaunt;
    }
}
