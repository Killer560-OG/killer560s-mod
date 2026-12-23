package com.killer560.hub.roomsim;

import com.killer560.hub.bloodcamp.BloodCampData;
import com.killer560.hub.bloodcamp.BloodMobNames;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.util.ModLog;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The Watcher's blood camp in the sim's Blood room (Sim Settings "Watcher Blood Camp", default OFF; OFF keeps the
 * five-second stand-in in {@code BossPortal}). Server thread, every tick. Skulls fly 16.1 blocks (first wave) or 11.9
 * (later) along the path {@code BloodCampFeature} predicts and land as one-HP blood mobs, unhittable until
 * {@link BloodCampData#fastWatcherMoveTicks}. Numbers marked "estimated" are in docs/SIM.md.
 */
public final class SimBloodCamp {

    private static final Logger LOGGER = ModLog.get("killer560smod-sim");

    // Medians over 136 real camps, in ticks after the greeting line.
    private static final int[] FIRST_TRIPS = {121, 161, 201, 250};
    /** Which first-wave trips carry a summon line. */
    private static final boolean[] FIRST_LINE = {false, false, true, true};
    private static final int FIRST_FLIGHT = 77;
    private static final int MOVE_LINE = 307;
    private static final int LATER_START = 156;
    private static final int LATER_GAP = 50;
    private static final int LATER_FLIGHT = 39;
    private static final int PASS_DELAY = 10;
    private static final int KILL_LINE_DELAY = 14;
    /** Estimated: kill lines at most this often (not every kill gets one). */
    private static final int KILL_LINE_GAP = 40;
    // The Watcher flies in straight lines at 0.6 blocks a tick; HOVER (ticks at a case after its skull left) is estimated.
    private static final double SPEED = 0.6;
    private static final int HOVER = 20;
    // Real camps: a skull stops 3.6 above the floor (2.6 above center.y), its mob appears 2 above that and drops.
    private static final double END_HEIGHT = 2.6;
    private static final double MOB_ABOVE = 2;

    /** Greeting per floor (index 0 = Entrance); F4 and F7 are measured, the rest estimated. */
    private static final String[] GREETINGS = {
            "Congratulations, you made it through the Entrance.", "Ah, you've finally arrived.", "Ah, we meet again...",
            "So you made it this far... interesting.", "Ah, we meet again. As I foresaw...",
            "I'm starting to get tired of seeing you around here...", "Oh.. hello?", "Ah, we meet again. As I foresaw..."};
    private static final String[] SUMMONS = {"This guy looks like a fighter.", "Go and live again!", "Not bad.", "You'll do.",
            "Go, fight!", "Hmmm... this one!"};
    private static final String[] KILLS = {"I'm impressed.", "That one was weak anyway.", "Aw, I liked that one.",
            "Very nice.", "Not bad."};

    private static final class Trip {
        final ArmorStand skull;
        final String skin;
        final String name;
        int start;
        final int flight;
        final double distance;
        Vec3 from;
        Vec3 to;
        Entity mob;
        Entity tag;
        boolean killed;
        double floor;
        double fallSpeed;
        /** Boomer affix: drops a lit TNT where it dies. */
        boolean boomer;
        PrimedTnt tnt;

        Trip(ArmorStand skull, String skin, String name, int start, int flight, double distance) {
            this.skull = skull;
            this.skin = skin;
            this.name = name;
            this.start = start;
            this.flight = flight;
            this.distance = distance;
        }
    }

    /** One straight flight of the Watcher: from, to, the tick he leaves and the tick he arrives, his yaw on the way. */
    private record Leg(Vec3 from, Vec3 to, int depart, int arrive, float yaw) {
    }

    private static final List<Leg> LEGS = new ArrayList<>();
    private static int legIndex;
    private static int killLineAt = -1;
    private static String mapCode = "";
    /** Ticks since the greeting, or -1 before the camp started. */
    private static int tick = -1;
    private static int moveTicks;
    private static int killable;
    private static int lastKillLine;
    private static int passAt = -1;
    private static boolean done;
    private static Vec3 center;
    private static Entity watcher;
    private static Random rng;
    private static final List<Trip> TRIPS = new ArrayList<>();
    /** One trip in boomerEvery is a Boomer (0 = none), drawn from its own seed so the rest of the camp is unchanged. */
    private static int boomerEvery = 4;
    private static final int BOOM_FUSE = 60;
    private static final double BOOM_REACH = 5.0;
    private static final String[] BOOM_DAMAGE = {"16,200", "17,280", "19,440"};
    private static int booms, boomHits;
    /** The room's chunks, kept loaded: an unloaded entity chunk comes back with new ids and stalls the camp. */
    private static int forcedX = Integer.MIN_VALUE, forcedZ;

    private SimBloodCamp() {
    }

    static void register() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            try {
                serverTick(server);
            } catch (RuntimeException e) {
                LOGGER.error("[Sim] blood camp tick threw", e);
            }
        });
    }

    /** Testkit: {tick, trips sent, mobs landed, mobs killed, total, done ? 1 : 0}; tick -1 before it started. */
    public static int[] state() {
        int sent = 0, landed = 0, killed = 0;
        for (Trip t : TRIPS) {
            if (t.to != null) sent++;
            if (t.mob != null) landed++;
            if (t.killed) killed++;
        }
        return new int[]{tick, sent, landed, killed, TRIPS.size(), done ? 1 : 0};
    }

    /** Testkit: one trip in {@code every} is a Boomer from the next camp on (1 = all, 0 = none). */
    public static void setBoomerEvery(int every) {
        boomerEvery = Math.max(0, every);
    }

    /** Testkit: {Boomer trips this camp, their TNTs gone off, players they hit}. */
    public static int[] boomerState() {
        int n = 0;
        for (Trip t : TRIPS) {
            if (t.boomer) n++;
        }
        return new int[]{n, booms, boomHits};
    }

    /** Testkit: each trip's {fromX, fromY, fromZ, toX, toY, toZ} once it has left its case. */
    public static List<double[]> paths() {
        List<double[]> out = new ArrayList<>();
        for (Trip t : TRIPS) {
            if (t.to != null) out.add(new double[]{t.from.x, t.from.y, t.from.z, t.to.x, t.to.y, t.to.z});
        }
        return out;
    }

    /** Testkit: the landed mobs still alive (to hit them), as entity ids on the server. */
    public static List<Integer> liveMobIds() {
        List<Integer> out = new ArrayList<>();
        for (Trip t : TRIPS) {
            if (t.mob != null && !t.killed) out.add(t.mob.getId());
        }
        return out;
    }

    /** The center block of the room cell holding (x, z) at room-center height, or null when the grid is unknown. */
    public static BlockPos roomCenterAt(int x, int z) {
        BlockPos origin = DungeonLayout.cellCenter(0);
        int step = DungeonLayout.cellCenter(1).getX() - origin.getX();
        if (step == 0) return null;
        int gx = 2 * Math.floorDiv(x - origin.getX() + step, 2 * step);
        int gz = 2 * Math.floorDiv(z - origin.getZ() + step, 2 * step);
        return DungeonLayout.cellCenter(gx, gz);
    }

    private static void serverTick(MinecraftServer server) {
        Minecraft client = Minecraft.getInstance();
        if (client.getSingleplayerServer() != server || !SimState.isActive()) return;
        String code = SimState.mapCode();
        if (code == null) code = "";
        if (!code.equals(mapCode)) {
            reset(server.overworld());
            mapCode = code;
        }
        boolean on = SimMenuPrefs.cached().bloodCamp && SimState.canAct(client) && SimState.isGeneratedFloor();
        if (!on) {
            if (tick >= 0) {
                LOGGER.info("[Sim] blood camp switched off mid-camp: cleared");
                reset(server.overworld());
            }
            return;
        }
        ServerLevel level = server.overworld();
        if (tick < 0) {
            if (done) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!SimMiniboss.isPlaced(p) && "Blood".equals(SimState.roomNameAt(p.getBlockX(), p.getBlockZ()))) {
                    start(server, level, p);
                    break;
                }
            }
            return;
        }
        tick++;
        if (tick == MOVE_LINE) say(server, "Let's see how you can handle this.");
        if (tick == killable) {
            for (Trip t : TRIPS) {
                if (t.mob != null) com.killer560.hub.compat.McEntities.setInvulnerable(t.mob, false);
            }
        }
        moveWatcher();
        int summon = 0;
        boolean allDown = !TRIPS.isEmpty();
        for (int i = 0; i < TRIPS.size(); i++) {
            Trip t = TRIPS.get(i);
            boolean speaks = i >= FIRST_TRIPS.length || FIRST_LINE[i];
            if (speaks) summon++;
            if (tick == t.start && speaks) {
                say(server, i == TRIPS.size() - 1 ? "That will be enough for now." : SUMMONS[(summon - 1) % SUMMONS.length]);
            }
            fly(level, t);
            if (t.mob != null && !t.killed && (t.mob.isRemoved() || !t.mob.isAlive())) {
                t.killed = true;
                if (t.tag != null) t.tag.discard();
                if (killLineAt < 0 && tick - lastKillLine >= KILL_LINE_GAP) killLineAt = tick + KILL_LINE_DELAY;
                if (t.boomer) {
                    t.tnt = new PrimedTnt(level, t.mob.getX(), t.mob.getY(), t.mob.getZ(), null);
                    t.tnt.setFuse(BOOM_FUSE);
                    level.addFreshEntity(t.tnt);
                }
            }
            fall(t);
            boom(server, level, t);
            allDown &= t.killed;
        }
        if (allDown && passAt < 0) {
            passAt = tick + PASS_DELAY;
            killLineAt = -1; // the last kill gets the pass line instead
        }
        if (tick == killLineAt) {
            killLineAt = -1;
            lastKillLine = tick;
            say(server, KILLS[rng.nextInt(KILLS.length)]);
        }
        if (tick == passAt) {
            say(server, "You have proven yourself. You may pass.");
            LOGGER.info("[Sim] blood camp cleared {} ticks after the greeting ({} mobs)", tick, TRIPS.size());
            done = true;
            tick = -1;
            forceChunks(server.overworld(), 0, 0, false);
        }
    }

    private static void start(MinecraftServer server, ServerLevel level, ServerPlayer p) {
        BlockPos c = roomCenterAt(p.getBlockX(), p.getBlockZ());
        if (c == null) return;
        rng = new Random(mapCode.hashCode());
        center = new Vec3(c.getX() + 0.5, c.getY(), c.getZ() + 0.5);
        String floor = SimState.floorLabel();
        char last = floor.isEmpty() ? 'E' : floor.charAt(floor.length() - 1);
        int n = last >= '1' && last <= '7' ? last - '0' : 0;
        moveTicks = BloodCampData.fastWatcherMoveTicks(floor);
        killable = moveTicks;
        List<double[]> cases = cases(level, c);
        java.util.Collections.shuffle(cases, rng);
        List<String> skins = BloodCampData.bloodMobSkins();
        List<String> names = BloodMobNames.names().subList(0, BloodMobNames.names().indexOf("Fels"));
        Random boomRng = new Random(mapCode.hashCode() * 31L + 7);
        booms = 0;
        boomHits = 0;
        int total = Math.min(cases.size(), 9 + n);
        for (int i = 0; i < total; i++) {
            double[] at = cases.get(i);
            String skin = skins.get(rng.nextInt(skins.size()));
            boolean first = i < FIRST_TRIPS.length;
            int startAt = first ? FIRST_TRIPS[i] : MOVE_LINE + LATER_START + (i - FIRST_TRIPS.length) * LATER_GAP;
            TRIPS.add(new Trip(SimMobs.spawnBloodSkull(level, at[0], at[1], at[2], skin), skin,
                    names.get(rng.nextInt(names.size())), startAt, first ? FIRST_FLIGHT : LATER_FLIGHT, first ? 16.1 : 11.9));
            TRIPS.get(TRIPS.size() - 1).boomer = boomerEvery > 0 && boomRng.nextInt(boomerEvery) == 0;
        }
        plan();
        watcher = SimMobs.spawnWatcher(level, center.x, center.y + 4.5, center.z, BloodCampData.watcherSkin());
        forceChunks(level, c.getX() >> 4, c.getZ() >> 4, true);
        tick = 0;
        lastKillLine = -KILL_LINE_GAP;
        killLineAt = -1;
        say(server, GREETINGS[n]);
        LOGGER.info("[Sim] blood camp started on {} by {}: {} mobs, killable {} ticks after the greeting, center {}", floor,
                p.getGameProfile().name(), total, killable, c.toShortString());
    }

    /** The Watcher's flights: to each trip's case by its start tick, back to the center after the first wave; a trip he cannot reach in time leaves when he arrives. */
    private static void plan() {
        LEGS.clear();
        legIndex = 0;
        Vec3 at = new Vec3(center.x, center.y + 4.5, center.z);
        int free = 0;
        for (int i = 0; i < TRIPS.size(); i++) {
            Trip t = TRIPS.get(i);
            if (i == FIRST_TRIPS.length) {
                Vec3 mid = new Vec3(center.x, center.y + 5.5, center.z);
                int depart = Math.max(free, MOVE_LINE - travel(at, mid));
                free = addLeg(at, mid, depart);
                at = mid;
            }
            Vec3 c = t.skull.position();
            boolean xWall = Math.abs(c.x - center.x) > Math.abs(c.z - center.z);
            Vec3 hover = new Vec3(c.x + (xWall ? Math.signum(center.x - c.x) : 0), c.y + 2.25,
                    c.z + (xWall ? 0 : Math.signum(center.z - c.z)));
            int arrive = addLeg(at, hover, Math.max(free, t.start - travel(at, hover)));
            t.start = Math.max(t.start, arrive);
            if (i + 1 < TRIPS.size() && TRIPS.get(i + 1).start < t.start) TRIPS.get(i + 1).start = t.start + 1;
            at = hover;
            free = t.start + HOVER;
        }
    }

    private static int travel(Vec3 a, Vec3 b) {
        return (int) Math.ceil(a.distanceTo(b) / SPEED);
    }

    /** Adds a flight leaving on {@code depart}; returns its arrival tick. */
    private static int addLeg(Vec3 from, Vec3 to, int depart) {
        int arrive = depart + travel(from, to);
        LEGS.add(new Leg(from, to, depart, arrive, (float) Math.toDegrees(Math.atan2(-(to.x - from.x), to.z - from.z))));
        return arrive;
    }

    /** Moves the Watcher along his current flight (nothing while he waits). */
    private static void moveWatcher() {
        if (watcher == null || watcher.isRemoved()) return;
        while (legIndex < LEGS.size()) {
            Leg l = LEGS.get(legIndex);
            if (tick < l.depart()) return;
            double f = l.arrive() <= l.depart() ? 1 : Math.min(1, (tick - l.depart()) / (double) (l.arrive() - l.depart()));
            watcher.setPos(l.from().x + (l.to().x - l.from().x) * f, l.from().y + (l.to().y - l.from().y) * f,
                    l.from().z + (l.to().z - l.from().z) * f);
            watcher.setYRot(l.yaw());
            watcher.setYHeadRot(l.yaw());
            if (f < 1) return;
            legIndex++;
        }
    }

    /** The display cases: one wall pair holds three columns, the other two; the layout whose spots stand on a cauldron wins. */
    private static List<double[]> cases(ServerLevel level, BlockPos c) {
        List<double[]> best = null;
        int bestScore = -1;
        for (boolean swap : new boolean[]{false, true}) {
            List<double[]> out = new ArrayList<>();
            int score = 0;
            for (int s = -1; s <= 1; s += 2) {
                for (int along : new int[]{-4, 0, 4}) addColumn(out, c, swap ? along : s * 12, swap ? s * 12 : along);
                for (int along : new int[]{-9, 9}) addColumn(out, c, swap ? s * 12 : along, swap ? along : s * 12);
            }
            for (double[] p : out) {
                if (level.getBlockState(BlockPos.containing(p[0], p[1], p[2])).is(Blocks.CAULDRON)) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                best = out;
            }
        }
        return best;
    }

    private static void addColumn(List<double[]> out, BlockPos c, int dx, int dz) {
        for (double dy : new double[]{1.75, 5.75, 9.75}) {
            out.add(new double[]{c.getX() + dx + 0.5, c.getY() + dy, c.getZ() + dz + 0.5});
        }
    }

    /** A trip's flight: leaves the case on its start tick in a straight line, lands as its mob on the last. */
    private static void fly(ServerLevel level, Trip t) {
        if (t.mob != null || tick < t.start || t.skull.isRemoved()) return;
        if (t.to == null) {
            t.from = t.skull.position();
            t.to = landing(level, t.from, t.distance);
        }
        int step = tick - t.start;
        if (step < t.flight) {
            Vec3 at = t.from.lerp(t.to, step / (double) t.flight);
            t.skull.setPos(at.x, at.y, at.z);
            return;
        }
        t.skull.discard();
        float yaw = (float) Math.toDegrees(Math.atan2(-(center.x - t.to.x), center.z - t.to.z));
        Entity[] made = SimMobs.spawnBloodMob(level, t.to.x, t.to.y + MOB_ABOVE, t.to.z, t.skin, (t.boomer ? "Boomer " : "") + t.name, yaw);
        t.floor = floorUnder(level, t.to);
        t.mob = made[0];
        t.tag = made[1];
        com.killer560.hub.compat.McEntities.setInvulnerable(t.mob, tick < killable);
    }

    /** Where a trip ends: {@code distance} from its case toward a spot near the room's center, in the air. */
    private static Vec3 landing(ServerLevel level, Vec3 from, double distance) {
        double tx = center.x + rng.nextDouble() * 8 - 4, tz = center.z + rng.nextDouble() * 8 - 4;
        double hx = tx - from.x, hz = tz - from.z, hl = Math.sqrt(hx * hx + hz * hz);
        hx /= hl;
        hz /= hl;
        Vec3 to = null;
        for (double y = center.y + END_HEIGHT; y <= center.y + END_HEIGHT + 3; y += 1) {
            double v = Math.max(-distance, Math.min(distance, from.y - y));
            double h = Math.sqrt(distance * distance - v * v);
            to = new Vec3(from.x + hx * h, from.y - v, from.z + hz * h);
            BlockPos feet = BlockPos.containing(to);
            if (level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) {
                return to;
            }
        }
        return to;
    }

    /** The top of the first solid block under {@code from}: where a mob dropped there stops. */
    private static double floorUnder(ServerLevel level, Vec3 from) {
        for (BlockPos p = BlockPos.containing(from); p.getY() >= center.y - 3; p = p.below()) {
            var shape = level.getBlockState(p).getCollisionShape(level, p);
            if (!shape.isEmpty()) return p.getY() + shape.max(Direction.Axis.Y);
        }
        return center.y - 1;
    }

    /** A landed mob and its tag drop with vanilla gravity (a no-AI mob never falls by itself). */
    private static void fall(Trip t) {
        if (t.mob == null || t.killed || t.mob.getY() <= t.floor) return;
        t.fallSpeed = (t.fallSpeed - 0.08) * 0.98;
        double y = Math.max(t.floor, t.mob.getY() + t.fallSpeed);
        t.mob.setPos(t.mob.getX(), y, t.mob.getZ());
        t.tag.setPos(t.mob.getX(), y + t.mob.getBbHeight() + 0.1, t.mob.getZ());
    }

    /** A Boomer's TNT going off: removed the tick before vanilla would blow it (no block damage), with sound and chat line. */
    private static void boom(MinecraftServer server, ServerLevel level, Trip t) {
        if (t.tnt == null || t.tnt.isRemoved()) {
            t.tnt = null;
            return;
        }
        if (t.tnt.getFuse() > 1) return;
        Vec3 at = t.tnt.position();
        t.tnt.discard();
        t.tnt = null;
        booms++;
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.EXPLOSION_EMITTER, at.x, at.y, at.z, 1, 0, 0, 0, 0);
        level.playSound(null, at.x, at.y, at.z, net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                net.minecraft.sounds.SoundSource.HOSTILE, 1f, 0.698f);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            double dx = p.getX() - at.x, dz = p.getZ() - at.z;
            if (dx * dx + dz * dz >= BOOM_REACH * BOOM_REACH || Math.abs(p.getY() - at.y) > 4) continue;
            boomHits++;
            p.sendSystemMessage(Component.literal("Boomer " + t.name + " 'sploded on you for "
                    + BOOM_DAMAGE[boomHits % BOOM_DAMAGE.length] + "!").withStyle(ChatFormatting.RED));
            LOGGER.info("[Sim] Boomer {} TNT hit {} at {} blocks", t.name, p.getGameProfile().name(), String.format("%.2f", Math.sqrt(dx * dx + dz * dz)));
        }
    }

    private static void say(MinecraftServer server, String line) {
        SimCoop.broadcast(server, Component.literal("[BOSS] The Watcher").withStyle(ChatFormatting.RED)
                .append(Component.literal(": " + line).withStyle(ChatFormatting.WHITE)));
    }

    /** Forces the 3 x 3 chunks around (cx, cz) on, or releases the ones it forced and the floor does not keep. */
    private static void forceChunks(ServerLevel level, int cx, int cz, boolean on) {
        if (!on && forcedX == Integer.MIN_VALUE) return;
        if (!on) {
            cx = forcedX;
            cz = forcedZ;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (on || !SimMobFloor.keepsChunk(cx + dx, cz + dz)) level.setChunkForced(cx + dx, cz + dz, on);
            }
        }
        forcedX = on ? cx : Integer.MIN_VALUE;
        forcedZ = cz;
    }

    private static void reset(ServerLevel level) {
        for (Trip t : TRIPS) {
            if (!t.skull.isRemoved()) t.skull.discard();
            if (t.mob != null && !t.mob.isRemoved()) t.mob.discard();
            if (t.tag != null && !t.tag.isRemoved()) t.tag.discard();
            if (t.tnt != null && !t.tnt.isRemoved()) t.tnt.discard();
        }
        if (watcher != null && !watcher.isRemoved()) watcher.discard();
        TRIPS.clear();
        LEGS.clear();
        forceChunks(level, 0, 0, false);
        watcher = null;
        tick = -1;
        passAt = -1;
        done = false;
    }
}
