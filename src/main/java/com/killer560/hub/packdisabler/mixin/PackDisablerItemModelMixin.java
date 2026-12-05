package com.killer560.hub.packdisabler.mixin;

import com.killer560.hub.packdisabler.PackDisabler;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Pack Disabler's one hook into item drawing: swaps the stored {@code ITEM_MODEL} identifier in {@code appendItemLayers},
 * covering every draw place; a ModifyVariable chains with other mods' hooks where a Redirect would not.
 */
@Mixin(ItemModelResolver.class)
public class PackDisablerItemModelMixin {

    @ModifyVariable(method = "appendItemLayers", at = @At("STORE"), ordinal = 0)
    private Identifier killer560smod$packDisablerModel(Identifier model, ItemStackRenderState state, ItemStack stack,
            ItemDisplayContext context, Level level, ItemOwner owner, int seed) {
        return PackDisabler.resolveModel(stack, model, context);
    }
}
