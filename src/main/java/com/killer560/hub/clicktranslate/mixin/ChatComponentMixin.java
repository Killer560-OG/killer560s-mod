package com.killer560.hub.clicktranslate.mixin;

import com.killer560.hub.clicktranslate.ClickTranslateFeature;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Wraps every incoming chat message so clicking it translates it. Hooks all three add-message entry points: Hypixel
 * sends player chat through the system-message path.
 */
@Mixin(ChatComponent.class)
public abstract class ChatComponentMixin {

    @ModifyVariable(method = "addPlayerMessage", at = @At("HEAD"), argsOnly = true)
    private Component killer560smod$wrapPlayerMessage(Component message) {
        return ClickTranslateFeature.wrap(message);
    }

    @ModifyVariable(method = "addClientSystemMessage", at = @At("HEAD"), argsOnly = true)
    private Component killer560smod$wrapClientSystemMessage(Component message) {
        return ClickTranslateFeature.wrap(message);
    }

    @ModifyVariable(method = "addServerSystemMessage", at = @At("HEAD"), argsOnly = true)
    private Component killer560smod$wrapServerSystemMessage(Component message) {
        return ClickTranslateFeature.wrap(message);
    }

    // Hooked on the private addMessage funnel all three public methods call, so ChatObserver also sees messages
    // another mod re-adds directly. Runs after the wraps above; getString() is unchanged by the wrap.
    @ModifyVariable(method = "addMessage", at = @At("HEAD"), argsOnly = true)
    private Component killer560smod$observeAddedMessage(Component message) {
        return ChatObserver.onChatComponentAdd(message);
    }
}
