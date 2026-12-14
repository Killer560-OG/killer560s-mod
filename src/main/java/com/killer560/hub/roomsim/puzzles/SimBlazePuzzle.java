package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.FeatureGuard;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.killer560.hub.compat.McEntities;

/**
 * Standalone practice arena for Higher/Lower Blaze, playable inside the room sim. Lower Blaze kills the highest HP
 * first, Higher Blaze the lowest (the real rule, see BlazeSolverFeature); the HPs and stand positions are this file's own.
 * Gated on {@link SimState#canAct}; world and entity writes run on the server thread. Blazes are NoAi like every sim dummy,
 * and progress is polled once a client tick through {@link FeatureGuard}.
 */
public final class SimBlazePuzzle {

    /** Distinct HP values, arbitrary but ordered so the required kill sequence reads as a plain countdown. */
    private static final float[] HEALTHS = {10f, 9f, 8f, 7f, 6f, 5f, 4f, 3f, 2f, 1f};

    /** The blazes stand in a vertical chain; spacings are tried in order and the first that fits the room wins, see {@link #bindAt}. */
    private static final int[] SPACINGS = {3, 2};

    /** The four sides of the middle bar, two blocks out from it. */
    private static final BlockPos[] SIDES = {
            new BlockPos(2, 0, 0), new BlockPos(-2, 0, 0), new BlockPos(0, 0, 2), new BlockPos(0, 0, -2),
            new BlockPos(2, 0, 2), new BlockPos(-2, 0, 2), new BlockPos(2, 0, -2), new BlockPos(-2, 0, -2)};

    /** Most blocks between one blaze and the next one up. */
    private static final int MAX_SPACING = 5;

    /** The layout's dice; the testkit seeds it. */
    private static final java.util.Random RNG = new java.util.Random();

    /**
     * Where each blaze goes, indexed like {@link #HEALTHS}: a random clear side of the middle bar, else on it.
     * HP is shuffled against height so the kill order cannot be read off the column.
     */
    private static BlockPos[] layoutAround(ServerLevel level, BlockPos floorTop, int headroom) {
        int n = HEALTHS.length;
        int spacing = Math.max(1, Math.min(MAX_SPACING, (headroom - 3) / Math.max(1, n - 1)));
        List<Integer> heights = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            heights.add(1 + i * spacing);
        }
        java.util.Collections.shuffle(heights, RNG);
        BlockPos[] out = new BlockPos[n];
        for (int i = 0; i < n; i++) {
            BlockPos column = floorTop.above(heights.get(i));
            List<BlockPos> sides = new ArrayList<>(java.util.Arrays.asList(SIDES));
            java.util.Collections.shuffle(sides, RNG);
            BlockPos chosen = column;
            for (BlockPos side : sides) {
                BlockPos at = column.offset(side);
                if (level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir()) {
                    chosen = at;
                    break;
                }
            }
            out[i] = chosen;
        }
        return out;
    }

    /** Clear air straight up from {@code from}, counted up to {@code cap}. */
    private static int headroomAbove(ServerLevel level, BlockPos from, int cap) {
        int h = 0;
        while (h < cap && level.getBlockState(from.above(h)).isAir()) {
            h++;
        }
        return h;
    }

    /** How tall the chain is for a spacing, in blocks of clearance needed above the origin. */
    private static int chainHeight(int spacing) { return (HEALTHS.length - 1) * spacing + 2; }

    /** The spacing the current arena was built with. */
    private static volatile int spacing = SPACINGS[0];

    /**
     * The name the solver reads: {@code BlazeSolverFeature} matches it against the entity name and orders by max HP.
     * It uses this arena's own {@link #HEALTHS}, so the solver's order equals {@link #KILL_ORDER_INDICES}.
     */
    private static net.minecraft.network.chat.Component blazeLabel(float health) {
        int hp = (int) health;
        return net.minecraft.network.chat.Component.literal("[Lv1] Blaze " + hp + "/" + hp + "\u2764");
    }

    /** Blaze UUID -> the armor stand carrying its label, so a dead blaze's label dies with it. */
    private static final Map<UUID, UUID> LABEL_STANDS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Hangs the label on a MARKER armor stand over the blaze: the solver only reads stands, and a marker has no hitbox so
     * hits pass through to the blaze. {@code setMarker} is private, so the flag goes through {@code DATA_CLIENT_FLAGS}.
     * The stand's height above the blaze is the one dial: the solver's highlight and Auto Blaze's aim are rebuilt from
     * it with fixed offsets that cannot be measured from a capture.
     */
    private static void attachLabel(ServerLevel level, Entity blaze, float health) {
        net.minecraft.world.entity.decoration.ArmorStand tag =
                new net.minecraft.world.entity.decoration.ArmorStand(level,
                        blaze.getX(), blaze.getY() + blaze.getBbHeight() + 0.1, blaze.getZ());
        tag.setInvisible(true);
        tag.setNoGravity(true);
        tag.setNoBasePlate(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(tag, true);
        byte flags = tag.getEntityData().get(net.minecraft.world.entity.decoration.ArmorStand.DATA_CLIENT_FLAGS);
        tag.getEntityData().set(net.minecraft.world.entity.decoration.ArmorStand.DATA_CLIENT_FLAGS,
                (byte) (flags | net.minecraft.world.entity.decoration.ArmorStand.CLIENT_FLAG_MARKER));
        tag.setCustomName(blazeLabel(health));
        tag.setCustomNameVisible(true);
        if (level.addFreshEntity(tag)) {
            LABEL_STANDS.put(blaze.getUUID(), tag.getUUID());
        }
    }

    /** Test hook: how many labels, from the next blaze due, are still held back, and the server tick they go up. */
    private static int lateLabels = 0;
    private static int lateDue = 0;

    /**
     * Test hook (docs/TESTING-HOOKS.md): resends the labels as Hypixel does after a teleport in, all but the
     * {@code lateCount} due first at once and those {@code lateTicks} server ticks later.
     */
    public static void stageLabelsForTest(int lateCount, int lateTicks) {
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            dropAllLabels(level);
            List<UUID> ids = spawnedIds;
            lateLabels = Math.min(lateCount, ids.size() - nextRequired);
            lateDue = server.getTickCount() + lateTicks;
            relabel(level, ids, nextRequired + lateLabels, ids.size());
        });
    }

    /** Test hook (docs/TESTING-HOOKS.md): kills the blaze due last, as a shot out of order does - the room fails. */
    public static void killLastDueForTest() {
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            List<UUID> ids = spawnedIds;
            ServerLevel level = server.overworld();
            if (!ids.isEmpty() && level.getEntity(ids.get(ids.size() - 1))
                    instanceof net.minecraft.world.entity.LivingEntity blaze) {
                blaze.hurtServer(level, level.damageSources().generic(), 1000f);
            }
        });
    }

    private static void relabel(ServerLevel level, List<UUID> ids, int from, int to) {
        for (int i = from; i < to && i < ids.size(); i++) {
            Entity blaze = level.getEntity(ids.get(i));
            Float hp = HP.get(ids.get(i));
            if (blaze != null && hp != null && blaze.isAlive()) {
                attachLabel(level, blaze, hp);
            }
        }
    }

    /** Test hook: server ticks a dead blaze's label stays up, and the labels waiting to go (stand id -> tick). */
    private static int lingerTicks = 0;
    private static final Map<UUID, Integer> LINGERING = new java.util.concurrent.ConcurrentHashMap<>();

    /** Test hook (docs/TESTING-HOOKS.md): a dead blaze's label stays up this many server ticks, as Hypixel's can. 0 = at once. */
    public static void lingerLabelsForTest(int ticks) {
        lingerTicks = Math.max(0, ticks);
    }

    /** Takes a blaze's label away - called the tick its blaze is found dead, so the solver stops counting it. */
    private static void dropLabel(ServerLevel level, UUID blazeId) {
        UUID tagId = LABEL_STANDS.remove(blazeId);
        if (tagId == null) return;
        if (lingerTicks > 0) {
            LINGERING.put(tagId, level.getServer().getTickCount() + lingerTicks);
            return;
        }
        Entity tag = level.getEntity(tagId);
        if (tag != null) {
            tag.discard();
        }
    }

    /** Every label stand this arena put up, dropped with the arena. */
    private static void dropAllLabels(ServerLevel level) {
        for (UUID tagId : List.copyOf(LABEL_STANDS.values())) {
            Entity tag = level.getEntity(tagId);
            if (tag != null) {
                tag.discard();
            }
        }
        LABEL_STANDS.clear();
    }

    /** Indices into {@link #HEALTHS} and the chain positions, sorted by health DESCENDING - the real Lower Blaze
     *  rule ("kill the HIGHEST-HP blaze first"), computed once since the health list never changes. */
    private static final int[] KILL_ORDER_INDICES = descendingByHealth();

    private static int[] descendingByHealth() {
        Integer[] idx = new Integer[HEALTHS.length];
        for (int i = 0; i < idx.length; i++) {
            idx[i] = i;
        }
        java.util.Arrays.sort(idx, (a, b) -> Float.compare(HEALTHS[b], HEALTHS[a]));
        int[] out = new int[idx.length];
        for (int i = 0; i < idx.length; i++) {
            out[i] = idx[i];
        }
        return out;
    }

    /** Spawned blazes' UUIDs, in REQUIRED KILL ORDER (index 0 = must die first). Empty when nothing is built. */
    private static volatile List<UUID> spawnedIds = List.of();

    /** How many of {@link #spawnedIds}, from the front, have already died in the correct order. */
    private static volatile int nextRequired = 0;

    private static volatile boolean complete = false;

    /** Last origin passed to {@link #build}, kept only so a bad kill can rebuild the same arena in place. */
    private static volatile BlockPos storedOrigin = null;

    private static boolean registered = false;

    private SimBlazePuzzle() {
    }

    /** Registers the progress-polling tick hook. */
    public static void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimBlazePuzzle.tick", SimBlazePuzzle::tick));
    }

    /** Clears any previous arena and spawns a fresh one at {@code origin}. Server thread only. */
    /** How many blazes the level actually accepted, for scenario 78 (an entity query reads zero in a gametest client). */
    public static int spawnedCount() { return spawnedIds == null ? 0 : spawnedIds.size(); }

    public static void build(Minecraft client, BlockPos origin) {
        // A standalone arena: always the Lower Blaze half of the rule.
        boundOrigin = null;
        lowestFirst = false;
        rebuild(client, origin);
    }

    /** Spawns a fresh arena at {@code origin} in whichever kill order the current arena is drilling. */
    private static void rebuild(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        despawnCurrent(client);
        storedOrigin = origin;
        final boolean higher = lowestFirst;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            final BlockPos[] placed = layoutAround(level, origin, headroomAbove(level, origin, 60));
            UUID[] byPlacement = new UUID[HEALTHS.length];
            for (int i = 0; i < HEALTHS.length; i++) {
                BlockPos pos = placed[i];
                SimBlazeEntity blaze = new SimBlazeEntity(McEntities.BLAZE, level);
                blaze.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HEALTHS[i]);
                blaze.setHealth(HEALTHS[i]);
                blaze.setPersistenceRequired();
                blaze.setNoAi(true);
                // No name on the blaze itself: the label stand carries it (see attachLabel).
                blaze.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                if (!level.addFreshEntity(blaze)) {
                    // Logged so an empty arena is not mistaken for one never built.
                    com.killer560.hub.util.ModLog.get("killer560smod-roomsim")
                            .warn("Sim blaze puzzle: the level refused a blaze at {}", pos);
                    continue;
                }
                byPlacement[i] = blaze.getUUID();
                remember(blaze, HEALTHS[i]);
            // The label the SOLVER reads lives on its own armor stand - see attachLabel.
            attachLabel(level, blaze, HEALTHS[i]);
            }
            List<UUID> ordered = new ArrayList<>(HEALTHS.length);
            for (int idx : killOrder(higher)) {
                ordered.add(byPlacement[idx]);
            }
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim")
                    .info("Sim blaze puzzle: {} blaze(s) spawned at {}", ordered.size(), origin);
            spawnedIds = List.copyOf(ordered);
            nextRequired = 0;
            complete = false;
        });
    }

    /**
     * Arms this puzzle inside a real captured Higher or Lower Blaze room. Blazes are entities and not in a capture, so
     * they are placed in an air pocket found in the room's center column; the kill order follows the room.
     * Server thread only; called from {@code SimBuilder}'s post-build block.
     *
     * @param higher true for Higher Blaze (lowest HP dies first), false for Lower Blaze (highest first)
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(net.minecraft.server.level.ServerLevel level,
                                 com.killer560.hub.roomsim.SimRoomPuzzles.Placement p, boolean higher) {
        com.killer560.hub.roomsim.SimRoomPuzzles.Anchor anchor = p.anchor();
        // Anchored on the floor: find the standing floor first, then fit the chain into the air above it
        // (the widest spacing that fits wins, and spacing 1 always does).
        BlockPos found = null;
        int chosenSpacing = 1;
        // Start from the room's own band (RoomLibrary.Room.minY/maxY), from the bottom in both rooms: both are the
        // same shaft, floor at the bottom and ceiling at the top.
        int from = p.room().minY;
        int step = 1;
        int span = p.room().maxY - p.room().minY + 1;
        BlockPos floorTop = null;
        for (int i = 0; i < span && floorTop == null; i++) {
            int y = from + i * step;
            BlockPos here = anchor.world(15, y, 16);
            // The first air with something solid under it: that is where a player stands.
            if (level.getBlockState(here).isAir() && !level.getBlockState(here.below()).isAir()) {
                floorTop = here;
            }
        }
        if (floorTop == null) {
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn(
                    "Sim blaze puzzle: no standable floor in {}'s center column - not armed", p.room().name);
            return false;
        }
        // How much clear air is above that floor, up to the tallest chain worth building.
        int headroom = 0;
        int maxNeeded = chainHeight(SPACINGS[0]);
        while (headroom <= maxNeeded && level.getBlockState(floorTop.above(headroom)).isAir()) {
            headroom++;
        }
        for (int candidateSpacing : SPACINGS) {
            if (chainHeight(candidateSpacing) <= headroom) {
                chosenSpacing = candidateSpacing;
                break;
            }
        }
        // Spacing 1 is the fallback: a stacked chain beats none. Logged when the room is too short.
        if (chainHeight(chosenSpacing) > headroom) {
            chosenSpacing = 1;
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn(
                    "Sim blaze puzzle: {} has only {} block(s) of headroom in its center column - stacking the "
                            + "chain at 1 block apart rather than skipping the room", p.room().name, headroom);
        }
        found = floorTop;
        spacing = chosenSpacing;
        final BlockPos[] placed = layoutAround(level, floorTop, headroomAbove(level, floorTop, 60));
        despawnCurrent(Minecraft.getInstance());
        failedInRoom = false;
        storedOrigin = found;
        boundOrigin = found;
        lowestFirst = higher;
        boundRoom = p.room().name;
        final BlockPos origin = found;
        UUID[] byPlacement = new UUID[HEALTHS.length];
        for (int i = 0; i < HEALTHS.length; i++) {
            BlockPos pos = placed[i];
            SimBlazeEntity blaze = new SimBlazeEntity(McEntities.BLAZE, level);
            blaze.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HEALTHS[i]);
            blaze.setHealth(HEALTHS[i]);
            blaze.setPersistenceRequired();
            blaze.setNoAi(true);
            blaze.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            if (!level.addFreshEntity(blaze)) {
                com.killer560.hub.util.ModLog.get("killer560smod-roomsim")
                        .warn("Sim blaze puzzle: the level refused a blaze at {}", pos);
                continue;
            }
            byPlacement[i] = blaze.getUUID();
            remember(blaze, HEALTHS[i]);
            // The label the SOLVER reads lives on its own armor stand - see attachLabel.
            attachLabel(level, blaze, HEALTHS[i]);
        }
        List<UUID> ordered = new ArrayList<>(HEALTHS.length);
        int[] order = killOrder(higher);
        for (int idx : order) {
            if (byPlacement[idx] != null) {
                ordered.add(byPlacement[idx]);
            }
        }
        if (ordered.isEmpty()) return false;
        spawnedIds = List.copyOf(ordered);
        nextRequired = 0;
        complete = false;
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim blaze puzzle: {} blaze(s) in {} around {}, {}-HP first, on all sides of the bar at heights "
                        + "{}, each labeled for BlazeSolverFeature",
                ordered.size(), p.room().name, origin, higher ? "lowest" : "highest",
                java.util.Arrays.stream(placed).map(b -> b.getY() - origin.getY()).sorted().toList());
        return true;
    }

    /** Non-null while this puzzle is bound inside a real captured room rather than a standalone arena. */
    private static volatile BlockPos boundOrigin = null;
    /** Whether the CURRENT arena drills the Higher Blaze half of the rule (lowest HP first). */
    private static volatile boolean lowestFirst = false;
    /** The bound room's own name, held so the chat label and map say which room, not which rule. */
    private static volatile String boundRoom = null;

    /** {@link #KILL_ORDER_INDICES}, reversed for the Higher Blaze half of the real rule. */
    private static int[] killOrder(boolean higher) {
        if (!higher) return KILL_ORDER_INDICES;
        int[] out = new int[KILL_ORDER_INDICES.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = KILL_ORDER_INDICES[out.length - 1 - i];
        }
        return out;
    }

    /** True once every blaze has died in the required order. */
    public static boolean isComplete() { return complete; }

    /** The room the current arena is bound in ("Higher Blaze" / "Lower Blaze"), or null for none or a standalone one. */
    public static String boundRoom() { return boundRoom; }

    /** Blazes killed in order so far in the current chain, for tests and logs. */
    public static int killedInOrder() { return nextRequired; }

    /** Despawns whatever is left of the current arena and clears progress. */
    /**
     * Drops this puzzle's bookkeeping WITHOUT touching the world, for when the floor it belonged to is gone: a queued
     * reset would punch a hole in the next floor, and a stale click index would count a click on an unrelated block.
     */
    public static void forget() {
        // The blazes and their label stands go with the level; nothing is discarded here.
        LABEL_STANDS.clear();
        SEEN_DEAD.clear();
        SPOTS.clear();
        HP.clear();
        MISSING.clear();
        spawnedIds = List.of();
        nextRequired = 0;
        complete = false;
        storedOrigin = null;
        boundOrigin = null;
        boundRoom = null;
        failedInRoom = false;
    }

    public static void reset() {
        Minecraft client = Minecraft.getInstance();
        if (!SimState.canAct(client)) return;
        despawnCurrent(client);
        boundOrigin = null;
        failedInRoom = false;
    }

    /** A room's chain was failed and taken away, and no reset has brought a new one yet. */
    private static volatile boolean failedInRoom = false;

    /** An Architect's First Draft on a failed blaze room: a fresh chain of ten in the same kill order.
     *  @return false when no failed room chain is waiting (the caller's plain reset applies) */
    public static boolean restartFailed() {
        BlockPos origin = storedOrigin;
        if (!failedInRoom || origin == null) return false;
        failedInRoom = false;
        rebuild(Minecraft.getInstance(), origin);
        return true;
    }

    private static void despawnCurrent(Minecraft client) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        List<UUID> ids = spawnedIds;
        spawnedIds = List.of();
        nextRequired = 0;
        complete = false;
        // Labels to drop are taken now: bindAt attaches the new chain's labels before the queued task runs.
        List<UUID> tags = new ArrayList<>(LABEL_STANDS.values());
        tags.addAll(LINGERING.keySet());
        LABEL_STANDS.clear();
        LINGERING.clear();
        lateLabels = 0;
        if (ids.isEmpty() && tags.isEmpty()) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (UUID id : ids) {
                Entity entity = level.getEntity(id);
                if (entity != null) {
                    entity.discard();
                }
            }
            // Their labels too: a stand left up keeps the solver counting a blaze that is gone.
            for (UUID tagId : tags) {
                Entity tag = level.getEntity(tagId);
                if (tag != null) {
                    tag.discard();
                }
            }
        });
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        if (!LINGERING.isEmpty()) {
            server.execute(() -> LINGERING.entrySet().removeIf(e -> {
                if (server.getTickCount() < e.getValue()) return false;
                Entity tag = server.overworld().getEntity(e.getKey());
                if (tag != null) tag.discard();
                return true;
            }));
        }
        List<UUID> ids = spawnedIds;
        if (ids.isEmpty() || complete) return;
        server.execute(() -> checkProgress(client, server, ids));
    }

    /**
     * Advances {@link #nextRequired} past blazes that died in order; a later blaze dying first fails the room and
     * rebuilds it at {@link #storedOrigin}. Server thread only.
     */
    private static void checkProgress(Minecraft client, MinecraftServer server, List<UUID> ids) {
        // Queued once per client tick, so two can arrive with the same list; the second must not report the
        // first's kill again and rebuild twice.
        if (ids != spawnedIds) return;
        ServerLevel level = server.overworld();
        if (lateLabels > 0 && server.getTickCount() >= lateDue) {
            relabel(level, ids, nextRequired, nextRequired + lateLabels);
            lateLabels = 0;
        }
        if (putBackMissing(level, ids)) {
            return; // the chain's ids changed; the next tick reads the new list
        }
        int idx = nextRequired;
        while (idx < ids.size() && isDead(level, ids.get(idx))) {
            dropLabel(level, ids.get(idx));
            idx++;
        }
        if (idx > nextRequired) {
            nextRequired = idx;
            if (nextRequired >= ids.size()) {
                complete = true;
                return;
            }
        }
        for (int j = nextRequired; j < ids.size(); j++) {
            if (isDead(level, ids.get(j))) {
                // Out-of-order kill: a later blaze died while an earlier-required one is still alive.
                failAndRebuild(client, server, level, ids);
                return;
            }
        }
    }

    /** Whether this blaze has been SEEN dead: dying, not merely absent (a null entity only means its section is not shown). */
    private static boolean isDead(ServerLevel level, UUID id) {
        if (SEEN_DEAD.contains(id)) return true;
        // Dying, not merely gone: a discarded entity is also "not alive".
        if (level.getEntity(id) instanceof net.minecraft.world.entity.LivingEntity living && living.isDeadOrDying()) {
            if (SEEN_DEAD.add(id)) {
                // Which blaze against the one due, and which arrow did it.
                int at = spawnedIds.indexOf(id);
                String by = com.killer560.hub.roomsim.SimTerminator.lastHitBy(id);
                com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                        "Sim blaze puzzle: blaze {} of {} died (due: {}) at {}, killed by {}", at + 1, spawnedIds.size(),
                        nextRequired + 1, String.format("%.2f,%.2f,%.2f", living.getX(), living.getY(), living.getZ()),
                        by == null ? "no Terminator arrow" : by);
            }
            return true;
        }
        return false;
    }

    /** Where each blaze of the chain was put and its health, so a lost one can be put back exactly as it was. */
    private static final Map<UUID, net.minecraft.world.phys.Vec3> SPOTS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<UUID, Float> HP = new java.util.concurrent.ConcurrentHashMap<>();
    /** Consecutive ticks each chain blaze has been missing from a section the server IS showing. */
    private static final Map<UUID, Integer> MISSING = new java.util.concurrent.ConcurrentHashMap<>();
    /** Ticks a blaze must be missing from a ticking section before it is put back. */
    private static final int MISSING_TICKS = 20;

    private static void remember(Entity blaze, float health) {
        SPOTS.put(blaze.getUUID(), blaze.position());
        HP.put(blaze.getUUID(), health);
    }

    /**
     * Puts back any living chain blaze that vanished WITHOUT dying: when its chunk unloads it is saved as a plain
     * {@link Blaze}, which the peaceful sim world discards. Only where the section is entity-ticking, so one the
     * server is not showing yet is never doubled.
     *
     * @return whether any id in the chain was replaced
     */
    private static boolean putBackMissing(ServerLevel level, List<UUID> ids) {
        List<UUID> next = null;
        for (int j = nextRequired; j < ids.size(); j++) {
            UUID id = ids.get(j);
            if (SEEN_DEAD.contains(id) || level.getEntity(id) != null) {
                MISSING.remove(id);
                continue;
            }
            net.minecraft.world.phys.Vec3 at = SPOTS.get(id);
            Float health = HP.get(id);
            if (at == null || health == null || !level.isPositionEntityTicking(BlockPos.containing(at))) {
                MISSING.remove(id);
                continue;
            }
            int missing = MISSING.merge(id, 1, Integer::sum);
            if (missing < MISSING_TICKS) continue;
            SimBlazeEntity blaze = new SimBlazeEntity(McEntities.BLAZE, level);
            blaze.getAttribute(Attributes.MAX_HEALTH).setBaseValue(health);
            blaze.setHealth(health);
            blaze.setPersistenceRequired();
            blaze.setNoAi(true);
            blaze.setPos(at.x, at.y, at.z);
            if (!level.addFreshEntity(blaze)) {
                MISSING.put(id, 0);
                continue;
            }
            MISSING.remove(id);
            remember(blaze, health);
            UUID tag = LABEL_STANDS.remove(id);
            if (tag != null) {
                LABEL_STANDS.put(blaze.getUUID(), tag);
            } else {
                attachLabel(level, blaze, health);
            }
            if (next == null) {
                next = new ArrayList<>(ids);
            }
            next.set(j, blaze.getUUID());
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                    "Sim blaze puzzle: the {}-HP blaze in {} vanished without dying (its chunk was unloaded, and a "
                            + "reloaded blaze is not the sim's) - put back at {}", (int) (float) health, boundRoom,
                    BlockPos.containing(at).toShortString());
        }
        if (next == null) return false;
        if (spawnedIds == ids) {
            spawnedIds = List.copyOf(next);
        }
        return true;
    }

    /** Blazes of the current chain seen dead - see {@link #isDead}. */
    private static final java.util.Set<UUID> SEEN_DEAD = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void failAndRebuild(Minecraft client, MinecraftServer server, ServerLevel level, List<UUID> ids) {
        // Tells Architect's First Draft a puzzle failed.
        SimPuzzles.reportFail(boundRoom == null ? "Blaze" : boundRoom, boundRoom);
        for (UUID id : ids) {
            Entity entity = level.getEntity(id);
            if (entity != null && entity.isAlive()) {
                entity.discard();
            }
        }
        // Their labels too: the solver reads stands, so a leftover one keeps it counting blazes that are gone.
        dropAllLabels(level);
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim blaze puzzle: out-of-order kill in {} - rebuilding the chain", boundRoom);
        boolean inRoom = boundRoom != null;
        client.execute(() -> com.killer560.hub.util.ModChat.send("Sim", com.killer560.hub.util.ModChat.bad(
                inRoom ? "Blaze killed out of order." : "Blaze killed out of order - new chain.")));
        spawnedIds = List.of();
        nextRequired = 0;
        complete = false;
        BlockPos origin = storedOrigin;
        // In a dungeon room the fail stands, as on Hypixel: the blazes are gone until an Architect's First Draft resets
        // the room (restartFailed). Only the standalone practice arena starts a new chain by itself.
        failedInRoom = inRoom;
        if (origin != null && !inRoom) {
            // rebuild(), not build(): build() would reset the arena to the Lower Blaze half of the rule, so a
            // failed Higher Blaze would silently start drilling the opposite order.
            client.execute(() -> rebuild(client, origin));
        }
    }

    /** Plain {@link Blaze} minus the peaceful-discard half of {@code checkDespawn()}, as SimMobs' SimZombie does. */
    private static final class SimBlazeEntity extends Blaze {
        SimBlazeEntity(EntityType<? extends Blaze> type, Level level) {
            super(type, level);
        }

        @Override
        public void checkDespawn() {
        }
    }
}
