package com.killer560.hub.pricetooltip;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Which items YOUR museum holds, for the "Museum (Combat): Donated" line, through the Profile Viewer's own fetchers (no new key
 * or host). Fetched lazily on the first museum hover, then at most every 2 minutes; until then the line shows only the category.
 */
public final class MuseumDonations {

    private static final Logger LOGGER = ModLog.get("killer560smod-pricetooltip");
    private static final long REFRESH_MS = 2 * 60_000L;
    private static final long RETRY_MS = 60_000L;

    private static volatile Set<String> donated = null;
    private static volatile Set<String> borrowed = Set.of();
    private static volatile long fetchedAt = 0;
    private static volatile long attemptAt = 0;
    private static final AtomicBoolean inFlight = new AtomicBoolean();

    private MuseumDonations() {
    }

    /** True/false once your museum is known, null while it is not (yet). Never blocks. */
    public static Boolean isDonated(String id, PriceData.ItemInfo info) {
        maybeFetch();
        Set<String> set = donated;
        if (set == null) return null;
        return holds(set, id, info);
    }

    /** True when the museum holds this item (or the upgrade that stands for it) but you have borrowed it back out. */
    public static boolean isBorrowed(String id, PriceData.ItemInfo info) {
        Set<String> set = borrowed;
        return !set.isEmpty() && holds(set, id, info);
    }

    /**
     * An item counts when its own id, its armor set or an upgrade of it is in {@code set}: Hypixel's {@code parent}
     * names the item that replaces this one in the museum (Aspect of the End is covered by Aspect of the Void, Valkyrie
     * by Hyperion), and the API lists only the one you donated.
     */
    private static boolean holds(Set<String> set, String id, PriceData.ItemInfo info) {
        for (int hops = 0; info != null && hops < 16; hops++) {
            if (set.contains(id)) return true;
            for (String s : info.museumSets()) {
                if (set.contains(s)) return true;
            }
            id = info.museumParent();
            info = PriceData.item(id);
        }
        return id != null && set.contains(id);
    }

    private static void maybeFetch() {
        long now = System.currentTimeMillis();
        if (now - fetchedAt < REFRESH_MS || now - attemptAt < RETRY_MS || !inFlight.compareAndSet(false, true)) return;
        attemptAt = now;
        UUID self;
        try {
            self = Minecraft.getInstance().getUser().getProfileId();
        } catch (Throwable t) {
            inFlight.set(false);
            return;
        }
        if (self == null) {
            inFlight.set(false);
            return;
        }
        try {
            ProfileViewerApi.fetchProfiles(self, true, true).thenCompose(result -> {
                SbProfile selected = null;
                for (SbProfile p : result.profiles()) {
                    if (p.selected) {
                        selected = p;
                        break;
                    }
                }
                if (selected == null && !result.profiles().isEmpty()) {
                    selected = result.profiles().get(0);
                }
                if (selected == null) throw new IllegalStateException("no profile");
                return ProfileViewerApi.fetchAux(ProfileViewerApi.AuxKind.MUSEUM, selected.profileId, true, true);
            }).whenComplete((res, err) -> {
                try {
                    if (err != null) {
                        LOGGER.info("[PriceTooltip] museum not loaded: {}", ProfileViewerApi.messageFor(err));
                        return;
                    }
                    apply(res == null ? null : res.data(), ProfileViewerApi.dashless(self));
                } finally {
                    inFlight.set(false);
                }
            });
        } catch (Throwable t) {
            inFlight.set(false);
        }
    }

    /** Reads the museum answer ({@code members} keyed by dashless uuid); no entry for you leaves the museum unknown. */
    public static void apply(JsonObject members, String selfDashless) {
        JsonElement me = members == null ? null : members.get(selfDashless);
        if (me == null || !me.isJsonObject()) {
            clearForTest();
            return;
        }
        JsonObject items = me.getAsJsonObject().get("items") instanceof JsonObject o ? o : new JsonObject();
        Set<String> out = new java.util.HashSet<>();
        for (var e : items.entrySet()) {
            if (e.getValue() instanceof JsonObject o && o.get("borrowing") instanceof com.google.gson.JsonPrimitive b && b.isBoolean() && b.getAsBoolean()) {
                out.add(e.getKey());
            }
        }
        setDonated(Set.copyOf(items.keySet()), out);
    }

    /** Testkit: {@link #apply} from a JSON string. */
    public static void applyJson(String json, String selfDashless) {
        apply(com.google.gson.JsonParser.parseString(json).getAsJsonObject(), selfDashless);
    }

    /** Sets your museum's donated ids directly (the testkit, and the fetch above). */
    public static void setDonated(Set<String> ids) {
        setDonated(ids, Set.of());
    }

    /** {@code borrowedIds} are the donated ids you have taken back out of the museum. */
    public static void setDonated(Set<String> ids, Set<String> borrowedIds) {
        borrowed = Set.copyOf(borrowedIds);
        donated = ids;
        fetchedAt = System.currentTimeMillis();
        PriceTooltipFeature.invalidate();
    }

    /** Testkit: forget the museum and stop fetching it for ten minutes. */
    public static void clearForTest() {
        donated = null;
        borrowed = Set.of();
        attemptAt = System.currentTimeMillis();
        PriceTooltipFeature.invalidate();
    }
}
