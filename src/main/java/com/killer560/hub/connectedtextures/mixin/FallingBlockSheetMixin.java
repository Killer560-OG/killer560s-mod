package com.killer560.hub.connectedtextures.mixin;

import com.killer560.hub.connectedtextures.FallingSheet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingBlockEntity.class)
public abstract class FallingBlockSheetMixin implements FallingSheet.Cache {

    @Unique
    private int killer560smod$mask;
    @Unique
    private int killer560smod$stamp;

    @Inject(method = "recreateFromPacket", at = @At("TAIL"), require = 0)
    private void killer560smod$sheetSpawn(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        FallingSheet.spawned((FallingBlockEntity) (Object) this);
    }

    @Override
    public int killer560smod$mask() {
        return killer560smod$mask;
    }

    @Override
    public int killer560smod$stamp() {
        return killer560smod$stamp;
    }

    @Override
    public void killer560smod$cache(int mask, int stamp) {
        killer560smod$mask = mask;
        killer560smod$stamp = stamp;
    }
}
