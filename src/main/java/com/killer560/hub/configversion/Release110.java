package com.killer560.hub.configversion;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Carries over what release 1.1.0 kept in a place the feature's own {@code load()} does not look, and what that release or "26.1.2
 * (final)", which came later under the same number, had on by default: they saved a feature's file only once something in its tab was
 * changed, so without one the player had it on. Works on the files, before any of them is loaded. Everything else they saved is read by
 * today's loaders as it is.
 */
final class Release110 {

    private Release110() {
    }

    static void carryOver() {
        keepOnInBoth();

        // The Emergency Cancel Key was one of the Experiments settings.
        int key = ConfigJson.getInt(ConfigJson.read(ModPaths.config("killer560smod-experiments.json")), "emergencyCancelKeyCode", KeyUtil.NONE);
        Path macroStop = ModPaths.config("killer560smod-macrostop.json");
        if (key != KeyUtil.NONE && !Files.exists(macroStop)) {
            JsonObject o = new JsonObject();
            o.addProperty("emergencyCancelKeyCode", key);
            ConfigJson.write(macroStop, o);
        }

        // Spotify's switch was on by default but posted nothing without a Last.fm account. It needs none now, so a player who never set one
        // up would suddenly post lyrics to party chat.
        Path spotify = ModPaths.config("spotify-lyrics-lastfm.json");
        JsonObject lyrics = ConfigJson.read(spotify);
        if (lyrics != null && lyrics.has("apiKey")
                && (ConfigJson.getString(lyrics, "apiKey", "").isBlank() || ConfigJson.getString(lyrics, "username", "").isBlank())) {
            lyrics.addProperty("enabled", false);
            ConfigJson.write(spotify, lyrics);
        }
    }

    /** For "26.1.2 (final)". Left at today's default: a switch inside a feature that was itself off. */
    static void carryOver2612() {
        keepOnInBoth();
        keepOn("killer560smod-auction.json", "ahEnabled", "bazaarEnabled");
        keepOn("killer560smod-commandkeybinds.json", "enabled"); // read as a file from before Custom Commands had a switch: turns that on too
        keepOn("killer560smod-croesus.json", "chestProfitEnabled", "loggerEnabled");
        keepOn("killer560smod-experiments.json", "profitTrackerEnabled");
        keepOn("killer560smod-legitgfs.json", "enabled");
        keepOn("killer560smod-objecthider.json", "objectHiderEnabled");
        keepOn("killer560smod-partyfinder-custom.json", "enabled");
        keepOn("killer560smod-posmsg.json", "enabled");
        keepOn("killer560smod-teammelody.json", "shareProgress");
    }

    private static void keepOnInBoth() {
        keepOn("killer560smod-clicktranslate.json", "enabled");
        keepOn("killer560smod-emotes.json", "enabled");
        keepOn("killer560smod-experiments.json", "enabled");
        keepOn("killer560smod-gifplayer.json", "enabled", "audioEnabled");
        keepOn("killer560smod-rngmeter.json", "enabled");
        keepOn("killer560smod-storageoverlay.json", "enabled");
        // DVD had no switch for the whole feature at first: its boxes were simply drawn.
        if (Files.exists(ModPaths.config("killer560smod-dvd.json"))) {
            keepOn("killer560smod-dvd-master.json", "dvdEnabled");
        }
    }

    /** Turns {@code keys} on where the feature's file does not say, as the release read it; its other settings stay at today's defaults. */
    private static void keepOn(String name, String... keys) {
        Path file = ModPaths.config(name);
        JsonObject saved = ConfigJson.read(file);
        JsonObject o = saved == null ? new JsonObject() : saved;
        boolean added = false;
        for (String key : keys) {
            if (!o.has(key)) {
                o.addProperty(key, true);
                added = true;
            }
        }
        if (added) {
            ConfigJson.write(file, o);
        }
    }
}
