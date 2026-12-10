package com.killer560.hub.supporters;

import com.killer560.hub.namechanger.NameChangerFeature;
import com.killer560.hub.namechanger.NameColor;
import com.killer560.hub.players.PlayerNames;
import net.minecraft.network.chat.Component;

import java.util.UUID;

/**
 * Single chokepoint for what is painted instead of a player's real name. Name Changer maps on the REAL ign, so the
 * supporter name must not be substituted upstream of it.
 * <p>
 * Precedence, most specific first:
 * <ol>
 *   <li>Your own name set in Name Changer ({@link SupportersFeature#isSelfOverridden}): returns {@code null} so the
 *       Font-level rewrite does the work.</li>
 *   <li>A manual Name Changer rename for this player's real ign.</li>
 *   <li>Their shared supporter cosmetic name, if any.</li>
 * </ol>
 */
public final class PlayerNameDisplay {

    private PlayerNameDisplay() {
    }

    /** Set by the Denicker: the tag text for a nicked player, or null. */
    public static volatile java.util.function.Function<UUID, Component> nickTag = id -> null;

    /** @return the Component to paint instead of {@code id}'s real name, or {@code null} to leave it. */
    public static Component displayNameFor(UUID id) {
        if (id == null) return null;
        if (SupportersFeature.isSelfOverridden(id)) return null;
        // Asked every frame per nametag: look up the IGN only when a mapping could apply.
        String mapped = NameChangerFeature.mappingsOn() ? NameChangerFeature.mappingDisplayFor(PlayerNames.nameFor(id)) : null;
        if (mapped != null) return cached(mapped, false);
        Component nick = nickTag.apply(id);
        if (nick != null) return nick;
        return SupportersFeature.displayNameFor(id);
    }

    private static final java.util.Map<String, Component> LITERALS = new java.util.HashMap<>();
    private static final java.util.Map<String, Component> DECODED = new java.util.HashMap<>();

    /**
     * One reused Component per display text, so its visual order and the Name Changer / Name Animation scan caches
     * survive between frames. {@code decoded}: via {@link NameColor#toComponent} (the {@code §x} hex escape), else literal.
     */
    public static Component cached(String text, boolean decoded) {
        java.util.Map<String, Component> m = decoded ? DECODED : LITERALS;
        synchronized (m) {
            Component c = m.get(text);
            if (c == null) {
                if (m.size() >= 512) {
                    m.clear();
                }
                c = decoded ? NameColor.toComponent(text) : Component.literal(text);
                m.put(text, c);
            }
            return c;
        }
    }

    /**
     * Full model scale: your own size for you (never the relay's copy), others' shared scale times "Others' Size".
     * NPC players (version-2 UUIDs) are left alone.
     */
    public static float modelScaleFor(UUID id, boolean localPlayer) {
        SupportersConfig cfg = SupportersConfig.getInstance();
        if (localPlayer) return cfg.getOwnScale();
        return id != null && id.version() == 2 ? 1.0f : SupportersFeature.scaleFor(id) * cfg.getOthersScale();
    }

    /** @return the text for a chat line's sender position, or {@code null}; same precedence as {@link #displayNameFor}. */
    public static String findChatSender(String candidateIgn) {
        if (candidateIgn == null || candidateIgn.isEmpty()) return null;
        String mapped = NameChangerFeature.mappingDisplayFor(candidateIgn);
        if (mapped != null) return mapped;
        SupportersFeature.ChatMatch match = SupportersFeature.findChatSender(candidateIgn);
        return match == null ? null : match.displayText();
    }
}
