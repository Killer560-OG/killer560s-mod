package com.killer560.hub.perfprobe.mixin;

import com.killer560.hub.perfprobe.PerfProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Wraps each listener a mod class registers on any Fabric event in a {@link PerfProbe} timer (probe on only). */
@Mixin(targets = "net.fabricmc.fabric.impl.base.event.ArrayBackedEvent", remap = false)
public abstract class ArrayBackedEventProbeMixin {

    @Shadow(remap = false)
    private Object[] handlers;

    @ModifyVariable(method = "register(Lnet/minecraft/resources/Identifier;Ljava/lang/Object;)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, remap = false, require = 0)
    private Object killer560$perfProbe(Object listener) {
        return PerfProbe.wrapListener(handlers.getClass().getComponentType(), listener);
    }
}
