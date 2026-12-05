package com.killer560.hub.autoroutes.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads {@code KeyMapping.key}, the key a mapping is CURRENTLY bound to (protected, no public getter). Needed by
 * {@code RouteExecutor}'s no-mixin fallback to poll the physical key through GLFW.
 */
@Mixin(KeyMapping.class)
public interface KeyMappingKeyAccessor {

    @Accessor("key")
    InputConstants.Key killer560smod$getKey();
}
