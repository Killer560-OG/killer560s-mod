package com.killer560.hub.rngmeter.mixin;

import com.killer560.hub.rngmeter.RngMeterOverlay;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the RNG Meter ranking in the container screen's own render pass (Fabric's afterExtract drew nothing) and
 * appends the profit line in {@code getTooltipFromContainerItem}, the method container slot hovers actually use
 * ({@code ItemStack.getTooltipLines} is not reached from them).
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin extends Screen {

    protected AbstractContainerScreenMixin(Component title) { super(title); }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void killer560smod$renderRngMeterOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                                       float partialTick, CallbackInfo ci) {
        RngMeterOverlay.onContainerScreenRender((AbstractContainerScreen<?>) (Object) this, graphics);
    }

    @Inject(method = "extractSlot(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/inventory/Slot;II)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/inventory/Slot;isFake()Z"), require = 0)
    private void killer560smod$drawBestRngSlot(GuiGraphicsExtractor graphics, net.minecraft.world.inventory.Slot slot,
                                               int mouseX, int mouseY, CallbackInfo ci) {
        RngMeterOverlay.drawBestSlot(graphics, (AbstractContainerScreen<?>) (Object) this, slot);
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void killer560smod$scrollRngMeterOverlay(double mouseX, double mouseY, double scrollX, double scrollY,
                                                        CallbackInfoReturnable<Boolean> cir) {
        if (!RngMeterOverlay.isRngTitle(this.getTitle())) return;
        if (RngMeterOverlay.handleScroll(mouseX, mouseY, scrollY)) {
            cir.setReturnValue(true);
        }
    }

    @ModifyReturnValue(method = "getTooltipFromContainerItem", at = @At("RETURN"))
    private List<Component> killer560smod$appendProfitLine(List<Component> lines, ItemStack stack) {
        try {
            if (!RngMeterOverlay.isRngTitle(this.getTitle())) return lines;
            if (!com.killer560.hub.rngmeter.RngMeterConfig.getInstance().isEnabled()) return lines;
            Long requiredScore = RngMeterOverlay.parseRequiredScore(lines.stream().map(Component::getString).toList());
            if (requiredScore == null) {
                return lines;
            }
            String name = RngMeterOverlay.cleanItemName(stack.getHoverName().getString());
            String line = RngMeterOverlay.buildProfitLine(name, requiredScore);
            if (line == null) {
                return lines;
            }
            // No log here: this runs every frame while hovered.
            List<Component> newLines = new ArrayList<>(lines);
            newLines.add(Component.literal(RngMeterOverlay.buildValueLine(name, requiredScore)));
            newLines.add(Component.literal(line));
            return newLines;
        } catch (Exception e) {
            RngMeterOverlay.logThrottled("Failed to append RNG meter tooltip line", e);
            return lines;
        }
    }
}
