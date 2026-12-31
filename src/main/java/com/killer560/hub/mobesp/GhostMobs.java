package com.killer560.hub.mobesp;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.PlayerKind;
import com.killer560.hub.util.RightClick;
import com.killer560.hub.util.ServerLag;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Giant;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;

/**
 * Mobs that are dead although their body still stands. The server tells only the clients it tracks a mob for about its
 * death, and a player who warps in is not tracking yet when his cast lands, so the body stays on his screen for good.
 * Silence alone proves nothing (an idle mob sends one move in 60 ticks, one not woken yet sends none). A body is dead on
 * one of three proofs, none of which marked a live mob in 198 recorded sessions:
 * <ul>
 * <li>its death sound: every player near gets it, played at the mob's exact spot, and a death this client is told about
 * shows in the mob's own packets by the next tick;</li>
 * <li>{@link #NO_HIT_CASTS} blasts of his in a row that reached it and hit nobody (the hit line comes with the blast's
 * sound), with no packet about it since the first;</li>
 * <li>the dungeon map: a STARRED mob in a room shown cleared, silent since well before the clear or while he stood near.</li>
 * </ul>
 * Any packet about the body or its tag brings both back. Whatever picks a target asks {@link #dead}, setting on or off;
 * {@link #hidden} is Hide Ghost Mobs, for what is drawn. The boss and the dungeon sim are never judged.
 */
public final class GhostMobs {

    private static final Logger LOGGER = ModLog.get("killer560smod-ghostmobs");
    private static final long NEVER = Long.MIN_VALUE / 2;
    /** Census only: gaps between two packets of one entity longer than this are counted. */
    private static final int LONG_GAP = 200;
    private static final int SCAN_EVERY = 10;
    /** Ticks a death sound waits for the packets of a death this client is told about. */
    private static final int DEATH_WAIT = 2;
    /** A sound's spot is the mob's cut down to an eighth of a block. */
    private static final double SOUND_GRID = 0.16;
    /** How far from a blast's center a mob is surely hit: the real 6 blocks less one. */
    private static final double BLAST = 5.0;
    /** The center of a Wither Impact above his feet. */
    private static final double BLAST_ABOVE_FEET = 0.9;
    /** Blasts in a row that reached a mob and hit nobody before it is dead. */
    public static final int NO_HIT_CASTS = 2;
    /** A cast is answered within this many ticks (or the round trip), plus the server's own stall. */
    private static final int ANSWER_TICKS = 12;
    /** A burst this near the last spot of his bat is that bat's. */
    private static final double BAT_BURST = 4.5;
    /** Cleared room: silent this long in all, and at least this long already when the room was first seen cleared... */
    private static final int QUIET = 100;
    private static final int QUIET_BEFORE = 20;
    /** ...or silent for {@link #QUIET} since the clear with him this near, where an idle mob's own move would have come. */
    private static final double NEAR = 24.0;

    /** Entity id -> client tick it was last heard of. All of these are cleared on a world change and out of a dungeon. */
    private static final Int2LongOpenHashMap HEARD = new Int2LongOpenHashMap();
    /** Room (its lowest map tile, or the off-map key) -> client tick it was first seen cleared; at most one per room. */
    private static final Long2LongOpenHashMap CLEARED_AT = new Long2LongOpenHashMap();
    /** Starred mob in a cleared room -> client tick since when he has been near it. */
    private static final Int2LongOpenHashMap NEAR_SINCE = new Int2LongOpenHashMap();
    /** Ids of the dead bodies and their tags. */
    private static final IntOpenHashSet GHOSTS = new IntOpenHashSet();
    /** Dead body -> its tag, and that tag -> the body. */
    private static final Int2IntOpenHashMap PARTNER = new Int2IntOpenHashMap();
    /** Mob whose death sound played -> client tick of it, until the packets of a normal death would have come. */
    private static final Int2LongOpenHashMap DYING = new Int2LongOpenHashMap();
    /** Mob -> the blasts of his in a row that reached it and hit nobody. */
    private static final Int2ObjectOpenHashMap<NoHit> NO_HIT = new Int2ObjectOpenHashMap<>();
    /** Bursts of the last few ticks that may be his sceptre's bats. */
    private static final ArrayDeque<Burst> BURSTS = new ArrayDeque<>();

    private record NoHit(long since, int casts, Vec3 at) {
    }

    private static final class Burst {
        final long tick = now;
        final Vec3 at;
        boolean hit;

        Burst(Vec3 at) {
            this.at = at;
        }
    }

    static {
        HEARD.defaultReturnValue(-1L);
        CLEARED_AT.defaultReturnValue(-1L);
        NEAR_SINCE.defaultReturnValue(-1L);
        PARTNER.defaultReturnValue(-1);
    }

    private static long now;
    private static boolean active;
    private static boolean hide;
    private static boolean testInSim;
    private static Object level;
    private static int uses;
    private static long usedAt = NEVER;
    private static long usedLag;
    private static long implosionHitAt = NEVER;
    /** A hit line has come since the game started. Until then a blast without one says nothing. */
    private static boolean hitLines;
    // Census of this world (diagnostic): longest packet gap, gaps past 60 and LONG_GAP ticks, bodies marked dead, heard again, removed.
    private static int maxGap;
    private static int gapsOver60;
    private static int gapsOverLong;
    private static int flagged;
    private static int heardAgain;
    private static int removed;

    private GhostMobs() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("GhostMobs", GhostMobs::tick));
        ChatObserver.subscribe(GhostMobs::onChat);
        PingTracker.register();
        PingTracker.addDemand(DungeonState::isInDungeon);
    }

    /** True when {@code e} is a dead mob's body or tag, whatever the setting: no feature targets or counts it. */
    public static boolean dead(Entity e) {
        return !GHOSTS.isEmpty() && GHOSTS.contains(e.getId());
    }

    /** {@link #dead} with Hide Ghost Mobs on: not drawn or highlighted. */
    public static boolean hidden(Entity e) {
        return hide && dead(e);
    }

    /** Where the last blast went off for a body that is dead only because his blasts hit nobody; null for any other. */
    public static Vec3 noHitFrom(Entity e) {
        NoHit n = dead(e) ? NO_HIT.get(e.getId()) : null;
        return n == null || n.casts() < NO_HIT_CASTS ? null : n.at();
    }

    /** One more try at a {@link #noHitFrom} body, from another spot: alive again, and dead at the next blast that hits nobody. */
    public static void tryAgain(Entity e) {
        Vec3 from = noHitFrom(e);
        if (from != null) {
            unmark(e.getId());
            NO_HIT.put(e.getId(), new NoHit(now, NO_HIT_CASTS - 1, from));
        }
    }

    /** A packet about entity {@code id} was handled (client thread). */
    public static void heard(int id) {
        if (!active) {
            return;
        }
        long prev = HEARD.put(id, now);
        DYING.remove(id);
        int gap = prev < 0 ? 0 : (int) (now - prev);
        maxGap = Math.max(maxGap, gap);
        if (gap > 60) {
            gapsOver60++;
        }
        if (gap > LONG_GAP) {
            gapsOverLong++;
        }
        if (unmark(id)) {
            heardAgain++;
            LOGGER.info("[GhostMobs] #{} heard again after {} ticks: a real mob, shown again", id, gap);
        }
    }

    /** The server told this client about the death itself: the body falls and goes by itself. */
    public static void died(int id) {
        if (active) {
            DYING.remove(id);
            unmark(id);
        }
    }

    /** The server removed entity {@code id}: its clock ends (a mob that walks back in starts a fresh one). */
    public static void removed(int id) {
        if (!active) {
            return;
        }
        HEARD.remove(id);
        DYING.remove(id);
        NO_HIT.remove(id);
        if (GHOSTS.remove(id)) {
            removed++;
        }
    }

    private static boolean unmark(int id) {
        if (GHOSTS.isEmpty() || !GHOSTS.remove(id)) {
            return false;
        }
        GHOSTS.remove(PARTNER.get(id));
        return true;
    }

    public static void onSound(ClientboundSoundPacket p) {
        if (!active || p.getVolume() < 0.99f) {
            return;   // quieter ones are effects (the death sound of a zombie at volume 0.2)
        }
        String path = p.getSound().value().location().getPath();
        boolean death = path.startsWith("entity.") && path.endsWith(".death");
        if (!death && !path.equals("entity.generic.explode") || DungeonModel.isInBoss()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return;
        }
        Vec3 at = new Vec3(p.getX(), p.getY(), p.getZ());
        if (death) {
            deathSound(client, path.substring("entity.".length(), path.length() - ".death".length()), at);
        } else if (Math.abs(p.getPitch() - 1.0f) > 0.001f) {
            BURSTS.add(new Burst(at));   // a bat's burst has a random pitch
            while (now - BURSTS.peek().tick > ANSWER_TICKS) {
                BURSTS.poll();
            }
        } else if (sameSpot(client.player.position(), at, 0.2)
                && now - usedAt <= PingTracker.answerTicks(ANSWER_TICKS) + ServerLag.ticksSince(usedLag)) {
            boolean hit = now - implosionHitAt <= 1;   // its line comes just before the sound
            implosionHitAt = NEVER;
            blast(client, client.player.position().add(0, BLAST_ABOVE_FEET, 0), now, hit);   // the sound's spot is cut down
        }
    }

    private static void onChat(Component message) {
        if (!active) {
            return;
        }
        String line = ChatObserver.strip(message);
        if (line.startsWith("Your Implosion hit ")) {
            hitLines = true;
            implosionHitAt = now;
        } else if (line.startsWith("Your Spirit Sceptre hit ")) {
            hitLines = true;
            for (Burst b : BURSTS) {   // the line does not say which bat, so it speaks for every one of these ticks
                b.hit |= now - b.tick <= 2;
            }
        }
    }

    /** From the bat log, a few ticks after a sceptre bat of his went off, last seen at {@code last}. */
    public static void batWentOff(Vec3 last) {
        Minecraft client = Minecraft.getInstance();
        Burst his = null;
        for (Burst b : BURSTS) {
            if (b.at.distanceTo(last) < (his == null ? BAT_BURST : his.at.distanceTo(last))) {
                his = b;
            }
        }
        if (his != null && active && client.level != null && client.player != null) {
            BURSTS.remove(his);
            blast(client, his.at, his.tick, his.hit);
        }
    }

    private static boolean sameSpot(Vec3 a, Vec3 b, double off) {
        return Math.abs(a.x - b.x) <= off && Math.abs(a.y - b.y) <= off && Math.abs(a.z - b.z) <= off;
    }

    /** {@code type} died at {@code at}: the only body the server last put there is dying. */
    private static void deathSound(Minecraft client, String type, Vec3 at) {
        Entity mob = null;
        // A moving body is drawn behind the server's own position, which the match below is made on.
        for (Entity e : client.level.getEntities(client.player, new AABB(at, at).inflate(4.0),
                e -> e instanceof LivingEntity && !(e instanceof ArmorStand))) {
            if (!sameSpot(e.getPositionCodec().getBase(), at, SOUND_GRID)) {
                continue;
            }
            if (mob != null) {
                return;   // two on one spot: either may be the one
            }
            mob = e;
        }
        if (mob == null || !mob.isAlive() || mob.isPassenger() || PlayerKind.isRealPlayer(mob) || dead(mob)) {
            return;
        }
        String body = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).getPath();
        if (type.equals("player") || body.equals(type) || body.endsWith("_" + type)) {
            DYING.put(mob.getId(), now);
        }
    }

    /** A blast of his went off at {@code at}, and the server said whether it hit anybody. */
    private static void blast(Minecraft client, Vec3 at, long tick, boolean hit) {
        if (!hitLines || DungeonModel.isInBoss() || com.killer560.hub.modules.Modules.installed("bloodcamp")
                && com.killer560.hub.bloodcamp.BloodCampFeature.inBloodRoomTile(at)) {
            return;
        }
        for (Entity e : client.level.getEntities(client.player, new AABB(at, at).inflate(BLAST), GhostMobs::hittable)) {
            int id = e.getId();
            if (e.getBoundingBox().distanceToSqr(at) > BLAST * BLAST) {
                continue;
            }
            if (hit) {
                NO_HIT.remove(id);
                continue;
            }
            ArmorStand tag = MobEspFeature.ownTag(client, e);
            if (tag == null && !MobEspFeature.KNOWN_STARRED.contains(id)
                    && !MobEspFeature.isMinibossName(e.getName().getString())) {
                continue;   // an NPC or a decoration: nothing to kill
            }
            NoHit n = NO_HIT.get(id);
            if (n == null || HEARD.get(id) >= n.since() || tag != null && HEARD.get(tag.getId()) >= n.since()) {
                n = new NoHit(tick, 0, at);
            }
            n = new NoHit(n.since(), n.casts() + 1, at);
            NO_HIT.put(id, n);
            if (n.casts() >= NO_HIT_CASTS) {
                mark(client, e, tag, "in reach of " + n.casts() + " blasts in a row that hit nobody");
            }
        }
    }

    /** What a blast hurts, as far as is proven (the blaze puzzle's blazes and the bosses are not). */
    private static boolean hittable(Entity e) {
        return e instanceof LivingEntity && e.isAlive() && !e.isInvisible() && !e.isPassenger()
                && !(e instanceof ArmorStand || e instanceof Bat || e instanceof Blaze || e instanceof WitherBoss
                || e instanceof Giant) && !PlayerKind.isRealPlayer(e) && !dead(e);
    }

    private static void mark(Minecraft client, Entity body, ArmorStand tag, String why) {
        int id = body.getId();
        if (tag != null) {
            GHOSTS.add(tag.getId());
            PARTNER.put(id, tag.getId());
            PARTNER.put(tag.getId(), id);
        }
        if (GHOSTS.add(id)) {
            flagged++;
            LOGGER.info("[GhostMobs] #{} {} at {} blocks is dead: {} (its last packet {} ticks ago)", id,
                    (tag == null ? body : tag).getName().getString(), (int) body.distanceTo(client.player), why,
                    now - HEARD.get(id));
        }
    }

    private static void tick(Minecraft client) {
        now++;
        if (client.level != level) {
            census();
            level = client.level;
        }
        hide = MobEspConfig.getInstance().isHideGhostMobs();
        boolean want = client.level != null && client.player != null && DungeonState.isInDungeon()
                && (testInSim || !DungeonState.isRoomSim() && !DungeonState.isSimOverrideActive());
        if (!want) {
            if (active) {
                census();
            }
            return;
        }
        active = true;
        if (uses != RightClick.itemUsesSent()) {
            uses = RightClick.itemUsesSent();
            usedAt = now;
            usedLag = ServerLag.mark();
        }
        if (!DYING.isEmpty()) {
            settleDeaths(client);
        }
        if (now % SCAN_EVERY != 0) {
            return;
        }
        boolean judge = noteClearedRooms() && !DungeonModel.isInBoss();
        for (Entity e : client.level.entitiesForRendering()) {
            if (!(e instanceof LivingEntity) || e == client.player || e.isPassenger() || PlayerKind.isRealPlayer(e)) {
                continue;
            }
            int id = e.getId();
            if (HEARD.get(id) < 0L) {
                HEARD.put(id, now);
            } else if (judge && !GHOSTS.contains(id)) {
                judge(client, e, id);
            }
        }
        if (now % 200 == 0) {
            HEARD.keySet().removeIf(i -> client.level.getEntity(i) == null);
            NEAR_SINCE.keySet().removeIf(i -> client.level.getEntity(i) == null);
            NO_HIT.keySet().removeIf(i -> client.level.getEntity(i) == null);
            GHOSTS.removeIf(i -> client.level.getEntity(i) == null);
        }
    }

    private static void settleDeaths(Minecraft client) {
        for (var it = DYING.int2LongEntrySet().iterator(); it.hasNext(); ) {
            var death = it.next();
            if (now - death.getLongValue() < DEATH_WAIT) {
                continue;
            }
            Entity e = client.level.getEntity(death.getIntKey());
            it.remove();
            if (e != null && e.isAlive()) {
                mark(client, e, MobEspFeature.ownTag(client, e), "its death sound played at its spot");
            }
        }
    }

    /** Records the first tick each room reads cleared; true when any room has. */
    private static boolean noteClearedRooms() {
        DungeonLayout layout = DungeonLayout.current();
        for (int r = 0; r < layout.roomCount(); r++) {
            if (MobEspFeature.roomCleared(r)) {
                CLEARED_AT.putIfAbsent(roomId(layout, r), now);
            }
        }
        if (!MobEspFeature.TEST_CLEARED_ROOMS.isEmpty()) {
            for (long k : MobEspFeature.TEST_CLEARED_ROOMS) {
                CLEARED_AT.putIfAbsent(k, now);
            }
        }
        return !CLEARED_AT.isEmpty();
    }

    /** A room key that stays the same while the map renumbers its rooms: the room's lowest tile (off-map keys as they are). */
    private static long roomId(DungeonLayout layout, long room) {
        int[] tiles = room >= 0 && room < layout.roomCount() ? layout.tiles((int) room) : null;
        if (tiles == null || tiles.length == 0) {
            return room;
        }
        int min = tiles[0];
        for (int t : tiles) {
            min = Math.min(min, t);
        }
        return min;
    }

    /** The map's proof, for a starred tag (with its body) or a remembered starred body. */
    private static void judge(Minecraft client, Entity e, int id) {
        ArmorStand tag = null;
        Entity body = e;
        if (e instanceof ArmorStand stand) {
            String name = MobEspFeature.starredName(stand);
            if (name == null) {
                return;
            }
            tag = stand;
            body = MobEspFeature.resolveMob(client, stand, name);
        } else if (!MobEspFeature.KNOWN_STARRED.contains(id)) {
            return;
        }
        long room = MobEspFeature.roomKey(e.getX(), e.getZ());
        long clearedAt = MobEspFeature.roomCleared(room) ? CLEARED_AT.get(roomId(DungeonLayout.current(), room)) : -1L;
        if (clearedAt < 0L) {
            return;
        }
        if (e.distanceToSqr(client.player) > NEAR * NEAR) {
            NEAR_SINCE.remove(id);
        } else {
            NEAR_SINCE.putIfAbsent(id, now);
        }
        long near = NEAR_SINCE.get(id);
        long heard = body == null ? HEARD.get(id) : Math.max(HEARD.get(id), HEARD.get(body.getId()));
        // A miniboss is not part of the clear in every room, so only standing near it proves anything.
        boolean before = clearedAt - heard >= QUIET_BEFORE && now - heard >= QUIET
                && (body == null || !MobEspFeature.isMinibossName(body.getName().getString()));
        if (before || near >= 0L && now - Math.max(near, Math.max(heard, clearedAt)) >= QUIET) {
            mark(client, body == null ? e : body, body == null ? null : tag,
                    "silent in a room cleared " + (now - clearedAt) + " ticks ago");
        }
    }

    /** One line per dungeon world (the evidence for the rules), then a clean slate. */
    private static void census() {
        if (active && !HEARD.isEmpty()) {
            LOGGER.info("[GhostMobs] census: {} entities heard; longest gap between packets {} ticks, {} gaps over 60,"
                            + " {} over {}; {} rooms cleared; {} dead bodies found, {} heard again (false), {} removed by the"
                            + " server", HEARD.size(), maxGap, gapsOver60, gapsOverLong, LONG_GAP, CLEARED_AT.size(), flagged,
                    heardAgain, removed);
        }
        active = false;
        HEARD.clear();
        GHOSTS.clear();
        PARTNER.clear();
        CLEARED_AT.clear();
        NEAR_SINCE.clear();
        DYING.clear();
        NO_HIT.clear();
        BURSTS.clear();
        maxGap = gapsOver60 = gapsOverLong = flagged = heardAgain = removed = 0;
    }

    /** Testkit: judge in the dungeon sim too. */
    public static void setTestInSim(boolean on) {
        testInSim = on;
    }

    /** Testkit: ids of the dead bodies and tags now, and the census counters {flagged, heardAgain, removed}. */
    public static int[] ghostIdsForTest() {
        return GHOSTS.toIntArray();
    }

    public static int[] countsForTest() {
        return new int[] {flagged, heardAgain, removed};
    }
}
