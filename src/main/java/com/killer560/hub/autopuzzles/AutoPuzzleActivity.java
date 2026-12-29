package com.killer560.hub.autopuzzles;

import net.minecraft.client.Minecraft;

/**
 * Whether an auto puzzle is working right now, for the automation that would otherwise move him in the middle of it
 * (killer560, 2026-10-14: "auto clear related things need to realize when an auto puzzle is working to stop making it
 * etherwarp back to the start"). Auto Routes does not arm, and Auto Secret, Dungeon Autopilot and Auto Clear hold where
 * they are, while this reads true; they carry on once it has been quiet for {@link #GRACE_TICKS}.
 * <p>
 * Every auto marks itself here on each tick it drives him: the free camera every turning auto holds for its whole run
 * ({@link FreeCam#keep}), Auto Boulder while it acts, Auto Tic Tac Toe while it walks or takes the chest, and every
 * click, use or map walk an auto sends through {@link AutoPuzzleUtil}.
 */
public final class AutoPuzzleActivity {

    /** Quiet ticks after the last mark before the puzzle counts as no longer working. Covers the gaps inside a run
     *  where an auto is waiting on the puzzle (Tic Tac Toe's reply, a box settling) without marking. */
    public static final int GRACE_TICKS = 40;

    private static int ticks;
    private static int lastMark = Integer.MIN_VALUE / 2;
    private static String what = "";
    /** util/ServerLag at the last mark: a server stall since then (the puzzle's answer is late) extends the grace. */
    private static long markLag;
    private static Object level;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autopuzzles");
    /** Logging only: the tick the current working spell began. */
    private static int spellStart = 0;

    private AutoPuzzleActivity() {
    }

    /** Once per client tick, from {@link AutoPuzzlesFeature}: the clock, and a world change forgets the last mark. */
    static void tick(Minecraft client) {
        ticks++;
        if (client.level != level) {
            level = client.level;
            lastMark = Integer.MIN_VALUE / 2;
            answerDueUntil = lastMark;
            solvedRooms.clear();
            endedRooms.clear();
            failedRooms.clear();
            failTicks.clear();
            gaveUpRooms.clear();
            pendingConfirm = null;
            revokedRoom = null;
        }
        if (pendingConfirm == null) {
            return;
        }
        if (pendingConfirm.getAsBoolean()) {
            LOGGER.info("[AutoPuzzles] Activity: the last step in '{}' was answered {} tick(s) after it", pendingRoom,
                    ticks - pendingSince);
            pendingConfirm = null;
        } else if (ticks - pendingSince > pendingWindow + com.killer560.hub.util.ServerLag.ticksSince(pendingLag)) {
            LOGGER.info("[AutoPuzzles] Activity: the last step in '{}' got no answer in {} tick(s) - not done after all",
                    pendingRoom, ticks - pendingSince);
            revoke();
        }
    }

    private static void revoke() {
        endedRooms.remove(pendingRoom);
        revokedRoom = pendingRoom;
        pendingConfirm = null;
    }

    /** Through this tick only the answer to an auto's last click is due ({@link #lastClickSent}). */
    private static int answerDueUntil = Integer.MIN_VALUE / 2;

    /**
     * The click a puzzle ends on (or an answer at the Quiz) went out this tick: nothing of the auto's own goes for
     * {@code window} ticks, only the server's answer comes, so Auto Secret may press the next trip's sneak meanwhile (told
     * at once: its own START ran before this click).
     */
    static void lastClickSent(int window) {
        answerDueUntil = ticks + window;
        lastClickListener.run();
    }

    private static Runnable lastClickListener = () -> { };

    public static void onLastClick(Runnable listener) {
        lastClickListener = listener;
    }

    /** Only the server's answer to the auto's last click is still out ({@link #lastClickSent}). */
    public static boolean onlyAnswerLeft() {
        return ticks <= answerDueUntil;
    }

    private static java.util.function.Consumer<net.minecraft.world.phys.Vec3> lastStepListener = spot -> { };

    /** Told where he will be as the auto's last step goes, a few ticks before it (Auto Secret: plan the trip after it). */
    public static void onLastStep(java.util.function.Consumer<net.minecraft.world.phys.Vec3> listener) {
        lastStepListener = listener;
    }

    static void lastStepFrom(net.minecraft.world.phys.Vec3 spot) {
        lastStepListener.accept(spot);
    }

    /** The listener {@link #ended} tells, in the same tick (Auto Secret: leave the puzzle in this tick's input). */
    private static Runnable endListener = () -> { };

    public static void onEnded(Runnable listener) {
        endListener = listener;
    }

    /** The auto stopped between two parts of its run because it was asked to ({@code why}, logged): told like an end, but the
     *  puzzle is not marked ended. */
    static void paused(String why) {
        release(why);
        endListener.run();
    }

    /** A last step sent but not yet answered ({@link #endedPending}): what answers it, its room, tick and window. */
    private static java.util.function.BooleanSupplier pendingConfirm;
    private static String pendingRoom;
    private static int pendingSince;
    private static int pendingWindow;
    private static long pendingLag;
    /** The room whose pending last step went unanswered, until {@link #takeRevoked} reads it. */
    private static String revokedRoom;

    /**
     * The auto has SENT its last step and only the server's answer is left (Creeper Beams' last hit: killer560, 2026-11-29:
     * "creeper beams still didnt insta etherwarp the tick it hit the last block"): ended now, so the next trip goes while
     * the answer is on its way; {@code confirmed} is asked every tick, and with no answer within {@code window} ticks (and
     * any server stall since) the end is taken back and {@link #takeRevoked} says so, so the puzzle is gone back to.
     */
    static void endedPending(java.util.function.BooleanSupplier confirmed, int window) {
        com.killer560.hub.roomdatabase.RoomEntry room = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        pendingRoom = room == null ? null : room.name;
        pendingConfirm = pendingRoom == null ? null : confirmed;
        pendingSince = ticks;
        pendingWindow = window;
        pendingLag = com.killer560.hub.util.ServerLag.mark();
        ended();
    }

    /** A last step is sent and not yet answered. */
    public static boolean endPending() {
        return pendingConfirm != null;
    }

    /** The room of the sent, not yet answered last step, or null. */
    public static String pendingRoom() {
        return pendingConfirm == null ? null : pendingRoom;
    }

    /** Whether {@code room}'s ended last step went unanswered since the last call (read once). */
    public static boolean takeRevoked(String room) {
        if (room == null || !room.equals(revokedRoom)) {
            return false;
        }
        revokedRoom = null;
        return true;
    }

    /**
     * Hypixel's own "solved" line, the tick it arrives: {@code PUZZLE SOLVED! <player> tied Tic Tac Toe! Good job!} (his
     * Mod Only Test log, 22:28:37). The rest of the line names the puzzle in its own words, so only the shape is matched:
     * anchored, the player a real name group (a rank tag allowed before it, as on the PUZZLE FAIL! line), every part
     * bounded - another player's chat line cannot be read as it (chat lines start with their sender).
     */
    private static final java.util.regex.Pattern SOLVED = java.util.regex.Pattern.compile(
            "^PUZZLE SOLVED! (?:\\[[^\\]]{1,20}\\] )?([A-Za-z0-9_]{1,16}) ([^!]{1,80})! Good job!$");
    /** Rooms whose puzzle Hypixel said HE solved, this world, with the client tick it said so. */
    private static final java.util.Map<String, Integer> solvedRooms = new java.util.HashMap<>();

    /**
     * The room a solved line is about. Its own words name it ("tied Tic Tac Toe", "wasn't fooled by Baxter"): Tic Tac Toe's comes three
     * seconds after his last move, with him rooms away. One that names none: the room he just left on a sent last step, else his own.
     */
    private static String solvedRoom(String words) {
        String named = words.startsWith("wasn't fooled by ") ? "Three Weirdos" : words.substring(words.indexOf(' ') + 1);
        if (AutoPuzzlesFeature.isPuzzleRoom(named)) {
            return named;
        }
        com.killer560.hub.roomdatabase.RoomEntry here = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        return pendingRoom() != null ? pendingRoom() : here == null ? null : here.name;
    }

    /** ChatObserver listener (registered by AutoPuzzlesFeature): files the line under the room it is about. */
    static void onChat(net.minecraft.network.chat.Component message) {
        String text = com.killer560.hub.util.ChatObserver.strip(message);
        String failer = com.killer560.hub.architect.ArchitectDraftFeature.failer(text);
        if (failer != null) {
            Minecraft mc = Minecraft.getInstance();
            com.killer560.hub.roomdatabase.RoomEntry in = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
            if (mc.player != null && failer.equalsIgnoreCase(mc.player.getGameProfile().name()) && "Quiz".equals(pendingRoom())) {
                puzzleFailed(mc, "Quiz"); // left on the press of an answer that was wrong
            } else if (mc.player != null && failer.equalsIgnoreCase(mc.player.getGameProfile().name()) && in != null) {
                puzzleFailed(mc, in.name);
            } else if (mc.player != null && failer.equalsIgnoreCase(mc.player.getGameProfile().name())) {
                LOGGER.info("[AutoPuzzles] Restart: he failed a puzzle but the room under him is unknown - not restarted");
            }
            return;
        }
        if (text != null && text.startsWith("You used the Architect's First Draft to reset ")) {
            handReset();
            return;
        }
        if (text == null || !text.startsWith("PUZZLE SOLVED! ")) {
            return;
        }
        java.util.regex.Matcher m = SOLVED.matcher(text.trim());
        Minecraft client = Minecraft.getInstance();
        if (!m.matches() || client.player == null || !m.group(1).equals(client.player.getGameProfile().name())) {
            LOGGER.info("[AutoPuzzles] Activity: a PUZZLE SOLVED line not filed - {}", !m.matches()
                    ? "not the server's line shape" : client.player == null ? "no player" : "solved by another player");
            return;
        }
        String room = solvedRoom(m.group(2));
        if (room != null) {
            solvedRooms.put(room, ticks);
            failedRooms.remove(room);
            LOGGER.info("[AutoPuzzles] Activity: Hypixel says he solved '{}' (tick {})", room, ticks);
        } else {
            LOGGER.info("[AutoPuzzles] Activity: his PUZZLE SOLVED line came with no room under him - not filed");
        }
    }

    /** Rooms whose puzzle HE failed this world and that have not been reset since. */
    private static final java.util.Set<String> failedRooms = new java.util.HashSet<>();
    /** The tick of each room's last fail, so one fail told twice is one, while the next real fail always counts. */
    private static final java.util.Map<String, Integer> failTicks = new java.util.HashMap<>();
    private static final int SAME_FAIL_TICKS = 40;

    /** He failed the puzzle of {@code room} (Hypixel's fail line naming him, or the sim saying so): the room is not
     *  done, whatever its auto was about to call it, and Auto Restart Failed Puzzles may take it from here. A fail
     *  always counts unless the same room failed in the last two seconds: a room he reset by hand (or that was reset
     *  with Auto Restart off) used to stay latched failed, and every later fail of it was dropped without a word
     *  (blazereset-1203: three Lower Blaze fails, no restart, no solver after the last). */
    static void puzzleFailed(Minecraft client, String room) {
        if (room == null) {
            return;
        }
        Integer last = failTicks.put(room, ticks);
        if (last != null && ticks - last < SAME_FAIL_TICKS && !PuzzleRestart.drafted(room)) {
            return;
        }
        failedRooms.add(room);
        LOGGER.info("[AutoPuzzles] Activity: he failed the puzzle in '{}' (tick {})", room, ticks);
        if ("Quiz".equals(room) && room.equals(pendingRoom())) {
            revoke();
        }
        PuzzleRestart.begin(client, room);
    }

    /** The fail that came in while the draft was still being used up: already logged as one, restarted now. */
    static void stillFailed(Minecraft client, String room) {
        failTicks.put(room, ticks);
        failedRooms.add(room);
        PuzzleRestart.begin(client, room);
    }

    /** Hypixel's "You used the Architect's First Draft to reset ..." (he did, or the mod did): the room he stands in
     *  is no longer failed, and a restart still fetching or using a draft is no longer needed. */
    /** A draft reset {@code room}: its next fail always counts. */
    static void reset(String room) {
        failedRooms.remove(room);
        failTicks.remove(room);
    }

    private static void handReset() {
        com.killer560.hub.roomdatabase.RoomEntry in = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        if (in != null && in.name != null) {
            reset(in.name);
            PuzzleRestart.handReset(in.name);
        }
    }

    /** The sim's fail (it sends no chat line), from any thread. */
    public static void simFailed(String room) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> puzzleFailed(client, room));
    }

    /** The room whose auto waits for him to move, which only Etherwarp Reposition (off) could do for him. */
    private static String stuckRoom;
    private static int stuckFrom;
    private static int stuckLast;
    private static final int STUCK_TICKS = 10;

    /**
     * An auto says so on every tick of such a wait; with the setting on it is no such wait. Its camera goes back to him:
     * a held one marks the auto as working on every tick, and everything else holds for a working auto.
     */
    static void waitsForHim(FreeCam camera) {
        com.killer560.hub.roomdatabase.RoomEntry room = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        if (room == null || AutoPuzzlesConfig.getInstance().isEtherwarpReposition()) {
            return;
        }
        if (!room.name.equals(stuckRoom) || ticks - stuckLast > 2) {
            stuckRoom = room.name;
            stuckFrom = ticks;
        }
        stuckLast = ticks;
        if (stuckLast - stuckFrom >= STUCK_TICKS) {
            camera.release(Minecraft.getInstance().player);
        }
    }

    /** Whether the auto of {@code room} has stood waiting for him, for lack of Etherwarp Reposition. */
    public static boolean stuckWithoutReposition(String room) {
        return room != null && room.equals(stuckRoom) && ticks - stuckLast <= 2 && stuckLast - stuckFrom >= STUCK_TICKS;
    }

    /** Rooms whose auto gave up on the puzzle this world, with how many times. */
    private static final java.util.Map<String, Integer> gaveUpRooms = new java.util.HashMap<>();

    /** The auto of {@code room} does nothing more there this visit and the puzzle is not done: an end like any other. */
    static void gaveUp(String room) {
        gaveUpRooms.merge(room, 1, Integer::sum);
        ended(room, true);
    }

    /** Whether the last end of {@code room}'s auto was a {@link #gaveUp}. */
    public static boolean endedUndone(String room) {
        End end = endedRooms.get(room);
        return end != null && end.undone();
    }

    /** The auto of {@code room} ended its last step, done, within the last {@code within} ticks. */
    public static boolean endedDoneWithin(String room, int within) {
        End end = endedRooms.get(room);
        return end != null && !end.undone() && ticks - end.tick() <= within;
    }

    /** Whether the auto of {@code room} gave up on it twice this world: Autopilot comes back once, then leaves it to him. */
    public static boolean gaveUpTwice(String room) {
        return gaveUpRooms.getOrDefault(room, 0) >= 2;
    }

    /** Whether he failed {@code room}'s puzzle this world with no reset or solve since. */
    public static boolean failedByHim(String room) {
        return room != null && failedRooms.contains(room);
    }

    /** The failed puzzle of {@code room} was reset (an Architect's First Draft used). */
    static void resetDone(String room) {
        failedRooms.remove(room);
    }

    /** Whether Hypixel's "PUZZLE SOLVED!" line for him about {@code room} came, this world. */
    public static boolean solvedByHim(String room) {
        return room != null && solvedRooms.containsKey(room);
    }

    /** The tag every click, use and map walk sent through {@link AutoPuzzleUtil} marks with. */
    static final String GENERIC = PuzzleHooks.GENERIC;

    /**
     * An auto puzzle is driving him this tick. Public for the testkit, which stands in for a puzzle with it.
     * <p>
     * The name is the one the working spell began with, upgraded once from the generic {@link #GENERIC} to the first
     * auto that names itself, and kept until the spell ends: several marks land in one tick (Ice Path's chest step marks
     * "Ice Path", its free camera "Ice Path chest", its click "Puzzles"), and taking the last of them made the name
     * alternate tick by tick - and every reader that says the name once per change (Autopilot's "Waiting for ... to
     * finish" in his chat, Auto Routes' "Arming: inert" line) said it twenty times a second (killer560, 2026-10-15).
     */
    public static void note(String tag) {
        String t = tag == null ? "" : tag;
        boolean wasWorking = isWorking();
        if (!wasWorking) {
            spellStart = ticks;
            LOGGER.info("[AutoPuzzles] Activity: an auto puzzle is working ({}) - other automation holds, tick={}", t,
                    ticks);
        } else if (GENERIC.equals(what) && !t.isEmpty() && !GENERIC.equals(t)) {
            LOGGER.debug("[AutoPuzzles] Activity: working spell named {} (was {})", t, what);
        }
        if (!isWorking() || what.isEmpty() || (GENERIC.equals(what) && !t.isEmpty() && !GENERIC.equals(t))) {
            what = t;
        }
        lastMark = ticks;
        markLag = com.killer560.hub.util.ServerLag.mark();
    }

    /**
     * The working spell ends now because the player is leaving the puzzle mid-run on purpose ({@code why}, logged), not
     * because its last step is done: the puzzle is not marked ended. A Tic Tac Toe gap's room clear stood 16-53 ticks
     * behind the grace of the board's last click (acwait-1203).
     */
    public static void release(String why) {
        if (why != null && isWorking()) {
            LOGGER.info("[AutoPuzzles] Activity: {} released - {} (spell of {} tick(s))", what(), why, ticks - spellStart);
        }
        lastMark = Integer.MIN_VALUE / 2;
    }

    /**
     * The auto's last step is over (its reward chest claimed): the working spell ends now, not {@link #GRACE_TICKS}
     * later - the grace is for gaps INSIDE a run, and after the last step it only held Autopilot, Auto Secret and Auto
     * Routes for two seconds of nothing (killer560's rule: no fixed waits). Anything that marks again afterward starts
     * a new spell.
     */
    static void ended() {
        com.killer560.hub.roomdatabase.RoomEntry here = com.killer560.hub.dungeon.DungeonModel.currentRoomEntry();
        ended(here == null ? null : here.name, false);
    }

    /** {@link #ended()} by an auto whose last step is the walk out of its {@code room}: he stands in the next one already. */
    static void ended(String room) {
        ended(room, false);
    }

    private static void ended(String room, boolean undone) {
        if (isWorking()) {
            LOGGER.info("[AutoPuzzles] Activity: {} ended its last step - other automation may carry on now"
                    + " (spell of {} tick(s))", what(), ticks - spellStart);
        }
        release(null);
        if (room != null) {
            endedRooms.put(room, new End(ticks, undone));
        }
        endListener.run();
    }

    private record End(int tick, boolean undone) {
    }

    /** Rooms whose auto ended this world ({@link #ended}, {@link #gaveUp}), with the last time it did. */
    private static final java.util.Map<String, End> endedRooms = new java.util.HashMap<>();

    /** This class's tick clock, for {@link #endedSince}. */
    public static int clock() {
        return ticks;
    }

    /**
     * An auto ended its last step in {@code room} on or after tick {@code since} ({@link #clock}): nothing it does there is
     * left, so whatever the puzzle still does (the server's solve, the map's tick) comes whether he stays or not. Auto
     * Secret and Dungeon Autopilot leave a puzzle on it rather than waiting for the map or tab list's check (Higher Blaze,
     * killer560's Mod Only Test log 2026-10-20 09:55:27: done, then 7 s for the map). The Quiz is the exception the caller
     * handles: its auto ends after every answer, not only the last.
     */
    public static boolean endedSince(String room, int since) {
        End end = room == null ? null : endedRooms.get(room);
        return end != null && end.tick() >= since;
    }

    /** True while an auto puzzle marked itself within the last {@link #GRACE_TICKS} ticks. */
    public static boolean isWorking() {
        return ticks - lastMark <= GRACE_TICKS + com.killer560.hub.util.ServerLag.ticksSince(markLag);
    }

    /** Whether the working spell is {@code puzzle}'s (its free camera's tag: "IceFill"; its chest step counts). */
    public static boolean isWorking(String puzzle) {
        return isWorking() && what.replace(" ", "").startsWith(puzzle);
    }

    /** The auto that marked last, for chat and log lines ("Auto Water"). */
    public static String what() {
        // The free cameras' log tags are run together ("IcePath", "TicTacToe"); a chat line spells the name out.
        return what.isEmpty() ? "an auto puzzle" : "Auto " + what.replaceAll("(?<=[a-z])(?=[A-Z])", " ");
    }
}
