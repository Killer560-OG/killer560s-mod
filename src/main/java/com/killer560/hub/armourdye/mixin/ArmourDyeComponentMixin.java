package com.killer560.hub.armourdye.mixin;

import com.killer560.hub.armourdye.ArmourDye;
import net.minecraft.core.component.DataComponentHolder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Read-only client-side override of {@code equippable} (its assetId is the armor skin), {@code trim} and {@code
 *  item_model} on the client's stack copy. Hot path: guards run cheapest first. ArmourDye reads through {@code
 *  stack.getComponents().get(...)}, never {@code stack.get(...)}, or the EQUIPPABLE branch would recurse. */
@Mixin(DataComponentHolder.class)
public interface ArmourDyeComponentMixin {

    @Inject(method = "get(Lnet/minecraft/core/component/DataComponentType;)Ljava/lang/Object;",
            at = @At("RETURN"), cancellable = true)
    private void killer560smod$armourComponent(DataComponentType<?> type, CallbackInfoReturnable<Object> cir) {
        if (!ArmourDye.handles(type) || !ArmourDye.active() || !((Object) this instanceof ItemStack stack)) {
            return;
        }
        Object original = cir.getReturnValue();
        Object replaced = ArmourDye.component(stack, type, original);
        if (replaced != original) {
            cir.setReturnValue(replaced);
        }
    }
}
