package com.killer560.hub.autoclear;

import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.util.ChestWindows;
import com.killer560.hub.util.RightClick;
import com.killer560.hub.util.ServerLag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether another Wither Impact in place is worth its mana yet. The server answers a cast a round trip later (its hit
 * line, the deaths, then the use's ack), and a repeat every {@link AutoClearFeature#FAST_REPEAT_TICKS} ticks until then
 * goes off among mobs it has already killed. So the repeat waits for that answer while the last cast should have killed
 * every mob it would reach. One that takes more (a miniboss, one hit and still alive) is cast at as fast as before.
 */
final class ImpactAnswer {

    /** The damage is all the mobs' together, what went past their health included. */
    private static final Pattern HIT =
            Pattern.compile("^Your Implosion hit (\\d{1,3}) enem(?:y|ies) for (\\d[\\d,]{0,20}(?:\\.\\d{1,3})?) damage\\.$");
    /** A cast not answered after this many ticks (and the server's own stall) is taken as lost. */
    private static final int ANSWER_TICKS = 10;

    /** The last cast in place: where it goes off, when it was sent, the tick its ack was first seen, whether it hit. */
    private static Vec3 at = null;
    private static long sentTick;
    private static long sentLag;
    private static long ackedTick;
    private static boolean hit;
    /** The mobs it reaches, by entity id: the health their tags read then, negative for one that takes more than a cast. */
    private static Map<Integer, Double> reached = Map.of();
    /** The most health a cast is trusted to end: half of what the last hit line says each mob took. */
    private static double trusted = -1;
    /** Ticks a repeat waited, ever - for the testkit. */
    static int heldTicks = 0;

    private ImpactAnswer() {
    }

    /** A cast in place at {@code feet} leaves this tick; {@code health} negative = unread, or known to take more than one. */
    static void sent(Vec3 feet, List<Entity> mobs, ToDoubleFunction<Entity> health) {
        Map<Integer, Double> now = new HashMap<>();
        for (Entity e : mobs) {
            if (e.isAlive() && WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                double hp = health.applyAsDouble(e);
                double before = reached.getOrDefault(e.getId(), hp);
                now.put(e.getId(), before < 0 || hp < before ? -1 : hp);   // hurt since the last cast, not killed by it
            }
        }
        reached = now;
        at = feet;
        sentTick = ClearExecutor.clientTick();
        sentLag = ServerLag.mark();
        ackedTick = Long.MIN_VALUE;
        hit = false;
    }

    static void onChat(String line) {
        Matcher m = HIT.matcher(line);
        if (m.matches()) {
            hit = true;
            trusted = Double.parseDouble(m.group(2).replace(",", "")) / Integer.parseInt(m.group(1)) / 2;
        }
    }

    /** True while a repeat from {@code feet} would only reach mobs the last cast, not answered yet, should have killed. */
    static boolean pending(Vec3 feet, List<Entity> mobs) {
        long now = ClearExecutor.clientTick();
        if (at == null || at.distanceToSqr(feet) > 1.0 || now - sentTick > ANSWER_TICKS + ServerLag.ticksSince(sentLag)) {
            return false;
        }
        for (Entity e : mobs) {
            if (e.isAlive() && WeaponReach.hyperionHits(feet, e.getBoundingBox())) {
                double hp = reached.getOrDefault(e.getId(), -1.0);
                if (hp < 0 || hp > trusted) {
                    return false;
                }
            }
        }
        if (ChestWindows.acked(RightClick.lastUseSequence())) {
            if (ackedTick == Long.MIN_VALUE) {
                ackedTick = now;
            }
            if (!hit || now > ackedTick) {
                return false;   // the deaths of a cast that hit show by the tick after its ack
            }
        }
        heldTicks++;
        return true;
    }
}
