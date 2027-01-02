package com.killer560.hub.autoclear;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autosecret.AutoSecretConfig;
import com.killer560.hub.autosecret.AutoSecretFeature;
import com.killer560.hub.autosecret.DungeonsAutopilot;
import com.killer560.hub.autosecret.PartyLoop;
import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.gui.tab.AutoClearTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.AfterStartup;

/**
 * Dungeons Autopilot (cheat): Auto Clear, Auto Secret and the Autopilot that runs them, one card. Registered at its old
 * place in the boot (Modules.loadHere); Defend Melee goes in later through {@link ClearHooks#lateRegister}, after the auto
 * puzzles' tick. Other code asks it through {@link ClearHooks}.
 */
public final class AutoClearModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ClearHooks.clearBusy = AutoClearFeature::isBusy;
        // A working puzzle auto clicks standing, also where the map has no PUZZLE room to say so.
        ClearHooks.standDue = () -> AutoClearFeature.mayCast()
                || com.killer560.hub.autosecret.AutoSecretFeature.standDue()
                || com.killer560.hub.autopuzzles.AutoPuzzleActivity.isWorking();
        ClearHooks.castsCrouched = AutoClearFeature::castsCrouched;
        ClearHooks.clearCancel = AutoClearFeature::cancel;
        ClearHooks.secretRunning = AutoSecretFeature::isRunning;
        ClearHooks.secretStop = why -> AutoSecretFeature.stop(why, true);
        ClearHooks.status = AutoClearFeature::status;
        ClearHooks.autopilotOn = DungeonsAutopilot::isOn;
        com.killer560.hub.util.AutoHooks.armedForStart = com.killer560.hub.autosecret.GreenRoomStart::armedInDungeon;
        ClearHooks.takeOldBind = DungeonsAutopilot::takeOldBind;
        ClearHooks.holdsSecretClicks = AutoClearFeature::holdsSecretClicks;
        ClearHooks.hisUseClicksQueued = AutoClearFeature::hisUseClicksQueued;
        ClearHooks.noteStand = AutoClearFeature::noteStand;
        ClearHooks.onServerPosition = AutoClearFeature::onServerPositionPacket;
        ClearHooks.heldUsePick = AutoClearFeature::heldUsePick;
        ClearHooks.gapAway = AutoSecretFeature::gapAway;
        ClearHooks.leaveForChest = AutoSecretFeature::leaveForChest;
        ClearHooks.waitsSpent = AutoSecretFeature::waitsSpent;
        ClearHooks.partyLoopOn = PartyLoop::on;
        ClearHooks.partyLoopReset = PartyLoop::reset;
        ClearHooks.partyLoopSelf = PartyLoop::self;
        ClearHooks.partyLoopOffer = PartyLoop::offer;
        ClearHooks.lateRegister = DefendMelee::register;
        SimHost.keyPickupRange = () -> AutoSecretConfig.getInstance().keyPickupRange();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoClearTab::new);
            // Its first start loaded these in its first ticks: four frames of 52 to 80 ms.
            java.util.List.of("autoclear", "autosecret", "livemap.autoclear").forEach(AfterStartup::loadPackage);
        }
        AutoClearFeature.register();
        // Every Spirit Sceptre bat's life (log only, both builds).
        BatLog.register();
        com.killer560.hub.util.CommandTreeRefresh.watch(() -> AutoClearConfig.getInstance().isEnabledRaw());
        AutoSecretFeature.register();
        DungeonsAutopilot.register();
    }
}
