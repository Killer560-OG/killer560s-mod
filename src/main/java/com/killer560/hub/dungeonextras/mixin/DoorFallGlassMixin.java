package com.killer560.hub.dungeonextras.mixin;

import com.killer560.hub.doorhelpers.ClearWitherDoors;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clear Wither Doors: a door's falling blocks (Hypixel's opening animation) show as glass. Once per spawn packet. */
@Mixin(FallingBlockEntity.class)
public abstract class DoorFallGlassMixin {

    @Shadow
    private BlockState blockState;

    @Inject(method = "recreateFromPacket", at = @At("TAIL"), require = 0)
    private void killer560smod$doorFallGlass(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        try {
            if (com.killer560.hub.modules.Modules.installed("doorhelpers") && ClearWitherDoors.wanted()) {
                blockState = ClearWitherDoors.fallingGlass(packet.getX(), packet.getZ(), blockState);
            }
        } catch (RuntimeException e) {
            // a throw on the packet path disconnects him
        }
    }
}
