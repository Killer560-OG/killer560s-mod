package com.killer560.hub;

import com.killer560.hub.pathfinding.MoveHooks;

/** Sets the movement library's hooks from the features that answer them (docs/MODULES.md, "Movement library"). */
final class LegacyMovementHooks {

    private LegacyMovementHooks() {
    }

    static void install() {
        MoveHooks.mana = new MoveHooks.Mana() {
            @Override public long now() { return com.killer560.hub.playerstats.PlayerStatsFeature.manaNow(); }
            @Override public boolean barSaysShort() { return com.killer560.hub.playerstats.PlayerStatsFeature.manaShortNow(); }
            @Override public long cost(net.minecraft.world.item.ItemStack held) {
                return com.killer560.hub.playerstats.PlayerStatsFeature.abilityCost(held, true);
            }
        };
        MoveHooks.ownsMovement = () -> com.killer560.hub.ap3.Ap3FreezeState.isFrozen()
                || com.killer560.hub.ap3.Ap3Executor.isSessionActive()
                || com.killer560.hub.autoroutes.RouteExecutor.isSessionActive()
                || com.killer560.hub.pathfinding.AutoWalker.isSessionActive()
                || com.killer560.hub.pathfinding.ShortWalk.isActive();
        MoveHooks.driving = () -> (com.killer560.hub.ap3.Ap3Executor.isSessionActive()
                        && (com.killer560.hub.ap3.Ap3Executor.isDriving() || com.killer560.hub.ap3.Ap3Executor.isInputOverridden()))
                || com.killer560.hub.autoroutes.RouteExecutor.isDriving()
                || (com.killer560.hub.pathfinding.AutoWalker.isSessionActive() && com.killer560.hub.pathfinding.AutoWalker.isDriving())
                || com.killer560.hub.pathfinding.ShortWalk.isDriving();
        MoveHooks.clientTick = com.killer560.hub.livemap.autoclear.ClearExecutor::clientTick;
        MoveHooks.refusedLandings = com.killer560.hub.livemap.autoclear.TripCache::refusedLandings;
        MoveHooks.tripJobWaiting = com.killer560.hub.livemap.autoclear.TripCache::jobWaiting;
        MoveHooks.plannerRan = com.killer560.hub.livemap.autoclear.ClearExecutor::plannerRan;
        MoveHooks.blocksChanged = com.killer560.hub.livemap.autoclear.TripCache::blocksChanged;
        MoveHooks.blinkHolding = com.killer560.hub.blink.BlinkFeature::isHolding;
        MoveHooks.lastLeapMs = com.killer560.hub.fastleap.LeapManager::lastLeapMs;
        MoveHooks.startUseItem = client ->
                ((com.killer560.hub.leftclickew.mixin.LeftClickUseInvoker) client).killer560smod$startUseItem();
    }
}
