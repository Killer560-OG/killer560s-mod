package com.killer560.hub.bazaarflip.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The sign editor's four lines (what is drawn and what {@code removed()} sends). Bazaar Flip reads the "Enter amount"
 * prompt off lines 3-4 and checks its typed amount landed on line 1.
 */
@Mixin(AbstractSignEditScreen.class)
public interface SignEditScreenAccessor {

    @Accessor("messages")
    String[] killer560smod$getMessages();
}
