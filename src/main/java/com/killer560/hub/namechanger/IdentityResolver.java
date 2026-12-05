package com.killer560.hub.namechanger;

import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.supporters.SupportersFeature;
import net.minecraft.ChatFormatting;

import java.util.UUID;

/**
 * Resolves a typed nickname back to the REAL Minecraft ign before a party/friend command reaches Hypixel. Both sources
 * are local knowledge, never a network call (a command has to go out right now):
 * <ol>
 *   <li>A manual Name Changer rename you set for that player ({@link NameChangerConfig.Mapping}); {@code real} is the real
 *       ign already.</li>
 *   <li>Someone else's own shared cosmetic name (the supporters relay, {@link SupportersFeature}); their real ign comes
 *       from whatever {@link PlayerNames} already has cached, never fetched here.</li>
 * </ol>
 * If a nickname collides with a real account of the same name, {@link #resolve} never guesses: it reports both real igns
 * and {@link IdentityCommandFeature} turns that into a clickable "which one did you mean?" prompt.
 */
final class IdentityResolver {

    /** The shape every real Minecraft ign has. */
    private static final java.util.regex.Pattern POSSIBLE_IGN = java.util.regex.Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private IdentityResolver() {
    }

    /**
     * One resolution outcome for a typed name token.
     *
     * @param realIgn          the nickname's resolved real ign, or {@code null} if {@code typedText} isn't a
     *                         known nickname at all (nothing to rewrite - send it exactly as typed).
     * @param collisionRealIgn only set when a DIFFERENT, currently-known real account has this exact literal
     *                         name too - {@code realIgn} is still the nickname's own real ign in that case.
     *                         Also set (to the typed text itself) when a SUPPORTER display name matched and the
     *                         typed text could be an uncached real ign, so the player chooses instead.
     * @param typedText        the original typed token, unchanged.
     */
    record Resolution(String realIgn, String collisionRealIgn, String typedText) {

        boolean isCollision() { return collisionRealIgn != null; }

        /** @return true if this should be rewritten to {@link #realIgn} before sending - a unique nickname
         *  match that actually differs from what was typed. */
        boolean isRewrite() { return realIgn != null && collisionRealIgn == null && !realIgn.equalsIgnoreCase(typedText); }
    }

    static Resolution resolve(String typedName) {
        if (typedName == null || typedName.isBlank()) return new Resolution(null, null, typedName);
        String nicknameReal = mappingReal(typedName);
        boolean fromSupporter = false;
        if (nicknameReal == null) {
            nicknameReal = SupportersFeature.realIgnForDisplayName(typedName);
            fromSupporter = nicknameReal != null;
        }
        if (nicknameReal == null) return new Resolution(null, null, typedName);
        // Is there ALSO a different, currently-known real account with this exact literal name? Cache-only (never blocks).
        UUID literalUuid = PlayerNames.uuidFor(typedName);
        String literalReal = literalUuid == null ? null : PlayerNames.nameFor(literalUuid);
        if (literalReal != null && !literalReal.equalsIgnoreCase(nicknameReal)) {
            return new Resolution(nicknameReal, literalReal, typedName);
        }
        // A supporter's display name is chosen by ANOTHER player, so if what was typed could be an uncached real ign,
        // auto-rewriting would let that player redirect "/p Bob" to his own account: ask instead. Only a name no real
        // account can have is rewritten silently. Manual mappings are your own and keep rewriting.
        if (fromSupporter && literalReal == null && !nicknameReal.equalsIgnoreCase(typedName)
                && POSSIBLE_IGN.matcher(typedName).matches()) {
            return new Resolution(nicknameReal, typedName, typedName);
        }
        return new Resolution(nicknameReal, null, typedName);
    }

    /** {@code real} of the first enabled manual mapping whose (formatting-stripped) {@code display}
     *  case-insensitively equals {@code typedName} - first-added wins on a duplicate, same convention
     *  {@link NameTable} uses for render-time lookups. */
    private static String mappingReal(String typedName) {
        NameChangerConfig cfg = NameChangerConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isMappingsEnabled()) return null;
        for (NameChangerConfig.Mapping m : cfg.mappings()) {
            String plain = plainOf(m.display);
            if (plain != null && plain.equalsIgnoreCase(typedName) && m.real != null && !m.real.isBlank()) return m.real.trim();
        }
        return null;
    }

    private static String plainOf(String display) {
        return display == null ? null : ChatFormatting.stripFormatting(NameChangerFeature.colorize(display));
    }
}
