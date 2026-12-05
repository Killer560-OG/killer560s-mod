package com.killer560.hub.autosprint;

/**
 * Auto Sprint: while his own forward key is down (and he is not sneaking) the sprint key reads as held, a discrete key, never a velocity ({@link #sprintFor}).
 * Ticks where the mod's own movers own the keys are never touched. Other mods' auto sprint ({@link #blocksSprintStart}): while a mover drives with sprint UP no sprint may start on the local player,
 * refused at {@code LivingEntity.setSprinting(true)}; a sprint already under way is left alone, so only starts are blocked.
 */
public final class AutoSprintFeature {

    /** Testkit probes (1101-*-autosprint): ticks Auto Sprint added the key, sprint starts refused for a mover. */
    static int sprintTicks;
    static int startsBlocked;

    private AutoSprintFeature() {
    }

    /** True while one of the mod's own movers owns the keys this tick, or holds a session that may take them. */
    public static boolean modOwnsMovement() {
        return com.killer560.hub.ap3.Ap3FreezeState.isFrozen()
                || com.killer560.hub.ap3.Ap3Executor.isSessionActive()
                || com.killer560.hub.autoroutes.RouteExecutor.isSessionActive()
                || com.killer560.hub.pathfinding.AutoWalker.isSessionActive()
                || com.killer560.hub.pathfinding.ShortWalk.isActive();
    }

    /** True while a mover is actually driving the player this tick (the keys are the mod's, not his). */
    public static boolean modDriving() {
        return (com.killer560.hub.ap3.Ap3Executor.isSessionActive()
                        && (com.killer560.hub.ap3.Ap3Executor.isDriving() || com.killer560.hub.ap3.Ap3Executor.isInputOverridden()))
                || com.killer560.hub.autoroutes.RouteExecutor.isDriving()
                || (com.killer560.hub.pathfinding.AutoWalker.isSessionActive() && com.killer560.hub.pathfinding.AutoWalker.isDriving())
                || com.killer560.hub.pathfinding.ShortWalk.isDriving();
    }

    /** @return the sprint key for this tick's record: held when Auto Sprint is on and he is walking forward himself. */
    public static boolean sprintFor(boolean forward, boolean shift, boolean sprint) {
        if (sprint || !forward || shift || !AutoSprintConfig.getInstance().isEnabled() || modOwnsMovement()) {
            return sprint;
        }
        sprintTicks++;
        return true;
    }

    /** @return whether a sprint START on the local player must be refused: a mover drives with the sprint key up. */
    public static boolean blocksSprintStart(boolean drivenSprintKey) {
        if (drivenSprintKey || !modDriving()) {
            return false;
        }
        startsBlocked++;
        return true;
    }
}
