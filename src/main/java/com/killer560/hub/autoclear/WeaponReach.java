package com.killer560.hub.autoclear;

import com.killer560.hub.dungeon.DashModel;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * What each Auto Clear weapon reaches, and where to stand or aim so it hits a mob, including one inside a wall: both
 * abilities are explosions measured from where they go off. Hyperion: a 10-block dash that stops at what is in the
 * way, then a 6-block blast where he landed. Spirit Sceptre: a 6-block blast where the bat hits; the bat's range is
 * not measured on Hypixel, so plans stay inside {@link #SCEPTRE_PLAN_RANGE}. Distances run from the blast center to
 * the mob's box and keep {@link #MARGIN} inside the radius.
 */
public final class WeaponReach {

    /** Wither Impact's dash length (wiki: "Teleports 10 blocks ahead of you"). */
    public static final double HYPERION_TELEPORT = 10.0;
    /** Wither Impact's blast radius (wiki: "within a 6 block radius"). */
    public static final double HYPERION_RADIUS = 6.0;
    /** Guided Bat's blast radius (wiki: "an explosion with a radius of 6 blocks"). */
    public static final double SCEPTRE_RADIUS = 6.0;
    /** How far a bat is trusted to fly. The sim flies ~29.6 (unmeasured on Hypixel); 24 leaves room for error. */
    public static final double SCEPTRE_PLAN_RANGE = 24.0;
    /** Planned inside each radius by this much: lag, a mob shifting, the box/center the server measures from. */
    public static final double MARGIN = 1.0;
    /** The blast center above his feet: half a standing player (the sim measures from there). */
    private static final double BLAST_ABOVE_FEET = 0.9;

    private WeaponReach() {
    }

    /** A body aim (yaw on any wrapping, pitch within +-90) and what it is expected to do. */
    public record Aim(float yaw, float pitch, Vec3 expectFeet, String what) {
    }

    /** Whether a Wither Impact going off with his feet at {@code feet} reaches the mob's box. */
    public static boolean hyperionHits(Vec3 feet, AABB mob) {
        double r = HYPERION_RADIUS - MARGIN;
        return mob.distanceToSqr(feet.add(0, BLAST_ABOVE_FEET, 0)) <= r * r;
    }

    /** Whether a Wither Impact there cannot reach the mob's box at all ({@link #MARGIN} left out: between the two it may). */
    public static boolean hyperionMisses(Vec3 feet, AABB mob) {
        return mob.distanceToSqr(feet.add(0, BLAST_ABOVE_FEET, 0)) > HYPERION_RADIUS * HYPERION_RADIUS;
    }

    /** How far past the planned radius the mob still is from {@code feet} (<= 0 means it hits). */
    static double hyperionShortfall(Vec3 feet, AABB mob) {
        return Math.sqrt(mob.distanceToSqr(feet.add(0, BLAST_ABOVE_FEET, 0))) - (HYPERION_RADIUS - MARGIN);
    }

    /** Straight down: the dash goes nowhere and the blast is where he stands. */
    public static Aim hyperionInPlace(Player player, Vec3 feet) {
        return new Aim(player.getYRot(), 90f, feet, "Wither Impact in place");
    }

    /** Where a Wither Impact with this look puts his feet (the sim's dash model); null when it moves him under a block, or out of the rooms through a gap in an outer wall. */
    static Vec3 dash(Level level, Player player, Vec3 feet, float yaw, float pitch) {
        return dash(dashes(level, feet), feet, yaw, pitch);
    }

    /** Every Wither Impact from {@code feet}, for a search over many looks: casts go standing, whatever the pose is now. */
    static DashModel.Landings dashes(Level level, Vec3 feet) {
        return new DashModel.Landings(level, feet, STANDING_EYE, HYPERION_TELEPORT);
    }

    static Vec3 dash(DashModel.Landings from, Vec3 feet, float yaw, float pitch) {
        Vec3 land = from.along(TeleportUtils.getLook(yaw, pitch));
        return land == null || land.distanceToSqr(feet) < 1.0 || TeleportUtils.outside(land) ? null : land;
    }

    /**
     * One Hyperion hop toward the mob: candidate looks around the direction to it, each landing predicted by the sim's dash
     * model, the one landing closest kept. Null when none gets him at least 2 blocks closer or into the blast.
     */
    public static Aim hyperionHop(Level level, Player player, Vec3 feet, AABB mob) {
        // The standing eye, not the pose's: on the tick a kill is seen he may still crouch from the sneak held for a warp
        // (AutoClearFeature.primeWarpAfterCast) and the crouched eye's look is ~1.3 degrees off, so the hop would turn twice
        // and go a tick late. The hop goes standing.
        Vec3 eye = feet.add(0, STANDING_EYE, 0);
        Vec3 centre = mob.getCenter();
        TeleportUtils.Rotation direct = TeleportUtils.getDirection(eye, centre);
        double now = hyperionShortfall(feet, mob);
        DashModel.Landings from = dashes(level, feet);
        Aim best = null;
        double bestShort = now - 2.0;
        // Pass 1: the deepest landing 2+ blocks closer (it also reaches the plan's other mobs more often than a shallow "just
        // in range" one).
        Aim fallback = null;
        double fallShort = 1.0e-9;
        for (float dy : HOP_YAWS) {
            for (int pi = 0; pi <= FLAT_PITCHES.length; pi++) {
                float p = pi == 0 ? direct.pitch() : FLAT_PITCHES[pi - 1];
                float yaw = direct.yaw() + dy;
                float pitch = Mth.clamp(p, -89f, 89f);
                Vec3 land = dash(from, feet, yaw, pitch);
                if (land == null) {
                    continue;
                }
                double s = hyperionShortfall(land, mob);
                if (s < bestShort) {
                    bestShort = s;
                    best = new Aim(yaw, pitch, land, s <= 0 ? "Wither Impact hop onto the mob" : "Wither Impact hop toward it");
                }
                if (s < fallShort) {
                    fallShort = s;
                    fallback = new Aim(yaw, pitch, land, "Wither Impact hop onto the mob");
                }
                if (s <= 0 && dy == 0f) {
                    return best != null ? best : fallback;   // the straight line lands in range: no need to look further
                }
            }
        }
        if (best != null || fallback != null) {
            return best != null ? best : fallback;
        }
        // Pass 2, only when nothing flat helps: steep looks down, whose dash stops on the floor short.
        for (float dy : HOP_YAWS) {
            for (float p : STEEP_PITCHES) {
                float yaw = direct.yaw() + dy;
                Vec3 land = dash(from, feet, yaw, p);
                if (land != null && hyperionShortfall(land, mob) <= 0) {
                    return new Aim(yaw, p, land, "Wither Impact hop onto the mob");
                }
            }
        }
        return null;
    }

    private static final float[] HOP_YAWS = {0f, -12f, 12f, -25f, 25f, -40f, 40f};
    /** Tried only when no flat look helps: the dash stops on the floor short of a mob just out of range. */
    private static final float[] FLAT_PITCHES = {0f, -8f, 8f, 18f, -18f};
    private static final float[] STEEP_PITCHES = {30f, 45f, 60f};

    /** One Wither Impact look and the mobs ({@code mask}, bit i = mobs[i]) and known spawn spots its landing blast reaches. */
    public record Cast(Aim aim, long mask, int mobs, int spots, int fall) {
        /** Most mobs, then the shortest fall after the dash (the next cast waits for the ground), then most spots. */
        boolean beats(Cast o) {
            return o == null || mobs > o.mobs || mobs == o.mobs && (fall < o.fall || fall == o.fall && spots > o.spots);
        }

        Cast falling(int ticks) {
            return new Cast(aim, mask, mobs, spots, ticks);
        }
    }

    /**
     * Ticks a player whose feet are at {@code at} falls (vanilla gravity, v = (v - 0.08) * 0.98) before standing again: a
     * dash that ends in the air holds the next cast until he lands. The highest ground under his box corners within 24
     * blocks; 99 with none.
     */
    static int fallTicks(Level level, Player player, Vec3 at) {
        return fallTicks(at.y - groundUnder(level, player, at), 0);
    }

    /** Ticks a fall of {@code drop} blocks takes from a vertical speed of {@code v}; 99 for one that never ends. */
    static int fallTicks(double drop, double v) {
        int t = 0;
        for (double fallen = 0; fallen < drop - 1e-3 && t < 99; t++) {
            v = (v - 0.08) * 0.98;
            fallen -= v;
        }
        return t;
    }

    /** The top of the highest ground under his box corners within 24 blocks of {@code at}; -infinity with none. */
    static double groundUnder(Level level, Player player, Vec3 at) {
        double top = Double.NEGATIVE_INFINITY;
        for (int c = 0; c < 4; c++) {
            Vec3 from = at.add((c & 1) == 0 ? -0.29 : 0.29, 0.01, (c & 2) == 0 ? -0.29 : 0.29);
            BlockHitResult hit = level.clip(new ClipContext(from, from.add(0, -24, 0), ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.BLOCK) {
                top = Math.max(top, hit.getLocation().y);
            }
        }
        return top;
    }

    static final float[] FAN_PITCHES = {0f, 12f, 25f, 40f, 55f, 70f};
    static final int FAN_YAWS = 24;

    /** The mobs and spots a blast with his feet at {@code at} reaches. */
    static Cast castFrom(Aim aim, Vec3 at, List<AABB> mobs, List<Vec3> spots) {
        long mask = 0L;
        for (int i = 0; i < mobs.size() && i < 64; i++) {
            if (hyperionHits(at, mobs.get(i))) {
                mask |= 1L << i;
            }
        }
        int s = 0;
        double r = HYPERION_RADIUS - MARGIN;
        Vec3 blast = at.add(0, BLAST_ABOVE_FEET, 0);
        for (Vec3 p : spots) {
            if (p.distanceToSqr(blast) <= r * r) {
                s++;
            }
        }
        return new Cast(aim, mask, Long.bitCount(mask), s, 0);
    }

    /**
     * The one Wither Impact whose landing blast reaches mob {@code must} and the most other mobs, then the most known spawn
     * spots not yet holding a seen mob. Null when no look reaches {@code must}. Called once per plan key, never per tick.
     */
    public static Cast hyperionBest(Level level, Player player, Vec3 feet, List<AABB> mobs, int must, List<Vec3> spots) {
        Cast best = null;
        float base = player.getYRot();
        DashModel.Landings from = dashes(level, feet);
        for (int y = 0; y < FAN_YAWS; y++) {
            float yaw = base + y * (360f / FAN_YAWS);
            for (float pitch : FAN_PITCHES) {
                Vec3 land = dash(from, feet, yaw, pitch);
                if (land == null) {
                    continue;
                }
                Cast c = castFrom(new Aim(yaw, pitch, land, "Wither Impact across"), land, mobs, spots);
                if ((c.mask & (1L << must)) != 0 && (best == null || c.mobs >= best.mobs)) {
                    c = c.falling(fallTicks(level, player, land));
                    if (c.beats(best)) {
                        best = c;
                    }
                }
            }
        }
        return best;
    }

    /** Hops a greedy chain of {@link #hyperionHop}s needs to get the mob in range, or -1 past {@code maxHops}. */
    public static int hyperionHopsNeeded(Level level, Player player, Vec3 feet, AABB mob, int maxHops) {
        return hyperionHopChain(level, player, feet, mob, maxHops).hops();
    }

    /** A hop chain: hops (-1 none), the ticks fallen between them, and where the last one lands (its blast is the kill). */
    public record Chain(int hops, int fall, Vec3 end) {
        static final Chain NONE = new Chain(-1, 0, null);
    }

    /**
     * {hops, fall ticks} of that chain. A hop ending in the air is followed by a fall whose ticks are part of the price;
     * with no ground in 24 blocks there is no chain (-1). A fall after the last hop is not counted.
     */
    public static Chain hyperionHopChain(Level level, Player player, Vec3 feet, AABB mob, int maxHops) {
        Vec3 at = feet;
        int fall = 0;
        for (int hops = 0; hops <= maxHops; hops++) {
            if (hyperionHits(at, mob)) {
                return new Chain(hops, fall, at);
            }
            Aim next = hyperionHop(level, player, at, mob);
            if (next == null || next.expectFeet() == null) {
                break;
            }
            at = next.expectFeet();
            if (!hyperionHits(at, mob)) {
                double top = groundUnder(level, player, at);
                if (top == Double.NEGATIVE_INFINITY) {
                    break;
                }
                fall += fallTicks(level, player, at);
                at = new Vec3(at.x, top, at.z);
                if (hyperionHits(at, mob)) {
                    return hops + 2 <= maxHops ? new Chain(hops + 2, fall, at) : Chain.NONE;   // a cast in place after the fall
                }
            }
        }
        return Chain.NONE;
    }

    /**
     * Where a bat fired from {@code eye} along {@code dir} explodes: the first block (collision shape) or living mob it
     * meets, else in the air at {@link #SCEPTRE_PLAN_RANGE}. Armor stands (the star tags) are markers and are skipped.
     */
    public static Vec3 batImpact(Level level, Player player, Vec3 eye, Vec3 dir) {
        Vec3 hit = batImpactOrAir(level, player, eye, dir);
        return hit != null ? hit : eye.add(dir.scale(SCEPTRE_PLAN_RANGE));
    }

    /**
     * {@link #batImpact}, but null when the bat would meet nothing within {@link #SCEPTRE_PLAN_RANGE}. Where a bat that
     * meets nothing goes off is not known (the sim's flies ~29.6, past the plan's 24), so an aim whose blast is only "in
     * the air at 24" is no aim.
     */
    public static Vec3 batImpactOrAir(Level level, Player player, Vec3 eye, Vec3 dir) {
        Vec3 end = eye.add(dir.scale(SCEPTRE_PLAN_RANGE));
        BlockHitResult block = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                player));
        boolean air = block.getType() == HitResult.Type.MISS;
        Vec3 stop = air ? end : block.getLocation();
        Vec3 impact = air ? null : stop;
        double best = eye.distanceToSqr(stop);
        for (Entity e : level.getEntities(player, new AABB(eye, stop).inflate(1.0),
                e -> e instanceof LivingEntity && !(e instanceof ArmorStand) && e.isAlive()
                        && !(com.killer560.hub.modules.Modules.installed("mobesp")
                        && com.killer560.hub.mobesp.GhostMobs.dead(e)))) {
            java.util.Optional<Vec3> hit = e.getBoundingBox().clip(eye, stop);
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < best) {
                best = eye.distanceToSqr(hit.get());
                impact = hit.get();
            }
        }
        return impact;
    }

    /**
     * Blocks a Guided Bat flies a tick, for Auto Clear's trip costs. UNMEASURED on Hypixel: this is the sim's
     * {@code SimSpiritSceptre.SPEED}. A Hypixel measurement replaces it.
     */
    public static final double BAT_BLOCKS_PER_TICK = 1.02;
    /** Ticks from the decision to the bat leaving the hand: the body turns on one tick and the use goes out the next,
     *  from a rotation a movement packet has reported (Auto Clear's aimAndHold). */
    public static final int BAT_LAUNCH_TICKS = 1;

    /** Ticks a bat fired from {@code eye} along {@code aim} takes to go off: launch, then its flight to the impact. */
    public static int batTicks(Level level, Player player, Vec3 eye, Aim aim) {
        Vec3 impact = batImpact(level, player, eye, TeleportUtils.getLook(aim.yaw(), aim.pitch()));
        return BAT_LAUNCH_TICKS + (int) Math.ceil(eye.distanceTo(impact) / BAT_BLOCKS_PER_TICK);
    }

    /** Ticks a bat fired straight down at his own feet takes to go off (the sceptre's shot from a {@link #standSpot}). */
    public static int batDownTicks(Player player) {
        return BAT_LAUNCH_TICKS + (int) Math.ceil(player.getEyeHeight() / BAT_BLOCKS_PER_TICK);
    }

    // ---- leading a moving mob ----

    /** Slower than this (blocks a tick, over the last ticks) a mob is aimed at where it stands. */
    public static final double LEAD_MIN_SPEED = 0.03;
    /** No lead past this many ticks of flight: a mob does not keep one heading that long. */
    public static final int LEAD_MAX_TICKS = 24;

    /**
     * How far a mob moving at {@code velocity} (blocks a tick) goes before a bat fired now from {@code eye} reaches it:
     * fixed-point steps on the flight time, capped at {@link #LEAD_MAX_TICKS}. Zero below {@link #LEAD_MIN_SPEED}.
     */
    public static Vec3 leadOffset(Vec3 eye, Vec3 target, Vec3 velocity) {
        if (velocity == null || velocity.horizontalDistance() < LEAD_MIN_SPEED) {
            return Vec3.ZERO;
        }
        double t = BAT_LAUNCH_TICKS + eye.distanceTo(target) / BAT_BLOCKS_PER_TICK;
        for (int i = 0; i < 6; i++) {
            t = Math.min(LEAD_MAX_TICKS, t);
            Vec3 at = target.add(velocity.scale(t));
            t = BAT_LAUNCH_TICKS + eye.distanceTo(at) / BAT_BLOCKS_PER_TICK;
        }
        t = Math.min(LEAD_MAX_TICKS, t);
        // Horizontal only: a walking mob's vertical motion is steps and falls, not a heading.
        return new Vec3(velocity.x * t, 0.0, velocity.z * t);
    }

    // ---- one bat, one kill ----

    /** Guided Bat's damage, hypixelskyblock.minecraft.wiki "Spirit Sceptre": "Shoots a guided spirit bat, following your
     *  aim and exploding for 2,000 damage", Intelligence Scaling 0.2. */
    public static final double BAT_BASE_DAMAGE = 2000.0;
    public static final double BAT_INT_SCALING = 0.2;

    /**
     * A floor under one bat's damage from his maximum mana (Skyblock's maximum mana is 100 plus his Intelligence): the
     * wiki's base times (1 + Intelligence / 100 * 0.2), and nothing else - every ability damage bonus only adds to it,
     * so the real hit is at least this. -1 with no mana figure seen.
     */
    public static double batDamageFloor(long manaMax) {
        if (manaMax <= 0) {
            return -1;
        }
        double intelligence = Math.max(0, manaMax - 100);
        return BAT_BASE_DAMAGE * (1.0 + intelligence / 100.0 * BAT_INT_SCALING);
    }

    /** The health at the end of a mob's name tag ("✯ Zombie 337.5k❤", "1.4M/2M❤", "800❤" - the first figure), bounded
     *  quantifiers only (the tag is server text, LESSONS); -1 when there is none. */
    private static final java.util.regex.Pattern TAG_HEALTH = java.util.regex.Pattern.compile(
            "(\\d{1,4}(?:,\\d{3}){0,3}(?:\\.\\d{1,3})?)([kMB]?)(?:/\\d{1,4}(?:,\\d{3}){0,3}(?:\\.\\d{1,3})?[kMB]?)?❤\\s{0,2}$");

    public static double tagHealth(String tag) {
        if (tag == null) {
            return -1;
        }
        java.util.regex.Matcher m = TAG_HEALTH.matcher(tag);
        if (!m.find()) {
            return -1;
        }
        try {
            double v = Double.parseDouble(m.group(1).replace(",", ""));
            return switch (m.group(2)) {
                case "k" -> v * 1_000;
                case "M" -> v * 1_000_000;
                case "B" -> v * 1_000_000_000;
                default -> v;
            };
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static boolean sceptreHits(Vec3 impact, AABB mob) {
        double r = SCEPTRE_RADIUS - MARGIN;
        return mob.distanceToSqr(impact) <= r * r;
    }

    /** His standing eye over feet. */
    static final double STANDING_EYE = 1.62;

    /**
     * Whether a sceptre bat fired from {@code feet} reaches the mob for the room's stand blocks: fired straight down, or a
     * straight shot within {@link #SCEPTRE_PLAN_RANGE} whose first block on the way is within the planned blast radius.
     * A cut of {@link #sceptreAim}: whatever this says reaches, the aim finds.
     */
    public static boolean sceptreReachesFrom(Level level, Vec3 feet, AABB mob) {
        return sceptreReachesFrom(level, feet, mob, SCEPTRE_PLAN_RANGE);
    }

    /** {@link #sceptreReachesFrom} with straight shots only out to {@code range} (at most the plan range). */
    public static boolean sceptreReachesFrom(Level level, Vec3 feet, AABB mob, double range) {
        if (sceptreHits(feet, mob)) {
            return true;
        }
        range = Math.min(range, SCEPTRE_PLAN_RANGE);
        Vec3 eye = feet.add(0, STANDING_EYE, 0);
        Vec3 c = mob.getCenter();
        if (eye.distanceToSqr(c) > (range + 1.0) * (range + 1.0)) {
            return false;
        }
        Vec3[] points = {c, new Vec3(c.x, mob.maxY - 0.2, c.z)};
        for (Vec3 p : points) {
            if (eye.distanceTo(p) > range) {
                continue;
            }
            BlockHitResult hit = level.clip(new ClipContext(eye, p, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()));
            Vec3 impact = hit.getType() == HitResult.Type.MISS ? p : hit.getLocation();
            if (sceptreHits(impact, mob)) {
                TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, p);
                if (batAimHolds(level, eye, r.yaw(), r.pitch(), impact, mob)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- a far bat's aim must hold for the bat's spread: the sim's bats leave the look by up to SimSpiritSceptre.SPREAD
    // (0.06 an axis, a few degrees), so a straight shot at a zombie 20 blocks off can pass it by a block or two.
    // Hypixel's spread is unmeasured. ----

    /** Each aim farther than {@link #HOLD_FROM} is also cast this many degrees off in yaw and in pitch, and every one of
     *  those must still go off within the planned radius of the mob. */
    public static final float BAT_AIM_SPREAD_DEG = 3.0f;
    /** Nearer than this (eye to impact) a bat's spread is a fraction of a block: no check. */
    public static final double HOLD_FROM = 10.0;

    /** Where a bat along {@code dir} goes off for the hold check: the mob's own box, else the first block within
     *  {@link #SCEPTRE_PLAN_RANGE}; null in the air. Other entities are not looked at. */
    private static Vec3 impactAlong(Level level, Vec3 eye, Vec3 dir, AABB mob) {
        Vec3 end = eye.add(dir.scale(SCEPTRE_PLAN_RANGE));
        BlockHitResult block = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                net.minecraft.world.phys.shapes.CollisionContext.empty()));
        boolean air = block.getType() == HitResult.Type.MISS;
        Vec3 stop = air ? end : block.getLocation();
        java.util.Optional<Vec3> onMob = mob.clip(eye, stop);
        if (onMob.isPresent()) {
            return onMob.get();
        }
        return air ? null : stop;
    }

    /**
     * Whether a bat fired along {@code yaw}/{@code pitch} still goes off within the planned radius of the mob when it
     * leaves the look by {@link #BAT_AIM_SPREAD_DEG} either way in yaw or in pitch. True for an impact nearer than
     * {@link #HOLD_FROM}.
     */
    public static boolean batAimHolds(Level level, Vec3 eye, float yaw, float pitch, Vec3 impact, AABB mob) {
        if (impact == null || eye.distanceTo(impact) <= HOLD_FROM) {
            return impact != null;
        }
        float s = BAT_AIM_SPREAD_DEG;
        float[][] nudges = {{s, 0f}, {-s, 0f}, {0f, s}, {0f, -s}};
        for (float[] n : nudges) {
            Vec3 at = impactAlong(level, eye, TeleportUtils.getLook(yaw + n[0], Mth.clamp(pitch + n[1], -90f, 90f)), mob);
            if (at == null || !sceptreHits(at, mob)) {
                return false;
            }
        }
        return true;
    }

    /**
     * An aim from where he stands whose bat goes off within reach of the mob: straight at it first, then at points of
     * its box, then a fan of looks around it (which is what finds a wall face next to a mob standing inside the wall).
     * Null when nothing from here reaches it.
     */
    public static Aim sceptreAim(Level level, Player player, Vec3 eye, AABB mob) {
        List<Vec3> points = new ArrayList<>();
        Vec3 c = mob.getCenter();
        points.add(c);
        points.add(new Vec3(c.x, mob.maxY - 0.2, c.z));
        points.add(new Vec3(c.x, mob.minY + 0.2, c.z));
        for (Vec3 p : points) {
            if (eye.distanceTo(p) > SCEPTRE_PLAN_RANGE) {
                continue;
            }
            TeleportUtils.Rotation r = TeleportUtils.getDirection(eye, p);
            Vec3 impact = batImpactOrAir(level, player, eye, TeleportUtils.getLook(r.yaw(), r.pitch()));
            if (impact != null && sceptreHits(impact, mob) && batAimHolds(level, eye, r.yaw(), r.pitch(), impact, mob)) {
                return new Aim(r.yaw(), Mth.clamp(r.pitch(), -90f, 90f), null, "Guided Bat at the mob");
            }
        }
        if (eye.distanceTo(c) > SCEPTRE_PLAN_RANGE + SCEPTRE_RADIUS) {
            return null;
        }
        TeleportUtils.Rotation direct = TeleportUtils.getDirection(eye, c);
        Aim best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dy = -40; dy <= 40; dy += 5) {
            for (int dp = -45; dp <= 45; dp += 5) {
                float yaw = direct.yaw() + dy;
                float pitch = Mth.clamp(direct.pitch() + dp, -90f, 90f);
                Vec3 impact = batImpactOrAir(level, player, eye, TeleportUtils.getLook(yaw, pitch));
                if (impact == null || !sceptreHits(impact, mob)) {
                    continue;
                }
                double d = mob.distanceToSqr(impact);
                if (d < bestDist && batAimHolds(level, eye, yaw, pitch, impact, mob)) {
                    bestDist = d;
                    best = new Aim(yaw, pitch, null, "Guided Bat into the block beside the mob");
                }
            }
        }
        if (best == null) {
            // Straight down at his own feet, what the room's plan and standSpot count on. The fan above stops 45 degrees off the
            // line to the mob, so on a planned block whose mob sat behind a wall nothing here matched the plan.
            float yaw = player.getYRot();
            Vec3 impact = batImpactOrAir(level, player, eye, TeleportUtils.getLook(yaw, 90f));
            if (impact != null && sceptreHits(impact, mob)) {
                best = new Aim(yaw, 90f, null, "Guided Bat at his feet");
            }
        }
        return best;
    }

    /**
     * A block to etherwarp ONTO (solid, two air above - what {@code ClearExecutor.etherPath} wants) from which the
     * weapon reaches the mob: for the Hyperion the blast where he lands, for the sceptre a bat fired straight down at his
     * own feet. Nearest to the mob first, then nearest to him. Null when none within 5 blocks of it.
     */
    public static BlockPos standSpot(Level level, Player player, AABB mob, AutoClearConfig.Weapon weapon) {
        BlockPos base = BlockPos.containing(mob.getCenter());
        BlockPos best = null;
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        double bestScore = Double.MAX_VALUE;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                // The server refuses every warp into a trap room or the Teleport Maze: no stand there.
                if (layout != null && com.killer560.hub.livemap.autoclear.AutoClearUtils.refusesAbilities(layout,
                        layout.roomAtWorld(base.getX() + dx + 0.5, base.getZ() + dz + 0.5))) {
                    continue;
                }
                for (int dy = -5; dy <= 3; dy++) {
                    BlockPos pos = base.offset(dx, dy, dz);
                    Vec3 feet = new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
                    boolean hits = weapon == AutoClearConfig.Weapon.HYPERION ? hyperionHits(feet, mob)
                            : sceptreHits(feet, mob);
                    if (!hits || !TeleportUtils.standable(pos)) {
                        continue;
                    }
                    double score = mob.distanceToSqr(feet.add(0, 1.0, 0)) * 4.0 + feet.distanceToSqr(player.position()) * 0.01;
                    if (score < bestScore) {
                        bestScore = score;
                        best = pos;
                    }
                }
            }
        }
        return best;
    }
}
