package com.killer560.hub.scoreboard;

import com.killer560.hub.bugreport.ReportSnapshot;
import net.minecraft.client.Minecraft;

/** The scoreboard's sections and lines of a bug report. */
public final class ReportLines {

    private ReportLines() {
    }

    public static void install() {
        ReportSnapshot.file(10, "sidebar.txt", ReportLines::sidebar);
        ReportSnapshot.file(30, "readers.txt", mc -> ChunkedStat.report());
        ReportSnapshot.state(20, "Island", () -> ScoreboardData.island() + " (known: " + ScoreboardData.islandKnown() + ")");
        ReportSnapshot.state(20, "Dungeon floor", com.killer560.hub.secrets.DungeonState::getFloor);
        ReportSnapshot.state(35, "Action bar", () -> ReportSnapshot.esc(ScoreboardData.actionBar()));
    }

    private static String sidebar(Minecraft mc) {
        ScoreboardData.refresh(mc);
        int max = ReportSnapshot.MAX_LINES;
        StringBuilder sb = new StringBuilder("Island: ").append(ScoreboardData.island()).append('\n');
        sb.append("Sidebar title: ").append(ReportSnapshot.esc(ScoreboardData.objectiveTitle())).append('\n');
        sb.append("Sidebar lines (raw, section codes escaped):\n");
        int n = 0;
        for (String line : ScoreboardData.sidebarNow(mc)) {
            if (n++ >= max) break;
            sb.append(ReportSnapshot.esc(line)).append('\n');
        }
        sb.append("Tab info lines (the player list is left out):\n");
        n = 0;
        for (String line : ScoreboardData.tabPlain()) {
            if (line.contains(": ") && n++ < max) sb.append(line).append('\n');
        }
        sb.append("Tab footer: ").append(ScoreboardData.tabFooter().replace('\n', '|')).append('\n');
        sb.append("Tab header: not read\n");
        return sb.toString();
    }
}
