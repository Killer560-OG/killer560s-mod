package com.killer560.hub.dungeoninfo;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Secrets-found display and run-time tracking, backing the Secrets HUD. Secrets are read from the TAB LIST
 * ({@link #updateSecretsCount()}); per-room secrets are the run total minus its value when {@link LiveMapFeature#currentRoomEntry()}
 * last changed ({@link #updateRoomSecrets()}). The run timer reuses {@link DungeonState#isInDungeon()}'s transition. The HUD line
 * shows "found/total" for the room you are in; tracking does not wait on the HUD's toggle, since
 * {@code dungeonalerts.RoomAlerts}' Secrets Done alert reads {@link #roomSecretsFound()} too.
 */
public final class DungeonInfoFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeoninfo");
    // "Secrets Found" is a TAB LIST entry, not on the sidebar (which only has Keys / Time Elapsed / Cleared). Formats:
    // " Secrets Found: 12" (team count) and " Secrets Found: 45.5%" (percentage), matched on the formatting-stripped string.
    private static final Pattern TAB_SECRETS_COUNT_PATTERN = Pattern.compile("^\\s*Secrets Found: (\\d{1,6})\\s*$");
    private static final Pattern TAB_SECRETS_PERCENT_PATTERN = Pattern.compile("^\\s*Secrets Found: ([\\d.]+)%\\s*$");

    private static boolean wasInDungeon = false;
    private static long runStartAtMs = 0;
    private static long runEndedAtMs = -1;
    private static long runStartGameTime = -1;
    private static long runEndedGameTime = -1;
    // The end game time cannot be read on the tick inDungeon goes false: the dungeon world is already gone (the next
    // instance's getGameTime() is below runStartGameTime). So the latest game time is recorded every tick while
    // still in the run's own world and used as the end time.
    private static long lastInDungeonGameTime = -1;
    private static WeakReference<ClientLevel> runLevel = new WeakReference<>(null);
    private static int lastSecretsCount = -1;
    private static String lastSecretsPercent = null;

    // Per-room secrets.
    private static RoomEntry lastRoomEntry = null;
    private static int roomBaselineSecrets = -1;
    private static int roomSecretsFound = -1;

    private DungeonInfoFeature() {
    }

    public static void register() {
        LiveMapFeature.addScanConsumer("SecretsHud", () -> DungeonInfoConfig.getInstance().isSecretsHudEnabled());
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DungeonInfoFeature", client -> tick()));
    }

    private static void tick() {
        boolean inDungeonNow = DungeonState.isInDungeon();
        Minecraft client = Minecraft.getInstance();
        if (inDungeonNow && DungeonRun.holding()) {
            return; // judged within a few ticks: a rejoin of the run left keeps its timer (DungeonRun)
        }
        if (inDungeonNow && DungeonRun.resumed() && runStartAtMs > 0 && client.level != null && client.level != runLevel.get()) {
            // Rebase the game-time start on the new world: the ticks run before leaving plus the wall time away.
            long ran = Math.max(0, (runEndedGameTime >= 0 ? runEndedGameTime : lastInDungeonGameTime) - runStartGameTime);
            long away = runEndedAtMs > 0 ? (System.currentTimeMillis() - runEndedAtMs) / 50L : 0L;
            lastInDungeonGameTime = client.level != null ? client.level.getGameTime() : lastInDungeonGameTime;
            runStartGameTime = lastInDungeonGameTime - ran - away;
            runLevel = new WeakReference<>(client.level);
            runEndedAtMs = -1;
            runEndedGameTime = -1;
            LOGGER.info("[DungeonInfo] Run timer kept across the rejoin (floor={}, started gameTime={})", DungeonState.getFloor(), runStartGameTime);
        } else if (inDungeonNow && !wasInDungeon) {
            runStartAtMs = System.currentTimeMillis();
            runStartGameTime = client.level != null ? client.level.getGameTime() : -1;
            lastInDungeonGameTime = runStartGameTime;
            runLevel = new WeakReference<>(client.level);
            runEndedAtMs = -1;
            runEndedGameTime = -1;
            lastSecretsCount = -1;
            lastSecretsPercent = null;
            lastCountPlain = null;
            lastPercentPlain = null;
            secretsReadsThisRun = 0;
            loggedSecretsMissThisRun = false;
            lastRoomEntry = null;
            roomBaselineSecrets = -1;
            roomSecretsFound = -1;
            LOGGER.info("[DungeonInfo] Run timer started (floor={}, gameTime={})", DungeonState.getFloor(), runStartGameTime);
        } else if (inDungeonNow && client.level != null) {
            if (runLevel.get() == null && runStartGameTime < 0) {
                // Run started with no world loaded (e.g. sim override) - adopt the first world seen.
                runLevel = new WeakReference<>(client.level);
                runStartGameTime = client.level.getGameTime();
                lastInDungeonGameTime = runStartGameTime;
            } else if (client.level == runLevel.get()) {
                lastInDungeonGameTime = client.level.getGameTime();
            } else if (!loggedLevelMismatchThisRun) {
                loggedLevelMismatchThisRun = true;
                LOGGER.warn("[DungeonInfo] World changed mid-run without a dungeon exit - keeping last game time {} from the run's world",
                        lastInDungeonGameTime);
            }
        } else if (!inDungeonNow && wasInDungeon) {
            runEndedAtMs = System.currentTimeMillis();
            runEndedGameTime = lastInDungeonGameTime;
            loggedLevelMismatchThisRun = false;
            LOGGER.info("[DungeonInfo] Run timer stopped: elapsed={} noLag={} (gameTime {} -> {}) lastSecretsCount={} lastSecretsPercent={}",
                    elapsedTimeText(), elapsedTimeWithoutLagText(), runStartGameTime, runEndedGameTime,
                    lastSecretsCount, lastSecretsPercent);
        }
        wasInDungeon = inDungeonNow;

        // Tracked whenever in a dungeon, not just while the Secrets HUD is on - Dungeon Alerts' Secrets
        // Done alert (roomSecretsFound()) needs this too, independent of this HUD's own toggle.
        if (inDungeonNow) {
            updateSecretsCount();
            updateRoomSecrets();
        }
    }

    // [DungeonInfo] diagnostics - logging only.
    private static int secretsReadsThisRun = 0;
    private static boolean loggedSecretsMissThisRun = false;
    private static boolean loggedLevelMismatchThisRun = false;

    /** Reads "Secrets Found" from the tab list - the same player-info display names
     *  {@code DungeonState} reads for the sidebar. */
    /** The tab lines {@link #updateSecretsCount} last parsed (identity: TabText's String for an unchanged entry). */
    private static String lastCountPlain;
    private static String lastPercentPlain;

    private static void updateSecretsCount() {
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null) {
            return;
        }
        // No sim branch: the dungeon sim publishes a Hypixel-shaped tab list (roomsim.SimTabList), so this
        // reads the same "Secrets Found" lines in both places.
        boolean matchedAny = false;
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            // Every tick in a dungeon, ~80 entries: flattened once per entry change, not once per tick (TabText).
            String plain = com.killer560.hub.util.TabText.plain(info);
            if (plain == null || !plain.contains("Secrets Found")) {
                continue;
            }
            // TabText hands back the same String until the entry changes, so a line already matched is already
            // counted, so the two regexes do not run on both lines every tick.
            if (plain == lastCountPlain || plain == lastPercentPlain) {
                matchedAny = true;
                continue;
            }
            Matcher count = TAB_SECRETS_COUNT_PATTERN.matcher(plain);
            if (count.matches()) {
                matchedAny = true;
                // Bounded above and parsed safely: an unparseable number would throw every tick, and three throws
                // make FeatureGuard switch this whole feature off for the session.
                try {
                    lastSecretsCount = Integer.parseInt(count.group(1));
                    lastCountPlain = plain;
                } catch (NumberFormatException ignored) {
                    // keep the last good value
                }
                continue;
            }
            Matcher percent = TAB_SECRETS_PERCENT_PATTERN.matcher(plain);
            if (percent.matches()) {
                matchedAny = true;
                lastSecretsPercent = percent.group(1);
                lastPercentPlain = plain;
            }
        }
        if (!matchedAny && lastSecretsCount < 0 && !loggedSecretsMissThisRun && ++secretsReadsThisRun >= 200) {
            // ~10s in a run without ever matching - dump every tab entry once so the real format is visible.
            loggedSecretsMissThisRun = true;
            StringBuilder all = new StringBuilder();
            for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
                Component display = info.getTabListDisplayName();
                if (display != null && !display.getString().isBlank()) {
                    all.append('"').append(display.getString()).append("\" ");
                }
            }
            LOGGER.warn("[DungeonInfo] No tab-list 'Secrets Found' line matched after {} reads this run; tab entries: [{}]",
                    secretsReadsThisRun, all.toString().trim());
        }
    }

    /** Secrets found since the player walked into whichever room {@link LiveMapFeature#currentRoomEntry()}
     *  currently resolves to - a room change is detected by reference (LiveMap keeps one {@link RoomEntry}
     *  instance per grid slot), and the baseline is the run-total secrets count at that moment. Leaves
     *  {@link #roomSecretsFound} at its last value while the room is unresolved (between a world-change
     *  placeholder and LiveMap settling) rather than flashing back to unknown every such tick. */
    private static void updateRoomSecrets() {
        RoomEntry entry = LiveMapFeature.currentRoomEntry();
        if (entry == null) {
            return;
        }
        if (entry != lastRoomEntry) {
            lastRoomEntry = entry;
            roomBaselineSecrets = lastSecretsCount;
            roomSecretsFound = 0;
        }
        // Hypixel's OWN per-room number first: the fallback below subtracts the tab list's run total, which is the WHOLE TEAM's, so
        // teammates' secrets were credited to the room he stood in (and spent that room's latched "Secrets Done!" alert). The action
        // bar's "x/y Secrets" is the per-room count, which LiveMapFeature already parses; it is only absent before the first secret
        // of a room is found, when zero is right anyway.
        int fromActionBar = LiveMapFeature.foundSecretsForRoom(entry.name);
        if (fromActionBar >= 0) {
            roomSecretsFound = fromActionBar;
            return;
        }
        // No action bar line yet: the team-total delta is kept only as a floor of zero rather than a guess, because a wrong number
        // here fires an alert.
        if (roomBaselineSecrets < 0) {
            roomSecretsFound = 0;
        }
    }

    /** Secrets found since the player walked into the room they're currently standing in, or -1 when
     *  unknown (room unresolved, or the tab-list count hasn't been read yet this run). Used by both the
     *  Secrets HUD line and {@code com.killer560.hub.dungeonalerts.RoomAlerts}' Secrets Done alert - see
     *  {@link #updateRoomSecrets()}. */
    public static int roomSecretsFound() {
        return roomSecretsFound;
    }

    /** The tab list's "Secrets Found: N" (the whole team's count) for this run, or -1 before it has been read. */
    public static int teamSecretsFound() {
        return lastSecretsCount;
    }

    /** The tab list's "Secrets Found: N%" for this run (the whole team's), or -1 before it has been read. Auto Secret
     *  stops at 100. */
    public static double secretsFoundPercent() {
        String p = lastSecretsPercent;
        if (p == null || !DungeonState.isInDungeon()) {
            return -1;
        }
        try {
            return Double.parseDouble(p);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Client-side elapsed time for the current (or most recently finished) run - real wall-clock
     *  elapsed time, so it includes any lag/freeze along the way. Only used for the run-timer-stopped log line. */
    private static String elapsedTimeText() {
        if (runStartAtMs == 0) {
            return "No run yet";
        }
        long end = runEndedAtMs > 0 ? runEndedAtMs : System.currentTimeMillis();
        return formatSeconds((end - runStartAtMs) / 1000);
    }

    /** "Without lag" elapsed time: uses {@code ClientLevel#getGameTime()}, which only advances when the server sends a tick update,
     *  so the gap to {@link #elapsedTimeText()} (wall-clock) IS the time lost to lag. Only reads game time sampled from the run's
     *  own world (see {@link #lastInDungeonGameTime}). */
    private static String elapsedTimeWithoutLagText() {
        if (runStartGameTime < 0) {
            return "No run yet";
        }
        long end = runEndedGameTime >= 0 ? runEndedGameTime : lastInDungeonGameTime;
        long elapsedTicks = Math.max(0, end - runStartGameTime);
        return formatSeconds(elapsedTicks / 20);
    }

    private static String formatSeconds(long totalSeconds) {
        return String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    /** Secrets HUD - secrets found in the room you're standing in, over that room's total. Keeps the old
     *  "dungeon_info" HUD id so a saved drag position carries over. */
    public static final class SecretsHudElement extends BasicHud {
        public SecretsHudElement() {
            super("dungeon_info", "Secrets HUD", 10, 260);
        }


        /**
         * The line this element draws right now, or null when it draws nothing: one answer for render() and the box. Clear only; hidden
         * from the moment the run enters the boss for the rest of that run ({@link LiveMapFeature#isInBoss()} latches). In the HUD
         * editor it shows a sample whenever it would not draw for real.
         */
        private static String line() {
            DungeonInfoConfig cfg = DungeonInfoConfig.getInstance();
            if (!cfg.isSecretsHudEnabled() || HudVisibility.hidesHud()) {
                return null;
            }
            boolean live = DungeonState.isInDungeon() && !LiveMapFeature.isInBoss();
            if (!live) {
                return HudVisibility.editorOpen() ? "Secrets: 3/7" : null;
            }
            RoomEntry entry = LiveMapFeature.currentRoomEntry();
            int found = roomSecretsFound >= 0 ? roomSecretsFound : Integer.MIN_VALUE;
            int total = entry != null ? entry.secrets : Integer.MIN_VALUE;
            // Cached: render() and width() would each concatenate a fresh string every frame, and the text only
            // changes with these two numbers.
            if (lineText == null || found != lineFound || total != lineTotal) {
                lineFound = found;
                lineTotal = total;
                lineText = "Secrets: " + (found != Integer.MIN_VALUE ? String.valueOf(found) : "?") + "/"
                        + (total != Integer.MIN_VALUE ? String.valueOf(total) : "?");
            }
            return lineText;
        }

        private static String lineText;
        private static int lineFound;
        private static int lineTotal;

        @Override
        public int width() {
            // The drawn text's own width (it was a fixed 140, about twice "Secrets: 0/3").
            String text = line();
            return Math.max(1, Minecraft.getInstance().font.width(text != null ? text : "Secrets: 3/7"));
        }

        @Override
        public int height() {
            // One text row (it was 12).
            return Minecraft.getInstance().font.lineHeight;
        }

        @Override
        public boolean isEnabledInSettings() {
            return DungeonInfoConfig.getInstance().isSecretsHudEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            String text = line();
            if (text == null) {
                return;
            }
            if (!HudVisibility.editorOpen()) {
                HudSeen.markDrawn(id());
            }
            int color = DungeonInfoConfig.getInstance().getTextColor();
            if ((color >>> 24) == 0) {
                color |= 0xFF000000;
            }
            graphics.text(Minecraft.getInstance().font, text, x, y, color, com.killer560.hub.hud.HudTextStyle.shadow(id(), false));
        }
    }
}
