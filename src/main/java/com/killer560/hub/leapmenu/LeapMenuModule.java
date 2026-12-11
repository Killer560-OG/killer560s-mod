package com.killer560.hub.leapmenu;

import com.killer560.hub.gui.tab.LeapMenuTab;
import com.killer560.hub.leapmessage.LeapMessageConfig;
import com.killer560.hub.leapmessage.LeapMessageFeature;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.spiritleap.SpiritLeapOverlayConfig;
import com.killer560.hub.spiritleap.SpiritLeapOverlayFeature;

/** Leap Menu: the custom leap menu, the Leap Order and the leap message. */
public final class LeapMenuModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", LeapMenuTab::new);
        ctx.config(LeapMenuConfig::load);
        ctx.config(LeapMessageConfig::load);
        ctx.config(SpiritLeapOverlayConfig::load);
        LeapRunMemory.register();
        SpiritLeapOverlayFeature.register();
        LeapMessageFeature.register();
        // /leaporder opens the Leap Order editor, the one place a player's class is set.
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("leaporder")
                        .executes(context -> LeapOrderScreen.openFromCommand())));
    }
}
