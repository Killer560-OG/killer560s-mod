package com.killer560.hub.roomsim;

import com.mojang.authlib.GameProfile;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A Catacombs-style miniboss for the sim: a server-side player entity that Mob ESP recognizes (a {@code Player}
 * with a version-2 UUID and one of Hypixel's miniboss names), hittable and killable like any mob.
 * <ul>
 * <li>A client {@code Player} only comes from a {@code PLAYER} AddEntity packet, which needs the client's player
 * info first, so {@link ClientboundPlayerInfoUpdatePacket} {@code ADD_PLAYER} is sent before the entity is added.
 * <li>{@code Player.getName()} is the profile name, and {@code ByteBufCodecs.PLAYER_NAME} caps it at 16 characters
 * (singleplayer still serializes), so "Frozen Adventurer" cannot be sent ({@link Name#FROZEN_ADVENTURER}).
 * <li>A {@link FakePlayer} subclass: a bare {@code ServerPlayer} crashes {@code ChunkMap.addEntity} (null
 * {@code connection.chunkSender}); FakePlayer's no-op packet listener avoids it. Its {@code isInvulnerableTo} and
 * empty {@code tick()} are undone below.
 * </ul>
 * Reachable only through {@link SimMobs}'s gated spawn path ({@link SimState#canAct}).
 */
public final class SimMiniboss {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-simminiboss");

    /** The five names {@code MobEspFeature.MINIBOSS_NAMES} matches. */
    public enum Name {
        SHADOW_ASSASSIN("Shadow Assassin"),
        LOST_ADVENTURER("Lost Adventurer"),
        /** 17 characters, over the 16-character profile name cap; {@link #place} refuses it. */
        FROZEN_ADVENTURER("Frozen Adventurer"),
        DIAMOND_GUY("Diamond Guy"),
        KING_MIDAS("King Midas");

        /** Longest profile name on the wire ({@code ByteBufCodecs.PLAYER_NAME}). */
        static final int MAX_PROFILE_NAME = 16;

        private final String text;

        Name(String text) {
            this.text = text;
        }

        public String text() { return text; }

        boolean sendable() { return text.length() <= MAX_PROFILE_NAME; }
    }

    /** Placed minibosses, so their tab-list profile entry can be withdrawn once the entity is gone. */
    private static final List<UUID> PLACED = new CopyOnWriteArrayList<>();

    /** Where each placed miniboss stands (nothing moves one), to tell "gone" from "in a section not ticking". */
    private static final java.util.Map<UUID, BlockPos> PLACED_AT = new java.util.concurrent.ConcurrentHashMap<>();

    private SimMiniboss() {
    }

    /** Places one miniboss and tells every real client (server thread); null when it cannot be placed, so the caller falls back to a mob. */
    static Placed place(ServerLevel level, BlockPos pos, Name name, double health) {
        if (!name.sendable()) {
            LOGGER.warn("Cannot place a \"{}\": a game profile name is capped at {} characters on the wire"
                            + " (ByteBufCodecs.PLAYER_NAME) and Player.getName() reads the profile only",
                    name.text(), Name.MAX_PROFILE_NAME);
            return null;
        }
        MinecraftServer server = level.getServer();
        if (server.getPlayerList().getPlayers().isEmpty()) {
            // Nobody to send the profile to: clients would drop the AddEntity packet, leaving an invisible miniboss.
            LOGGER.warn("Not placing a miniboss at {}: no player is on the sim server yet to send its profile to",
                    pos);
            return null;
        }
        GameProfile profile = new GameProfile(npcUuid(), name.text());
        Miniboss boss;
        try {
            boss = new Miniboss(level, profile);
        } catch (RuntimeException | LinkageError e) {
            // The ServerPlayer constructor touches the player list and advancements; degrade to a mob rather than break the tick.
            LOGGER.warn("Could not build a miniboss player entity; the caller will fall back to a mob", e);
            return null;
        }
        // Build the star stand right after the boss: Mob ESP resolves a starred stand to the entity at id-1, and
        // anything allocated between them breaks that.
        ArmorStand tag = new ArmorStand(level, boss.getX(), boss.getY(), boss.getZ());

        boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
        boss.setHealth((float) health);
        // Miniboss.tick() runs no physics, so it keeps its position.
        boss.setNoGravity(true);
        boss.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);

        // ADD_PLAYER only, first: without UPDATE_LISTED the miniboss stays out of the tab list. Sent straight to each
        // real connection since this entity is not in the PlayerList.
        ClientboundPlayerInfoUpdatePacket info = new ClientboundPlayerInfoUpdatePacket(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER, boss);
        for (ServerPlayer real : server.getPlayerList().getPlayers()) {
            real.connection.send(info);
        }

        if (!level.addFreshEntity(boss)) {
            LOGGER.warn("Level refused the miniboss entity at {}", pos);
            forget(server, List.of(boss.getUUID()));
            return null;
        }
        PLACED.add(boss.getUUID());
        PLACED_AT.put(boss.getUUID(), pos.immutable());
        LOGGER.info("Placed miniboss \"{}\" uuid={} (v{}) id={} tagId={} at {}",
                name.text(), boss.getUUID(), boss.getUUID().version(), boss.getId(), tag.getId(), pos);
        return new Placed(boss, tag);
    }

    /** A placed miniboss and its star stand, built but not added (the caller adds it only when starred). */
    public record Placed(ServerPlayer boss, ArmorStand tag) {
    }

    /** Withdraws the client profile entry of any miniboss gone (killed or cleared), so the client's {@code playerInfoMap} does not grow; server tick from {@link SimMobs}. */
    static void tick(ServerLevel level) {
        if (PLACED.isEmpty()) return;
        List<UUID> gone = new ArrayList<>();
        for (UUID id : PLACED) {
            Entity entity = level.getEntity(id);
            if (entity == null) {
                // Missing is gone only where entities tick; elsewhere withdrawing the profile would make it invisible later.
                BlockPos at = PLACED_AT.get(id);
                if (at != null && !level.isPositionEntityTicking(at)) continue;
                gone.add(id);
            } else if (entity.isRemoved()) {
                gone.add(id);
            }
        }
        if (!gone.isEmpty()) {
            PLACED.removeAll(gone);
            gone.forEach(PLACED_AT::remove);
            forget(level.getServer(), gone);
        }
    }

    /** Drops the profile entries for these UUIDs on every real client. */
    private static void forget(MinecraftServer server, List<UUID> ids) {
        ClientboundPlayerInfoRemovePacket packet = new ClientboundPlayerInfoRemovePacket(ids);
        for (ServerPlayer real : server.getPlayerList().getPlayers()) {
            real.connection.send(packet);
        }
    }

    /** True for a miniboss or teammate dummy: a {@code ServerPlayer} lands in {@code ServerLevel.players()}, so player-list walks must skip these. */
    static boolean isPlaced(Entity entity) { return entity instanceof Miniboss || SimTeammates.isDummy(entity); }

    /** A random version-2 UUID (what {@code MobEspFeature.isMiniboss} tests); random since two same-name minibosses can share a floor and a duplicate UUID is refused. */
    private static UUID npcUuid() {
        byte[] bytes = new byte[16];
        ThreadLocalRandom.current().nextBytes(bytes);
        bytes[6] = (byte) ((bytes[6] & 0x0F) | 0x20);
        bytes[8] = (byte) ((bytes[8] & 0x3F) | 0x80);
        long msb = 0L;
        long lsb = 0L;
        for (int i = 0; i < 8; i++) {
            msb = (msb << 8) | (bytes[i] & 0xFFL);
        }
        for (int i = 8; i < 16; i++) {
            lsb = (lsb << 8) | (bytes[i] & 0xFFL);
        }
        return new UUID(msb, lsb);
    }

    /** The entity: a {@link FakePlayer} with the behaviors that would make it unfightable undone. */
    private static final class Miniboss extends FakePlayer {

        Miniboss(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        /** Killable only with this: FakePlayer says invulnerable, and ServerPlayer does too unless {@code connection.hasClientLoaded()}, which a fake listener never gets. */
        @Override
        public boolean isInvulnerableTo(ServerLevel level, DamageSource source) { return false; }

        /** Fixed true so hits do not depend on the integrated server's PvP setting. */
        @Override
        public boolean canHarmPlayer(Player other) { return true; }

        /** A spectator is never sent to clients and is not pickable. */
        @Override
        public boolean isSpectator() { return false; }

        @Override
        public boolean isCreative() { return false; }

        /**
         * Must not be empty: {@code LivingEntity.baseTick} skips the invulnerableTime decrement for a
         * {@code ServerPlayer}, so without it the miniboss would take one hit and then refuse every later one.
         * No physics, AI or movement.
         */
        @Override
        public void tick() {
            if (isDeadOrDying()) {
                // Removed here, not in die(), so nothing is torn down mid damage path.
                discard();
                return;
            }
            if (com.killer560.hub.compat.McEntities.invulnerableTime(this) > 0) {
                com.killer560.hub.compat.McEntities.setInvulnerableTime(this, com.killer560.hub.compat.McEntities.invulnerableTime(this) - 1);
            }
            if (hurtTime > 0) {
                hurtTime--;
            }
        }

        /** No vanilla player death (it would broadcast a death message and leave a corpse); {@link #tick} removes it next server tick. */
        @Override
        public void die(DamageSource source) {
            this.dead = true;
            // super.die is skipped, so fire the AFTER_DEATH hook SimMobs reads kills from.
            net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.invoker().afterDeath(this, source);
        }
    }
}
