package com.killer560.hub.profileviewer.item;

import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.Backoff;
import com.google.gson.JsonObject;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.LevelTables;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pet head textures, taken from the NEU item repo (items/<TYPE>;<rarity>.json, PET_SKIN_<SKIN>.json) since the API pet list has only
 * type/tier/skin. Fetched lazily off-thread and cached per id; a bone is shown until it arrives. A failed download is tried again while the
 * head is still asked for ({@link Backoff#drawRetryMs}).
 */
public final class PetIcons {

    private static final String NEU_ITEMS = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/items/";
    private static final Pattern TEXTURE = Pattern.compile("Value:\"([A-Za-z0-9+/=]{20,})\"");
    /** The repo has no such head, as against null: the download failed. */
    private static final String ABSENT = "";
    private static final Map<String, Head> TEXTURES = new ConcurrentHashMap<>();

    private static final class Head {
        CompletableFuture<String> load;
        int failures;
        long retryAt;
    }

    /** One stack per texture: a pet waiting for its skin asks for the plain head every frame. */
    private static final Map<String, ItemStack> SKULLS = new ConcurrentHashMap<>();

    private PetIcons() {
    }

    /** @return the texture blob if already known, else null (and starts fetching it). */
    public static String texture(String type, String tier, String skin) {
        String key = skin != null && !skin.isEmpty()
                ? skinKey(skin)
                : type.toUpperCase(Locale.ROOT) + ";" + Math.min(5, LevelTables.rarityIndex(tier));
        String tex = head(key, type).load.getNow(null);
        return tex == null || tex.isEmpty() ? null : tex;
    }

    /** @return false while the pet's skin is still to come, so the plain head standing in for it is not kept. */
    public static boolean skinSettled(String skin) {
        if (skin == null || skin.isEmpty()) return true;
        Head head = TEXTURES.get(skinKey(skin));
        return head != null && head.load.getNow(null) != null;
    }

    private static String skinKey(String skin) {
        return "PET_SKIN_" + skin.toUpperCase(Locale.ROOT);
    }

    private static Head head(String key, String type) {
        if (TEXTURES.size() > 2048) TEXTURES.clear();
        Head head = TEXTURES.computeIfAbsent(key, k -> new Head());
        synchronized (head) {
            if (head.load == null || head.load.isDone() && head.load.getNow(null) == null && System.currentTimeMillis() >= head.retryAt) {
                head.load = fetch(key, type).exceptionally(t -> null).thenApply(tex -> {
                    if (tex == null) head.retryAt = System.currentTimeMillis() + Backoff.drawRetryMs(++head.failures);
                    return tex;
                });
            }
        }
        return head;
    }

    public static ItemStack icon(String type, String tier, String skin) {
        String tex = texture(type, tier, skin);
        if (tex == null && skin != null && !skin.isEmpty()) {
            tex = texture(type, tier, null);
        }
        if (tex == null) return bone();
        String blob = tex;
        return SKULLS.computeIfAbsent(blob, t -> LegacyItems.skull(t, null));
    }

    private static ItemStack boneStack;

    /** One shared read-only bone for every pet whose head has not arrived (asked every frame). */
    private static ItemStack bone() {
        ItemStack b = boneStack;
        if (b == null) {
            b = new ItemStack(Items.BONE);
            boneStack = b;
        }
        return b;
    }

    private static CompletableFuture<String> fetch(String key, String type) {
        return fetchOne(key).thenCompose(tex -> {
            // Only a missing file goes on to the other rarities: a failed download would ask for all nine of a server that is down.
            if (!ABSENT.equals(tex) || key.startsWith("PET_SKIN_")) return CompletableFuture.completedFuture(tex);
            // Some pets only exist at a few rarities in the repo - the head is the same at every rarity.
            CompletableFuture<String> chain = CompletableFuture.completedFuture(ABSENT);
            // The repo numbers past Mythic too (Phoenix is only 7 and 8, Gold Golem only 7).
            for (int r = 8; r >= 0; r--) {
                String alt = type.toUpperCase(Locale.ROOT) + ";" + r;
                if (alt.equals(key)) continue;
                chain = chain.thenCompose(found -> !ABSENT.equals(found) ? CompletableFuture.completedFuture(found) : fetchOne(alt));
            }
            return chain;
        });
    }

    private static CompletableFuture<String> fetchOne(String key) {
        // Keys come from API strings: percent-encode everything (";" included) so an odd pet/skin id can't
        // produce an invalid URI or a path traversal.
        String url = ModNet.url("github-raw", NEU_ITEMS) + java.net.URLEncoder.encode(key, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20") + ".json";
        return ProfileViewerApi.getRepoJson(url).thenApply(PetIcons::extract);
    }

    private static String extract(JsonObject json) {
        if (json == null) return null;
        if (!json.has("nbttag") || !json.get("nbttag").isJsonPrimitive()) return ABSENT;
        Matcher m = TEXTURE.matcher(json.get("nbttag").getAsString());
        return m.find() ? m.group(1) : ABSENT;
    }
}
