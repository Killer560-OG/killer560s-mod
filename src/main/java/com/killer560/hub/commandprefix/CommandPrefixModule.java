package com.killer560.hub.commandprefix;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.tab.CommandPrefixesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

/** Command Prefixes: /killer560 and the player's own prefixes for it. */
public final class CommandPrefixModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", CommandPrefixesTab::new);
        ctx.config(com.killer560.hub.commandprefix.CommandPrefixConfig::load);
        registerCommands();
    }

    private static void registerCommands() {
        com.killer560.hub.commandprefix.CommandPrefixFeature.register(name ->
                ClientCommands.literal(name)
                        .executes(context -> {
                            com.killer560.hub.commandprefix.CommandPrefixFeature.requireOn(name);
                            Minecraft client = Minecraft.getInstance();
                            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
                            // Deferred via client.execute: ChatScreen sets the screen to null right after the command
                            // returns, so a setScreen here would be undone (docs/LESSONS-GUI.md, "closed again by the
                            // chat screen").
                            client.execute(() -> {
                                client.setScreenAndShow(new ModScreen(McCompat.screen(client)));
                            });
                            return 1;
                        })
                        // "/killer560 bugreport": one zip with the log, the configs and the build details, credentials stripped.
                        .then(ClientCommands.literal("bugreport").requires(src -> com.killer560.hub.commandprefix.CommandPrefixFeature.on(name))
                                .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate())
                                .then(ClientCommands.argument("note", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                        .executes(context -> com.killer560.hub.bugreport.BugReportFeature.generate(
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(context, "note")))))
                        // "/killer560 leaporder" opens the Leap Order menu directly.
                        .then(ClientCommands.literal("leaporder").requires(src -> com.killer560.hub.modules.Modules.installed("leapmenu")
                                        && com.killer560.hub.commandprefix.CommandPrefixFeature.on(name))
                                .executes(context -> com.killer560.hub.leapmenu.LeapOrderScreen.openFromCommand())));
    }
}
