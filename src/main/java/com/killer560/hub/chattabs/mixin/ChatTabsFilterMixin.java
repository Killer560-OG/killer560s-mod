package com.killer560.hub.chattabs.mixin;

import com.killer560.hub.chattabs.ChatTabsFilter;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Predicate;

/**
 * Wraps the predicate given to {@code ChatComponent.setVisibleMessageFilter} in a {@link ChatTabsFilter} that also asks the
 * selected tab, so vanilla's restriction still applies. A chaining {@code @ModifyVariable}, never a redirect.
 */
@Mixin(ChatComponent.class)
public abstract class ChatTabsFilterMixin {

    @ModifyVariable(method = "setVisibleMessageFilter", at = @At("HEAD"), argsOnly = true, require = 0)
    private Predicate<GuiMessage> killer560smod$chatTabsFilter(Predicate<GuiMessage> filter) {
        return ChatTabsFilter.wrap(filter);
    }
}
