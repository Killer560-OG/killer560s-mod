package com.killer560.hub.autoroutes;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autotrap.AutoTrap;
import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.gui.tab.AutoRoutesTab;
import com.killer560.hub.gui.tab.AutoTrapTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.profiles.BlankProfile;
import com.killer560.hub.bugreport.ReportSnapshot;
import com.killer560.hub.util.AfterStartup;

/**
 * Auto Routes and Auto Trap (cheat), one module because each names the other. Registered at Auto Routes' old place in the
 * boot (Modules.loadHere); Auto Trap's own register stays at its later line there, after the Autopilot's. The send and
 * teleport mixins in {@code autoroutes/mixin} belong to legacy (the whole mod reads them) and guard their calls here.
 */
public final class AutoRoutesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        RouteRotation.clock = AwaitEvents::now;
        ctx.config(AutoRoutesConfig::load);
        ctx.config(AutoTrap::load);
        ctx.activity("autoroutes", RouteExecutor::isRunning, RouteExecutor::isDriving, () -> "Auto Routes",
                RouteExecutor::stop);
        ctx.activity("autoroutes.mimic", MimicKiller::isBusy, () -> { });
        SimHost.routeNodes = room -> {
            Route route = RouteStore.getInstance().forRoom(room);
            return route == null ? 0 : route.nodes().size();
        };
        BlankProfile.extraSwitch("killer560smod-autotrap.json", "enabled");
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", AutoRoutesTab::new);
            ctx.card("Dungeons", AutoTrapTab::new);
            // automation.txt of a bug report; 59 keeps these above AP3's lines.
            ReportSnapshot.line(59, "Auto Routes running", RouteExecutor::isRunning);
            ReportSnapshot.line(59, "Auto Routes room", RouteExecutor::runningRoom);
            ReportSnapshot.line(59, "Auto Routes last stop", RouteExecutor::stopReason);
            ReportSnapshot.line(59, "Auto Routes last completed room", RouteExecutor::lastCompletedRoom);
        }
        AutoRoutesFeature.register();
        AutoRoutesCommands.register();
        AutoRoutesKeybinds.register();
        AutoRoutesEditInput.register();
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            // A big routes file took 63 ms of the tick that first asked for a route.
            AfterStartup.background(RouteStore::getInstance);
            AfterStartup.loadPackage("autoroutes");
        }
    }

    @Override
    public void at(String point) {
        if ("trap".equals(point)) {
            com.killer560.hub.autotrap.AutoTrap.register();
        }
    }
}
