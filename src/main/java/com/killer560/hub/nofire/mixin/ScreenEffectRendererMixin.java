package com.killer560.hub.nofire.mixin;

import com.killer560.hub.nofire.NoFireConfig;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cancels the full-screen fire overlay draw when "No Fire" is enabled. The private static method it cancels is called
 * only when {@code player.isOnFire()}, so the other overlays (water, portal, pumpkin) and the actual fire state and
 * damage are untouched.
 *
 * <p><b>Two target names on purpose:</b> 26.1.2 calls it {@code renderFire(PoseStack, MultiBufferSource,
 * TextureAtlasSprite)}; 26.2 renamed it {@code submitFire(PoseStack, SubmitNodeCollector, TextureAtlasSprite)}.
 * {@code require = 1} makes it an error for NEITHER to match, instead of a silent no-op.
 *
 * <p><b>Why the handler takes only {@code CallbackInfo}:</b> the second parameter's type differs between versions
 * ({@code MultiBufferSource} does not exist in 26.2), so a handler mirroring the target's arguments cannot compile on
 * both. Mixin permits a callback that captures no arguments (all-or-nothing, not a prefix); this cancel needs none.
 */
@Mixin(ScreenEffectRenderer.class)
public abstract class ScreenEffectRendererMixin {

    @Inject(method = {"renderFire", "submitFire"}, at = @At("HEAD"), cancellable = true, require = 1)
    private static void killer560smod$cancelFireOverlay(CallbackInfo ci) {
        if (NoFireConfig.getInstance().isEnabled()
                && com.killer560.hub.objecthider.ObjectHiderConfig.getInstance().isObjectHiderEnabled()) {
            ci.cancel();
        }
    }
}
