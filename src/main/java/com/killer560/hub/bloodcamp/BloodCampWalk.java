package com.killer560.hub.bloodcamp;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Auto Blood Camp's "Move Around" (killer560, 2026-11-18, modeled on his own Mage camps, bloodaura-magestudy-1118.md):
 * with the Aura on, it keeps him 3.5-8 blocks from the middle of the landing spots, walks him there when he is farther
 * than 8.5 (back when closer than 3), taps one or two keys every 2-6 s inside that ring like he does, and walks away from a
 * primed TNT. It presses the real forward/back/left/right/jump keys (discrete, never sprint or sneak), picked each tick from
 * his body's current yaw, so the Aura's turning never bends the walk. Never a position or velocity write.
 * <p>
 * His own keys win: any movement key physically down releases ours that tick and keeps them released for
 * {@link #YIELD_TICKS} after his last press. Never leaves the Blood room (a margin inside its walls) and never steps to a
 * cell with no floor, a fluid, fire, cactus, magma or a berry bush. A server correction is reported by ServerCorrections
 * as ever and changes nothing here (the next tick plans again from where he stands). Off: nothing touches his keys.
 * <p>
 * Two switches of its own, both off by default (bloodcamp-move-1129-b): Wall Corner ({@link #toCorner}) and Go To Portal
 * When Done ({@link #toPortal}); the spots come from the room's blocks ({@link BloodCampSpots}), the keys are the same.
 */
public final class BloodCampWalk {

    static final int YIELD_TICKS = 10;
    private static final double TOO_FAR = 8.5;
    private static final double BACK_IN = 7.0;
    private static final double TOO_CLOSE = 3.0;
    private static final double CLEAR_OF = 4.0;
    private static final double ROOM_HALF = 13.0;
    /** A Boomer's TNT hits within 5 blocks (11-29: hit at 4.90, missed at 5.38); a TNT this close is walked away from. */
    static final double TNT_SAFE = 6.5;
    private static final double TNT_HIT = 5.5;
    /** How far ahead a flight from TNT is judged: a full fuse's walk. */
    private static final double FLEE_LOOK = 12.0;
    /** TNTs this far out (horizontally) are kept in mind: no step goes back toward one. */
    private static final double TNT_WATCH = 10.0;
    /** {@code plan} bits of {@link #tick}: Wall Corner is on; the kill timer has not opened; the camp is done and Go To Portal When Done is on. */
    static final int CORNER = 1;
    static final int BEFORE_KILL = 2;
    static final int PORTAL = 4;
    /** Blocks walked in a tick, a little under a plain walk's 0.216: every walk time below is on the safe side. */
    private static final double PACE = 0.2;
    /** Ticks kept in hand when leaving the corner for a kill. */
    private static final double OUT_MARGIN = 15.0;
    /** A later mob is due 38.8 ticks after it leaves the wall: after the kill timer the corner is used only when that is enough to walk out. */
    private static final double LATER_MOB_TICKS = 38.0;
    /** {@link #state}: in the ring (as without the two switches), walking to the corner, in it, out for a kill, walking to the portal, waiting by it, walking in, inside. */
    public static final int RING = 0;
    public static final int TO_CORNER = 1;
    public static final int IN_CORNER = 2;
    public static final int OUT_FOR_KILL = 3;
    public static final int TO_PORTAL = 4;
    public static final int AT_PORTAL = 5;
    public static final int INTO_PORTAL = 6;
    public static final int IN_PORTAL = 7;
    private static final double[] STEER = new double[3];
    private static int state;
    private static boolean out;
    private static int blocked;
    private static long alignUntil;
    private static int cornerTicks;
    private static int scoreForTest = -1;

    /** Up, down, left, right, jump. */
    private static final boolean[] MINE = new boolean[5];
    private static long ticks;
    private static long yieldUntil;
    private static int tapLeft;
    private static long nextTapAt;
    private static double tapX;
    private static double tapZ;
    /** 1 = walking in, -1 = backing out, 0 = inside the ring. */
    private static int going;
    private static Vec3 lastPos;
    private static Set<String> heldForTest;
    private static double travelled;
    private static int keyTicks;
    private static int tntFlees;
    private static int taps;

    private BloodCampWalk() {
    }

    public static double travelled() {
        return travelled;
    }

    public static int keyTicks() {
        return keyTicks;
    }

    public static int tntFlees() {
        return tntFlees;
    }

    public static int taps() {
        return taps;
    }

    public static void resetStats() {
        travelled = 0;
        keyTicks = 0;
        tntFlees = 0;
        taps = 0;
        cornerTicks = 0;
    }

    /** What the walk is doing ({@link #RING} ... {@link #IN_PORTAL}). */
    public static int state() {
        return state;
    }

    /** Ticks stood in the wall corner. */
    public static int cornerTicks() {
        return cornerTicks;
    }

    /** Testkit: the score Go To Portal When Done reads; below 0 = the Score Calculator's. */
    public static void setScoreForTest(int score) {
        scoreForTest = score;
    }

    /** World change, and the testkit after it rebuilds the room: every spot is looked for again. */
    public static void reset() {
        BloodCampSpots.reset();
        state = RING;
        out = false;
        going = 0;
        tapLeft = 0;
        lastPos = null;
    }

    private static boolean score300() {
        if (scoreForTest >= 0) {
            return scoreForTest >= 300;
        }
        com.killer560.hub.scorecalc.ScoreCalculator.Result r = com.killer560.hub.modules.Modules.installed("scorecalc")
                ? com.killer560.hub.scorecalc.ScoreCalculatorFeature.currentResult() : null;
        return r != null && r.total() >= 300;
    }

    private static KeyMapping[] keys(Minecraft c) {
        return new KeyMapping[]{c.options.keyUp, c.options.keyDown, c.options.keyLeft, c.options.keyRight, c.options.keyJump};
    }

    private static boolean physicallyDown(Minecraft client, KeyMapping mapping) {
        Set<String> forced = heldForTest;
        if (forced != null) {
            return forced.contains(mapping.getName());
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        if (key == null || key == InputConstants.UNKNOWN || key.getType() == InputConstants.Type.MOUSE) {
            return false;
        }
        return com.killer560.hub.compat.McInput.isNativeKeyDown(client.getWindow(), key.getValue());
    }

    /** Lets go of every key this class holds (to what the keyboard says); nothing else is touched. */
    private static void release(KeyMapping[] k, boolean[] phys) {
        for (int i = 0; i < MINE.length; i++) {
            if (MINE[i]) {
                k[i].setDown(phys[i]);
                MINE[i] = false;
            }
        }
    }

    /**
     * Every client tick (START), before the player's input is read. {@code wanted}: cheat, Aura on, Move Around on, in the
     * Blood room. {@code centre}: the middle of the live landing spots (null = none known: stand still).
     * {@code room}: the room's middle {x, z}. {@code plan}: {@link #CORNER}, {@link #BEFORE_KILL}, {@link #PORTAL}.
     * {@code soonest}: ticks until the first mob may be clicked (huge with none). {@code mid}: the middle of every landing
     * spot seen this camp, or null.
     */
    static void tick(Minecraft client, boolean wanted, Vec3 centre, double[] room, int plan, double soonest, Vec3 mid) {
        ticks++;
        LocalPlayer p = client.player;
        boolean holding = false;
        for (boolean b : MINE) {
            holding |= b;
        }
        if (!wanted && !holding) {
            lastPos = null;
            return; // Off: nothing here touches his keys
        }
        KeyMapping[] k = keys(client);
        boolean[] phys = new boolean[5];
        boolean his = false;
        for (int i = 0; i < 5; i++) {
            phys[i] = physicallyDown(client, k[i]);
            his |= phys[i];
        }
        if (his) {
            yieldUntil = ticks + YIELD_TICKS;
        }
        if (p == null || !wanted || ticks < yieldUntil || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            release(k, phys);
            tapLeft = 0;
            lastPos = null;
            return;
        }
        Vec3 pos = p.position();
        if (lastPos != null && holding) {
            double moved = Math.hypot(pos.x - lastPos.x, pos.z - lastPos.z);
            travelled += moved;
            // Keys down and no ground made twice running: his box is caught on a wall's edge. The next steps line him
            // up with the cell ahead first (BloodCampSpots.steer).
            blocked = moved < 0.03 ? blocked + 1 : 0;
            if (blocked >= 2) {
                alignUntil = ticks + 10;
            }
        }
        lastPos = pos;

        double dx = 0;
        double dz = 0;
        double reach = 0.9;
        int edge = (plan & PORTAL) != 0 ? 15 : (plan & CORNER) != 0 ? 14 : 0; // these two walk to the room's walls
        List<PrimedTnt> tnts = client.level.getEntitiesOfClass(PrimedTnt.class, p.getBoundingBox().inflate(TNT_WATCH, 16, TNT_WATCH));
        boolean flee = !tnts.isEmpty() && tntGap(tnts, pos.x, pos.z) < TNT_SAFE && fleeWay(client, p, pos, tnts, room, edge);
        if (flee) {
            dx = STEER[0];
            dz = STEER[1];
        }
        if (edge == 0) {
            state = RING;
            out = false;
        }
        if (flee) {
            tapLeft = 0;
        } else if ((plan & PORTAL) != 0 ? toPortal(client, p, pos, room) : (plan & CORNER) != 0 && toCorner(client, p, pos, centre, room, plan, soonest, mid)) {
            going = 0;
            tapLeft = 0;
            dx = STEER[0];
            dz = STEER[1];
            reach = Math.min(reach, STEER[2]);
        } else if ((plan & PORTAL) != 0) {
            going = 0; // the portal is not there yet: stand
            tapLeft = 0;
        } else if (centre != null) {
            double ox = centre.x - pos.x;
            double oz = centre.z - pos.z;
            double d = Math.hypot(ox, oz);
            if (going >= 0 && d > TOO_FAR || going > 0 && d > BACK_IN) {
                going = 1;
            } else if (going <= 0 && d < TOO_CLOSE || going < 0 && d < CLEAR_OF) {
                going = -1;
            } else {
                going = 0;
            }
            if (going != 0 && d > 1e-6) {
                dx = going * ox;
                dz = going * oz;
                tapLeft = 0;
                // out of the corner: round the walls it stood behind, not into them
                if (going > 0 && edge != 0 && BloodCampSpots.steer(client.level, room, p, centre.x, centre.z, ticks, ticks < alignUntil, STEER)) {
                    dx = STEER[0];
                    dz = STEER[1];
                }
            } else if (tapLeft > 0) {
                dx = tapX;
                dz = tapZ;
                tapLeft--;
            } else if (ticks >= nextTapAt && d > 1e-6) {
                ThreadLocalRandom r = ThreadLocalRandom.current();
                // A strafe round the cluster, or a half step in or out, 3-8 ticks long, every 2-6 s.
                double a = Math.atan2(oz, ox) + (r.nextBoolean() ? 1 : -1) * (r.nextInt(3) == 0 ? 0 : Math.PI / 2) + (r.nextInt(3) == 0 ? Math.PI : 0);
                double nx = Math.cos(a);
                double nz = Math.sin(a);
                // keep inside the ring: a step that would leave 3.5-8 is not taken
                double nd = Math.hypot(ox - nx * 2.0, oz - nz * 2.0);
                if (nd >= 3.5 && nd <= 8.0) {
                    tapX = nx;
                    tapZ = nz;
                    tapLeft = 3 + r.nextInt(6);
                    taps++;
                }
                nextTapAt = ticks + 40 + r.nextInt(80);
            }
        } else {
            going = 0;
            tapLeft = 0;
        }

        boolean[] want = new boolean[5];
        if (Math.hypot(dx, dz) > 1e-6) {
            double len = Math.hypot(dx, dz);
            dx /= len;
            dz /= len;
            // try the wanted way, then turned 45 and 90 degrees either side, to the first safe one
            double[] turns = {0, 0.785, -0.785, 1.571, -1.571};
            for (double t : turns) {
                double ex = dx * Math.cos(t) - dz * Math.sin(t);
                double ez = dx * Math.sin(t) + dz * Math.cos(t);
                int kind = stepKind(client.level, p, pos.x + ex * reach, pos.z + ez * reach, room, edge);
                // never a step back toward a live TNT: the ring, a tap or the corner waits until it has gone off
                if (kind == 0 || !flee && !tnts.isEmpty() && tntGap(tnts, pos.x + ex * 0.9, pos.z + ez * 0.9) < Math.min(TNT_SAFE, tntGap(tnts, pos.x, pos.z) + 0.05)) {
                    continue;
                }
                double yaw = Math.toRadians(p.getYRot());
                double fwd = ex * -Math.sin(yaw) + ez * Math.cos(yaw);
                double right = ex * -Math.cos(yaw) + ez * -Math.sin(yaw);
                want[0] = fwd > 0.38;
                want[1] = fwd < -0.38;
                want[3] = right > 0.38;
                want[2] = right < -0.38;
                want[4] = kind == 2 && p.onGround();
                break;
            }
        }
        boolean any = false;
        for (int i = 0; i < 5; i++) {
            any |= want[i];
            if (want[i] != k[i].isDown() && (want[i] || MINE[i])) {
                k[i].setDown(want[i]);
            }
            MINE[i] = want[i];
        }
        if (any) {
            keyTicks++;
        }
    }

    /**
     * Wall Corner (killer560, 2026-11-29: "During the part before the kill timer it doesnt need to exactly follow them. it
     * should hide in teh wall corner and run out if it is in there"). True while this tick belongs to the corner:
     * {@link #STEER} holds the way to it (zero once he stands in it). False once a mob may be clicked within the walk out
     * plus {@link #OUT_MARGIN} ticks: the ring takes over until nothing is due for a walk there and back. After the kill
     * timer a mob comes with 38 ticks' notice, so the corner is only gone back to when that covers the walk out.
     */
    private static boolean toCorner(Minecraft client, LocalPlayer p, Vec3 pos, Vec3 centre, double[] room, int plan, double soonest, Vec3 mid) {
        if (!BloodCampSpots.corner(client.level, room, p, mid, ticks)) {
            state = RING;
            out = false;
            return false;
        }
        double cx = BloodCampSpots.cornerX();
        double cz = BloodCampSpots.cornerZ();
        Vec3 ref = centre != null ? centre : mid;
        double fromHere = ref == null ? 0 : Math.max(0, Math.hypot(pos.x - ref.x, pos.z - ref.z) - BACK_IN) / PACE;
        double fromCorner = ref == null ? 0 : Math.max(0, Math.hypot(cx - ref.x, cz - ref.z) - BACK_IN) / PACE;
        if (!out && soonest <= fromHere + OUT_MARGIN) {
            out = true;
        } else if (out && soonest > 2 * (fromCorner + OUT_MARGIN) + 10) {
            out = false;
        }
        if (out || (plan & BEFORE_KILL) == 0 && fromCorner + OUT_MARGIN > LATER_MOB_TICKS) {
            state = out ? OUT_FOR_KILL : RING;
            return false;
        }
        double d = Math.hypot(cx - pos.x, cz - pos.z);
        STEER[0] = STEER[1] = STEER[2] = 0;
        if (d <= (state == IN_CORNER ? 0.6 : 0.3)) {
            state = IN_CORNER;
            cornerTicks++;
            return true;
        }
        state = TO_CORNER;
        if (!BloodCampSpots.steer(client.level, room, p, cx, cz, ticks, ticks < alignUntil, STEER)) {
            STEER[0] = cx - pos.x;
            STEER[1] = cz - pos.z;
            STEER[2] = d;
        }
        return true;
    }

    /**
     * Go To Portal When Done (killer560, 2026-11-29: "have it get close to the portal like 2-3 blocks away once it
     * finishes and if it is 300 it goes it/stands inside if it isnt there yet"). True once the portal's blocks are found:
     * under 300 score {@link #STEER} leads to 2-3 blocks from its edge and is zero there; at 300 it leads into the portal
     * and is zero inside it.
     */
    private static boolean toPortal(Minecraft client, LocalPlayer p, Vec3 pos, double[] room) {
        if (!BloodCampSpots.portal(client.level, room, p, ticks)) {
            state = RING;
            return false;
        }
        double[] b = BloodCampSpots.portal();
        double mx = (b[0] + b[2]) / 2;
        double mz = (b[1] + b[3]) / 2;
        double d = Math.hypot(Math.max(Math.max(b[0] - pos.x, pos.x - b[2]), 0), Math.max(Math.max(b[1] - pos.z, pos.z - b[3]), 0));
        STEER[0] = STEER[1] = STEER[2] = 0;
        boolean walkIn = false;
        if (score300()) {
            if (Math.min(Math.min(pos.x - b[0], b[2] - pos.x), Math.min(pos.z - b[1], b[3] - pos.z)) >= 0.15) {
                state = IN_PORTAL;
                return true;
            }
            state = INTO_PORTAL;
            walkIn = true;
        } else {
            boolean at = state == AT_PORTAL;
            if (d > (at ? 3.0 : 2.6)) {
                state = TO_PORTAL;
                walkIn = true;
            } else if (d < (at ? 1.9 : 2.2)) {
                state = TO_PORTAL; // too close without the score: a step back out
                double away = Math.hypot(pos.x - mx, pos.z - mz);
                STEER[0] = away < 1e-3 ? 1 : pos.x - mx;
                STEER[1] = away < 1e-3 ? 0 : pos.z - mz;
                STEER[2] = 0.9;
            } else {
                state = AT_PORTAL;
            }
        }
        if (walkIn && !BloodCampSpots.steer(client.level, room, p, mx, mz, ticks, ticks < alignUntil, STEER)) {
            STEER[0] = mx - pos.x;
            STEER[1] = mz - pos.z;
            STEER[2] = Math.hypot(STEER[0], STEER[1]);
        }
        return true;
    }

    /** The horizontal distance from (x, z) to the nearest of {@code tnts}: a Boomer's TNT falls to the floor before it goes off. */
    static double tntGap(List<PrimedTnt> tnts, double x, double z) {
        double best = Double.MAX_VALUE;
        for (PrimedTnt t : tnts) {
            best = Math.min(best, Math.hypot(x - t.getX(), z - t.getZ()));
        }
        return best;
    }

    /**
     * The way out of every live TNT's blast: of 16 straight walks (as far as the floor allows), the one where he is hit by
     * the fewest TNTs, then farthest from the nearest, each judged where he will be when THAT one goes off, into
     * {@link #STEER}. A TNT still ticking may be walked past: a one-step "farther from all of them" stood still inside a
     * ring of them. False when standing is as good as any walk.
     */
    private static boolean fleeWay(Minecraft client, LocalPlayer p, Vec3 pos, List<PrimedTnt> tnts, double[] room, int edge) {
        double[] best = blast(tnts, pos, 0, 0, 0);
        boolean found = false;
        for (int i = 0; i < 16; i++) {
            double a = i * Math.PI / 8;
            double ex = Math.cos(a);
            double ez = Math.sin(a);
            double len = 0;
            while (len < FLEE_LOOK && fits(client.level, p, pos.x + ex * (len + 0.9), pos.z + ez * (len + 0.9), ex, ez, room, edge)) {
                len += 0.9;
            }
            if (len == 0) {
                continue;
            }
            double[] got = blast(tnts, pos, ex, ez, len);
            if (got[0] < best[0] || got[0] == best[0] && got[1] > best[1] + 0.05) {
                best = got;
                STEER[0] = ex;
                STEER[1] = ez;
                found = true;
            }
        }
        if (found) {
            tntFlees++;
        }
        return found;
    }

    /** His box is 0.6 wide: a walk that clips a block's corner catches him on it, so both sides must be clear too. */
    private static boolean fits(Level level, LocalPlayer p, double x, double z, double ex, double ez, double[] room, int edge) {
        double sx = -ez * 0.29;
        double sz = ex * 0.29;
        return stepKind(level, p, x, z, room, edge) != 0 && stepKind(level, p, x + sx, z + sz, room, edge) != 0
                && stepKind(level, p, x - sx, z - sz, room, edge) != 0;
    }

    /** {TNTs that hit him, distance to the nearest at its own blast (capped at {@link #TNT_SAFE})} after walking that way. */
    private static double[] blast(List<PrimedTnt> tnts, Vec3 pos, double ex, double ez, double len) {
        double hits = 0;
        double gap = TNT_SAFE;
        for (PrimedTnt t : tnts) {
            double d = Math.min(len, Math.max(0, t.getFuse()) * PACE);
            double g = Math.hypot(pos.x + ex * d - t.getX(), pos.z + ez * d - t.getZ());
            if (g < TNT_HIT) {
                hits++;
            }
            gap = Math.min(gap, g);
        }
        return new double[]{hits, gap};
    }

    /** 0 = do not step there; 1 = fine; 2 = fine but a block up: jump. */
    private static int stepKind(Level level, LocalPlayer p, double x, double z, double[] room, int edge) {
        if (room != null && (edge == 0 ? Math.abs(x - room[0]) > ROOM_HALF || Math.abs(z - room[1]) > ROOM_HALF
                : Math.abs(Math.floor(x) - Math.round(room[0])) > edge || Math.abs(Math.floor(z) - Math.round(room[1])) > edge)) {
            return 0;
        }
        BlockPos feet = BlockPos.containing(x, p.getY() + 0.01, z);
        if (!free(level, feet)) {
            return free(level, feet.above()) && free(level, feet.above(2)) && solid(level, feet) ? 2 : 0;
        }
        if (!free(level, feet.above())) {
            return 0;
        }
        BlockPos below = feet.below();
        if (solid(level, below)) {
            return 1;
        }
        return free(level, below) && solid(level, below.below()) ? 1 : 0; // a one block step down, never a drop
    }

    private static boolean hazard(BlockState s) {
        return s.is(BlockTags.FIRE) || s.is(Blocks.CACTUS) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.COBWEB);
    }

    private static boolean free(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty() && !hazard(s);
    }

    private static boolean solid(Level level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return !s.getCollisionShape(level, pos).isEmpty() && s.getFluidState().isEmpty() && !hazard(s);
    }
}
