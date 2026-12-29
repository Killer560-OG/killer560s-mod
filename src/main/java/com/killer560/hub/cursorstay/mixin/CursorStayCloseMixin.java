package com.killer560.hub.cursorstay.mixin;

import com.killer560.hub.cursorstay.CursorStay;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@link CursorStay}: where the mouse was, read while the menu is still open (also with Inventory Walk's look key held). */
@Mixin(LocalPlayer.class)
public abstract class CursorStayCloseMixin {

    @Inject(method = "clientSideCloseContainer", at = @At("HEAD"))
    private void killer560smod$rememberCursor(CallbackInfo ci) {
        CursorStay.closing((LocalPlayer) (Object) this);
    }
}
