package com.killer560.hub.phonelink;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.function.LongSupplier;

/**
 * Close Game When Phone Leaves: a game that a phone opened closes once no phone has been connected for {@link #AWAY_MS}, whatever it is
 * doing. Only the helper program on the PC knows which game a phone opened: it writes that process's number and start time, and this game
 * compares them with its own.
 */
public final class PhoneAway {

    static final long AWAY_MS = 5 * 60_000;
    /** The helper looks for the game every few seconds for three minutes. A mark is not looked for in an older game. */
    private static final long MARK_MS = 10 * 60_000, MARK_STEP_MS = 5_000;
    private static final Logger LOGGER = ModLog.get("killer560smod-phonelink");
    private static final long STARTED_AT = ProcessHandle.current().info().startInstant().map(Instant::toEpochMilli).orElse(0L);

    private static LongSupplier clock = System::currentTimeMillis;
    private static Runnable stop = () -> Minecraft.getInstance().stop();

    /** Written by the link's thread. */
    private static volatile boolean fromPhone, connected;
    private static long markAt, markUntil = STARTED_AT + MARK_MS;
    private static boolean noteGone;

    /** Client thread: when a phone was last connected, or when the game was ready. */
    private static long hereAt;
    private static boolean closing;

    private PhoneAway() {
    }

    /** The link's thread, once a second. {@code here}: a phone has the app open to this game, or a direct line is up. */
    static void look(boolean here) {
        connected = here;
        long now = System.currentTimeMillis();
        if (fromPhone || now > markUntil || now - markAt < MARK_STEP_MS) return;
        markAt = now;
        try {
            if (!noteGone) Files.deleteIfExists(note()); // the game is open again
            noteGone = true;
            Path f = SharedRecords.beside("phone-helper").resolve("started.txt");
            if (Files.exists(f) && ours(Files.readString(f), ProcessHandle.current().pid(), STARTED_AT)) {
                fromPhone = true;
                LOGGER.info("[PhoneApp] this game was opened from a phone");
            }
        } catch (IOException e) {
            // looked at again
        }
    }

    /** "pid start": the number alone could be an older process's. */
    static boolean ours(String mark, long pid, long startedAt) {
        String[] w = mark.strip().split(" ");
        return startedAt > 0 && w.length == 2 && w[0].equals(Long.toString(pid)) && w[1].matches("\\d{1,15}")
                && Math.abs(Long.parseLong(w[1]) - startedAt) <= 1_000;
    }

    /** When the game closed by itself, for the helper: it tells the phone. */
    private static Path note() { return SharedRecords.beside("phonelink").resolve("closed.txt"); }

    /** Client thread, once a second. */
    static void tick(Minecraft mc) {
        if (hereAt == 0 && McCompat.screen(mc) == null && mc.level == null) return; // still loading
        long now = clock.getAsLong();
        if (hereAt == 0 || connected) hereAt = now;
        if (!fromPhone || closing || !PhoneConfig.getInstance().isCloseAway() || now - hereAt < AWAY_MS) return;
        closing = true;
        LOGGER.info("[PhoneApp] closing the game: a phone opened it and none has been connected for 5 minutes");
        try {
            SharedFile.writeAtomically(note(), Long.toString(System.currentTimeMillis())); // here: the game ends after this tick
            PhonePort.closeAny();
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[PhoneApp] closing goes on without: {}", e.toString());
        }
        stop.run(); // what Quit Game does: the tick ends, then the world, the settings and the window
    }

    /** A game that just became ready, with a clock and an end of the test's own; null puts the real ones back. */
    public static void forTest(LongSupplier time, Runnable end) {
        clock = time == null ? System::currentTimeMillis : time;
        stop = end == null ? () -> Minecraft.getInstance().stop() : end;
        fromPhone = closing = noteGone = false;
        markUntil = time == null ? 0 : System.currentTimeMillis() + MARK_MS;
        hereAt = markAt = 0;
    }

    /** {a phone opened it, a phone is connected, closing}. */
    public static boolean[] stateForTest() { return new boolean[]{fromPhone, connected, closing}; }
}
