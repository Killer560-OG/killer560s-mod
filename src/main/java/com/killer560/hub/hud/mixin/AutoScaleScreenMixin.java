package com.killer560.hub.hud.mixin;

import com.killer560.hub.hud.AutoScale;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Auto Scale for the mod's own screens (see {@link AutoScale}), done once here instead of in thirty screens.
 * <p>
 * A screen scaled by {@code F} is laid out on a virtual canvas {@code F} times smaller than the real GUI area, drawn
 * with the pose scaled by {@code F}, and sees the mouse divided by {@code F} ({@link AutoScaleMouseMixin}). All three use
 * the factor stored when the screen was laid out, so a widget is clicked where it is drawn. Scissors go through the
 * pose, so clipped lists still clip in the right place.
 */
@Mixin(Screen.class)
public abstract class AutoScaleScreenMixin {

    @Unique
    private boolean killer560smod$autoScalePushed;

    @ModifyVariable(method = "init(II)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int killer560smod$autoScaleInitWidth(int width) {
        return AutoScale.layoutSize(width, AutoScale.layoutFactor((Screen) (Object) this));
    }

    @ModifyVariable(method = "init(II)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private int killer560smod$autoScaleInitHeight(int height) {
        return AutoScale.layoutSize(height, AutoScale.layoutFactor((Screen) (Object) this));
    }

    @ModifyVariable(method = "resize(II)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int killer560smod$autoScaleResizeWidth(int width) {
        return AutoScale.layoutSize(width, AutoScale.layoutFactor((Screen) (Object) this));
    }

    @ModifyVariable(method = "resize(II)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private int killer560smod$autoScaleResizeHeight(int height) {
        return AutoScale.layoutSize(height, AutoScale.layoutFactor((Screen) (Object) this));
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"))
    private void killer560smod$autoScaleBegin(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
                                             CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        killer560smod$autoScalePushed = false;
        // Not while a mouse button is held: a relayout mid-drag would rebuild the HUD Scale slider under the cursor. It
        // lays out on the first frame after release, except a mod-menu slider's own drag (ThemedSliderButton#liveDragKey),
        // which ModScreen hands to the rebuilt slider so HUD Scale resizes the menu live.
        boolean liveSlider = com.killer560.hub.gui.ThemedSliderButton.liveDragKey() != null && self.isDragging();
        if (AutoScale.needsRelayout(self) && (liveSlider || (!self.isDragging() && !killer560smod$leftMouseDown()))) {
            // Auto Scale was toggled or its factor moved while this screen was open: lay it out again before drawing.
            Window window = Minecraft.getInstance().getWindow();
            self.resize(window.getGuiScaledWidth(), window.getGuiScaledHeight());
        }
        float f = AutoScale.appliedFactor(self);
        if (f != 1.0f) {
            graphics.pose().pushMatrix();
            graphics.pose().scale(f, f);
            killer560smod$autoScalePushed = true;
        }
    }

    @Unique
    private static boolean killer560smod$leftMouseDown() {
        Window window = Minecraft.getInstance().getWindow();
        return window != null && com.killer560.hub.compat.McInput.isStoredButtonDown(window, com.killer560.hub.util.Keys.MOUSE_LEFT);
    }

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("RETURN"))
    private void killer560smod$autoScaleEnd(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick,
                                           CallbackInfo ci) {
        if (killer560smod$autoScalePushed) {
            killer560smod$autoScalePushed = false;
            graphics.pose().popMatrix();
        }
    }
}
