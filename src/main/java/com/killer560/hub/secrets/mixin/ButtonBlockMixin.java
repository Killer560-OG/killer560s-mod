package com.killer560.hub.secrets.mixin;

import com.killer560.hub.secrets.SecretsFeature;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Expands a button's interaction hitbox: Flat (face-aware, thin), Full or Custom. No collision preservation
 *  needed, a button's vanilla collision is empty regardless of outline. */
@Mixin(ButtonBlock.class)
public abstract class ButtonBlockMixin {

    @Inject(method = "getShape", at = @At("HEAD"), cancellable = true)
    private void killer560smod$expandShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (!SecretsFeature.shouldExpandButtons() || com.killer560.hub.secrets.FullBlockIgnore.keepVanilla(com.killer560.hub.secrets.FullBlockIgnore.Kind.BUTTON, pos)) return;
        // In the boss phase only the Simon Says device's buttons are enlarged.
        if (com.killer560.hub.secrets.DungeonState.isBossPhaseActive()
                && !(com.killer560.hub.modules.Modules.installed("simonsays")
                && com.killer560.hub.simonsays.SimonSaysFeature.isDeviceButton(pos))) {
            return;
        }
        com.killer560.hub.secrets.SecretsConfig cfg = com.killer560.hub.secrets.SecretsConfig.getInstance();
        if (cfg.getButtonShape() == com.killer560.hub.secrets.SecretsConfig.Shape.CUSTOM) {
            cir.setReturnValue(SecretsFeature.BUTTON_SIZER.attached(SecretsFeature.mount(state.getValue(ButtonBlock.FACE)),
                    state.getValue(ButtonBlock.FACING), cfg.getButtonWidthPct(), cfg.getButtonHeightPct(),
                    cfg.getButtonLengthPct()));
            return;
        }
        if (cfg.getButtonShape() == com.killer560.hub.secrets.SecretsConfig.Shape.FULL) {
            cir.setReturnValue(Shapes.block());
            return;
        }
        AttachFace face = state.getValue(ButtonBlock.FACE);
        switch (face) {
            case FLOOR -> cir.setReturnValue(SecretsFeature.BUTTON_FLOOR_SHAPE);
            case CEILING -> cir.setReturnValue(SecretsFeature.BUTTON_CEILING_SHAPE);
            case WALL -> {
                Direction facing = state.getValue(ButtonBlock.FACING);
                cir.setReturnValue(switch (facing) {
                    case NORTH -> SecretsFeature.BUTTON_NORTH_SHAPE;
                    case SOUTH -> SecretsFeature.BUTTON_SOUTH_SHAPE;
                    case WEST -> SecretsFeature.BUTTON_WEST_SHAPE;
                    case EAST -> SecretsFeature.BUTTON_EAST_SHAPE;
                    default -> Shapes.block();
                });
            }
        }
    }
}
