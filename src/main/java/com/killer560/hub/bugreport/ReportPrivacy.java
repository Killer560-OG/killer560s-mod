package com.killer560.hub.bugreport;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.banreport.BanReportFeature;
import com.killer560.hub.shared.RecordCatalog;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** What never goes in a bug report: logins, other players, and the player's own history. Settings and routes stay. */
final class ReportPrivacy {

    /** Records that are learned game data a bug may depend on; every other {@link RecordCatalog} record stays out. */
    private static final Set<RecordCatalog.Kind> GAME_DATA = Set.of(RecordCatalog.ROOM_COSTS, RecordCatalog.AUTOPILOT_COSTS, RecordCatalog.CLEAR_TIMES,
            RecordCatalog.ROUTE_TIMES, RecordCatalog.ROUTE_RUNS, RecordCatalog.COVERED_SECRETS, RecordCatalog.MISSED_SECRETS, RecordCatalog.SIM_ROOM_DRILLS,
            RecordCatalog.SIM_DEVICE_PRACTICE, RecordCatalog.SIM_MOB_LOOKS, RecordCatalog.INVISIBUG_SPOTS);

    /** Files left out whole (names without the killer560smod- prefix and .json). A new file holding logins, other players
     *  or history goes here. */
    private static final Set<String> LEFT_OUT = Set.of(
            // Logins and accounts.
            "session-login", "account-proxies", "account-swapper-view",
            // Other players.
            "friendslist", "bestfriends", "playernames", "partyfinder-stats-cache", "supporters-cache", "classoverrides", "blacklist-players",
            // History, money, and what the player owns or looked at.
            "bazaar-orders", "bazaar-recent", "auction-cache", "auction-history", "mining-lobbies", "mining-fiestaflask",
            "mining-profit", "nucleus-profit", "qol-reminder-list", "profileviewer-reminders", "storageoverlay-cache",
            "storagesearch-chests", "storagesearch-extras", "storagesearch-timestamps", "loadout-cache", "armorhud-equipment");

    /** Fields of a kept settings file that are history, a list of other players, or another account of this player: the
     *  value is removed. */
    private static final Map<String, Set<String>> REMOVED = Map.of(
            "profileviewer", Set.of("recentViews"),
            "auction-house", Set.of("recentSearches", "recentViewed"),
            "namechanger", Set.of("mappings"),
            "namechanger-names", Set.of("mappings"),
            "leapmenu", Set.of("legacyClassOrders"),
            "profit-trackers", Set.of("pickedAccount"),
            "ahflip-relist-owed", Set.of("uuid"),
            "bazaarflip-held", Set.of("uuid"));

    /** Fields holding player names: each becomes {@code <playerN>}, so which entry is which still reads. */
    private static final Map<String, Set<String>> NAMES = Map.of(
            "leapmenu", Set.of("ign", "uuid", "lastLeapOrder", "lastRunParty", "lastRunClasses", "lastRunTabClasses",
                    "swapPicks", "setBeforeRun", "lastRunPlaying"),
            "fastleap", Set.of("name"),
            "i4leap", Set.of("targetName", "backupName"),
            "carrytracker", Set.of("name"));

    /** Free text a name can be typed into. */
    private static final Set<String> TEXT = Set.of("message", "partyText", "extraWords");

    /** Names that are also setting values. */
    private static final Set<String> NOT_NAMES = Set.of("archer", "berserk", "mage", "healer", "tank");

    /** A teammate row of the dungeon sidebar ("[M] Name 100"), which cuts long names so no name list matches them. */
    private static final Pattern TEAM_ROW = Pattern.compile(
            "(\\[(?:\\\\u00a7.)*[ABHMT](?:\\\\u00a7.)*\\] (?:\\\\u00a7.)*)[A-Za-z0-9_]{2,16}");

    private ReportPrivacy() {
    }

    static boolean leftOut(String fileName) {
        String stem = stem(fileName);
        if (LEFT_OUT.contains(stem)) {
            return true;
        }
        for (RecordCatalog.Kind kind : RecordCatalog.ALL) {
            if (kind.legacyName().equals(fileName) && !GAME_DATA.contains(kind)) {
                return true;
            }
        }
        return false;
    }

    private static String stem(String fileName) {
        String s = fileName.startsWith("killer560smod-") ? fileName.substring("killer560smod-".length()) : fileName;
        return s.endsWith(".json") ? s.substring(0, s.length() - 5) : s;
    }

    /** Takes names out of the setting, route and live-state entries of a report (the logs are scrubbed as they are read). */
    static void clean(Map<String, String> files, Set<String> snapshot, String self, String selfUuid) {
        Set<String> others = BanReportFeature.otherNames(self);
        others.removeAll(NOT_NAMES);
        files.replaceAll((name, text) -> {
            if (name.startsWith("configs/") && name.endsWith(".json")) {
                return cleanJson(stem(name.substring(name.lastIndexOf('/') + 1)), text, self, selfUuid, others);
            }
            if (!snapshot.contains(name) || name.equals("note.txt")) {
                return text;
            }
            return BanReportFeature.scrub(teamRows(text), self, selfUuid, others);
        });
    }

    static String teamRows(String text) {
        return TEAM_ROW.matcher(text).replaceAll("$1<player>");
    }

    private static String cleanJson(String stem, String json, String self, String selfUuid, Set<String> others) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException broken) {
            // A broken file may be the bug: keep its text, scrubbed.
            return BanReportFeature.scrub(json, self, selfUuid, others);
        }
        Cleaner cleaner = new Cleaner(REMOVED.getOrDefault(stem, Set.of()), NAMES.getOrDefault(stem, Set.of()), self, selfUuid,
                others, new HashMap<>());
        return new GsonBuilder().setPrettyPrinting().serializeNulls().disableHtmlEscaping().create()
                .toJson(cleaner.walk("", root));
    }

    private record Cleaner(Set<String> removed, Set<String> nameFields, String self, String selfUuid, Set<String> others,
                           Map<String, String> aliases) {

        JsonElement walk(String key, JsonElement e) {
            if (e.isJsonObject()) {
                JsonObject out = new JsonObject();
                for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) {
                    String k = en.getKey();
                    if (removed.contains(k)) {
                        out.addProperty(k, "[left out]");
                    } else if (nameFields.contains(k)) {
                        out.add(k, alias(en.getValue()));
                    } else {
                        out.add(k, walk(k, en.getValue()));
                    }
                }
                return out;
            }
            if (e.isJsonArray()) {
                JsonArray out = new JsonArray();
                e.getAsJsonArray().forEach(x -> out.add(walk(key, x)));
                return out;
            }
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
                return e;
            }
            String s = e.getAsString();
            if (TEXT.contains(key)) {
                return new com.google.gson.JsonPrimitive(BanReportFeature.scrub(s, self, selfUuid, others));
            }
            // A value that is exactly a known player's name; ALL_CAPS values are the mod's own ids.
            boolean name = others.contains(s.toLowerCase(Locale.ROOT)) && !s.equals(s.toUpperCase(Locale.ROOT));
            return name ? new com.google.gson.JsonPrimitive("<player>") : e;
        }

        /** A name, a list of names, or an object keyed by names. */
        private JsonElement alias(JsonElement e) {
            if (e.isJsonArray()) {
                JsonArray out = new JsonArray();
                e.getAsJsonArray().forEach(x -> out.add(alias(x)));
                return out;
            }
            if (e.isJsonObject()) {
                JsonObject out = new JsonObject();
                e.getAsJsonObject().entrySet().forEach(en -> out.add(aliasOf(en.getKey()), en.getValue()));
                return out;
            }
            return e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()
                    ? new com.google.gson.JsonPrimitive(aliasOf(e.getAsString())) : e;
        }

        private String aliasOf(String name) {
            if (name.isEmpty() || name.equalsIgnoreCase(self)) {
                return name;
            }
            return aliases.computeIfAbsent(name.toLowerCase(Locale.ROOT), n -> "<player" + (aliases.size() + 1) + ">");
        }
    }
}
