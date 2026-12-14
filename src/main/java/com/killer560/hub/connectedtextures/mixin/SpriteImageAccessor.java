package com.killer560.hub.connectedtextures.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Connected Textures reads a sprite's pixels to find its frame. Same field name on 26.2 and 26.3. */
@Mixin(SpriteContents.class)
public interface SpriteImageAccessor {
    @Accessor("originalImage")
    NativeImage killer560smod$originalImage();
}
