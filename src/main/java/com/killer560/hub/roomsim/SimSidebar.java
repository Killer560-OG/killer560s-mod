package com.killer560.hub.roomsim;

import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

import java.util.ArrayList;
import java.util.List;

/**
 * The Catacombs sidebar inside the sim: an ordinary scoreboard on the integrated server, so anything that reads a
 * Hypixel sidebar ({@code sidebarRoomName}, the secrets count) reads it the same way. Lines are TEAM PREFIXES on short
 * holder names, because a holder name cannot contain a space. It does not switch the dungeon features on
 * ({@code SimState.enter} does that).
 */
public final class SimSidebar {

    private static final String OBJECTIVE = "k560sim";

    /** Holder names an older sidebar used; they were drawn after the team prefix and the sim world's scoreboard is saved with the world, so they are cleared out once. */
    private static final String OLD_HOLDER = "k560l";

    /** Team name per line. Teams carry the visible text as a prefix. */
    private static final String TEAM = "k560t";

    /** Line {@code i}'s holder: a color code and a reset, which draws as nothing as on Hypixel ({@code ScoreboardData.lineText} drops it as blank). */
    private static String holder(int i) { return "\u00a7" + "0123456789abcdef".charAt(i & 15) + "\u00a7r"; }

    /** Top line of the sidebar and the tab list header. */
    public static final String INFO_TITLE = "killer560's personal testing sim";

    /** Said plainly, so a screenshot of the sim is never mistaken for a Hypixel run. */
    public static final String INFO_NOT_HYPIXEL = "Local practice world - not Hypixel";

    /** His Discord invite - the same one README.md, HomeMainTab and partycommands.InfoReplies carry. */
    public static final String DISCORD = "discord.gg/hkQMF5fE84";

    /** What the sidebar said last tick, so the scoreboard is only touched when something changed. */
    private static List<String> lastLines = List.of();

    private static boolean built;

    /** What the last compose read: floor label, secrets found and total, room name. */
    private static String inFloor;
    private static int inFound;
    private static int inTotal;
    private static String inRoom;
    private static int inCleared = -1;
    private static List<String> inTeam;

    private SimSidebar() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SimSidebar.tick", SimSidebar::tick));
    }

    /** Forgets everything, so the next sim session rebuilds rather than inheriting the last one's lines. */
    public static void reset() {
        built = false;
        lastLines = List.of();
    }

    /** Takes the sim's header and footer back off the tab list as the sim world unloads, so they cannot follow him onto a server ({@link SimTabList} sends them). */
    public static void clearTabInfo(Minecraft client) {
        if (client == null || client.gui == null) return;
        var tab = com.killer560.hub.compat.McCompat.tabList(client);
        tab.setHeader(null);
        tab.setFooter(null);
    }

    private static void tick(Minecraft client) {
        if (!SimState.canAct(client)) return;
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) return;
        // Compose only when one of its three inputs changed: composing every tick cost ~6 KB a tick.
        String floor = SimState.floorLabel();
        int found = SimScore.secretsFound();
        int total = SimScore.secretsTotal();
        String room = SimState.currentRoomName();
        int cleared = SimScore.roomsCleared();
        List<String> team = SimClasses.teamLines();
        if (!lastLines.isEmpty() && team == inTeam && floor.equals(inFloor) && found == inFound && total == inTotal
                && java.util.Objects.equals(room, inRoom) && cleared == inCleared) {
            return;
        }
        inCleared = cleared;
        inTeam = team;
        inFloor = floor;
        inFound = found;
        inTotal = total;
        inRoom = room;
        List<String> lines = compose(floor, found, total, room, team);
        if (lines.equals(lastLines)) return;
        lastLines = lines;
        // On the server thread: the scoreboard belongs to the server.
        server.execute(() -> apply(server, lines));
    }

    /**
     * The sidebar text, top line first: owner, secrets, the room he is in and the Discord link. The Catacombs line stays:
     * the floor change it produces in {@code DungeonState} starts the run timer, Score Calc and the Live Map reset.
     * {@code SkyblockGate} reads only the objective TITLE, which stays "SKYBLOCK".
     */
    private static List<String> compose(String floor, int found, int total, String room, List<String> team) {
        List<String> lines = new ArrayList<>();
        lines.add(INFO_TITLE);
        lines.add("");
        lines.add("The Catacombs (" + floor + ")");
        lines.add("Secrets: " + found + "/" + total);
        // Hypixel's "Cleared: X%": the Score Calculator works the room total and room score out of it (rooms completed over rooms built).
        int roomsTotal = SimScore.roomsTotal();
        if (roomsTotal > 0) {
            lines.add("Cleared: " + Math.min(100, SimScore.roomsCleared() * 100 / roomsTotal) + "%");
        }
        lines.add("Room: " + (room == null || room.isBlank() ? "Entrance" : room));
        lines.add("");
        // The other party members with their class letter and health, as Hypixel lists them ({@link SimClasses}).
        if (!team.isEmpty()) {
            lines.addAll(team);
            lines.add("");
        }
        lines.add(DISCORD);
        return lines;
    }

    private static void apply(MinecraftServer server, List<String> lines) {
        ServerLevel level = server.overworld();
        if (level == null) return;
        Scoreboard board = server.getScoreboard();
        Objective objective = board.getObjective(OBJECTIVE);
        if (objective == null) {
            objective = board.addObjective(OBJECTIVE, ObjectiveCriteria.DUMMY,
                    Component.literal("SKYBLOCK"), ObjectiveCriteria.RenderType.INTEGER, true,
                    net.minecraft.network.chat.numbers.BlankFormat.INSTANCE);
        }
        // No red score numbers down the right; set every time because an older saved objective has them.
        objective.setNumberFormat(net.minecraft.network.chat.numbers.BlankFormat.INSTANCE);
        board.setDisplayObjective(DisplaySlot.SIDEBAR, objective);

        if (!built) {
            // The visible "k560l0".."k560l15" holders and their teams from older saved sidebars.
            for (int i = 0; i < 16; i++) {
                board.resetAllPlayerScores(net.minecraft.world.scores.ScoreHolder.forNameOnly(OLD_HOLDER + i));
                PlayerTeam old = board.getPlayerTeam(OLD_HOLDER + i);
                if (old != null) {
                    board.removePlayerTeam(old);
                }
            }
        }

        // Clear the lines that are no longer used before writing the new ones, or a shorter sidebar keeps the
        // tail of the longer one it replaced.
        for (int i = lines.size(); i < 16; i++) {
            board.resetSinglePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(holder(i)), objective);
        }
        for (int i = 0; i < lines.size(); i++) {
            String holder = holder(i);
            PlayerTeam team = board.getPlayerTeam(TEAM + i);
            if (team == null) {
                team = board.addPlayerTeam(TEAM + i);
            }
            team.setPlayerPrefix(Component.literal(lines.get(i)));
            if (!team.getPlayers().contains(holder)) {
                board.addPlayerToTeam(holder, team);
            }
            // Highest score at the top, which is how Hypixel orders it.
            board.getOrCreatePlayerScore(net.minecraft.world.scores.ScoreHolder.forNameOnly(holder), objective)
                    .set(lines.size() - i);
        }
        built = true;
    }

    public static boolean isBuilt() { return built; }
}
