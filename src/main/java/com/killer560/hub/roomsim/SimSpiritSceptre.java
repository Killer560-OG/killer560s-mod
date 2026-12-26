package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The sim's Spirit Sceptre: a bat flies out along the look vector and explodes on the first block or mob (or at the end
 * of its range), damaging in a sphere as the real ability does. Split out of {@code SimItems} so the flight can own a
 * client tick; {@code SimItems.useOnServer} still routes {@code BAT_WAND} here. Gated on {@link SimState#canAct};
 * particles and sound are client-side, damage is applied on the integrated server's thread.
 */
public final class SimSpiritSceptre {

    /** Bats per cast: ONE (several, trailing flame, read as a beam). */
    private static final int BATS = 1;

    /** Ticks between one bat leaving and the next, so it reads as a burst rather than one clump. */
    private static final int LAUNCH_GAP = 2;

    /** Blocks a bat covers per client tick ({@link #MAX_FLIGHT_TICKS} keeps the range about 30 blocks). */
    private static final double SPEED = 1.02;

    /** How many ticks a bat may fly before it gives up - {@code SPEED * this} is its range in blocks. */
    private static final int MAX_FLIGHT_TICKS = 29;

    /** How far off the look vector a bat may wander, per axis, at launch. */
    private static final double SPREAD = 0.06;

    /** The radius the explosion damages in: 6, Hypixel's own number (wiki). Auto Clear keeps its own copy ({@code autoclear.WeaponReach}). */
    public static final double BLAST_RADIUS = 6.0;

    /** Damage one bat's explosion does: an approximation, not Hypixel's formula; sim mobs have one health, so a hit kills. */
    private static final float BLAST_DAMAGE = 30.0f;

    private static final double BLAST_KNOCKBACK = 0.6;

    /** How far in front of the eye a bat starts, so its trail is not drawn inside his own head. */
    private static final double MUZZLE = 0.8;

    private static final Random RNG = new Random();

    /** One bat in flight. Mutable on purpose - there are at most a handful and they are stepped every tick. */
    private static final class Bat {
        Vec3 at;
        Vec3 velocity;
        int delay;
        int ticksLeft = MAX_FLIGHT_TICKS;
        /** The real bat entity carrying this one, or null before it has been spawned. */
        java.util.UUID entity;
        /** The co-op guest who fired it (its blast hurts as that player, its flight passes through them); null: the host. */
        java.util.UUID owner;
    }

    /** A REAL BAT, not a line of particles: each projectile carries a {@code Bat} entity moved along the path (no AI, no gravity, invulnerable, silent) and discarded when it goes off. */
    private static void spawnBatEntity(Minecraft client, Bat bat) {
        var server = client.getSingleplayerServer();
        if (server == null) return;
        Vec3 at = bat.at;
        // McEntities.BAT and snapTo (the compat spellings, as SimMiniboss and SimMobs use). The id is chosen here so the
        // render thread can move and remove the bat at once; the entity is built on the server thread.
        java.util.UUID id = java.util.UUID.randomUUID();
        bat.entity = id;
        server.execute(() -> {
            net.minecraft.world.entity.ambient.Bat entity =
                    new net.minecraft.world.entity.ambient.Bat(
                            com.killer560.hub.compat.McEntities.BAT, server.overworld());
            entity.setUUID(id);
            entity.snapTo(at.x, at.y, at.z, 0f, 0f);
            entity.setNoGravity(true);
            entity.setNoAi(true);
            com.killer560.hub.compat.McEntities.setInvulnerable(entity, true);
            server.overworld().addFreshEntity(entity);
        });
    }

    /** Moves this one's bat entity to where the flight has got to. */
    private static void moveBatEntity(Minecraft client, Bat bat, Vec3 to) {
        var server = client.getSingleplayerServer();
        if (server == null || bat.entity == null) return;
        java.util.UUID id = bat.entity;
        server.execute(() -> {
            Entity entity = server.overworld().getEntity(id);
            if (entity != null) {
                entity.snapTo(to.x, to.y, to.z, entity.getYRot(), 0f);
            }
        });
    }

    /** Takes this one's bat entity away - it has exploded, or the sim has closed. */
    private static void removeBatEntity(Minecraft client, Bat bat) {
        var server = client.getSingleplayerServer();
        if (server == null || bat.entity == null) return;
        java.util.UUID id = bat.entity;
        bat.entity = null;
        server.execute(() -> {
            Entity entity = server.overworld().getEntity(id);
            if (entity != null) {
                entity.discard();
            }
        });
    }

    private static final List<Bat> FLYING = new ArrayList<>();

    private SimSpiritSceptre() {
    }

    /** Call once from {@code ModBoot#onInitializeClient}. */
    public static void register() { ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimSpiritSceptre.tick", SimSpiritSceptre::tick)); }

    /** Right-click: launch a burst; returns whether anything was fired, so the caller can fall through to normal item behavior. */
    public static boolean fire(Minecraft client) { return fire(client, null); }

    /** {@link #fire(Minecraft)} for a co-op guest (its UUID; null for the host), aimed through SimAim. */
    static boolean fire(Minecraft client, java.util.UUID guest) {
        if (!SimState.canAct(client) || client.player == null || client.level == null) return false;
        // Hypixel drops a cast this close to the caster's last one that went off (4+ ticks apart always drew a bat, 2-3 apart
        // under half); the use is still taken (no item fallback) but no bat flies.
        long now = client.level.getGameTime();
        Long last = LAST_CAST.get(guest);
        if (last != null && now - last < MIN_CAST_GAP_TICKS && now >= last) {
            droppedCasts++;
            return true;
        }
        if (forceDrop > 0) {   // the testkit's stand-in for a cast the server ignores
            forceDrop--;
            droppedCasts++;
            return true;
        }
        LAST_CAST.put(guest, now);
        // SimAim: the aim the use packet carried when the server fired this, his own otherwise.
        Vec3 eye = SimAim.eye(client.player);
        Vec3 look = SimAim.look(client.player);
        for (int i = 0; i < BATS; i++) {
            Bat bat = new Bat();
            bat.delay = i * LAUNCH_GAP;
            bat.owner = guest;
            Vec3 dir = look.add(
                    (RNG.nextDouble() - 0.5) * 2 * SPREAD,
                    (RNG.nextDouble() - 0.5) * 2 * SPREAD,
                    (RNG.nextDouble() - 0.5) * 2 * SPREAD).normalize();
            bat.at = eye.add(dir.scale(MUZZLE));
            bat.velocity = dir.scale(SPEED);
            spawnBatEntity(client, bat);
            FLYING.add(bat);
        }
        // From the server, so every player in the sim hears it (co-op guests too), not this client alone.
        var server = client.getSingleplayerServer();
        java.util.UUID who = guest != null ? guest : client.player.getUUID();
        if (server != null) {
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(who);
                if (sp != null) {
                    sp.level().playSound(null, eye.x, eye.y, eye.z, SoundEvents.BAT_TAKEOFF, SoundSource.PLAYERS, 0.9f, 1.4f);
                }
            });
        }
        return true;
    }

    /** Throws away anything still in the air - for leaving the sim, so a bat cannot outlive its world. */
    public static void clear() {
        Minecraft client = Minecraft.getInstance();
        for (Bat bat : FLYING) {
            removeBatEntity(client, bat);
        }
        FLYING.clear();
        LAST_CAST.clear();
    }

    /** Bats currently in the air. For tests, which otherwise cannot tell "fired" from "did nothing". */
    public static int inFlight() { return FLYING.size(); }

    /** Ticks a caster's next Guided Bat must come after the last one that went off, or the server drops it. */
    static final int MIN_CAST_GAP_TICKS = 4;
    /** Game tick of each caster's last cast that went off (null key: the host). */
    private static final java.util.Map<java.util.UUID, Long> LAST_CAST = new java.util.HashMap<>();
    private static int droppedCasts;
    private static int forceDrop;

    /** For the testkit: the next {@code n} casts make no bat, as if the server ignored them. */
    public static void dropNextCasts(int n) { forceDrop = n; }

    /** For the testkit: uses that cast nothing because they came too soon after the last bat, ever (only goes up). */
    public static int droppedCasts() { return droppedCasts; }

    /** How many blasts have gone off since the game started - a counter a test can watch change. */
    public static int blasts() { return blastCount; }

    private static int blastCount;

    /** Players the last blast's particles were sent to (every player in the sim's level), for tests. */
    private static volatile int lastBlastViewers;

    public static int lastBlastViewersForTest() { return lastBlastViewers; }

    private static void tick(Minecraft client) {
        if (FLYING.isEmpty()) return;
        if (!SimState.canAct(client) || client.level == null) {
            clear();
            return;
        }
        // Copied before stepping: a bat that finishes is removed from the live list while this walks it.
        List<Bat> still = new ArrayList<>(FLYING.size());
        for (Bat bat : FLYING) {
            if (bat.delay > 0) {
                bat.delay--;
                still.add(bat);
                continue;
            }
            if (step(client, bat)) {
                still.add(bat);
            }
        }
        FLYING.clear();
        FLYING.addAll(still);
    }

    /** The look of the player who fired (host: his own, guest: the server's copy), or null if it cannot be read. */
    private static Vec3 casterLook(Minecraft client, java.util.UUID owner) {
        if (owner == null) return client.player == null ? null : client.player.getLookAngle();
        var server = client.getSingleplayerServer();
        var sp = server == null ? null : server.getPlayerList().getPlayer(owner);
        return sp == null ? null : sp.getLookAngle();
    }

    /** The heading of the first bat in flight, for tests. Null when none. */
    public static Vec3 headingForTest() { return FLYING.isEmpty() ? null : FLYING.get(0).velocity; }

    /** @return whether the bat is still flying */
    private static boolean step(Minecraft client, Bat bat) {
        // Hypixel's bat steers toward where the caster is looking: the heading is the caster's current look every tick, at SPEED.
        Vec3 look = casterLook(client, bat.owner);
        if (look != null) bat.velocity = look.scale(SPEED);
        Vec3 from = bat.at;
        Vec3 to = from.add(bat.velocity);

        // A mob first, then the wall: whichever is nearer explodes the bat, and both can be in one block-sized step.
        Entity hitEntity = null;
        double nearest = Double.MAX_VALUE;
        AABB sweep = new AABB(from, to).inflate(0.3);
        for (Entity e : client.level.getEntities(client.player, sweep,
                e -> e instanceof LivingEntity && e.isAlive() && e != client.player
                        && (bat.owner == null || !bat.owner.equals(e.getUUID())))) {
            var clip = e.getBoundingBox().inflate(0.3).clip(from, to);
            if (clip.isEmpty()) continue;
            double d = from.distanceToSqr(clip.get());
            if (d < nearest) {
                nearest = d;
                hitEntity = e;
            }
        }

        BlockHitResult wall = client.level.clip(new ClipContext(
                from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, client.player));
        boolean wallFirst = wall != null && wall.getType() != HitResult.Type.MISS
                && (hitEntity == null || from.distanceToSqr(wall.getLocation()) < nearest);
        // No particle trail: the bat entity is the thing to watch, and particles behind it read as a beam.

        if (hitEntity != null && !wallFirst) {
            removeBatEntity(client, bat);
            explode(client, hitEntity.getBoundingBox().getCenter(), bat.owner);
            return false;
        }
        if (wallFirst) {
            removeBatEntity(client, bat);
            explode(client, wall.getLocation(), bat.owner);
            return false;
        }
        bat.at = to;
        moveBatEntity(client, bat, to);
        if (--bat.ticksLeft <= 0) {
            removeBatEntity(client, bat);
            explode(client, to, bat.owner);
            return false;
        }
        return true;
    }

    /**
     * One bat's explosion, all on the server: particles and sound go to every player in the sim, and the damage is the
     * server's own view of what is in range (as {@code SimAbilities.teleport} and {@code SimDoors.openDoor}).
     */
    private static void explode(Minecraft client, Vec3 centre, java.util.UUID guest) {
        blastCount++;
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null) return;
        java.util.UUID uuid = guest != null ? guest : client.player.getUUID();
        server.execute(() -> {
            var sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) return;
            ServerLevel level = (ServerLevel) sp.level();
            lastBlastViewers = level.sendParticles(ParticleTypes.EXPLOSION, centre.x, centre.y, centre.z, 1, 0.0, 0.0, 0.0, 0.0);
            level.sendParticles(ParticleTypes.SOUL, centre.x, centre.y, centre.z, 8,
                    BLAST_RADIUS / 4, BLAST_RADIUS / 4, BLAST_RADIUS / 4, 0.02);
            level.playSound(null, centre.x, centre.y, centre.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS,
                    0.5f, 1.6f);
            AABB blast = AABB.ofSize(centre, BLAST_RADIUS * 2, BLAST_RADIUS * 2, BLAST_RADIUS * 2);
            var source = level.damageSources().playerAttack(sp);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, blast,
                    e -> e.isAlive() && e != sp)) {
                // The BOX is a box; the blast is a sphere (without this the corners reach 5.2 blocks, the faces 3).
                if (target.getBoundingBox().distanceToSqr(centre) > BLAST_RADIUS * BLAST_RADIUS) continue;
                target.hurtServer(level, source, BLAST_DAMAGE);
                // Vanilla's own convention: the vector points FROM the target TO the blast, and knockback()
                // pushes the other way.
                com.killer560.hub.compat.McEntities.knockback(
                        target, BLAST_KNOCKBACK, centre.x - target.getX(), centre.z - target.getZ());
            }
        });
    }
}
