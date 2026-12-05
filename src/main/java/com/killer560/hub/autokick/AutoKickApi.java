package com.killer560.hub.autokick;

import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.SbProfile;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Fills {@link AutoKickConfig}'s per-floor target times from the player's Hypixel S+ clear time (PB + 20 s, rounded to
 * the slider step and clamped to the floor's range). Reuses {@link ProfileViewerApi}; floors without a time and the
 * floors' on/off switches are untouched. An explicit button press or command, so it overwrites.
 */
public final class AutoKickApi {

    private AutoKickApi() {
    }

    /** One populate run's outcome, for the command/button to report back to him. */
    public record PopulateResult(String playerName, int floorsSet, int floorsNoData, int floorsAlreadySet) {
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
