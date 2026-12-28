package com.killer560.hub.util.mixin;

import com.killer560.hub.hud.HudLayers;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.fabricmc.fabric.impl.client.rendering.hud.HudElementRegistryImpl;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Function;

/** Hands every HUD layer to {@link HudLayers} as it is registered. Fabric API is not remapped. */
@Mixin(value = HudElementRegistryImpl.class, remap = false)
public abstract class HudLayersMixin {

    @ModifyVariable(method = {"addFirst", "addLast"}, at = @At("HEAD"), argsOnly = true, require = 0)
    private static HudElement killer560smod$added(HudElement layer, Identifier id) {
        return HudLayers.added(id, layer);
    }

    @ModifyVariable(method = {"attachElementBefore", "attachElementAfter"}, at = @At("HEAD"), argsOnly = true, require = 0)
    private static HudElement killer560smod$attached(HudElement layer, Identifier anchor, Identifier id) {
        return HudLayers.added(id, layer);
    }

    @ModifyVariable(method = "replaceElement", at = @At("HEAD"), argsOnly = true, require = 0)
    private static Function<HudElement, HudElement> killer560smod$replacing(Function<HudElement, HudElement> with, Identifier id) {
        return HudLayers.replacing(id, with);
    }
}
