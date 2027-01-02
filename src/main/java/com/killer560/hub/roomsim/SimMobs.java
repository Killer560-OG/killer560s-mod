package com.killer560.hub.roomsim;

import com.killer560.hub.util.FeatureGuard;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import com.killer560.hub.compat.McEntities;

/**
 * Combat dummies for the dungeon sim: zombies, skeletons, Fels, bats and minibosses. A dummy is identified by its
 * {@link Kind} and dies in one hit; Fels are a skull that becomes an upside-down enderman when a player is close
 * ({@link #wake}). Everything is gated on {@link SimState#canAct} and spawned on the sim's integrated server via
 * {@code server.execute(...)}, never on the client.
 */
public final class SimMobs {

    /** Range at which a Fel wakes (see {@link SimHypixelRules}). */
    public static final double FEL_WAKE_RADIUS = SimHypixelRules.FEL_WAKE_RADIUS;
    private static final double FEL_WAKE_RADIUS_SQ = FEL_WAKE_RADIUS * FEL_WAKE_RADIUS;

    /** Health of zombies, skeletons and the enderman a Fel wakes into. */
    private static final double ONE_HP = 1.0;

    /** The mob kinds the sim can place; each can be spawned starred or not ({@link #spawn}, {@link #spawnStarred}). */
    public enum Kind {
        ZOMBIE, SKELETON, FEL, BAT, MINIBOSS
    }

    /** A miniboss's health in half-hearts: deliberately not one hit, so a one-shot-tuned config is exercised. It is a {@link SimMiniboss} player entity; a starred zombie is only the fallback. */
    private static final double MINIBOSS_HEALTH = 20.0;

    /** The miniboss {@link Kind#MINIBOSS} places by default: the most common one, and its name fits a game profile. */
    private static final SimMiniboss.Name DEFAULT_MINIBOSS = SimMiniboss.Name.LOST_ADVENTURER;

    /** Every entity this class has spawned (dummies and woken Fels), for {@link #clear}. */
    private static final List<UUID> SPAWNED = new CopyOnWriteArrayList<>();

    /** UUIDs of spawned mobs flagged "starred". Stale (dead) entries are harmless and are wiped by clear(). */
    private static final List<UUID> STARRED = new CopyOnWriteArrayList<>();

    /** Dormant Fel markers not yet woken into an enderman. */
    private static final List<FelMarker> FELS = new CopyOnWriteArrayList<>();

    private SimMobs() {
    }

    /** A dormant Fel: an invisible armor stand wearing a skull, plus a sleeping enderman if starred ({@link #spawnFel}). */
    private static final class FelMarker {
        final ArmorStand skull;
        final boolean starred;
        /** The starred Fel's sleeping enderman (invisible, untouchable) that wakes in place; null for an unstarred one. */
        final SimEnderman sleeper;
        boolean woken;

        FelMarker(ArmorStand skull, boolean starred, SimEnderman sleeper) {
            this.skull = skull;
            this.starred = starred;
            this.sleeper = sleeper;
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger FELS_PLACED = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger FELS_WOKEN = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile String lastFelWake;

    /** Fels placed since the last {@link #forget}, for tests and the log. */
    public static int felsPlaced() { return FELS_PLACED.get(); }

    /** The last wake: "x y z|distance to the player|starred", or null. */
    public static String lastFelWake() { return lastFelWake; }

    /** Every dormant Fel's skull position as {x, y, z}, for tests (the skull sits on the floor block's top). */
    public static java.util.List<double[]> dormantFels() {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        for (FelMarker f : FELS) {
            if (!f.woken) {
                out.add(new double[]{f.skull.getX(), f.skull.getY() + SKULL_DROP, f.skull.getZ()});
            }
        }
        return out;
    }

    public static void register() {
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess) -> {
                    registerSummon(dispatcher);
                    SimLiveMobs.registerCommand(dispatcher);
                });
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimMobs.tick", SimMobs::tick));
        // No sim mob dies to the world (daylight burned starred mobs on sky-lit edges); isInvulnerableTo did not stop it, refusing the damage does.
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (SPAWNED.contains(entity.getUUID()) && environmental(source)) {
                entity.clearFire();
                return false;
            }
            return true;
        });
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (STARRED.contains(entity.getUUID())) {
                KILLED.add(entity.getUUID());
                SimKeyRoom.onStarredDeath(entity.getX(), entity.getY(), entity.getZ(), STARRED_AT, KILLED);
                com.killer560.hub.util.ModLog.get("killer560smod-sim").debug("[Sim] starred {} died at {} ({}, by {})",
                        entity.getName().getString(), entity.blockPosition().toShortString(), source.getMsgId(),
                        source.getEntity() == null ? "nothing" : source.getEntity().getName().getString());
            }
        });
        SimMobFloor.register();
        SimBloodCamp.register();
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        // The integrated server owns these entities, so they are read and changed on its thread.
        server.execute(() -> {
            ServerLevel level = server.overworld();
            wakeFels(level);
            refreshStarred(level);
            refreshLiveTags(level);
            countDeadBats(level);
            SimMimic.tickServer(level);
            countDeadCrypts(level);
            SimMiniboss.tick(level);
            SimShadowAssassinLeap.tickServer(level);
        });
        // Client side: reads the snapshot the server task publishes, against the map's rooms. Co-op guests clear and count
        // the rooms they walk into too.
        List<SimCoop.Spot> guests = SimCoop.guestSpots();
        // Every tick, not on the poll below: an etherwarp through the Fairy room stays in it only a tick or two.
        if (!clearRoomsOnEntry && SimRun.hasStarted()) {
            if (client.player != null) countGivenRoom(client.player.getX(), client.player.getZ());
            for (int i = 0; i < guests.size(); i++) countGivenRoom(guests.get(i).x(), guests.get(i).z());
        }
        if (++roomClearTicks >= 10) {
            roomClearTicks = 0;
            if (client.player != null) markEnteredRoomCleared(client.player.getX(), client.player.getZ());
            for (SimCoop.Spot g : guests) markEnteredRoomCleared(g.x(), g.z());
            markClearedRooms(client);
            countSolvedPuzzles();
        }
    }

    /** A solved puzzle counts as a completed room once: no mob death counts it. Client thread. */
    private static void countSolvedPuzzles() {
        if (!SimRun.hasStarted()) return;
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        for (int i = 0; i < layout.roomCount(); i++) {
            String name = layout.name(i);
            com.killer560.hub.roomdatabase.RoomEntry entry = layout.entry(i);
            if (name == null || entry == null || !"PUZZLE".equalsIgnoreCase(entry.type)) continue;
            if (com.killer560.hub.roomsim.puzzles.SimPuzzles.isRoomComplete(name) && SimScore.countRoomOnce(name)) {
                com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] room counted: {} (its puzzle is solved)", name);
            }
        }
    }

    /** With clear-on-entry off, the Entrance and a Fairy room count as completed once a player has been in them. Client thread. */
    private static void countGivenRoom(double px, double pz) {
        if (!inGrid(px, pz)) return;
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        int here = layout.roomAtWorld(px, pz);
        com.killer560.hub.roomdatabase.RoomEntry entry = layout.entry(here);
        if (entry == null || !"ENTRANCE".equalsIgnoreCase(entry.type) && !"FAIRY".equalsIgnoreCase(entry.type)) return;
        String name = layout.name(here);
        if (SimScore.countRoomOnce(name)) {
            if ("FAIRY".equalsIgnoreCase(entry.type)) SimRoomState.markCleared(name);   // no mobs to die: its check is green
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] room counted: {} (he has been in it)", name);
        }
    }

    /** Inside the 6x6 room grid. roomAtWorld clamps to the grid's edge, so without this the boss room counts as a corner room. */
    private static boolean inGrid(double x, double z) {
        int minX = com.killer560.hub.dungeon.DungeonModel.START_X - 16;
        int minZ = com.killer560.hub.dungeon.DungeonModel.START_Z - 16;
        return x >= minX && x < minX + 6 * 32 && z >= minZ && z < minZ + 6 * 32;
    }

    /** With clear-on-entry on, every mob room counts as cleared the moment the player is inside it; puzzle and Blood rooms clear by their own logic. Client thread. */
    private static void markEnteredRoomCleared(double x, double z) {
        if (!clearRoomsOnEntry) return;
        if (!inGrid(x, z)) return;
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        int room = layout.roomAtWorld(x, z);
        String name = layout.name(room);
        if (name == null || "Unknown".equals(name)) return;
        com.killer560.hub.roomdatabase.RoomEntry entry = layout.entry(room);
        String type = entry == null ? null : entry.type;
        if ("PUZZLE".equalsIgnoreCase(type) || "BLOOD".equalsIgnoreCase(type)) return;
        if (SimRoomState.markCleared(name)) {
            SimScore.roomCleared();
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] room cleared: {} (entered; every room"
                    + " counts as cleared until the sim has mob fights)", name);
        }
    }

    private static int roomClearTicks = 0;

    /** On by default; the testkit turns it off for scenarios that measure a clear by its mobs dying. */
    private static volatile boolean clearRoomsOnEntry = true;

    public static void setClearRoomsOnEntry(boolean on) { clearRoomsOnEntry = on; }

    public static boolean isClearRoomsOnEntry() { return clearRoomsOnEntry; }

    /** Where each starred mob stood when spawned (or woken), so its room is known; a room clears when its last starred mob dies. Server thread writes. */
    private static final java.util.Map<UUID, double[]> STARRED_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /** Starred mobs confirmed dead: not alive, or gone from an entity-ticking section (a mob in a non-ticking section reads null and is never killed). Server thread writes, client reads. */
    private static final java.util.Set<UUID> STARRED_DEAD = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Starred mobs the server saw die (Fabric AFTER_DEATH), and how many refreshes in a row each has been missing. */
    private static final java.util.Set<UUID> KILLED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Map<UUID, Integer> MISSING = new java.util.concurrent.ConcurrentHashMap<>();
    /** Ten seconds of checks: an unloading chunk reads "ticking, entity missing" for several seconds; only the fallback for a death. */
    private static final int MISSING_TICKS = 200;

    /** When each starred mob's death was confirmed, in order, so a room's key drops at its LAST death. */
    private static final java.util.Map<UUID, Long> DEATH_ORDER = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong DEATH_SEQ = new java.util.concurrent.atomic.AtomicLong();

    private static void recordStarred(UUID id, double x, double y, double z) { STARRED_AT.put(id, new double[]{x, y, z}); }

    /** Ticks his client shows a room's last death before the map clears the room (Hypixel's clear comes 2-9 ticks after it, never before). */
    private static final int CLEAR_AFTER_DEATH = 2;

    /** Marks every room whose recorded starred mobs are all confirmed dead as cleared and scores it. Client thread. */
    private static void markClearedRooms(Minecraft client) {
        if (STARRED_AT.isEmpty()) return;
        com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
        java.util.Map<String, Boolean> allDead = new java.util.HashMap<>();
        java.util.Map<String, double[]> anyAt = new java.util.HashMap<>();
        java.util.Map<String, Long> lastOrder = new java.util.HashMap<>();
        for (java.util.Map.Entry<UUID, double[]> e : STARRED_AT.entrySet()) {
            double[] p = e.getValue();
            int room = layout.roomAtWorld(p[0], p[2]);
            String name = layout.name(room);
            if (name == null || "Unknown".equals(name)) continue;
            boolean dead = STARRED_DEAD.contains(e.getKey());
            if (dead && client.level.getEntity(e.getKey()) instanceof LivingEntity shown && shown.deathTime < CLEAR_AFTER_DEATH) {
                dead = false;
                roomClearTicks = 9;   // asked again next tick
            }
            allDead.merge(name, dead, Boolean::logicalAnd);
            // The key drops where the room's last starred mob died, not at whichever mob the map iterates last.
            long order = DEATH_ORDER.getOrDefault(e.getKey(), 0L);
            if (!anyAt.containsKey(name) || order > lastOrder.getOrDefault(name, -1L)) {
                anyAt.put(name, p);
                lastOrder.put(name, order);
            }
        }
        for (java.util.Map.Entry<String, Boolean> e : allDead.entrySet()) {
            if (e.getValue() && !SimKeyRoom.clearWaits(e.getKey(), anyAt.get(e.getKey())) && SimRoomState.markCleared(e.getKey())) {
                SimScore.roomCleared();
                SimKeyRoom.onClearedByKills(e.getKey(), anyAt.get(e.getKey()));
                com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] room cleared: {} (every starred mob"
                        + " in it is dead)", e.getKey());
            }
        }
    }

    public static void spawn(Minecraft client, BlockPos pos, Kind kind) { spawn(client, pos, kind, false, DEFAULT_MINIBOSS); }

    public static void spawnStarred(Minecraft client, BlockPos pos, Kind kind) {
        spawn(client, pos, kind, true, DEFAULT_MINIBOSS);
    }

    /** Places one named {@link SimMiniboss}; {@code starred} makes it count toward the room's starred-mob tally. */
    public static void spawnMiniboss(Minecraft client, BlockPos pos, SimMiniboss.Name name, boolean starred) {
        spawn(client, pos, Kind.MINIBOSS, starred, name == null ? DEFAULT_MINIBOSS : name);
    }

    private static void spawn(Minecraft client, BlockPos pos, Kind kind, boolean starred, SimMiniboss.Name boss) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            switch (kind) {
                case ZOMBIE -> spawnDummy(level, new SimZombie(McEntities.ZOMBIE, level), pos, starred);
                case SKELETON -> spawnDummy(level, new SimSkeleton(McEntities.SKELETON, level), pos, starred);
                case MINIBOSS -> spawnMiniboss(level, pos, boss, starred);
                case FEL -> spawnFel(level, pos, starred);
                // A bat is a secret on Hypixel, not a scoring mob.
                case BAT -> spawnBat(level, pos);
            }
        });
    }

    /** Places a real miniboss; falls back to a durable starred zombie if the player-entity form cannot be built, so the room is never empty. */
    private static void spawnMiniboss(ServerLevel level, BlockPos pos, SimMiniboss.Name name, boolean starred) {
        SimMiniboss.Placed placed = SimMiniboss.place(level, pos, name, MINIBOSS_HEALTH);
        if (placed == null) {
            spawnDummy(level, new SimZombie(McEntities.ZOMBIE, level), pos, starred, MINIBOSS_HEALTH);
            return;
        }
        ServerPlayer boss = placed.boss();
        SPAWNED.add(boss.getUUID());
        if (starred) {
            STARRED.add(boss.getUUID());
            recordStarred(boss.getUUID(), boss.getX(), boss.getY(), boss.getZ());
            // The stand was built right after the boss in SimMiniboss.place so its id is the boss's plus one, which Mob ESP resolves first.
            attachStarTag(level, boss, name.text(), MINIBOSS_HEALTH, placed.tag());
        }
    }

    /**
     * A live starred mob ({@link SimLiveMobs}): {@code health} instead of one, and with {@code wander} a random stroll
     * only (no target, no attack, so a clear's time does not depend on the player's path). Its star tag follows it and
     * its health figure drops as it is hit. Server thread only.
     */
    static void spawnLive(ServerLevel level, BlockPos pos, Kind kind, double health, boolean wander) {
        double hp = Math.max(ONE_HP, health);
        switch (kind) {
            case SKELETON -> {
                SimSkeleton s = new SimSkeleton(McEntities.SKELETON, level);
                spawnDummy(level, s, pos, pos.getY(), true, hp);
                if (wander) {
                    s.wanderOnly();
                }
                LIVE.add(s.getUUID());
            }
            case MINIBOSS -> placeBoss(level, pos, MinibossPick.pick(pos), hp);
            default -> {
                SimZombie z = new SimZombie(McEntities.ZOMBIE, level);
                spawnDummy(level, z, pos, pos.getY(), true, hp);
                if (wander) {
                    z.wanderOnly();
                }
                LIVE.add(z.getUUID());
            }
        }
    }

    /** A live miniboss of {@code name} on {@code pos} (a starred zombie when it cannot be placed). Server thread. */
    private static void placeBoss(ServerLevel level, BlockPos pos, SimMiniboss.Name name, double hp) {
        placeBoss(level, pos, name, hp, 0f);
    }

    /** The same, facing {@code yaw} (a recorded miniboss spot's, already turned with the room). */
    static void placeBoss(ServerLevel level, BlockPos pos, SimMiniboss.Name name, double hp, float yaw) {
        SimMiniboss.Placed placed = SimMiniboss.place(level, pos, name, hp);
        if (placed == null) {
            spawnDummy(level, new SimZombie(McEntities.ZOMBIE, level), pos, pos.getY(), true, hp);
            return;
        }
        ServerPlayer boss = placed.boss();
        boss.setYRot(yaw);
        boss.setYHeadRot(yaw);
        SPAWNED.add(boss.getUUID());
        STARRED.add(boss.getUUID());
        recordStarred(boss.getUUID(), boss.getX(), boss.getY(), boss.getZ());
        attachStarTag(level, boss, name.text(), hp, placed.tag());
        LIVE.add(boss.getUUID());
    }

    /** A starred mob as recorded on Hypixel ({@link SimMobLooks}): type, equipment, facing and tag name, standing still. A player-model mob is a miniboss when its name is one, else a zombie wearing the skin as a head. Server thread. */
    static void spawnLook(ServerLevel level, BlockPos pos, SimMobLooks.Look look, float yaw, double health) {
        double hp = Math.max(ONE_HP, health);
        String type = look.type();
        Mob mob = null;
        if (type.endsWith(":player")) {
            for (SimMiniboss.Name n : SimMiniboss.Name.values()) {
                if (n.text().equals(look.name())) {
                    placeBoss(level, pos, n, hp);
                    return;
                }
            }
        } else if (type.equals("minecraft:skeleton")) {
            mob = new SimSkeleton(McEntities.SKELETON, level);
        } else if (!type.equals("minecraft:zombie")) {
            net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.tryParse(type);
            EntityType<?> et = id == null ? null
                    : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
            Entity made = et == null ? null : et.create(level, net.minecraft.world.entity.EntitySpawnReason.LOAD);
            if (made instanceof Mob m && m.getAttribute(Attributes.MAX_HEALTH) != null) {
                mob = m;
            } else if (made != null) {
                made.discard();
            }
        }
        if (mob == null) {
            mob = new SimZombie(McEntities.ZOMBIE, level);
        }
        if (look.skin() != null && !look.gear().containsKey(EquipmentSlot.HEAD)) {
            mob.setItemSlot(EquipmentSlot.HEAD, SimMobLooks.skinHead(look.skin()));
        }
        for (var g : look.gear().entrySet()) {
            mob.setItemSlot(g.getKey(), g.getValue().copy());
        }
        mob.setYRot(yaw);
        mob.setYHeadRot(yaw);
        mob.setYBodyRot(yaw);
        spawnDummy(level, mob, pos, pos.getY(), false, hp);
        STARRED.add(mob.getUUID());
        recordStarred(mob.getUUID(), mob.getX(), mob.getY(), mob.getZ());
        attachStarTag(level, mob, look.name(), hp);
        LIVE.add(mob.getUUID());
    }

    /** Blood camp (SimBloodCamp): the Watcher, still and unhittable, in his own skull (BloodCampFeature knows him by it). */
    static Entity spawnWatcher(ServerLevel level, double x, double y, double z, String skin) {
        SimZombie w = new SimZombie(McEntities.ZOMBIE, level);
        w.setItemSlot(EquipmentSlot.HEAD, SimMobLooks.skinHead(skin));
        w.setNoGravity(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(w, true);
        w.setCustomName(Component.literal("The Watcher"));
        spawnDummy(level, w, BlockPos.containing(x, y, z), y, false, ONE_HP);
        w.setPos(x, y, z);
        return w;
    }

    /** Blood camp: a mob's skull on an invisible stand, in its display case until the Watcher sends it out. */
    static ArmorStand spawnBloodSkull(ServerLevel level, double x, double y, double z, String skin) {
        ArmorStand s = new ArmorStand(level, x, y, z);
        s.setInvisible(true);
        s.setNoGravity(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(s, true);
        s.setItemSlot(EquipmentSlot.HEAD, SimMobLooks.skinHead(skin));
        level.addFreshEntity(s);
        SPAWNED.add(s.getUUID());
        return s;
    }

    /** Blood camp: the two Watchful Eyes beside the Watcher: {eye, name stand, eye, name stand}, ids right after his. */
    static Entity[] spawnWatchfulEyes(ServerLevel level, double x, double y, double z) {
        Entity[] out = new Entity[4];
        for (int i = 0; i < 4; i += 2) {
            SimZombie eye = new SimZombie(McEntities.ZOMBIE, level);
            eye.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.PLAYER_HEAD));
            eye.setNoGravity(true);
            com.killer560.hub.compat.McEntities.setInvulnerable(eye, true);
            spawnDummy(level, eye, BlockPos.containing(x, y, z), y, false, ONE_HP);
            out[i] = eye;
            out[i + 1] = nameStand(level, x, y + eye.getBbHeight() + 0.1, z, "Watchful Eye");
        }
        return out;
    }

    /**
     * Blood camp: the mob a skull lands as, with Hypixel's "Name health❤" tag built right after it (ESP maps id-1):
     * {mob, tag}. It has one health and any player's hit kills it: the sim has no real damage figure for any weapon.
     */
    static Entity[] spawnBloodMob(ServerLevel level, double x, double y, double z, String skin, SimBloodCamp.Look look, float yaw) {
        Mob m;
        if (look.giant()) {
            m = new SimGiant(McEntities.GIANT, level);
        } else {
            SimZombie z1 = new SimZombie(McEntities.ZOMBIE, level);
            z1.oneHit = true;
            m = z1;
            m.setItemSlot(EquipmentSlot.HEAD, SimMobLooks.skinHead(skin));
        }
        look.gear().forEach((slot, stack) -> m.setItemSlot(slot, stack));
        m.setInvisible(look.invisible());
        m.setYRot(yaw);
        m.setYHeadRot(yaw);
        m.setYBodyRot(yaw);
        m.setNoGravity(true);
        spawnDummy(level, m, BlockPos.containing(x, y, z), y, false, ONE_HP);
        m.setPos(x, y, z);
        return new Entity[]{m, nameStand(level, x, y + m.getBbHeight() + 0.1, z, look.tag() + "\u2764")};
    }

    /** An invisible marker stand showing {@code name}. */
    private static ArmorStand nameStand(ServerLevel level, double x, double y, double z, String name) {
        ArmorStand tag = new ArmorStand(level, x, y, z);
        tag.snapTo(x, y, z, 0f, 0f);
        tag.setInvisible(true);
        tag.setNoGravity(true);
        tag.setNoBasePlate(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(tag, true);
        byte flags = tag.getEntityData().get(ArmorStand.DATA_CLIENT_FLAGS);
        tag.getEntityData().set(ArmorStand.DATA_CLIENT_FLAGS, (byte) (flags | ArmorStand.CLIENT_FLAG_MARKER));
        tag.setCustomName(Component.literal(name));
        tag.setCustomNameVisible(true);
        level.addFreshEntity(tag);
        SPAWNED.add(tag.getUUID());
        return tag;
    }

    /** A blood camp Giant: never despawns (see {@link SimZombie}) and dies to any player's hit. */
    private static final class SimGiant extends net.minecraft.world.entity.monster.Giant {
        SimGiant(EntityType<? extends net.minecraft.world.entity.monster.Giant> type, Level level) {
            super(type, level);
        }

        @Override
        public void checkDespawn() {
        }

        @Override
        public boolean isInvulnerableTo(ServerLevel level, net.minecraft.world.damagesource.DamageSource source) {
            return environmental(source) || super.isInvulnerableTo(level, source);
        }

        @Override
        public boolean hurtServer(ServerLevel level, net.minecraft.world.damagesource.DamageSource source, float amount) {
            return super.hurtServer(level, source, lethal(source, amount));
        }
    }

    /** A player's hit on a blood mob kills whatever it wears. */
    private static float lethal(net.minecraft.world.damagesource.DamageSource source, float amount) {
        return source.getEntity() instanceof net.minecraft.world.entity.player.Player ? Math.max(amount, 10_000f) : amount;
    }

    /** Which miniboss a live CHAMPION room gets: the two whose profile names fit, picked by the spot (reproducible). */
    private static final class MinibossPick {
        static SimMiniboss.Name pick(BlockPos pos) {
            return (pos.asLong() & 1L) == 0 ? SimMiniboss.Name.LOST_ADVENTURER : SimMiniboss.Name.SHADOW_ASSASSIN;
        }
    }

    /** Live mobs ({@link #spawnLive}): their tags follow them and show their health. */
    private static final java.util.Set<UUID> LIVE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** A live mob's tag name before its health figure, and the health that figure last showed. */
    private static final java.util.Map<UUID, String> STAR_NAMES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<UUID, Float> TAG_HEALTH = new java.util.concurrent.ConcurrentHashMap<>();

    /** Server thread, every tick: each live starred mob's tag moved onto it and its health figure brought up to date. */
    private static void refreshLiveTags(ServerLevel level) {
        if (LIVE.isEmpty()) return;
        for (UUID id : LIVE) {
            Entity e = level.getEntity(id);
            UUID tagId = STAR_TAGS.get(id);
            if (!(e instanceof net.minecraft.world.entity.LivingEntity mob) || !mob.isAlive() || tagId == null) continue;
            Entity tag = level.getEntity(tagId);
            if (tag == null) continue;
            double ty = mob.getY() + mob.getBbHeight() + 0.1;
            if (Math.abs(tag.getX() - mob.getX()) > 1.0e-3 || Math.abs(tag.getY() - ty) > 1.0e-3
                    || Math.abs(tag.getZ() - mob.getZ()) > 1.0e-3) {
                tag.snapTo(mob.getX(), ty, mob.getZ(), 0f, 0f);
            }
            float hp = mob.getHealth();
            Float shown = TAG_HEALTH.get(id);
            String base = STAR_NAMES.get(id);
            if (base != null && (shown == null || shown != hp)) {
                TAG_HEALTH.put(id, hp);
                tag.setCustomName(Component.literal(" ✯ " + base + " " + shortHealth(Math.max(0, hp)) + "❤"));
            }
        }
    }

    private static void spawnDummy(ServerLevel level, Mob mob, BlockPos pos, boolean starred) {
        spawnDummy(level, mob, pos, starred, ONE_HP);
    }

    private static void spawnDummy(ServerLevel level, Mob mob, BlockPos pos, boolean starred, double health) {
        spawnDummy(level, mob, pos, pos.getY(), starred, health);
    }

    private static void spawnDummy(ServerLevel level, Mob mob, BlockPos pos, double feetY, boolean starred,
                                   double health) {
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
        mob.setHealth((float) health);
        mob.setPersistenceRequired();
        // Sim mobs never move: a route timed against mobs that chase you is timed against your own path.
        mob.setNoAi(true);
        mob.setPos(pos.getX() + 0.5, feetY, pos.getZ() + 0.5);
        level.addFreshEntity(mob);
        SPAWNED.add(mob.getUUID());
        if (starred) {
            STARRED.add(mob.getUUID());
            recordStarred(mob.getUUID(), mob.getX(), mob.getY(), mob.getZ());
            attachStarTag(level, mob);
        }
    }

    /** Gives a starred mob the name-tag armor stand Hypixel gives it: Mob ESP resolves that stand to the mob below, so a mob without one is invisible to it. */
    private static void attachStarTag(ServerLevel level, Mob mob) {
        attachStarTag(level, mob, mob.getType().getDescription().getString(), mob.getMaxHealth());
    }

    /** The star tag in Hypixel's shape: a leading space, the star, the name, then the health run straight into the heart (" ✯ Lost Adventurer 337.5k❤"). Minibosses carry one too. */
    private static void attachStarTag(ServerLevel level, net.minecraft.world.entity.LivingEntity mob,
                                      String displayName, double health) {
        attachStarTag(level, mob, displayName, health, null);
    }

    /** {@code prebuilt} is a stand constructed right after the mob (adjacent entity ids), or null to build one here. */
    private static void attachStarTag(ServerLevel level, net.minecraft.world.entity.LivingEntity mob,
                                      String displayName, double health, ArmorStand prebuilt) {
        ArmorStand tag = prebuilt != null ? prebuilt
                : new ArmorStand(level, mob.getX(), mob.getY() + mob.getBbHeight() + 0.1, mob.getZ());
        tag.snapTo(mob.getX(), mob.getY() + mob.getBbHeight() + 0.1, mob.getZ(), 0f, 0f);
        tag.setInvisible(true);
        tag.setNoGravity(true);
        tag.setNoBasePlate(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(tag, true);
        // A marker, so the tag has no hitbox to catch hits meant for the mob.
        byte flags = tag.getEntityData().get(ArmorStand.DATA_CLIENT_FLAGS);
        tag.getEntityData().set(ArmorStand.DATA_CLIENT_FLAGS, (byte) (flags | ArmorStand.CLIENT_FLAG_MARKER));
        tag.setCustomName(Component.literal(" ✯ " + displayName + " " + shortHealth(health) + "❤"));
        tag.setCustomNameVisible(true);
        level.addFreshEntity(tag);
        SPAWNED.add(tag.getUUID());
        STAR_TAGS.put(mob.getUUID(), tag.getUUID());
        STAR_NAMES.put(mob.getUUID(), displayName);
    }

    /** Health the way Hypixel writes it on a name tag: 337.5k, 6.6M. */
    private static String shortHealth(double health) {
        if (health >= 1_000_000) return String.format(java.util.Locale.ROOT, "%.1fM", health / 1_000_000);
        return health >= 1_000 ? String.format(java.util.Locale.ROOT, "%.1fk", health / 1_000) : String.valueOf((long) health);
    }

    /** Star tag per starred mob, so the tag can be removed when the mob is. */
    private static final java.util.Map<UUID, UUID> STAR_TAGS = new java.util.concurrent.ConcurrentHashMap<>();

    /** A bat secret, counted when it dies; it never moves, like every sim mob. */
    private static void spawnBat(ServerLevel level, BlockPos pos) {
        var bat = new net.minecraft.world.entity.ambient.Bat(
                McEntities.BAT, level);
        secretBatHealth(bat);
        bat.setHealth((float) ONE_HP);
        bat.setNoAi(true);
        bat.setNoGravity(true);
        bat.setPersistenceRequired();
        bat.setPos(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        level.addFreshEntity(bat);
        SPAWNED.add(bat.getUUID());
        BATS.put(bat, pos.immutable());
    }

    /** The health a sim crypt mob's tag shows (the wiki's Floor VII Crypt Undead). */
    static final double CRYPT_UNDEAD_TAG_HEALTH = 512_578;
    /** The first names and the full health Hypixel's princes carry on their tags. */
    private static final String[] PRINCES = {"Alexander", "Christian", "Friedrich", "Nicholas", "Pieter"};
    private static final String PRINCE_TAG_HEALTH = "60,000";

    /** Crypt undead alive in the world, id to whether it is the prince that scores. */
    private static final java.util.Map<UUID, Boolean> CRYPT_MOBS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Where each crypt undead was spawned, so a null read-back counts as killed only where entities tick. */
    private static final java.util.Map<UUID, BlockPos> CRYPT_AT = new java.util.concurrent.ConcurrentHashMap<>();
    /** A crypt drop deeper than this is fallen, not snapped; then its floor and speed. */
    private static final int CRYPT_SNAP_DROP = 4;
    private static final java.util.Map<UUID, double[]> CRYPT_FALLS = new java.util.concurrent.ConcurrentHashMap<>();

    /** A crypt's undead (or the prince's), spawned when the crypt is blown; the crypt point counts when it dies, as on Hypixel. */
    public static void spawnCrypt(Minecraft client, BlockPos pos, boolean scoringPrince) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            SimZombie undead = new SimZombie(McEntities.ZOMBIE, level);
            // Hypixel's tag exactly (autoroutes.CryptMobs.TAG reads it, but not the staff names of the Admin room's
            // crypts); no star, so nothing counts it as starred. The mob itself still dies to one hit.
            undead.setCustomName(Component.literal("⚔ " + (scoringPrince
                    ? "Prince " + PRINCES[Math.floorMod(pos.hashCode(), PRINCES.length)] + " " + PRINCE_TAG_HEALTH
                    : ("Admin".equals(SimWhere.roomNameAt(pos)) ? "Nitroholic" : "Crypt Undead") + " "
                    + shortHealth(CRYPT_UNDEAD_TAG_HEALTH)) + "❤"));
            undead.setCustomNameVisible(true);
            // Drop to the floor: a sim mob has no AI and so no gravity, and the blast removed the block it was placed above.
            BlockPos at = pos;
            for (int up = 0; up < 4 && !level.getBlockState(at).getCollisionShape(level, at).isEmpty(); up++) {
                at = at.above();
            }
            BlockPos top = at;
            double feetY = at.getY();
            for (int down = 0; down < 24; down++) {
                BlockPos below = at.below();
                var shape = level.getBlockState(below).getCollisionShape(level, below);
                if (!shape.isEmpty()) {
                    feetY = below.getY() + shape.max(net.minecraft.core.Direction.Axis.Y);
                    break;
                }
                at = below;
                feetY = at.getY();
            }
            // Over a shaft (a lid on a ladder) it falls instead: Hypixel's is still up at the lid when he hits it.
            if (top.getY() - feetY > CRYPT_SNAP_DROP) {
                CRYPT_FALLS.put(undead.getUUID(), new double[]{feetY, 0});
                at = top;
                feetY = top.getY();
            }
            spawnDummy(level, undead, at, feetY, false, ONE_HP);
            CRYPT_AT.put(undead.getUUID(), at.immutable());
            CRYPT_MOBS.put(undead.getUUID(), scoringPrince);
        });
    }

    private static void countDeadCrypts(ServerLevel level) {
        if (CRYPT_MOBS.isEmpty()) return;
        for (var it = CRYPT_MOBS.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Entity mob = level.getEntity(e.getKey());
            if (mob != null && mob.isAlive()) {
                double[] fall = CRYPT_FALLS.get(e.getKey());
                if (fall != null) {
                    fall[1] = (fall[1] + 0.08) * 0.98;   // vanilla gravity; a mob with no AI has none
                    mob.setPos(mob.getX(), Math.max(fall[0], mob.getY() - fall[1]), mob.getZ());
                    if (mob.getY() <= fall[0]) CRYPT_FALLS.remove(e.getKey());
                }
                CRYPT_AT.put(e.getKey(), mob.blockPosition());
                continue;
            }
            BlockPos at = CRYPT_AT.get(e.getKey());
            if (mob == null && (at == null || !level.isPositionEntityTicking(at))) {
                continue;   // missing in a section the server is not ticking: unknown, not killed
            }
            it.remove();
            CRYPT_AT.remove(e.getKey());
            CRYPT_FALLS.remove(e.getKey());
            SimScore.cryptBlown();
            if (e.getValue()) {
                for (ServerPlayer p : level.players()) {
                    p.sendSystemMessage(net.minecraft.network.chat.Component.literal("A Prince falls. +1 Bonus Score"));
                }
            }
        }
    }

    /** The mimic: a starred baby zombie where its trapped chest stood, as on Hypixel. Server thread; returns its id. */
    static java.util.UUID spawnMimic(ServerLevel level, BlockPos chest) {
        SimZombie mimic = new SimZombie(McEntities.ZOMBIE, level);
        mimic.setBaby(true);
        spawnDummy(level, mimic, chest, true);
        return mimic.getUUID();
    }

    /** Gives a sim secret bat the max health Hypixel's carries (what {@code AwaitEvents.isSecretBat} reads); current health is untouched, so it still dies to one hit. */
    static void secretBatHealth(net.minecraft.world.entity.ambient.Bat bat) {
        bat.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100.0);
    }

    /** Counts bats that died since the last tick as secrets; polled, since the sim knows its few bats. */
    private static void countDeadBats(ServerLevel level) {
        if (BATS.isEmpty()) return;
        java.util.Iterator<java.util.Map.Entry<net.minecraft.world.entity.ambient.Bat, BlockPos>> it =
                BATS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            net.minecraft.world.entity.ambient.Bat bat = entry.getKey();
            // Killed only: the entity object is kept because getEntity(uuid) is null in a non-ticking section, and a rebuild-discarded bat is no secret.
            if (bat.isDeadOrDying() || bat.getRemovalReason() == Entity.RemovalReason.KILLED) {
                it.remove();
                com.killer560.hub.roomsim.SimScore.batKilled(entry.getValue());
            } else if (bat.isRemoved()) {
                it.remove();
            }
        }
    }

    /** Bats spawned by the sim, against their block, so a death counts as that room's secret. Server thread. */
    private static final java.util.Map<net.minecraft.world.entity.ambient.Bat, BlockPos> BATS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** A floor's secret bat, spawned when the player comes near it ({@link SimSecretItems}): its appearance is the signal Auto Routes' {@code await} counts; its death is the secret. Server thread. */
    static void spawnSecretBat(ServerLevel level, BlockPos at) {
        var bat = new net.minecraft.world.entity.ambient.Bat(McEntities.BAT, level);
        bat.setPos(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5);
        bat.setNoAi(true);
        bat.setNoGravity(true);
        bat.setPersistenceRequired();
        secretBatHealth(bat);
        bat.setHealth((float) ONE_HP);
        level.addFreshEntity(bat);
        SPAWNED.add(bat.getUUID());
        BATS.put(bat, at.immutable());
    }

    /** Live secret bats, for tests. */
    public static int secretBatsAlive() { return BATS.size(); }

    /** How far below the floor a skull's armor stand stands so its skull rests on the floor (a stand's head slot draws ~1.44 blocks over its feet). */
    static final double SKULL_DROP = 1.4375;

    /**
     * Places a dormant Fel: an invisible marker armor stand (no hitbox) wearing a wither skeleton skull, {@link #SKULL_DROP}
     * into the floor. A starred Fel also has its star tag from the start over a sleeping, invisible, untouchable enderman,
     * so star-tag readers (Mob ESP, Auto Clear) see it before it wakes. It wakes ({@link #wake}) within
     * {@link #FEL_WAKE_RADIUS}. Server thread.
     */
    private static void spawnFel(ServerLevel level, BlockPos pos, boolean starred) {
        double x = pos.getX() + 0.5;
        double z = pos.getZ() + 0.5;
        ArmorStand skull = new ArmorStand(level, x, pos.getY() - SKULL_DROP, z);
        skull.setInvisible(true);
        skull.setNoBasePlate(true);
        skull.setShowArms(false);
        skull.setNoGravity(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(skull, true);
        byte flags = skull.getEntityData().get(ArmorStand.DATA_CLIENT_FLAGS);
        skull.getEntityData().set(ArmorStand.DATA_CLIENT_FLAGS, (byte) (flags | ArmorStand.CLIENT_FLAG_MARKER));
        skull.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.WITHER_SKELETON_SKULL));
        level.addFreshEntity(skull);
        SimEnderman sleeper = null;
        if (starred) {
            sleeper = new SimEnderman(McEntities.ENDERMAN, level);
            sleeper.dormant = true;
            sleeper.setInvisible(true);
            spawnDummy(level, sleeper, pos, pos.getY(), true, ONE_HP);
            STAR_NAMES.put(sleeper.getUUID(), "Fel");
            UUID tagId = STAR_TAGS.get(sleeper.getUUID());
            Entity tag = tagId == null ? null : level.getEntity(tagId);
            if (tag != null) {
                tag.setCustomName(Component.literal(" \u272F Fel " + shortHealth(ONE_HP) + "\u2764"));
            }
            LIVE.add(sleeper.getUUID());
        }
        FELS.add(new FelMarker(skull, starred, sleeper));
        FELS_PLACED.incrementAndGet();
    }

    /** {@link #spawnFel} for {@link SimLiveMobs} (server thread). */
    static void spawnFelLive(ServerLevel level, BlockPos pos, boolean starred) { spawnFel(level, pos, starred); }

    /** Checks every dormant Fel against every player each tick and wakes the ones close enough. */
    private static void wakeFels(ServerLevel level) {
        if (FELS.isEmpty()) return;
        List<ServerPlayer> players = level.players();
        if (players.isEmpty()) return;
        for (FelMarker fel : FELS) {
            if (fel.woken || fel.skull.isRemoved()) continue;
            double sx = fel.skull.getX();
            double sy = fel.skull.getY() + SKULL_DROP;
            double sz = fel.skull.getZ();
            for (ServerPlayer player : players) {
                // A placed miniboss is a ServerPlayer in level.players(); it must not wake a Fel.
                if (SimMiniboss.isPlaced(player)) continue;
                double d2 = player.distanceToSqr(sx, sy, sz);
                if (d2 <= FEL_WAKE_RADIUS_SQ) {
                    wake(level, fel);
                    lastFelWake = String.format(java.util.Locale.US, "%.1f %.1f %.1f|%.2f|%s", sx, sy, sz, Math.sqrt(d2),
                            fel.starred);
                    com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] Fel woke at {} {} {} ({} blocks"
                            + " from {}, {})", (int) Math.floor(sx), (int) Math.floor(sy), (int) Math.floor(sz),
                            String.format(java.util.Locale.US, "%.1f", Math.sqrt(d2)), player.getGameProfile().name(),
                            fel.starred ? "starred" : "not starred");
                    break;
                }
            }
        }
    }

    /** The skull goes and the Fel is an enderman where it lay (a starred one's sleeper shows, an unstarred one is placed now). It is upside down through vanilla's own rule: {@code isUpsideDownName} flips anything named "Dinnerbone", with the tag hidden. */
    private static void wake(ServerLevel level, FelMarker fel) {
        fel.woken = true;
        FELS_WOKEN.incrementAndGet();
        double x = fel.skull.getX();
        double y = fel.skull.getY() + SKULL_DROP;
        double z = fel.skull.getZ();
        fel.skull.discard();
        if (fel.sleeper != null && !fel.sleeper.isRemoved()) {
            fel.sleeper.dormant = false;
            fel.sleeper.setInvisible(false);
            return;
        }
        SimEnderman enderman = new SimEnderman(McEntities.ENDERMAN, level);
        enderman.getAttribute(Attributes.MAX_HEALTH).setBaseValue(ONE_HP);
        enderman.setHealth((float) ONE_HP);
        enderman.setPersistenceRequired();
        enderman.setNoAi(true);
        enderman.setPos(x, y, z);
        level.addFreshEntity(enderman);
        SPAWNED.add(enderman.getUUID());
    }

    /** Marks a starred mob dead once it is gone from a ticking section (an unloaded one proves nothing) and takes its star tag down. */
    private static void refreshStarred(ServerLevel level) {
        for (UUID id : STARRED) {
            Entity entity = level.getEntity(id);
            if ((entity == null || !entity.isAlive()) && !STARRED_DEAD.contains(id)) {
                double[] at = STARRED_AT.get(id);
                boolean ticking = at != null && level.isPositionEntityTicking(BlockPos.containing(at[0], at[1], at[2]));
                // Missing is dead only when it stays missing from a ticking section for MISSING_TICKS checks or the server saw it die: an unloading chunk briefly reads missing and rooms "cleared" with nobody near.
                int missing = entity == null && ticking ? MISSING.merge(id, 1, Integer::sum) : 0;
                if (entity != null || !ticking) {
                    MISSING.remove(id);
                }
                if (entity != null || KILLED.contains(id) || missing >= MISSING_TICKS) {
                    STARRED_DEAD.add(id);
                    if (!KILLED.contains(id)) {
                        com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] starred mob {} counted dead"
                                + " without dying: {}", id, entity != null ? "removed (" + entity.getRemovalReason() + ")"
                                : "missing " + missing + " checks");
                    }
                    DEATH_ORDER.put(id, DEATH_SEQ.incrementAndGet());
                    // The star tag goes with its mob.
                    UUID tag = STAR_TAGS.remove(id);
                    Entity stand = tag == null ? null : level.getEntity(tag);
                    if (stand != null) {
                        stand.discard();
                    }
                }
            }
        }
    }

    /** How many entities this class has spawned, and how many were starred. */
    public static int spawnedCount() { return SPAWNED.size(); }

    public static int starredCount() { return STARRED.size(); }

    /** Every starred mob paired with its name-tag stand as {@code {mobUuid, tagUuid}}; tests look each up by id because entity enumeration does not work in a gametest client. */
    public static java.util.List<UUID[]> starredPairs() {
        java.util.List<UUID[]> out = new java.util.ArrayList<>();
        for (UUID mob : STARRED) {
            UUID tag = STAR_TAGS.get(mob);
            if (tag != null) {
                out.add(new UUID[]{mob, tag});
            }
        }
        return out;
    }

    /** Forgets all tracked mobs (starred set included) without touching the world, for {@code SimBuilder}, which discards the mobs itself; {@link #clear(Minecraft)} would reach the client from the server thread. */
    public static void forget() {
        // A discarded crypt or mimic must not score, and a rebuilt floor must not be cleared by the last floor's dead.
        forgetAll();
    }

    /** Removes every mob and Fel marker this class spawned, for a run restart. */
    public static void clear(Minecraft client) {
        // Entities are touched only while the sim can act; the bookkeeping is forgotten either way, or the leave path would carry the starred set into the next session.
        MinecraftServer server = SimState.canAct(client) ? client.getSingleplayerServer() : null;
        if (server == null) {
            forgetAll();
            return;
        }
        List<UUID> toDiscard = List.copyOf(SPAWNED);
        List<FelMarker> dormant = List.copyOf(FELS);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (UUID id : toDiscard) {
                Entity entity = level.getEntity(id);
                if (entity != null) {
                    entity.discard();
                }
            }
            for (FelMarker fel : dormant) {
                if (!fel.skull.isRemoved()) {
                    fel.skull.discard();
                }
            }
            // Withdraws the client profile entry of every miniboss just discarded.
            SimMiniboss.tick(level);
        });
        forgetAll();
    }

    private static void forgetAll() {
        SPAWNED.clear();
        BATS.clear();
        STARRED_AT.clear();
        STARRED_DEAD.clear();
        DEATH_ORDER.clear();
        KILLED.clear();
        MISSING.clear();
        CRYPT_MOBS.clear();
        CRYPT_AT.clear();
        CRYPT_FALLS.clear();
        SimMimic.forgetMob();
        STARRED.clear();
        STAR_TAGS.clear();
        STAR_NAMES.clear();
        TAG_HEALTH.clear();
        LIVE.clear();
        FELS.clear();
        FELS_PLACED.set(0);
        FELS_WOKEN.set(0);
        lastFelWake = null;
    }

    /** Whether a sim mob shrugs this off: environmental damage (a 1.95-block zombie suffocates in a two-block room) is blocked, a player's hit still kills. */
    private static boolean environmental(net.minecraft.world.damagesource.DamageSource source) {
        return source.getEntity() == null && source.getDirectEntity() == null;
    }

    /** A Zombie that never despawns: vanilla discards hostile mobs when the (peaceful) sim difficulty is read, before checking persistence. */
    private static final class SimZombie extends Zombie {
        boolean oneHit;

        SimZombie(EntityType<? extends Zombie> type, Level level) {
            super(type, level);
        }

        @Override
        public boolean hurtServer(ServerLevel level, net.minecraft.world.damagesource.DamageSource source, float amount) {
            return super.hurtServer(level, source, oneHit ? lethal(source, amount) : amount);
        }

        @Override
        public void checkDespawn() {
        }

        @Override
        public boolean isInvulnerableTo(net.minecraft.server.level.ServerLevel level,
                                        net.minecraft.world.damagesource.DamageSource source) {
            return environmental(source) || super.isInvulnerableTo(level, source);
        }

        /** AI on with a random stroll only ({@link #spawnLive}). */
        void wanderOnly() {
            setNoAi(false);
            goalSelector.removeAllGoals(g -> true);
            targetSelector.removeAllGoals(g -> true);
            goalSelector.addGoal(1, new net.minecraft.world.entity.ai.goal.RandomStrollGoal(this, 0.8, 20));
        }
    }

    /** A Skeleton that never despawns (see {@link SimZombie}). */
    private static final class SimSkeleton extends Skeleton {
        SimSkeleton(EntityType<? extends Skeleton> type, Level level) {
            super(type, level);
        }

        /** See {@link SimZombie#wanderOnly}. */
        void wanderOnly() {
            setNoAi(false);
            goalSelector.removeAllGoals(g -> true);
            targetSelector.removeAllGoals(g -> true);
            goalSelector.addGoal(1, new net.minecraft.world.entity.ai.goal.RandomStrollGoal(this, 0.8, 20));
        }

        @Override
        public void checkDespawn() {
        }

        @Override
        public boolean isInvulnerableTo(net.minecraft.server.level.ServerLevel level,
                                        net.minecraft.world.damagesource.DamageSource source) {
            return environmental(source) || super.isInvulnerableTo(level, source);
        }
    }

    /**
     * A Fel's enderman: never despawns or teleports, and takes a player's projectile like any hit (vanilla's enderman
     * teleports away from every projectile, so it could never be cleared). Nothing hurts it while {@link #dormant}.
     * Named Dinnerbone with the tag hidden, so it is drawn upside down.
     */
    private static final class SimEnderman extends Enderman {
        volatile boolean dormant;

        SimEnderman(EntityType<? extends Enderman> type, Level level) {
            super(type, level);
            setCustomName(net.minecraft.network.chat.Component.literal("Dinnerbone"));
            setCustomNameVisible(false);
        }

        @Override
        public void checkDespawn() {
        }

        @Override
        protected boolean teleport() { return false; }

        /** A sleeping Fel stays invisible: vanilla re-derives invisibility from effects whenever they are re-read, so a plain {@code setInvisible(true)} lasts one tick. */
        @Override
        protected void updateInvisibilityStatus() {
            if (dormant) {
                setInvisible(true);
                return;
            }
            super.updateInvisibilityStatus();
        }

        @Override
        public boolean isSensitiveToWater() { return false; }

        @Override
        public boolean isInvulnerableTo(net.minecraft.server.level.ServerLevel level,
                                        net.minecraft.world.damagesource.DamageSource source) {
            return dormant || environmental(source) || super.isInvulnerableTo(level, source);
        }

        @Override
        public boolean hurtServer(net.minecraft.server.level.ServerLevel level,
                                  net.minecraft.world.damagesource.DamageSource source, float amount) {
            if (dormant) return false;
            if (source.is(net.minecraft.tags.DamageTypeTags.IS_PROJECTILE)
                    && source.getEntity() instanceof net.minecraft.world.entity.player.Player p) {
                return super.hurtServer(level, level.damageSources().playerAttack(p), amount);
            }
            return super.hurtServer(level, source, amount);
        }
    }

    /** {@code /summon <kind>}: one starred mob on the player's own block (known to be air; a mob spawned inside a wall suffocates at once). */
    private static void registerSummon(
            com.mojang.brigadier.CommandDispatcher<net.fabricmc.fabric.api.client.command.v2
                    .FabricClientCommandSource> dispatcher) {
        var root = net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("summon")
                .requires(src -> SimState.canAct(Minecraft.getInstance()));
        for (Kind kind : Kind.values()) {
            final Kind chosen = kind;
            root = root.then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                    .literal(kind.name().toLowerCase(java.util.Locale.ROOT))
                    .executes(ctx -> summonOne(chosen)));
        }
        dispatcher.register(root);
    }

    private static int summonOne(Kind kind) {
        Minecraft client = Minecraft.getInstance();
        if (!SimState.canAct(client) || client.player == null) {
            com.killer560.hub.util.ModChat.send("Sim",
                    com.killer560.hub.util.ModChat.text("Summoning only works inside the sim."));
            return 1;
        }
        net.minecraft.core.BlockPos at = client.player.blockPosition();
        spawnStarred(client, at, kind);
        com.killer560.hub.util.ModChat.send("Sim",
                com.killer560.hub.util.ModChat.text("Summoned "),
                com.killer560.hub.util.ModChat.value(kind.name().toLowerCase(java.util.Locale.ROOT)));
        return 1;
    }

}
