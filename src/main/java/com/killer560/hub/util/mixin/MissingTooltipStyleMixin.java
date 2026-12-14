package com.killer560.hub.util.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * A remembered or remote item keeps its {@code tooltip_style}, whose sprites exist only while its server's resource
 * pack is loaded; without them the tooltip is the normal one, not the missing texture. Priority 500: runs before the
 * themed menu tooltip reads the style.
 */
@Mixin(value = TooltipRenderUtil.class, priority = 500)
public abstract class MissingTooltipStyleMixin {

    @ModifyVariable(method = "extractTooltipBackground", at = @At("HEAD"), argsOnly = true)
    private static Identifier killer560smod$loadedStyle(Identifier style) {
        if (style == null) return null;
        TextureAtlas gui = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
        boolean loaded = gui.getSprite(style.withPath(p -> "tooltip/" + p + "_background")) != gui.missingSprite()
                && gui.getSprite(style.withPath(p -> "tooltip/" + p + "_frame")) != gui.missingSprite();
        return loaded ? style : null;
    }
}
