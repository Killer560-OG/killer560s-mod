package com.killer560.hub.interop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which other Skyblock dungeon mods are installed in THIS Minecraft.
 * <p>
 * Feeds the Interop tab's status line and {@link LocalModBridge}, the only thing that depends on a mod being
 * installed here (the chat parser reads party messages whether or not we have the sender's mod).
 * The ids are the mods' real {@code fabric.mod.json} ids.
 */
public final class DetectedMods {

    public static final String NOAMM_ADDONS = "noammaddons";
    public static final String ODIN = "odin";
    public static final String SKYHANNI = "skyhanni";
    public static final String DEVONIAN = "devonian";
    public static final String QUOI = "quoi";
    public static final String SKYBLOCKER = "skyblocker";
    public static final String SECRET_ROUTES = "secretroutesmod";
    /** Noamm's "PackDisabler" mod, which removes Hypixel's custom skyblock texture pack. Not a dungeon-party mod
     *  (not in {@link #NAMES}/{@link #presentNames()}); used by
     *  {@link com.killer560.hub.itembrowser.SkyblockItemStackFactory}. */
    public static final String PACK_DISABLER = "packdisabler";

    private static final Map<String, String> NAMES = new LinkedHashMap<>();

    static {
        NAMES.put(NOAMM_ADDONS, "NoammAddons");
        NAMES.put(ODIN, "Odin");
        NAMES.put(SKYHANNI, "SkyHanni");
        NAMES.put(DEVONIAN, "Devonian");
        NAMES.put(QUOI, "QUOI");
        NAMES.put(SKYBLOCKER, "Skyblocker");
        NAMES.put(SECRET_ROUTES, "SecretRoutes");
    }

    // Resolved once - FabricLoader's mod set cannot change while the game is running.
    private static volatile List<String> present;

    private DetectedMods() {
    }

    public static boolean isLoaded(String modId) {
        try {
            return FabricLoader.getInstance().isModLoaded(modId);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Display names of the mods above that are installed here, in the order listed. */
    public static List<String> presentNames() {
        List<String> cached = present;
        if (cached != null) {
            return cached;
        }
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, String> entry : NAMES.entrySet()) {
            if (isLoaded(entry.getKey())) {
                found.add(entry.getValue());
            }
        }
        present = List.copyOf(found);
        return present;
    }

    /** "NoammAddons, Odin, SkyHanni" - or "none" for the ordinary case of a player with only this mod. */
    public static String describe() {
        List<String> names = presentNames();
        return names.isEmpty() ? "none" : String.join(", ", names);
    }

    /** True if a mod that strips Hypixel's resource pack is installed ({@link #PACK_DISABLER}): item icons should
     *  then use the vanilla look, since Hypixel's {@code item_model} override only renders with its pack loaded. */
    public static boolean isPackDisablerActive() {
        return isLoaded(PACK_DISABLER);
    }

    /** True when Devonian's party finder overview is on: it rewrites every party head's per-member lore line into its own overview
     *  text each tick, so {@code PartyFinderParser.USER_ROLE} never matches (see {@link ModConflictWarnings}).
     *  {@link com.killer560.hub.partyfinder.PartyFinderOverlay} flags it and skips requesting stats it cannot attach. */
    public static boolean isDevonianPartyFinderOverviewOn() {
        if (!isLoaded(DEVONIAN)) {
            return false;
        }
        JsonObject root = readJson(FabricLoader.getInstance().getConfigDir().resolve("devonianConfig.json"));
        return bool(child(root, "config"), "partyFinderOverview");
    }

    private static JsonObject readJson(Path path) {
        try {
            if (!Files.exists(path)) {
                return null;
            }
            JsonElement e = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonObject child(JsonObject obj, String key) {
        return obj == null || !obj.has(key) || !obj.get(key).isJsonObject() ? null : obj.getAsJsonObject(key);
    }

    private static boolean bool(JsonObject obj, String key) {
        try {
            return obj != null && obj.has(key) && obj.get(key).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
