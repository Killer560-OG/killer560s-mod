package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.AlphaServer;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.dungeon.DungeonModel;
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
 * Quiz solver. Oruo asks a trivia question in chat with 3 lettered options on fixed floor positions; the correct one is looked up in a
 * database ({@link QuizAnswers}), checked against what the Quiz itself has shown ({@link QuizFacts}) and highlighted. Never answers for you.
 */
public final class QuizSolverFeature {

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

    /** Answers the tables do not have (question line to the option text the player clicked when Oruo called it correct);
     *  they win over the bundled table until he calls them wrong. File killer560smod-quizsolver-learned.txt, one
     *  "question TAB answer" per line, never carried by a profile. */
    private static final Map<String, String> LEARNED = new java.util.LinkedHashMap<>();
    /** Alpha asks the same questions with some different answers, so an answer learned on one server never answers on the other. */
    private static final Map<String, String> LEARNED_ALPHA = new java.util.LinkedHashMap<>();
    private static final String ALPHA_TAG = "#alpha\t";
    /** The bundled tables' version when the file was written. */
    private static final String TABLES_TAG = "#tables\t";
    private static final String YEAR = "What SkyBlock year is it?";
    private static final String MINIONS = "How many unique minions are there?";
    /** Alpha's entry for a count that is not main's there and that nobody has proved: no answer, so main's is not shown either. */
    private static final List<String> UNKNOWN = List.of("?");
    /** Hypixel's join message: the latest update's name follows, then CLICK. */
    private static final String UPDATE = "Latest update: ";
    /** Above loadLearned: it reads HEADER while the class is still initializing. */
    private static final java.util.regex.Pattern HEADER = java.util.regex.Pattern.compile("(?i)(final )?question( #\\d+)?\\W*");
    static { loadLearned(); }
    private static final int MAX_LEARNED = 200;
    /** The question being asked, the three option texts, the option last clicked and whether no option matched. */
    private static String question;
    private static final String[] optionText = new String[3];
    private static int clickedOption = -1;
    private static long clickedAt;
    /** Oruo's verdict on a press comes within a few hundred ms; one later than this is not about it. */
    private static final int PRESS_MS = 2000;
    private static boolean noAnswer;
    /** The marked option can be wrong on this server: shown as a guess. */
    private static boolean unproved;
    /** The marked option is a real guess, or a count an update may have changed: Auto Quiz waits for Oruo's verdict on it. */
    private static boolean waitsVerdict;
    private static boolean afterHeader;

    private static String letterOf(int index) { return index == 0 ? "a" : index == 1 ? "b" : index == 2 ? "c" : "?"; }

    /** Auto Quiz is on; set by the Auto Puzzles module, which a picked jar may leave out. */
    public static volatile java.util.function.BooleanSupplier autoQuiz = () -> false;

    private QuizSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        QuizAnswers.refresh();
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a server line and re-add their own copy, which Fabric listeners never see.
        ChatObserver.subscribe(QuizSolverFeature::onMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("QuizSolverFeature", com.killer560.hub.util.FeatureBits.register("Quiz Solver tick", () -> QuizSolverConfig.getInstance().isEnabledRaw()), client -> {
            onTick();
        }));
        SolverEspRender.registerRender("Quiz Solver", () -> QuizSolverConfig.getInstance().isEnabledRaw(), QuizSolverFeature::onWorldRender);
    }

    private static java.nio.file.Path learnedFile() {
        return com.killer560.hub.util.ModPaths.config("killer560smod-quizsolver-learned.txt");
    }

    private static void loadLearned() {
        long tables = 0;
        try {
            java.nio.file.Path file = learnedFile();
            if (java.nio.file.Files.isRegularFile(file)) {
                for (String line : java.nio.file.Files.readAllLines(file)) {
                    if (QuizFacts.read(line)) continue;
                    if (line.startsWith(TABLES_TAG)) {
                        tables = Long.parseLong(line.substring(TABLES_TAG.length()));
                        continue;
                    }
                    boolean alpha = line.startsWith(ALPHA_TAG);
                    String body = alpha ? line.substring(ALPHA_TAG.length()) : line;
                    int tab = body.indexOf('\t');
                    Map<String, String> into = alpha ? LEARNED_ALPHA : LEARNED;
                    if (tab > 0 && into.size() < MAX_LEARNED && isQuestionLine(body.substring(0, tab))) {
                        into.put(body.substring(0, tab), body.substring(tab + 1));
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[QuizSolver] learned answers could not be read: {}", e.toString());
        }
        migrateAlpha(LEARNED, LEARNED_ALPHA, QuizAnswers.BUNDLED.main(), QuizAnswers.BUNDLED.alpha());
        if (tables < QuizAnswers.BUNDLED_VERSION) {
            // A newer jar's answer was checked after the learned one.
            LEARNED.keySet().removeIf(q -> QuizFacts.oneAnswer(q) && answered(QuizAnswers.BUNDLED.main(), q));
            LEARNED_ALPHA.keySet().removeIf(q -> QuizFacts.oneAnswer(q) && answered(QuizAnswers.BUNDLED.alpha(), q));
        }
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

    private static boolean answered(Map<String, List<String>> table, String line) {
        List<String> answers = tableAnswers(table, line);
        return answers != null && !answers.equals(UNKNOWN);
    }

    /** The answers for a question line on the given server: (alpha only) the alpha table, then the main table; that
     *  server's learned answer beats the jar's but not a website correction of it. Null when none knows it. Public for
     *  the testkit. */
    public static List<String> answersFor(String line, boolean alpha) {
        QuizAnswers.Tables live = QuizAnswers.live();
        List<String> found = alpha ? tableAnswers(live.alpha(), line) : null;
        List<String> shipped = tableAnswers(found != null ? QuizAnswers.BUNDLED.alpha() : QuizAnswers.BUNDLED.main(), line);
        if (found == null) found = tableAnswers(live.main(), line);
        // Hypixel's public item list is main's, and it has every minion the day an update adds one.
        int minions = !alpha && line.equals(MINIONS) ? com.killer560.hub.itembrowser.SkyblockItemRepository.minionCount() : 0;
        if (minions > 0) found = List.of(minions + " Minions");
        String learned = (alpha ? LEARNED_ALPHA : LEARNED).get(line);
        if (learned == null || found != null && !found.equals(shipped) && !found.equals(UNKNOWN)) return found;
        if (found == null || QuizFacts.oneAnswer(line)) return List.of(learned);
        List<String> all = new java.util.ArrayList<>(found);
        all.add(learned);
        return all;
    }

    /** Oruo's centered "Question #1" header in front of the question: never the question. Public for the testkit. */
    public static boolean isHeaderLine(String line) {
        return HEADER.matcher(line.trim()).matches();
    }

    /** A real quiz question ends in a question mark (or is a table key); the stash reminder, headers and a player's chat are not. */
    public static boolean isQuestionLine(String line) {
        String t = line.trim();
        return !isHeaderLine(t) && t.indexOf(':') < 0 && (t.endsWith("?") || tableAnswers(QuizAnswers.live().main(), t) != null
                || tableAnswers(QuizAnswers.live().alpha(), t) != null);
    }

    /** Oruo judged his own press: that option is now proved right, or wrong, on this server. */
    private static void verdict(boolean alpha, QuizFacts facts, boolean right) {
        String text = clickedOption < 0 || System.currentTimeMillis() - clickedAt > PRESS_MS ? null : optionText[clickedOption];
        if (text == null || question == null || question.equals(YEAR)) {
            if (noAnswer) LOGGER.info("[QuizSolver] not learned: question={} clicked={}", question, clickedOption);
        } else if (right) {
            learn(alpha, question, text);
        } else {
            facts.wrong(question, text, java.util.Arrays.stream(optionText).filter(java.util.Objects::nonNull).toList());
            boolean dropped = (alpha ? LEARNED_ALPHA : LEARNED).remove(question, text);
            LOGGER.info("[QuizSolver] wrong on {}: \"{}\" -> \"{}\"{}", alpha ? "alpha" : "main", question, text,
                    dropped ? ", the learned answer is dropped" : "");
            save();
        }
    }

    /** Keeps an answer Oruo called correct on one server; one that server's table already gives is only noted as proved. Public for the testkit. */
    public static void learn(boolean alpha, String q, String answer) {
        if (!isQuestionLine(q)) return;
        QuizFacts.of(alpha).right(q, answer);
        List<String> table = tableAnswers(alpha ? QuizAnswers.live().alpha() : QuizAnswers.live().main(), q);
        Map<String, String> into = alpha ? LEARNED_ALPHA : LEARNED;
        if (table != null && table.contains(answer)) {
            if (QuizFacts.oneAnswer(q)) into.remove(q);
        } else {
            into.put(q, answer);
            if (into.size() > MAX_LEARNED) into.remove(into.keySet().iterator().next());
            LOGGER.info("[QuizSolver] learned on {}: \"{}\" -> \"{}\"", alpha ? "alpha" : "main", q, answer);
        }
        save();
    }

    private static void save() {
        StringBuilder sb = new StringBuilder(TABLES_TAG).append(QuizAnswers.BUNDLED_VERSION).append('\n');
        LEARNED.forEach((k, v) -> sb.append(k).append('\t').append(v).append('\n'));
        LEARNED_ALPHA.forEach((k, v) -> sb.append(ALPHA_TAG).append(k).append('\t').append(v).append('\n'));
        QuizFacts.MAIN.write(sb);
        QuizFacts.ALPHA.write(sb);
        String text = sb.toString();
        com.killer560.hub.shared.SharedWriter.submit(() -> {
            try {
                java.nio.file.Files.writeString(com.killer560.hub.util.ModPaths.forWrite(learnedFile()), text);
            } catch (Exception e) {
                LOGGER.warn("[QuizSolver] learned answers could not be saved: {}", e.toString());
            }
        });
    }

    /** All three options are shown, none matches a known answer and Auto Quiz was off: the player answers this one. For the testkit. */
    public static boolean noKnownAnswer() { return noAnswer; }

    /** For Auto Quiz, turned on after such a question was asked: it guesses then too, instead of standing at the Quiz. */
    public static void guessNow() {
        if (!noAnswer) return;
        noAnswer = false;
        boolean alpha = AlphaServer.isHere();
        settle(alpha, DungeonState.simActive() ? null : QuizFacts.of(alpha));
    }

    private static void onTick() {
        if (!QuizSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (lastRoomEntry != null || triviaAnswers != null || options[0].blockPos != null) {
                LOGGER.info("[QuizSolver] solver idle: enabled={} inDungeon={} inBoss={} - question and positions cleared",
                        QuizSolverConfig.getInstance().isEnabled(), DungeonState.isInDungeon(), DungeonModel.isInBoss());
                LOG.roomKey = "none";
                lastRoomEntry = null;
                reset();
            }
            return;
        }
        QuizAnswers.refresh();
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            if (QuizState.inProgress() || QuizState.answerPending()) {
                // Oruo asks the next question wherever he is: a question asked in another room must still be known on return.
                // Pillar positions stay, so the highlight also draws outside the room.
                if (!"none".equals(LOG.roomKey) || (current != null && "Quiz".equals(current.name))) {
                    LOGGER.info("[QuizSolver] room changed to {} while the quiz is in progress ({}): keeping the question"
                                    + " (answers known={}), keeping pillar positions",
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
        int[] clayAndRotation = DungeonModel.currentRoomClayAndRotation();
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

    /** Delegates to {@link PuzzleCoords#real}, which carries the sim's floor shift. */
    private static BlockPos realPos(int x, int y, int z, int[] clayAndRotation) {
        return PuzzleCoords.real(x, y, z, clayAndRotation);
    }

    /** The marked answer is safe to leave on: proved on this server, or only unconfirmed on a question whose answer no update changes. */
    public static boolean answerProved() { return !unproved || !waitsVerdict; }

    private static void onMessage(Component message) {
        String line = ChatObserver.strip(message);
        if (line.startsWith(UPDATE) && !AlphaServer.isHere()) {
            String name = line.substring(UPDATE.length()).replace("CLICK", "").trim();
            if (!name.isEmpty() && name.length() <= 60 && QuizFacts.MAIN.update(name)) save();
        }
        if (!QuizSolverConfig.getInstance().isEnabled() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) return;
        boolean alpha = AlphaServer.isHere();
        handle(line, alpha, DungeonState.simActive() ? null : QuizFacts.of(alpha));
    }

    /** One chat line of the Quiz on the given server. Public for the testkit. */
    public static void handleLine(String msg, boolean alpha) { handle(msg, alpha, QuizFacts.of(alpha)); }

    /** @param facts what that server's Quiz has shown, or null in the dungeon sim: it asks from our own table, so it proves nothing. */
    private static void handle(String msg, boolean alpha, QuizFacts facts) {
        // Oruo's three lock lines open a new question (clears the options on each): nothing
        // known about the last one applies to the next.
        String whole = msg.trim();
        if (whole.isEmpty()) return;
        if (whole.equals(QuizState.INTRO) || whole.equals(QuizState.SECOND) || whole.equals(QuizState.THIRD)) {
            LOGGER.info("[QuizSolver] new question line from Oruo - previous answers and highlight cleared ({})",
                    whole.equals(QuizState.INTRO) ? "intro" : whole.equals(QuizState.SECOND) ? "question 2" : "question 3");
            clearForNewQuestion();
            return;
        }

        // Only his own answer teaches: after a teammate's, the button he clicked says nothing.
        String me = net.minecraft.client.Minecraft.getInstance().getUser().getName();
        // Oruo's wrong-answer line fails the puzzle; the answer it shows is of no use any more.
        java.util.regex.Matcher wrong = QuizState.WRONG.matcher(whole);
        if (wrong.matches()) {
            boolean shown = getCorrectAnswerPos() != null;
            if (facts != null && wrong.group(1).equals(me)) verdict(alpha, facts, false);
            clearForNewQuestion();
            wrongAnswers++;
            LOGGER.info("[QuizSolver] wrong answer line from Oruo - highlight removed (was shown: {})", shown);
            return;
        }

        if (whole.startsWith(QuizState.PREFIX) && whole.endsWith("correctly!")) {
            if (facts != null && whole.contains(": " + me + " answered ")) verdict(alpha, facts, true);
            if (whole.contains("answered the final question")) {
                LOGGER.info("[QuizSolver] final question answered - solver reset, puzzle done");
                reset();
                return;
            }
            if (whole.contains("answered Question #")) {
                LOGGER.info("[QuizSolver] question answered - highlight and answers cleared until the next question");
                // The next question's answers aren't known yet - don't match its options against the old answers.
                clearForNewQuestion();
            }
        }

        int slot = "\u24d0\u24d1\u24d2".indexOf(Character.toLowerCase(whole.charAt(0)));
        if (slot >= 0) {
            afterHeader = false;
            optionText[slot] = whole.substring(1).trim();
            // The whole text: "5 Fairy Souls" is not "15 Fairy Souls".
            options[slot].correct = triviaAnswers != null && triviaAnswers.contains(optionText[slot]);
            if (slot == 2) settle(alpha, facts);
            return;
        }
        if (isHeaderLine(whole)) {
            afterHeader = true;
            return;
        }
        // The question is the first such line after Oruo's "Question #N" header; a stash reminder or other centered line before it is ignored.
        if (question == null && afterHeader && isQuestionLine(whole)) {
            question = whole;
            afterHeader = false;
        }
        // Oruo's question is a server line with nothing in front, so a party/guild/DM line quoting one cannot overwrite the answers.
        List<String> known = whole.equals(YEAR) ? List.of("Year " + ((QuizAnswers.now() / 1000L - 1560276000L) / 446400L + 1))
                : facts == null ? tableAnswers(QuizAnswers.live().main(), whole) : answersFor(whole, alpha);
        if (known != null) {
            question = whole;
            triviaAnswers = known;
            LOGGER.info("[QuizSolver] question recognized: \"{}\" -> accepted answer(s) {}", whole, known);
        }
    }

    /** Whether our answer can be wrong here: a count that an update may have changed, or on alpha main's answer that Oruo has not confirmed there. */
    private static boolean guess(boolean alpha, QuizFacts facts) {
        return !facts.checked() && (question.startsWith("How many") || alpha && !answered(QuizAnswers.live().alpha(), question)
                && !java.util.Arrays.asList(optionText).contains(LEARNED_ALPHA.get(question)));
    }

    /** The options are in: leaves the one right option marked, or guesses one for Auto Quiz, or says that none is known. */
    private static void settle(boolean alpha, QuizFacts facts) {
        List<String> can = java.util.Arrays.stream(optionText).filter(java.util.Objects::nonNull).toList();
        if (facts != null && question != null && !question.equals(YEAR) && optionText[0] != null && optionText[1] != null) {
            can = facts.narrow(question, List.of(optionText));
            if (can.size() == 1) triviaAnswers = can;
            for (int i = 0; i < options.length; i++) {
                options[i].correct = triviaAnswers != null && triviaAnswers.contains(optionText[i]) && can.contains(optionText[i]);
            }
            unproved = can.size() > 1 && guess(alpha, facts);
            LOGGER.info("[QuizSolver] can still be right on {}: {}", alpha ? "alpha" : "main", can);
            save();
        }
        int marked = 0;
        int index = -1;
        for (int i = 0; i < options.length; i++) {
            if (!options[i].correct) continue;
            marked++;
            index = i;
        }
        boolean guessed = false;
        if (autoQuiz.getAsBoolean()) {
            // Auto Quiz presses something: a marked option before an unmarked one, never one Oruo called wrong while another is left.
            List<String> ours = new java.util.ArrayList<>();
            for (int i = 0; i < options.length; i++) if (options[i].correct) ours.add(optionText[i]);
            List<String> open = facts == null || question == null ? can : facts.unmissed(question, can);
            if (marked != 1 || !open.contains(optionText[index])) {
                List<String> pool = ours.stream().filter(open::contains).toList();
                String pick = (pool.isEmpty() ? open : pool).getFirst();
                for (int i = 0; i < options.length; i++) options[i].correct = false;
                index = java.util.Arrays.asList(optionText).indexOf(pick);
                options[index].correct = true;
                if (triviaAnswers == null || !triviaAnswers.contains(pick)) triviaAnswers = List.of(pick);
                marked = 1;
                unproved = guessed = true;
                com.killer560.hub.util.ModChat.log("Quiz Solver", com.killer560.hub.util.ModChat.text("Guessing "),
                        com.killer560.hub.util.ModChat.value(letterOf(index)), com.killer560.hub.util.ModChat.dim(" for \"" + question + "\"."));
            }
        }
        if (marked == 1) {
            // Alpha has only ever differed from main in counts, so any other table answer is as good there.
            waitsVerdict = guessed || question != null && question.startsWith("How many");
            BlockPos pillar = options[index].blockPos;
            LOGGER.info("[QuizSolver] solution: option {} \"{}\" is {} - pillar {}", letterOf(index), optionText[index], guessed ? "a guess" : unproved ? "likely" : "correct",
                    pillar == null ? "not placed yet (not in the Quiz room / clay unknown)" : pillar.toShortString());
            if (unproved && !guessed) {
                com.killer560.hub.util.ModChat.send("Quiz Solver", com.killer560.hub.util.ModChat.value(letterOf(index)),
                        com.killer560.hub.util.ModChat.text(" is likely, but not proved "),
                        com.killer560.hub.util.ModChat.dim(alpha ? "on alpha yet." : "since the last SkyBlock update."));
            }
            return;
        }
        // Oruo offers one right answer: with two marked, one of ours is out of date.
        for (TriviaOption option : options) option.correct = false;
        unproved = false;
        if (noAnswer) return;
        noAnswer = true;
        LOGGER.info("[QuizSolver] no option matches a known answer for \"{}\" (known {})", question, triviaAnswers);
        com.killer560.hub.util.ModChat.send("Quiz Solver", com.killer560.hub.util.ModChat.bad("No known answer"),
                com.killer560.hub.util.ModChat.dim(" - answer this one yourself, the solver learns it if it is right."));
    }

    private static void onWorldRender(LevelRenderContext context) {
        if (!QuizSolverConfig.getInstance().isEnabled() || triviaAnswers == null) return;
        for (TriviaOption option : options) {
            if (!option.correct || option.blockPos == null) continue;
            // The block itself, not the one under it: these coordinates name the pillars Oruo's answer buttons hang off.
            // A guess is yellow, whatever color he picked for the answer.
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.QUIZ, unproved ? -1 : 0, context, new AABB(option.blockPos),
                    unproved ? 1.0f : 0.2f, unproved ? 0.85f : 1.0f, unproved ? 0.1f : 0.3f, 2f);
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
     * The button to right-click for the correct answer (one of the four stone buttons on the pillar's sides).
     *
     * @return the first button found, or the pillar itself when the room has none there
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

    /** Forgets the question currently shown, keeping the three answer positions; lets the sim ask a second question in the same room. */
    public static void clearForNewQuestion() {
        for (TriviaOption option : options) {
            option.correct = false;
        }
        triviaAnswers = null;
        warnedThisQuestion = false;
        question = null;
        afterHeader = false;
        noAnswer = false;
        unproved = false;
        clickedOption = -1;
        clickedAt = 0;
        java.util.Arrays.fill(optionText, null);
    }


    private static boolean warnedThisQuestion = false;
    private static int blockedClicks = 0;

    /**
     * Block Wrong Answers: true for his click next to one of the two WRONG answer pillars, once the answer is known. Sneaking lets it through.
     * The mixin then fails the click on the client.
     */
    public static boolean shouldBlockClick(BlockPos pos, boolean sneaking) {
        QuizSolverConfig cfg = QuizSolverConfig.getInstance();
        if (pos == null) return false;
        int correct = -1;
        int clicked = -1;
        for (int i = 0; i < options.length; i++) {
            if (options[i].correct) correct = i;
            if (options[i].blockPos != null && options[i].blockPos.distManhattan(pos) <= 1) clicked = i;
        }
        if (clicked < 0) return false;
        // A guess blocks nothing: he may know better.
        if (correct < 0 || clicked == correct || unproved || triviaAnswers == null || !cfg.isBlockWrongAnswers() || !cfg.isEnabled()) {
            notePress(clicked);
            return false;
        }
        if (sneaking && cfg.isSneakOverride()) {
            LOGGER.info("[QuizSolver] wrong answer {} let through at {} - sneaking overrides Block Wrong Answers",
                    letterOf(clicked), pos.toShortString());
            notePress(clicked);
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

    /** His press on a pillar. With two pillars pressed close together Oruo's next line could be about either, so it counts for none. */
    private static void notePress(int i) {
        long now = System.currentTimeMillis();
        clickedOption = now - clickedAt > PRESS_MS || clickedOption == i ? i : -2;
        clickedAt = now;
    }

    private static int wrongAnswers = 0;

    /** For the testkit: how many wrong-answer lines have cleared the highlight. */
    public static int wrongAnswers() { return wrongAnswers; }

    /** For the testkit: how many clicks Block Wrong Answers has dropped. */
    public static int blockedClicks() { return blockedClicks; }


    /** The text the Quiz Timer shows now, or null when there is nothing to time (no Quiz in progress). */
    public static String timerText() {
        if (!QuizState.inProgress() || DungeonModel.isInBoss()) return null;
        int q = QuizState.nextQuestion();
        if (QuizState.answerable()) return "\u00a7aQuiz " + q + "/3: answer now";
        long t = QuizState.ticksUntilAnswerable();
        if (t < 0) return null;
        return String.format(java.util.Locale.US, "\u00a7eQuiz %d/3: \u00a7f%.1fs", q, t / 20.0);
    }

    /** Quiz Timer: the times are QuizState's (220/100 server ticks). */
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
