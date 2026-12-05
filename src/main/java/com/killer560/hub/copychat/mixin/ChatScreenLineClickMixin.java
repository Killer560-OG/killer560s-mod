package com.killer560.hub.copychat.mixin;

import com.killer560.hub.copychat.CopyChatFeature;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.input.MouseButtonEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Copy Chat's one click hook (see {@link CopyChatFeature}), ahead of vanilla's style resolution; anything that is not a copy falls through unchanged. */
@Mixin(ChatScreen.class)
public abstract class ChatScreenLineClickMixin {

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void killer560smod$copyChatClick(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (CopyChatFeature.onChatClick(event.x(), event.y(), com.killer560.hub.compat.McInput.button(event),
                event.hasShiftDown() || event.hasControlDown())) {
            cir.setReturnValue(true);
        }
    }
}
