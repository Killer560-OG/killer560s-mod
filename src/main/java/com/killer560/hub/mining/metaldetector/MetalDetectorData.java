package com.killer560.hub.mining.metaldetector;

import net.minecraft.core.Vec3i;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The fixed facts the Mines of Divan treasure hunt runs on: the two patterns, the four Keeper offsets and the 42
 * candidate chest offsets, read from a reference mod's {@code MetalDetector} class programmatically (not by eye).
 *
 * <p>A fixed candidate list works because the Mines of Divan interior is the one part of the Crystal Hollows that is not
 * laid out differently per lobby: a chest is at one of a known set of positions relative to the mines' center, so the
 * hunt is elimination over 42 candidates, not trilateration.
 */
public final class MetalDetectorData {

    /** The treasure readout off the action bar ({@code TREASURE: 37.4m}). It matches the colored form, which is what arrives; stripped text would also match a player typing it. */
    public static final Pattern TREASURE = Pattern.compile("(§3§lTREASURE: §b)(\\d+\\.?\\d?)m");

    /** The four armour stands that mark the mines' corners: "Keeper of Diamond" and friends. */
    public static final Pattern KEEPER = Pattern.compile("Keeper of (\\w+)");

    /**
     * The offset from each Keeper to the CENTER of the mines (center = Keeper's block position + offset). Four, because
     * not every corner is always in view.
     */
    public static final Map<String, Vec3i> KEEPER_OFFSETS = Map.of(
            "Diamond", new Vec3i(33, 0, 3),
            "Lapis", new Vec3i(-33, 0, -3),
            "Emerald", new Vec3i(-3, 0, 33),
            "Gold", new Vec3i(3, 0, -33));

    /** Every position a treasure chest can be, relative to the mines' centre. */
    public static final List<Vec3i> CHEST_OFFSETS = List.of(
            new Vec3i(-38, -22, 26),
            new Vec3i(38, -22, -26),
            new Vec3i(-40, -22, 18),
            new Vec3i(-41, -20, 22),
            new Vec3i(-5, -21, 16),
            new Vec3i(40, -22, -30),
            new Vec3i(-42, -20, -28),
            new Vec3i(-43, -22, -40),
            new Vec3i(42, -19, -41),
            new Vec3i(43, -21, -16),
            new Vec3i(-1, -22, -20),
            new Vec3i(6, -21, 28),
            new Vec3i(7, -21, 11),
            new Vec3i(7, -21, 22),
            new Vec3i(-12, -21, -44),
            new Vec3i(12, -22, 31),
            new Vec3i(12, -22, -22),
            new Vec3i(12, -21, 7),
            new Vec3i(12, -21, -43),
            new Vec3i(-14, -21, 43),
            new Vec3i(-14, -21, 22),
            new Vec3i(-17, -21, 20),
            new Vec3i(-20, -22, 0),
            new Vec3i(1, -21, 20),
            new Vec3i(19, -22, 29),
            new Vec3i(20, -22, 0),
            new Vec3i(20, -21, -26),
            new Vec3i(-23, -22, 40),
            new Vec3i(22, -21, -14),
            new Vec3i(-24, -22, 12),
            new Vec3i(23, -22, 26),
            new Vec3i(23, -22, -39),
            new Vec3i(24, -22, 27),
            new Vec3i(25, -22, 17),
            new Vec3i(29, -21, -44),
            new Vec3i(-31, -21, -12),
            new Vec3i(-31, -21, -40),
            new Vec3i(30, -21, -25),
            new Vec3i(-32, -21, -40),
            new Vec3i(-36, -20, 42),
            new Vec3i(-37, -21, -14),
            new Vec3i(-37, -21, -22));

    /** How far a candidate's distance may differ from the readout and still be kept: a quarter block covers the readout's one-decimal rounding without keeping two candidates. */
    public static final double TOLERANCE = 0.25;

    private MetalDetectorData() {
    }
}
