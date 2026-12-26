package com.killer560.hub.leapcounter;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.splittimers.CoreArea;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Counts how many party members have spirit-leapt TO you while you stand on a leap spot in the F7/M7 boss. Polled once
 * per client tick from {@link LeapCounterFeature}; the public API ({@link #count()}, {@link #target()},
 * {@link #isComplete()}, {@link #reset()}, {@link #countSince(long)}) is what AP3's leap-detector node reads.
 * <p>
 * Hypixel prints "You have teleported to Name!" when YOU leap; everything is suppressed for 3 seconds after it, or
 * teammates already standing near your landing spot would be counted. Distances are compared squared against squared.
 * <h2>How an arrival is judged a leap</h2>
 * Every tracked teammate keeps a short ring of {@code (tick, position)} samples. A teammate counts when, on one tick,
 * they are within {@code radius} of you, not yet counted, and EITHER moved at least {@code jumpDistance} blocks since a
 * sample at most {@link #WINDOW_TICKS} ticks old that was itself outside the radius, OR just became tracked (an entity
 * outside the server's tracking range is not in the client level until re-added next to you). The window is several
 * ticks wide because a remote player's teleport is interpolated client-side over 3 ticks (snapped only past 64 blocks),
 * so a single-tick delta would see a third of a short leap. Sprinting is ~0.28 blocks/tick, under 7 blocks over 5 ticks
 * even at the speed cap, hence the default threshold of 8 and the outside-the-radius start. Anything that teleports a
 * teammate to you counts, an etherwarp landing included.
 * <h2>"Standing on a leap spot"</h2>
 * There are no spot coordinates: you are in a countable section (P3 S1-S4, the core once "The Core entrance is opening!"
 * moves the stage to S5, or P5 for the relic and then the mage) and not walking (own movement under {@link #STATIONARY_MAX_DELTA} blocks
 * that tick). Your position when the first leap lands is the anchor; moving more than {@code radius} from it, a section
 * change or your own leap resets the count. Sections come from {@link Floor7Tracker} (chat-driven stage between boxes).
 * <h2>The core</h2>
 * In the CORE section a leap from outside the core landing ANYWHERE in the core box counts, and walking inside it does
 * not reset the count.
 */
public final class LeapTracker {

    /** Where you can be leapt to. S1-S4 are Floor7Tracker's P3 stages, CORE its S5, RELIC then MAGE are P5. */
    public enum Section {
        S1, S2, S3, S4, CORE, RELIC, MAGE;

        public String label() {
            return switch (this) {
                case CORE -> "Core";
                case RELIC -> "Relic";
                case MAGE -> "Mage";
                default -> name();
            };
        }
    }

    /** The own-leap regex, verbatim. */
    private static final Pattern SELF_LEAP = Pattern.compile("^You have teleported to \\w{1,16}!$");
    /** The 3 seconds. */
    private static final long SELF_LEAP_SUPPRESS_MS = 3000L;
    /** How far back a teammate's old position may be for the displacement check (see class doc). */
    private static final int WINDOW_TICKS = 5;
    /** Ticks after entering a section during which a "just became tracked" arrival is NOT counted: on P3 start (and
     *  on a world load into boss) the whole party appears at once around you, and none of them leapt. */
    private static final int WARMUP_TICKS = 10;
    /** Warm-up after a same-run rejoin: players arrive in the new world over its first ticks. */
    private static final int REJOIN_WARMUP_TICKS = 40;
    /** Own movement per tick above this = walking, not standing on a spot (sprint is ~0.28/tick). */
    private static final double STATIONARY_MAX_DELTA = 0.2;
    /** The P5 mage leap spot; standing on it counts for the mage even if the relic count never filled. */
    private static final Vec3 MAGE_SPOT = new Vec3(80.127, 6.0, 99.343);
    private static final double MAGE_SPOT_RADIUS = 3.0;

    private static final Logger LOGGER = ModLog.get("killer560smod-leapcounter");

    private record Sample(int tick, Vec3 pos) {
    }

    /** Entity id -> recent positions, newest last. Kept across section changes, cleared on world change. */
    private static final Map<Integer, ArrayDeque<Sample>> HISTORY = new HashMap<>();
    /** Teammate name (or "#id" without one) -> wall-clock ms it was counted (insertion order = arrival order). By name, so
     *  a same-run rejoin (secrets.DungeonRun), which gives every player a new entity id, keeps the count. */
    private static final Map<String, Long> COUNTED = new LinkedHashMap<>();

    private static Object lastLevel = null;
    private static int tick = 0;
    private static int ticksInSection = 0;
    private static Section section = null;
    private static int target = 0;
    private static long lastSelfLeapMs = 0L;
    private static Vec3 lastSelfPos = null;
    private static Vec3 anchor = null;
    /** Entity ids whose dropped arrival was already logged at this spot (bounded by the 32 check in judge). */
    private static final java.util.Set<Integer> LOGGED = new java.util.HashSet<>();
    private static boolean complete = false;
    private static boolean completionPending = false;
    /** The relic count filled this run, so the mage counter is next. */
    private static boolean relicDone = false;

    private LeapTracker() {
    }


    /** Teammates counted as having leapt to you at the current spot. One who died since is left out, as in {@link #target()}. */
    public static int count() {
        int n = 0;
        for (String name : COUNTED.keySet()) {
            if (!PartyTracker.isDead(name)) {
                n++;
            }
        }
        return n;
    }

    /** Leaps expected here: {@code min(alive teammates excluding you, configured count for this section)}, or 0
     *  when you are not somewhere leaps are counted. */
    public static int target() {
        return section == null ? 0 : target;
    }

    /** True from the tick the target was reached until the next reset (you leave the spot, leap, or change section). */
    public static boolean isComplete() {
        return complete;
    }

    /** Forgets every counted teammate at the current spot (the anchor re-follows you). Position history is kept, so a
     *  teammate who walked in before the reset still cannot be counted afterward. */
    public static void reset() {
        COUNTED.clear();
        LOGGED.clear();
        complete = false;
        completionPending = false;
        anchor = null;
    }

    /** Teammates counted at or after {@code sinceMs} (wall-clock, {@link System#currentTimeMillis()}) - so a caller
     *  that starts waiting mid-spot can ignore leaps that landed before it asked. */
    public static int countSince(long sinceMs) {
        return (int) COUNTED.values().stream().filter(at -> at >= sinceMs).count();
    }

    /** The section you are being leapt to in, or null. */
    public static Section section() {
        return section;
    }

    /** True once per completion - the feature turns this into the title/sound. */
    static boolean consumeCompletion() {
        boolean pending = completionPending;
        completionPending = false;
        return pending;
    }

    /** Every real chat line, already stripped of formatting. */
    static void onChat(String plain) {
        if (plain == null || !SELF_LEAP.matcher(plain).matches()) {
            return;
        }
        // Nothing counts for 3 s after your own leap. Also a new spot - the old count is meaningless.
        lastSelfLeapMs = System.currentTimeMillis();
        reset();
    }

    /** Feature is off / no world: drop everything so a stale count can't survive to the next run. */
    static void deactivate() {
        if (section != null || !COUNTED.isEmpty()) {
            reset();
        }
        section = null;
        target = 0;
        ticksInSection = 0;
        lastSelfPos = null;
        relicDone = false;
        // HISTORY too: the staleness guard is a tick delta and the tick counter stops while the feature is off, so old
        // samples would look recent when it is switched back on.
        HISTORY.clear();
    }

    static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            HISTORY.clear(); // entity ids belong to the world
            LOGGED.clear();
            lastSelfPos = null;
            if (DungeonRun.holding() || DungeonRun.resumed()) {
                // A same-run rejoin keeps the spot's count. Teammates show up as newly tracked in the new world, so a
                // longer warm-up than a section change's keeps them from reading as leaps.
                ticksInSection = WARMUP_TICKS - REJOIN_WARMUP_TICKS;
            } else {
                deactivate();
                lastSelfLeapMs = 0L;
            }
        }
        if (DungeonRun.holding()) {
            return; // away from a run that may be rejoined: keep the count as it was
        }
        if (client.player == null || client.level == null) {
            deactivate();
            return;
        }
        tick++;
        LeapCounterConfig cfg = LeapCounterConfig.getInstance();
        Section now = currentSection();
        if (now == Section.RELIC) {
            now = relicOrMage(cfg, client.player.position());
        }
        if (now == null) {
            deactivate();
            return;
        }
        if (now != section) {
            reset();
            section = now;
            ticksInSection = 0;
        }
        ticksInSection++;

        int configured = cfg.countFor(section);
        List<String> party = PartyTracker.teammates();
        target = capTarget(configured, party);

        Vec3 self = client.player.position();
        boolean selfMoving = lastSelfPos != null
                && lastSelfPos.distanceToSqr(self) > STATIONARY_MAX_DELTA * STATIONARY_MAX_DELTA;
        lastSelfPos = self;

        double radius = cfg.getRadius();
        double radiusSq = radius * radius;
        double jumpSq = (double) cfg.getJumpDistance() * cfg.getJumpDistance();

        // The anchor follows you until the first leap lands; after that, walking off the spot resets the count
        // (in the core: leaving the core, so walking about inside it keeps the count).
        boolean core = section == Section.CORE;
        if (COUNTED.isEmpty()) {
            anchor = self;
        } else if (core ? !CoreArea.contains(self) : anchor != null && anchor.distanceToSqr(self) > radiusSq) {
            reset();
            anchor = self;
        }

        long nowMs = System.currentTimeMillis();
        boolean suppressed = lastSelfLeapMs != 0L && nowMs - lastSelfLeapMs < SELF_LEAP_SUPPRESS_MS;
        for (AbstractClientPlayer p : client.level.players()) {
            if (p == client.player || p.isRemoved() || !isTeammate(p, party)) {
                continue;
            }
            judge(p.getId(), p.getGameProfile().name(), p.position(), self, core, radiusSq, jumpSq,
                    selfMoving, suppressed, configured, nowMs);
        }
        // Stale entries (teammate left the party / disconnected) so the map can't grow across a long session.
        Iterator<Map.Entry<Integer, ArrayDeque<Sample>>> it = HISTORY.entrySet().iterator();
        while (it.hasNext()) {
            Sample last = it.next().getValue().peekLast();
            if (last == null || tick - last.tick() > 20 * 60) {
                it.remove();
            }
        }

        if (!complete && target > 0 && count() >= target) {
            complete = true;
            completionPending = true;
            relicDone |= section == Section.RELIC;
        }
    }

    /** Which P5 counter is running. A filled relic count stays up until you leave that spot (or leap). */
    private static Section relicOrMage(LeapCounterConfig cfg, Vec3 self) {
        if (cfg.countFor(Section.MAGE) == 0) {
            return Section.RELIC;
        }
        boolean mage = cfg.countFor(Section.RELIC) == 0
                || self.distanceToSqr(MAGE_SPOT) <= MAGE_SPOT_RADIUS * MAGE_SPOT_RADIUS
                || relicDone && !(section == Section.RELIC && complete);
        return mage ? Section.MAGE : Section.RELIC;
    }

    private static final int NONE = 0, JUMPED = 1, NEW = 2;

    /** One teammate on one tick: update its sample ring, decide whether it arrived by a leap, count it if allowed.
     *  Outside the core "arrived" means landed within {@code radius} of you from outside it; in the core, ANYWHERE in it.
     *  Displacement is measured against the OLDEST sample in the window, so a nudge on the arrival tick keeps the leap. */
    private static void judge(int id, String name, Vec3 pos, Vec3 self, boolean core, double radiusSq, double jumpSq,
                              boolean selfMoving, boolean suppressed, int configured, long nowMs) {
        ArrayDeque<Sample> hist = HISTORY.computeIfAbsent(id, k -> new ArrayDeque<>());
        // A gap longer than the window means the entity was out of tracking range (not in level.players()) -
        // treat it as newly tracked rather than measuring a displacement against a stale sample.
        Sample newest = hist.peekLast();
        if (newest != null && tick - newest.tick() > WINDOW_TICKS) {
            hist.clear();
        }
        boolean here = core ? CoreArea.contains(pos) : pos.distanceToSqr(self) <= radiusSq;
        int kind = NONE;
        if (here) {
            Sample oldest = hist.peekFirst();
            if (oldest == null) {
                kind = NEW;
            } else if (oldest.pos().distanceToSqr(pos) >= jumpSq
                    && (core ? !CoreArea.contains(oldest.pos()) : oldest.pos().distanceToSqr(self) > radiusSq)) {
                kind = JUMPED;
            }
        }
        hist.addLast(new Sample(tick, pos));
        while (hist.size() > WINDOW_TICKS + 1) {
            hist.pollFirst();
        }
        String key = name != null ? name : "#" + id;
        if (kind == NONE || COUNTED.containsKey(key)) {
            return;
        }
        // Why an arrival was dropped is logged once per teammate per spot, so a miss shows its cause in the log.
        String why = configured <= 0 ? null
                : kind == NEW && ticksInSection < WARMUP_TICKS ? "warmup (" + ticksInSection + " ticks in section)"
                : selfMoving && !core ? "you were moving"
                : suppressed && kind == NEW ? "your own leap was under 3 s ago"
                : name != null && PartyTracker.isDead(name) ? "marked dead" : "";
        if (why == null) {
            return;
        }
        if (why.isEmpty()) {
            COUNTED.put(key, nowMs);
            LOGGED.remove(id);
            LOGGER.info("Leap counted: {} in {} ({}/{})", name, section, count(), target);
        } else if (LOGGED.size() < 32 && LOGGED.add(id)) {
            LOGGER.info("Leap not counted: {} arrived in {} ({}): {}", name, section, kind == NEW ? "tracked" : "jump", why);
        }
    }

    /** Testkit hooks (logic suite): set the section and clear all state, then feed one tick at a time. */
    static void testBegin(String sectionName) {
        deactivate();
        COUNTED.clear();
        LOGGED.clear();
        tick = 0;
        section = Section.valueOf(sectionName);
        ticksInSection = 100;
        target = 4;
    }

    /** One tick; {@code mates} is id,x,y,z per teammate; returns the count. */
    static int testStep(double sx, double sy, double sz, boolean selfMoving, boolean suppressed, double[] mates) {
        tick++;
        ticksInSection++;
        Vec3 self = new Vec3(sx, sy, sz);
        boolean core = section == Section.CORE;
        double r = 6, j = 8;
        for (int i = 0; i + 3 < mates.length; i += 4) {
            judge((int) mates[i], null, new Vec3(mates[i + 1], mates[i + 2], mates[i + 3]), self, core, r * r, j * j,
                    selfMoving, suppressed, 4, 1L);
        }
        return COUNTED.size();
    }


    /** The {@code min(dungeonTeammatesNoSelf.size, maxCount)} - a 4-man party must not wait for a 5th leap.
     *  Only alive teammates can leap. With no party known at all (p3sim.net, or the tab list not parsed yet) the
     *  configured number is used as-is rather than capping to 0. */
    private static int capTarget(int configured, List<String> party) {
        if (configured <= 0) {
            return 0;
        }
        int alive = (int) party.stream().filter(name -> !PartyTracker.isDead(name)).count();
        return alive <= 0 ? configured : Math.min(alive, configured);
    }

    /** {@code teammates/TeammatesFeature.isTeammate}: a real (not a Hypixel NPC) player the party tracker
     *  lists, or one the dungeon tab-list class parse knows; with nothing known at all (p3sim.net) every real player
     *  counts, since in a real dungeon the only other real players are your party. */
    private static boolean isTeammate(Player player, List<String> party) {
        if (!com.killer560.hub.util.PlayerKind.isPersonId(player.getUUID())) {
            return false;
        }
        String name = player.getGameProfile().name();
        return party.stream().anyMatch(member -> member.equalsIgnoreCase(name)) || PartyTracker.classOf(name) != null || party.isEmpty();
    }

    /** Position-based first (it is where YOU stand that matters), chat-driven stage as the fallback for the gaps
     *  between Floor7Tracker's section boxes. Null anywhere leaps aren't counted. */
    private static Section currentSection() {
        if (!Floor7Tracker.inF7Boss()) {
            return null;
        }
        Floor7Tracker.Phase phase = Floor7Tracker.getPhaseAt();
        if (phase == Floor7Tracker.Phase.P5) {
            return Section.RELIC;
        }
        if (phase != Floor7Tracker.Phase.P3) {
            return null;
        }
        Floor7Tracker.Stage stage = Floor7Tracker.getStageAt();
        if (stage == Floor7Tracker.Stage.UNKNOWN) {
            stage = Floor7Tracker.getStage();
        }
        return switch (stage) {
            case S1 -> Section.S1;
            case S2 -> Section.S2;
            case S3 -> Section.S3;
            case S4 -> Section.S4;
            case S5 -> Section.CORE;
            default -> null;
        };
    }
}
