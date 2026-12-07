package com.killer560.hub.lightsdevice;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.LightsDeviceTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Lights Device: its feature, config reload, menu card and texts. */
public final class LightsDeviceModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        com.killer560.hub.leveraura.LeverAuraConfig.lightsMigration(LightsDeviceConfig::migrateFromLeverAura);
        LightsDeviceFeature.register();
        ctx.config(LightsDeviceConfig::load);
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ctx.card("Dungeons", LightsDeviceTab::new);
        }
        ctx.blurb("LightsDeviceTab", "F7 lights aura and trigger.");
        ctx.tooltip("lights device/lights aura", "Flicks the F7/M7 P3 S2 Lights device's six levers for you when they are in range, each at most once a run. Its own feature: Secret Aura and In Boss never touch these levers (cheat build only).");
        ctx.tooltip("lights device/pre-flick before s2", "Before S2 opens, flicks each unlit Lights lever once in range, so the device is lit when the section opens.");
        ctx.tooltip("lights device/finish when s2 opens", "After S1 is cleared, flicks an unlit Lights lever (the last one completes the device), or, with all six already lit, one lever to make the device register.");
        ctx.tooltip("lights device/aura range", "How far the Aura reaches, 2.1-4.5 blocks from your eyes to the edge of the lever. Checked again the moment each flick is sent.");
        ctx.tooltip("lights device/aura cooldown", "Least time between two Aura flicks, 50-1000 ms (50 ms is one a game tick). Each gap varies a little, the average is what you set; a lever must also be in range for one gap before its first flick.");
        ctx.tooltip("lights device/aura swing hand", "Plays your arm swing each time the Aura flicks a lever.");
        ctx.tooltip("lights device/chat feedback", "Posts a local chat line for every lever the Aura flicks.");
        ctx.tooltip("lights device/lights triggerbot", "Flicks only the Lights lever your crosshair is on, by the same device rules (unlit levers before S2, then the finishing or activating flick), never moves your camera (cheat build only).");
        ctx.tooltip("lights device/triggerbot delay", "How long your crosshair must stay on a lever before it is flicked, 0-500 ms. Flicks go out on the game tick, so it rounds up to whole 50 ms ticks.");
        ctx.tooltip("lights device/triggerbot cooldown", "The least time between two Triggerbot flicks, 0-2000 ms.");
        ctx.tooltip("lights device/triggerbot swing hand", "Plays your arm swing each time the Triggerbot flicks a lever.");
        ctx.tooltip("lights device", "Chooses which lights-device levers get flicked, and when (cheat build only).");
    }
}
