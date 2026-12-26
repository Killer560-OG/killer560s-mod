package com.killer560.hub.roomsim;

import com.killer560.hub.roomsim.puzzles.SimPuzzles;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Hypixel's "PUZZLE SOLVED!" chat line, sent the tick a sim puzzle is solved; the mod reacts to it
 * ({@code AutoPuzzleActivity.solvedByHim}), so the sim must say it, and only where Hypixel does: Tic Tac Toe ("tied Tic Tac
 * Toe") and Three Weirdos ("wasn't fooled by <NPC>"). Of any other puzzle Hypixel says nothing, and a line here would let
 * the sim's runs carry on sooner than real ones.
 */
public final class SimPuzzleSolvedLine {

    private static final List<String> ROOMS = List.of("Tic Tac Toe", "Three Weirdos");

    private static final Set<String> said = new HashSet<>();
    private static Object level;

    private SimPuzzleSolvedLine() {
    }

    public static void register() { ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimPuzzleSolvedLine.tick", SimPuzzleSolvedLine::tick)); }

    private static void tick(Minecraft client) {
        if (client.level != level) {
            level = client.level;
            // Left the tick it was solved: still complete until the new floor resets it, so it would be said there.
            for (String room : ROOMS) if (SimPuzzles.isRoomComplete(room)) said.add(room);
        }
        if (client.player == null || !SimState.isActive()) return;
        var server = client.getSingleplayerServer();
        if (server == null) return;
        for (String room : ROOMS) {
            if (!SimPuzzles.isRoomComplete(room)) {
                said.remove(room); // reset (a fail, an Architect's First Draft): say it again when solved again
                continue;
            }
            if (!said.add(room)) continue;
            UUID who = client.player.getUUID();
            String name = solverName(room, client.player.getGameProfile().name());
            String what = "Tic Tac Toe".equals(room) ? "tied Tic Tac Toe"
                    : "wasn't fooled by " + com.killer560.hub.roomsim.puzzles.SimQuizPuzzle.correctWeirdoName();
            String line = "PUZZLE SOLVED! " + name + " " + what + "! Good job!";
            server.execute(() -> {
                if (!com.killer560.hub.roomsim.SimCoop.guestSpots().isEmpty()) {
                    // Co-op: the whole party reads it.
                    com.killer560.hub.roomsim.SimCoop.broadcast(server, Component.literal(line));
                    return;
                }
                ServerPlayer sp = server.getPlayerList().getPlayer(who);
                if (sp != null) {
                    sp.sendSystemMessage(Component.literal(line));
                }
            });
        }
    }
    /** Who solved {@code room}: the player if in it, else a co-op guest standing in it, else the player. */
    private static String solverName(String room, String self) {
        if (room.equals(SimState.currentRoomName())) return self;
        for (SimCoop.Spot g : SimCoop.guestSpots()) {
            if (room.equals(SimState.roomNameAt((int) Math.floor(g.x()), (int) Math.floor(g.z())))) return g.name();
        }
        return self;
    }
}
