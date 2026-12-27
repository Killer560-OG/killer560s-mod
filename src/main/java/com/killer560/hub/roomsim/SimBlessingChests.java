package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

/**
 * The blessing chest a done puzzle room puts up, where Hypixel does: Creeper Beams and Tic Tac Toe at once; Higher Blaze's
 * rides the centre chain up from 70 and Lower Blaze's down from 69, a block every 5 ticks.
 */
public final class SimBlessingChests {

    private static final class Up {
        BlockPos at;
        BlockState under;
        int step;
        int wait;
        /** Blocks it still has to go. */
        int left = Integer.MAX_VALUE;
    }

    private static final Map<String, Up> up = new HashMap<>();
    private static Object level;

    private SimBlessingChests() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimBlessingChests.tick", SimBlessingChests::tick));
    }

    private static void tick(Minecraft client) {
        if (client.level != level) {
            level = client.level;
            up.clear();
        }
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || !SimState.isActive()) {
            return;
        }
        for (String room : new String[]{"Creeper Beams", "Tic Tac Toe", "Higher Blaze", "Lower Blaze"}) {
            if (!com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(room)) {
                up.remove(room);
                continue;
            }
            Up u = up.get(room);
            if (u == null) {
                BlockPos at = spot(room);
                if (at != null) {
                    u = new Up();
                    u.at = at;
                    u.step = "Higher Blaze".equals(room) ? 1 : "Lower Blaze".equals(room) ? -1 : 0;
                    if (u.step > 0) {
                        u.left = 49; // stops at 119, the air block in the chain
                    }
                    up.put(room, u);
                    server.execute(() -> put(server.overworld(), up.get(room), at));
                }
            } else if (u.step != 0 && ++u.wait >= 5) {
                u.wait = 0;
                Up moving = u;
                server.execute(() -> move(server.overworld(), moving));
            }
        }
    }

    private static BlockPos spot(String room) {
        for (SimRoomIndex.Placed r : SimRoomIndex.placed()) {
            if (r.name().equals(room)) {
                boolean ttt = "Tic Tac Toe".equals(room);
                return new SimRoomPuzzles.Anchor(room, r.clayX(), r.clayZ(), r.rotation(), SimRoomPuzzles.dyFor(room))
                        .world(ttt ? 2 : 15, "Higher Blaze".equals(room) || ttt ? 70 : 69, ttt ? 16 : 15);
            }
        }
        return null;
    }

    private static void put(net.minecraft.server.level.ServerLevel level, Up u, BlockPos to) {
        if (u == null) {
            return;
        }
        u.under = level.getBlockState(to);
        u.at = to;
        level.setBlockAndUpdate(to, Blocks.CHEST.defaultBlockState());
    }

    /** One block along the chain; it stays where the chain ends. */
    private static void move(net.minecraft.server.level.ServerLevel level, Up u) {
        BlockPos next = u.at.above(u.step);
        BlockState there = level.getBlockState(next);
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(there.getBlock()).getPath();
        if (u.under == null || u.left-- <= 0 || !there.isAir() && !id.endsWith("chain") && !id.equals("iron_bars")) {
            u.step = 0;
            return;
        }
        level.setBlockAndUpdate(u.at, u.under);
        put(level, u, next);
    }
}
