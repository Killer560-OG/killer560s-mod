package com.killer560.hub.scoreboard.mixin;

import com.killer560.hub.playerstats.PlayerStatsFeature;
import com.killer560.hub.scoreboard.CustomScoreboardFeature;
import com.killer560.hub.scoreboard.ScoreboardData;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.Objective;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom Scoreboard hooks on {@link Hud}: {@code displayScoreboardSidebar} is canceled while the Custom Scoreboard
 * replaces the vanilla sidebar, and {@code setOverlayMessage} is the action bar text, read by the Dungeons event.
 *
 * <p>One copy per Minecraft version (a {@code @Mixin} target cannot come from the compat facade); a change to one
 * belongs in the other, since {@code defaultRequire: 0} makes a stale copy fail silently.
 */
@Mixin(Hud.class)
public abstract class CustomScoreboardGuiMixin implements CustomScoreboardFeature.VanillaSidebar {

    /** Draws vanilla's sidebar for the Bazaar screen; the private method itself. */
    @org.spongepowered.asm.mixin.gen.Invoker("displayScoreboardSidebar")
    @Override
    public abstract void killer560smod$drawSidebar(GuiGraphicsExtractor graphics, Objective objective);

    @Inject(method = "displayScoreboardSidebar(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/world/scores/Objective;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$hideVanillaSidebar(GuiGraphicsExtractor graphics, Objective objective, CallbackInfo ci) {
        if (CustomScoreboardFeature.shouldHideVanilla()) {
            ci.cancel();
        }
    }

    /** Reads the action bar for the scoreboard, then lets Stat Bars strip Hypixel's stat segments (not in a MODIFY_GAME
     *  listener, which would hand the modified line to every later reader). A stripped line is resent through this method
     *  with the re-entry guard up, so the overlay timer behaves normally and the scoreboard does not read it twice. */
    @Inject(method = "setOverlayMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void killer560smod$captureActionBar(Component message, boolean animateColor, CallbackInfo ci) {
        boolean bars = com.killer560.hub.modules.Modules.installed("playerstats");
        if (bars && PlayerStatsFeature.isResending()) {
            return;
        }
        if (bars) {
            PlayerStatsFeature.onActionBar(message);
        }
        if (CustomScoreboardFeature.isActive()) {
            ScoreboardData.onActionBar(message);
        }
        if (!bars) {
            return;
        }
        Component replacement = PlayerStatsFeature.actionBarReplacement(message);
        if (replacement == message) {
            return;
        }
        ci.cancel();
        if (replacement != null) {
            PlayerStatsFeature.resend(() -> ((Hud) (Object) this).setOverlayMessage(replacement, animateColor));
        }
    }
}
