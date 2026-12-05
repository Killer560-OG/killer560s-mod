package com.killer560.hub.screenshotcopy.mixin;

import com.killer560.hub.screenshotcopy.ScreenshotCopyFeature;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.Consumer;

/** Wraps the {@code onSave} callback vanilla hands to {@link Screenshot#grab}: it only runs once the PNG is fully encoded and written, the real completion signal
 *  (a fixed delay after the keypress did not reliably land after the GPU readback and encode). */
@Mixin(Screenshot.class)
public abstract class ScreenshotMixin {

    @ModifyVariable(method = "grab(Ljava/io/File;Lcom/mojang/blaze3d/pipeline/RenderTarget;Ljava/util/function/Consumer;)V",
            at = @At("HEAD"), argsOnly = true)
    private static Consumer<Component> killer560smod$wrapOnSave(Consumer<Component> onSave) {
        return saved -> {
            onSave.accept(ScreenshotCopyFeature.withEdit(saved));
            ScreenshotCopyFeature.onVanillaScreenshotSaved();
        };
    }
}
