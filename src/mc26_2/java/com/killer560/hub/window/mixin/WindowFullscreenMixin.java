package com.killer560.hub.window.mixin;

import com.killer560.hub.window.WindowModeFeature;
import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** F11 redirect: the key calls {@code Window.toggleFullScreen()} directly, so canceling it sends F11 to
 *  {@link WindowModeFeature#toggle()}'s windowed/borderless cycle; true fullscreen stays reachable from Video Settings. */
@Mixin(Window.class)
public abstract class WindowFullscreenMixin {

    @Inject(method = "toggleFullScreen", at = @At("HEAD"), cancellable = true)
    private void killer560smod$replaceWithBorderlessToggle(CallbackInfo ci) {
        WindowModeFeature.toggle();
        ci.cancel();
    }
}
