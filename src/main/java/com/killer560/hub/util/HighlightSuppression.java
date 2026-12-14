package com.killer560.hub.util;

import java.util.Set;

/**
 * "Hide Other Highlights While Solving" (Creeper Beams Solver): while its room is unsolved and the switch is on, every
 * world highlight, ESP and waypoint drawing is dropped at the shared draw funnel ({@code McRender.inCameraSpace} and
 * {@code drawText}) and the glow mixins, so only the solver shows. Render listeners named in {@link #KEPT} are tools
 * (the solver itself, Etherwarp, Auto Routes, AP3, Pathfinding) and always draw. Client thread only.
 */
public final class HighlightSuppression {

    private static final Set<String> KEPT = Set.of("Beams Solver render", "Etherwarp Waypoints render", "AP3 render",
            "Auto Routes render", "Pathfinding render");

    private static boolean solving;
    private static boolean kept;
    private static long drops;

    private HighlightSuppression() {
    }

    /** Set by the Creeper Beams scan: true while the room is unsolved and the option is on. */
    public static void solving(boolean on) {
        solving = on;
    }

    /** Whether a highlight drawn now is dropped. One boolean read while nothing is being solved. */
    public static boolean hides() {
        if (!solving || kept || !com.killer560.hub.modules.Modules.installed("puzzlesolvers")
                || !com.killer560.hub.puzzlesolvers.BeamsSolverConfig.getInstance().isEnabledRaw()) return false;
        drops++;
        return true;
    }

    /** Testkit: whether the Creeper Beams scan has the room open and unsolved with the option on. */
    public static boolean isSolving() { return solving; }

    /** Testkit: draws and glows dropped so far. */
    public static long drops() { return drops; }

    /** Whether the render listener registered under {@code name} is a tool that keeps drawing. */
    public static boolean isKept(String name) {
        return KEPT.contains(name);
    }

    /** Wraps a kept listener's call: draws made inside it are never dropped. */
    static void keep(boolean on) {
        kept = on;
    }

    /** Set by Iced Mob Boxes: this mob shows the iced box, so no other highlight boxes or glows it. */
    public static volatile java.util.function.Predicate<net.minecraft.world.entity.Entity> iced = e -> false;
}
