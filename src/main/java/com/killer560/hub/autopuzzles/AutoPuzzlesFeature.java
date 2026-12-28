package com.killer560.hub.autopuzzles;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.puzzlesolvers.QuizSolverConfig;
import com.killer560.hub.puzzlesolvers.QuizSolverFeature;
import com.killer560.hub.puzzlesolvers.WeirdosSolverFeature;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;


/**
 * Cheat-build-only "Auto Puzzles": Auto Quiz (Trivia) and Auto Three Weirdos. Pure consumers of the existing
 * visual solvers ({@link QuizSolverFeature}, {@link WeirdosSolverFeature}) - no detection of their own, so the
 * matching solver must be ON too.
 * <p>
 * Automation ({@code puzzlesolvers/impl/Quiz.kt} + {@code ThreeWeirdos.kt} "Auto"; the reference
 * 26.1.2 has no auto for either):
 * <ul>
 *   <li>Quiz: once the correct option is known (from chat and the room's pillars; the answer holograms are not waited
 *   for, 11-29), no-rotate interact the correct option's block (the solver's option pos, the same pos
 *   the reference clicks) when eye-to-center distance² &lt;= 36. The reference re-clicks every 500ms; this clicks ONCE per
 *   question, re-armed only by Oruo's "answered Question #" line / the solver clearing the answer.</li>
 *   <li>Three Weirdos ({@link AutoWeirdos}): once the solver has the correct chest and both wrong chests (the
 *   {@code wrongPositions.size == 2} gate - all 3 NPCs have spoken), open the chest. Once per room. Optional (default
 *   OFF) the reference "talk to NPCs": talk to each "CLICK" stand within entity reach, one a tick, moving into reach of the
 *   ones out of it.</li>
 * </ul>
 * The other puzzle autos (the reference ports) live in their own classes and are ticked from here: {@link AutoBlaze},
 * {@link AutoBeams}, {@link AutoIcePath}, {@link AutoBoulder}, {@link AutoWater}, {@link AutoTicTacToe},
 * {@link AutoTeleportMaze}, {@link AutoIceFill} (shared: {@link AutoPuzzleUtil}, {@link AutoReposition}, {@link AutoGuard}).
 * <p>
 * Safety: only in a dungeon, never in boss, only while the live map says the player is standing in that
 * exact puzzle room, never with a screen open or while sneaking (a sneak-click would place the held item).
 */
public final class AutoPuzzlesFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    static final String CHAT = "AutoPuzzles";

    private static final String QUIZ_ROOM = "Quiz";
    static final String WEIRDOS_ROOM = "Three Weirdos";

    // The reference Quiz: player.eyePosition.distanceToSqr(answerPos.vec3) > 36 -> skip.
    /** Measured block reach, squared - was 36.0 (6.0 blocks) to the center. */
    private static final double QUIZ_REACH_SQ = AutoPuzzleUtil.BLOCK_REACH_SQ;

    private static boolean quizActed = false;
    private static BlockPos quizPendingPos = null;
    private static long quizPendingSinceMs = 0L;
    private static boolean quizWaitLogged = false;
    private static boolean quizSolverOffWarned = false;

    private static ClientLevel lastLevel = null;
    // Review fix (2026-09-15): the solvers' state is static and only resets on their own conditions
    // (leave dungeon / boss / room change). Across a quick requeue into a new instance (new level) their
    // old answer/chest could still be set when a same-layout room is entered, so nothing is clicked in a
    // level until the solver has been observed EMPTY at least once in that level - i.e. the answer/chest
    // it later reports was really produced in this instance.
    private static boolean quizSolverClearedThisLevel = false;

    private AutoPuzzlesFeature() {
    }

    /** Logging only: the dispatcher's last logged state (room and why nothing ran), so each change is one line. */
    private static String dispatchLogged = null;

    private static long nowTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    /** The auto that owns a puzzle room, by its name in the dispatcher's line, and whether its toggle is on. */
    private record Owner(String label, boolean on) {
    }

    /** Whether {@code roomName} is a puzzle room whose auto (and the master switch) is on. */
    static boolean autoOn(String roomName) {
        Owner o = ownerOf(roomName);
        return o != null && o.on() && AutoPuzzlesConfig.getInstance().isAutoPuzzlesMasterEnabled();
    }

    /** Every puzzle auto starts over on the next tick, as on a world change (Auto Restart Failed Puzzles). */
    static void rearm() {
        restartReset = true;
    }

    private static boolean restartReset = false;

    /** The auto that owns {@code roomName}, or null for a room with none. */
    private static Owner ownerOf(String roomName) {
        if (roomName == null) {
            return null;
        }
        AutoPuzzlesConfig c = AutoPuzzlesConfig.getInstance();
        return switch (roomName) {
            case QUIZ_ROOM -> new Owner("Auto Quiz", c.isAutoQuizEnabled());
            case WEIRDOS_ROOM -> new Owner("Auto Three Weirdos", c.isAutoWeirdosEnabled());
            case "Water Board" -> new Owner("Auto Water Board", c.isAutoWaterEnabled());
            case "Teleport Maze" -> new Owner("Auto Teleport Maze", c.isAutoTeleportMazeEnabled());
            case "Boulder" -> new Owner("Auto Boulder", c.isAutoBoulderEnabled());
            case "Tic Tac Toe" -> new Owner("Auto Tic Tac Toe", c.isAutoTicTacToeEnabled());
            case "Ice Fill" -> new Owner("Auto Ice Fill", c.isAutoIceFillEnabled());
            case "Ice Path" -> new Owner("Auto Ice Path", c.isAutoIcePathEnabled());
            case "Creeper Beams" -> new Owner("Auto Creeper Beams", c.isAutoBeamsEnabled());
            case "Higher Blaze", "Lower Blaze" -> new Owner("Auto Blaze", c.isAutoBlazeEnabled());
            default -> null;
        };
    }

    private static void logDispatch(String state) {
        if (!state.equals(dispatchLogged)) {
            dispatchLogged = state;
            LOGGER.info("[AutoPuzzles] dispatcher: {} tick={}", state, nowTick());
        }
    }

    // What the last dispatcher line was built from, so a tick in the same state builds no string at all (the line used
    // to be concatenated every tick of a dungeon run, only to be thrown away as equal).
    private static boolean noteInDungeon;
    private static boolean noteInBoss;
    private static String noteRoom;
    private static boolean noteAutoOn;
    private static boolean noteMaster;
    private static boolean noteValid;

    private static void noteDispatch(boolean inDungeon, boolean inBoss, String roomName) {
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        boolean master = cfg.isAutoPuzzlesMasterEnabled();
        Owner auto = ownerOf(roomName);
        boolean autoOn = auto != null && auto.on();
        if (noteValid && dispatchLogged != null && inDungeon == noteInDungeon && inBoss == noteInBoss
                && java.util.Objects.equals(roomName, noteRoom) && autoOn == noteAutoOn && master == noteMaster) {
            return;
        }
        noteValid = true;
        noteInDungeon = inDungeon;
        noteInBoss = inBoss;
        noteRoom = roomName;
        noteAutoOn = autoOn;
        noteMaster = master;
        String owner = auto == null ? null : auto.label() + (auto.on() ? " on" : " off");
        logDispatch(!inDungeon ? "idle - not in a dungeon"
                : inBoss ? "idle - in the boss"
                : roomName == null ? "idle - the live map has no room for where he stands"
                : owner == null ? "room '" + roomName + "' - no puzzle auto for it"
                : "room '" + roomName + "' - " + owner + (master ? "" : " (Auto Puzzles master switch off or not in Skyblock)"));
    }

    /** Auto Ice Fill's own "done" (the finish tile is packed ice), for Auto Secret waiting on it in the room. */
    public static boolean isIceFillDone() {
        return AutoIceFill.isDone();
    }

    /** Auto Ice Fill stops between sections while this is on (never mid-section); see {@link #iceFillHeldAfterSection}. */
    public static void holdIceFillAfterSection(boolean on) {
        AutoIceFill.holdAfterSection(on);
    }

    /** Sections Auto Ice Fill finished before it stopped for {@link #holdIceFillAfterSection}; 0 while still going. */
    public static int iceFillHeldAfterSection() {
        return AutoIceFill.heldAfterSection();
    }

    /** Set by the Emergency Cancel Key: every puzzle auto resets on the next tick, as on a world change. */
    private static volatile boolean emergencyReset = false;

    public static void register() {
        // The shot interval learns from the arrow's arrival, which comes a measured round trip after the shot.
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PingTracker.addDemand(com.killer560.hub.util.AttackCooldown::shotsPending);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents.ENTITY_LOAD.register((e, w) -> {
            if (e instanceof net.minecraft.world.entity.projectile.arrow.AbstractArrow arrow) {
                com.killer560.hub.util.AttackCooldown.arrowAdded(arrow);
            }
        });
        // Emergency Cancel Key (killer560, 2026-11-01): every puzzle auto lets go (keys, camera, its run) and none acts
        // while the hold is on (macrostop/MacroStop).
        com.killer560.hub.macrostop.MacroStop.onEmergency(() -> emergencyReset = true);
        // ChatObserver, same as QuizSolverFeature (whose reset this re-arm mirrors): other implementations can
        // cancel a server line via ALLOW_GAME and re-add their own copy straight to ChatComponent, which Fabric
        // listeners never see - on Fabric CHAT/GAME the solver would reset but this would never re-arm. The trigger
        // is anchored to Oruo's "[STATUE] ..." server format, so this mod's own client messages can't match.
        ChatObserver.subscribe(AutoPuzzlesFeature::onMessage);
        // Auto Blaze judges a volley by the round trip, not the tab-list latency of the first second.
        com.killer560.hub.util.PingTracker.addDemand(() -> AutoPuzzlesConfig.getInstance().isAutoBlazeEnabled());
        ChatObserver.subscribe(AutoPuzzleActivity::onChat);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoPuzzlesFeature.onTick", AutoPuzzlesFeature::onTick));
        // The free camera's hand sway (see ViewFreeze.followHandSway), at the end of the tick so it lands after
        // aiStep's own update. AP3 does its own while it is the one holding the view.
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoPuzzlesFeature.handSway", client -> {
            if (!com.killer560.hub.pathfinding.MoveHooks.ap3.frozen()
                    && Float.isNaN(com.killer560.hub.pathfinding.MoveHooks.ap3.walkYaw())) {
                com.killer560.hub.util.ViewFreeze.followHandSway(client.player);
            }
        }));
        // Auto Boulder draws each tick's turn across the frames in between (no choppy 20 Hz camera).
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(ctx -> {
            try {
                AutoBoulder.frame();
            } catch (RuntimeException e) {
                LOGGER.error("[AutoPuzzles] Boulder frame step threw", e);
            }
        });
        LOGGER.debug("[AutoPuzzles] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    private static void onMessage(Component message) {
        String msg = ChatObserver.strip(message).trim();
        if (com.killer560.hub.util.ChestWindows.LOCKED_LINE.equals(msg)) {
            com.killer560.hub.util.ChestWindows.noteLocked(); // a reward chest click refused (RewardChest re-clicks on it)
            return;
        }
        if (AutoIcePath.REFUSED.equals(msg)) {
            AutoIcePath.refused();
            return;
        }
        if (!AutoPuzzlesConfig.getInstance().isAutoQuizEnabled()) {
            return;
        }
        // Same line QuizSolverFeature uses to clear the previous question's answer - re-arm for the next one
        // even if the next answer arrives in the same tick (so the null gap is never observed).
        if (msg.startsWith("[STATUE] Oruo the Omniscient: ") && msg.endsWith("correctly!")
                && (msg.contains("answered Question #") || msg.contains("answered the final question"))) {
            LOGGER.info("[AutoPuzzles] Quiz: Oruo counted an answer ({}) - re-armed for the next question (acted={})"
                    + " tick={}", msg.contains("final") ? "final question" : "a question", quizActed, nowTick());
            resetQuiz();
            // The answer counted: Auto Secret and Autopilot carry on now, not 40 ticks later - between questions it goes
            // off to other work (2026-10-17), and after the last one the room is solved.
            // On a press he has already left on, it was told then, and he may stand in another puzzle's room.
            if (!"Quiz".equals(AutoPuzzleActivity.pendingRoom())) {
                AutoPuzzleActivity.ended();
            }
            releaseQuizCamera();
        }
    }

    private static void onTick(Minecraft client) {
        AutoPuzzleUtil.turnTick(client); // first, always: a body turned for a click is given back the tick after
        AutoPuzzleActivity.tick(client);
        if (com.killer560.hub.puzzlesolvers.QuizState.answerPending() && !AutoPuzzleActivity.endPending()) {
            com.killer560.hub.puzzlesolvers.QuizState.answerLost();
            quizActed = false; // pressed again once he is back in reach
        }
        if (client.level != lastLevel || emergencyReset) {
            PuzzleRestart.cancel();
        }
        if (client.level != lastLevel || emergencyReset || restartReset) {
            LOGGER.info("[AutoPuzzles] dispatcher: {} - every puzzle auto reset, solvers must be seen"
                    + " empty again tick={}", emergencyReset ? "the Emergency Cancel Key"
                    : restartReset && client.level == lastLevel ? "a failed puzzle is being restarted"
                    : client.level == null ? "world changed (no world)" : "world changed (new world)", nowTick());
            // A restart is in his own world with his body in it: each auto's camera is given back under his view, not let
            // go where the body happens to point (the view jumped to the aim of the last shot, 93-solve-lowerblaze-restart).
            FreeCam.dropsRelease(restartReset && !emergencyReset && client.level == lastLevel ? client.player : null);
            emergencyReset = false;
            restartReset = false;
            dispatchLogged = null;
            lastLevel = client.level;
            resetQuiz();
            QUIZ_CAMERA.drop();
            AutoWeirdos.levelChanged(client);
            quizSolverOffWarned = false;
            quizSolverClearedThisLevel = false;
            AutoBlaze.levelChanged(client);
            AutoBeams.levelChanged(client);
            AutoIcePath.levelChanged(client);
            AutoBoulder.levelChanged();
            AutoWater.levelChanged(client);
            AutoTicTacToe.levelChanged();
            AutoTeleportMaze.levelChanged(client);
            AutoIceFill.levelChanged(client);
            PartyOccupancy.reset();
            FreeCam.dropsRelease(null);
        }
        // Latches: once set they stay set until the next world, so the solver is only asked while they are not.
        if (!quizSolverClearedThisLevel && QuizSolverFeature.getCorrectAnswerPos() == null) {
            LOGGER.info("[AutoPuzzles] Quiz: solver seen empty in this world - its answers are safe to act on, tick={}",
                    nowTick());
            quizSolverClearedThisLevel = true;
        }
        AutoWeirdos.observeSolver();
        if (com.killer560.hub.macrostop.MacroStop.automationHeld()) {
            logDispatch("held - the Emergency Cancel Key or Map Cycler");
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            logDispatch("idle - no player, world or game mode");
            return;
        }
        boolean inDungeon = DungeonState.isInDungeon();
        boolean inBoss = DungeonModel.isInBoss();
        RoomEntry room = inDungeon && !inBoss ? DungeonModel.currentRoomEntry() : null;
        String roomName = room != null ? room.name : null;
        String standingIn = roomName; // a restart is his own fail: a teammate holding the room does not end it
        // Who stands where is read only for something that asks PartyOccupancy: the teammate list cost ~1.2 KB a tick.
        if (inDungeon && !inBoss && (AutoPuzzlesConfig.getInstance().isAutoPuzzlesMasterEnabled()
                || com.killer560.hub.autoclear.AutoClearConfig.getInstance().isEnabled()
                || com.killer560.hub.autoclear.ClearHooks.secretRunning.getAsBoolean())) {
            observeParty(roomName);
            // A teammate was in this puzzle first (PartyOccupancy): its auto is handed no room, so it never starts there.
            // Never while an auto already works: he was first then, and it is never stopped.
            if (roomName != null && !AutoPuzzleActivity.isWorking() && PartyOccupancy.holds(roomName, LOGGER)) {
                roomName = null;
            }
        }
        noteDispatch(inDungeon, inBoss, roomName);
        PuzzleRestart.tick(client, standingIn);
        tickQuiz(client, QUIZ_ROOM.equals(roomName));
        AutoWeirdos.tick(client, WEIRDOS_ROOM.equals(roomName));
        // The reference puzzle autos (each gates on its own toggle + room name and never acts on pre-world solver data).
        com.killer560.hub.util.AttackCooldown.learnFromShot(client);
        AutoBlaze.tick(client, roomName);
        AutoBeams.tick(client, roomName);
        AutoIcePath.tick(client, roomName);
        AutoBoulder.tick(client, roomName);
        AutoWater.tick(client, roomName);
        AutoTicTacToe.tick(client, roomName);
        AutoTeleportMaze.tick(client, roomName);
        AutoIceFill.tick(client, roomName);
    }

    /** Who stands in which puzzle room this tick, for {@link PartyOccupancy}: him and every teammate on the map. */
    private static void observeParty(String here) {
        int tick = AutoPuzzleActivity.clock();
        PartyOccupancy.clock(tick);
        if (isPuzzleRoom(here)) {
            PartyOccupancy.observe(here, "", tick);
        }
        observeLayout = com.killer560.hub.livemap.DungeonLayout.current();
        observeTick = tick;
        com.killer560.hub.livemap.RoomStatus.forEachTeammate(AutoPuzzlesFeature::observeMate);   // no capture: no allocation
        observeLayout = null;
    }

    private static com.killer560.hub.livemap.DungeonLayout observeLayout;
    private static int observeTick;

    private static void observeMate(String name, int cell) {
        int r = observeLayout.roomOfCell(cell);
        String n = r < 0 ? null : observeLayout.name(r);
        if (isPuzzleRoom(n)) {
            PartyOccupancy.observe(n, name == null || name.isEmpty() ? "?" : name, observeTick);   // "" is him
        }
    }

    /** {@link #ownerOf} without building an Owner (called every tick). */
    static boolean isPuzzleRoom(String roomName) {
        return roomName != null && switch (roomName) {
            case QUIZ_ROOM, WEIRDOS_ROOM, "Water Board", "Teleport Maze", "Boulder", "Tic Tac Toe", "Ice Fill", "Ice Path",
                 "Creeper Beams", "Higher Blaze", "Lower Blaze" -> true;
            default -> false;
        };
    }

    // Auto Quiz

    private static void tickQuiz(Minecraft client, boolean inQuizRoom) {
        AutoPuzzlesConfig cfg = AutoPuzzlesConfig.getInstance();
        if (!cfg.isAutoQuizEnabled() || !inQuizRoom) {
            quizPendingPos = null;
            quizWaitLogged = false;
            releaseQuizCamera();
            if (!inQuizRoom) {
                quizSolverOffWarned = false;
            }
            return;
        }
        if (!QuizSolverConfig.getInstance().isEnabled()) {
            if (!quizSolverOffWarned) {
                quizSolverOffWarned = true;
                LOGGER.info("[AutoPuzzles] Quiz: not acting - Quiz Solver is off (warned once) tick={}", nowTick());
                ModChat.send(CHAT, ModChat.text("Auto Quiz needs "), ModChat.value("Quiz Solver"),
                        ModChat.text(" turned on."));
            }
            return;
        }

        QUIZ_CAMERA.keep(client.player);
        noteAnswerSpot(client);
        BlockPos answer = QuizSolverFeature.getCorrectAnswerPos();
        if (answer == null) {
            QuizSolverFeature.guessNow();
            // Solver cleared the answer (question answered / room reset) - next known answer is a new question.
            if (quizActed || quizPendingPos != null) {
                resetQuiz();
            }
            // Nothing to do to start it: walking into the room starts Oruo's countdown (killer560, 2026-10-18).
            return;
        }
        if (quizActed) {
            return;
        }
        if (!quizSolverClearedThisLevel) {
            if (!quizWaitLogged) {
                quizWaitLogged = true;
                LOGGER.info("[AutoPuzzles] Quiz: answer {} predates this world - not clicking until the solver resets", answer);
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (!answer.equals(quizPendingPos)) {
            LOGGER.info("[AutoPuzzles] Quiz: new answer {} from the solver (question {}) - delay {} ms tick={}",
                    answer.toShortString(), com.killer560.hub.puzzlesolvers.QuizState.question(), cfg.getQuizDelayMs(),
                    nowTick());
            quizPendingPos = answer;
            quizPendingSinceMs = now;
            quizWaitLogged = false;
        }
        if (now - quizPendingSinceMs < cfg.getQuizDelayMs() || com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            String why = com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "a screen is open" : "Answer Delay (" + cfg.getQuizDelayMs()
                    + " ms)";
            if (!why.equals(quizBlockerLogged)) {
                quizBlockerLogged = why;
                LOGGER.info("[AutoPuzzles] Quiz: answer {} known, waiting - {}", answer.toShortString(), why);
            }
            return;
        }
        // THE BUTTON - see below. Asked before the gate so a click the reported look misses turns the body first. The
        // one nearest his eye: a pillar has four, and the answer spot reaches the one on each pillar's inner side.
        BlockPos quizClick = QuizSolverFeature.getCorrectAnswerButton(client.level, client.player.getEyePosition());
        String blocker = null;
        if (Activities.isRunning("mapwarps")) {
            blocker = "an Interactive Map trip is moving him";
        } else if (client.player.isShiftKeyDown()) {
            blocker = "sneaking";
            // A landing's sneak goes up in this tick's input: the turn goes out with it, and the click needs no turn tick.
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(client.player.getEyePosition(), quizClick) <= QUIZ_REACH_SQ
                    && (!com.killer560.hub.puzzlesolvers.QuizState.started()
                    || com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer()
                    && com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable() <= 1)) {
                AutoPuzzleUtil.aimBodyAt(client.player, quizClick, QUIZ_CAMERA);
            }
        } else if (com.killer560.hub.util.BlockHits.boxDistanceSq(client.player.getEyePosition(), quizClick) > QUIZ_REACH_SQ) {
            // To the BOX of the block the click goes to (the button) - see the note in AutoWater. Pairing a
            // box-measured limit with a center-measured distance refuses blocks the server would accept.
            blocker = String.format(java.util.Locale.US, "out of reach (%.2f blocks)",
                    Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(client.player.getEyePosition(), quizClick)));
            moveIntoQuizReach(client, quizClick);
        } else if (com.killer560.hub.puzzlesolvers.QuizState.started()
                && !com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer()) {
            blocker = "this question is answered - waiting for Oruo's next";
        } else if (com.killer560.hub.puzzlesolvers.QuizState.awaitingAnswer()
                && !com.killer560.hub.puzzlesolvers.QuizState.answerable()) {
            // Oruo's cooldown (QuizState): an answer before it ends does not count. The click goes on the first tick the
            // server can take it; on the tick before, the body turns onto the button so that click needs no turn tick.
            long left = com.killer560.hub.puzzlesolvers.QuizState.ticksUntilAnswerable();
            if (left <= 1) {
                AutoPuzzleUtil.aimBodyAt(client.player, quizClick, QUIZ_CAMERA);
            }
            blocker = "Oruo's cooldown (question " + com.killer560.hub.puzzlesolvers.QuizState.question()
                    + " answerable at server tick " + com.killer560.hub.puzzlesolvers.QuizState.answerAtTick() + ")";
        }
        if (blocker != null) {
            if (!blocker.equals(quizBlockerLogged)) {
                quizBlockerLogged = blocker;
                LOGGER.info("[AutoPuzzles] Quiz: answer {} known, waiting - {}", quizClick.toShortString(), blocker);
            }
            return;
        }
        quizBlockerLogged = null;
        if (!AutoPuzzleUtil.gateWorldClick(client, quizClick, com.killer560.hub.util.ActionGate.Actor.QUIZ_PRESS)) {
            return; // gate held this tick back (or the body was turned to it) - not marked acted, clicked later
        }
        quizActed = true; // once per question, even if the click itself can't be built
        com.killer560.hub.puzzlesolvers.QuizLog.notePress(quizClick, "Auto Quiz");
        // THE BUTTON, not the pillar. killer560 (2026-10-01): "auto quiz isnt workign on sim."
        //
        // The solver's three answer coordinates are the little smooth_stone pillars Oruo's buttons hang off -
        // decoding Quiz.json puts four of the room's twelve wall buttons around each one, which is all twelve.
        // Right-clicking the pillar itself does nothing in either the sim or a real dungeon, so this asks the
        // solver which button to press and falls back to the pillar only if the room has none.
        BlockPos click = quizClick;
        if (!AutoPuzzleUtil.interactBlock(client, click)) {
            LOGGER.warn("[AutoPuzzles] Quiz: no clickable shape at {} (state={}) - not clicking this question",
                    click, client.level.getBlockState(click));
            return;
        }
        AutoPuzzleActivity.lastClickSent(QUIZ_ANSWER_TICKS);
        LOGGER.info("[AutoPuzzles] Quiz: answered question {} at server tick {} (answerable from {}) - button {}"
                        + " for answer {}, boxDist={} waitedMs={} tick={}",
                com.killer560.hub.puzzlesolvers.QuizState.question(),
                com.killer560.hub.util.PerTickServerClock.now(),
                com.killer560.hub.puzzlesolvers.QuizState.answerAtTick(), click.toShortString(), answer.toShortString(),
                String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(
                        client.player.getEyePosition(), click))), now - quizPendingSinceMs, nowTick());
        ModChat.log(CHAT, ModChat.text("Quiz: clicked the "), ModChat.good("correct answer"), ModChat.text("."));
        releaseQuizCamera();
        if (QuizSolverFeature.answerProved() && com.killer560.hub.puzzlesolvers.QuizState.answerable()) {
            // What comes next goes now, while Oruo's line is on its way; a guess waits for his verdict.
            com.killer560.hub.puzzlesolvers.QuizState.answerSent();
            AutoPuzzleActivity.endedPending(() -> com.killer560.hub.puzzlesolvers.QuizState.started()
                    && !com.killer560.hub.puzzlesolvers.QuizState.answerPending(), AutoPuzzleUtil.answerWindow());
        }
    }

    /** Ticks after an answer's click in which Oruo says whether it counted (2 to 5 on Hypixel). */
    private static final int QUIZ_ANSWER_TICKS = 6;

    /** testkit (a Grim session, no Quiz room): one press of {@code button} through Auto Quiz's own gate and click; true when it went. */
    public static boolean quizPressForTest(BlockPos button) {
        Minecraft client = Minecraft.getInstance();
        return AutoPuzzleUtil.gateWorldClick(client, button, com.killer560.hub.util.ActionGate.Actor.QUIZ_PRESS) && AutoPuzzleUtil.interactBlock(client, button);
    }

    /** Auto Quiz's free camera: held only for the tick it turns the body onto a button ahead of the cooldown's end. */
    private static final FreeCam QUIZ_CAMERA = new FreeCam("Quiz");

    private static void releaseQuizCamera() {
        Minecraft client = Minecraft.getInstance();
        if (QUIZ_CAMERA.isEngaged()) {
            QUIZ_CAMERA.release(client.player);
        }
    }

    // ---- where to stand for the answer ----

    /** The block, this world, from which one button of each of the three pillars is in reach (null: not found yet). */
    private static BlockPos quizAnswerSpot = null;
    private static Object quizSpotLevel = null;
    private static boolean quizSpotTried = false;

    /**
     * Where Auto Secret should bring him for an answer: a standable block from which BOTH eyes reach a button of every
     * pillar, so whichever answer is right is clicked from there with no move. Worked out once a world, the first time he
     * stands in the Quiz room (the walk-in that starts it). Null until then, or when the room has no such block.
     */
    public static BlockPos quizAnswerSpot() {
        Minecraft client = Minecraft.getInstance();
        return client.level == quizSpotLevel ? quizAnswerSpot : null;
    }

    private static void noteAnswerSpot(Minecraft client) {
        if (client.level != quizSpotLevel) {
            quizSpotLevel = client.level;
            quizAnswerSpot = null;
            quizSpotTried = false;
        }
        if (quizSpotTried) {
            return;
        }
        java.util.List<BlockPos> pillars = QuizSolverFeature.answerPillars();
        if (pillars == null) {
            return;
        }
        quizSpotTried = true;
        Vec3 mid = Vec3.ZERO;
        for (BlockPos p : pillars) {
            mid = mid.add(Vec3.atCenterOf(p).scale(1.0 / pillars.size()));
        }
        java.util.List<BlockPos> buttons = new java.util.ArrayList<>();
        for (BlockPos p : pillars) {
            BlockPos b = QuizSolverFeature.buttonOf(client.level, p, mid);
            if (b == null) {
                LOGGER.info("[AutoPuzzles] Quiz: pillar {} has no button - no answer spot", p.toShortString());
                return;
            }
            buttons.add(b);
        }
        java.util.List<BlockPos> spots = AutoPuzzleUtil.reachSpots(client, buttons, Math.sqrt(QUIZ_REACH_SQ) - 0.1, false,
                mid);
        quizAnswerSpot = spots.isEmpty() ? null : spots.get(0);
        LOGGER.info("[AutoPuzzles] Quiz: answer spot {} (reaches a button of each pillar: {})",
                quizAnswerSpot == null ? "none" : quizAnswerSpot.toShortString(), buttons);
    }

    /** The last "waiting - why" Auto Quiz logged, so each reason is said once. */
    private static String quizBlockerLogged = null;
    /** The button the moves into reach are for, and the trips made for it: a trip that ends out of reach (no warp item,
     *  a correction) is tried once more, then he is told once. */
    private static BlockPos quizMovedFor = null;
    private static int quizTrips = 0;
    private static boolean quizReachSaid = false;
    private static final int QUIZ_TRIPS = 2;

    /**
     * The answer's button is out of reach from where he stands: an Interactive Map trip onto the nearest block from which
     * both eyes reach it (the room's own entry spot reaches only the middle pillar's buttons). Only called while no trip
     * is moving him, so a second call for the same button means the last trip ended out of reach.
     */
    private static void moveIntoQuizReach(Minecraft client, BlockPos button) {
        if (!AutoPuzzleUtil.gateWorldClick()) {
            return;
        }
        if (!button.equals(quizMovedFor)) {
            quizMovedFor = button;
            quizTrips = 0;
        }
        if (quizTrips >= QUIZ_TRIPS) {
            sayQuizOutOfReach("the Interactive Map could not bring you into reach");
            return;
        }
        java.util.List<BlockPos> spots = AutoPuzzleUtil.reachSpots(client, java.util.List.of(button),
                Math.sqrt(QUIZ_REACH_SQ) - 0.1, false, client.player.position());
        if (spots.isEmpty()) {
            quizTrips = QUIZ_TRIPS;
            LOGGER.info("[AutoPuzzles] Quiz: no standable block reaches the answer's button {}", button.toShortString());
            sayQuizOutOfReach("no block in the room reaches it");
            return;
        }
        if (AutoPuzzleUtil.pathIfMapOn(spots.get(0), null, true)) {
            quizTrips++;
            LOGGER.info("[AutoPuzzles] Quiz: the answer's button {} is out of reach - moving onto {} (trip {}) tick={}",
                    button.toShortString(), spots.get(0).toShortString(), quizTrips, nowTick());
        } else {
            sayQuizOutOfReach("Interactive Map and Auto Puzzle pathing must be on to move there");
        }
    }

    private static void sayQuizOutOfReach(String why) {
        if (quizReachSaid) {
            return;
        }
        quizReachSaid = true;
        LOGGER.info("[AutoPuzzles] Quiz: told him the answer is out of reach - {} tick={}", why, nowTick());
        ModChat.send(CHAT, ModChat.bad("Auto Quiz can't reach the answer"), ModChat.text(": " + why + "."));
    }

    private static void resetQuiz() {
        quizActed = false;
        quizPendingPos = null;
        quizPendingSinceMs = 0L;
        quizWaitLogged = false;
        quizMovedFor = null;
        quizTrips = 0;
        quizReachSaid = false;
        quizBlockerLogged = null;
    }

}
