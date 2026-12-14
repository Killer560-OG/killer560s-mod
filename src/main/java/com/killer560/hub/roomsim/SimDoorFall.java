package com.killer560.hub.roomsim;

import com.killer560.hub.compat.McEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

/**
 * A door opening as Hypixel animates it: each door block becomes a falling-block entity riding an invisible bat that
 * spawns 0.66 below the block, sinks about 0.2 a tick and is removed after 22 ticks. Server thread only.
 */
final class SimDoorFall {

    private static final int TICKS = 22;
    private static final double STEP = 0.2;
    /** Bounded: every entry leaves after {@link #TICKS}, and all on {@link #clear}. */
    private static final List<Fall> FALLS = new CopyOnWriteArrayList<>();

    private record Fall(Bat bat, FallingBlockEntity block, int[] age) {
    }

    private SimDoorFall() {
    }

    /** Spawns the falling copies of {@code blocks} as they stand now (not yet opened); call before the door blocks change. */
    static void drop(ServerLevel level, List<BlockPos> blocks) {
        for (BlockPos p : blocks) {
            BlockState state = level.getBlockState(p);
            if (state.isAir() || state.is(Blocks.BARRIER)) {
                continue;
            }
            Bat bat = McEntities.BAT.create(level, EntitySpawnReason.TRIGGERED);
            if (bat == null) {
                continue;
            }
            bat.setPos(p.getX() + 0.5, p.getY() - 0.66, p.getZ() + 0.5);
            bat.setNoAi(true);
            bat.setNoGravity(true);
            bat.setSilent(true);
            bat.setInvisible(true);
            // The flag alone is reset by the living entity's effect tick.
            bat.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, TICKS * 2, 0, false, false));
            level.addFreshEntity(bat);
            FallingBlockEntity block = FallingBlockEntity.fall(level, p, state);
            block.setNoGravity(true);
            block.disableDrop();
            block.startRiding(bat, true, true);
            FALLS.add(new Fall(bat, block, new int[1]));
        }
    }

    static boolean active() {
        return !FALLS.isEmpty();
    }

    static void tick() {
        FALLS.removeIf(f -> {
            if (++f.age()[0] >= TICKS || f.bat().isRemoved()) {
                f.block().discard();
                f.bat().discard();
                return true;
            }
            f.bat().teleportTo(f.bat().getX(), f.bat().getY() - STEP, f.bat().getZ());
            return false;
        });
    }

    static void clear() {
        FALLS.clear();
    }
}
