package com.killer560.hub.dungeonextras.mixin;

import com.killer560.hub.doorhelpers.ClearWitherDoors;
import com.killer560.hub.modules.Modules;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hide Door Break Particles: the destroy burst and the dig specks of a door block are never made. */
@Mixin(ClientLevel.class)
public abstract class DoorBreakParticleMixin {

    @Inject(method = "addDestroyBlockEffect", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$doorBurst(BlockPos pos, BlockState state, CallbackInfo ci) {
        killer560smod$hide(pos, ci);
    }

    /** 26.3's dig specks (its caller also plays the dig sound, which stays). */
    @Inject(method = "addBreakingParticles", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$doorSpecks(BlockPos pos, Direction face, BlockState state, CallbackInfo ci) {
        killer560smod$hide(pos, ci);
    }

    /** 26.2's dig specks. */
    @Inject(method = "addBreakingBlockEffect", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$doorSpecks262(BlockPos pos, Direction face, CallbackInfo ci) {
        killer560smod$hide(pos, ci);
    }

    private static void killer560smod$hide(BlockPos pos, CallbackInfo ci) {
        if (Modules.installed("doorhelpers") && ClearWitherDoors.hidesParticles(pos)) {
            ci.cancel();
        }
    }
}
