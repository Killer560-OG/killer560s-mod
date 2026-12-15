package com.killer560.hub.denicker;

import com.killer560.hub.denicker.DenickLogic.Guess;
import com.killer560.hub.denicker.DenickLogic.Person;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.supporters.PlayerNameDisplay;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PlayerKind;
import com.killer560.hub.util.SkyblockGate;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Denicker: says which players around you are nicked and, when the data allows, who they probably are. Reads only what
 * the server already sends (the player list, your party's chat) plus public Mojang profiles through
 * {@link PlayerNames}; it never sends a packet and never guesses past {@link DenickLogic}'s signals.
 * <p>
 * Nicked: Hypixel gives a nicked player a version-1 (time-based) UUID, which no Mojang account has, so that alone decides it
 * with no lookup. A player whose signed skin blob names his own UUID and name is real, also with no lookup. Otherwise a
 * version-4 player is nicked when that UUID has no Mojang account, or one with another name. Other
 * versions are Hypixel's fake tab entries and NPCs (2 and 3) and are skipped; in a dungeon only the teammates the tab list
 * shows. Everyone is checked in the tick their tab entry appears, queued under Mojang's rate limit ({@link PlayerNames#checkAccountAsync}); findings are per lobby, verdicts kept ({@link DenickCache}).
 */
public final class DenickerFeature {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    private static final int MAX_SEEN = 2048;
    private static final int MAX_LOOKUPS = 12;

    /** One player in the world: the nick or real name, the base64 textures value and the dungeon class the tab shows. */
    public record Observed(UUID id, String name, String textures, String cls) {
    }

    /** Test hooks: where lines go, the account check and the skin lookup (defaults: chat, Mojang). */
    public static volatile Consumer<String> sink = line -> ModChat.send("Denicker", ModChat.text(line));
    public static volatile Check check = PlayerNames::checkAccountAsync;
    public static volatile BiConsumer<String, Consumer<String>> texturesLookup = PlayerNames::texturesAsync;

    @FunctionalInterface
    public interface Check {
        void run(UUID id, String shown, Consumer<Boolean> real);
    }

    private static final class Seen {
        final String name;
        String skin;
        String cls;
        Boolean nicked;
        boolean checking;
        boolean announced;
        /** When /denick <nick> gives up and says it found nothing (0 = nobody asked). */
        long retryUntil;
        Guess said;

        Seen(String name) {
            this.name = name;
        }
    }

    private static final Map<UUID, Seen> SEEN = new LinkedHashMap<>();
    /** Lowercase party name -> skin hash ("" when the lookup is pending or the account has no skin). */
    private static final Map<String, String> CANDIDATE_SKIN = new HashMap<>();
    /** Tab entries already noticed in this lobby; a new one is scanned in that tick. */
    private static final Set<UUID> KNOWN = new HashSet<>();
    private static Object world;
    private static boolean dirty;
    private static volatile Map<UUID, String> tags = Map.of();

    private DenickerFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DenickerFeature.tick", DenickerFeature::tick));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("denick")
                        .executes(ctx -> {
                            report(null);
                            return 1;
                        })
                        .then(ClientCommands.argument("nick", StringArgumentType.word()).executes(ctx -> {
                            report(StringArgumentType.getString(ctx, "nick"));
                            return 1;
                        })), () -> DenickerConfig.getInstance().isEnabled())));
        PlayerNameDisplay.nickTag = DenickerFeature::tagFor;
    }

    private static void reset() {
        SEEN.clear();
        KNOWN.clear();
        CANDIDATE_SKIN.clear();
        PlayerNames.cancelChecks();
        DenickCache.save();
        tags = Map.of();
    }

    /** The name tag text for a nicked player while tags are on, else null. Called per name tag per frame: one volatile read and a map get. */
    public static Component tagFor(UUID id) {
        String text = tags.get(id);
        return text == null ? null : PlayerNameDisplay.cached(text, false);
    }

    private static int tickCounter;

    private static String classNameOf(String name) {
        var c = PartyTracker.detectedClassOf(name);
        return c == null ? null : c.name();
    }

    private static void tick(Minecraft client) {
        if (client.level != world) {
            // A lobby or server switch keeps the connection: a new world is the only sign of it.
            world = client.level;
            reset();
        }
        DenickerConfig cfg = DenickerConfig.getInstance();
        if (!cfg.isEnabled() || !SkyblockGate.allows() || client.player == null || client.getConnection() == null) {
            if (!tags.isEmpty()) tags = Map.of();
            return;
        }
        boolean fresh = false;
        for (PlayerInfo info : client.getConnection().getOnlinePlayers()) fresh |= KNOWN.add(info.getProfile().id());
        boolean dungeon = com.killer560.hub.secrets.DungeonState.isInDungeon();
        // A dungeon teammate is only known once the tab names him, which can follow his entry: look more often there.
        if (++tickCounter % (dungeon ? 10 : 40) != 0 && !fresh && !dirty) return;
        DenickCache.load();
        if (tickCounter % 1200 == 0) DenickCache.save();
        Set<String> teammates = new HashSet<>();
        if (dungeon) PartyTracker.teammates().forEach(n -> teammates.add(n.toLowerCase(Locale.ROOT)));
        List<Observed> seen = new ArrayList<>();
        for (PlayerInfo info : client.getConnection().getOnlinePlayers()) {
            GameProfile profile = info.getProfile();
            if (profile == null || !PlayerKind.isPersonId(profile.id()) || !NAME.matcher(profile.name()).matches()) continue;
            if (profile.id().equals(client.player.getUUID())) continue;
            if (dungeon && !teammates.contains(profile.name().toLowerCase(Locale.ROOT))) continue;
            // Only a signed blob counts: the client draws no other, and only Mojang's signature makes its names proof.
            String textures = null;
            for (var p : profile.properties().get("textures")) if (p.signature() != null && !p.signature().isEmpty()) textures = p.value();
            seen.add(new Observed(profile.id(), profile.name(), textures, classNameOf(profile.name())));
        }
        scan(seen, PartyTracker.chatNames(), client.player.getGameProfile().name(), DenickerFeature::classNameOf);
        if (dirty) {
            dirty = false;
            rebuildTags(cfg.isTagNames());
        }
    }

    /** One pass over the players in the world; everything the feature decides happens here. */
    public static void scan(List<Observed> players, Collection<String> party, String self, Function<String, String> classOf) {
        if (SEEN.size() > MAX_SEEN) SEEN.clear();
        Set<String> present = new HashSet<>();
        present.add(self.toLowerCase(Locale.ROOT));
        for (Observed o : players) present.add(o.name().toLowerCase(Locale.ROOT));
        Set<String> partyLower = new HashSet<>();
        party.forEach(n -> partyLower.add(n.toLowerCase(Locale.ROOT)));
        // Party members first: they are who the lookups are for when a lobby is crowded.
        List<Observed> ordered = new ArrayList<>(players);
        ordered.sort((a, b) -> Boolean.compare(!partyLower.contains(a.name().toLowerCase(Locale.ROOT)), !partyLower.contains(b.name().toLowerCase(Locale.ROOT))));
        List<Observed> nicksNow = new ArrayList<>();
        for (Observed o : ordered) {
            Seen s = SEEN.computeIfAbsent(o.id(), id -> new Seen(o.name()));
            s.cls = o.cls();
            if (s.skin == null) s.skin = DenickLogic.skinHash(o.textures());
            if (s.nicked == null && o.id().version() == 1) {
                s.nicked = true;
                dirty = true;
            } else if (s.nicked == null && DenickLogic.ownBlob(o.id(), o.name(), o.textures())) {
                s.nicked = false;
            } else if (s.nicked == null && !s.checking) {
                Boolean cached = DenickCache.nicked(o.id(), o.name());
                if (cached != null) {
                    s.nicked = cached;
                    dirty = true;
                } else {
                    s.checking = true;
                    check.run(o.id(), o.name(), real -> {
                        s.checking = false;
                        s.nicked = !real;
                        DenickCache.put(o.id(), o.name(), !real);
                        dirty = true;
                    });
                }
            }
            if (Boolean.TRUE.equals(s.nicked)) nicksNow.add(o);
        }
        for (Observed o : nicksNow) {
            Seen s = SEEN.get(o.id());
            if (!s.announced) {
                s.announced = true;
                sink.accept("Nicked player detected: " + s.name);
                dirty = true;
            }
        }
        if (nicksNow.isEmpty()) return;
        List<String> missingNames = new ArrayList<>();
        for (String n : party) {
            if (!present.contains(n.toLowerCase(Locale.ROOT))) missingNames.add(n);
        }
        List<Person> missing = new ArrayList<>();
        for (String n : missingNames) {
            String key = n.toLowerCase(Locale.ROOT);
            if (!CANDIDATE_SKIN.containsKey(key) && CANDIDATE_SKIN.size() < MAX_LOOKUPS) {
                CANDIDATE_SKIN.put(key, "");
                texturesLookup.accept(n, value -> {
                    String hash = DenickLogic.skinHash(value);
                    if (hash != null) CANDIDATE_SKIN.put(key, hash);
                    dirty = true;
                });
            }
            String skin = CANDIDATE_SKIN.get(key);
            missing.add(new Person(n, skin == null || skin.isEmpty() ? null : skin, classOf.apply(n)));
        }
        List<Person> nicks = new ArrayList<>();
        for (Observed o : nicksNow) nicks.add(new Person(o.name(), SEEN.get(o.id()).skin, o.cls()));
        Map<String, Guess> guesses = DenickLogic.resolve(nicks, missing);
        for (Observed o : nicksNow) {
            Seen s = SEEN.get(o.id());
            Guess g = guesses.get(s.name);
            if (g != null && !g.equals(s.said)) {
                s.said = g;
                s.retryUntil = 0;
                sink.accept(s.name + (g.certain() ? " is very likely " : " is probably ") + g.ign() + " (" + g.signals() + ")");
                dirty = true;
            } else if (g == null && s.retryUntil != 0 && System.currentTimeMillis() > s.retryUntil) {
                s.retryUntil = 0;
                sink.accept(s.name + ": real name unknown (the party list and skins leave no single match)");
            }
        }
    }

    private static void rebuildTags(boolean on) {
        Map<UUID, String> next = new HashMap<>();
        if (on) {
            SEEN.forEach((id, s) -> {
                if (Boolean.TRUE.equals(s.nicked)) {
                    next.put(id, s.said != null ? s.name + " §e[" + s.said.ign() + (s.said.certain() ? "" : "?") + "]"
                            : s.name + " §c[Nicked]");
                }
            });
        }
        tags = next;
    }

    /** /denick and /denick <nick>: the current findings, or look again for one nick. */
    private static void report(String nick) {
        if (!DenickerConfig.getInstance().isEnabled()) {
            sink.accept("Denicker is off. Turn it on in its menu card.");
            return;
        }
        boolean any = false;
        for (Seen s : SEEN.values()) {
            if (!Boolean.TRUE.equals(s.nicked) || nick != null && !s.name.equalsIgnoreCase(nick)) continue;
            any = true;
            if (nick != null) {
                s.said = null;
                s.retryUntil = System.currentTimeMillis() + 6000;
                CANDIDATE_SKIN.clear();
                sink.accept("Looking again for " + s.name + "...");
            } else {
                sink.accept(s.name + (s.said == null ? ": real name unknown"
                        : (s.said.certain() ? " is very likely " : " is probably ") + s.said.ign() + " (" + s.said.signals() + ")"));
            }
        }
        if (!any) sink.accept(nick == null ? "No nicked players seen." : nick + " is not a nicked player seen here.");
    }

    /** Test hook: the guess said for a nick name, or null. */
    public static Guess saidFor(String nick) {
        for (Seen s : SEEN.values()) if (s.name.equalsIgnoreCase(nick)) return s.said;
        return null;
    }

    /** Test hook: whether a player was found nicked (null = not decided yet). */
    public static Boolean nickedFor(String name) {
        for (Seen s : SEEN.values()) if (s.name.equalsIgnoreCase(name)) return s.nicked;
        return null;
    }

    public static void resetForTest() {
        reset();
        DenickCache.clearForTest();
        dirty = false;
    }
}
