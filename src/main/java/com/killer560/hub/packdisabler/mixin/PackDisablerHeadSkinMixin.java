package com.killer560.hub.packdisabler.mixin;

import com.killer560.hub.packdisabler.PackDisabler;
import net.minecraft.client.renderer.special.PlayerHeadSpecialRenderer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Supplies the old head skin where {@code extractArgument} stores the stack's PROFILE, which a pack-era item no longer carries. */
@Mixin(PlayerHeadSpecialRenderer.class)
public class PackDisablerHeadSkinMixin {

    @ModifyVariable(
            method = "extractArgument(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/client/renderer/PlayerSkinRenderCache$RenderInfo;",
            at = @At("STORE"), ordinal = 0)
    private ResolvableProfile killer560smod$packDisablerSkin(ResolvableProfile profile, ItemStack stack) {
        return PackDisabler.resolveProfile(stack, profile);
    }
}
