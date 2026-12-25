package com.killer560.hub;

import com.killer560.hub.pathfinding.MoveHooks;

/** Sets the movement library's hooks from the features that answer them (docs/MODULES.md, "Movement library"). */
final class FeatureMovementHooks {

    private FeatureMovementHooks() {
    }

    static void install() {
        MoveHooks.ownsMovement = () -> MoveHooks.ap3.owns()
                || com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.RouteExecutor.isSessionActive()
                || com.killer560.hub.modules.Modules.installed("pathfinding") && com.killer560.hub.pathfinding.AutoWalker.isSessionActive()
                || com.killer560.hub.pathfinding.ShortWalk.isActive() || com.killer560.hub.pathfinding.StopShort.drives();
        MoveHooks.driving = () -> MoveHooks.ap3.driving()
                || com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.RouteExecutor.isDriving()
                || (com.killer560.hub.modules.Modules.installed("pathfinding") && com.killer560.hub.pathfinding.AutoWalker.isSessionActive() && com.killer560.hub.pathfinding.AutoWalker.isDriving())
                || com.killer560.hub.pathfinding.ShortWalk.isDriving() || com.killer560.hub.pathfinding.StopShort.drives();
        MoveHooks.startUseItem = client ->
                ((com.killer560.hub.leftclickew.mixin.LeftClickUseInvoker) client).killer560smod$startUseItem();
        if (com.killer560.hub.modules.Modules.installed("secretaura")) {
            MoveHooks.leftClickSecret = com.killer560.hub.leftclicksecrets.LeftClickSecrets::onLeftClick;
            MoveHooks.leftClickSecretHeld = com.killer560.hub.leftclicksecrets.LeftClickSecrets::suppressHeld;
        }
        if (!com.killer560.hub.modules.Modules.installed("lib-auto")) {
            return;
        }
        MoveHooks.clientTick = com.killer560.hub.livemap.autoclear.ClearExecutor::clientTick;
        MoveHooks.refusedLandings = com.killer560.hub.livemap.autoclear.TripCache::refusedLandings;
        MoveHooks.tripJobWaiting = com.killer560.hub.livemap.autoclear.TripCache::jobWaiting;
        MoveHooks.tripSearchWaiting = com.killer560.hub.livemap.autoclear.ClearExecutor::tripSearchWaiting;
        MoveHooks.plannerRan = com.killer560.hub.livemap.autoclear.ClearExecutor::plannerRan;
        MoveHooks.blocksChanged = com.killer560.hub.livemap.autoclear.TripCache::blocksChanged;
        MoveHooks.lastLeapMs = com.killer560.hub.fastleap.LeapManager::lastLeapMs;
        MoveHooks.auraHoldsUse = com.killer560.hub.cheatutils.SecretAuraFeature::holdsHisUse;
        MoveHooks.sneakIsOurs = com.killer560.hub.livemap.autoclear.ClearExecutor::sneakIsOurs;
        MoveHooks.menuStoodUp = com.killer560.hub.livemap.autoclear.ClearExecutor::menuStoodUp;
    }
}
