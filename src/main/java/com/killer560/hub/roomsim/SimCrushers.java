package com.killer560.hub.roomsim;

import com.killer560.hub.crushers.Crushers;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The moving blocks of the placed rooms ({@link Crushers}), written by the integrated server on its tick. Each room
 * starts its cycle at a random moment, as on Hypixel. A slice closing on a player hits him once. Server thread only.
 */
public final class SimCrushers {

    /** A hit's share of maximum health (5,733.8 of 19,112 in the recordings). */
    private static final float HIT_SHARE = 0.3f;
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static final class Piston {
        final Crushers.Mover mover;
        final long start;
        final BlockPos[][] slices;
        final boolean[] solid;

        Piston(Crushers.Mover mover, long start) {
            this.mover = mover;
            this.start = start;
            slices = new BlockPos[mover.slices()][];
            solid = new boolean[slices.length];
        }
    }

    private static final List<Piston> PISTONS = new ArrayList<>();
    private static ServerLevel armed;

    private SimCrushers() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SimCrushers::tick);
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> !(entity instanceof ServerPlayer)
                || !source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL) || !inSweep(entity.getBoundingBox()));
    }

    private static boolean inSweep(AABB body) {
        for (Piston p : PISTONS) {
            for (BlockPos[] slice : p.slices) {
                for (BlockPos pos : slice) {
                    if (body.intersects(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1)) return true;
                }
            }
        }
        return false;
    }

    /** Arms every mover of the just-built floor and clears what the captures froze in their sweeps. Server thread only. */
    public static int armFloor(ServerLevel level) {
        PISTONS.clear();
        armed = level;
        if (level == null) return 0;
        Random random = new Random();
        long now = level.getServer().getTickCount();
        for (SimRoomIndex.Placed placed : SimRoomIndex.placed()) {
            long start = now - random.nextInt(2000);
            for (Crushers.Mover m : Crushers.ALL) {
                if (!m.room().equalsIgnoreCase(placed.name())) continue;
                Piston p = new Piston(m, start);
                for (int i = 0; i < p.slices.length; i++) {
                    int at = m.sliceAt(i);
                    List<BlockPos> cells = new ArrayList<>();
                    for (int y = m.y0(); y <= m.y1(); y++) {
                        for (int c = m.alongX() ? m.z0() : m.x0(); c <= (m.alongX() ? m.z1() : m.x1()); c++) {
                            cells.add(Crushers.real(m.alongX() ? at : c, y, m.alongX() ? c : at,
                                    placed.clayX(), placed.clayZ(), placed.rotation()));
                        }
                    }
                    p.slices[i] = cells.toArray(new BlockPos[0]);
                    for (BlockPos pos : p.slices[i]) {
                        if (level.getBlockState(pos).is(material(m))) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                    }
                }
                PISTONS.add(p);
            }
        }
        return PISTONS.size();
    }

    private static Block material(Crushers.Mover m) {
        return m.andesite() ? Blocks.POLISHED_ANDESITE : Blocks.POLISHED_GRANITE;
    }

    private static void tick(MinecraftServer server) {
        if (PISTONS.isEmpty()) return;
        if (!SimState.isActive() || server.overworld() != armed) {
            PISTONS.clear();
            armed = null;
            return;
        }
        long now = server.getTickCount();
        for (Piston p : PISTONS) {
            for (int i = 0; i < p.slices.length; i++) {
                boolean solid = p.mover.solid(i, now - p.start);
                if (solid == p.solid[i] || !armed.isLoaded(p.slices[i][0])) continue;
                p.solid[i] = solid;
                Block material = material(p.mover);
                for (BlockPos pos : p.slices[i]) {
                    // Only ever into air and out of its own block: the room's terrain inside a sweep stays.
                    var state = armed.getBlockState(pos);
                    if (solid ? state.isAir() : state.is(material)) {
                        armed.setBlock(pos, (solid ? material : Blocks.AIR).defaultBlockState(), FLAGS);
                    }
                }
                if (solid) hit(server, p.slices[i]);
            }
        }
    }

    private static void hit(MinecraftServer server, BlockPos[] slice) {
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            AABB body = sp.getBoundingBox();
            for (BlockPos pos : slice) {
                if (!body.intersects(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1)) continue;
                float damage = sp.getMaxHealth() * HIT_SHARE;
                sp.sendSystemMessage(Component.literal(String.format(Locale.US, "The Crusher hit you for %,.1f damage!",
                        19112 * HIT_SHARE)).withStyle(net.minecraft.ChatFormatting.RED));
                sp.hurtServer(armed, armed.damageSources().generic(), damage);
                break;
            }
        }
    }
}
