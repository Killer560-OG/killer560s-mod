package com.killer560.hub.interop;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.bridge.BridgeConfig;
import com.killer560.hub.melody.MelodyHudConfig;
import com.killer560.hub.partydata.PartyDataConfig;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Information sharing/receiving is ON by default. A changed default only reaches players with no saved config, so
 * this switches saved-OFF settings ON exactly once, then records that it ran. Only settings whose OLD default was
 * OFF are touched (one that defaulted ON and is saved OFF was turned off on purpose). Afterwards a player's OFF stays.
 */
public final class SharingDefaults {

    private static final Logger LOGGER = ModLog.get("killer560smod-interop");
    static final String MARKER_FILE = "killer560smod-sharing-defaults-v1.json";
    private static final Path MARKER = ModPaths.config(MARKER_FILE);
    /** Second one-time step: Mod Chat on by default. */
    static final String MARKER_FILE_V2 = "killer560smod-sharing-defaults-v2.json";
    private static final Path MARKER_V2 = ModPaths.config(MARKER_FILE_V2);

    private SharingDefaults() {
    }

    public static void applyOnce() {
        applyV1();
        applyV2();
    }

    private static void applyV2() {
        if (Files.exists(MARKER_V2)) {
            return;
        }
        try {
            com.killer560.hub.modchat.ModChatConfig chat = com.killer560.hub.modchat.ModChatConfig.getInstance();
            chat.setEnabled(true);
            chat.save();
            Files.writeString(ModPaths.forWrite(MARKER_V2), "{\"applied\":\"2026-09-21\"}", StandardCharsets.UTF_8);
            LOGGER.info("[Interop] Mod Chat switched on once (new default)");
        } catch (Exception e) {
            LOGGER.warn("[Interop] Could not apply Mod Chat default: {}", e.toString());
        }
    }

    private static void applyV1() {
        if (Files.exists(MARKER)) {
            return;
        }
        try {
            InteropConfig interop = InteropConfig.getInstance();
            interop.setEnabled(true);
            interop.setLocalBridge(true);
            interop.save();

            PartyDataConfig data = PartyDataConfig.getInstance();
            data.setShareEnabled(true);
            data.save();

            BridgeConfig bridge = BridgeConfig.getInstance();
            bridge.setEnabled(true);
            bridge.setDevonian(true);
            bridge.setOdin(true);
            bridge.save();

            if (com.killer560.hub.modules.Modules.installed("melody")) {
                MelodyHudConfig melody = MelodyHudConfig.ensureLoaded();
                melody.setShareProgress(true);
                melody.save();
            }

            Files.writeString(ModPaths.forWrite(MARKER), "{\"applied\":\"2026-09-21\"}", StandardCharsets.UTF_8);
            LOGGER.info("[Interop] Sharing/receiving settings switched on once (new default)");
        } catch (Exception e) {
            // Leave the marker unwritten so the next launch tries again.
            LOGGER.warn("[Interop] Could not apply sharing defaults: {}", e.toString());
        }
    }
}
