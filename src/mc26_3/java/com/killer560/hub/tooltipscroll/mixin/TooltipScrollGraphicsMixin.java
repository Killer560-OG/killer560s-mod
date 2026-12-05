package com.killer560.hub.tooltipscroll.mixin;

import com.killer560.hub.tooltipscroll.TooltipScrollFeature;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fStack;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

/** Translates the ENTIRE tooltip render up by the current scroll offset, so the box and every line move as one block.
 *  {@code tooltip(...)} is the one place every tooltip is drawn, and it pushes/pops the pose itself, so translating the
 *  stack from outside the call works. {@code @WrapMethod} keeps the push and its pop in one {@code try/finally} around
 *  the original call (a HEAD+RETURN pair would leave the pose stack unbalanced if vanilla threw). On failure the
 *  untranslated tooltip is drawn. 26.3 copy: the trailing {@code boolean} is passed through untouched. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class TooltipScrollGraphicsMixin {

    @WrapMethod(
            method = "tooltip(Lnet/minecraft/client/gui/Font;Ljava/util/List;IILnet/minecraft/client/gui/screens/inventory/tooltip/ClientTooltipPositioner;Lnet/minecraft/resources/Identifier;Z)V",
            require = 0
    )
    private void killer560smod$translateTooltip(Font font, List<ClientTooltipComponent> components, int x, int y,
                                                ClientTooltipPositioner positioner, Identifier style, boolean flag,
                                                Operation<Void> original) {
        GuiGraphicsExtractor self = (GuiGraphicsExtractor) (Object) this;
        int pixelOffset;
        try {
            pixelOffset = TooltipScrollFeature.pixelOffsetFor(self, font, components, x, y, positioner);
        } catch (Throwable ignored) {
            pixelOffset = 0;
        }
        int dx = TooltipScrollFeature.horizontalOffset();
        if (pixelOffset == 0 && dx == 0) {
            // Common case: no push/pop.
            original.call(font, components, x, y, positioner, style, flag);
            return;
        }
        Matrix3x2fStack pose = self.pose();
        pose.pushMatrix();
        try {
            pose.translate(dx, -pixelOffset);
            original.call(font, components, x, y, positioner, style, flag);
        } catch (Throwable ignored) {
            // A render exception must never take down the frame.
        } finally {
            pose.popMatrix();
        }
    }
}
