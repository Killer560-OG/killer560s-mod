package com.killer560.hub.autokick;

import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.SbProfile;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Auto Kick's reads of whole profiles, through {@link ProfileViewerApi} and its cache: {@link #joiner} for a player who
 * just joined, and {@link #populate}, which fills {@link AutoKickConfig}'s per-floor target times from the player's Hypixel
 * S+ clear time (PB + 20 s, rounded to the slider step and clamped to the floor's range). Floors without a time and the
 * floors' on/off switches are untouched. An explicit button press or command, so it overwrites.
 */
public final class AutoKickApi {

    private AutoKickApi() {
    }

    /** One populate run's outcome, for the command/button to report back to him. */
    public record PopulateResult(String playerName, int floorsSet, int floorsNoData, int floorsAlreadySet) {
    }

    /** What only a joiner's whole profile says: their finished runs on the floor, and whether {@code item} ("" when none is asked for) is worn, carried or stored, null when the profile hides its items. */
    record Joiner(long runs, String item, Boolean hasItem) {
    }

    /** {@code name}'s runs on {@code floor}, and {@code item} ("" for none) looked for in everything they own. Fails when they cannot be looked up. */
    static CompletableFuture<Joiner> joiner(String name, AutoKickConfig.Floor floor, String item) {
        return ProfileViewerApi.resolve(name).thenCompose(player -> ProfileViewerApi.fetchProfiles(player.uuid(), false, true)).thenComposeAsync(result -> {
            SbProfile profile = SbProfile.dungeonProfile(result.profiles());
            if (profile == null) {
                throw new ProfileViewerApi.ApiException("No SkyBlock profile.");
            }
            SbProfile.Floor f = (floor.master() ? profile.dungeons.master() : profile.dungeons.normal()).get(floor.number());
            long runs = f == null ? 0 : f.completions();
            String asked = item.isEmpty() || !isItem(item) ? "" : item;
            return asked.isEmpty() || !profile.inventoryApi ? CompletableFuture.completedFuture(new Joiner(runs, asked, null))
                    : profile.inventories().thenApply(inv -> new Joiner(runs, asked, has(inv, asked)));
        }, ProfileViewerApi.EXECUTOR);
    }

    private static boolean has(SbProfile.Inventories inv, String item) {
        return Stream.of(Stream.of(inv.inventory(), inv.armor(), inv.equipment(), inv.personalVault()), inv.enderChest().stream(),
                        inv.backpacks().stream().map(SbProfile.Backpack::items), inv.wardrobe().stream(), inv.accessories().stream())
                .flatMap(lists -> lists).flatMap(List::stream).anyMatch(stack -> named(stack.getHoverName().getString(), item));
    }

    private static boolean named(String name, String part) {
        return name.toLowerCase(Locale.ROOT).contains(part.toLowerCase(Locale.ROOT));
    }

    /** Whether some SkyBlock item has {@code part} in its name: a mistyped one, or any while the item list cannot be read, is not asked for. The first call reads that list from disk, so never on the render thread. */
    public static boolean isItem(String part) {
        return SkyblockItemRepository.getItems().stream().anyMatch(i -> named(i.name(), part));
    }

    /** @param nameOrBlank a player's IGN, or blank/null for "look up my own profile". */
    public static CompletableFuture<PopulateResult> populate(String nameOrBlank) {
        String trimmed = nameOrBlank == null ? "" : nameOrBlank.trim();
        CompletableFuture<ProfileViewerApi.ResolvedPlayer> resolved;
        if (trimmed.isEmpty()) {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) {
                return CompletableFuture.failedFuture(new ProfileViewerApi.ApiException("Not logged into a world - can't tell who \"you\" are."));
            }
            // No network round-trip needed to know your own name/uuid - same as AutoKickFeature's own
            // "never kick the local player" check reads it.
            resolved = CompletableFuture.completedFuture(
                    new ProfileViewerApi.ResolvedPlayer(client.player.getUUID(), client.player.getGameProfile().name()));
        } else {
            resolved = ProfileViewerApi.resolve(trimmed);
        }
        return resolved.thenCompose(player -> ProfileViewerApi.fetchProfiles(player.uuid(), false)
                .thenApply(result -> apply(player.name(), result)));
    }

    private static PopulateResult apply(String playerName, ProfileViewerApi.ProfilesResult result) {
        List<SbProfile> profiles = result.profiles();
        // The selected profile, or the one with the most Catacombs XP when none is selected or the selected one
        // has no dungeon data - the same rule the Party Finder stats use (SbProfile.dungeonProfile).
        SbProfile profile = SbProfile.dungeonProfile(profiles);

        AutoKickConfig cfg = AutoKickConfig.getInstance();
        int set = 0;
        int noData = 0;
        int alreadySet = 0;

        if (profile == null) {
            noData = AutoKickConfig.Floor.values().length;
        } else {
            // Every floor always has a time (30 s up to its own top), so there are no blanks to fill: a populate is an explicit
            // press and sets every floor the profile has an S+ time on, clamped into that floor's range.
            for (AutoKickConfig.Floor floor : AutoKickConfig.Floor.values()) {
                Map<Integer, SbProfile.Floor> floors = floor.master() ? profile.dungeons.master() : profile.dungeons.normal();
                SbProfile.Floor f = floors.get(floor.number());
                int seconds = f == null ? 0 : populatedSeconds(f.fastestSPlus(), AutoKickConfig.SLIDER_STEP_SECONDS, floor);
                if (seconds > 0) {
                    cfg.setTargetSeconds(floor, seconds);
                    set++;
                } else {
                    noData++;
                }
            }
            if (set > 0) {
                cfg.save();
            }
        }

        return new PopulateResult(playerName, set, noData, alreadySet);
    }

    /** How much slower than his own PB a populated floor's limit is. */
    public static final int POPULATE_MARGIN_SECONDS = 20;

    /**
     * The slider value Populate gives a floor: the PB ({@code pbMillis}) plus {@link #POPULATE_MARGIN_SECONDS}, rounded
     * to the nearest multiple of {@code stepSeconds} (half up) and clamped into the floor's range; 0 when there is no PB.
     * 2:37.4 + 20 s = 2:57.4 reads 2:57 on a 1 s step and 2:55 on a 5 s step.
     */
    public static int populatedSeconds(long pbMillis, int stepSeconds, AutoKickConfig.Floor floor) {
        if (pbMillis <= 0) {
            return 0;
        }
        int step = Math.max(1, stepSeconds);
        long totalMs = pbMillis + POPULATE_MARGIN_SECONDS * 1000L;
        long stepMs = step * 1000L;
        long rounded = Math.floorDiv(totalMs + stepMs / 2, stepMs) * step;
        int max = floor == null ? Integer.MAX_VALUE : floor.maxSeconds();
        return (int) Math.max(AutoKickConfig.MIN_TARGET_SECONDS, Math.min(max, rounded));
    }

    /** A profile's {@code fastest_time_s} (milliseconds) as whole seconds, rounded up; 0 stays 0 (no clear). */
    public static long targetSecondsFromMillis(long ms) {
        return ms <= 0 ? 0L : (ms + 999) / 1000;
    }
}
