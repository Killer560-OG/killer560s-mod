package com.killer560.hub.translate.mixin;

import com.killer560.hub.translate.TranslateFeature;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts outgoing chat before vanilla sends it. When Chat Translate is on and the line isn't a command,
 * {@link TranslateFeature#tryIntercept} adds the original text to history but sends the translation.
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {

    @Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
    private void killer560smod$translateOutgoing(String message, boolean addToHistory, CallbackInfo ci) {
        // A throw here would leave the chat screen's input handler: fail safe to vanilla's own send instead.
        try {
            String normalized = ((ChatScreen) (Object) this).normalizeChatMessage(message);
            if (TranslateFeature.tryIntercept(normalized, addToHistory)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            TranslateFeature.logInterceptFailure(e);
        }
    }
}
