package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.Map;

/**
 * Real Hypixel dungeon "Quiz" puzzle solver. The real
 * Oruo the Omniscient statue asks a real trivia question in chat with 3 real lettered answer options
 * (ⓐ/ⓑ/ⓒ), each standing on one of 3 fixed real relative floor positions; the correct option is looked up
 * from a bundled real question-to-answer(s) database ({@code assets/killer560smod/puzzles/quiz-answers.json}) and highlighted with a floor box. Never answers for you - only highlights.
 */
public final class QuizSolverFeature {

    private static final Map<String, List<String>> ANSWERS = loadAnswers();

    private static final class TriviaOption {
        BlockPos blockPos;
        boolean correct;
    }

    private static final TriviaOption[] options = {new TriviaOption(), new TriviaOption(), new TriviaOption()};
    private static List<String> triviaAnswers = null;
    private static RoomEntry lastRoomEntry = null;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzlesolvers");
    /** Logging only: last room state logged ("none" outside the Quiz room), so lines are written on CHANGE. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[QuizSolver]");

    /** Answers learned from questions the bundled table could not answer (question line to the option text the player
     *  clicked when Oruo called it correct); they win over the bundled table. File killer560smod-quizsolver-learned.txt,
     *  one "question TAB answer" per line, never carried by a profile. */
    private static final Map<String, String> LEARNED = new java.util.LinkedHashMap<>();
    /** Alpha (alpha.hypixel.net) asks the same questions with some different answers (his 12-03: total Fairy Souls is
     *  295 there, 291 on main), so an answer learned on one server never answers on the other. */
    private static final Map<String, String> LEARNED_ALPHA = new java.util.LinkedHashMap<>();
    /** Only the questions whose alpha answer differs from {@link #ANSWERS}. */
    private static final Map<String, List<String>> ALPHA_ANSWERS = SolverData.load("quiz-answers-alpha.json",
            new TypeToken<Map<String, List<String>>>() { }.getType(), Map.of(), "killer560smod-puzzlesolvers", "[QuizSolver]",
            "alpha answers resource missing", "alpha answers");
    private static final String ALPHA_TAG = "#alpha\t";
    static { loadLearned(); }
    private static final int MAX_LEARNED = 200;
    /** The question being asked, the three option texts, the option last clicked and whether no option matched. */
    private static String question;
    private static final String[] optionText = new String[3];
    private static int clickedOption = -1;
    private static boolean noAnswer;
    private static boolean afterHeader;

    private static String letterOf(int index) { return index == 0 ? "a" : index == 1 ? "b" : index == 2 ? "c" : "?"; }

    private QuizSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        // ChatObserver, not Fabric CHAT/GAME: other implementations can cancel a server line via
        // ALLOW_GAME and re-add their own copy straight to ChatComponent, which Fabric listeners never see.
        // Triggers here are exact/anchored server-format lines, so this mod's own client-side messages (which
        // ChatObserver also delivers) can't match. Overlay (action bar) lines are not delivered - none needed.
        ChatObserver.subscribe(QuizSolverFeature::onMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("QuizSolverFeature", com.killer560.hub.util.FeatureBits.register("Quiz Solver tick", () -> QuizSolverConfig.getInstance().isEnabledRaw()), client -> {
            onTick();
        }));
        SolverEspRender.registerRender("Quiz Solver", () -> QuizSolverConfig.getInstance().isEnabledRaw(), QuizSolverFeature::onWorldRender);
    }

    private static Map<String, List<String>> loadAnswers() {
        return SolverData.load("quiz-answers.json", new TypeToken<Map<String, List<String>>>() {
        }.getType(), Map.of(), "killer560smod-puzzlesolvers", "[QuizSolver]",
                "answers resource missing - no question will ever be recognized", "answers");
    }

    private static java.nio.file.Path learnedFile() {
        return com.killer560.hub.util.ModPaths.config("killer560smod-quizsolver-learned.txt");
    }

    private static void loadLearned() {
        try {
            java.nio.file.Path file = learnedFile();
            if (java.nio.file.Files.isRegularFile(file)) {
                for (String line : java.nio.file.Files.readAllLines(file)) {
                    boolean alpha = line.startsWith(ALPHA_TAG);
                    String body = alpha ? line.substring(ALPHA_TAG.length()) : line;
                    int tab = body.indexOf('\t');
                    Map<String, String> into = alpha ? LEARNED_ALPHA : LEARNED;
                    if (tab > 0 && into.size() < MAX_LEARNED && !isHeaderLine(body.substring(0, tab))) {
                        into.put(body.substring(0, tab), body.substring(tab + 1));
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[QuizSolver] learned answers could not be read: {}", e.toString());
        }
        migrateAlpha(LEARNED, LEARNED_ALPHA, ANSWERS, ALPHA_ANSWERS);
    }

    /** An old unprefixed learned file is main's, except an entry that contradicts the main table and equals the alpha
     *  table's answer: that one was learned on alpha and moves there. Public for the testkit. */
    public static void migrateAlpha(Map<String, String> main, Map<String, String> alphaLearned,
                                    Map<String, List<String>> mainTable, Map<String, List<String>> alphaTable) {
        main.entrySet().removeIf(e -> {
            List<String> bundled = tableAnswers(mainTable, e.getKey());
            List<String> alt = tableAnswers(alphaTable, e.getKey());
            if (bundled == null || alt == null || bundled.contains(e.getValue()) || !alt.contains(e.getValue())) return false;
            alphaLearned.putIfAbsent(e.getKey(), e.getValue());
            return true;
        });
    }

    private static List<String> tableAnswers(Map<String, List<String>> table, String line) {
        for (Map.Entry<String, List<String>> en : table.entrySet()) {
            if (line.startsWith(en.getKey())) return en.getValue();
        }
        return null;
    }

    /** True on alpha.hypixel.net, the server whose Quiz answers differ from main's. */
    private static boolean onAlpha() {
        net.minecraft.client.multiplayer.ServerData server = net.minecraft.client.Minecraft.getInstance().getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(java.util.Locale.ROOT).contains("alpha.hypixel.net");
    }

    /** The answers for a question line on the given server: that server's learned answer, then (alpha only) the alpha
     *  table, then the bundled main table; null when none knows it. Public for the testkit. */
    public static List<String> answersFor(String line, boolean alpha) {
        String learned = (alpha ? LEARNED_ALPHA : LEARNED).get(line);
        if (learned != null) return List.of(learned);
        List<String> found = alpha ? tableAnswers(ALPHA_ANSWERS, line) : null;
        return found != null ? found : tableAnswers(ANSWERS, line);
    }

    private static final java.util.regex.Pattern HEADER = java.util.regex.Pattern.compile("(?i)(final )?question( #\\d+)?\\W*");

    /** Oruo's centered "Question #1" header in front of the question: never the question (acplay-1201, his 12-01 run 2
     *  learned "81 Fairy Souls" under "Question #1" and then offered it for question 3). Public for the testkit. */
    public static boolean isHeaderLine(String line) {
        return HEADER.matcher(line.trim()).matches();
    }

    /** Oruo called the question correct and the table had no matching option: keep the option that was clicked. */
    private static void learnFromClick(boolean alpha) {
        if (!noAnswer || question == null || clickedOption < 0 || optionText[clickedOption] == null) {
            if (noAnswer) LOGGER.info("[QuizSolver] not learned: question={} clicked={}", question, clickedOption);
            return;
        }
        learn(alpha, question, optionText[clickedOption]);
    }

    /** Keeps an answer for one server and saves both servers' answers. Public for the testkit. */
    public static void learn(boolean alpha, String q, String answer) {
        Map<String, String> into = alpha ? LEARNED_ALPHA : LEARNED;
        into.put(q, answer);
        if (into.size() > MAX_LEARNED) {
            var it = into.keySet().iterator();
            it.next();
            it.remove();
        }
        LOGGER.info("[QuizSolver] learned on {}: \"{}\" -> \"{}\"", alpha ? "alpha" : "main", q, answer);
        StringBuilder sb = new StringBuilder();
        LEARNED.forEach((k, v) -> sb.append(k).append('\t').append(v).append('\n'));
        LEARNED_ALPHA.forEach((k, v) -> sb.append(ALPHA_TAG).append(k).append('\t').append(v).append('\n'));
        String text = sb.toString();
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                java.nio.file.Files.writeString(com.killer560.hub.util.ModPaths.forWrite(learnedFile()), text);
            } catch (Exception e) {
                LOGGER.warn("[QuizSolver] learned answers could not be saved: {}", e.toString());
            }
        });
    }

    /** True when all three options are shown and none matches a known answer: the player answers this one. */
    public static boolean noKnownAnswer() { return noAnswer; }

    private static void onTick() {
        // Boss check: the reference e42d3316 "reset when entering boss" (2026-09-14 port).
        if (!QuizSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || LiveMapFeature.isInBoss()) {
            if (lastRoomEntry != null || triviaAnswers != null || options[0].blockPos != null) {
                LOGGER.info("[QuizSolver] solver idle: enabled={} inDungeon={} inBoss={} - question and positions cleared",
                        QuizSolverConfig.getInstance().isEnabled(), DungeonState.isInDungeon(), LiveMapFeature.isInBoss());
                LOG.roomKey = "none";
                lastRoomEntry = null;
                reset();
            }
            return;
        }
        RoomEntry current = LiveMapFeature.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            if (QuizState.inProgress()) {
                // Oruo asks the next question wherever he is (his lines reach the whole dungeon), and Auto Secret leaves
                // the room between questions (2026-10-17): a question asked while he was in another room must still be
                // known when he walks back in. Only the room's positions are worked out again.
                for (TriviaOption option : options) {
                    option.blockPos = null;
                }
                if (!"none".equals(LOG.roomKey) || (current != null && "Quiz".equals(current.name))) {
                    LOGGER.info("[QuizSolver] room changed to {} while the quiz is in progress ({}): keeping the question"
                                    + " (answers known={}), recomputing pillar positions",
                            current == null ? "no known room" : current.name, QuizState.describe(), triviaAnswers != null);
                }
            } else {
                reset();
            }
        }
        if ((current == null || !"Quiz".equals(current.name)) && !"none".equals(LOG.roomKey)) {
            LOG.room("none", "left Quiz: now in " + (current == null ? "no known room" : current.name));
        }
        if (current == null || !"Quiz".equals(current.name) || options[0].blockPos != null) return;
        int[] clayAndRotation = LiveMapFeature.currentRoomClayAndRotation();
        if (clayAndRotation == null) {
            LOG.room("wait", "in Quiz but clay/rotation not known yet - answer pillars not placed, waiting for the map");
            return;
        }
        options[0].blockPos = realPos(20, 70, 6, clayAndRotation);
        options[1].blockPos = realPos(15, 70, 9, clayAndRotation);
        options[2].blockPos = realPos(10, 70, 6, clayAndRotation);
        LOG.roomKey = "room " + clayAndRotation[0] + "," + clayAndRotation[1] + " rot " + clayAndRotation[2];
        LOGGER.info("[QuizSolver] Quiz detected: clay={},{} rotation={} pillars a={} b={} c={} ({}, answers known={})",
                clayAndRotation[0], clayAndRotation[1], clayAndRotation[2], options[0].blockPos.toShortString(),
                options[1].blockPos.toShortString(), options[2].blockPos.toShortString(), QuizState.describe(),
                triviaAnswers != null);
    }

    /** Its own copy of {@link PuzzleCoords#real}, now delegating: the shared one carries the sim's floor
     *  shift, and four private copies of the same three lines is how three of them came to be missing it. */
    private static BlockPos realPos(int x, int y, int z, int[] clayAndRotation) {
        return PuzzleCoords.real(x, y, z, clayAndRotation);
    }

    private static void onMessage(Component message) {
        if (!QuizSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || LiveMapFeature.isInBoss()) return;
        handleLine(ChatObserver.strip(message), onAlpha());
    }

    /** One chat line of the Quiz on the given server. Public for the testkit. */
    public static void handleLine(String msg, boolean alpha) {

        // Oruo's three lock lines open a new question (clears the options on each): nothing
        // known about the last one applies to the next.
        String whole = msg.trim();
        if (whole.equals(QuizState.INTRO) || whole.equals(QuizState.SECOND) || whole.equals(QuizState.THIRD)) {
            LOGGER.info("[QuizSolver] new question line from Oruo - previous answers and highlight cleared ({})",
                    whole.equals(QuizState.INTRO) ? "intro" : whole.equals(QuizState.SECOND) ? "question 2" : "question 3");
            clearForNewQuestion();
            return;
        }

        // killer560, 2026-11-01: "if i get one wrong remove the highlight for the correct answer". Oruo's wrong-answer
        // line (anchored, real name group) fails the puzzle; the answer it shows is of no use any more.
        if (QuizState.WRONG.matcher(whole).matches()) {
            boolean shown = getCorrectAnswerPos() != null;
            clearForNewQuestion();
            wrongAnswers++;
            LOGGER.info("[QuizSolver] wrong answer line from Oruo - highlight removed (was shown: {})", shown);
            return;
        }

        if (msg.startsWith("[STATUE] Oruo the Omniscient: ") && msg.endsWith("correctly!")) {
            learnFromClick(alpha);
            if (msg.contains("answered the final question")) {
                LOGGER.info("[QuizSolver] final question answered - solver reset, puzzle done");
                reset();
                return;
            }
            if (msg.contains("answered Question #")) {
                LOGGER.info("[QuizSolver] question answered - highlight and answers cleared until the next question");
                // The next question's answers aren't known yet - don't match its options against the old answers.
                clearForNewQuestion();
            }
        }

        String trimmed = msg.trim();
        int slot = startsWithAnswerLetter(trimmed) ? "\u24d0\u24d1\u24d2".indexOf(Character.toLowerCase(trimmed.charAt(0))) : -1;
        if (slot >= 0) optionText[slot] = trimmed.substring(1).trim();
        // The question is the line after Oruo's "Question #N" header (its centering padding shrinks with its length, so a
        // long question has far fewer than ten spaces: his 12-03 alpha Quiz learned nothing for "...in Deep Caverns?").
        if (isHeaderLine(trimmed) && !trimmed.isEmpty()) {
            afterHeader = true;
        } else {
            if (question == null && slot < 0 && !trimmed.isEmpty()
                    && (afterHeader || msg.startsWith("          ") && QuizState.inProgress())) question = trimmed;
            afterHeader = false;
        }
        if (startsWithAnswerLetter(trimmed) && triviaAnswers != null
                && triviaAnswers.stream().anyMatch(trimmed::endsWith)) {
            char letter = Character.toLowerCase(trimmed.charAt(0));
            int index = switch (letter) {
                case 'ⓐ' -> 0;
                case 'ⓑ' -> 1;
                case 'ⓒ' -> 2;
                default -> -1;
            };
            if (index >= 0) {
                options[index].correct = true;
                BlockPos pillar = options[index].blockPos;
                LOGGER.info("[QuizSolver] solution: option {} \"{}\" is correct - pillar {}", letterOf(index), trimmed,
                        pillar == null ? "not placed yet (not in the Quiz room / clay unknown)" : pillar.toShortString());
            } else {
                LOGGER.info("[QuizSolver] answer line \"{}\" matched an answer but its letter is not a/b/c - not marked",
                        trimmed);
            }
        } else if (startsWithAnswerLetter(trimmed)) {
            LOGGER.info("[QuizSolver] option line \"{}\" is not correct (answers known={})", trimmed, triviaAnswers != null);
        }
        if (slot == 2 && !options[0].correct && !options[1].correct && !options[2].correct && !noAnswer) {
            noAnswer = true;
            LOGGER.info("[QuizSolver] no option matches a known answer for \"{}\" (answers known={})", question, triviaAnswers != null);
            com.killer560.hub.util.ModChat.send("Quiz Solver", com.killer560.hub.util.ModChat.bad("No known answer"),
                    com.killer560.hub.util.ModChat.dim(" - answer this one yourself, the solver learns it if it is right."));
        }

        if (trimmed.equals("What SkyBlock year is it?")) {
            long skyblockYear = ((System.currentTimeMillis() / 1000L) - 1560276000L) / 446400L + 1;
            triviaAnswers = List.of("Year " + skyblockYear);
            LOGGER.info("[QuizSolver] question recognized: SkyBlock year -> answer \"Year {}\"", skyblockYear);
            return;
        }
        // Oruo's question is a server line of its own - centering spaces and the question, nothing in front -
        // which is why the year question above is compared on the trimmed line. A party/guild/all-chat/DM
        // line always starts with its channel, rank or "name: " prefix, so requiring the question at the very
        // start keeps anyone quoting a question from overwriting the answers. startsWith rather than equals:
        // some keys are only the first line of a question Hypixel wraps ("...who sells stained").
        List<String> known = answersFor(trimmed, alpha);
        if (known != null) {
            triviaAnswers = known;
            LOGGER.info("[QuizSolver] question recognized: \"{}\" -> accepted answer(s) {}", trimmed, known);
        }
    }

    private static boolean startsWithAnswerLetter(String trimmed) {
        return !trimmed.isEmpty()
                && (trimmed.startsWith("ⓐ") || trimmed.startsWith("ⓑ") || trimmed.startsWith("ⓒ")
                || trimmed.startsWith("Ⓐ") || trimmed.startsWith("Ⓑ") || trimmed.startsWith("Ⓒ"));
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!QuizSolverConfig.getInstance().isEnabled() || triviaAnswers == null) return;
        for (TriviaOption option : options) {
            if (!option.correct || option.blockPos == null) continue;
            // THE BLOCK ITSELF, not the one under it.
            //
            // Decoding Quiz.json settles what these three coordinates actually name. At the capture's
            // database rotation (180) they land on capture-local (11,70,25), (16,70,22) and (21,70,25) -
            // each a smooth_stone block with air above it, and each ringed by FOUR of the room's twelve
            // wall-mounted stone buttons, which is all twelve of them. So (20,70,6) and its two siblings are
            // the little pillars Oruo's answer buttons hang off, not floor to stand on - and highlighting one
            // block lower put the box inside the pillar's own stonework.
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.QUIZ, 0, context, new AABB(option.blockPos), 0.2f, 1.0f, 0.3f, 2f);
        }
    }

    /** The correct answer's block, once the question's answers are known and the answer holograms were found. */
    public static BlockPos getCorrectAnswerPos() {
        if (triviaAnswers == null) return null;
        for (TriviaOption o : options) {
            if (o.correct && o.blockPos != null) return o.blockPos;
        }
        return null;
    }

    /**
     * The BUTTON to right-click for the correct answer, which is not the same block as the answer pillar.
     *
     * <p>{@link #getCorrectAnswerPos} names the pillar (see the render note above): a plain smooth_stone block
     * that a right-click does nothing to. The answer is given by pressing any of the four stone buttons on its
     * sides, which is exactly what the capture holds - four wall buttons around each of the three pillars, at
     * the pillar's own height. Auto Quiz was clicking the pillar.
     *
     * @return the first button found on the correct pillar's four sides, or the pillar itself when the room
     *         has none there (so a room that does not match this shape still gets the old behavior rather
     *         than nothing at all)
     */
    public static BlockPos getCorrectAnswerButton(net.minecraft.world.level.Level level) {
        BlockPos pillar = getCorrectAnswerPos();
        if (pillar == null || level == null) return pillar;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos side = pillar.relative(d);
            if (level.getBlockState(side).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock) return side;
        }
        return pillar;
    }

    /** {@link #getCorrectAnswerButton(net.minecraft.world.level.Level)}, taking of the pillar's buttons the one nearest
     *  {@code eye} (a pillar has four; the one on the side he stands is the one in reach). */
    public static BlockPos getCorrectAnswerButton(net.minecraft.world.level.Level level, net.minecraft.world.phys.Vec3 eye) {
        BlockPos pillar = getCorrectAnswerPos();
        if (pillar == null || level == null || eye == null) return getCorrectAnswerButton(level);
        BlockPos b = buttonOf(level, pillar, eye);
        return b != null ? b : pillar;
    }

    /** The button on one of {@code pillar}'s four sides nearest {@code toward}, or null when it has none. */
    public static BlockPos buttonOf(net.minecraft.world.level.Level level, BlockPos pillar, net.minecraft.world.phys.Vec3 toward) {
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos side = pillar.relative(d);
            if (level.getBlockState(side).getBlock() instanceof net.minecraft.world.level.block.ButtonBlock) {
                double dist = net.minecraft.world.phys.Vec3.atCenterOf(side).distanceToSqr(toward);
                if (dist < bestD) {
                    bestD = dist;
                    best = side;
                }
            }
        }
        return best;
    }

    /** The three answer pillars (ⓐ, ⓑ, ⓒ) while he is in the Quiz room and they are worked out, else null. */
    public static List<BlockPos> answerPillars() {
        if (options[0].blockPos == null || options[1].blockPos == null || options[2].blockPos == null) return null;
        return List.of(options[0].blockPos, options[1].blockPos, options[2].blockPos);
    }

    /**
     * Forgets the question currently being shown, keeping the three answer positions.
     *
     * <p>Exactly what the real {@code "answered Question #N correctly!"} line does here, exposed so the dungeon
     * sim can ask a second question in the same room without faking that line. Hypixel always announces the
     * previous question as answered before asking the next one, so the solver has never had to cope with two
     * questions arriving back to back - and when the sim's Quiz hands out a new question after a wrong answer,
     * the previous question's {@code correct} flag was still set and TWO options lit up, with
     * {@link #getCorrectAnswerPos} returning whichever came first in the array rather than the right one.
     */
    public static void clearForNewQuestion() {
        for (TriviaOption option : options) {
            option.correct = false;
        }
        triviaAnswers = null;
        warnedThisQuestion = false;
        question = null;
        afterHeader = false;
        noAnswer = false;
        clickedOption = -1;
        java.util.Arrays.fill(optionText, null);
    }


    private static boolean warnedThisQuestion = false;
    private static int blockedClicks = 0;

    /**
     * Block Wrong Answers: true for his click on a block next to (Manhattan 1, which is
     * where each pillar's four buttons are) one of the two WRONG answer pillars, once the solver knows which is right.
     * Before the answer is known, and on the right pillar, nothing is blocked. Sneaking lets it through (the Tic Tac Toe
     * rule). The mixin then fails the click on the client, so nothing is sent.
     */
    public static boolean shouldBlockClick(BlockPos pos, boolean sneaking) {
        QuizSolverConfig cfg = QuizSolverConfig.getInstance();
        if (pos != null && noAnswer) {
            for (int i = 0; i < options.length; i++) {
                if (options[i].blockPos != null && options[i].blockPos.distManhattan(pos) <= 1) clickedOption = i;
            }
        }
        if (pos == null || !cfg.isBlockWrongAnswers() || !cfg.isEnabled() || triviaAnswers == null) return false;
        int correct = -1;
        int clicked = -1;
        for (int i = 0; i < options.length; i++) {
            BlockPos pillar = options[i].blockPos;
            if (pillar == null) return false;
            if (options[i].correct) {
                correct = i;
            }
            if (pillar.distManhattan(pos) <= 1) {
                clicked = i;
            }
        }
        if (correct < 0 || clicked < 0 || clicked == correct) return false;
        if (sneaking && cfg.isSneakOverride()) {
            LOGGER.info("[QuizSolver] wrong answer {} let through at {} - sneaking overrides Block Wrong Answers",
                    letterOf(clicked), pos.toShortString());
            return false;
        }
        blockedClicks++;
        LOGGER.info("[QuizSolver] Block Wrong Answers: click on answer {} at {} while {} is correct - not sent ({} blocked"
                + " so far)", letterOf(clicked), pos.toShortString(), letterOf(correct), blockedClicks);
        if (!warnedThisQuestion) {
            warnedThisQuestion = true;
            com.killer560.hub.util.ModChat.send("Quiz Solver", com.killer560.hub.util.ModChat.text("Blocked: "),
                    com.killer560.hub.util.ModChat.value(letterOf(clicked)),
                    com.killer560.hub.util.ModChat.text(" is the wrong answer, the right one is "),
                    com.killer560.hub.util.ModChat.good(letterOf(correct)),
                    com.killer560.hub.util.ModChat.dim(cfg.isSneakOverride() ? ". Sneak to click it anyway." : "."));
        }
        return true;
    }

    private static int wrongAnswers = 0;

    /** For the testkit: how many wrong-answer lines have cleared the highlight. */
    public static int wrongAnswers() { return wrongAnswers; }

    /** For the testkit: how many clicks Block Wrong Answers has dropped. */
    public static int blockedClicks() { return blockedClicks; }


    /** The text the Quiz Timer shows now, or null when there is nothing to time (no Quiz in progress). */
    public static String timerText() {
        if (!QuizState.inProgress() || LiveMapFeature.isInBoss()) return null;
        int q = QuizState.nextQuestion();
        if (QuizState.answerable()) return "\u00a7aQuiz " + q + "/3: answer now";
        long t = QuizState.ticksUntilAnswerable();
        if (t < 0) return null;
        return String.format(java.util.Locale.US, "\u00a7eQuiz %d/3: \u00a7f%.1fs", q, t / 20.0);
    }

    /** Quiz Timer (killer560, 2026-11-01: "a toggleable hud to show how long till you need to come back to answer"; the
     *  times are QuizState's, the 220/100 server ticks). */
    public static final class TimerHudElement extends BasicHud {
        public TimerHudElement() {
            super("quiz_timer", "Quiz Timer", 10, 180);
        }

        private static final String PREVIEW = "\u00a7eQuiz 2/3: \u00a7f3.4s";

        private static String shown() {
            String t = timerText();
            return t == null && com.killer560.hub.hud.HudVisibility.editorOpen() ? PREVIEW : t;
        }

        @Override
        public int width() {
            String t = shown();
            return net.minecraft.client.Minecraft.getInstance().font.width(t == null ? PREVIEW : t);
        }

        @Override
        public int height() { return com.killer560.hub.hud.HudText.ROW; }

        @Override
        public boolean isEnabledInSettings() {
            QuizSolverConfig cfg = QuizSolverConfig.getInstance();
            return cfg.isEnabledRaw() && cfg.isShowTimer();
        }

        @Override
        public void render(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y) {
            QuizSolverConfig cfg = QuizSolverConfig.getInstance();
            if (!cfg.isEnabled() || !cfg.isShowTimer() || com.killer560.hub.hud.HudVisibility.hidesHud()) return;
            String text = shown();
            if (text == null) return;
            timerDraws++;
            lastTimerText = text;
            com.killer560.hub.hud.HudSeen.markDrawn(id());
            graphics.text(net.minecraft.client.Minecraft.getInstance().font, text, x, y, 0xFFFFFFFF, true);
        }
    }

    private static int timerDraws = 0;
    private static String lastTimerText = null;

    /** For the testkit: how many frames the Quiz Timer has drawn. */
    public static int timerDraws() { return timerDraws; }

    /** For the testkit: the text the Quiz Timer last drew. */
    public static String lastTimerText() { return lastTimerText; }

    private static void reset() {
        for (TriviaOption option : options) {
            option.blockPos = null;
        }
        clearForNewQuestion();
    }
}
