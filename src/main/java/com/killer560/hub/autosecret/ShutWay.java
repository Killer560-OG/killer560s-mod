package com.killer560.hub.autosecret;

import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.DigOut;
import com.killer560.hub.pathfinding.ShortWalk;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

/**
 * The way out of a part of a room no warp leaves and nothing can be dug in ({@link ClearExecutor#shutIn}): on foot, or a
 * Superboom on cracked bricks. Auto Secret and Auto Clear alone each take it in their own phases.
 */
public final class ShutWay {

    public static final String STUCK = " - no warp, block to break or walk leads out of here";
    private static final int MAX_WALKS = 12;
    /** Ticks a Superboom takes, from the swap to the hole: a walk up to that long goes first. */
    private static final int BOOM_TICKS = 12;

    /** Cells already walked to this run without the warps going on from there. */
    private static final Set<BlockPos> walked = new HashSet<>();
    private static DigOut.Way boom;
    private static ShortWalk.Plan walk;

    private ShutWay() {}

    /** A new run. */
    public static void reset() {
        PocketBreakOut.reset();
        walked.clear();
    }

    /** Chooses the quicker way out; false with none. */
    public static boolean pick(Minecraft mc) {
        boom = null;
        walk = null;
        DigOut.Shut shut = ClearExecutor.shutIn();
        if (shut == null) {
            return false;
        }
        for (BlockPos c : shut.walks()) {
            ShortWalk.Plan plan = walked.size() >= MAX_WALKS || walked.contains(c) ? null
                    : ShortWalk.plan(mc.level, mc.player, c, null);
            if (plan != null && (walk == null || plan.ticks() < walk.ticks())) {
                walk = plan;
            }
        }
        if ((walk == null || walk.ticks() > BOOM_TICKS) && !shut.booms().isEmpty() && PocketBreakOut.canTry(mc.player)) {
            boom = shut.booms().stream().filter(PocketBreakOut::open).findFirst().orElse(null);
        }
        return boom != null || walk != null;
    }

    /** Starts the picked Superboom; a {@link PocketBreakOut#moveTo} is warped onto first. False: take the {@link #walk}. */
    public static boolean beginBoom(LocalPlayer p) {
        return boom != null && PocketBreakOut.beginShut(p, boom);
    }

    /** The picked walk, or null. */
    public static ShortWalk.Plan walk() {
        return walk;
    }

    /** The picked walk has started: its cell is not walked to again this run. */
    public static void walking() {
        walked.add(walk.goal());
    }
}
