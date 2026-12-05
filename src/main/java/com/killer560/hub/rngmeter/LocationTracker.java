package com.killer560.hub.rngmeter;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.Locale;

/** Best-effort RNG-meter category from the sidebar scoreboard; indices match {@link RngItemData#CATEGORY_NAMES}. */
public final class LocationTracker {

    private LocationTracker() {
    }

    /** A category index (0-5) or -1 if unknown. */
    public static int detectCategory() {
        String sidebar = readSidebarText();
        if (sidebar.isEmpty()) return -1;
        // Hypixel embeds color codes mid-word ("The Catac§combs"), so strip them first.
        String plain = ChatFormatting.stripFormatting(sidebar);
        if (plain == null) return -1;
        String lower = plain.toLowerCase(Locale.US);

        if (lower.contains("master mode")) {
            return 1; // Master Mode
        }
        if (lower.contains("catacombs") || lower.matches("(?s).*\\bf[1-7]\\b.*")) {
            return 0; // Dungeons
        }
        if (lower.contains("nucleus") || lower.contains("crystal hollows")) {
            return 3; // Crystal Nucleus
        }
        if (lower.contains("superpairs") || lower.contains("experimentation")) {
            return 4; // Experimentation Table
        }
        if (lower.contains("corpse") || lower.contains("glacite") || lower.contains("mineshaft")) {
            return 5; // Frozen Corpses
        }
        if (lower.contains("slayer")) {
            return 2; // Slayers
        }
        return -1;
    }

    // Hypixel puts the visible text on each entry's team prefix/suffix, not on entry.display() or owner().
    private static String readSidebarText() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return "";
        Scoreboard scoreboard = client.level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) {
            for (DisplaySlot slot : DisplaySlot.values()) {
                if (slot == DisplaySlot.SIDEBAR || slot == DisplaySlot.LIST || slot == DisplaySlot.BELOW_NAME) continue;
                Objective candidate = scoreboard.getDisplayObjective(slot);
                if (candidate != null) {
                    sidebar = candidate;
                    break;
                }
            }
        }
        if (sidebar == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append(sidebar.getDisplayName().getString()).append('\n');
        for (PlayerScoreEntry entry : scoreboard.listPlayerScores(sidebar)) {
            sb.append(realLineText(scoreboard, entry)).append('\n');
        }
        return sb.toString();
    }

    private static String realLineText(Scoreboard scoreboard, PlayerScoreEntry entry) {
        PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
        if (team == null) return entry.display() != null ? entry.display().getString() : entry.owner();
        StringBuilder line = new StringBuilder();
        Component prefix = team.getPlayerPrefix();
        if (prefix != null) {
            line.append(prefix.getString());
        }
        Component suffix = team.getPlayerSuffix();
        if (suffix != null) {
            line.append(suffix.getString());
        }
        return line.toString();
    }
}
