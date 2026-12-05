package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalQolFeature;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hide Completion, chat half. Hooks the private {@code addMessage(Component, MessageSignature, GuiMessageSource,
 *  GuiMessageTag)} funnel {@code ChatComponentMixin} uses, so a line another mod canceled and re-added is caught too.
 *  <p>
 *  {@link ChatObserver#onChatComponentAdd} is called explicitly before canceling (load-bearing): Device Times, Terminal
 *  Timers and Tick Timers read these lines through {@code ChatObserver}, which normally sees them via
 *  {@code ChatComponentMixin}'s {@code @ModifyVariable} on this method, and two HEAD injections have no guaranteed order.
 *  Run first, observers are dispatched here and the cancel stops the ModifyVariable; run second, the repeat is dropped by
 *  {@code ChatObserver}'s 250 ms identical-text de-dup. The one registered rewriter ({@code TerminalTimersFeature#rewrite})
 *  has its own 250 ms guard, so nothing is double-counted. */
@Mixin(ChatComponent.class)
public abstract class TerminalQolChatMixin {

    @Inject(method = "addMessage", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalCompletionChat(Component message, MessageSignature signature,
                                                          GuiMessageSource source, GuiMessageTag tag, CallbackInfo ci) {
        if (!TerminalQolFeature.shouldHideCompletionChat(message)) return;
        ChatObserver.onChatComponentAdd(message);
        ci.cancel();
    }
}
