package com.killer560.hub.puzzlesolvers.mixin;

import com.killer560.hub.puzzlesolvers.BeamsSolverFeature;
import net.minecraft.client.renderer.entity.GuardianRenderer;
import net.minecraft.client.renderer.entity.state.GuardianRenderState;
import net.minecraft.world.entity.monster.Guardian;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Creeper Beams "Hide Completed Beams": drops the beam's target from the render state, the guardian itself is untouched. */
@Mixin(GuardianRenderer.class)
public abstract class BeamsGuardianMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/monster/Guardian;Lnet/minecraft/client/renderer/entity/state/GuardianRenderState;F)V",
            at = @At("TAIL"))
    private void killer560smod$hideSolvedBeam(Guardian guardian, GuardianRenderState state, float partialTick, CallbackInfo ci) {
        var target = state.attackTargetPosition == null ? null : guardian.getActiveAttackTarget();
        if (target != null && BeamsSolverFeature.hidesBeam(guardian, target.position())) {
            state.attackTargetPosition = null;
        }
    }
}
