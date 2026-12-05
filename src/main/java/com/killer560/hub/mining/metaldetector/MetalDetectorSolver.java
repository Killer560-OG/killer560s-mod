package com.killer560.hub.mining.metaldetector;

import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Narrows the Mines of Divan treasure down to one block from distance readings taken as you move. Pure arithmetic with
 * no Minecraft state, so it is testable alone and shared by the legit waypoint and the macro.
 *
 * <p>The chest is at one of 42 known offsets from the center ({@link MetalDetectorData}). Each reading ("37.4m away")
 * eliminates every candidate whose distance from that spot is off by more than {@link MetalDetectorData#TOLERANCE};
 * two or three readings from well-separated spots usually leave exactly one.
 */
public final class MetalDetectorSolver {

    /** Candidates still consistent with every reading so far. Null until the centre is known. */
    private List<Vec3i> possible;

    /** Where the mines' centre is, in world coordinates. */
    private Vec3i centre;

    private double lastDistance = -1;
    private Vec3 lastFrom;

    /** Sets the mines' center from a Keeper armor stand. Resets the search: a new center means a different mines. */
    public void setCentre(Vec3i centre) {
        if (centre != null && centre.equals(this.centre)) {
            return;
        }
        this.centre = centre;
        reset();
    }

    public Vec3i centre() {
        return centre;
    }

    public boolean hasCentre() {
        return centre != null;
    }

    /** Starts the search over, keeping the centre. For a new treasure, or when the readings contradict. */
    public void reset() {
        possible = null;
        lastDistance = -1;
        lastFrom = null;
    }

    /**
     * Folds in one reading: the treasure is {@code distance} away from {@code from}. Only a SETTLED reading belongs here
     * (the action bar lags movement; {@code MetalDetectorFeature} passes one once the same number arrived twice from the
     * same spot). A reading from where the last one was taken adds nothing and is ignored.
     *
     * @return how many candidates remain, or -1 when the center is not known yet
     */
    public int addReading(double distance, Vec3 from) {
        if (centre == null || from == null || distance < 0) {
            return -1;
        }
        if (lastFrom != null && lastFrom.distanceToSqr(from) < 1.0 && Math.abs(distance - lastDistance) < 0.05) {
            return possible == null ? MetalDetectorData.CHEST_OFFSETS.size() : possible.size();
        }
        lastDistance = distance;
        lastFrom = from;

        List<Vec3i> from0 = possible == null ? worldCandidates() : possible;
        List<Vec3i> kept = new ArrayList<>();
        for (Vec3i candidate : from0) {
            if (matches(candidate, distance, from)) {
                kept.add(candidate);
            }
        }
        // Nothing left means the readings disagree (a new treasure spawned mid-search, or a wrong center): start again
        // from this one reading rather than report an empty answer.
        if (kept.isEmpty()) {
            kept = new ArrayList<>();
            for (Vec3i candidate : worldCandidates()) {
                if (matches(candidate, distance, from)) {
                    kept.add(candidate);
                }
            }
        }
        possible = kept;
        return possible.size();
    }

    /**
     * Whether this candidate is the right distance from {@code from}, measured to the block's lower corner
     * ({@code Vec3.atLowerCornerOf}), the measure the 42 offsets were taken with; the block center would move every
     * distance by up to 0.87 blocks, over three times the tolerance.
     */
    static boolean matches(Vec3i candidate, double distance, Vec3 from) {
        double dx = candidate.getX() - from.x;
        double dy = candidate.getY() - from.y;
        double dz = candidate.getZ() - from.z;
        double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
        return Math.abs(d - distance) < MetalDetectorData.TOLERANCE;
    }

    /** The candidate block: the center plus the offset, one block up ({@code.offset(0, 1, 0)}). */
    private List<Vec3i> worldCandidates() {
        List<Vec3i> out = new ArrayList<>(MetalDetectorData.CHEST_OFFSETS.size());
        for (Vec3i offset : MetalDetectorData.CHEST_OFFSETS) {
            out.add(new Vec3i(centre.getX() + offset.getX(),
                    centre.getY() + offset.getY() + 1,
                    centre.getZ() + offset.getZ()));
        }
        return out;
    }

    /** Every position still consistent with the readings - one of these is the treasure. */
    public List<Vec3i> possible() {
        return possible == null ? List.of() : List.copyOf(possible);
    }

    /** The answer, or null while more than one candidate remains. */
    public Vec3i solved() {
        return possible != null && possible.size() == 1 ? possible.get(0) : null;
    }

    /**
     * The center implied by seeing a named Keeper at this position: the Keeper's block position PLUS its offset.
     *
     * @return the mines' center, or null for a name that is not one of the four
     */
    public static Vec3i centreFromKeeper(String keeperName, Vec3i keeperPos) {
        Vec3i offset = MetalDetectorData.KEEPER_OFFSETS.get(keeperName);
        if (offset == null || keeperPos == null) {
            return null;
        }
        return new Vec3i(keeperPos.getX() + offset.getX(),
                keeperPos.getY() + offset.getY(),
                keeperPos.getZ() + offset.getZ());
    }
}
