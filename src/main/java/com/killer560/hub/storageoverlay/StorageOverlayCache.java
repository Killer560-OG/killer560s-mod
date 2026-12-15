package com.killer560.hub.storageoverlay;

import com.killer560.hub.storagesearch.StorageSearchNbtCodec;
import com.killer560.hub.util.ConfigJson;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Cached contents of every tracked storage unit (Ender Chest pages, backpacks), keyed by a composite string that embeds
 *  the account and SkyBlock profile (see {@link StorageOverlayFeature#storageKey}), so a lookup never returns another
 *  account's or profile's data. Each stack is stored as full NBT (compressed, then Base64'd into the JSON file). */
public final class StorageOverlayCache {

    private static final Logger LOGGER = ModLog.get("killer560smod-storageoverlay");
    private static final Path CACHE_PATH =
            ModPaths.config("killer560smod-storageoverlay-cache.json");

    private static StorageOverlayCache instance;

    /** Composite key -> Base64'd compressed NBT blob (see class doc). */
    private final Map<String, String> encoded = new HashMap<>();
    /** Keys the "Storage" overview shows exist but whose contents were never opened; {@link #put} moves a key out. */
    private final Set<String> knownOnly = new HashSet<>();

    /** One key's last-decoded result plus the blob string it came from. */
    private record DecodedEntry(String blob, List<ItemStack> items) {
    }

    /** Decoded pages, so the per-frame readers do no decompression; an entry is valid only while its blob is unchanged, so
     *  a {@link #put} invalidates it. */
    private final Map<String, DecodedEntry> decodedCache = new HashMap<>();
    private int version;

    private StorageOverlayCache() {
    }

    public static StorageOverlayCache getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    private static final String KNOWN_ONLY_KEY = "__known_only__";

    public static void load() {
        StorageOverlayCache cache = new StorageOverlayCache();
        if (Files.exists(CACHE_PATH)) {
            try {
                String json = Files.readString(CACHE_PATH, StandardCharsets.UTF_8);
                JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
                // Only storage pages are kept: a page of another kind an older version saved is dropped from the file.
                boolean dropped = false;
                for (String key : obj.keySet()) {
                    if (key.equals(KNOWN_ONLY_KEY)) {
                        for (var el : obj.getAsJsonArray(key)) {
                            if (StoragePages.isStoragePage(el.getAsString())) {
                                cache.knownOnly.add(el.getAsString());
                            } else {
                                dropped = true;
                            }
                        }
                    } else if (StoragePages.isStoragePage(key)) {
                        cache.encoded.put(key, obj.get(key).getAsString());
                    } else {
                        dropped = true;
                    }
                }
                if (dropped) {
                    cache.save();
                }
            } catch (Exception ignored) {
            }
        }
        instance = cache;
    }

    /** The newest snapshot not yet written; a burst of saves collapses into one write. */
    private static final java.util.concurrent.atomic.AtomicReference<JsonObject> PENDING_WRITE =
            new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.concurrent.ExecutorService WRITER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-storageoverlay-writer");
                t.setDaemon(true);
                return t;
            });
    private static volatile boolean shutdownHookAdded;

    /** Saves without stalling the caller: the snapshot is taken here, the write happens on a writer thread, and a shutdown
     *  hook writes whatever is still waiting. */
    public void save() {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, String> entry : encoded.entrySet()) {
            obj.addProperty(entry.getKey(), entry.getValue());
        }
        var knownArray = new com.google.gson.JsonArray();
        for (String key : knownOnly) {
            knownArray.add(key);
        }
        obj.add(KNOWN_ONLY_KEY, knownArray);
        PENDING_WRITE.set(obj);
        if (!shutdownHookAdded) {
            shutdownHookAdded = true;
            try {
                Runtime.getRuntime().addShutdownHook(new Thread(StorageOverlayCache::writePending, "killer560smod-storageoverlay-flush"));
            } catch (RuntimeException ignored) {
            }
        }
        try {
            WRITER.execute(StorageOverlayCache::writePending);
        } catch (RuntimeException e) {
            writePending();
        }
    }

    private static synchronized void writePending() {
        JsonObject obj = PENDING_WRITE.getAndSet(null);
        if (obj == null) return;
        ConfigJson.write(CACHE_PATH, obj);
    }

    /** Bumped by every change to what {@link #knownKeysFor} / {@link #get} return. */
    public int version() { return version; }

    /** Registers a storage as known to exist without contents; a no-op if it has contents or is already marked (called
     *  every frame while the overview is open, so the check keeps it from saving each frame). */
    public void markKnown(String key) {
        if (!encoded.containsKey(key) && knownOnly.add(key)) {
            version++;
            save();
        }
    }

    /** Drops a key from the known-but-unopened set (the overview now shows it as an empty-slot placeholder). Never
     *  touches a key with contents. */
    public void unmarkKnown(String key) {
        if (knownOnly.remove(key)) {
            version++;
            save();
        }
    }

    /** Encodes and stores this storage's real contents, then saves to disk immediately. */
    public void put(String key, List<ItemStack> stacks) {
        try {
            String blob = StorageSearchNbtCodec.encodeOrThrow(stacks);
            if (blob == null) return;
            encoded.put(key, blob);
            knownOnly.remove(key);
            version++;
            save();
        } catch (Exception e) {
            LOGGER.error("Failed to encode storage \"{}\"", key, e);
        }
    }

    /** @return the real stacks for this key, or null if never captured. */
    public List<ItemStack> get(String key) {
        String blob = encoded.get(key);
        if (blob == null) return null;
        DecodedEntry cached = decodedCache.get(key);
        if (cached != null && cached.blob().equals(blob)) return new ArrayList<>(cached.items());
        return decode(key, blob, true);
    }

    /** {@link #get} without the copy: a read-only list (null if never captured); a later {@link #put} makes a new list. */
    public List<ItemStack> peek(String key) {
        String blob = encoded.get(key);
        if (blob == null) return null;
        DecodedEntry cached = decodedCache.get(key);
        if (cached != null && cached.blob().equals(blob)) return cached.items();
        return decode(key, blob, false);
    }

    private List<ItemStack> decode(String key, String blob, boolean copy) {
        try {
            List<ItemStack> result = StorageSearchNbtCodec.decodeOrThrow(blob);
            if (result == null) return null;
            List<ItemStack> shared = java.util.Collections.unmodifiableList(result);
            decodedCache.put(key, new DecodedEntry(blob, shared));
            return copy ? new ArrayList<>(result) : shared;
        } catch (Exception e) {
            LOGGER.error("Failed to decode storage \"{}\"", key, e);
            // Remembered for this blob, so a corrupt page logs once instead of every frame it is on screen.
            List<ItemStack> none = java.util.Collections.emptyList();
            decodedCache.put(key, new DecodedEntry(blob, none));
            return copy ? new ArrayList<>(none) : none;
        }
    }

    /** Every known storage key that starts with {@code accountProfilePrefix}. */
    public List<String> knownKeysFor(String accountProfilePrefix) {
        Set<String> keys = new java.util.LinkedHashSet<>();
        for (String key : encoded.keySet()) {
            if (key.startsWith(accountProfilePrefix)) {
                keys.add(key);
            }
        }
        for (String key : knownOnly) {
            if (key.startsWith(accountProfilePrefix)) {
                keys.add(key);
            }
        }
        return new ArrayList<>(keys);
    }

    /** Whether this key has logged contents, not just a known-to-exist mark. */
    public boolean hasContents(String key) { return encoded.containsKey(key); }

    private static RegistryAccess registryAccess() {
        Minecraft client = Minecraft.getInstance();
        if (client.level != null) return client.level.registryAccess();
        return client.getConnection() != null ? client.getConnection().registryAccess() : null;
    }
}
