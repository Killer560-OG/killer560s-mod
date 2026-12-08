package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble: the sign editor's lines, sent back on close, are resolved as a vanilla en_us client would. */
@Mixin(AbstractSignEditScreen.class)
public abstract class FingerprintReadbackMixin {

    @WrapOperation(method = "<init>*",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;getString()Ljava/lang/String;"))
    private String killer560smod$signLine(Component line, Operation<String> original) {
        return Fingerprint.active() ? Fingerprint.readback(line) : original.call(line);
    }

    /** 26.2 reads the lines through a stream and Component::getString, which has no call to wrap; the lambda's Component is swapped instead. */
    @ModifyReturnValue(method = "lambda$new$0(ZI)Lnet/minecraft/network/chat/Component;", at = @At("RETURN"), require = 0)
    private Component killer560smod$signLine262(Component line) {
        return Fingerprint.active() ? Component.literal(Fingerprint.readback(line)) : line;
    }
}
