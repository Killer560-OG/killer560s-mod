package com.killer560.hub.secretwaypoints;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Secret Waypoints, registered at its old place in the boot (ModBoot). */
public final class SecretWaypointsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        com.killer560.hub.secretwaypoints.SecretWaypointsFeature.register();
        SecretRoutesCommand.register();
        com.killer560.hub.util.AfterStartup.loadPackage("secretwaypoints");
    }
}
