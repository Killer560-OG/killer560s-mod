package com.killer560.hub.denicker;

import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The pure part of the Denicker: which real name a nicked player most likely is. Signals, each only from data the
 * server already sent or a public Mojang profile: the party list names someone who is not in the world while exactly
 * one player is nicked ("party list", or paired by dungeon class when several are nicked), the nick wears the same
 * skin as one such missing party member ("skin match"), and the dungeon class agrees ("class"). Two signals that
 * agree make a guess certain; a conflict makes it no guess.
 */
public final class DenickLogic {

    /** A nicked player in the world (name = the nick) or a party member missing from it; skin and class may be null. */
    public record Person(String name, String skin, String cls) {
    }

    public record Guess(String ign, boolean certain, String signals) {
    }

    private DenickLogic() {
    }

    /** The skin texture's hash from a profile's base64 "textures" value, or null (no skin set, or unreadable). */
    public static String skinHash(String texturesValue) {
        if (texturesValue == null || texturesValue.isEmpty()) return null;
        try {
            String json = new String(Base64.getDecoder().decode(texturesValue), StandardCharsets.UTF_8);
            var skin = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures").getAsJsonObject("SKIN");
            String url = skin.get("url").getAsString();
            return url.substring(url.lastIndexOf('/') + 1);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** One guess per nick that has one, keyed by nick name. */
    public static Map<String, Guess> resolve(List<Person> nicks, List<Person> missing) {
        Map<String, Guess> out = new LinkedHashMap<>();
        for (Person n : nicks) {
            Person bySkin = only(missing, c -> n.skin() != null && n.skin().equals(c.skin()));
            Person byParty = null;
            boolean viaClass = false;
            if (nicks.size() == missing.size()) {
                if (nicks.size() == 1) {
                    byParty = missing.get(0);
                } else if (n.cls() != null) {
                    byParty = only(missing, c -> n.cls().equals(c.cls()));
                    viaClass = byParty != null && only(nicks, x -> n.cls().equals(x.cls())) != null;
                    if (!viaClass) byParty = null;
                }
            }
            if (bySkin != null && byParty != null && bySkin != byParty) continue;
            Person pick = bySkin != null ? bySkin : byParty;
            if (pick == null || n.cls() != null && pick.cls() != null && !n.cls().equals(pick.cls())) continue;
            List<String> signals = new ArrayList<>();
            if (byParty != null) signals.add(viaClass ? "party list and class" : "party list");
            if (bySkin != null) signals.add("skin match");
            if (!viaClass && n.cls() != null && n.cls().equals(pick.cls())) signals.add("class");
            out.put(n.name(), new Guess(pick.name(), signals.size() >= 2, String.join(" + ", signals)));
        }
        // Two nicks guessed as the same player: neither guess stands.
        Map<String, Integer> uses = new LinkedHashMap<>();
        out.values().forEach(g -> uses.merge(g.ign().toLowerCase(java.util.Locale.ROOT), 1, Integer::sum));
        out.values().removeIf(g -> uses.get(g.ign().toLowerCase(java.util.Locale.ROOT)) > 1);
        return out;
    }

    /** The one element matching, or null when none or several do. */
    private static Person only(List<Person> list, Predicate<Person> test) {
        Person hit = null;
        for (Person p : list) {
            if (test.test(p)) {
                if (hit != null) return null;
                hit = p;
            }
        }
        return hit;
    }
}
