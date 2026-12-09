package com.killer560.hub.splittimers;

import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;

import java.util.Locale;

/**
 * Watcher Helper: grades the Watcher's speak time (blood door greeting to "Let's see how you can handle this.") with a
 * title and splits the room into speak, move ({@link WatcherMoveTracker}), kill and total in one chat line.
 * Reads the same lines as Split Timers with its own subscription, so it works with the splits off.
 */
public final class WatcherHelper {

    private static long doorMs;
    private static long speakMs;
    private static int partySent;

    private WatcherHelper() {
    }

    public static void register() {
        WatcherHelperConfig.getInstance();
        WatcherEndPredictor.register();
        ChatObserver.subscribe(m -> onLine(ChatObserver.strip(m), System.currentTimeMillis()));
    }

    /** The grade for a speak time, color code included. */
    static String grade(long speakMs) {
        return speakMs < 14_500L ? "§aVroom" : speakMs < 15_500L ? "§eWatcher" : speakMs < 16_500L ? "§6Yawn" : "§cZzz";
    }

    private static String sec(long ms) {
        return String.format(Locale.ROOT, "%.2fs", ms / 1000.0);
    }

    /** One chat line (stripped) at {@code now}; public so the testkit can drive a blood room with exact times. */
    public static synchronized void onLine(String plain, long now) {
        WatcherHelperConfig cfg = WatcherHelperConfig.getInstance();
        if (!cfg.isEnabled() || !DungeonState.isInDungeon()) {
            return;
        }
        if ("Starting in 1 second.".equals(plain)) {
            doorMs = 0L;
            speakMs = 0L;
            WatcherMoveTracker.reset();
            WatcherEndPredictor.reset();
        } else if (SplitTimersFeature.BLOOD_OPENED.pattern().matcher(plain).matches()) {
            if (doorMs == 0L) {
                doorMs = now;
                WatcherMoveTracker.onBloodDoorOpened();
                WatcherEndPredictor.onDoor(now, DungeonState.getFloor());
            }
        } else if (SplitTimersFeature.WATCHER_FIGHT.matcher(plain).matches()) {
            if (doorMs != 0L && speakMs == 0L) {
                speakMs = now - doorMs;
                WatcherMoveTracker.onDialogueEnd();
                WatcherEndPredictor.onSpeak(now);
                if (cfg.isSpeedTitle()) {
                    DungeonAlertsFeature.showTitle(grade(speakMs), "§7Watcher spoke in " + sec(speakMs), 0, 40, 10);
                }
            }
        } else if (SplitTimersFeature.WATCHER_DONE.pattern().matcher(plain).matches()) {
            WatcherEndPredictor.onDone();
            if (doorMs != 0L && speakMs != 0L && cfg.isBreakdownChat()) {
                long total = now - doorMs;
                long move = WatcherMoveTracker.getMoveMs();
                String line = "Speak " + sec(speakMs) + (move > speakMs ? ", Move " + sec(move - speakMs) + ", Kill " + sec(total - move) : "")
                        + ", Total " + sec(total);
                ModChat.send("Watcher Helper", ModChat.text(line));
            }
            if (doorMs != 0L && speakMs != 0L && cfg.isSendToParty() && !com.killer560.hub.leapmenu.LeapMenuFeature.currentPartyMembers().isEmpty()) {
                partySent += com.killer560.hub.util.OutgoingChat.command("pc Watcher spoke in " + sec(speakMs) + " (" + grade(speakMs).substring(2) + ")") ? 1 : 0;
            }
            doorMs = 0L;
            speakMs = 0L;
        }
    }

    /** Testkit: a bar reading at {@code now} (the real one comes from the Watcher's boss bar), then the predicted end in ms. */
    public static long predictForTest(int mobsLeft, int campSize, long now) {
        WatcherEndPredictor.sample(mobsLeft, campSize, now);
        return WatcherEndPredictor.endMsForTest();
    }

    /** Testkit: the HUD text at {@code now}. */
    public static String predictTextForTest(long now) {
        return WatcherEndPredictor.text(now);
    }

    /** How many party lines went out (for the testkit). */
    public static synchronized int partySentForTest() {
        return partySent;
    }

    /** The last speak time in ms (0 until the Watcher has spoken), for the testkit. */
    public static synchronized long speakMsForTest() {
        return speakMs;
    }
}
