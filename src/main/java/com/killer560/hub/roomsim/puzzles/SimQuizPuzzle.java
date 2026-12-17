package com.killer560.hub.roomsim.puzzles;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.roomsim.SimRoomPuzzles;
import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Three-chest "which one is right" puzzles for the dungeon sim (Quiz and Three Weirdos), built at a given origin or armed
 * in a real captured room. The question and its correct answer come from the bundled {@code quiz-answers.json}, loaded
 * as {@code QuizSolverFeature#loadAnswers} does; the two wrong options are other questions' real answers (the file stores
 * only correct ones). The real Three Weirdos is a dialogue puzzle not encoded in the bundled data and is not reproduced.
 * Gated on {@link SimState#canAct}; block and entity changes run on the server thread.
 */
public final class SimQuizPuzzle {

    private static final Map<String, List<String>> ANSWERS = loadAnswers();
    /** Chests spaced 3 blocks apart along X at the given origin; not the real Quiz floor coordinates (see QuizSolverFeature). */
    private static final int[] OFFSET_X = {0, 3, 6};

    private static final Map<BlockPos, Integer> CELL_INDEX = new ConcurrentHashMap<>();
    private static volatile BlockPos[] chestPos = null;
    /** Written on the server thread, copied and cleared on the render thread; copy-on-write because an ArrayList could lose a label mid-copy. */
    private static final List<UUID> LABELS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static volatile boolean built = false;
    private static volatile boolean complete = false;
    /** A bound room answered wrong: it stays failed until an Architect's First Draft ({@link #restartFailed}). */
    private static volatile boolean failed = false;
    private static volatile int correctIndex = -1;

    /** {world position, answer index} for each of a bound room's twelve pillar buttons. Null when standalone. */
    private static volatile java.util.List<Object[]> quizButtons = null;

    /** Three Weirdos' three chests, capture-local: the capture's z 12, 14, 17 moved to 14, 16, 18 so the middle one lines up with the cauldron at z=16. */
    private static final int[][] WEIRDO_SPOTS = {{25, 69, 14}, {26, 69, 16}, {25, 69, 18}};

    /**
     * The NPC names the sim's three weirdos answer to: invented, which does not matter to the solver as long as the chat
     * line and the stand agree.
     */
    private static final String[] WEIRDO_NAMES = {"Aldous", "Berta", "Cadmus"};

    /**
     * One line from {@code WeirdosSolverFeature}'s SOLUTIONS list and two from its WRONG list, verbatim since a line that
     * does not match exactly tells the solver nothing. The weirdo at the correct chest says the first.
     */
    private static final String WEIRDO_SOLUTION = "My chest has the reward and I'm telling the truth!";
    private static final String[] WEIRDO_WRONG = {
        "One of us is telling the truth!",
        "My chest doesn't have the reward. At least one of the others is telling the truth!",
    };

    /** Set while the bound room is Three Weirdos rather than the Quiz. */
    private static volatile boolean weirdosRoom = false;

    /**
     * The weirdos themselves: stand UUID -> which of the three it is. Both the visible NPC stand and the "CLICK" stand
     * under it are in here. They are real visible stands placed at arm time (a stand spawned in the same call as the chat
     * line has not reached the client when the solver looks for it); each speaks when talked to.
     */
    private static final Map<UUID, Integer> NPC_STANDS = new ConcurrentHashMap<>();


    /** When the question was announced. Kept for the chat line and for tests; nothing gates on it. */
    private static volatile long askedAtMs = 0L;


    private SimQuizPuzzle() {
    }

    /** Hooks the chest click. Call once from {@code ModBoot#onInitializeClient}, alongside the other {@code roomsim} {@code register()} calls. */
    public static void register() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.start("SimQuizPuzzle.tick", SimQuizPuzzle::tick));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.START_SERVER_TICK.register(server -> {
            oruoWalkIn(server);
            oruoStart(server);
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> oruoTick++);
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> {
            if (oruoRoom()) {
                // The bound Quiz room is answered on the server from the button press's own packet, once Oruo's
                // cooldown for that question has run. Both sides PASS so vanilla presses the button.
                Integer pressed = CELL_INDEX.get(hitResult.getBlockPos());
                if (pressed != null && !level.isClientSide()
                        && player instanceof net.minecraft.server.level.ServerPlayer sp) {
                    onOruoPress(sp, pressed);
                }
                return InteractionResult.PASS;
            }
            Minecraft client = Minecraft.getInstance();
            // level.isClientSide(): this event also fires server-side, so without it a click resolves twice.
            // A non-PASS result also stops the vanilla chest screen from opening.
            boolean guest = com.killer560.hub.roomsim.SimCoop.isGuestUse(player, level);
            if (!guest && (!level.isClientSide() || !SimState.canAct(client) || player != client.player)) {
                return InteractionResult.PASS;
            }
            Integer index = CELL_INDEX.get(hitResult.getBlockPos());
            if (index == null || !built || complete || failed) return InteractionResult.PASS;
            String who = player.getGameProfile().name();
            // A co-op guest's chest is judged on his client thread, as his own click is.
            if (guest) client.execute(() -> onChestClick(client, index, who)); else onChestClick(client, index, who);
            // A button must stay a button: SUCCESS suits a chest but cancels vanilla's press of the Quiz pillar
            // buttons, so observe the click and never consume it.
            return level.getBlockState(hitResult.getBlockPos())
                    .getBlock() instanceof net.minecraft.world.level.block.ButtonBlock
                    ? InteractionResult.PASS : InteractionResult.SUCCESS;
        });
        // Talking to a weirdo is answered by the server from the interact packet, like Hypixel's NPCs: Fabric's client copy
        // of this callback only fires from a real right click, so Auto Three Weirdos' gameMode.interact never made anyone
        // speak. The client copy returns SUCCESS (Fabric sends the packet); the server copy speaks and returns SUCCESS so
        // the stand's own interaction never runs.
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register(
                (player, level, hand, entity, hitResult) -> {
                    if (entity != null && ORUO_IDS.contains(entity.getUUID())) {
                        if (!level.isClientSide() && player instanceof net.minecraft.server.level.ServerPlayer sp) {
                            onOruoTalk(sp, "talked to");
                        }
                        return InteractionResult.SUCCESS;
                    }
                    Integer who = entity == null ? null : NPC_STANDS.get(entity.getUUID());
                    if (who == null) return InteractionResult.PASS;
                    if (!level.isClientSide() && player instanceof net.minecraft.server.level.ServerPlayer sp) {
                        speak(sp, who, "talked to");
                    }
                    return InteractionResult.SUCCESS;
                });
        // A left click talks too: the client copy must PASS so the attack packet reaches the server, which returns FAIL to cancel the hit.
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register(
                (player, level, hand, entity, hitResult) -> {
                    if (entity != null && ORUO_IDS.contains(entity.getUUID())) {
                        if (level.isClientSide()) return InteractionResult.PASS;
                        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
                            onOruoTalk(sp, "hit");
                        }
                        return InteractionResult.FAIL;
                    }
                    Integer who = entity == null ? null : NPC_STANDS.get(entity.getUUID());
                    if (who == null) return InteractionResult.PASS;
                    if (level.isClientSide()) return InteractionResult.PASS;
                    if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
                        speak(sp, who, "hit");
                    }
                    return InteractionResult.FAIL;
                });
    }

    /** Builds a fresh question: a random real one from {@code quiz-answers.json} with its answer and two borrowed distractors on three chests in random order. */
    public static void build(Minecraft client, BlockPos origin) {
        if (!SimState.canAct(client) || origin == null) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        reset();
        // reset() keeps the bind's own fields (it is also the mid-session "put it back" path), so a standalone arena
        // built after a bound room must say it is one, or it would place no chests.
        quizButtons = null;
        weirdosRoom = false;
        boundRoom = null;
        if (ANSWERS.isEmpty()) {
            ModChat.send("Sim", ModChat.bad("No quiz data bundled - quiz-answers.json did not load."));
            return;
        }
        BlockPos[] positions = new BlockPos[3];
        for (int i = 0; i < 3; i++) {
            positions[i] = origin.offset(OFFSET_X[i], 0, 0).immutable();
        }
        complete = false;
        // One question path shared with a bound room: newQuestion holds the question for tick() to announce in Oruo's own format.
        server.execute(() -> newQuestion(server.overworld(), positions, false, false));
    }

    /**
     * Arms this puzzle on a real captured Quiz or Three Weirdos room, at the room's own answer positions. Oruo and the
     * weirdos are armor stands and the answer spots plain floor, so this bind creates its furniture. Quiz: the three
     * spots are {@code QuizSolverFeature}'s room-relative {@code (20,70,6)}, {@code (15,70,9)}, {@code (10,70,6)}, with
     * chests one block above. Three Weirdos: the capture's own three chests are used, found off the room data by
     * {@link com.killer560.hub.roomsim.SimRoomPuzzles#capturedBlocks} because a world scan could not tell them from
     * secret chests. Server thread only; called from {@code SimBuilder}'s post-build block.
     *
     * @return whether the puzzle was armed
     */
    public static boolean bindAt(ServerLevel level, SimRoomPuzzles.Placement p) {
        boolean weirdos = "three weirdos".equalsIgnoreCase(p.room().name);
        BlockPos[] positions;
        if (weirdos) {
            // The chests move: the capture's cauldron is at (29,69,16) and its chests at z 12, 14, 17, so all three shift
            // the same two blocks (the middle one lands on z=16) rather than being re-spaced.
            List<BlockPos> captured = SimRoomPuzzles.capturedBlocks(p, Blocks.CHEST);
            positions = new BlockPos[WEIRDO_SPOTS.length];
            for (int i = 0; i < WEIRDO_SPOTS.length; i++) {
                positions[i] = SimRoomPuzzles.capturedPos(p,
                        WEIRDO_SPOTS[i][0], WEIRDO_SPOTS[i][1], WEIRDO_SPOTS[i][2]);
            }
            // The room's own three go, or the puzzle would have six chests and three dead.
            for (BlockPos old : captured) {
                boolean kept = false;
                for (BlockPos now : positions) {
                    kept |= now.equals(old);
                }
                if (!kept) {
                    level.setBlockAndUpdate(old, Blocks.AIR.defaultBlockState());
                }
            }
            for (BlockPos now : positions) {
                level.setBlockAndUpdate(now, Blocks.CHEST.defaultBlockState());
            }
        } else {
            int[][] spots = {{20, 70, 6}, {15, 70, 9}, {10, 70, 6}};
            List<int[]> rels = List.of(spots);
            // "Solid floor with standing room over it", not merely "solid": solid alone ties rotation 0 and 180 at 3 of 3
            // in this capture; the two air blocks separate them 3 to 1.
            SimRoomPuzzles.Anchor anchor = SimRoomPuzzles.bestAnchor(level, p, rels,
                    (lv, pos) -> !lv.getBlockState(pos).isAir()
                            && lv.getBlockState(pos.above()).isAir()
                            && lv.getBlockState(pos.above(2)).isAir(),
                    new int[]{0}, 3);
            if (anchor == null) return false;
            positions = new BlockPos[3];
            quizButtons = new java.util.ArrayList<>();
            for (int i = 0; i < 3; i++) {
                // One above the floor spot, which is the block the player stands on in the real room.
                positions[i] = anchor.world(spots[i]).above();
                // The pillar's four buttons: the three answer spots land on capture (11,70,25), (16,70,22), (21,70,25) and
                // all twelve stone buttons sit in rings of four around them, so a button is an answer spot stepped one
                // block along x or z; any of a pillar's four answers that pillar.
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    quizButtons.add(new Object[]{
                        anchor.world(spots[i][0] + d[0], spots[i][1], spots[i][2] + d[1]), i});
                }
            }
            oruoName = anchor.world(ORUO_NAME_REL);
            // The room's own footprint (a one-tile room), where walking in starts Oruo.
            BlockPos a = anchor.world(0, 70, 0);
            BlockPos b = anchor.world(30, 70, 30);
            oruoArea = new int[]{Math.min(a.getX(), b.getX()), Math.min(a.getZ(), b.getZ()),
                    Math.max(a.getX(), b.getX()), Math.max(a.getZ(), b.getZ())};
        }
        if (ANSWERS.isEmpty()) {
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim")
                    .warn("Sim quiz: quiz-answers.json did not load - nothing to ask");
            return false;
        }
        // Same in-memory clear reset() does, without its queued block writes aimed at the previous arena's positions.
        java.util.List<Object[]> buttons = quizButtons;
        BlockPos name = oruoName;
        int[] area = oruoArea;
        forget();
        quizButtons = buttons;
        boundRoom = p.room().name;
        weirdosRoom = weirdos;
        if (buttons != null) {
            for (Object[] b : buttons) {
                CELL_INDEX.put((BlockPos) b[0], (Integer) b[1]);
            }
        }
        if (!weirdos && buttons != null) {
            armOruo(level, positions, name, area);
            return true;
        }
        newQuestion(level, positions, false, true);
        if (weirdos) {
            spawnNpcs(level, positions, p.anchor());
        }
        return true;
    }

    /**
     * The three weirdos, standing where the solver looks for them: one database block of -x from each chest, the step
     * {@code WeirdosSolverFeature.findChestPos} takes back. {@link #spawnWeirdos} re-checks against the live map once
     * the player walks in and moves them if the two disagree.
     */
    private static void spawnNpcs(ServerLevel level, BlockPos[] chests, SimRoomPuzzles.Anchor a) {
        NPC_STANDS.clear();
        NPC_IDS.clear();
        for (int i = 0; i < 3 && i < chests.length; i++) {
            com.killer560.hub.roomdatabase.RoomEntry.Pos rel =
                    com.killer560.hub.roomdatabase.RoomDatabase.toRelativeCoord(
                            chests[i], a.clayX(), a.clayZ(), a.rotation());
            rel.x -= 1;
            BlockPos spot = com.killer560.hub.roomdatabase.RoomDatabase.toRealCoord(
                    rel, a.clayX(), a.clayZ(), a.rotation());
            spot = new BlockPos(spot.getX(), chests[i].getY(), spot.getZ());
            placeNpc(level, i, spot, chests[i]);
        }
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim three weirdos: {} stand(s) placed for {} NPC(s), correct chest is #{}",
                NPC_STANDS.size(), NPC_IDS.size(), correctIndex);
    }

    /** One weirdo: a visible named stand facing away from its chest, and a "CLICK" stand under its name. */
    private static void placeNpc(ServerLevel level, int index, BlockPos spot, BlockPos chest) {
        double x = spot.getX() + 0.5;
        double y = spot.getY();
        double z = spot.getZ() + 0.5;
        double dx = x - (chest.getX() + 0.5);
        double dz = z - (chest.getZ() + 0.5);
        float yaw = (dx == 0 && dz == 0) ? 0f : (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90f;
        ArmorStand npc = new ArmorStand(level, x, y, z);
        npc.snapTo(x, y, z, yaw, 0f);
        npc.setNoGravity(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(npc, true);
        npc.setShowArms(true);
        npc.setCustomName(Component.literal(WEIRDO_NAMES[index]));
        npc.setCustomNameVisible(true);
        if (level.addFreshEntity(npc)) {
            NPC_STANDS.put(npc.getUUID(), index);
            NPC_IDS.add(new UUID[]{npc.getUUID(), null});
        }
        // Hypixel's NPCs carry a second line reading CLICK under the name on its own stand, which Auto Three Weirdos looks for.
        ArmorStand click = new ArmorStand(level, x, y - 0.3, z);
        click.snapTo(x, y - 0.3, z, yaw, 0f);
        click.setInvisible(true);
        click.setNoGravity(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(click, true);
        click.setNoBasePlate(true);
        click.setCustomName(Component.literal("CLICK"));
        click.setCustomNameVisible(true);
        if (level.addFreshEntity(click)) {
            NPC_STANDS.put(click.getUUID(), index);
            if (!NPC_IDS.isEmpty() && NPC_IDS.get(NPC_IDS.size() - 1)[1] == null) {
                NPC_IDS.get(NPC_IDS.size() - 1)[1] = click.getUUID();
            } else {
                NPC_IDS.add(new UUID[]{null, click.getUUID()});
            }
        }
    }

    /** {npc stand, click stand} per weirdo, in index order, for moving and removing them. */
    private static final List<UUID[]> NPC_IDS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Weirdos (by index) that have said their line this round; a chest opens only once all three have. */
    private static final Set<Integer> WEIRDOS_SPOKEN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * A weirdo's line, in the server's own {@code [NPC] Name: line} shape, when talked to: a SOLUTION line at the correct
     * chest and WRONG lines at the other two.
     */
    private static void speak(net.minecraft.server.level.ServerPlayer player, int index, String how) {
        if (!weirdosRoom || correctIndex < 0 || complete) {
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                    "Sim three weirdos: {} {} - not speaking (weirdos room {}, round {}, complete {})", how,
                    WEIRDO_NAMES[Math.max(0, Math.min(index, WEIRDO_NAMES.length - 1))], weirdosRoom,
                    correctIndex, complete);
            return;
        }
        String line;
        if (index == correctIndex) {
            line = WEIRDO_SOLUTION;
        } else {
            int rank = 0;
            for (int i = 0; i < index; i++) {
                if (i != correctIndex) {
                    rank++;
                }
            }
            line = WEIRDO_WRONG[Math.min(rank, WEIRDO_WRONG.length - 1)];
        }
        WEIRDOS_SPOKEN.add(index);
        // A server system message, which reaches his chat the way Hypixel's NPC lines do.
        player.sendSystemMessage(Component.literal("[NPC] " + WEIRDO_NAMES[index] + ": " + line));
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info("Sim three weirdos: {} {} - said its line",
                how, WEIRDO_NAMES[index]);
    }

    /**
     * Picks a fresh question and puts it on these three chests. Server thread only.
     *
     * @param replaceLabels true when there are already labels floating over them to take away first
     * @param bound true for a captured room, false for a standalone arena (decides whether a wrong answer asks a new
     *              question or tears the arena down)
     */
    private static void newQuestion(ServerLevel level, BlockPos[] positions, boolean replaceLabels,
                                    boolean bound) {
        if (ANSWERS.isEmpty()) return;
        if (replaceLabels) {
            for (UUID id : List.copyOf(LABELS)) {
                Entity entity = level.getEntity(id);
                if (entity != null) {
                    entity.discard();
                }
            }
            LABELS.clear();
            CELL_INDEX.clear();
        }
        List<String> questions = new ArrayList<>(ANSWERS.keySet());
        String question = pickQuestion(questions);
        List<String> correctAnswers = ANSWERS.get(question);
        String correct = correctAnswers.get(ThreadLocalRandom.current().nextInt(correctAnswers.size()));
        String[] text = new String[3];
        int correctSlot = ThreadLocalRandom.current().nextInt(3);
        text[correctSlot] = correct;
        List<String> wrongPool = distractorPool(question, correctAnswers, questions);
        int wrongTaken = 0;
        for (int i = 0; i < 3 && wrongTaken < wrongPool.size(); i++) {
            if (i == correctSlot) continue;
            text[i] = wrongPool.get(wrongTaken++);
        }
        for (int i = 0; i < 3; i++) {
            if (text[i] == null) {
                text[i] = "(no other answer available)";
            }
        }
        correctIndex = correctSlot;
        WEIRDOS_SPOKEN.clear();
        chestPos = positions;
        boundPositions = bound ? positions : null;
        for (int i = 0; i < 3; i++) {
            CELL_INDEX.put(positions[i], i);
        }
        // The pillar buttons go back in: the replaceLabels branch clears CELL_INDEX wholesale and in a bound Quiz room
        // the buttons are the only way to answer.
        java.util.List<Object[]> buttons = quizButtons;
        if (buttons != null) {
            for (Object[] b : buttons) {
                CELL_INDEX.put((BlockPos) b[0], (Integer) b[1]);
            }
        }
        built = true;
        // Chests exist for Three Weirdos and the standalone arena; they are not secrets.
        if (weirdosRoom || quizButtons == null) {
            for (BlockPos pos : positions) {
                com.killer560.hub.roomsim.SimMimic.markPuzzleReward(pos);
            }
        }
        char[] letters = {'ⓐ', 'ⓑ', 'ⓒ'};
        for (int i = 0; i < 3; i++) {
            // No chest in a bound Quiz room (the pillar's buttons are the answer); a standalone arena has no pillars,
            // and Three Weirdos' chests are the puzzle there.
            if (quizButtons == null && !weirdosRoom) {
                level.setBlockAndUpdate(positions[i], Blocks.CHEST.defaultBlockState());
            }
            if (weirdosRoom) {
                // Weirdos are not spawned here, see sayWeirdos: their position needs the live map's clay and rotation.
                continue;
            }
            LABELS.add(spawnLabel(level, positions[i], letters[i] + " " + text[i]));
        }
        // One string per line: Oruo sends the options as separate chat lines and the solver matches each whole.
        String[] lines = new String[3];
        for (int i = 0; i < 3; i++) {
            lines[i] = letters[i] + " " + text[i];
        }
        // Held until the player walks in: a bound room arms minutes before he reaches it, so announcing now is too early.
        pendingQuestion = question;
        pendingOptions = lines;
        announced = false;
        if (weirdosRoom) {
            // A new round asks the same three again with a new answer, so the last round's highlights go.
            Minecraft.getInstance().execute(
                    com.killer560.hub.dungeon.SimHost.solvers::weirdosNewRound);
        }
    }

    /** The question and its lettered options, waiting for him to enter the room. Null once announced. */
    private static volatile String pendingQuestion = null;
    private static volatile String[] pendingOptions = null;
    private static volatile boolean announced = false;

    /** How close counts as being in the room. A quiz room is one tile, so this comfortably covers it. */
    private static final double ANNOUNCE_RANGE_SQR = 22.0 * 22.0;

    /** How many consecutive ticks the live map must already have agreed on the room before the question goes out; see {@link #tick}. */
    private static final int ROOM_SETTLE_TICKS = 3;

    /** Consecutive ticks the live map has reported the bound room with a resolved rotation. */
    private static int settledTicks = 0;

    /** Ticks spent in announce range with the live map unable to name the room. See {@link #tick}. */
    private static int unmappedTicks = 0;

    /** How long to wait for the live map before announcing anyway. Three seconds. */
    private static final int MAP_GRACE_TICKS = 60;

    /**
     * Announces the held question once the player is in the room AND the solvers have settled on it. Both solvers reset
     * on a room change, so a question sent while he is still in the corridor (the range is 22 blocks) is wiped as he
     * steps through the door. The gate is the live map naming the bound room with a resolved rotation (also needed by
     * {@link #spawnWeirdos}) for {@link #ROOM_SETTLE_TICKS} ticks running; a standalone arena has no room on any map and
     * uses distance alone, as does a bound room the map cannot resolve after {@link #MAP_GRACE_TICKS}, with a log line.
     */
    private static void tick(Minecraft client) {
        if (announced || pendingQuestion == null || !SimState.canAct(client)) return;
        BlockPos[] positions = chestPos;
        if (positions == null || positions.length == 0 || positions[0] == null) return;
        boolean hostNear = client.player.blockPosition().distSqr(positions[0]) <= ANNOUNCE_RANGE_SQR;
        // A co-op guest walking in alone is asked too: the lines are broadcast and his client's solver reads them.
        boolean guestNear = false;
        for (com.killer560.hub.roomsim.SimCoop.Spot g : com.killer560.hub.roomsim.SimCoop.guestSpots()) {
            guestNear |= positions[0].distToCenterSqr(g.x(), g.y(), g.z()) <= ANNOUNCE_RANGE_SQR;
        }
        if (!hostNear && !(guestNear && ++settledTicks >= ROOM_SETTLE_TICKS)) {
            if (!guestNear) settledTicks = 0;
            unmappedTicks = 0;
            return;
        }
        String room = hostNear ? boundRoom : null;
        if (room != null) {
            com.killer560.hub.roomdatabase.RoomEntry current =
                    com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
            boolean onIt = current != null && room.equalsIgnoreCase(current.name)
                    && com.killer560.hub.dungeon.DungeonModel.currentRoomClayAndRotation() != null;
            if (onIt) {
                unmappedTicks = 0;
                if (++settledTicks < ROOM_SETTLE_TICKS) return;
            } else if (++unmappedTicks < MAP_GRACE_TICKS) {
                settledTicks = 0;
                return;
            } else {
                com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn(
                        "Sim quiz: in range of {} for {} ticks and the live map still cannot name the room with"
                                + " a rotation (it says {}) - asking the question anyway, but its solver will"
                                + " have nothing to measure against",
                        room, unmappedTicks, current == null ? "nothing" : current.name);
            }
        }
        announced = true;
        settledTicks = 0;
        unmappedTicks = 0;
        askedAtMs = System.currentTimeMillis();
        if (weirdosRoom) {
            // No clearForNewRound here: newQuestion does it, and clearing at walk-in could drop a line he had already heard.
            sayWeirdos(client);
            return;
        }
        // Hypixel announces the previous question as answered before the next, the sim does not, so its correct flag comes off by hand.
        com.killer560.hub.dungeon.SimHost.solvers.quizNewQuestion();
        // The server's own wording so QuizSolverFeature can read it: the options go out one per line, raw, as Oruo sends them.
        ModChat.send("Sim", ModChat.text(pendingQuestion));
        // Hypixel sends the question as a centered line with nothing in front, and the solver is anchored to that.
        raw(client, "           " + pendingQuestion);
        String[] lines = pendingOptions;
        // Question first, then the options: the solver only marks an option correct when it already knows the question's answers.
        for (String option : lines == null ? new String[0] : lines) {
            raw(client, option);
        }
    }

    /**
     * The three weirdos speak in the server's own format and the solver listens: the one at the correct chest says a
     * SOLUTION line, the other two WRONG lines. Sent raw because a "[feature] " prefix would break the solver's {@code ^\[NPC] }.
     */
    private static void sayWeirdos(Minecraft client) {
        spawnWeirdos(client);
        // They no longer all speak at once from here: each speaks when talked to (sending from here raced the stands to the client).
        ModChat.send("Sim", ModChat.dim("Three Weirdos - talk to each of them, then open the chest of whoever"
                + " is telling the truth."));
    }

    /** A line with no mod prefix, so an anchored solver pattern matches it; it still goes through ChatObserver. */
    private static void raw(Minecraft client, String line) {
        MinecraftServer server = client.getSingleplayerServer();
        if (server != null && !com.killer560.hub.roomsim.SimCoop.guestSpots().isEmpty()) {
            // Co-op: every player hears it from the server, as on Hypixel. Alone: the player's own copy.
            server.execute(() -> com.killer560.hub.roomsim.SimCoop.broadcast(server, Component.literal(line)));
        } else if (client.player != null) {
            client.player.sendSystemMessage(Component.literal(line));
        }
    }

    /**
     * Puts the three weirdos where the SOLVER will look for them, by inverting {@code WeirdosSolverFeature}'s own
     * calculation with the same {@code currentRoomClayAndRotation}: chest to relative space, one back in x, and out again,
     * so its {@code relative.x += 1} lands on the chest. That needs the live map, hence when the player walks in. The y
     * is 69 plus the sim's floor shift, the literal the solver uses for an NPC.
     */
    private static void spawnWeirdos(Minecraft client) {
        BlockPos[] positions = boundPositions;
        MinecraftServer server = client.getSingleplayerServer();
        int[] cr = com.killer560.hub.dungeon.DungeonModel.currentRoomClayAndRotation();
        if (positions == null || server == null || cr == null) return;
        int y = 69 + com.killer560.hub.livemap.DungeonLayout.simYOffset();
        BlockPos[] spots = new BlockPos[3];
        for (int i = 0; i < 3 && i < positions.length; i++) {
            com.killer560.hub.roomdatabase.RoomEntry.Pos rel =
                    com.killer560.hub.roomdatabase.RoomDatabase.toRelativeCoord(
                            new BlockPos(positions[i].getX(), y, positions[i].getZ()), cr[0], cr[1], cr[2]);
            rel.x -= 1;
            spots[i] = com.killer560.hub.roomdatabase.RoomDatabase.toRealCoord(rel, cr[0], cr[1], cr[2]);
        }
        List<UUID[]> ids = List.copyOf(NPC_IDS);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            int moved = 0;
            for (int i = 0; i < 3 && i < ids.size(); i++) {
                if (spots[i] == null) continue;
                double x = spots[i].getX() + 0.5;
                double z = spots[i].getZ() + 0.5;
                double feet = positions[i].getY();
                UUID[] pair = ids.get(i);
                Entity npc = pair[0] == null ? null : level.getEntity(pair[0]);
                if (npc != null && (Math.abs(npc.getX() - x) > 1.0e-3 || Math.abs(npc.getZ() - z) > 1.0e-3)) {
                    npc.snapTo(x, feet, z, npc.getYRot(), 0f);
                    moved++;
                }
                Entity click = pair[1] == null ? null : level.getEntity(pair[1]);
                if (click != null) {
                    click.snapTo(x, feet - 0.3, z, click.getYRot(), 0f);
                }
            }
            if (moved > 0) {
                com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn(
                        "Sim three weirdos: {} NPC(s) moved to where the solver's live-map transform puts them -"
                                + " the bind anchor and the published room disagree", moved);
            }
        });
    }

    /**
     * A question {@code QuizSolverFeature} will resolve to the right answer list. That solver takes the first key in
     * {@code quiz-answers.json} the chat line contains, so a question whose text contains another's would be given the
     * shorter one's answers; the sim picks only ones that resolve. Falls back to a random pick, so it never fails to return.
     */
    private static String pickQuestion(List<String> allQuestions) {
        List<String> candidates = new ArrayList<>(allQuestions);
        java.util.Collections.shuffle(candidates, ThreadLocalRandom.current());
        for (String q : candidates) {
            if (solverResolves(q)) return q;
        }
        return allQuestions.get(ThreadLocalRandom.current().nextInt(allQuestions.size()));
    }

    /** Whether the solver's first-contained-key scan over {@code ANSWERS} lands on this question itself (written as that scan so the two cannot drift). */
    private static boolean solverResolves(String question) {
        for (String key : ANSWERS.keySet()) {
            if (question.contains(key)) return key.equals(question);
        }
        return false;
    }

    /**
     * Two other real questions' correct answers to use as distractors, excluding any the solver would mistake for the
     * right one: its option test is {@code endsWith} against the WHOLE answer list ("Bonzo" vs "Super Bonzo").
     */
    private static List<String> distractorPool(String question, List<String> correctAnswers,
                                               List<String> allQuestions) {
        List<String> candidates = new ArrayList<>(allQuestions);
        candidates.remove(question);
        java.util.Collections.shuffle(candidates, ThreadLocalRandom.current());
        Set<String> seen = new HashSet<>();
        List<String> picked = new ArrayList<>(2);
        for (String q : candidates) {
            if (picked.size() >= 2) break;
            List<String> answers = ANSWERS.get(q);
            if (answers == null || answers.isEmpty()) continue;
            String answer = answers.get(0);
            boolean shadows = false;
            for (String right : correctAnswers) {
                shadows |= answer.endsWith(right) || right.endsWith(answer);
            }
            if (!shadows && seen.add(answer)) {
                picked.add(answer);
            }
        }
        return picked;
    }

    /** Whether the correct chest has been opened; false again after a wrong click resets the board. */
    public static boolean isComplete() { return complete; }

    /** Solved, and the room this class is bound to is Three Weirdos - for tests that must not mistake a Quiz. */
    public static boolean isWeirdosComplete() { return complete && weirdosRoom; }

    /** The weirdo at the correct chest, the NPC Hypixel's "wasn't fooled by" line names. */
    public static String correctWeirdoName() { return WEIRDO_NAMES[Math.max(0, Math.min(correctIndex, WEIRDO_NAMES.length - 1))]; }

    /** Solved, and the room this class is bound to is the Quiz (or a standalone arena). */
    public static boolean isQuizComplete() { return complete && !weirdosRoom; }

    /** Non-null while this puzzle is bound to a real captured room rather than a standalone arena. */
    private static volatile BlockPos[] boundPositions = null;

    /** The bound room's own name, "Quiz" or "Three Weirdos": the chat label and the map's red square are about the room. */
    private static volatile String boundRoom = null;

    /** Drops this puzzle's bookkeeping WITHOUT touching the world, for a floor about to be rebuilt (held positions are absolute). */
    private static void unmarkChests() {
        BlockPos[] positions = chestPos;
        if (positions != null) {
            for (BlockPos pos : positions) {
                com.killer560.hub.roomsim.SimMimic.unmarkPuzzleReward(pos);
            }
        }
    }

    public static void forget() {
        unmarkChests();
        forgetOruo();
        ORUO_IDS.clear();
        pendingQuestion = null;
        pendingOptions = null;
        announced = false;
        settledTicks = 0;
        unmappedTicks = 0;
        askedAtMs = 0L;
        quizButtons = null;
        boundPositions = null;
        boundRoom = null;
        weirdosRoom = false;
        chestPos = null;
        CELL_INDEX.clear();
        LABELS.clear();
        NPC_STANDS.clear();
        NPC_IDS.clear();
        built = false;
        complete = false;
        failed = false;
        correctIndex = -1;
    }

    public static void reset() {
        unmarkChests();
        BlockPos[] positions = chestPos;
        List<UUID> labels = new ArrayList<>(LABELS);
        for (UUID[] pair : NPC_IDS) {
            for (UUID id : pair) {
                if (id != null) {
                    labels.add(id);
                }
            }
        }
        NPC_STANDS.clear();
        NPC_IDS.clear();
        labels.addAll(ORUO_IDS);
        ORUO_IDS.clear();
        forgetOruo();
        Minecraft client = Minecraft.getInstance();
        if ((positions != null || !labels.isEmpty()) && SimState.canAct(client)) {
            MinecraftServer server = client.getSingleplayerServer();
            if (server != null) {
                server.execute(() -> {
                    ServerLevel level = server.overworld();
                    if (positions != null) {
                        for (BlockPos pos : positions) {
                            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                        }
                    }
                    for (UUID id : labels) {
                        Entity entity = level.getEntity(id);
                        if (entity != null) {
                            entity.discard();
                        }
                    }
                });
            }
        }
        chestPos = null;
        boundPositions = null;
        CELL_INDEX.clear();
        LABELS.clear();
        built = false;
        complete = false;
        failed = false;
        correctIndex = -1;
    }

    private static void onChestClick(Minecraft client, int index, String who) {
        if (complete || failed || !SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (weirdosRoom && WEIRDOS_SPOKEN.size() < 3) {
            // Hypixel refuses a chest until all three weirdos have spoken: nothing opens and the puzzle is not failed.
            raw(client, "[NPC] " + WEIRDO_NAMES[Math.max(0, Math.min(index, WEIRDO_NAMES.length - 1))]
                    + ": Talk to all of us first!");
            return;
        }
        // No answer delay for the standalone arena and Three Weirdos: the bound Quiz room is answered through Oruo's
        // cooldowns on the server (onOruoPress). An answer counts the moment the question is up; this is a drill.
        if (index == correctIndex) {
            complete = true;
            if (server != null && quizButtons == null) {
                // Standalone only: in a bound room that position is the pillar top and nothing would put it back.
                BlockPos pos = chestPos[index];
                server.execute(() -> server.overworld().setBlockAndUpdate(pos, Blocks.EMERALD_BLOCK.defaultBlockState()));
            }
            ModChat.send("Sim", ModChat.good("Correct!"));
            if (!weirdosRoom) {
                // Oruo's line for the last answer, as Hypixel sends it the moment the answer counts; Auto Quiz ends its run on it.
                raw(client, "[STATUE] Oruo the Omniscient: " + who + " answered the final question correctly!");
            }
        } else {
            // Wrong chest: fail like the real puzzle, with the room's own name (this class runs two rooms), which also turns it red on the map.
            SimPuzzles.reportFail(boundRoom == null ? "Quiz" : boundRoom, boundRoom);
            if (boundPositions != null && server != null) {
                // Bound to a real room: failed until a draft, as on Hypixel (reset() would delete the room's own chests).
                failed = true;
                ModChat.send("Sim", ModChat.bad("Wrong answer - an Architect's First Draft restarts it."));
            } else {
                ModChat.send("Sim", ModChat.bad("Wrong answer - resetting. Build again to retry."));
                reset();
            }
        }
    }

    /** An invisible, no-gravity armor stand carrying the option's letter and text as its name, floating just above the chest so it does not block the click raycast. */
    private static UUID spawnLabel(ServerLevel level, BlockPos chestPos, String text) {
        // One height for every label: an ArmorStand renders its name about 2.3 blocks above its position, so -0.7 puts
        // the text just above head height. The stand ends up inside the floor, which is fine (invisible, no collision).
        double lift = -0.7;
        ArmorStand stand = new ArmorStand(level, chestPos.getX() + 0.5, chestPos.getY() + lift, chestPos.getZ() + 0.5);
        stand.setInvisible(true);
        stand.setNoGravity(true);
        stand.setNoBasePlate(true);
        com.killer560.hub.compat.McEntities.setInvulnerable(stand, true);
        stand.setCustomName(Component.literal(text));
        stand.setCustomNameVisible(true);
        level.addFreshEntity(stand);
        return stand.getUUID();
    }

    // ---- Oruo (the bound Quiz room) ----
    //
    // Hypixel's order, with the two locks (220 and 100 server ticks): walking in starts the INTRO; "Though I sit..." (+2 s);
    // "Prove your knowledge..." (+4 s); "Answer incorrectly..." (+6 s); Question #1 (+8 s), answerable 220 ticks after the
    // INTRO. Then "NAME answered Question #1 correctly!"; "2 questions left..." (+2 s); Question #2 (+2 s after it),
    // answerable 100 ticks after "2 questions left"; the same for #3 with "One more question!"; then "NAME answered the
    // final question correctly!" and "I bestow upon you..." (+1 s). A press before the lock ends does nothing. After the
    // last answer a talk gets "You have already shown your vast knowledge..." and a press "You've already proven enough
    // to me!...".
    //
    // Walking in starts it, no click on Oruo: the trigger is a player's feet inside the room's one-tile footprint,
    // checked every server tick while Oruo is idle. After a wrong answer it takes leaving the room and walking in again.
    // Oruo's name stand is in front of the statue (relative 15, 71, 16), an estimate.

    /** Oruo's name stand, room-relative (see above). */
    private static final int[] ORUO_NAME_REL = {15, 71, 16};
    private static volatile BlockPos oruoName;
    /** The bound room's footprint {minX, minZ, maxX, maxZ}, where walking in starts Oruo; null when not armed. */
    private static volatile int[] oruoArea;
    /** Players standing in {@link #oruoArea} as of the last server tick: only a step in from outside starts him. */
    private static final java.util.Set<UUID> ORUO_INSIDE = ConcurrentHashMap.newKeySet();
    private static final List<UUID> ORUO_IDS = new java.util.concurrent.CopyOnWriteArrayList<>();

    static final String ORUO = "[STATUE] Oruo the Omniscient: ";
    private static final String[] INTRO_LINES = {
        "I am Oruo the Omniscient. I have lived many lives. I have learned all there is to know.",
        "Though I sit stationary in this prison that is The Catacombs, my knowledge knows no bounds.",
        "Prove your knowledge by answering 3 questions and I shall reward you in ways that transcend time!",
        "Answer incorrectly, and your moment of ineptitude will live on for generations.",
    };
    /** Oruo's lines are 2 s apart (40 ticks). */
    public static final int LINE_GAP_TICKS = 40;
    /** The question comes 2 s after the line before it (intro + 8 s; "2 questions left" + 2 s). */
    public static final int ASK_GAP_TICKS = 40;
    /** The locks: from the intro, and from each "N questions left" line. */
    public static final int FIRST_LOCK_TICKS = 220;
    public static final int LATER_LOCK_TICKS = 100;

    /** IDLE (not talked to), RUNNING (started), DONE (all three answered). */
    private static volatile String oruoFlow = "IDLE";
    /** 1-3 while running. */
    private static volatile int oruoQuestion = 0;
    /** The question has been asked in chat and its options are up. */
    private static volatile boolean oruoAsked = false;
    /** The current question was answered and the next has not been announced yet. */
    private static volatile boolean oruoBetween = false;
    /** Server ticks counted at END_SERVER_TICK; a line sent at START or in a packet carries the current value. */
    private static volatile long oruoTick = 0L;
    /** {@link #oruoTick} from which the asked question takes an answer; -1 while none does. */
    private static volatile long oruoOpenAt = -1L;
    /** Scheduled lines: {due tick, Runnable}. Server thread only. */
    private static final List<Object[]> ORUO_PLAN = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile ServerLevel oruoLevel;
    private static final List<String> ORUO_ASKED = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static volatile int oruoRefused = 0;
    /** {question, tick accepted, tick it opened} for every answer that counted, this room. */
    private static final List<long[]> ORUO_ACCEPTED = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** True while this class runs a bound Quiz room (answered on the server through Oruo's locks). */
    private static boolean oruoRoom() { return built && boundRoom != null && !weirdosRoom && quizButtons != null; }

    private static void forgetOruo() {
        oruoFlow = "IDLE";
        oruoQuestion = 0;
        oruoAsked = false;
        oruoBetween = false;
        oruoOpenAt = -1L;
        ORUO_PLAN.clear();
        ORUO_ASKED.clear();
        ORUO_ACCEPTED.clear();
        oruoRefused = 0;
        oruoName = null;
        oruoArea = null;
        ORUO_INSIDE.clear();
    }

    /** Server thread, from {@link #bindAt}: Oruo's stand, the answer spots, the area that starts him, no question yet. */
    private static void armOruo(ServerLevel level, BlockPos[] positions, BlockPos name, int[] area) {
        chestPos = positions;
        boundPositions = positions;
        for (int i = 0; i < positions.length; i++) {
            CELL_INDEX.put(positions[i], i);
        }
        built = true;
        complete = false;
        correctIndex = -1;
        oruoLevel = level;
        oruoArea = area;
        ORUO_INSIDE.clear();
        forgetOruoFlowOnly();
        if (name != null) {
            ArmorStand stand = new ArmorStand(level, name.getX() + 0.5, name.getY(), name.getZ() + 0.5);
            stand.setNoGravity(true);
            com.killer560.hub.compat.McEntities.setInvulnerable(stand, true);
            stand.setCustomName(Component.literal("Oruo the Omniscient"));
            stand.setCustomNameVisible(true);
            if (level.addFreshEntity(stand)) {
                ORUO_IDS.add(stand.getUUID());
            }
        }
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim quiz: Oruo armed (name stand {}) - walking into x {}..{}, z {}..{} begins it",
                name == null ? "none" : name.toShortString(), area == null ? "?" : area[0], area == null ? "?" : area[2],
                area == null ? "?" : area[1], area == null ? "?" : area[3]);
    }

    /** START_SERVER_TICK: a player stepping into the room starts Oruo (see the section note). */
    private static void oruoWalkIn(MinecraftServer server) {
        int[] area = oruoArea;
        if (area == null || !oruoRoom()) {
            ORUO_INSIDE.clear();
            return;
        }
        for (net.minecraft.server.level.ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.level() != oruoLevel) continue;
            int x = net.minecraft.util.Mth.floor(sp.getX());
            int z = net.minecraft.util.Mth.floor(sp.getZ());
            boolean in = x >= area[0] && x <= area[2] && z >= area[1] && z <= area[3];
            if (!in) {
                ORUO_INSIDE.remove(sp.getUUID());
            } else if (ORUO_INSIDE.add(sp.getUUID()) && "IDLE".equals(oruoFlow)) {
                oruoBegin(sp);
            }
        }
    }

    private static void forgetOruoFlowOnly() {
        oruoFlow = "IDLE";
        oruoQuestion = 0;
        oruoAsked = false;
        oruoBetween = false;
        oruoOpenAt = -1L;
        ORUO_PLAN.clear();
        ORUO_ASKED.clear();
    }

    /** START_SERVER_TICK: the lines that are due go out, before this tick's ping (sent at END). */
    private static void oruoStart(MinecraftServer server) {
        if (ORUO_PLAN.isEmpty()) return;
        long now = oruoTick;
        for (Object[] e : List.copyOf(ORUO_PLAN)) {
            if ((Long) e[0] <= now) {
                ORUO_PLAN.remove(e);
                try {
                    ((Runnable) e[1]).run();
                } catch (RuntimeException ex) {
                    com.killer560.hub.util.ModLog.get("killer560smod-roomsim").warn("Sim quiz: a scheduled line threw", ex);
                }
            }
        }
    }

    private static void at(long tick, Runnable r) { ORUO_PLAN.add(new Object[]{tick, r}); }

    /** Oruo speaks: a server system message to every player, as Hypixel sends his lines to the whole dungeon. */
    private static void oruoSay(String text) {
        ServerLevel level = oruoLevel;
        if (level == null) return;
        for (net.minecraft.server.level.ServerPlayer sp : level.getServer().getPlayerList().getPlayers()) {
            sp.sendSystemMessage(Component.literal(ORUO + text));
        }
    }

    private static void sendRaw(Component c) {
        ServerLevel level = oruoLevel;
        if (level == null) return;
        for (net.minecraft.server.level.ServerPlayer sp : level.getServer().getPlayerList().getPlayers()) {
            sp.sendSystemMessage(c);
        }
    }

    /** Server thread: he talked to (or hit) Oruo. Only after the last answer does that get a line; walking in starts him. */
    private static void onOruoTalk(net.minecraft.server.level.ServerPlayer sp, String how) {
        var log = com.killer560.hub.util.ModLog.get("killer560smod-roomsim");
        if (!oruoRoom()) return;
        if ("DONE".equals(oruoFlow)) {
            oruoSay("You have already shown your vast knowledge of SkyBlock. Come back in another life to answer more"
                    + " questions!");
            return;
        }
        log.info("Sim quiz: {} Oruo ({}) - nothing (walking into the room is what starts him)", how,
                "IDLE".equals(oruoFlow) ? "not started" : "question " + oruoQuestion);
    }

    /** Server thread: {@code sp} stepped into the room while Oruo was idle - his intro, and the sequence after it. */
    private static void oruoBegin(net.minecraft.server.level.ServerPlayer sp) {
        var log = com.killer560.hub.util.ModLog.get("killer560smod-roomsim");
        long t0 = oruoTick;
        oruoFlow = "RUNNING";
        oruoQuestion = 1;
        oruoAsked = false;
        oruoBetween = false;
        oruoOpenAt = t0 + FIRST_LOCK_TICKS;
        ORUO_ASKED.clear();
        oruoSay(INTRO_LINES[0]);
        for (int i = 1; i < INTRO_LINES.length; i++) {
            String line = INTRO_LINES[i];
            at(t0 + (long) LINE_GAP_TICKS * i, () -> oruoSay(line));
        }
        at(t0 + (long) LINE_GAP_TICKS * (INTRO_LINES.length - 1) + ASK_GAP_TICKS, () -> oruoAsk(1));
        log.info("Sim quiz: {} walked into the Quiz at server tick {} ({}, {}, {}) - question 1 is asked at {} and"
                        + " answerable from {}", sp.getGameProfile().name(), t0,
                String.format(java.util.Locale.US, "%.1f", sp.getX()), String.format(java.util.Locale.US, "%.1f", sp.getY()),
                String.format(java.util.Locale.US, "%.1f", sp.getZ()),
                t0 + (long) LINE_GAP_TICKS * (INTRO_LINES.length - 1) + ASK_GAP_TICKS, oruoOpenAt);
    }

    /** Server thread: asks question {@code q} - Hypixel's block of lines, and the answer holograms over the pillars. */
    private static void oruoAsk(int q) {
        ServerLevel level = oruoLevel;
        BlockPos[] positions = boundPositions;
        if (level == null || positions == null || !"RUNNING".equals(oruoFlow) || oruoQuestion != q) return;
        List<String> pool = new ArrayList<>();
        for (String k : ANSWERS.keySet()) {
            if (!ORUO_ASKED.contains(k)) {
                pool.add(k);
            }
        }
        String question = pickQuestion(pool.isEmpty() ? new ArrayList<>(ANSWERS.keySet()) : pool);
        ORUO_ASKED.add(question);
        List<String> correctAnswers = ANSWERS.get(question);
        String correct = correctAnswers.get(ThreadLocalRandom.current().nextInt(correctAnswers.size()));
        int slot = testSlot >= 0 ? testSlot : ThreadLocalRandom.current().nextInt(3);
        String[] text = new String[3];
        text[slot] = correct;
        List<String> wrong = distractorPool(question, correctAnswers, new ArrayList<>(ANSWERS.keySet()));
        int w = 0;
        for (int i = 0; i < 3; i++) {
            if (text[i] == null) {
                text[i] = w < wrong.size() ? wrong.get(w++) : "(no other answer available)";
            }
        }
        correctIndex = slot;
        for (UUID id : List.copyOf(LABELS)) {
            Entity e = level.getEntity(id);
            if (e != null) {
                e.discard();
            }
        }
        LABELS.clear();
        char[] letters = {'ⓐ', 'ⓑ', 'ⓒ'};
        for (int i = 0; i < 3; i++) {
            LABELS.add(spawnLabel(level, positions[i], letters[i] + " " + text[i]));
        }
        // Hypixel's block, line by line: a blank line, the centered "Question #N", the centered question, a blank line,
        // the three options ("    §6 ⓐ §a<answer>"), a blank line.
        sendRaw(Component.literal(""));
        sendRaw(Component.literal("                                Question #" + q));
        sendRaw(Component.literal("           " + question));
        sendRaw(Component.literal(""));
        for (int i = 0; i < 3; i++) {
            sendRaw(Component.literal("    ").append(Component.literal(" " + letters[i] + " ")
                    .withStyle(net.minecraft.ChatFormatting.GOLD)).append(Component.literal(text[i])
                    .withStyle(net.minecraft.ChatFormatting.GREEN)));
        }
        sendRaw(Component.literal(""));
        oruoAsked = true;
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim quiz: question {} asked at server tick {} (answerable from {}): \"{}\", correct {}", q, oruoTick,
                oruoOpenAt, question, letters[slot]);
    }

    /** Server thread: a press on one of the pillar buttons. */
    private static void onOruoPress(net.minecraft.server.level.ServerPlayer sp, int index) {
        var log = com.killer560.hub.util.ModLog.get("killer560smod-roomsim");
        if ("DONE".equals(oruoFlow)) {
            oruoSay("You've already proven enough to me! No need to press more of my buttons!");
            return;
        }
        long now = oruoTick;
        if (!"RUNNING".equals(oruoFlow) || !oruoAsked || oruoBetween || oruoOpenAt < 0 || now < oruoOpenAt) {
            oruoRefused++;
            log.info("Sim quiz: press on answer {} at server tick {} refused - {}", index, now,
                    "IDLE".equals(oruoFlow) ? "Oruo has not begun" : oruoBetween ? "between questions"
                            : !oruoAsked ? "question " + oruoQuestion + " not asked yet"
                            : "question " + oruoQuestion + " opens at server tick " + oruoOpenAt);
            return;
        }
        int q = oruoQuestion;
        String name = sp.getGameProfile().name();
        if (index != correctIndex) {
            log.info("Sim quiz: wrong answer {} to question {} at server tick {}", index, q, now);
            // Hypixel's wrong-answer line.
            oruoSay(name + " chose the wrong answer! I shall never forget this moment of misrememberance.");
            SimPuzzles.reportFail(boundRoom == null ? "Quiz" : boundRoom, boundRoom);
            ModChat.send("Sim", ModChat.bad("Wrong answer - an Architect's First Draft restarts it."));
            forgetOruoFlowOnly();
            oruoFlow = "FAILED";
            failed = true;
            return;
        }
        ORUO_ACCEPTED.add(new long[]{q, now, oruoOpenAt});
        log.info("Sim quiz: question {} answered at server tick {} (open from {}, {} tick(s) after)", q, now, oruoOpenAt,
                now - oruoOpenAt);
        oruoBetween = true;
        oruoAsked = false;
        oruoOpenAt = -1L;
        if (q >= 3) {
            oruoSay(name + " answered the final question correctly!");
            oruoFlow = "DONE";
            complete = true;
            at(now + 20, () -> oruoSay("I bestow upon you all the power of a hundred years!"));
            return;
        }
        oruoSay(name + " answered Question #" + q + " correctly!");
        int next = q + 1;
        String lockLine = next == 2 ? "2 questions left... Then you will have proven your worth to me!" : "One more question!";
        at(now + LINE_GAP_TICKS, () -> {
            if (!"RUNNING".equals(oruoFlow) || oruoQuestion != q) return;
            oruoQuestion = next;
            oruoBetween = false;
            oruoOpenAt = oruoTick + LATER_LOCK_TICKS;
            oruoSay(lockLine);
            at(oruoTick + ASK_GAP_TICKS, () -> oruoAsk(next));
            log.info("Sim quiz: question {} announced at server tick {} (answerable from {})", next, oruoTick, oruoOpenAt);
        });
    }

    /**
     * An Architect's First Draft on a failed bound room: Oruo back to not started (a player in the room begins him at
     * once), or a new question on Three Weirdos' chests.
     *
     * @return false for a standalone arena (the caller resets it the old way)
     */
    static boolean restartFailed() {
        BlockPos[] positions = boundPositions;
        MinecraftServer server = Minecraft.getInstance().getSingleplayerServer();
        if (boundRoom == null || positions == null || server == null) return false;
        failed = false;
        askedAtMs = 0L;
        announced = false;
        server.execute(() -> {
            if (oruoRoom()) {
                forgetOruoFlowOnly();
                ORUO_INSIDE.clear();
            } else {
                newQuestion(server.overworld(), positions, true, true);
            }
        });
        return true;
    }

    /** Test hooks: where Oruo is ({@code IDLE}, {@code RUNNING}, {@code DONE}, {@code FAILED}), which question, and its lock. */
    public static String oruoFlow() { return oruoFlow; }

    public static int oruoQuestion() { return oruoQuestion; }

    public static long oruoServerTick() { return oruoTick; }

    public static long oruoOpenAt() { return oruoOpenAt; }

    /** Presses refused for coming before the lock ended (or before any question), this room. */
    public static int oruoRefused() { return oruoRefused; }

    /** {question, tick accepted, tick it opened} per answer that counted. */
    public static List<long[]> oruoAccepted() { return List.copyOf(ORUO_ACCEPTED); }

    /** Test hook: the pillar (0-2) Oruo's next questions put the right answer on; -1 = random. */
    public static volatile int testSlot = -1;

    /** Test hook, server thread: Oruo back to not started (as a wrong answer leaves him), with no fail reported. */
    public static void testRearm() {
        if (oruoRoom()) {
            forgetOruoFlowOnly();
        }
    }

    /** The bound room's footprint {minX, minZ, maxX, maxZ} that starts Oruo, for tests; null when not armed. */
    public static int[] oruoArea() {
        int[] a = oruoArea;
        return a == null ? null : a.clone();
    }

    private static Map<String, List<String>> loadAnswers() {
        try (InputStream stream = SimQuizPuzzle.class.getClassLoader()
                .getResourceAsStream("assets/killer560smod/puzzles/quiz-answers.json")) {
            if (stream == null) return Map.of();
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<Map<String, List<String>>>() {
                }.getType();
                Map<String, List<String>> parsed = new Gson().fromJson(reader, type);
                return parsed != null ? parsed : Map.of();
            }
        } catch (Exception e) {
            return Map.of();
        }
    }
}
