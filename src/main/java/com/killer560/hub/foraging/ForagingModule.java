package com.killer560.hub.foraging;

import com.killer560.hub.gui.tab.ForagingTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.ForagingHooks;
import com.killer560.hub.util.RemoveFor20;

/** The Foraging category: Beacon alerts and tuner, Beeheemoth and Invisibug highlights, Agatha Contest, tree gifts, Tree Regen and Sweep. */
public final class ForagingModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        if (!RemoveFor20.ACTIVE) {
            return;
        }
        ForagingHooks.gifts = new ForagingHooks.GiftFilter() {
            @Override
            public int verdict(String plain, long now) {
                if (!TreeGiftHider.CFG.isEnabledRaw()) {
                    return 0;
                }
                TreeGiftHider.Verdict v = TreeGiftHider.next(plain, now);
                return v == TreeGiftHider.Verdict.SHOW ? 0 : v == TreeGiftHider.Verdict.HIDE_AND_RETRACT ? 2 : 1;
            }

            @Override
            public boolean separator(String plain) {
                return TreeGiftHider.isSeparator(plain);
            }
        };
        ForagingHooks.invisibugParticle = p -> InvisibugHighlight.onParticlePacket(p);
        ForagingHooks.beaconSound = p -> BeaconTuner.onSoundPacket(p);
        ForagingTab.cards().forEach(c -> ctx.card("Foraging", c));
        InvisibugHighlight.register();
        BeaconReadyAlert.register();
        BeaconTuner.register();
        BeeheemothHighlight.register();
        AgathaContest.register();
        TreeRegen.register();
        SweepOverlay.register();
    }
}
