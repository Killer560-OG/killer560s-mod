package com.killer560.hub.killswitch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.Ed25519Check;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The signed block list: one line of signature, then the JSON it signs. An entry can only name something to keep off; no
 * field can turn anything on or carry a value.
 */
record BlockList(long number, List<Entry> entries) {

    static final int MAX_BYTES = 64 * 1024;
    /** In the signed text only, so a signed release never passes as a list, nor a list as a release. */
    private static final String PREFIX = "killer560smod-blocklist-v1\n";
    /** The release signing key (AutoUpdater.RELEASE_PUBLIC_KEY). */
    private static final String PUBLIC_KEY = "MCowBQYDK2VwAyEA4D5fu1i1A1xOK5ZkFGNP4GnRsIlncUa910EeYb5C1xQ=";
    private static final String TEST_KEY_PROPERTY = "killer560.blocklist.testPubKey";
    private static final Set<String> FIELDS = Set.of("id", "feature", "setting", "from", "to", "minecraft", "variants",
            "builds", "reason", "emergency");

    /** What is running: commit time in seconds, Minecraft version, cheat or legit, release or dev. */
    record Build(long time, String minecraft, String variant, String channel) {
    }

    /**
     * {@code feature} is a menu card's class name, or "*" for every feature; {@code setting} one on/off row in it, null for
     * the whole feature. {@code from} and {@code to} are commit times, both included, 0 for open; {@code to} set means a
     * later version is fixed.
     */
    record Entry(String id, String feature, String setting, long from, long to, List<String> minecraft, List<String> variants,
                 List<String> builds, String reason, boolean emergency) {

        boolean applies(Build b) {
            boolean dated = from > 0 || to > 0;
            return builds.contains(b.channel()) && (minecraft.isEmpty() || minecraft.contains(b.minecraft()))
                    && (variants.isEmpty() || variants.contains(b.variant()))
                    && (!dated || b.time() > 0 && b.time() >= from && (to == 0 || b.time() <= to));
        }

        String text() {
            return "Blocked by the mod's safety list: " + reason + (to > 0 ? " Update the mod to use it again." : "");
        }
    }

    /** The list in {@code file}, or null when it is not one signed with the release key. Never throws. */
    static BlockList read(byte[] file) {
        try {
            String all = new String(file, StandardCharsets.UTF_8);
            int nl = all.indexOf('\n');
            if (file.length > MAX_BYTES || nl < 0 || !Ed25519Check.verify(PUBLIC_KEY, TEST_KEY_PROPERTY,
                    (PREFIX + all.substring(nl + 1)).getBytes(StandardCharsets.UTF_8), all.substring(0, nl))) {
                return null;
            }
            JsonObject o = JsonParser.parseString(all.substring(nl + 1)).getAsJsonObject();
            List<Entry> entries = new ArrayList<>();
            for (JsonElement el : o.getAsJsonArray("entries")) {
                Entry e = entry(el);
                if (e != null) {
                    entries.add(e);
                }
            }
            return new BlockList(o.get("number").getAsLong(), List.copyOf(entries));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Entry entry(JsonElement el) {
        if (!(el instanceof JsonObject o)) {
            return null;
        }
        for (String k : o.keySet()) {
            if (!FIELDS.contains(k)) {
                KillSwitch.LOGGER.warn("[BlockList] unknown field {} ignored", k);
            }
        }
        String id = ConfigJson.getString(o, "id", "");
        String feature = ConfigJson.getString(o, "feature", "");
        String reason = ConfigJson.getString(o, "reason", "");
        if (id.isBlank() || feature.isBlank() || reason.isBlank()) {
            KillSwitch.LOGGER.warn("[BlockList] entry without id, feature or reason ignored");
            return null;
        }
        List<String> builds = strings(o, "builds");
        return new Entry(id, feature, ConfigJson.getString(o, "setting", null), ConfigJson.getLong(o, "from", 0),
                ConfigJson.getLong(o, "to", 0), strings(o, "minecraft"), strings(o, "variants"),
                builds.isEmpty() ? List.of("release") : builds, reason, ConfigJson.getBool(o, "emergency", false));
    }

    private static List<String> strings(JsonObject o, String key) {
        JsonArray a = ConfigJson.getArray(o, key);
        List<String> out = new ArrayList<>();
        if (a != null) {
            a.forEach(e -> out.add(e.getAsString()));
        }
        return out;
    }
}
