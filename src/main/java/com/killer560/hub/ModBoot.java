package com.killer560.hub;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.ModCompatibility;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.slf4j.Logger;

import java.util.List;

/**
 * The client entrypoint: core's own boot, then the features, then the modules. It names no feature class, so a jar
 * without the legacy module still loads it; {@link Killer560ModClient} holds the feature registrations and is only
 * touched when that module is in the jar.
 */
public final class ModBoot implements ClientModInitializer {

    private static final Logger LOGGER = ModLog.get("killer560smod");

    @Override
    public void onInitializeClient() {
        com.killer560.hub.util.BootTimer.begin();
        ModCompatibility.refuseIfFirmamentPresent();
        // Some Java builds abort the game when they hand idle memory back to the system.
        if (com.killer560.hub.crashreport.HeapShrinkGuard.apply()) {
            LOGGER.info("This Java can crash while shrinking its memory; that shrinking is now off");
        }
        // The shared record store's account, read once on the client thread so a record touched from another thread
        // still finds its account folder (SharedRecords.accountId).
        com.killer560.hub.shared.SharedRecords.accountId();

        // Before anything reads a setting: sweep every killer560smod-* file and folder out of the config root into
        // config/killer560/<category>/<feature>/, so the root is clean even for features not touched this session.
        com.killer560.hub.util.ModPaths.migrateAll();
        // Highlight render types (depth-writing, with OIT pipelines) must be registered before the renderer precompiles its list.
        com.killer560.hub.util.EspTypes.init();
        com.killer560.hub.util.EspDepthTestHook.register();
        // Copies setting changes into the active profile and imports zips dropped into the profile import folder.
        com.killer560.hub.profiles.ProfileManager.startBackgroundTasks();

        // The one startup line: which jar is actually running (a stale .jar.pending, or legit versus cheat, cannot
        // be told apart once installed), in the log the bug report zip collects.
        LOGGER.info("Killer560's Mod starting: {} variant, {} build",
                BuildVariant.CHEAT_FEATURES_ENABLED ? "cheat" : "legit",
                BuildVariant.DEV_TOOLS ? "dev" : "release");

        // util/ChatColors carries the 16 legacy color RGB values by hand, because 26.2 removed
        // ChatFormatting.getColor(). On the version that still has it, check the table against it and log loudly on a
        // mismatch. On 26.2 the check cannot run, so the log line says which version it spoke for.
        if (BuildVariant.DEV_TOOLS) {
            List<String> chatColorProblems = McCompat.verifyChatColors();
            if (!chatColorProblems.isEmpty()) {
                LOGGER.error("ChatColors disagrees with vanilla ChatFormatting in {} place(s): {}",
                        chatColorProblems.size(), String.join("; ", chatColorProblems));
            }
        }

        // THE ACTION GATE GOES FIRST. Every automated interaction runs on START_CLIENT_TICK, because one sent after
        // the tick's own movement packet is an order no vanilla client produces. The gate also observes on
        // START_CLIENT_TICK and rolls the per-tick want list, so an actor whose handler registered before it would
        // have its request wiped and priority yielding would stop working. Fabric runs handlers in registration
        // order, so it registers before any feature.
        com.killer560.hub.util.ScreenRestore.init();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ActionGate.onClientTick",
                com.killer560.hub.util.ActionGate::onClientTick));
        // Right after it: a camera lease nobody renewed gives the body back under the view.
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.criticalStart("ViewFreeze.startTick",
                com.killer560.hub.util.ViewFreeze::startTick));
        ClientTickEvents.START_CLIENT_TICK.register(com.killer560.hub.util.ChestWindows::tickAutomation);

        // Before anything reads a config: a setting whose meaning changed between builds has to be fixed
        // before a feature loads it, not after.
        com.killer560.hub.configversion.ConfigMigrations.run();
        // World render geometry: one draw call per render type per event (26.1.2; see McRender).
        com.killer560.hub.compat.McRender.registerBatching();
        com.killer560.hub.compat.McRender.registerTextWidths();
        if (Modules.installed("legacy")) {
            new Killer560ModClient().onInitializeClient();
        } else {
            // The feature set polls the Open Menu key in its own tick handler; without it core does.
            ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ModScreen.checkOpenKey",
                    com.killer560.hub.gui.ModScreen::checkOpenKey));
        }
        // Modules last: their registration order is Fabric's entrypoint order, after every feature (docs/MODULES.md).
        Modules.loadEntrypoints();
        com.killer560.hub.util.BootTimer.end();
    }
}
