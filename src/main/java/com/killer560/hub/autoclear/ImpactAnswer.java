package com.killer560.hub.autoclear;

import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.util.ChestWindows;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.RightClick;
import com.killer560.hub.util.ServerLag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the server has said of the Wither Impacts cast straight down, in place or ahead of a landing. It answers a round
 * trip later: the hit line, the deaths, then the use's ack. Until then the mobs a cast should have killed are left to it
 * ({@link #take}) and a repeat that would only reach such mobs, or ones with no health read, waits ({@link #pending}); once
 * it has answered they are looked at again ({@link #judged}). One that takes more (a miniboss, one hit and still alive) is
 * neither left nor waited for: it is cast at every {@link AutoClearFeature#FAST_REPEAT_TICKS} ticks, unless little mana is left:
 * then every repeat waits, as the last cast may have been the one that killed.
 */
final class ImpactAnswer {

    /** The damage is all the mobs' together, what went past their health included. */
    private static final Pattern HIT =
            Pattern.compile("^Your Implosion hit ([1-9]\\d{0,2}) enem(?:y|ies) for (\\d[\\d,]{0,20}(?:\\.\\d{1,3})?) damage\\.$");
    /** A cast not answered after this many ticks (or the round trip, and the server's own stall) is taken as lost. */
    private static final int ANSWER_TICKS = 10;
    /** The deaths of a cast that hit show by this many ticks after its ack. */
    private static final int DEATH_TICKS = 3;

    private static final class Cast {
        final Vec3 at;
        final boolean sure;
        /** The mobs it reaches, by entity id: the health their tags read then, -1 for none read, or {@link #MORE}. */
        final Map<Integer, Double> reached = new HashMap<>();
        final long tick = ClearExecutor.clientTick();
        final long lag = ServerLag.mark();
        final int usesBefore = RightClick.itemUsesSent();
        int seq;
        /** The tick its ack was first seen. */
        long acked = Long.MIN_VALUE;
        boolean hit;
        boolean taken;

        Cast(Vec3 at, int seq, boolean sure) {
            this.at = at;
            this.seq = seq;
            this.sure = sure;
        }

        /** Its answer came in an earlier tick: its deaths show by now, all but a few. */
        boolean late() {
            return acked != Long.MIN_VALUE && ClearExecutor.clientTick() > acked;
        }

        /** Its use's sequence, -1 until that has gone out. */
        int seq() {
            if (seq < 0 && RightClick.itemUsesSent() != usesBefore) {
                seq = RightClick.lastUseSequence();
            }
            return seq;
        }
    }

    /** The health of a mob that takes more than a cast. */
    static final double MORE = Double.POSITIVE_INFINITY;
    private static Cast last = null;
    /** The casts not answered yet, oldest first. */
    private static final Deque<Cast> open = new ArrayDeque<>();
    /** The most health a cast is trusted to end: half of what the last hit line says each mob took. */
    private static double trusted = -1;
    /** Ticks a repeat waited, ever - for the testkit. */
    static int heldTicks = 0;

    private ImpactAnswer() {
    }

    /**
     * A cast straight down at {@code feet}: its use's sequence, or -1 when that goes out later this tick; {@code sure} when
     * nothing stands against it going off there; {@code health} is -1 when unread, or {@link #MORE}.
     */
    static void sent(Vec3 feet, int seq, boolean sure, List<Entity> mobs, ToDoubleFunction<Entity> health) {
        Cast c = new Cast(feet, seq, sure);
        for (Entity e : mobs) {
            if (e.isAlive() && WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                double hp = health.applyAsDouble(e);
                Double before = last == null ? null : last.reached.get(e.getId());
                c.reached.put(e.getId(), before != null && (before < 0 ? last.hit : hp < before) ? MORE : hp);   // hurt, not killed, by the last one
            }
        }
        last = c;
        open.add(c);
    }

    /** {@code atBoss} while Auto Clear is on a miniboss: that takes far less than other mobs, so its damage never lowers the trust. */
    static void onChat(String line, boolean atBoss) {
        Matcher m = HIT.matcher(line);
        if (!m.matches()) {
            return;
        }
        for (Cast c : open) {
            if (!c.hit && c.seq() >= 0 && !ChestWindows.ran(c.seq)) {   // a cast's line comes before its ack
                c.hit = true;
                atBoss |= c.reached.containsValue(MORE);
                break;
            }
        }
        double each = Double.parseDouble(m.group(2).replace(",", "")) / Integer.parseInt(m.group(1)) / 2;
        if (each > trusted || !atBoss) {
            trusted = each;
        }
    }

    /** Whether a cast is still to be answered: its hit line counts after the run that sent it, too. */
    static boolean waiting() {
        return !open.isEmpty();
    }

    /** Whether the server has a cast still to run, or is running it: its lines come before its ack. */
    static boolean unanswered() {
        for (Cast c : open) {
            if (c.seq() >= 0 && !ChestWindows.ran(c.seq)) {
                return true;
            }
        }
        return false;
    }

    /** Once a tick: the mobs reached by the casts the server has answered by now, the deaths they brought included. */
    static Set<Integer> judged() {
        if (open.isEmpty()) {
            return Set.of();
        }
        long now = ClearExecutor.clientTick();
        Set<Integer> out = new HashSet<>();
        open.removeIf(c -> {
            if (c.seq() < 0 && now > c.tick) {
                return true;   // the press never became a use
            }
            if (c.acked == Long.MIN_VALUE && ChestWindows.ran(c.seq)) {
                c.acked = now;
            }
            if (c.acked != Long.MIN_VALUE ? c.hit && now - c.acked < DEATH_TICKS
                    : now - c.tick <= PingTracker.answerTicks(ANSWER_TICKS) + ServerLag.ticksSince(c.lag)) {
                return false;
            }
            out.addAll(c.reached.keySet());
            return true;
        });
        return out;
    }

    /** The mobs the last cast should have killed, once: only of a sure one, still unanswered, that went off at {@code feet}. */
    static List<Integer> take(Vec3 feet) {
        Cast c = last;
        if (c == null || c.taken || !c.sure || c.seq() < 0 || !open.contains(c) || c.at.distanceToSqr(feet) > 1.0) {
            return List.of();
        }
        c.taken = true;
        List<Integer> out = new ArrayList<>();
        c.reached.forEach((id, hp) -> {
            if (hp >= 0 && hp <= trusted) {
                out.add(id);
            }
        });
        return out;
    }

    /** Whether the last cast went off at {@code feet} and is trusted to kill every mob it reached (what {@link #take} gives). */
    static boolean killsAll(Vec3 feet) {
        Cast c = last;
        if (c == null || !c.sure || c.seq() < 0 || !open.contains(c) || c.at.distanceToSqr(feet) > 1.0) {
            return false;
        }
        for (double hp : c.reached.values()) {
            if (hp < 0 || hp > trusted) {
                return false;
            }
        }
        return true;
    }

    /** True while a repeat from {@code feet} should wait for the answer to the last cast there. */
    static boolean pending(Vec3 feet, List<Entity> mobs, ToDoubleFunction<Entity> health, boolean manaShort) {
        Cast c = last;
        if (c == null || !open.contains(c) || c.at.distanceToSqr(feet) > 1.0 || c.late()) {
            return false;
        }
        for (Entity e : mobs) {
            if (!manaShort && e.isAlive() && WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                Double hp = c.reached.get(e.getId());   // (one that came in since was there for the server already)
                if ((hp == null ? health.applyAsDouble(e) : hp) > trusted) {
                    return false;
                }
            }
        }
        heldTicks++;
        return true;
    }

    /** Whether a cast that reached {@code id} is late: such a mob still alive most likely lived. */
    static boolean overdue(int id) {
        for (Cast c : open) {
            if (c.late() && c.reached.containsKey(id)) {
                return true;
            }
        }
        return false;
    }

    /** Another world: its entity ids and sequences start over. */
    static void clear() {
        last = null;
        open.clear();
    }
}
