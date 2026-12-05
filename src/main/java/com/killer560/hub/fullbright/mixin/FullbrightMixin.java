package com.killer560.hub.fullbright.mixin;

import com.killer560.hub.fullbright.FullbrightConfig;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Forces the world lightmap to maximum brightness when enabled: overrides the fields {@code LightmapRenderStateExtractor.extract}
 *  puts in a {@link LightmapRenderState}, which the real shader ({@code lightmap.fsh}) turns into the lightmap texture.
 *  <p>
 *  Brightness stays at 1.0, the shader's real max: its {@code mix(color, notGamma(color), BrightnessFactor)} is only sane for [0,1], and a larger
 *  value extrapolates wildly (an FPS drop). Brightness alone cannot light true darkness, since {@code notGamma} of black is degenerate, so
 *  {@code state.ambientColor} is set to solid white: every pixel then gets a non-zero light floor before the curve, the Darkness effect and
 *  boss-fight darkening apply. */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class FullbrightMixin {

    private static final float FULLBRIGHT_VALUE = 1.0f;
    private static final Vector3f FULLBRIGHT_AMBIENT = new Vector3f(1.0f, 1.0f, 1.0f);

    @Inject(method = "extract", at = @At("TAIL"))
    private void killer560smod$forceFullbright(LightmapRenderState state, float partialTick, CallbackInfo ci) {
        if (FullbrightConfig.getInstance().isEnabled()) {
            state.brightness = FULLBRIGHT_VALUE;
            state.ambientColor = FULLBRIGHT_AMBIENT;
        }
    }
}
