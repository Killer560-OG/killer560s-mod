package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Three Weirdos solver. Each of the 3 NPCs says one line that identifies the rewarded chest (a "solution" line) or rules one out (a "wrong" line);
 * this matches the {@code [NPC] <name>: <message>} chat line against both lists and highlights the responsible NPC's chest. The chest position comes
 * from the NPC entity's own position plus a fixed one-relative-block offset, so no bundled per-room data is needed.
 */
public final class WeirdosSolverFeature {

    // Anchored to line start: ChatObserver also delivers this mod's own client-side lines. Name group non-greedy and bounded.
    private static final Pattern NPC_LINE = Pattern.compile("^\\[NPC] ([^:]{1,32}?): (.{1,200})$");

    // Punctuation is NOT fixed: Hypixel ends the same sentence with "." in one run and "!" in another, so every sentence end is "[.!]?" and every clause join "[.,!]?".
    // A SOLUTION is matched before a WRONG, so the looser ends cannot turn a solution line into a wrong one.
    private static final List<Pattern> SOLUTIONS = List.of(
            Pattern.compile("The reward is not in my chest[.!]?"),
            Pattern.compile("At least one of them is lying[.,!]? and the reward is not in .+'s chest[.!]?"),
            Pattern.compile("My chest doesn't have the reward[.,!]? We are all telling the truth[.!]?"),
            Pattern.compile("My chest has the reward and I'm telling the truth[.!]?"),
            Pattern.compile("The reward isn't in any of our chests[.!]?"),
            Pattern.compile("Both of them are telling the truth[.,!]? Also, .+ has the reward in their chest[.!]?")
    );

    private static final List<Pattern> WRONG = List.of(
            Pattern.compile("One of us is telling the truth[.!]?"),
            Pattern.compile("They are both telling the truth[.,!]? The reward isn't in .+'s chest[.!]?"),
            Pattern.compile("We are all telling the truth[.!]?"),
            Pattern.compile(".+ is telling the truth and the reward is in his chest[.!]?"),
            Pattern.compile("My chest doesn't have the reward[.,!]? At least one of the others is telling the truth[.!]?"),
            Pattern.compile("One of the others is lying[.!]?"),
            Pattern.compile("They are both telling the truth[.,!]? the reward is in .+'s chest[.!]?"),
            Pattern.compile("They are both lying[.,!]? the reward is in my chest[.!]?"),
            Pattern.compile("The reward is in my chest[.!]?"),
            Pattern.compile("The reward is not in my chest[.,!]? They are both lying[.!]?"),
            Pattern.compile(".+ is telling the truth[.!]?"),
            Pattern.compile("My chest has the reward[.!]?")
    );

    // [WeirdosSolver] diagnostics - logging only (chat-rate).
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzles");

    private static final Pattern TALK_FIRST = Pattern.compile("Talk to all of us first[.!]?");

    private static volatile BlockPos correctPos = null;
    private static final Set<BlockPos> wrongPositions = ConcurrentHashMap.newKeySet();
    /** Weirdos (color-stripped names) that have said their line in this room; Hypixel opens no chest before all three. */
    private static final Set<String> heardNpcs = ConcurrentHashMap.newKeySet();
    /** "Talk to all of us first!" lines heard in this room: each one is a chest click the server refused. */
    private static volatile int refusals = 0;

    private WeirdosSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a server line and re-add their own copy, which Fabric listeners never see.
        ChatObserver.subscribe(WeirdosSolverFeature::onMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("WeirdosSolverFeature", com.killer560.hub.util.FeatureBits.register("Weirdos Solver tick", () -> WeirdosSolverConfig.getInstance().isNeededRaw()), client -> {
            boolean inBoss = DungeonModel.isInBoss();
            // The room INSTANCE, like every other solver here (keyed on it, not the name: a floor can hold two rooms of the same name).
            com.killer560.hub.roomdatabase.RoomEntry room = DungeonModel.currentRoomEntry();
            if (room != lastRoomEntry) {
                if (hasState()) {
                    LOGGER.info("[WeirdosSolver] room changed to {}: dropping answer {} wrong={} heard={} refusals={}",
                            room == null ? "no known room" : room.name,
                            correctPos == null ? "none" : correctPos.toShortString(), wrongPositions.size(),
                            heardNpcs.size(), refusals);
                }
                if (room != null && "Three Weirdos".equals(room.name)) {
                    int[] cr = DungeonModel.currentRoomClayAndRotation();
                    LOGGER.info("[WeirdosSolver] Three Weirdos entered: clay/rotation {}",
                            cr == null ? "not known yet" : cr[0] + "," + cr[1] + " rot " + cr[2]);
                } else if (lastRoomEntry != null && "Three Weirdos".equals(lastRoomEntry.name)) {
                    LOGGER.info("[WeirdosSolver] left Three Weirdos: now in {}", room == null ? "no known room" : room.name);
                }
                lastRoomEntry = room;
                reset();
            }
            if (!WeirdosSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || inBoss) {
                if (hasState()) {
                    LOGGER.info("[WeirdosSolver] solver idle: enabled={} inDungeon={} inBoss={} - answer cleared",
                            WeirdosSolverConfig.getInstance().isNeeded(), DungeonState.isInDungeon(), inBoss);
                }
                reset();
            }
        }));
        SolverEspRender.registerRender("Weirdos Solver", () -> WeirdosSolverConfig.getInstance().isEnabledRaw(), WeirdosSolverFeature::onWorldRender);
    }

    /** The room the current answer belongs to, so leaving it drops the answer. */
    private static com.killer560.hub.roomdatabase.RoomEntry lastRoomEntry;

    private static void onMessage(Component message) {
        if (!WeirdosSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) return;
        // Same room gate the render uses: an "[NPC] ..." line heard anywhere else must not mark chests here.
        com.killer560.hub.roomdatabase.RoomEntry room = DungeonModel.currentRoomEntry();
        if (room == null || !"Three Weirdos".equals(room.name)) {
            // Logging only: say so when a weirdo-shaped line is dropped because the map does not put him in the room.
            String p = ChatFormatting.stripFormatting(message.getString());
            var m = NPC_LINE.matcher((p != null ? p : message.getString()).trim());
            if (m.matches()) {
                String d = m.group(2);
                if (SOLUTIONS.stream().anyMatch(s -> s.matcher(d).matches())
                        || WRONG.stream().anyMatch(s -> s.matcher(d).matches())) {
                    LOGGER.info("[WeirdosSolver] weirdo line from \"{}\" ignored: the current room is {}, not Three Weirdos",
                            m.group(1), room == null ? "not known" : room.name);
                }
            }
            return;
        }
        String plain = ChatFormatting.stripFormatting(message.getString());
        String raw = (plain != null ? plain : message.getString()).trim();

        var matcher = NPC_LINE.matcher(raw);
        if (!matcher.matches()) return;
        String npc = matcher.group(1);
        String dialogue = matcher.group(2);

        // Hypixel's refusal when a chest is clicked before all three have spoken: nothing opens. Counted so the auto goes back to talking.
        if (TALK_FIRST.matcher(dialogue).matches()) {
            refusals++;
            LOGGER.info("[WeirdosSolver] \"{}\" refused the chest: \"{}\" ({} of 3 weirdos heard so far)", npc, dialogue,
                    heardNpcs.size());
            return;
        }
        if ("Mort".equals(stripName(npc))) {
            return; // the run's guide speaks into the room too; counted as a weirdo it hides a lost talk
        }
        if (heardNpcs.add(stripName(npc))) {
            LOGGER.info("[WeirdosSolver] heard \"{}\" ({} of 3 weirdos)", npc, heardNpcs.size());
        }

        boolean isSolution = SOLUTIONS.stream().anyMatch(p -> p.matcher(dialogue).matches());
        boolean isWrong = !isSolution && WRONG.stream().anyMatch(p -> p.matcher(dialogue).matches());
        if (!isSolution && !isWrong) {
            // Said out loud so a line Hypixel words differently from both lists is seen, not silently dropped.
            LOGGER.info("[WeirdosSolver] Line from \"{}\" matches neither list - not used: \"{}\"", npc, dialogue);
            deduceIfAllHeard();
            return;
        }

        BlockPos chestPos = findChestPos(npc);
        if (chestPos == null) return;
        if (isSolution) {
            boolean known = chestPos.equals(correctPos);
            correctPos = chestPos;
            wrongPositions.remove(chestPos);
            deducedLogged = false;
            LOGGER.info("[WeirdosSolver] Answer: \"{}\" said a solution line (\"{}\") - the reward is in {}'s chest at {}",
                    npc, dialogue, npc, chestPos.toShortString());
            if (!known) {
                chime(Minecraft.getInstance());
            }
        } else {
            if (!chestPos.equals(correctPos)) {
                wrongPositions.add(chestPos);
            } else {
                LOGGER.info("[WeirdosSolver] wrong line names the chest already marked correct at {} - kept as correct",
                        chestPos.toShortString());
            }
            LOGGER.info("[WeirdosSolver] Wrong: \"{}\" said \"{}\" - {}'s chest at {} is not it ({} wrong known)",
                    npc, dialogue, npc, chestPos.toShortString(), wrongPositions.size());
            deduceIfAllHeard();
        }
    }

    /** The third chest is inferred only after all three weirdos have been talked to, never earlier. */
    static boolean canDeduce(boolean hasCorrect, int wrong, int heard) {
        return !hasCorrect && wrong >= 2 && heard >= 3;
    }

    /** The auto has sent its talk to all three: two wrong chests settle the third before its own weirdo's line is back. */
    public static void deduceAllTalked() {
        if (canDeduce(correctPos != null, wrongPositions.size(), 3)) {
            deduceThirdChest();
        }
    }

    private static void deduceIfAllHeard() {
        if (canDeduce(correctPos != null, wrongPositions.size(), heardNpcs.size())) {
            deduceThirdChest();
        }
    }

    private static boolean deducedLogged = false;

    /**
     * Two weirdos ruled their own chests out and nobody has said a solution line yet: the reward is in the third weirdo's chest (the chest beside another
     * named stand in this room, via {@link #findChestPos}'s offset, not one of the two wrong ones). Only an answer when exactly one such chest exists.
     */
    private static void deduceThirdChest() {
        Minecraft client = Minecraft.getInstance();
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (client.level == null || cr == null) {
            LOGGER.info("[WeirdosSolver] cannot deduce the third chest: level={} clay/rotation known={}",
                    client.level != null, cr != null);
            return;
        }
        Set<BlockPos> candidates = new java.util.HashSet<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand)) continue;
            String name = stripName(entity.getName().getString());
            if (name.isBlank() || name.contains("CLICK")) continue;
            boolean near = false;
            for (BlockPos w : wrongPositions) {
                near |= entity.distanceToSqr(w.getX() + 0.5, w.getY() + 0.5, w.getZ() + 0.5) < 12 * 12;
            }
            if (!near) continue;
            BlockPos chest = chestPosFor(entity, cr);
            if (wrongPositions.contains(chest)) continue;
            if (client.level.getBlockState(chest).getBlock() instanceof net.minecraft.world.level.block.ChestBlock) {
                candidates.add(chest);
            }
        }
        if (candidates.size() == 1) {
            correctPos = candidates.iterator().next();
            LOGGER.info("[WeirdosSolver] Answer (deduced): two weirdos ruled their chests out and no solution line was"
                    + " heard - the reward is in the remaining chest at {}", correctPos.toShortString());
            chime(client);
        } else if (!deducedLogged) {
            deducedLogged = true;
            LOGGER.info("[WeirdosSolver] Two wrong chests known but {} candidate third chest(s) beside named stands - no"
                    + " answer deduced", candidates.size());
        }
    }

    /** Room-relative block of each weirdo's CLICK stand; its chest is one relative block over. */
    private static final int[][] STANDS = {{13, 24}, {15, 25}, {17, 24}};

    /** Where the three CLICK stands appear in this room, sent yet or not; empty outside it or once it is over. */
    public static List<AABB> standSpots() {
        int[] cr = DungeonModel.currentRoomClayAndRotation();
        if (cr == null || PuzzleOver.in("Three Weirdos")) {
            return List.of();
        }
        List<AABB> out = new ArrayList<>(3);
        for (int[] s : STANDS) {
            RoomEntry.Pos relative = new RoomEntry.Pos();
            relative.x = s[0];
            relative.y = 69 + com.killer560.hub.livemap.DungeonLayout.simYOffset();
            relative.z = s[1];
            BlockPos at = RoomDatabase.toRealCoord(relative, cr[0], cr[1], cr[2]);
            // The stand's box as Hypixel sends it: feet a quarter block under the floor level.
            out.add(new AABB(at.getX() + 0.25, at.getY() - 0.25, at.getZ() + 0.25,
                    at.getX() + 0.75, at.getY() + 1.725, at.getZ() + 0.75));
        }
        return out;
    }

    private static BlockPos findChestPos(String npcName) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return null;
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
        if (clayAndRotation == null) {
            // Said out loud: without the room's clay/rotation an NPC gets no chest.
            LOGGER.info("[WeirdosSolver] No chest for \"{}\" - the room's clay/rotation is not resolved yet"
                    + " (DungeonModel.currentRoomClayAndRotation() == null)", npcName);
            return null;
        }
        // npcName is color-stripped, so strip the raw entity name too.
        String wanted = stripName(npcName);
        Entity npc = null;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof ArmorStand && stripName(entity.getName().getString()).equals(wanted)) {
                npc = entity;
                break;
            }
        }
        if (npc == null) {
            StringBuilder nearby = new StringBuilder();
            int listed = 0;
            for (Entity entity : client.level.entitiesForRendering()) {
                if (entity instanceof ArmorStand && listed < 15 && client.player != null
                        && entity.distanceToSqr(client.player) < 32 * 32 && !stripName(entity.getName().getString()).isBlank()) {
                    nearby.append('"').append(stripName(entity.getName().getString())).append("\" ");
                    listed++;
                }
            }
            LOGGER.info("[WeirdosSolver] No ArmorStand named \"{}\" (color-stripped); nearby named stands: [{}]", wanted, nearby.toString().trim());
            return null;
        }
        // The whole offset is done in relative space (the "relative.x += 1" below); a raw real-space nudge first only cancels for one room orientation.
        return chestPosFor(npc, clayAndRotation);
    }

    /** The chest of the weirdo standing at {@code npc}: one relative block over, on the dungeon floor's height. */
    private static BlockPos chestPosFor(Entity npc, int[] clayAndRotation) {
        // 69 is Hypixel's dungeon floor; the sim shifts the whole map, so the literal moves with DungeonLayout.simYOffset() (zero on a real run).
        BlockPos npcBlockPos = new BlockPos((int) Math.floor(npc.getX()),
                69 + com.killer560.hub.livemap.DungeonLayout.simYOffset(), (int) Math.floor(npc.getZ()));
        RoomEntry.Pos relative = RoomDatabase.toRelativeCoord(
                npcBlockPos, clayAndRotation[0], clayAndRotation[1], clayAndRotation[2]);
        relative.x += 1;
        return RoomDatabase.toRealCoord(relative, clayAndRotation[0], clayAndRotation[1], clayAndRotation[2]);
    }

    /** The answer's sound: the solver's own, so silent while it only works for Auto Three Weirdos. */
    private static void chime(Minecraft client) {
        if (WeirdosSolverConfig.getInstance().isEnabled()) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, 1.0f));
        }
    }

    private static void onWorldRender(LevelRenderContext context) {
        WeirdosSolverConfig cfg = WeirdosSolverConfig.getInstance();
        if (!cfg.isEnabled() || !hasState()) return;
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || !"Three Weirdos".equals(current.name) || PuzzleOver.in("Three Weirdos")) return;
        if (correctPos != null) {
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WEIRDOS, 0, context, new AABB(correctPos), 0.2f, 1.0f, 0.3f, 2f);
        }
        if (cfg.isShowWrongChests()) {
            for (BlockPos pos : wrongPositions) {
                SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.WEIRDOS, 1, context, new AABB(pos), 1.0f, 0.2f, 0.2f, 2f);
            }
        }
    }

    private static String stripName(String name) {
        String stripped = ChatFormatting.stripFormatting(name);
        return (stripped != null ? stripped : name).trim();
    }

    public static BlockPos getCorrectChestPos() { return correctPos; }

    public static int getWrongChestCount() { return wrongPositions.size(); }

    public static boolean isRuledOut(BlockPos chest) { return wrongPositions.contains(chest); }

    /** How many different weirdos have said their line in this room (Hypixel opens no chest before all three). */
    public static int getHeardCount() { return heardNpcs.size(); }

    /** How many times a weirdo has said "Talk to all of us first!" in this room (a refused chest click each). */
    public static int getRefusalCount() { return refusals; }

    /** Forgets this room's answer so a fresh set of three lines can be read (the same {@link #reset}; for the dungeon sim's second round). */
    public static void clearForNewRound() {
        LOGGER.info("[WeirdosSolver] new round requested (sim): dropping answer {} wrong={} heard={} refusals={}",
                correctPos == null ? "none" : correctPos.toShortString(), wrongPositions.size(), heardNpcs.size(), refusals);
        reset();
    }

    /** Logging only: whether there is anything for a reset to drop. */
    private static boolean hasState() {
        return correctPos != null || !wrongPositions.isEmpty() || !heardNpcs.isEmpty() || refusals != 0;
    }

    private static void reset() {
        correctPos = null;
        wrongPositions.clear();
        heardNpcs.clear();
        refusals = 0;
        deducedLogged = false;
    }
}
