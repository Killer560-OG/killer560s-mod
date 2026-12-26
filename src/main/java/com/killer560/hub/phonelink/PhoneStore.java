package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;

/**
 * The paired phones with their keys, and the last remote actions. A secret: the file is no .json, so no profile, bug report or
 * settings export picks it up (ProfileData.EXCLUDED_NAMES). Written on the link's own thread; the lists are replaced, never edited.
 */
final class PhoneStore {

    static final int MAX_PHONES = 3, HISTORY = 50;
    private static final Path FILE = ModPaths.config("killer560smod-phonelink-keys.txt");

    record Phone(String id, String name, byte[] root, long pairedAt, long seenAt) {
        Phone named(String to) { return new Phone(id, to, root, pairedAt, seenAt); }

        Phone seen(long at) { return new Phone(id, name, root, pairedAt, at); }

        /** Never the key. */
        @Override
        public String toString() { return "Phone[" + name + "]"; }
    }

    private static volatile List<Phone> phones;
    private static final Deque<JsonObject> history = new ArrayDeque<>();

    private PhoneStore() {
    }

    static synchronized List<Phone> phones() {
        if (phones == null) load();
        return phones;
    }

    /** What is known without reading the file: the menu asks this. */
    static List<Phone> known() {
        List<Phone> p = phones;
        return p == null ? List.of() : p;
    }

    static boolean loaded() { return phones != null; }

    private static void load() {
        List<Phone> list = new ArrayList<>();
        JsonObject o = ConfigJson.read(FILE);
        JsonArray saved = o == null ? null : ConfigJson.getArray(o, "phones");
        if (saved != null) {
            for (JsonElement e : saved) {
                try {
                    JsonObject p = e.getAsJsonObject();
                    byte[] root = HexFormat.of().parseHex(p.get("root").getAsString());
                    if (root.length == 32 && list.size() < MAX_PHONES) {
                        list.add(new Phone(PhoneCrypto.linkRoom(root), p.get("name").getAsString(), root, p.get("pairedAt").getAsLong(),
                                ConfigJson.getLong(p, "seenAt", 0)));
                    }
                } catch (RuntimeException broken) {
                    // One unreadable pairing: that phone pairs again.
                }
            }
        }
        JsonArray lines = o == null ? null : ConfigJson.getArray(o, "history");
        if (lines != null) {
            lines.forEach(e -> {
                if (e.isJsonObject() && history.size() < HISTORY) history.add(e.getAsJsonObject());
            });
        }
        phones = List.copyOf(list);
    }

    /** Adds, or replaces the phone with the same id. */
    static synchronized void put(Phone p) {
        List<Phone> list = new ArrayList<>(phones());
        int at = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(p.id())) at = i;
        }
        if (at >= 0) list.set(at, p);
        else if (list.size() < MAX_PHONES) list.add(p);
        phones = List.copyOf(list);
        save();
    }

    static synchronized void remove(String id) {
        phones = phones().stream().filter(p -> !p.id().equals(id)).toList();
        if (phones.isEmpty()) history.clear();
        save();
    }

    static synchronized void note(String what, boolean ok, String text) {
        phones();
        JsonObject o = new JsonObject();
        o.addProperty("at", System.currentTimeMillis());
        o.addProperty("what", what);
        o.addProperty("ok", ok);
        o.addProperty("text", text);
        history.addFirst(o);
        while (history.size() > HISTORY) history.removeLast();
        save();
    }

    /** Newest first. */
    static synchronized JsonArray history() {
        phones();
        JsonArray a = new JsonArray();
        history.forEach(a::add);
        return a;
    }

    private static void save() {
        JsonArray list = new JsonArray();
        for (Phone p : phones) {
            JsonObject o = new JsonObject();
            o.addProperty("name", p.name());
            o.addProperty("root", HexFormat.of().formatHex(p.root()));
            o.addProperty("pairedAt", p.pairedAt());
            o.addProperty("seenAt", p.seenAt());
            list.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("phones", list);
        root.add("history", history());
        ConfigJson.write(FILE, root.toString());
    }
}
