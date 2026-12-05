package com.killer560.hub.copychat.mixin;

import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** Exposes the private per-visual-line state of {@code ChatComponent} ({@code trimmedMessages}, {@code getScale()}, {@code getLineHeight()}) that Copy Chat needs to map a click Y to a line, without duplicating vanilla's formula. */
@Mixin(ChatComponent.class)
public interface ChatComponentAccessor {

    @Accessor("trimmedMessages")
    List<GuiMessage.Line> killer560smod$getTrimmedMessages();

    @Accessor("chatScrollbarPos")
    int killer560smod$getChatScrollbarPos();

    @Invoker("getScale")
    double killer560smod$invokeGetScale();
}
