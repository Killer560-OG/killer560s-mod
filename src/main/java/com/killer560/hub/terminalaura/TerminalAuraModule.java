package com.killer560.hub.terminalaura;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.TerminalAuraTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.AutoHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;

/** Terminal Aura: its feature, AP3's Term Aura hook, config reload, menu card and texts. */
public final class TerminalAuraModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        AutoHooks.termAura = new AutoHooks.TermAura() {
            @Override
            public boolean clickedWithinMs(long ms) {
                return TerminalAuraFeature.clickedWithinMs(ms);
            }

            @Override
            public AutoHooks.TermTarget nearest(Minecraft client, Player player) {
                TerminalAuraFeature.Target t = TerminalAuraFeature.nearest(client, player, TerminalAuraConfig.getInstance().getRange());
                return t == null ? null : new AutoHooks.TermTarget(t.stand(), t.lookHits());
            }

            @Override
            public boolean turnToTerminal() {
                return TerminalAuraConfig.getInstance().isTurnToTerminal();
            }

            @Override
            public float[] aimAt(Player player, ArmorStand stand) {
                return TerminalAuraFeature.aimAt(player, stand);
            }

            @Override
            public boolean clickNow(Minecraft client, Player player, ArmorStand stand) {
                return TerminalAuraFeature.clickNow(client, player, stand, TerminalAuraConfig.getInstance().getRange());
            }
        };
        TerminalAuraFeature.register();
        ctx.config(TerminalAuraConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", TerminalAuraTab::new);
        }
        ctx.blurb("TerminalAuraTab", "Opens terminals in range.");
        ctx.tooltip("terminal aura", "Cheat build: opens any terminal in range during F7/M7 P3.");
        ctx.tooltip("terminal aura/range", "Cheat build: how close a terminal must be to be opened, 0.5 to 4.5 blocks from your eyes to the edge of its hitbox; red past 3.0, the furthest measured without a Reach flag.");
        ctx.tooltip("terminal aura/delay", "Cheat build: minimum time between two terminal opens, 0-2000 ms.");
        ctx.tooltip("terminal aura/turn to terminal", "Cheat build, on by default: turns your body (never your camera) to a terminal you are not looking at for the one tick it clicks.");
        ctx.tooltip("terminal aura/aura fov", "Cheat build: only terminals within this angle of where you look are opened, 10 to 360 degrees (Any).");
    }
}
