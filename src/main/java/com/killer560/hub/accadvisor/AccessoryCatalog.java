package com.killer560.hub.accadvisor;

import com.google.gson.JsonElement;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.util.Backoff;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The accessory data the Accessory Advisor and the Profile Viewer's bag view share: every accessory in the
 * items resource ({@link PriceData}), the upgrade families and never-suggested ids from the NEU repo's
 * {@code constants/misc.json}.
 */
public final class AccessoryCatalog {

    private static final Logger LOGGER = ModLog.get("killer560smod-accadvisor");
    static final String MISC_URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/misc.json";
    /** Wait after a first failed download, doubled by each further one up to {@link #FAMILY_RETRY_MAX_MS}. */
    private static final long FAMILY_RETRY_MS = 60_000L;
    private static final long FAMILY_RETRY_MAX_MS = 60 * 60_000L;
    /** Numbered chains the upgrade table stops short of (Master Skull 8-10) or leaves out (Crux): id prefix -> top tier. */
    private static final Map<String, Integer> CHAINS = Map.of("MASTER_SKULL_TIER_", 10, "CRUX_TALISMAN_", 7);

    /** The word a chain's tiers differ by: "Fish Affinity Talisman", "Fish Affinity Ring". */
    private static final Pattern TIER_WORD = Pattern.compile(" (?:Talisman|Ring|Artifact|Relic|Heirloom)$");

    /** The joined families of one catalog at one {@link #familiesVersion()}. */
    private record Joined(Map<String, AccessoryRanker.Acc> catalog, int version, Map<String, String> familyOf) {
    }

    private static volatile Joined joined = new Joined(null, -1, Map.of());

    // Upgrade families (NEU misc.json); replaced whole off-thread.
    private static volatile Map<String, String> familyOf = Map.of();
    private static volatile Set<String> ignored = Set.of();
    private static volatile boolean familiesLoaded;
    private static volatile int familiesVersion;
    /** Failed downloads in a row, and when the next may start. Written while {@link #familiesLoading} is set. */
    private static int familiesFailed;
    private static volatile long familiesRetryAt;
    private static volatile boolean familiesLoading;

    // The catalog, rebuilt only when PriceData swaps its items map.
    private static Map<String, PriceData.ItemInfo> catalogFrom;
    private static Map<String, AccessoryRanker.Acc> catalog = Map.of();
    private static Map<String, AccessoryRanker.Acc> testCatalog;

    private AccessoryCatalog() {
    }

    /** Every accessory in the items resource (id -> name and tier); empty until it loaded. Render thread. */
    public static Map<String, AccessoryRanker.Acc> catalogView() {
        if (testCatalog != null) {
            return testCatalog;
        }
        Map<String, PriceData.ItemInfo> items = PriceData.items();
        if (items != catalogFrom) {
            Map<String, AccessoryRanker.Acc> out = new HashMap<>();
            for (Map.Entry<String, PriceData.ItemInfo> e : items.entrySet()) {
                PriceData.Accessory a = e.getValue().accessory();
                if (a != null) {
                    out.put(e.getKey(), new AccessoryRanker.Acc(e.getKey(), a.name(), a.tier()));
                }
            }
            catalog = Map.copyOf(out);
            catalogFrom = items;
        }
        return catalog;
    }

    /** Id -> family key over {@link #catalogView()} as loaded so far (no download started). */
    public static Map<String, String> families() {
        return families(catalogView());
    }

    /** Id -> family key; an accessory the upgrade table does not know yet joins the one in {@code cat} it shares its name with. */
    public static Map<String, String> families(Map<String, AccessoryRanker.Acc> cat) {
        Joined j = joined;
        int version = familiesVersion;
        if (j.catalog() != cat || j.version() != version) {
            Map<String, String> table = familyOf;
            Map<String, String> out = new HashMap<>(table);
            Map<String, String> byStem = new HashMap<>();
            for (AccessoryRanker.Acc a : cat.values()) {
                if (a.name() != null && table.containsKey(a.id())) {
                    byStem.put(TIER_WORD.matcher(a.name()).replaceFirst(""), table.get(a.id()));
                }
            }
            for (AccessoryRanker.Acc a : cat.values()) {
                String stem = a.name() == null || table.containsKey(a.id()) ? null : TIER_WORD.matcher(a.name()).replaceFirst("");
                if (stem != null && !stem.equals(a.name())) {
                    out.put(a.id(), byStem.computeIfAbsent(stem, k -> a.id()));
                }
            }
            joined = j = new Joined(cat, version, out);
        }
        return j.familyOf();
    }

    /** Ids the upgrade table marks as not real bag accessories. */
    public static boolean isIgnored(String id) {
        return ignored.contains(id);
    }

    public static Set<String> ignored() {
        return ignored;
    }

    public static boolean familiesLoaded() {
        return familiesLoaded;
    }

    /** Bumped every time the families change, so a view built from them knows to rebuild. */
    public static int familiesVersion() {
        return familiesVersion;
    }

    /** Fetches the upgrade families once, off the render thread; a failed try is repeated after a minute, then ever later
     *  up to an hour. */
    public static void loadFamilies() {
        if (familiesLoaded || familiesLoading || System.currentTimeMillis() < familiesRetryAt) {
            return;
        }
        familiesLoading = true;
        ProfileViewerApi.getKeylessJson(ModNet.url("github-raw", MISC_URL)).thenAcceptAsync(json -> {
            try {
                if (json != null && json.has("talisman_upgrades") && json.get("talisman_upgrades").isJsonObject()
                        && !json.getAsJsonObject("talisman_upgrades").isEmpty()) {
                    Map<String, List<String>> upgrades = new HashMap<>();
                    for (Map.Entry<String, JsonElement> e : json.getAsJsonObject("talisman_upgrades").entrySet()) {
                        List<String> to = new ArrayList<>();
                        if (e.getValue().isJsonArray()) {
                            e.getValue().getAsJsonArray().forEach(x -> to.add(x.getAsString()));
                        }
                        upgrades.put(e.getKey(), to);
                    }
                    Set<String> skip = new HashSet<>();
                    if (json.has("ignored_talisman") && json.get("ignored_talisman").isJsonArray()) {
                        json.getAsJsonArray("ignored_talisman").forEach(x -> skip.add(x.getAsString()));
                    }
                    setFamilies(upgrades, skip);
                }
            } finally {
                if (!familiesLoaded) {
                    long wait = Backoff.ms(++familiesFailed, FAMILY_RETRY_MS, FAMILY_RETRY_MAX_MS);
                    familiesRetryAt = System.currentTimeMillis() + wait;
                    LOGGER.warn("[AccessoryAdvisor] upgrade families unavailable, next try in {} min", wait / 60_000);
                }
                familiesLoading = false;
            }
        }, ProfileViewerApi.EXECUTOR);
    }

    /** Joins every id with the ids it upgrades into (union-find), so a family key is shared by the whole chain. */
    public static void setFamilies(Map<String, List<String>> upgrades, Set<String> skip) {
        Map<String, String> parent = new HashMap<>();
        upgrades.forEach((from, tos) -> tos.forEach(to -> join(parent, from, to)));
        CHAINS.forEach((prefix, top) -> {
            for (int t = 2; t <= top; t++) {
                join(parent, prefix + 1, prefix + t);
            }
        });
        Map<String, String> fam = new HashMap<>();
        for (String id : new ArrayList<>(parent.keySet())) {
            fam.put(id, root(parent, id));
        }
        familyOf = Map.copyOf(fam);
        ignored = Set.copyOf(skip);
        familiesLoaded = true;
        familiesVersion++;
    }

    private static void join(Map<String, String> parent, String from, String to) {
        String a = root(parent, from);
        String b = root(parent, to);
        if (!a.equals(b)) {
            parent.put(b, a);
        }
    }

    private static String root(Map<String, String> parent, String id) {
        String r = id;
        for (String p = parent.get(r); p != null && !p.equals(r); p = parent.get(r)) {
            r = p;
        }
        parent.putIfAbsent(id, r);
        if (!r.equals(id)) {
            parent.put(id, r);
        }
        return r;
    }

    /** Replaces the accessory list with "ID" -> "Name|TIER" entries (null puts the real list back). */
    public static void catalogForTest(Map<String, String> entries) {
        if (entries == null) {
            testCatalog = null;
        } else {
            Map<String, AccessoryRanker.Acc> out = new HashMap<>();
            entries.forEach((id, v) -> {
                int bar = v.indexOf('|');
                out.put(id, new AccessoryRanker.Acc(id, v.substring(0, bar), v.substring(bar + 1)));
            });
            testCatalog = Map.copyOf(out);
        }
    }
}
