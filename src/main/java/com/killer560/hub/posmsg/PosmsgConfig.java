package com.killer560.hub.posmsg;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Persisted list of {@link PosmsgEntry} waypoints, the master enable and the seeded built-in room presets (Simon Says, EE2, EE3, Outcore, Recore, Necron's Platform, P5, Mage Leap). Unknown keys from older configs are ignored. */
public final class PosmsgConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-posmsg.json");
    /** The entries: content shared by every profile (ProfileData.SHARED_NAMES); the switch stays per profile. */
    private static final Path ENTRIES_PATH = ModPaths.config("killer560smod-posmsg-entries.json");
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-posmsg");

    private static PosmsgConfig instance;

    private boolean enabled = false;
    /** One-time marker for the "Recore ring off" migration below. */
    private boolean recoreRadiusMigrated = false;
    private final List<PosmsgEntry> entries = new ArrayList<>();

    private PosmsgConfig() {
    }

    public static PosmsgConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** Loads, then tells FeatureBits a gated setting may have changed (profile apply reloads every config). */
    public static void load() {
        load0();
        com.killer560.hub.util.FeatureBits.changed();
    }

    private static void load0() {
        PosmsgConfig cfg = new PosmsgConfig();
        JsonObject root = ConfigJson.read(CONFIG_PATH);
        JsonObject list = ConfigJson.read(ENTRIES_PATH);
        // A file that is there but could not be read skips the auto-save below: it stays on disk instead of being overwritten with defaults.
        boolean unread = root == null && Files.exists(CONFIG_PATH) || list == null && Files.exists(ENTRIES_PATH);
        if (root != null) {
            cfg.enabled = ConfigJson.getBool(root, "enabled", false);
        }
        if (list != null) {
            cfg.recoreRadiusMigrated = ConfigJson.getBool(list, "recoreRadiusMigrated", false);
            readEntries(cfg.entries, list, ENTRIES_PATH);
        } else if (!unread) {
            // First load with the shared list: the per-profile file's list, then every profile's copy folded in.
            if (root != null) {
                cfg.recoreRadiusMigrated = ConfigJson.getBool(root, "recoreRadiusMigrated", false);
                readEntries(cfg.entries, root, CONFIG_PATH);
            }
            foldProfiles(cfg.entries);
        }
        cfg.migrateLegacyEntries();
        cfg.seedMissingPresets();
        cfg.fillBlankPresetMessages();
        instance = cfg;
        if (!unread) {
            instance.save();
        }
    }

    private static void readEntries(List<PosmsgEntry> into, JsonObject root, Path file) {
        JsonArray array = ConfigJson.getArray(root, "entries");
        if (array == null) return;
        for (var el : array) {
            try {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                PosmsgEntry e = new PosmsgEntry();
                e.id = ConfigJson.getString(obj, "id", e.id);
                e.name = ConfigJson.getString(obj, "name", e.name);
                e.message = ConfigJson.getString(obj, "message", "");
                e.enabled = ConfigJson.getBool(obj, "enabled", false);
                e.x = ConfigJson.getDouble(obj, "x", 0);
                e.y = ConfigJson.getDouble(obj, "y", 0);
                e.z = ConfigJson.getDouble(obj, "z", 0);
                // Deliberately not clamped to the slider's 1-10 range: "posmsg add" accepts any radius.
                e.radius = ConfigJson.getDouble(obj, "radius", 3.0);
                e.configured = ConfigJson.getBool(obj, "configured", false);
                e.showRadius = ConfigJson.getBool(obj, "showRadius", true);
                e.thickness = ConfigJson.getDouble(obj, "thickness", 2.0);
                e.colorHex = ConfigJson.getString(obj, "colorHex", e.colorHex);
                e.onceOnlyPerRun = ConfigJson.getBool(obj, "onceOnlyPerRun", false);
                e.builtin = ConfigJson.getBool(obj, "builtin", false);
                e.textScale = PosmsgEntry.clampTextScale(ConfigJson.getDouble(obj, "textScale", 1.0));
                e.textHeightOffset = PosmsgEntry.clampTextHeight(ConfigJson.getDouble(obj, "textHeightOffset", 0.0));
                into.add(e);
            } catch (Exception ignored) {
                // Skip just this malformed waypoint; the rest of the list still loads.
                ConfigJson.backupBroken(file);
            }
        }
    }

    /** Adds every entry a profile's copy holds that the list lacks (same id, same built-in preset or same name, message
     *  and spot count as present); what is already in the list wins. */
    private static void foldProfiles(List<PosmsgEntry> into) {
        Path profiles = ModPaths.config("killer560smod-profiles");
        if (!Files.isDirectory(profiles)) return;
        List<Path> dirs = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(profiles, Files::isDirectory)) {
            stream.forEach(dirs::add);
        } catch (Exception e) {
            LOGGER.warn("[Posmsg] could not list profiles for the shared list: {}", e.toString());
            return;
        }
        dirs.sort(null);
        for (Path dir : dirs) {
            Path f = dir.resolve(CONFIG_PATH.getFileName().toString());
            if (!Files.isRegularFile(f)) continue;
            List<PosmsgEntry> theirs = new ArrayList<>();
            try {
                readEntries(theirs, JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject(), f);
            } catch (Exception e) {
                LOGGER.warn("[Posmsg] could not read the profile copy {}: {}", f, e.toString());
                continue;
            }
            int added = 0;
            for (PosmsgEntry e : theirs) {
                boolean known = into.stream().anyMatch(o -> o.id.equals(e.id)
                        || e.builtin && o.builtin && java.util.Objects.equals(o.name, e.name)
                        || java.util.Objects.equals(o.name, e.name) && java.util.Objects.equals(o.message, e.message)
                        && o.x == e.x && o.y == e.y && o.z == e.z);
                if (!known) {
                    into.add(e);
                    added++;
                }
            }
            if (added > 0) {
                LOGGER.info("[Posmsg] shared list: added {} position message(s) only profile \"{}\" had", added, dir.getFileName());
            }
        }
    }

    /** One shipped preset: its list label, the exact line typed into party chat, and the boss-arena coordinates and trigger radius. */
    private record Preset(String name, String message, double x, double y, double z, double radius) {
    }

    /** The built-in presets, in list order. Simon Says' X/Z is an un-snapped standing position, kept as is. */
    private static final Map<String, Preset> PRESETS = new LinkedHashMap<>();

    static {
        put(new Preset("Simon Says", "at ss", 107.86779359798764, 120.0, 93.91732371769773, 3.0));
        // The high one up by the lever device.
        put(new Preset("EE2 (High - Lever Device)", "at ee2", 60.5, 132.0, 139.0, 3.0));
        put(new Preset("EE3 (Low)", "at ee3", 2.5, 109.0, 105.5, 3.0));
        put(new Preset("Outcore", "at outcore", 54.5, 115.0, 50.5, 1.5));
        put(new Preset("Recore", "at recore", 54.5, 115.0, 58.5, 4.0));
        put(new Preset("Necron's Platform", "at necron's platform", 54.5, 65.0, 76.5, 8.0));
        put(new Preset("P5", "at p5", 54.5, 5.0, 76.5, 3.0));
        put(new Preset("Mage Leap", "at mage leap", 80.127, 6.0, 99.343, 3.0));
    }

    private static void put(Preset p) { PRESETS.put(p.name(), p); }

    /** Old preset name -&gt; new name; an old config keeps its coordinates, color, radius and state under the new label. */
    private static final Map<String, String> RENAMED_PRESETS = Map.of(
            "Outpour", "Outcore",
            "Recor", "Recore");

    /** Old default message -&gt; new default message, applied only when the player never customized it. */
    private static final Map<String, String> RENAMED_MESSAGES = Map.of(
            "at outpour", "at outcore",
            "at recor", "at recore");

    /** Preset names that no longer exist and are dropped on load (only the {@code builtin} copy). "Mel" moved to the Terminal Solver. */
    private static final Set<String> REMOVED_PRESETS = Set.of("Mel");

    /** Applies the rename/removal to an older config. Idempotent. */
    private void migrateLegacyEntries() {
        entries.removeIf(e -> e.builtin && REMOVED_PRESETS.contains(e.name));
        Set<String> presentNames = new HashSet<>();
        for (PosmsgEntry e : entries) {
            if (e.builtin) {
                presentNames.add(e.name);
            }
        }
        for (PosmsgEntry e : entries) {
            if (!e.builtin) continue;
            String newName = RENAMED_PRESETS.get(e.name);
            if (newName == null) continue;
            if (presentNames.contains(newName)) {
                // Both old and new rows exist: the new one wins and the old one is removed.
                e.name = null;
                continue;
            }
            e.name = newName;
            presentNames.add(newName);
            String migratedMessage = e.message == null ? null
                    : RENAMED_MESSAGES.get(e.message.trim().toLowerCase(java.util.Locale.ROOT));
            if (migratedMessage != null) {
                e.message = migratedMessage;
            }
        }
        entries.removeIf(e -> e.name == null);

        // Recore shows no ring, only its chat message; guarded by a persisted flag so a player who switches the ring back on keeps it.
        if (!recoreRadiusMigrated) {
            for (PosmsgEntry e : entries) {
                if (e.builtin && "Recore".equals(e.name)) {
                    e.showRadius = false;
                }
            }
            recoreRadiusMigrated = true;
        }
    }

    /** Adds any shipped preset missing by name and gives an already-present one the shipped coordinates if never set ({@code configured=false}); a preset the player positioned, recolored or renamed is never touched. */
    private void seedMissingPresets() {
        Map<String, PosmsgEntry> byName = new LinkedHashMap<>();
        for (PosmsgEntry e : entries) {
            if (e.builtin) {
                byName.putIfAbsent(e.name, e);
            }
        }
        int insertAt = 0;
        for (Preset preset : PRESETS.values()) {
            PosmsgEntry existing = byName.get(preset.name());
            if (existing == null) {
                PosmsgEntry e = new PosmsgEntry();
                e.name = preset.name();
                e.message = preset.message();
                e.builtin = true;
                applyPresetPosition(e, preset);
                if (preset.name().equals("Recore")) {
                    e.showRadius = false;
                }
                // Presets stay at the top, in shipped order.
                entries.add(Math.min(insertAt, entries.size()), e);
                byName.put(e.name, e);
            } else if (!existing.configured) {
                // Seeded earlier as x=y=z=0 placeholders; hand over the real coordinates only when nothing was ever set.
                applyPresetPosition(existing, preset);
            }
            insertAt++;
        }
    }

    private static void applyPresetPosition(PosmsgEntry e, Preset preset) {
        e.x = preset.x();
        e.y = preset.y();
        e.z = preset.z();
        e.radius = preset.radius();
        e.configured = true;
    }

    /** Presets seeded before the message field existed have a blank message; fill those in once. */
    private void fillBlankPresetMessages() {
        for (PosmsgEntry e : entries) {
            if (e.builtin && (e.message == null || e.message.isBlank())) {
                Preset preset = PRESETS.get(e.name);
                if (preset != null) {
                    e.message = preset.message();
                }
            }
        }
    }

    public void save() {
        JsonObject root = new JsonObject();
        root.addProperty("enabled", enabled);
        // Still written for builds that latch on it; this build seeds by name.
        root.addProperty("presetsSeeded", true);
        ConfigJson.write(CONFIG_PATH, root);
        JsonObject list = new JsonObject();
        list.addProperty("recoreRadiusMigrated", recoreRadiusMigrated);
        JsonArray array = new JsonArray();
        for (PosmsgEntry e : entries) {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", e.id);
            obj.addProperty("name", e.name);
            obj.addProperty("message", e.message == null ? "" : e.message);
            obj.addProperty("enabled", e.enabled);
            obj.addProperty("x", e.x);
            obj.addProperty("y", e.y);
            obj.addProperty("z", e.z);
            obj.addProperty("radius", e.radius);
            obj.addProperty("configured", e.configured);
            obj.addProperty("showRadius", e.showRadius);
            obj.addProperty("thickness", e.thickness);
            obj.addProperty("colorHex", e.colorHex);
            obj.addProperty("onceOnlyPerRun", e.onceOnlyPerRun);
            obj.addProperty("builtin", e.builtin);
            obj.addProperty("textScale", e.textScale);
            obj.addProperty("textHeightOffset", e.textHeightOffset);
            array.add(obj);
        }
        list.add("entries", array);
        ConfigJson.write(ENTRIES_PATH, list);
    }

    /** Master switch AND the Skyblock gate. The GUI's button text must use {@link #isEnabledRaw()} instead. */
    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** The stored master switch, ignoring the Skyblock gate. */
    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled; com.killer560.hub.util.FeatureBits.changed();
    }

    public List<PosmsgEntry> entries() { return entries; }

    public PosmsgEntry addNew() {
        PosmsgEntry e = new PosmsgEntry();
        e.name = "Waypoint " + (entries.size() + 1);
        e.message = "";
        entries.add(e);
        save();
        return e;
    }

    public void remove(String id) {
        entries.removeIf(e -> e.id.equals(id));
        save();
    }

    /** Looks a waypoint up by its list label, or by the message it sends. */
    public PosmsgEntry byName(String name) {
        for (PosmsgEntry e : entries) {
            if (e.name.equalsIgnoreCase(name)) return e;
        }
        for (PosmsgEntry e : entries) {
            if (e.sendText().equalsIgnoreCase(name)) return e;
        }
        return null;
    }
}
