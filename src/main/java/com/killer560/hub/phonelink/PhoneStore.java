package com.killer560.hub.phonelink;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * The paired devices with their keys, one file for every instance of this PC user, and this instance's last remote actions. The key file
 * is a secret: it lies beside the shared records, never among them, and is no .json, so no profile, bug report or export picks it up.
 * A change reads the file again under a lock, so two games never undo each other's. Only on the link's own thread; the list is
 * replaced, never edited.
 */
final class PhoneStore {

    static final int MAX_DEVICES = 6, HISTORY = 50;
    /** A device let in by another one that never came: its key was lost on the way. */
    private static final long UNSEEN_MS = 10 * 60_000;
    private static final int MAX_REMOVED = 200, LOCK_MS = 3_000;
    /** This instance's history; before the keys moved, its phones too. */
    private static final Path FILE = ModPaths.config("killer560smod-phonelink-keys.txt");
    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");

    /** {@code id} is the relay room, {@code device} the name other devices know it by. {@code seenAt} 0: let in, not seen yet. */
    record Phone(String id, String device, String name, byte[] root, long pairedAt, long seenAt) {
        static Phone of(String name, byte[] root, long pairedAt, long seenAt) {
            return new Phone(PhoneCrypto.linkRoom(root), HexFormat.of().formatHex(PhoneCrypto.hkdf(root, PhoneCrypto.NONE, "id", 8)),
                    name, root, pairedAt, seenAt);
        }

        Phone named(String to) { return new Phone(id, device, to, root, pairedAt, seenAt); }

        Phone seen(long at) { return new Phone(id, device, name, root, pairedAt, at); }

        /** Never the key. */
        @Override
        public String toString() { return "Phone[" + name + "]"; }
    }

    /** What the shared file holds. */
    private static final class Disk {
        private byte[] pc;
        private final List<Phone> devices = new ArrayList<>();
        /** Device ids: a copied instance's old file must not bring one back. */
        private final List<String> removed = new ArrayList<>();
    }

    private static volatile List<Phone> phones;
    private static volatile String pcId;
    private static byte[] pc;
    private static long stamp, stopStamp = -1;
    private static final Deque<JsonObject> history = new ArrayDeque<>();

    private PhoneStore() {
    }

    /** Where the direct line's library is kept: once per PC, beside the pairings. */
    static Path library() { return file("rtc"); }

    private static Path file(String name) { return SharedRecords.beside("phonelink").resolve(name); }

    /** What is known without reading the file: the menu asks this. */
    static List<Phone> known() {
        List<Phone> p = phones;
        return p == null ? List.of() : p;
    }

    /** This PC as every device knows it, or null before the file was read. */
    static String pcId() { return pcId; }

    /** Reads the file at first and whenever another game changed it. @return whether the list is another one now */
    static boolean refresh() {
        List<Phone> before = phones;
        try {
            if (before == null) load();
            else if (stamp(file("keys.txt")) != stamp) change(d -> { });
        } catch (IOException e) {
            LOGGER.warn("[PhoneApp] the key file could not be read: {}", e.toString());
            return false;
        }
        long now = System.currentTimeMillis();
        if (phones.stream().anyMatch(p -> lost(p, now))) edit(d -> d.devices.removeIf(p -> lost(p, now)));
        return before == null || !shown(phones).equals(shown(before));
    }

    private static List<String> shown(List<Phone> list) { return list.stream().map(p -> p.id() + p.name()).toList(); }

    private static boolean lost(Phone p, long now) { return p.seenAt() == 0 && now - p.pairedAt() > UNSEEN_MS; }

    /** The file is there from now on, and the phones this instance paired by itself are in it. */
    private static void load() throws IOException {
        JsonObject mine = ConfigJson.read(FILE);
        List<Phone> old = mine == null ? List.of() : devices(mine, "phones");
        change(d -> {
            for (Phone p : old) {
                if (d.devices.size() < MAX_DEVICES && !d.removed.contains(p.device()) && find(d.devices, p.id()) < 0) {
                    d.devices.add(p.seenAt() == 0 ? p.seen(p.pairedAt()) : p);
                }
            }
        });
        JsonArray lines = mine == null ? null : ConfigJson.getArray(mine, "history");
        if (lines != null) {
            lines.forEach(e -> {
                if (e.isJsonObject() && history.size() < HISTORY) history.add(e.getAsJsonObject());
            });
        }
        if (!old.isEmpty()) {
            saveHistory();
            LOGGER.info("[PhoneApp] {} paired phone(s) moved to the list every instance reads", old.size());
        }
    }

    private static int find(List<Phone> list, String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(id)) return i;
        }
        return -1;
    }

    /** @return whether it was saved */
    private static boolean edit(Consumer<Disk> what) {
        try {
            if (phones == null) load();
            change(what);
            return true;
        } catch (IOException e) {
            LOGGER.error("[PhoneApp] the key file could not be written: {}", e.toString());
            return false;
        }
    }

    /** Never without the lock: a list written over another game's would bring a removed device back. */
    private static void change(Consumer<Disk> what) throws IOException {
        Path f = file("keys.txt");
        Files.createDirectories(f.getParent());
        try (FileChannel ch = FileChannel.open(file("keys.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE); FileLock ignored = lock(ch)) {
            Disk d = read(f);
            String was = write(d);
            if (d.pc == null) d.pc = PhoneCrypto.random(32);
            what.accept(d);
            while (d.removed.size() > MAX_REMOVED) d.removed.removeFirst();
            String now = write(d);
            if (!now.equals(was)) SharedFile.writeAtomically(f, now);
            stamp = stamp(f);
            if (pc == null || !java.util.Arrays.equals(pc, d.pc)) {
                pc = d.pc;
                pcId = HexFormat.of().formatHex(PhoneCrypto.hkdf(pc, PhoneCrypto.NONE, "pcid", 16));
            }
            phones = List.copyOf(d.devices);
        }
        if (phones.isEmpty() && !history.isEmpty()) {
            history.clear();
            saveHistory();
        }
    }

    private static FileLock lock(FileChannel ch) throws IOException {
        for (long end = System.currentTimeMillis() + LOCK_MS; ; ) {
            FileLock l = ch.tryLock();
            if (l != null) return l;
            if (System.currentTimeMillis() > end) throw new IOException("another game holds it");
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
    }

    private static Disk read(Path f) throws IOException {
        Disk d = new Disk();
        if (!Files.exists(f)) return d;
        try {
            JsonObject o = JsonParser.parseString(new String(Files.readAllBytes(f), StandardCharsets.UTF_8)).getAsJsonObject();
            byte[] id = HexFormat.of().parseHex(o.get("pc").getAsString());
            d.devices.addAll(devices(o, "devices"));
            JsonArray gone = ConfigJson.getArray(o, "removed");
            if (gone != null) gone.forEach(e -> d.removed.add(e.getAsString()));
            d.pc = id.length == 32 ? id : null;
        } catch (RuntimeException broken) {
            LOGGER.error("[PhoneApp] the key file was broken and is started again: every device pairs again");
            Files.move(f, f.resolveSibling("keys-broken.txt"), StandardCopyOption.REPLACE_EXISTING);
            return new Disk();
        }
        return d;
    }

    private static List<Phone> devices(JsonObject o, String key) {
        List<Phone> list = new ArrayList<>();
        JsonArray saved = ConfigJson.getArray(o, key);
        if (saved == null) return list;
        for (JsonElement e : saved) {
            try {
                JsonObject p = e.getAsJsonObject();
                byte[] root = HexFormat.of().parseHex(p.get("root").getAsString());
                if (root.length == 32) list.add(Phone.of(p.get("name").getAsString(), root, p.get("pairedAt").getAsLong(), ConfigJson.getLong(p, "seenAt", 0)));
            } catch (RuntimeException broken) {
                // One unreadable pairing: that phone pairs again.
            }
        }
        return list;
    }

    private static String write(Disk d) {
        JsonObject o = new JsonObject();
        o.addProperty("pc", d.pc == null ? "" : HexFormat.of().formatHex(d.pc));
        JsonArray list = new JsonArray();
        for (Phone p : d.devices) {
            JsonObject x = new JsonObject();
            x.addProperty("id", p.device());
            x.addProperty("name", p.name());
            x.addProperty("root", HexFormat.of().formatHex(p.root()));
            x.addProperty("pairedAt", p.pairedAt());
            x.addProperty("seenAt", p.seenAt());
            list.add(x);
        }
        o.add("devices", list);
        JsonArray gone = new JsonArray();
        d.removed.forEach(gone::add);
        o.add("removed", gone);
        return o.toString();
    }

    private static long stamp(Path f) {
        try {
            return Files.getLastModifiedTime(f).to(java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (IOException none) {
            return 0;
        }
    }

    /** @return false when it could not be saved or {@link #MAX_DEVICES} are there */
    static boolean add(Phone p) {
        return edit(d -> {
            d.removed.remove(p.device());
            int at = find(d.devices, p.id());
            if (at >= 0) d.devices.set(at, p);
            else if (d.devices.size() < MAX_DEVICES) d.devices.add(p);
        }) && find(phones, p.id()) >= 0;
    }

    /** Changes a device that is still there. */
    static boolean update(String id, UnaryOperator<Phone> to) {
        return edit(d -> {
            int at = find(d.devices, id);
            if (at >= 0) d.devices.set(at, to.apply(d.devices.get(at)));
        }) && find(phones, id) >= 0;
    }

    static boolean remove(String id) {
        return edit(d -> d.devices.removeIf(p -> {
            if (!p.id().equals(id)) return false;
            d.removed.add(p.device());
            return true;
        }));
    }

    static void note(String what, boolean ok, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("at", System.currentTimeMillis());
        o.addProperty("what", what);
        o.addProperty("ok", ok);
        o.addProperty("text", text);
        history.addFirst(o);
        while (history.size() > HISTORY) history.removeLast();
        saveHistory();
    }

    /** Newest first. */
    static JsonArray history() {
        JsonArray a = new JsonArray();
        history.forEach(a::add);
        return a;
    }

    private static void saveHistory() {
        JsonObject root = new JsonObject();
        root.add("history", history());
        ConfigJson.write(FILE, root.toString());
    }

    // ---- Stop Everything for the other games ---------------------------------------------------------------------------

    static void tellStop(String game) {
        try {
            SharedFile.writeAtomically(file("stop.txt"), System.currentTimeMillis() + " " + game);
        } catch (IOException e) {
            LOGGER.error("[PhoneApp] the other games were not told to stop: {}", e.toString());
        }
    }

    /** What is in the file when the card goes on is old. */
    static void forgetStops() { stopStamp = -1; }

    /** Whether a phone stopped another game since the last look. */
    static boolean stoppedElsewhere(String game) {
        long at = stamp(file("stop.txt")), before = stopStamp;
        stopStamp = at;
        if (before < 0 || at == before || at == 0) return false;
        try {
            return !Files.readString(file("stop.txt")).endsWith(" " + game);
        } catch (IOException e) {
            return true; // changed, and not readable: stopping once too often is the safe side
        }
    }
}
