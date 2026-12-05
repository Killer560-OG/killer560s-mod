package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalSolverFeature;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Refreshes {@link TerminalSolverFeature#refreshState()} at the HEAD of {@code Screen.extractRenderStateWithTooltipAndSubtitles}:
 *  it is final, nothing cancels it, and it runs before any background hook, on every screen kind, every frame. Refreshing
 *  from {@code ContainerScreen.extractBackground} instead missed non-chest screens (a Dispenser left a stale
 *  {@code currentType}) and stopped working whenever another feature (Inventory Theme) canceled that method. */
@Mixin(Screen.class)
public abstract class TerminalSolverStateRefreshMixin {

    @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"))
    private void killer560smod$refreshTerminalStateEverywhere(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        TerminalSolverFeature.refreshState();
    }
}
