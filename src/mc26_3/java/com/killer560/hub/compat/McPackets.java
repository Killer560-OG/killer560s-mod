package com.killer560.hub.compat;

import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import it.unimi.dsi.fastutil.ints.IntList;

/**
 * Packet field reads that differ between Minecraft versions (26.3 copy: records, a per-axis particle max speed, and a
 * {@code VecDelta} move). Every version's copy has the same public signatures.
 */
public final class McPackets {
    private McPackets() {
    }

    public static InteractionHand useItemHand(ServerboundUseItemPacket p) {
        return p.hand();
    }

    public static float useItemYRot(ServerboundUseItemPacket p) {
        return p.yRot();
    }

    public static float useItemXRot(ServerboundUseItemPacket p) {
        return p.xRot();
    }

    public static int useItemSequence(ServerboundUseItemPacket p) {
        return p.sequence();
    }

    public static InteractionHand useItemOnHand(ServerboundUseItemOnPacket p) {
        return p.hand();
    }

    public static BlockHitResult useItemOnHitResult(ServerboundUseItemOnPacket p) {
        return p.hitResult();
    }

    public static int useItemOnSequence(ServerboundUseItemOnPacket p) {
        return p.sequence();
    }

    public static ParticleOptions particle(ClientboundLevelParticlesPacket p) {
        return p.particle();
    }

    public static double particleX(ClientboundLevelParticlesPacket p) {
        return p.x();
    }

    public static double particleY(ClientboundLevelParticlesPacket p) {
        return p.y();
    }

    public static double particleZ(ClientboundLevelParticlesPacket p) {
        return p.z();
    }

    public static float particleXDist(ClientboundLevelParticlesPacket p) {
        return p.xDist();
    }

    public static float particleYDist(ClientboundLevelParticlesPacket p) {
        return p.yDist();
    }

    public static float particleZDist(ClientboundLevelParticlesPacket p) {
        return p.zDist();
    }

    /** The single max speed: 26.3 carries one per axis but writes the same value into all three, so x is it. */
    public static float particleMaxSpeed(ClientboundLevelParticlesPacket p) {
        return p.xMaxSpeed();
    }

    public static int particleCount(ClientboundLevelParticlesPacket p) {
        return p.count();
    }

    public static boolean particleOverrideLimiter(ClientboundLevelParticlesPacket p) {
        return p.overrideLimiter();
    }

    /** True when the packet moves the entity at all; cheap and entity-free, for an early return. */
    public static boolean moveEntityMoves(ClientboundMoveEntityPacket p) {
        return p.hasPosition();
    }

    /** The move in 1/4096-block units per axis, or {0,0,0} without a position. Decoded as handleMoveEntity does, against
     *  the entity's position codec (its base is still the previous server position before the packet is handled). */
    public static long[] moveEntityDelta(ClientboundMoveEntityPacket p, Entity entity) {
        if (!p.hasPosition() || entity == null) {
            return new long[] {0L, 0L, 0L};
        }
        VecDeltaCodec codec = entity.getPositionCodec();
        Vec3 base = codec.getBase();
        Vec3 end = p.getPositionDelta().decode(codec).endPosition();
        return new long[] {codec.encodeX(end) - codec.encodeX(base), codec.encodeY(end) - codec.encodeY(base),
                codec.encodeZ(end) - codec.encodeZ(base)};
    }

    public static IntList removedEntityIds(ClientboundRemoveEntitiesPacket p) {
        return p.entityIds();
    }

    public static int chunkX(ClientboundLevelChunkWithLightPacket p) {
        return p.x();
    }

    public static int chunkZ(ClientboundLevelChunkWithLightPacket p) {
        return p.z();
    }

    /** The absolute position an entity position-sync packet puts its entity at, or null when it carries none. */
    public static Vec3 positionSyncPos(ClientboundEntityPositionSyncPacket p) {
        return p.hasPosition() ? p.position().endPosition() : null;
    }

    public static int positionSyncId(ClientboundEntityPositionSyncPacket p) {
        return p.id();
    }

    /** The same explosion with no knockback for the player it is sent to (the sim's no-knockback rule, SimLaunch). */
    public static net.minecraft.network.protocol.game.ClientboundExplodePacket withoutKnockback(
            net.minecraft.network.protocol.game.ClientboundExplodePacket p) {
        return new net.minecraft.network.protocol.game.ClientboundExplodePacket(p.center(), p.radius(), p.blockCount(), java.util.Optional.empty(), p.explosionParticle(), p.explosionSound(), p.blockParticles(), p.playSound());
    }
}
