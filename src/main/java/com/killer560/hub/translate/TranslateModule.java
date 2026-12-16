package com.killer560.hub.translate;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.tab.TranslateTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.notify.ModOverlayMessage;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

/** Translate: outgoing chat translation and /translate, /language. */
public final class TranslateModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", TranslateTab::new);
        ctx.config(com.killer560.hub.translate.TranslateConfig::load);
        com.killer560.hub.util.OutgoingChat.generated = com.killer560.hub.translate.TranslateFeature::sendGenerated;
        registerCommands();
    }

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            SuggestionProvider<FabricClientCommandSource> languageSuggestions = (context, builder) -> {
                String remaining = builder.getRemaining().toLowerCase(Locale.US);
                for (TranslateLanguages.Lang lang : TranslateLanguages.ALL) {
                    if (lang.name().toLowerCase(Locale.US).startsWith(remaining)) {
                        builder.suggest(lang.name());
                    }
                }
                return builder.buildFuture();
            };

            dispatcher.register(ClientCommands.literal("translate")
                    .executes(context -> com.killer560.hub.util.ModChat.usage("Translate", "Usage: /translate <language> (/language opens the list)"))
                    .then(ClientCommands.argument("language", StringArgumentType.greedyString())
                            .suggests(languageSuggestions)
                            .executes(TranslateModule::setLanguageFromCommand)));

            // "/language" alone opens the searchable picker; "/language <name>" sets it directly, like "/translate <name>".
            dispatcher.register(ClientCommands.literal("language")
                    .executes(context -> {
                        Minecraft client = Minecraft.getInstance();
                        TranslateTab.openPickerOnNextBuild = true;
                        client.execute(() -> client.setScreenAndShow(ModScreen.atTab(McCompat.screen(client), "Translate")));
                        return 1;
                    })
                    .then(ClientCommands.argument("language", StringArgumentType.greedyString())
                            .suggests(languageSuggestions)
                            .executes(TranslateModule::setLanguageFromCommand)));
        });
    }

    private static int setLanguageFromCommand(CommandContext<FabricClientCommandSource> context) {
        String typed = StringArgumentType.getString(context, "language");
        Minecraft client = Minecraft.getInstance();
        Optional<TranslateLanguages.Lang> match = TranslateLanguages.findByName(typed);
        if (match.isEmpty()) {
            ModOverlayMessage.show("§c[Killer560's Mod] Unknown language: " + typed, 3000);
            return 0;
        }
        TranslateConfig cfg = TranslateConfig.getInstance();
        cfg.setTargetLanguageCode(match.get().code());
        cfg.setEnabled(true);
        cfg.save();
        ModOverlayMessage.show("[Killer560's Mod] Chat Translate: " + match.get().name(), 3000);
        return 1;
    }
}
