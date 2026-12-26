package com.killer560.hub.util.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * {@code private int clickCount} on {@code KeyMapping} (javap): how many presses are waiting for this tick's
 * {@code handleKeybinds}.
 */
@Mixin(KeyMapping.class)
public interface ZpewKeyMappingAccessor {

    @Accessor("clickCount")
    int killer560smod$getClickCount();

    @Accessor("clickCount")
    void killer560smod$setClickCount(int count);
}
