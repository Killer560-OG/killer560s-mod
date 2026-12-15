package com.killer560.hub.terminals.mixin;

import com.killer560.hub.terminals.TerminalQolFeature;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hide Completion, title half: hooks {@code Hud.setTitle}/{@code setSubtitle}, the only callers being the title packet
 *  handlers, so no packet-level mixin is needed. Canceling only leaves a hidden title with no text; the fade timer
 *  ({@code setTimes}) is separate. P3 Status also rewrites the P3 progress titles here, after Hide Completion.
 *  <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 *  belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(Hud.class)
public abstract class TerminalQolTitleMixin {

    @Inject(method = "setTitle", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalCompletionTitle(Component title, CallbackInfo ci) {
        if (killer560smod$hide(title, false)) {
            ci.cancel();
        }
    }

    @Inject(method = "setSubtitle", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideTerminalCompletionSubtitle(Component subtitle, CallbackInfo ci) {
        if (killer560smod$hide(subtitle, true)) {
            ci.cancel();
        }
    }

    // Both run on the title packet's path (handleSetTitleText): a throw there disconnects him, so fail open.
    private static boolean killer560smod$hide(Component text, boolean subtitle) {
        try {
            return com.killer560.hub.util.Alerts.keepsTitle(text, subtitle) || TerminalQolFeature.shouldHideCompletionTitle(text)
                    || com.killer560.hub.modules.Modules.installed("p3status") && com.killer560.hub.p3status.P3StatusFeature.onTitle(text, subtitle);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
