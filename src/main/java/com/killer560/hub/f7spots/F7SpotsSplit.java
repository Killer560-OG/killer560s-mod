package com.killer560.hub.f7spots;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.MenuConfig;
import com.killer560.hub.gui.ModuleKeybinds;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Carries the old F7 Spots card ({@code killer560smod-f7spots.json}) over to the three cards that replaced it, once. The old file
 * stays with a {@code split} mark, so resetting a card gives defaults and a profile without the mark carries over when it is
 * applied; a new file that exists is never written over.
 */
final class F7SpotsSplit {

    private static final Path OLD = ModPaths.config("killer560smod-f7spots.json");
    private static final Path WALK_BACKUP = ModPaths.config("killer560smod-f7spots-walk-backup.json");
    private static final String OLD_CARD = "F7SpotsTab";
    private static final String DRAGON_CARD = "LastBreathHelperTab";
    private static final String WITHER_CARD = "WitherAimSpotsTab";
    private static final String STANDING_CARD = "StandingSpotsTab";
    /** The dragon arena is below this height, every wither above it. */
    private static final double DRAGON_ARENA_TOP = 45;

    private F7SpotsSplit() {
    }

    /** First thing in each card's config load. */
    static void run() {
        JsonObject old = ConfigJson.read(OLD);
        if (old != null && !ConfigJson.getBool(old, "split", false)) {
            split(old);
            old.addProperty("split", true);
            ConfigJson.write(OLD, old);
        }
        moveFavorite();
        moveToggleKey();
    }

    private static void split(JsonObject old) {
        // A file older than the per-part switches, saved with the whole feature off.
        boolean allOff = !ConfigJson.getBool(old, "f7SpotsEnabled", true);
        boolean aim = !allOff && ConfigJson.getBool(old, "aimSpots", false);
        boolean everywhere = ConfigJson.getBool(old, "aimAllSituations", false);
        JsonArray dragonSpots = new JsonArray();
        JsonArray witherSpots = new JsonArray();
        boolean ofOneDragon = false;
        for (JsonElement e : list(old, "aimSpotList")) {
            if (e.isJsonObject()) {
                AimSituation s = AimSituation.parse(ConfigJson.getString(e.getAsJsonObject(), "situation", ""));
                ofOneDragon |= s.dragon() != null;
                boolean low = ConfigJson.getDouble(e.getAsJsonObject(), "y", DRAGON_ARENA_TOP + 1) <= DRAGON_ARENA_TOP;
                (s.dragon() != null || s == AimSituation.ANY && low ? dragonSpots : witherSpots).add(e);
            }
        }

        JsonObject dragon = part(old, aim, dragonSpots, "aimLabels", "showNames", "aimDistance", "showDistance", "aimAllClasses",
                "allClasses", "aimArrowStack", "arrowStack", "aimSize", "markerSize", "aimColor", "spotColor");
        // The old card showed all five dragons at once: whoever used it keeps seeing them.
        dragon.addProperty("everyDragon", aim || everywhere || ofOneDragon);
        write(LastBreathHelperConfig.CONFIG_PATH, dragon);

        JsonObject wither = part(old, aim, witherSpots, "aimLabels", "showNames", "aimDistance", "showDistance", "aimAllClasses",
                "allClasses", "aimM7Only", "m7Only", "aimI4InF7", "i4InF7", "walkFitShape", "fitShape", "aimSize", "markerSize",
                "walkColor", "standColor", "aimColor", "aimColor", "stormBow", "stormBow", "stormBowTerminator",
                "stormBowTerminator", "stormBowWalk", "stormBowWalk", "stormBowReleaseTicks", "stormBowReleaseTicks",
                "stormBowWalkTicks", "stormBowWalkTicks");
        wither.addProperty("currentPhaseOnly", !everywhere);
        write(WitherAimSpotsConfig.CONFIG_PATH, wither);

        write(StandingSpotsConfig.CONFIG_PATH, part(old, !allOff && ConfigJson.getBool(old, "walkWaypoints", false), walkList(old),
                "walkLabels", "showNames", "walkDistance", "showDistance", "walkCurrentPhaseOnly", "currentPhaseOnly",
                "walkFitShape", "fitShape", "walkColor", "color"));
        ModLog.get("killer560smod-f7spots").info("[F7Spots] old card carried over: aim spots {}, {} dragon and {} wither spots",
                aim, dragonSpots.size(), witherSpots.size());
    }

    /** One new card's file: its switch, its spots and the old keys it takes over ({@code oldAndNew}: old name, new name, ...). */
    private static JsonObject part(JsonObject old, boolean on, JsonArray spots, String... oldAndNew) {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", on);
        for (int i = 0; i < oldAndNew.length; i += 2) {
            if (old.has(oldAndNew[i])) {
                o.add(oldAndNew[i + 1], old.get(oldAndNew[i]));
            }
        }
        o.add("spots", spots);
        return o;
    }

    private static void write(Path file, JsonObject o) {
        if (!Files.exists(file)) {
            ConfigJson.write(file, o);
        }
    }

    private static JsonArray list(JsonObject o, String key) {
        JsonArray a = ConfigJson.getArray(o, key);
        return a == null ? new JsonArray() : a;
    }

    /** The saved walk-to list. One from before the built-in spot (no walkListVersion) goes to a backup file instead. */
    private static JsonArray walkList(JsonObject old) {
        JsonArray walk = list(old, "walkWaypointList");
        if (walk.isEmpty() || ConfigJson.getInt(old, "walkListVersion", 0) >= 1) {
            return walk;
        }
        JsonObject backup = ConfigJson.read(WALK_BACKUP);
        backup = backup == null ? new JsonObject() : backup;
        JsonArray kept = list(backup, "walkWaypointList");
        kept.addAll(walk);
        backup.add("walkWaypointList", kept);
        ConfigJson.write(WALK_BACKUP, backup);
        return new JsonArray();
    }

    private static void moveFavorite() {
        MenuConfig menu = MenuConfig.getInstance();
        List<String> ids = menu.getFavourites();
        int at = ids.indexOf(OLD_CARD);
        if (at >= 0) {
            ids.remove(at);
            ids.addAll(at, List.of(DRAGON_CARD, WITHER_CARD, STANDING_CARD));
            menu.setFavourites(ids);
            menu.save();
        }
    }

    /** The old toggle key goes to every new card that is on, so one press still turns them all off and on; with none on, to
     *  Standing Spots (the switch it turned on then). */
    private static void moveToggleKey() {
        int key = ModuleKeybinds.get(OLD_CARD);
        if (key == KeyUtil.NONE) {
            return;
        }
        List<String> on = new ArrayList<>();
        if (isOn(LastBreathHelperConfig.CONFIG_PATH, "enabled")) {
            on.add(DRAGON_CARD);
        }
        if (isOn(WitherAimSpotsConfig.CONFIG_PATH, "enabled")
                || BuildVariant.CHEAT_FEATURES_ENABLED && isOn(WitherAimSpotsConfig.CONFIG_PATH, "stormBow")) {
            on.add(WITHER_CARD);
        }
        if (on.isEmpty() || isOn(StandingSpotsConfig.CONFIG_PATH, "enabled")) {
            on.add(STANDING_CARD);
        }
        for (String card : on) {
            if (ModuleKeybinds.get(card) == KeyUtil.NONE) {
                ModuleKeybinds.set(card, key);
            }
        }
        ModuleKeybinds.set(OLD_CARD, KeyUtil.NONE);
    }

    private static boolean isOn(Path file, String key) {
        JsonObject o = ConfigJson.read(file);
        return o != null && ConfigJson.getBool(o, key, false);
    }
}
