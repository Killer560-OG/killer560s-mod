package com.killer560.hub.f7spots;

import com.killer560.hub.dungeonclass.DungeonClass;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * A built-in boss shot: stand at {@code feet}, put the crosshair on {@link #marker()} and the Last Breath arrow (or the
 * Mage beam when {@code beam}) meets {@code target}. The label names the shot and its class ("Storm LB (Tank)"); the stand
 * box reads "Stand: " and the aim marker "Aim: " before it, so each aim marker pairs with its stand box by name. Floor is
 * "F7", "M7" or "BOTH"; {@code i4} marks the spot "Show i4 Spot In F7" brings back while Only Show On M7 is on.
 */
public record BossShot(String label, String floor, Set<DungeonClass> classes, Vec3 feet, Vec3 target, boolean beam,
                       AimSituation situation, boolean i4) {

    public static final double EYE = 1.62;
    /**
     * The aim marker sits on the exact look line this many blocks (flat) short of the target, so it is never drawn inside the
     * pillar or the boss; at least half way.
     */
    private static final double MARKER_SHORT = 6.0;

    /**
     * Storm at a high crush under the purple pillar (x 97-103, z 62-68), as recorded on Hypixel: the pillar stops with its
     * bottom at y 181 and Storm stands still at its north edge, feet 179.35. Aimed at the middle of his part under the pillar
     * (179.35-181), so an arrow entering under the pillar's west or south face is still below its bottom.
     */
    public static final Vec3 STORM_HIGH_CRUSH = new Vec3(100.3, 180.2, 62.35);
    /** Goldor's spawn at P3's start, the middle of his 3.5-high hitbox ({@code BossFight.goldorTrack(G_START_S)}). */
    public static final Vec3 GOLDOR_SPAWN = new Vec3(80.1, 120.55, 40.0);
    /** The i4 device's pressure plate ({@code bosssim.BossSpots} "i4"). */
    public static final Vec3 I4_PLATE = new Vec3(63.5, 127.0, 35.5);

    private static final Vec3 TANK_CRUSH_SPOT = new Vec3(57.3, 169.0, 64.7);

    public static final List<BossShot> BUILT_IN = List.of(
            new BossShot("Storm LB (Tank)", "BOTH", EnumSet.of(DungeonClass.TANK), TANK_CRUSH_SPOT, STORM_HIGH_CRUSH, false,
                    AimSituation.P2_STORM, false),
            new BossShot("Storm Beam (Mage)", "F7", EnumSet.of(DungeonClass.MAGE), TANK_CRUSH_SPOT, STORM_HIGH_CRUSH, true,
                    AimSituation.P2_STORM, false),
            new BossShot("Storm LB (Archer)", "BOTH", EnumSet.of(DungeonClass.ARCHER), new Vec3(87.7, 169.0, 75.3),
                    STORM_HIGH_CRUSH, false, AimSituation.P2_STORM, false),
            new BossShot("Goldor LB (Berserker)", "BOTH", EnumSet.of(DungeonClass.BERSERKER), I4_PLATE, GOLDOR_SPAWN, false,
                    AimSituation.P3_TERMS, true));

    /** Where the look starts: standing eye height over {@code feet}. */
    public Vec3 eye() {
        return feet.add(0, EYE, 0);
    }

    /** {yaw, pitch, flight ticks (arrow) or distance (beam)}; computed once per shot. */
    public double[] aim() {
        return Aims.OF.get(this).aim;
    }

    /** The point to put the crosshair on from {@link #eye()}. */
    public Vec3 marker() {
        return Aims.OF.get(this).marker;
    }

    /** From {@link #eye()} to {@link #marker()}. */
    public double markerDistance() {
        return Aims.OF.get(this).markerDistance;
    }

    public String standLabel() {
        return Aims.OF.get(this).stand;
    }

    public String aimLabel() {
        return Aims.OF.get(this).aimText;
    }

    public boolean onFloor(String current) {
        return "BOTH".equals(floor) || floor.equals(current);
    }

    private record Solved(double[] aim, Vec3 marker, double markerDistance, String stand, String aimText) {
    }

    /** Built once when a shot is first drawn: a few thousand steps of arithmetic, nothing per frame. */
    private static final class Aims {
        static final java.util.Map<BossShot, Solved> OF = new java.util.IdentityHashMap<>();

        static {
            for (BossShot s : BUILT_IN) {
                Vec3 eye = s.eye();
                double[] a = s.beam ? ArrowArc.straight(eye, s.target) : ArrowArc.lowArc(eye, s.target);
                double flat = Math.hypot(s.target.x - eye.x, s.target.z - eye.z);
                Vec3 look = ArrowArc.look(a[0], a[1]);
                double d = Math.max(flat - MARKER_SHORT, flat / 2) / Math.hypot(look.x, look.z);
                OF.put(s, new Solved(a, eye.add(look.scale(d)), d, "Stand: " + s.label, "Aim: " + s.label));
            }
        }
    }
}
