package com.killer560.hub.chatingui.mixin;

import com.killer560.hub.chatingui.ChatInGuiFeature;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Chat In Menus: while the chat is shown over a menu it counts as open, for vanilla's open height and no HUD copy. */
@Mixin(ChatComponent.class)
public abstract class ChatInGuiFocusMixin {

    @ModifyReturnValue(method = "isChatFocused", at = @At("RETURN"))
    private boolean killer560smod$menuChatFocused(boolean focused) {
        return focused || ChatInGuiFeature.isShowing();
    }
}
