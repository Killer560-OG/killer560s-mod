package com.killer560.hub.peekchat.mixin;

import com.killer560.hub.peekchat.PeekChatFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** While Peek Chat is shown the chat counts as open: vanilla uses the open chat's height and lines per page. No screen opens. */
@Mixin(ChatComponent.class)
public abstract class PeekChatFocusMixin {

    @ModifyReturnValue(method = "isChatFocused", at = @At("RETURN"), require = 0)
    private boolean killer560smod$peekFocused(boolean focused) {
        return focused || PeekChatFeature.isPeeking();
    }
}
