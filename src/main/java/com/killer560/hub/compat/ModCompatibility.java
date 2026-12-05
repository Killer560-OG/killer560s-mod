package com.killer560.hub.compat;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.util.Locale;

/** Backstop for fabric.mod.json's "breaks" on Firmament: matches by id or display name containing "firmament" (in case a release changes its id) and hard-crashes if found. */
public final class ModCompatibility {

    private static final String OWN_MOD_ID = "killer560smod";

    private ModCompatibility() {
    }

    public static void refuseIfFirmamentPresent() {
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            String id = mod.getMetadata().getId();
            if (OWN_MOD_ID.equals(id)) {
                continue;
            }
            String name = mod.getMetadata().getName();
            if (containsFirmament(id) || containsFirmament(name)) {
                throw new IllegalStateException(
                        "Killer560's Mod refuses to run alongside Firmament (found mod id: \"" + id
                                + "\"). Remove Firmament from your mods folder, then relaunch.");
            }
        }
    }

    private static boolean containsFirmament(String value) {
        return value != null && value.toLowerCase(Locale.ROOT).contains("firmament");
    }
}
