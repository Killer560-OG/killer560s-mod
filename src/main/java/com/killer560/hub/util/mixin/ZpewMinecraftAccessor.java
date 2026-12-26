package com.killer560.hub.util.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code private int rightClickDelay} on {@code Minecraft} (javap): a feature that sends its own use sets it to 4 as
 * vanilla's {@code startUseItem} would, so a held right button does not fire one more use in the same tick.
 */
@Mixin(Minecraft.class)
public interface ZpewMinecraftAccessor {

    @Accessor("rightClickDelay")
    void killer560smod$setRightClickDelay(int ticks);

    @Accessor("rightClickDelay")
    int killer560smod$getRightClickDelay();
}
