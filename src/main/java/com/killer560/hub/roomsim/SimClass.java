package com.killer560.hub.roomsim;

import com.killer560.hub.util.FeatureGuard;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;


/**
 * The Mage's left-click beam (Mage Staff); fires only while the Sim Class ({@link SimClasses},
 * {@link SimClassAbilities}) is Mage. Hitscan along the look vector, stopping at the first wall; the damage is a large
 * number so a mob that kept its real health still dies.
 */
public final class SimClass {

    /** How far the beam reaches: across a room, not into the next. */
    private static final double BEAM_RANGE = 30.0;

    /** How much a mob's hitbox is widened (the target, not the beam). */
    private static final double BEAM_RADIUS = 0.6;

    /** Far above any sim mob's health, so nothing survives a hit it visibly took. */
    /** Lethal to any sim mob like a Terminator arrow's 10,000, but distinguishable: a boss dragon takes a beam as 1/5 of its health. */
    public static final float BEAM_DAMAGE = 10_001f;

    private static int lastBeamTick;
    private static int tickCounter;
    private static boolean wasAttacking;

    private SimClass() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("SimClass.tick", SimClass::tick));
    }

    private static void tick(Minecraft client) {
        tickCounter++;
        if (!SimState.canAct(client) || client.options == null) {
            wasAttacking = false;
            return;
        }
        boolean attacking = client.options.keyAttack.isDown();
        // On the PRESS, not while held: a held key would keep shooting wherever the camera points.
        boolean pressed = attacking && !wasAttacking;
        wasAttacking = attacking;
        redrawLingeringBeam(client);
        SimTerminator.tick();
        if (!pressed || tickCounter - lastBeamTick < SimAttackSpeed.meleeInterval()) return;
        // The Terminator takes the left click entirely; the beam is for any other item.
        var held = client.player == null ? null : client.player.getMainHandItem();
        if (held != null && SimTerminator.ITEM_ID.equals(
                com.killer560.hub.cheatutils.CheatUtils.skyblockId(held))) {
            if (SimTerminator.readyToFire()) {
                SimTerminator.use(client, true);
            }
            return;
        }
        // Not right after an ability: a right-click ability makes the client swing, which reads as a left click.
        if (SimAbilities.usedAbilityRecently()) return;
        // The beam is the Mage Staff passive; other classes swing as vanilla does.
        if (SimClasses.self().cls() != com.killer560.hub.dungeonclass.DungeonClass.MAGE) return;
        lastBeamTick = tickCounter;
        fire(client);
    }

    /** Keeps the last beam on screen for {@link #BEAM_LINGER_TICKS}, re-emitted from the stored endpoints (not re-fired, which would re-aim and hit again). */
    private static void redrawLingeringBeam(Minecraft client) {
        if (lingerTicks <= 0 || lingerFrom == null || lingerTo == null || client.level == null) return;
        lingerTicks--;
        drawBeam(client, lingerFrom, lingerTo);
    }

    /** Particles along the beam: client side (a picture only), spaced by distance, started slightly out from the eye. */
    private static void drawBeam(Minecraft client, Vec3 from, Vec3 to) {
        Vec3 delta = to.subtract(from);
        double length = delta.length();
        if (length < 0.01) return;
        Vec3 dir = delta.scale(1.0 / length);
        for (double d = BEAM_PARTICLE_START; d < length; d += BEAM_PARTICLE_SPACING) {
            Vec3 at = from.add(dir.scale(d));
            client.level.addParticle(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                    at.x, at.y, at.z, 0.0, 0.0, 0.0);
        }
    }

    /** How far apart the beam's particles sit, and how far out the first one starts. */
    private static final double BEAM_PARTICLE_SPACING = 0.4;
    private static final double BEAM_PARTICLE_START = 1.0;

    /** Ticks the beam is re-drawn after the shot ({@link #redrawLingeringBeam}); under the cooldown so two shots never merge. */
    private static final int BEAM_LINGER_TICKS = 8;

    private static Vec3 lingerFrom;
    private static Vec3 lingerTo;
    private static int lingerTicks;

    /** Fires the beam at the FIRST mob whose hitbox the ray crosses, stopping at the first wall (zero pierce). */
    private static void fire(Minecraft client) {
        var player = client.player;
        Vec3 eye = player.getEyePosition();
        // getLookAngle, not getViewVector: that one answers with ViewFreeze's held camera (see SimAbilities.dashTarget).
        Vec3 look = player.getLookAngle();
        Vec3 end = eye.add(look.scale(BEAM_RANGE));

        // The wall first: nothing past it can be hit.
        BlockHitResult wall = client.level.clip(new ClipContext(
                eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 stop = wall != null && wall.getType() == HitResult.Type.BLOCK ? wall.getLocation() : end;

        // The box only narrows the candidates; the exact ray test below is the hit shape.
        AABB search = new AABB(eye, stop).inflate(BEAM_RADIUS);
        Entity nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (Entity e : client.level.getEntities(player, search,
                e -> e instanceof LivingEntity && e.isAlive() && e != player)) {
            AABB box = e.getBoundingBox().inflate(BEAM_RADIUS * 0.5);
            var hit = box.clip(eye, stop);
            if (hit.isEmpty()) continue;
            double d = eye.distanceToSqr(hit.get());
            if (d < nearestDist) {
                nearestDist = d;
                nearest = e;
            }
        }
        // Drawn to where the beam actually stopped (mob, wall or full range), not always to maximum range.
        Vec3 visibleEnd = nearest != null
                ? nearest.getBoundingBox().getCenter()
                : stop;
        drawBeam(client, eye, visibleEnd);
        lingerFrom = eye;
        lingerTo = visibleEnd;
        lingerTicks = BEAM_LINGER_TICKS;

        if (nearest == null) {
            // Nothing living in the way: the beam ends on a block, maybe a Creeper Beams lantern out of click reach.
            com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.shotAlong(client, eye, look, BEAM_RANGE);
            return;
        }
        var server = client.getSingleplayerServer();
        if (server == null) return;
        java.util.UUID id = nearest.getUUID();
        java.util.UUID shooter = player.getUUID();
        server.execute(() -> {
            ServerLevel level = server.overworld();
            var sp = server.getPlayerList().getPlayer(shooter);
            if (sp == null) return;
            if (level.getEntity(id) instanceof LivingEntity living && living.isAlive()) {
                // playerAttack, NOT magic(): SimMobs blocks every damage source with no entity behind it.
                living.hurtServer(level, level.damageSources().playerAttack(sp), BEAM_DAMAGE);
            }
        });
    }
}
