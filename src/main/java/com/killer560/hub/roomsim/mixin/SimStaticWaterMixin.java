package com.killer560.hub.roomsim.mixin;

import com.killer560.hub.roomsim.SimStaticWater;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Holds all sim water and lava still - see {@link SimStaticWater}. {@code FlowingFluid.tick} is the scheduled fluid tick, which neither overrides.
 */
@Mixin(FlowingFluid.class)
public abstract class SimStaticWaterMixin {

    @Inject(method = "tick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V",
            at = @At("HEAD"), cancellable = true)
    private void killer560smod$staticSimWater(ServerLevel level, BlockPos pos, BlockState blockState,
                                              FluidState fluidState, CallbackInfo ci) {
        if (SimStaticWater.holdsStill(level)) ci.cancel();
    }
}
