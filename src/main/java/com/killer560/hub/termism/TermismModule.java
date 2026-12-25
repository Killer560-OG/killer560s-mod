package com.killer560.hub.termism;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.tab.TermismTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;

/** Termism terminal practice and /termism. */
public final class TermismModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Dungeons", TermismTab::new);
        ctx.config(TermismConfig::load);
        com.killer560.hub.profiles.BlankProfile.extraSwitch("killer560smod-termism.json", "enabled");
        command();
    }

    private static void command() {
        // Termism: the command half; TermismTab is the settings half.
        com.killer560.hub.util.OffCommands.gate("termism", "Termism", TermismConfig::isEnabled);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("termism")
                        .executes(context -> {
                            if (com.killer560.hub.util.SkyblockGate.blocksCommand()) return 0;
                            Minecraft client = Minecraft.getInstance();
                            client.execute(() -> client.setScreenAndShow(new TermismMenuScreen(McCompat.screen(client))));
                            return 1;
                        }), com.killer560.hub.termism.TermismConfig::isEnabled)));
    }
}
