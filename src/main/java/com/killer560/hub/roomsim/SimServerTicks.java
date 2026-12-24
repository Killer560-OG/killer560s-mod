package com.killer560.hub.roomsim;

import com.killer560.hub.util.PerTickServerClock;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * One non-zero {@link ClientboundPingPacket} per server tick, as Hypixel's server sends them. Client features count
 * server ticks and measure stalls from them ({@code witherdragons.ServerTickClock}, {@code util.ServerLag}); the
 * vanilla server ignores the pongs.
 */
public final class SimServerTicks {

    private static int nextId = 1;

    private SimServerTicks() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SimServerTicks::serverTick);
        PerTickServerClock.ownSim(() -> SimState.canAct(Minecraft.getInstance()));
    }

    private static void serverTick(MinecraftServer server) {
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (!SimAbilities.simServer(sp)) continue;
            int id = nextId++;
            if (nextId == 0) {
                nextId = 1;
            }
            sp.connection.send(new ClientboundPingPacket(id));
        }
    }
}
