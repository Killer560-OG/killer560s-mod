package com.killer560.hub.dungeonextras.mixin;

import com.killer560.hub.doorhelpers.ClearWitherDoors;
import com.killer560.hub.modules.Modules;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Door break particles: with Hide Door Break Particles the destroy burst and dig specks of a door block are never made;
 * with Clear Wither Doors on, a glassed door's are glass ones.
 */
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

    @ModifyVariable(method = {"addDestroyBlockEffect", "addBreakingParticles"}, at = @At("HEAD"), argsOnly = true, require = 0)
    private BlockState killer560smod$glassParticles(BlockState state, BlockPos pos) {
        return killer560smod$glass(pos, state);
    }

    /** 26.2 reads the block itself. */
    @ModifyExpressionValue(method = "addBreakingBlockEffect", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState killer560smod$glassSpecks262(BlockState state, BlockPos pos, Direction face) {
        // A dig has put the glass back by now; it stays glass here.
        return killer560smod$glass(pos, state);
    }

    private static BlockState killer560smod$glass(BlockPos pos, BlockState state) {
        return Modules.installed("doorhelpers") ? ClearWitherDoors.particleState(pos, state) : state;
    }

    private static void killer560smod$hide(BlockPos pos, CallbackInfo ci) {
        if (Modules.installed("doorhelpers") && ClearWitherDoors.hidesParticles(pos)) {
            ci.cancel();
        }
    }
}
