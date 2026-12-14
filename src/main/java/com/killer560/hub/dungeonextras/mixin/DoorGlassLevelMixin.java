package com.killer560.hub.dungeonextras.mixin;

import com.killer560.hub.doorhelpers.ClearWitherDoors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Clear Wither Doors: a door block set by the server or by a dig's rollback stays glass in the same call. */
@Mixin(ClientLevel.class)
public abstract class DoorGlassLevelMixin {

    @ModifyVariable(method = {"setServerVerifiedBlockState", "syncBlockState"}, at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private BlockState killer560smod$doorGlass(BlockState state, BlockPos pos) {
        try {
            return com.killer560.hub.modules.Modules.installed("doorhelpers") && ClearWitherDoors.wanted()
                    ? ClearWitherDoors.glassFor(pos, state) : state;
        } catch (RuntimeException e) {
            return state; // a throw on the packet path disconnects him
        }
    }
}
