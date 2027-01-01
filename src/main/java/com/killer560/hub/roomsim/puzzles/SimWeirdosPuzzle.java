package com.killer560.hub.roomsim.puzzles;

import com.killer560.hub.compat.McEntities;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.dungeon.SimHost;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.roomsim.SimCoop;
import com.killer560.hub.roomsim.SimMimic;
import com.killer560.hub.roomsim.SimRoomPuzzles;
import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The dungeon sim's Three Weirdos, armed in the real captured room: each of the three says one line when talked to, and the
 * chest of the one telling the truth is right. Its own class beside {@link SimQuizPuzzle}, so one floor can hold both rooms.
 * Gated on {@link SimState#canAct}; block and entity changes run on the server thread.
 */
public final class SimWeirdosPuzzle {

    private static final String ROOM = "Three Weirdos";

    /** The chests, capture-local: the capture's z 12, 14, 17 moved to 14, 16, 18 so the middle one lines up with the cauldron at z=16. */
    private static final int[][] SPOTS = {{25, 69, 14}, {26, 69, 16}, {25, 69, 18}};

    /** Invented names, which does not matter to the solver as long as the chat line and the stand agree. */
    private static final String[] NAMES = {"Aldous", "Berta", "Cadmus"};

    /**
     * One line from {@code WeirdosSolverFeature}'s SOLUTIONS list and two from its WRONG list, verbatim since a line that
     * does not match exactly tells the solver nothing. The weirdo at the correct chest says the first.
     */
    private static final String SOLUTION = "My chest has the reward and I'm telling the truth!";
    private static final String[] WRONG = {
        "One of us is telling the truth!",
        "My chest doesn't have the reward. At least one of the others is telling the truth!",
    };

    private static final Map<BlockPos, Integer> CHESTS = new ConcurrentHashMap<>();
    private static volatile BlockPos[] chestPos = null;
    /** Stand to the weirdo it belongs to: his visible stand and the "CLICK" stand under his name. */
    private static final Map<UUID, Integer> STANDS = new ConcurrentHashMap<>();
    /** {weirdo, CLICK stand} in index order, for moving them. */
    private static final List<UUID[]> PAIRS = new CopyOnWriteArrayList<>();
    /** Weirdos (by index) that have said their line this round; a chest opens only once all three have. */
    private static final Set<Integer> SPOKEN = ConcurrentHashMap.newKeySet();

    private static volatile boolean complete = false;
    /** A wrong chest: it stays failed until an Architect's First Draft ({@link #restartFailed}). */
    private static volatile boolean failed = false;
    private static volatile int correctIndex = -1;

    /** He has walked in and been told what to do. */
    private static volatile boolean greeted = false;
    /** Ticks in a row the live map has named the room with its turn. */
    private static int settledTicks = 0;
    private static final int ROOM_SETTLE_TICKS = 3;

    private SimWeirdosPuzzle() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimWeirdosPuzzle.tick", SimWeirdosPuzzle::tick));
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            Integer index = CHESTS.get(hitResult.getBlockPos());
            if (index == null || complete || failed) return InteractionResult.PASS;
            Minecraft client = Minecraft.getInstance();
            // This event also fires server-side, so without isClientSide a click resolves twice.
            boolean guest = SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player)) {
                return InteractionResult.PASS;
            }
            String who = player.getGameProfile().name();
            // A co-op guest's chest is judged on the host's client thread, as the host's own click is.
            if (guest) client.execute(() -> onChestClick(client, index, who)); else onChestClick(client, index, who);
            return InteractionResult.SUCCESS;
        });
        // Talking is answered by the server from the interact packet, like Hypixel's NPCs: Fabric's client copy of this
        // callback only fires from a real right click, so Auto Three Weirdos' gameMode.interact never made anyone speak.
        // Both copies return SUCCESS (Fabric sends the packet), so the stand's own interaction never runs.
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            Integer who = entity == null ? null : STANDS.get(entity.getUUID());
            if (who == null) return InteractionResult.PASS;
            if (!level.isClientSide() && player instanceof ServerPlayer sp) {
                speak(sp, who, "talked to");
            }
            return InteractionResult.SUCCESS;
        });
        // A left click talks too: the client copy must PASS so the attack packet reaches the server, which returns FAIL to cancel the hit.
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            Integer who = entity == null ? null : STANDS.get(entity.getUUID());
            if (who == null || level.isClientSide()) return InteractionResult.PASS;
            if (player instanceof ServerPlayer sp) {
                speak(sp, who, "hit");
            }
            return InteractionResult.FAIL;
        });
    }

    /** Arms the captured room: its three chests move to {@link #SPOTS} and the weirdos stand before them. Server thread only. */
    public static boolean bindAt(ServerLevel level, SimRoomPuzzles.Placement p) {
        forget();
        // The room's own three go, or the puzzle would have six chests and three dead. Found off the room data: a world
        // scan could not tell them from secret chests.
        for (BlockPos old : SimRoomPuzzles.capturedBlocks(p, Blocks.CHEST)) {
            level.setBlockAndUpdate(old, Blocks.AIR.defaultBlockState());
        }
        BlockPos[] positions = new BlockPos[SPOTS.length];
        for (int i = 0; i < SPOTS.length; i++) {
            positions[i] = SimRoomPuzzles.capturedPos(p, SPOTS[i][0], SPOTS[i][1], SPOTS[i][2]);
            level.setBlockAndUpdate(positions[i], Blocks.CHEST.defaultBlockState());
            SimMimic.markPuzzleReward(positions[i]);
            CHESTS.put(positions[i], i);
        }
        chestPos = positions;
        newRound();
        SimRoomPuzzles.Anchor a = p.anchor();
        for (int i = 0; i < positions.length; i++) {
            placeNpc(level, i, standSpot(positions[i], a.clayX(), a.clayZ(), a.rotation()), positions[i]);
        }
        ModLog.get("killer560smod-roomsim").info("Sim three weirdos: {} stand(s) placed for {} NPC(s), correct chest is #{}",
                STANDS.size(), PAIRS.size(), correctIndex);
        return true;
    }

    /** Where a chest's weirdo stands: one database block of -x from it, the step {@code WeirdosSolverFeature.findChestPos} takes back. */
    private static BlockPos standSpot(BlockPos chest, int clayX, int clayZ, int rotation) {
        RoomEntry.Pos rel = RoomDatabase.toRelativeCoord(chest, clayX, clayZ, rotation);
        rel.x -= 1;
        BlockPos at = RoomDatabase.toRealCoord(rel, clayX, clayZ, rotation);
        return new BlockPos(at.getX(), chest.getY(), at.getZ());
    }

    /** One weirdo: a visible named stand facing away from its chest, and a "CLICK" stand under its name. */
    private static void placeNpc(ServerLevel level, int index, BlockPos spot, BlockPos chest) {
        double x = spot.getX() + 0.5;
        double y = spot.getY();
        double z = spot.getZ() + 0.5;
        int dx = spot.getX() - chest.getX();
        int dz = spot.getZ() - chest.getZ();
        float yaw = dx == 0 && dz == 0 ? 0f : (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        ArmorStand npc = stand(level, x, y, z, yaw, NAMES[index]);
        npc.setShowArms(true);
        // Hypixel's NPCs carry a second line reading CLICK under the name on its own stand, which Auto Three Weirdos looks for.
        ArmorStand click = stand(level, x, y - 0.3, z, yaw, "CLICK");
        click.setInvisible(true);
        click.setNoBasePlate(true);
        for (ArmorStand s : new ArmorStand[]{npc, click}) {
            if (level.addFreshEntity(s)) {
                STANDS.put(s.getUUID(), index);
            }
        }
        PAIRS.add(new UUID[]{npc.getUUID(), click.getUUID()});
    }

    private static ArmorStand stand(ServerLevel level, double x, double y, double z, float yaw, String name) {
        ArmorStand s = new ArmorStand(level, x, y, z);
        s.snapTo(x, y, z, yaw, 0f);
        s.setNoGravity(true);
        McEntities.setInvulnerable(s, true);
        s.setCustomName(Component.literal(name));
        s.setCustomNameVisible(true);
        return s;
    }

    /** A new truthful weirdo; all three have to be talked to again, and the last round's highlights go. */
    private static void newRound() {
        correctIndex = ThreadLocalRandom.current().nextInt(SPOTS.length);
        SPOKEN.clear();
        greeted = false;
        Minecraft.getInstance().execute(SimHost.solvers::weirdosNewRound);
    }

    /**
     * A weirdo's line, in the server's own {@code [NPC] Name: line} shape: a SOLUTION line at the correct chest and WRONG
     * lines at the other two. A system message, which reaches his chat the way Hypixel's NPC lines do.
     */
    private static void speak(ServerPlayer player, int index, String how) {
        if (correctIndex < 0 || complete) {
            ModLog.get("killer560smod-roomsim").info("Sim three weirdos: {} {} - not speaking (round {}, complete {})", how,
                    NAMES[index], correctIndex, complete);
            return;
        }
        String line = index == correctIndex ? SOLUTION : WRONG[index > correctIndex ? index - 1 : index];
        SPOKEN.add(index);
        player.sendSystemMessage(Component.literal("[NPC] " + NAMES[index] + ": " + line));
        ModLog.get("killer560smod-roomsim").info("Sim three weirdos: {} {} - said its line", how, NAMES[index]);
    }

    /** Once he is in the room and the live map has named it with its turn: the stands are checked against that turn, and he is told what to do. */
    private static void tick(Minecraft client) {
        if (greeted || chestPos == null || !SimState.canAct(client)) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        int[] cr = current != null && ROOM.equalsIgnoreCase(current.name) ? DungeonModel.currentRoomClayAndRotation() : null;
        if (cr == null) {
            settledTicks = 0;
            return;
        }
        if (++settledTicks < ROOM_SETTLE_TICKS) return;
        settledTicks = 0;
        greeted = true;
        alignStands(client, cr);
        ModChat.send("Sim", ModChat.dim("Three Weirdos - talk to each of them, then open the chest of whoever is telling the truth."));
    }

    /** Puts the weirdos where the solver's own live-map transform looks for them, should the bind have put them elsewhere. */
    private static void alignStands(Minecraft client, int[] cr) {
        BlockPos[] positions = chestPos;
        MinecraftServer server = client.getSingleplayerServer();
        if (positions == null || server == null) return;
        List<UUID[]> pairs = List.copyOf(PAIRS);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            int moved = 0;
            for (int i = 0; i < positions.length && i < pairs.size(); i++) {
                BlockPos spot = standSpot(positions[i], cr[0], cr[1], cr[2]);
                for (UUID id : pairs.get(i)) {
                    Entity e = level.getEntity(id);
                    if (e != null && !e.blockPosition().atY(spot.getY()).equals(spot)) {
                        e.snapTo(spot.getX() + 0.5, e.getY(), spot.getZ() + 0.5, e.getYRot(), 0f);
                        moved++;
                    }
                }
            }
            if (moved > 0) {
                ModLog.get("killer560smod-roomsim").warn("Sim three weirdos: {} stand(s) moved to where the solver's live-map"
                        + " transform puts them - the bind anchor and the published room disagree", moved);
            }
        });
    }

    private static void onChestClick(Minecraft client, int index, String who) {
        if (complete || failed || !SimState.canAct(client)) return;
        if (SPOKEN.size() < NAMES.length) {
            // Hypixel refuses a chest until all three weirdos have spoken: nothing opens and the puzzle is not failed.
            SimQuizPuzzle.raw(client, "[NPC] " + NAMES[index] + ": Talk to all of us first!");
            return;
        }
        if (index != correctIndex) {
            failed = true;
            SimPuzzles.reportFail(ROOM, ROOM);
            ModChat.send("Sim", ModChat.bad("Wrong answer - an Architect's First Draft restarts it."));
            return;
        }
        complete = true;
        MinecraftServer server = client.getSingleplayerServer();
        BlockPos[] positions = chestPos;
        if (server != null && positions != null) {
            server.execute(() -> server.overworld().setBlockAndUpdate(positions[index], Blocks.EMERALD_BLOCK.defaultBlockState()));
        }
        ModChat.send("Sim", ModChat.good("Correct!"));
    }

    /** Whether the right chest has been opened. */
    public static boolean isComplete() { return complete; }

    /** The weirdo at the correct chest, the NPC Hypixel's "wasn't fooled by" line names. */
    public static String correctName() { return NAMES[Math.max(0, correctIndex)]; }

    /** An Architect's First Draft on a failed room: the same three ask again. */
    static boolean restartFailed() {
        if (chestPos == null) return false;
        failed = false;
        newRound();
        return true;
    }

    /** Drops the bookkeeping WITHOUT touching the world, for a floor about to be rebuilt. */
    public static void forget() {
        BlockPos[] positions = chestPos;
        if (positions != null) {
            for (BlockPos pos : positions) {
                SimMimic.unmarkPuzzleReward(pos);
            }
        }
        chestPos = null;
        CHESTS.clear();
        STANDS.clear();
        PAIRS.clear();
        SPOKEN.clear();
        complete = false;
        failed = false;
        correctIndex = -1;
        greeted = false;
        settledTicks = 0;
    }

    /** {@link #forget}, with the chests and the weirdos taken out of the world. */
    public static void reset() {
        BlockPos[] positions = chestPos;
        List<UUID> stands = List.copyOf(STANDS.keySet());
        forget();
        Minecraft client = Minecraft.getInstance();
        MinecraftServer server = client.getSingleplayerServer();
        if (positions == null || server == null || !SimState.canAct(client)) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            for (BlockPos pos : positions) {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            }
            for (UUID id : stands) {
                Entity entity = level.getEntity(id);
                if (entity != null) {
                    entity.discard();
                }
            }
        });
    }
}
