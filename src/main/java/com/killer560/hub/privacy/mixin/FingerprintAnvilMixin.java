package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble: the anvil's name box (sent back as rename_item) and its "unchanged" test read the same vanilla text. */
@Mixin(AnvilScreen.class)
public abstract class FingerprintAnvilMixin {

    @WrapOperation(method = {"slotChanged", "onNameChanged"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;getString()Ljava/lang/String;"))
    private String killer560smod$name(Component name, Operation<String> original) {
        return Fingerprint.active() ? Fingerprint.readback(name) : original.call(name);
    }
}
