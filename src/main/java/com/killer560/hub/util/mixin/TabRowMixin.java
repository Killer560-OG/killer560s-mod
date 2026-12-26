package com.killer560.hub.util.mixin;

import com.killer560.hub.util.TabText;
import net.minecraft.client.multiplayer.PlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every tab list row the server changes goes through this setter, so readers can wait for one ({@link TabText.Watch}). */
@Mixin(PlayerInfo.class)
public abstract class TabRowMixin {

    @Inject(method = "setTabListDisplayName", at = @At("TAIL"), require = 0)
    private void killer560smod$tabText$rowSet(CallbackInfo ci) {
        TabText.rowSet();
    }
}
