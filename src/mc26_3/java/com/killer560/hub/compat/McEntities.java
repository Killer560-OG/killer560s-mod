package com.killer560.hub.compat;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;

/**
 * Entity types, which live on {@code EntityTypes} from 26.2. The generic parameter is spelled out on each: a
 * wildcard compiles here but breaks callers wanting {@code EntityType<? extends Zombie>}. Add to every version's copy.
 */
public final class McEntities {

    private McEntities() {
    }

    public static final EntityType<net.minecraft.world.entity.ambient.Bat> BAT = EntityTypes.BAT;
    public static final EntityType<net.minecraft.world.entity.monster.Blaze> BLAZE = EntityTypes.BLAZE;
    public static final EntityType<net.minecraft.world.entity.monster.Enderman> ENDERMAN = EntityTypes.ENDERMAN;
    public static final EntityType<net.minecraft.world.entity.boss.enderdragon.EndCrystal> END_CRYSTAL = EntityTypes.END_CRYSTAL;
    public static final EntityType<net.minecraft.world.entity.item.FallingBlockEntity> FALLING_BLOCK = EntityTypes.FALLING_BLOCK;
    public static final EntityType<net.minecraft.world.entity.LightningBolt> LIGHTNING_BOLT = EntityTypes.LIGHTNING_BOLT;
    public static final EntityType<net.minecraft.world.entity.monster.Silverfish> SILVERFISH = EntityTypes.SILVERFISH;
    public static final EntityType<net.minecraft.world.entity.animal.sheep.Sheep> SHEEP = EntityTypes.SHEEP;
    public static final EntityType<net.minecraft.world.entity.monster.skeleton.Skeleton> SKELETON = EntityTypes.SKELETON;
    public static final EntityType<net.minecraft.world.entity.monster.zombie.Zombie> ZOMBIE = EntityTypes.ZOMBIE;
    public static final EntityType<net.minecraft.world.entity.monster.Giant> GIANT = EntityTypes.GIANT;
    public static final EntityType<net.minecraft.world.entity.boss.wither.WitherBoss> WITHER = EntityTypes.WITHER;
    public static final EntityType<net.minecraft.world.entity.boss.enderdragon.EnderDragon> ENDER_DRAGON = EntityTypes.ENDER_DRAGON;

    /**
     * Horizontal knockback, the way a Skyblock ability applies it. The extra source and strength arguments are unread
     * by vanilla; a generic source and zero are passed rather than null. {@code dx}/{@code dz} point FROM the target TO
     * the attacker, and knockback pushes the opposite way.
     */
    public static void knockback(net.minecraft.world.entity.LivingEntity target,
                                 double strength, double dx, double dz) {
        target.knockback(strength, dx, dz, target.damageSources().generic(), 0.0f);
    }

    /** Makes an entity immune to damage for good ({@code setPermanentlyInvulnerable} on 26.3). */
    public static void setInvulnerable(net.minecraft.world.entity.Entity entity, boolean invulnerable) {
        entity.setPermanentlyInvulnerable(invulnerable);
    }

    /** The hurt-cooldown ticks left (a getter/setter here, a public field on 26.2). */
    public static int invulnerableTime(net.minecraft.world.entity.Entity entity) {
        return entity.getInvulnerableTime();
    }

    public static void setInvulnerableTime(net.minecraft.world.entity.Entity entity, int ticks) {
        entity.setInvulnerableTime(ticks);
    }

    /** Where an entity's active interpolation is heading (the last position the server sent). */
    public static net.minecraft.world.phys.Vec3 interpolationTarget(net.minecraft.world.entity.InterpolationHandler handler) {
        return handler.target().position();
    }

    /** A server-side drop of a stack at the player's feet (inventory full). */
    public static void serverDrop(net.minecraft.server.level.ServerPlayer player, net.minecraft.world.item.ItemStack stack) {
        player.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
    }

}
