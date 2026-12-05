package com.killer560.hub.chattidy.mixin;

import com.killer560.hub.chattidy.ChatTidy;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Chat Tidy's display-time hook (see {@link ChatTidy}). Injects at {@code addMessage}'s one {@code Predicate.test} call, after
 * {@code ChatComponentMixin}'s HEAD hook and the {@code GuiMessage} build, so {@code message} is the line after every
 * rewriter. Hiding or stacking still logs the ORIGINAL line, as vanilla would.
 */
@Mixin(ChatComponent.class)
public abstract class ChatTidyMixin {

    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    @Shadow
    private int chatScrollbarPos;

    @Shadow
    private Predicate<GuiMessage> visibleMessageFilter;

    @Shadow
    protected abstract void logChatMessage(GuiMessage message);

    @Shadow
    protected abstract void addMessageToDisplayQueue(GuiMessage message);

    @Shadow
    protected abstract void addMessageToQueue(GuiMessage message);

    /** Takes {@code gone}'s wrapped lines out of the display; trimmedMessages is newest first, so a removed line below
     *  the scrolled view (i < chatScrollbarPos) shifts the view by one. */
    @Unique
    private void killer560smod$drop(GuiMessage gone) {
        int belowView = 0;
        int i = 0;
        for (Iterator<GuiMessage.Line> it = trimmedMessages.iterator(); it.hasNext(); i++) {
            if (it.next().parent() == gone) {
                it.remove();
                if (i < chatScrollbarPos) {
                    belowView++;
                }
            }
        }
        if (belowView > 0) {
            chatScrollbarPos = Math.max(0, chatScrollbarPos - belowView);
        }
    }

    @Inject(method = "addMessage",
            at = @At(value = "INVOKE", target = "Ljava/util/function/Predicate;test(Ljava/lang/Object;)Z"),
            cancellable = true)
    private void killer560smod$chatTidy(Component message, MessageSignature signature, GuiMessageSource source,
                                        GuiMessageTag tag, CallbackInfo ci, @Local GuiMessage built) {
        try {
            if (ChatTidy.shouldHide(message, source)) {
                if (ChatTidy.takeRetract() && com.killer560.hub.util.RemoveFor20.ACTIVE && !allMessages.isEmpty() && com.killer560.hub.foraging.TreeGiftHider.isSeparator(
                        com.killer560.hub.util.ChatObserver.strip(allMessages.get(0).content()))) {
                    killer560smod$drop(allMessages.remove(0));
                }
                logChatMessage(built);
                ci.cancel();
                return;
            }
            if (!ChatTidy.stackingOn() || allMessages.isEmpty() || !visibleMessageFilter.test(built)) {
                return;
            }
            ChatTidy.Match match = ChatTidy.findStack(allMessages, built, visibleMessageFilter);
            if (match == null) {
                return;
            }
            GuiMessage earlier = match.earlier();
            GuiMessage replacement = new GuiMessage(built.addedTime(), match.content(), null, built.source(), built.tag());
            allMessages.remove(match.index());
            killer560smod$drop(earlier);
            logChatMessage(built);
            addMessageToDisplayQueue(replacement);
            addMessageToQueue(replacement);
            ChatTidy.stacked(match, replacement);
            ci.cancel();
        } catch (RuntimeException e) {
            ChatTidy.fail(e);
        }
    }
}
