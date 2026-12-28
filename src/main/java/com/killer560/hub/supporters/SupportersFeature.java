package com.killer560.hub.supporters;

import com.killer560.hub.namechanger.NameChangerConfig;
import com.killer560.hub.namechanger.NameColor;
import com.killer560.hub.players.PlayerNames;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Relay-provided display name and scale for supporters, shown on nametag, tab list and chat.
 * <p>
 * Everything keys on {@link UUID}, never the IGN text; the one exception is chat (no structured sender), which matches
 * the sender's exact CURRENT ign resolved via {@link PlayerNames}.
 * <p>
 * Self override: a name you set in Name Changer wins on your own screen ({@link #isSelfOverridden}); scale is unaffected.
 * <p>
 * Display text is built once per fetch in {@link #apply}, so the per-frame lookups are a map read and field reads.
 */
public final class SupportersFeature {

    /** {@code displayText} is {@code null} when the name is blank or trips {@link SlurFilter}: the real IGN shows, the scale stays. */
    private record Resolved(String displayText, float scale, com.killer560.hub.trail.TrailSpec trail, int[] fadeEnds,
                            String mob) {
    }

    /** What {@link SupportersChatRewriter} needs back for a matched sender. */
    record ChatMatch(UUID uuid, String displayText) {
    }

    private static volatile Map<UUID, Resolved> byUuid = Map.of();

    /** Shared by {@link #register} and {@link #refreshNow}. */
    private static final BiConsumer<Integer, List<SupporterEntry>> ON_FETCHED =
            (version, entries) -> {
                if (entries == null) checkSelf();
                else apply(version, entries, true);
            };

    private SupportersFeature() {
    }

    public static void register() {
        SupportersConfig.getInstance();
        SupportersCache.Loaded cached = SupportersCache.load();
        if (!cached.entries().isEmpty()) {
            apply(cached.version(), cached.entries(), false);
        }
        SupportersChatRewriter.register();
        SupportersFetcher.start(cached.entries().isEmpty() ? -1 : cached.version(), ON_FETCHED);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.end("SupportersStartupCheck", client -> SupportersAutoShare.tickStartupCheck()));
    }

    /** Re-fetches now instead of at the next poll (up to half an hour), after a successful save/clear. */
    public static void refreshNow() { SupportersFetcher.fetchNow(ON_FETCHED); }

    private static void apply(int version, List<SupporterEntry> entries, boolean persist) {
        Map<UUID, Resolved> map = new java.util.HashMap<>();
        List<Object[]> animated = new java.util.ArrayList<>();
        for (SupporterEntry e : entries) {
            String display = e.rawName().isEmpty() || SlurFilter.isBlocked(e.rawName())
                    ? null
                    : styled(e);
            int[] c = e.colors();
            int[] ends = c == null || c.length == 0 ? null : new int[]{c[0], c[c.length - 1]};
            map.put(e.uuid(), new Resolved(display, e.scale(), e.trail(), ends, e.mob()));
            if (display != null && e.animation() != null) {
                animated.add(new Object[]{display, e.animation()});
            }
        }
        byUuid = Map.copyOf(map);
        if (persist) checkSelf();
        // Wave/Pulse names are recolored at draw time (NameAnimation), recognized by these texts.
        com.killer560.hub.namechanger.NameAnimation.setShared(animated);
        if (persist) {
            SupportersCache.save(version, entries);
        }
    }

    private static void checkSelf() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getUser() != null && !byUuid.containsKey(mc.getUser().getProfileId())) SupportersAutoShare.selfMissing();
    }

    /** Whether {@code id} is in the fetched list at all (Song Tag shares only for supporters). */
    public static boolean isSupporter(UUID id) { return id != null && byUuid.containsKey(id); }

    public static int supporterCount() { return byUuid.size(); }

    /** Cheap pre-check so {@link SupportersChatRewriter} skips its regex in the common case. */
    static boolean cosmeticsActive() { return SupportersConfig.getInstance().isShowSupporterNames() && !byUuid.isEmpty(); }

    /** The Component to paint instead of {@code id}'s real name, or {@code null} to leave it (not shown, blocked, or self-overridden). */
    public static Component displayNameFor(UUID id) {
        if (id == null || !SupportersConfig.getInstance().isShowSupporterNames()) return null;
        Resolved r = byUuid.get(id);
        if (r == null || r.displayText() == null) return null;
        if (isSelfOverridden(id)) return null;
        // NameColor's decoder, not Component.literal: a shared fade is written in the §x hex escape vanilla misreads.
        return PlayerNameDisplay.cached(r.displayText(), true);
    }

    /** Render scale, {@code 1.0} when not a supporter or sizes are off. Visual only; never touches hitboxes. */
    public static float scaleFor(UUID id) {
        if (id == null || !SupportersConfig.getInstance().isShowSupporterSizes()) return 1.0f;
        Resolved r = byUuid.get(id);
        return r == null ? 1.0f : r.scale();
    }

    /** {@code id}'s shared trail or {@code null}; "Show Others' Trails" is the caller's check. */
    public static com.killer560.hub.trail.TrailSpec trailFor(UUID id) {
        Resolved r = id == null ? null : byUuid.get(id);
        return r == null ? null : r.trail();
    }

    /** The {@code MobSkins} id {@code id} shares, or {@code null}; "Show Others' Mobs" and the dungeon rule are the caller's. */
    public static String mobFor(UUID id) {
        Resolved r = id == null ? null : byUuid.get(id);
        return r == null ? null : r.mob();
    }

    /** First and last letter colors (0xRRGGBB) of the shared name for a trail's Name Fade, or {@code null}. */
    public static int[] nameFadeEndsFor(UUID id) {
        Resolved r = id == null ? null : byUuid.get(id);
        return r == null ? null : r.fadeEnds();
    }

    /**
     * Reverse of {@link #displayNameFor}, for outgoing {@code /party}/{@code /friend} commands
     * ({@link com.killer560.hub.namechanger.IdentityResolver}). Local knowledge only (ign cached in {@link PlayerNames}):
     * the command goes out now, so it never waits on a lookup.
     */
    public static String realIgnForDisplayName(String candidateDisplayName) {
        if (candidateDisplayName == null || candidateDisplayName.isEmpty() || !cosmeticsActive()) return null;
        for (Map.Entry<UUID, Resolved> entry : byUuid.entrySet()) {
            UUID uuid = entry.getKey();
            Resolved r = entry.getValue();
            if (r.displayText() == null || isSelfOverridden(uuid)) continue;
            String plain = NameColor.plain(r.displayText());
            if (plain != null && plain.equalsIgnoreCase(candidateDisplayName)) {
                String realIgn = PlayerNames.nameFor(uuid);
                if (realIgn != null) return realIgn;
            }
        }
        return null;
    }

    /**
     * Exact current IGN -> display text for supporters shown now (a local Name Changer rename wins and is skipped).
     * For {@link SupportersTabText}: Hypixel's tab rows are fake entries, so the UUID lookup never sees them.
     */
    static Map<String, String> shownByIgn() {
        if (!cosmeticsActive()) return Map.of();
        Map<String, String> out = new java.util.HashMap<>();
        for (Map.Entry<UUID, Resolved> entry : byUuid.entrySet()) {
            Resolved r = entry.getValue();
            if (r.displayText() == null || isSelfOverridden(entry.getKey())) continue;
            String ign = PlayerNames.nameFor(entry.getKey());
            if (ign == null || ign.isEmpty()
                    || com.killer560.hub.namechanger.NameChangerFeature.mappingDisplayFor(ign) != null) {
                continue;
            }
            out.put(ign, r.displayText());
        }
        return out;
    }

    /** The supporter whose CURRENT ign (not the vanity name) equals {@code candidateIgn}, ignoring case. */
    static ChatMatch findChatSender(String candidateIgn) {
        if (candidateIgn == null || candidateIgn.isEmpty()) return null;
        for (Map.Entry<UUID, Resolved> entry : byUuid.entrySet()) {
            UUID uuid = entry.getKey();
            String currentIgn = PlayerNames.nameFor(uuid);
            if (currentIgn == null || !currentIgn.equalsIgnoreCase(candidateIgn)) continue;
            Resolved r = entry.getValue();
            if (r.displayText() == null || isSelfOverridden(uuid)) {
                return null; // matched, but nothing to show
            }
            return new ChatMatch(uuid, r.displayText());
        }
        return null;
    }

    /** True for the local player with an own name set in Name Changer, which must win on their own screen. */
    static boolean isSelfOverridden(UUID id) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || id == null) return false;
        if (!id.equals(client.player.getGameProfile().id())) return false;
        NameChangerConfig cfg = NameChangerConfig.getInstance();
        return cfg.isEnabled() && cfg.isOwnNameEnabled() && !cfg.getOwnDisplayName().isEmpty();
    }

    /** The painted text: {@code &} codes as {@code §}, each letter in its shared true color if there are any. */
    static String styled(SupporterEntry e) {
        String text = colorize(e.rawName());
        int[] colors = e.colors();
        if (colors == null) return text;
        return NameColor.buildPerChar(text, NameColor.NONE, NameColor.NONE,
                i -> i < colors.length ? 0xFF000000 | colors[i] : NameColor.NONE);
    }

    /** {@code &} + a vanilla color/format code -> {@code §} + that code; names travel with {@code &}, never raw {@code §}. */
    public static String colorize(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '&' && i + 1 < s.length() && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(s.charAt(i + 1)) >= 0) {
                sb.append('§');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
