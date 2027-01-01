package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Item secrets: held back until he stands within {@link #TRIGGER_RANGE} of them for {@link #TRIGGER_TICKS}, then spawned
 * as real, collectable drops that count a secret. Runs on the integrated server's thread against its own player.
 */
public final class SimSecretItems {

    /** Blocks he has to be within - his body to the item's block, gap to gap. */
    private static final double TRIGGER_RANGE = 3.0;

    /** And for how many ticks. "longer than 5", so the sixth tick inside the range is the one that spawns it. */
    private static final int TRIGGER_TICKS = 5;

    /**
     * What an item secret turns out to be: real secret items chosen from the position, so a room gives the same item
     * every build (PAPER base, as Hypixel sends). Architect's First Draft is deliberately not in the pool; only
     * {@code /item} gives one.
     */
    private static final String[][] ITEMS = {
        {"DECOY", "Decoy"},
        {"TRAP", "Trap"},
        {"DEFUSE_KIT", "Defuse Kit"},
        {"INFLATABLE_JERRY", "Inflatable Jerry"},
        {"TRAINING_WEIGHTS", "Training Weights"},
        {"SPIRIT_LEAP", "Spirit Leap"},
    };

    /** Positions waiting for him to come close, and how many ticks he has been close for. */
    private static final Map<BlockPos, Integer> PENDING = new ConcurrentHashMap<>();

    /** Drops that have appeared and not yet been collected, each against the block it was placed on; the anchor corrects drift (see {@link #tickCollected}). */
    private static final Map<UUID, BlockPos> LIVE = new ConcurrentHashMap<>();

    private static final org.slf4j.Logger LOGGER =
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim");

    /** The CUSTOM_DATA key that marks a stack as a picked-up secret (deleted from the inventory), unlike an item from {@code /item}; it also keeps the two from stacking. */
    private static final String SECRET_MARK = "killer560_sim_secret";

    /** Set when a drop is collected; the next tick sweeps the player's inventory for marked stacks. */
    private static volatile boolean purgeOwed;

    /** So a throw in the tick handler is reported once rather than twenty times a second, or never. */
    private static boolean warnedOnce;

    private SimSecretItems() {
    }

    /** Remembers a secret item's position. Nothing is spawned until he walks up to it. */
    public static void register(BlockPos at) {
        if (at != null) {
            PENDING.put(at.immutable(), 0);
        }
    }

    /**
     * How close he has to come before a secret bat appears, in blocks from his feet. Hypixel's own trigger distance is
     * not published (not measured); 10 is the await's {@code AwaitEvents.BAT_SPAWN_RANGE}, the widest a recorded BAT
     * node can rely on.
     */
    public static final double BAT_TRIGGER_RANGE = 10.0;

    /** Secret bats waiting for him to come near. */
    private static final java.util.Set<BlockPos> PENDING_BATS = ConcurrentHashMap.newKeySet();

    /** Server ticks in a row he must stay within {@link #BAT_TRIGGER_RANGE} before a secret bat appears; leaving the range restarts the count. */
    public static final int BAT_TRIGGER_TICKS = 5;

    /** For each pending bat he is in range of, how many ticks in a row he has been. */
    private static final java.util.Map<BlockPos, Integer> BAT_IN_RANGE = new ConcurrentHashMap<>();

    /** Remembers a secret bat's position; the bat appears when he comes within {@link #BAT_TRIGGER_RANGE}. */
    public static void registerBat(BlockPos at) {
        if (at != null) {
            PENDING_BATS.add(at.immutable());
        }
    }

    /** Secret bats that have not appeared yet, for tests. */
    public static List<BlockPos> pendingBats() { return List.copyOf(PENDING_BATS); }

    /**
     * Secret chests waiting for him to come near, with the block each becomes. They appear like secret bats ({@link #tickPendingBats});
     * a chest the capture already had there is taken out at the build. Not in puzzle rooms, whose chests are the puzzles' own.
     */
    private static final Map<BlockPos, net.minecraft.world.level.block.state.BlockState> PENDING_CHESTS =
            new ConcurrentHashMap<>();
    private static final java.util.Map<BlockPos, Integer> CHEST_IN_RANGE = new ConcurrentHashMap<>();
    /** Hypixel shows a chest only to a look within this of it (799 of 810 shown within 5 blocks on alpha), in the last {@link #CHEST_LOOK_TICKS} ticks. */
    public static final double CHEST_LOOK_DEGREES = 30.0;
    public static final int CHEST_LOOK_TICKS = 8;
    private static final double CHEST_LOOK_COS = Math.cos(Math.toRadians(CHEST_LOOK_DEGREES));
    /** The server tick each pending chest was last looked at. */
    private static final java.util.Map<BlockPos, Integer> CHEST_LOOKED = new ConcurrentHashMap<>();

    /** Test-only: {@code false} puts the chests in at the build. Only ever read or written when {@code DEV_TOOLS}. */
    private static volatile boolean chestsAppearNear = true;

    /** Whether a floor's secret chests wait for him to come near ({@link #registerChest}); always in a shipped build (DEV_TOOLS folds to true). */
    public static boolean chestsAppearNear() { return !com.killer560.hub.BuildVariant.DEV_TOOLS || chestsAppearNear; }

    /** Testkit only, by reflection: {@code false} puts every secret chest in at the build. Compiled to nothing in a release. */
    public static void setChestsAppearNearForTest(boolean appearNear) {
        if (com.killer560.hub.BuildVariant.DEV_TOOLS) {
            chestsAppearNear = appearNear;
        }
    }

    /** Remembers a secret chest; it appears as {@code state} when he comes near. */
    public static void registerChest(BlockPos at, net.minecraft.world.level.block.state.BlockState state) {
        if (at != null && state != null) {
            PENDING_CHESTS.put(at.immutable(), state);
        }
    }

    /** Whether a secret chest is waiting at {@code at} to appear. */
    public static boolean isPendingChest(BlockPos at) { return at != null && PENDING_CHESTS.containsKey(at); }

    /**
     * The mimic picked a chest that has not appeared yet: it will appear as a TRAPPED chest, facing the way it would
     * have. @return false when no chest is waiting there
     */
    public static boolean trapPendingChest(BlockPos at) {
        net.minecraft.world.level.block.state.BlockState s = at == null ? null : PENDING_CHESTS.get(at);
        if (s == null) return false;
        var trapped = net.minecraft.world.level.block.Blocks.TRAPPED_CHEST.defaultBlockState();
        if (s.hasProperty(net.minecraft.world.level.block.ChestBlock.FACING)) {
            trapped = trapped.setValue(net.minecraft.world.level.block.ChestBlock.FACING,
                    s.getValue(net.minecraft.world.level.block.ChestBlock.FACING));
        }
        PENDING_CHESTS.put(at, trapped);
        return true;
    }

    /** Spawns each secret chest he has stayed within {@link #BAT_TRIGGER_RANGE} of for {@link #BAT_TRIGGER_TICKS} ticks and looked at ({@link #CHEST_LOOK_DEGREES}). */
    private static void tickPendingChests(ServerLevel level, net.minecraft.server.level.ServerPlayer player) {
        if (PENDING_CHESTS.isEmpty()) return;
        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();
        int now = level.getServer().getTickCount();
        net.minecraft.world.phys.Vec3 eye = player.getEyePosition();
        net.minecraft.world.phys.Vec3 look = net.minecraft.world.phys.Vec3.directionFromRotation(player.getXRot(), player.getYRot());
        List<BlockPos> ready = null;
        for (BlockPos at : PENDING_CHESTS.keySet()) {
            double dx = at.getX() + 0.5 - px;
            double dy = at.getY() + 0.5 - py;
            double dz = at.getZ() + 0.5 - pz;
            if (dx * dx + dy * dy + dz * dz <= BAT_TRIGGER_RANGE * BAT_TRIGGER_RANGE) {
                if (net.minecraft.world.phys.Vec3.atCenterOf(at).subtract(eye).normalize().dot(look) >= CHEST_LOOK_COS) {
                    CHEST_LOOKED.put(at, now);
                }
                if (CHEST_IN_RANGE.merge(at, 1, Integer::sum) >= BAT_TRIGGER_TICKS
                        && now - CHEST_LOOKED.getOrDefault(at, Integer.MIN_VALUE / 2) <= CHEST_LOOK_TICKS) {
                    if (ready == null) {
                        ready = new ArrayList<>();
                    }
                    ready.add(at);
                }
            } else {
                CHEST_IN_RANGE.remove(at);
                CHEST_LOOKED.remove(at);
            }
        }
        if (ready == null) return;
        for (BlockPos at : ready) {
            var state = PENDING_CHESTS.remove(at);
            CHEST_IN_RANGE.remove(at);
            CHEST_LOOKED.remove(at);
            if (state != null) {
                level.setBlockAndUpdate(at, state);
                SimBuildQueue.touched(at.getX(), at.getZ());
                LOGGER.info("Sim secret chest appeared at {}", at.toShortString());
            }
        }
    }

    /** Item pickup reach: the Magnetic Talisman's 3x vanilla's (1.0, 0.5, 1.0) box, so (3.0, 1.5, 3.0). */
    public static final double PICKUP_X = 3.0;
    public static final double PICKUP_Y = 1.5;
    public static final double PICKUP_Z = 3.0;

    /** Forgets every pending and live item - call when a floor is rebuilt or the sim session ends. */
    public static void reset() {
        PENDING.clear();
        PENDING_BATS.clear();
        BAT_IN_RANGE.clear();
        PENDING_CHESTS.clear();
        CHEST_IN_RANGE.clear();
        CHEST_LOOKED.clear();
        LIVE.clear();
        warnedOnce = false;
        purgeOwed = false;
    }

    /** How many item secrets are still waiting to be found, for anything that wants to report progress. */
    public static int remaining() { return PENDING.size() + LIVE.size(); }

    /** How many have not appeared yet, apart from {@link #remaining()}, which also counts drops lying uncollected. */
    public static int pendingCount() { return PENDING.size(); }

    /** How many drops are on the floor waiting to be collected. */
    public static int liveCount() { return LIVE.size(); }

    /** Where the item secrets that have not appeared yet are, for scenario 81. */
    public static List<BlockPos> pendingPositions() { return List.copyOf(PENDING.keySet()); }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!SimState.isActive()) return;
            try {
                ServerLevel level = server.overworld();
                // Not players().get(0): a placed miniboss is a ServerPlayer too. A loop, not a stream: per server tick.
                net.minecraft.server.level.ServerPlayer player = null;
                for (net.minecraft.server.level.ServerPlayer p : level.players()) {
                    if (!SimMiniboss.isPlaced(p)) {
                        player = p;
                        break;
                    }
                }
                if (player != null) {
                    magneticPickup(level, player);
                }
                if (PENDING.isEmpty() && PENDING_BATS.isEmpty() && PENDING_CHESTS.isEmpty() && LIVE.isEmpty()
                        && !purgeOwed) {
                    return;
                }
                if (player != null) {
                    tickPending(level, player, player.getX(), player.getY(), player.getZ());
                    tickPendingBats(level, player, player.getX(), player.getY(), player.getZ());
                    tickPendingChests(level, player);
                }
                tickCollected(level);
                if (player != null && purgeOwed) {
                    purgeOwed = false;
                    purgeCollected(player);
                }
            } catch (RuntimeException e) {
                // One bad secret must not stall the server tick nor vanish silently: logged once, since it would repeat every tick.
                if (!warnedOnce) {
                    warnedOnce = true;
                    LOGGER.warn("Item secrets stopped ticking after an error; none will appear this run", e);
                }
            }
        });
    }

    /** Counts the ticks he spends near each pending secret and spawns the ready ones; the counter resets when he steps out of range. */
    private static void tickPending(ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            double px, double py, double pz) {
        List<BlockPos> ready = null; // allocated only when one is due (per-tick path)
        for (Map.Entry<BlockPos, Integer> entry : PENDING.entrySet()) {
            BlockPos at = entry.getKey();
            // From his BODY (0.6 wide, 1.8 tall) to the item's BLOCK, gap to gap: feet to block center read a near item as too far.
            double dx = Math.max(0, Math.max(at.getX() - (px + 0.3), (px - 0.3) - (at.getX() + 1)));
            double dy = Math.max(0, Math.max(at.getY() - (py + 1.8), py - (at.getY() + 1)));
            double dz = Math.max(0, Math.max(at.getZ() - (pz + 0.3), (pz - 0.3) - (at.getZ() + 1)));
            if (dx * dx + dy * dy + dz * dz <= TRIGGER_RANGE * TRIGGER_RANGE) {
                int ticks = entry.getValue() + 1;
                if (ticks > TRIGGER_TICKS) {
                    if (ready == null) {
                        ready = new ArrayList<>();
                    }
                    ready.add(at);
                } else {
                    entry.setValue(ticks);
                }
            } else if (entry.getValue() != 0) {
                entry.setValue(0);
            }
        }
        if (ready == null) return;
        for (BlockPos at : ready) {
            if (!chunkSent(level, player, at)) continue;
            PENDING.remove(at);
            spawn(level, at);
        }
    }

    /** The Magnetic Talisman: touches every item in his inflated box as vanilla does ({@code ItemEntity.playerTouch}: pickup delay, full inventory, take packet). Server thread, sim world only. */
    private static void magneticPickup(ServerLevel level, net.minecraft.server.level.ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        var box = player.getBoundingBox().inflate(PICKUP_X, PICKUP_Y, PICKUP_Z);
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box, e -> e.isAlive())) {
            item.playerTouch(player);
        }
    }

    /** Right after a sim teleport: touches the item he lands on now, as Hypixel does, so its take packet follows the position packet. */
    public static void pickupOnLanding(net.minecraft.server.level.ServerPlayer player) {
        if (!SimState.isActive() || player == null || SimMiniboss.isPlaced(player)) return;
        try {
            magneticPickup((ServerLevel) player.level(), player);
        } catch (RuntimeException e) {
            LOGGER.warn("Item pickup on landing failed", e);
        }
    }

    /** Spawns each secret bat he has stayed within {@link #BAT_TRIGGER_RANGE} of for {@link #BAT_TRIGGER_TICKS} ticks. */
    private static void tickPendingBats(ServerLevel level, net.minecraft.server.level.ServerPlayer player,
            double px, double py, double pz) {
        if (PENDING_BATS.isEmpty()) return;
        List<BlockPos> ready = new ArrayList<>();
        for (BlockPos at : PENDING_BATS) {
            double dx = at.getX() + 0.5 - px;
            double dy = at.getY() + 0.5 - py;
            double dz = at.getZ() + 0.5 - pz;
            if (dx * dx + dy * dy + dz * dz <= BAT_TRIGGER_RANGE * BAT_TRIGGER_RANGE) {
                if (BAT_IN_RANGE.merge(at, 1, Integer::sum) >= BAT_TRIGGER_TICKS) {
                    ready.add(at);
                }
            } else {
                BAT_IN_RANGE.remove(at);
            }
        }
        for (BlockPos at : ready) {
            if (!chunkSent(level, player, at)) continue;
            PENDING_BATS.remove(at);
            BAT_IN_RANGE.remove(at);
            SimMobs.spawnSecretBat(level, at);
            SimBuildQueue.touched(at.getX(), at.getZ());
        }
    }

    /** Whether the player has this chunk for good: an entity spawned before that is taken off his client again until the chunk is sent. */
    private static boolean chunkSent(ServerLevel level, net.minecraft.server.level.ServerPlayer player, BlockPos at) {
        long chunk = net.minecraft.world.level.ChunkPos.pack(at.getX() >> 4, at.getZ() >> 4);
        return level.getChunkSource().chunkMap.getChunkToSend(chunk) != null && !player.connection.chunkSender.isPending(chunk);
    }

    /** Notices a drop that has gone (only his pickup can remove one) and counts it; if that stops holding this over-counts, the safe way round. */
    private static void tickCollected(ServerLevel level) {
        for (Map.Entry<UUID, BlockPos> entry : LIVE.entrySet()) {
            UUID id = entry.getKey();
            var entity = level.getEntity(id);
            if (entity == null && !level.isPositionEntityTicking(entry.getValue())) {
                continue;   // not reachable in a section the server is not ticking: unknown, not collected
            }
            if (entity == null || entity.isRemoved()) {
                LIVE.remove(id);
                SimScore.secretFound(entry.getValue());
                SimScore.creditNearest(level, entry.getValue());
                purgeOwed = true;
            } else {
                pin(entity, entry.getValue());
                reportWhyNotCollected(level, entity, entry.getValue());
            }
        }
    }

    /**
     * Puts a drop back on the block it was placed on: {@code setNoGravity} only stops falling, so a lifted drop
     * snaps back rather than being made immovable (it must still behave as an item for pickup).
     */
    private static void pin(net.minecraft.world.entity.Entity drop, BlockPos anchor) {
        double x = anchor.getX() + 0.5;
        double y = anchor.getY() + 0.5;
        double z = anchor.getZ() + 0.5;
        // A quarter block, so a rendered item's bob is left alone; squared to keep a square root out of a per-tick path.
        if (drop.distanceToSqr(x, y, z) > 0.0625) {
            drop.snapTo(x, y, z);
        }
        if (!drop.getDeltaMovement().equals(net.minecraft.world.phys.Vec3.ZERO)) {
            drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        }
    }

    /** How often the uncollected report is written, in ticks. Once a second is plenty to read. */
    private static final int REPORT_EVERY_TICKS = 20;

    private static int reportTicks;

    /** Says why a drop that is sitting there has not been picked up: positions, distance, pickup delay, player state. Only while a drop is outstanding, once a second, in a dev build. */
    private static void reportWhyNotCollected(ServerLevel level, net.minecraft.world.entity.Entity drop,
                                              BlockPos anchor) {
        if (!com.killer560.hub.BuildVariant.DEV_TOOLS || ++reportTicks % REPORT_EVERY_TICKS != 0) return;
        var players = level.players();
        if (players.isEmpty()) {
            LOGGER.info("[SimSecretItems] drop at {} is waiting - no player on the server",
                    drop.blockPosition().toShortString());
            return;
        }
        var player = players.get(0);
        int delay = drop instanceof net.minecraft.world.entity.item.ItemEntity item
                ? item.getAge() : -1;
        // Why it moves, as well as where it is: what it stands in, its fluid and velocity.
        var at = drop.blockPosition();
        var state = level.getBlockState(at);
        LOGGER.info("[SimSecretItems] drop at {} ({}), player at {} ({}), {} blocks apart; "
                        + "player alive={} spectator={} gamemode={}; drop removed={} age={}; "
                        + "motion={} noGravity={} in={} fluid={} inWater={} inLava={}; "
                        + "anchor={} drift={}",
                at.toShortString(),
                String.format(java.util.Locale.US, "%.2f/%.2f/%.2f", drop.getX(), drop.getY(), drop.getZ()),
                player.blockPosition().toShortString(),
                String.format(java.util.Locale.US, "%.2f/%.2f/%.2f",
                        player.getX(), player.getY(), player.getZ()),
                String.format(java.util.Locale.US, "%.2f", drop.distanceTo(player)),
                player.isAlive(), player.isSpectator(), player.gameMode.getGameModeForPlayer(),
                drop.isRemoved(), delay,
                String.format(java.util.Locale.US, "%.4f/%.4f/%.4f",
                        drop.getDeltaMovement().x, drop.getDeltaMovement().y, drop.getDeltaMovement().z),
                drop.isNoGravity(),
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath(),
                net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(
                        level.getFluidState(at).getType()).getPath(),
                drop.isInWater(), drop.isInLava(),
                // Drift is printed whether or not it is zero, so a working pin differs from a drop that never moved.
                anchor.toShortString(),
                String.format(java.util.Locale.US, "%.3f", Math.sqrt(drop.distanceToSqr(
                        anchor.getX() + 0.5, anchor.getY() + 0.5, anchor.getZ() + 0.5))));
    }

    private static void spawn(ServerLevel level, BlockPos at) {
        String[] kind = ITEMS[Math.floorMod(at.hashCode(), ITEMS.length)];
        ItemStack stack = new ItemStack(Items.PAPER, 1);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(kind[1]));
        CompoundTag tag = new CompoundTag();
        tag.putString("id", kind[0]);
        tag.putString(SECRET_MARK, "1");
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        SimItems.applySkyblockTooltip(stack, kind[0]);

        ItemEntity drop = new ItemEntity(level, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, stack);
        // A short delay, not setNeverPickUp(): the item must not be swallowed in the tick it appears. Hypixel's secret pickup time (SimHypixelRules).
        drop.setPickUpDelay(SimHypixelRules.SECRET_PICKUP_TICKS);
        drop.setUnlimitedLifetime();
        drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        drop.setNoGravity(true);
        level.addFreshEntity(drop);
        LIVE.put(drop.getUUID(), at.immutable());
        SimBuildQueue.touched(at.getX(), at.getZ());
        // No chat line when a drop appears: the drop at his feet says it.
    }

    /** Removes every picked-up secret from the player's inventory (already scored by {@link #tickCollected}); never an Architect's First Draft. */
    private static void purgeCollected(net.minecraft.server.level.ServerPlayer player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (isCollectedSecret(stack)) {
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
    }

    private static boolean isCollectedSecret(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return false;
        CompoundTag tag = data.copyTag();
        if (!tag.contains(SECRET_MARK)) return false;
        return !SimItems.ARCHITECT_DRAFT_ID.equals(tag.getStringOr("id", ""));
    }
}
