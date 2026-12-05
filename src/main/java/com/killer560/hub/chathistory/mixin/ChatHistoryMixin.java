package com.killer560.hub.chathistory.mixin;

import com.killer560.hub.chathistory.ChatHistoryConfig;
import net.minecraft.client.gui.components.ChatComponent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Lifts the inlined {@code MAX_CHAT_HISTORY} (100) in {@code addMessageToQueue} and {@code addMessageToDisplayQueue}.
 *
 * <p>A {@code @ModifyExpressionValue}, never a {@code @ModifyConstant}: other chat-history mods hook the same constants,
 * and a {@code @ModifyConstant} takes the constant for itself, so the second mod lost silently or crashed at boot.
 */
@Mixin(ChatComponent.class)
public abstract class ChatHistoryMixin {

    @ModifyExpressionValue(method = {"addMessageToQueue", "addMessageToDisplayQueue"},
            at = @At(value = "CONSTANT", args = "intValue=100"))
    private int killer560smod$historyLimit(int limit) {
        // Off passes on whatever the cap is by now, never forcing 100.
        return ChatHistoryConfig.apply(limit);
    }
}
