package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import com.killer560.hub.compat.McCompat;

/** "Disable text shadow" / "Container text shadow": forces the shadow flag of the {@code text(...)} funnel. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class ObjectHiderTextShadowMixin {

    // An @ModifyArg at NEW crashed boot (apply-time error that require = 0 cannot soften); modifying the dropShadow parameter at HEAD cannot.
    @ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
            at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private boolean killer560smod$objectHider$shadow(boolean shadow) {
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        boolean disable = cfg.isDisableTextShadow();
        boolean container = cfg.isContainerTextShadow();
        if (!disable && !container) return shadow;
        // "Container text shadow" forces shadow ON over inventory backgrounds while shadows are disabled elsewhere.
        if (container && McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?>) return true;
        return !disable && shadow;
    }
}
