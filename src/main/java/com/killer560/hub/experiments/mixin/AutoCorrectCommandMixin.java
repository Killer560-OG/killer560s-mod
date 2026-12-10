package com.killer560.hub.experiments.mixin;

import com.killer560.hub.autocorrect.AutoCorrectFeature;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Auto Correct's "Correct Commands" hook; lives in this mixin package only to reuse the experiments mixins json. Rewrites the argument of the {@code sendCommand(message.substring(1))} call in {@code ChatScreen.handleChatInput}, so only typed commands are affected, after Chat Translate's HEAD inject declined the line. {@code require = 0}: if the target moves the feature no-ops instead of crashing.
 */
@Mixin(ChatScreen.class)
public abstract class AutoCorrectCommandMixin {

    @ModifyArg(method = "handleChatInput",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;sendCommand(Ljava/lang/String;)V"),
            index = 0, require = 0)
    private String killer560smod$correctTypedCommand(String command) {
        return com.killer560.hub.modules.Modules.installed("autocorrect") ? AutoCorrectFeature.correctOutgoingCommand(command) : command;
    }
}
