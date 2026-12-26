package com.killer560.hub.classreminders;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;

import java.util.Locale;

/**
 * A title and a sound for the Healer's Wish and the Tank's Castle of Stone: once when it comes off cooldown, and at the
 * boss lines it is worth using at unless it is still on cooldown. Only reads chat; nothing is pressed or sent.
 */
public final class ClassReminders {

    /** An ultimate and Hypixel's lines about it. */
    public enum Ult {
        WISH(DungeonClass.HEALER, "Wish", "Your Wish healed "),
        CASTLE(DungeonClass.TANK, "Castle of Stone", "Used Castle of Stone!");

        public final DungeonClass cls;
        final String title;
        /** How the line starts that says you used it. */
        final String used;
        /** Said every 30 s for as long as it is ready. */
        final String ready;
        /** Said once, up to 10 s after the cooldown ran out. */
        final String back;

        Ult(DungeonClass cls, String title, String used) {
            this.cls = cls;
            this.title = title;
            this.used = used;
            ready = title + " is ready to use! Press DROP to activate it!";
            back = "Your " + cls.displayName() + " ULTIMATE " + title + " is now available!";
        }
    }

    private static final String MAXOR = "⚠ Maxor is enraged! ⚠", GIANTS = "[BOSS] Sadan: My giants! Unleashed!";

    /** A switch of the card. {@code line} is the boss line it waits for, {@code why} the small text under its title. */
    public enum Reminder {
        WISH_READY(Ult.WISH, "Wish Ready", null, null),
        WISH_MAXOR(Ult.WISH, "Wish For Maxor (F7/M7 P1)", MAXOR, "Maxor is enraged"),
        WISH_GOLDOR(Ult.WISH, "Wish For Goldor (F7/M7 P3)",
                "[BOSS] Goldor: You have done it, you destroyed the factory...", "Goldor's fight begins"),
        WISH_LIVID(Ult.WISH, "Wish For Livid (F5/M5)",
                "[BOSS] Livid: I respect you for making it to here, but I'll be your undoing.", "Livid's fight begins"),
        WISH_GIANTS(Ult.WISH, "Wish For The Giants (F6/M6)", GIANTS, "Sadan's giants are out"),
        CASTLE_READY(Ult.CASTLE, "Castle of Stone Ready", null, null),
        CASTLE_MAXOR(Ult.CASTLE, "Castle of Stone For Maxor (F7/M7 P1)", MAXOR, "Maxor is enraged"),
        CASTLE_GIANTS(Ult.CASTLE, "Castle of Stone For The Giants (F6/M6)", GIANTS, "Sadan's giants are out");

        public final Ult ult;
        public final String label, key = name().toLowerCase(Locale.ROOT);
        final String line, why;

        Reminder(Ult ult, String label, String line, String why) {
            this.ult = ult;
            this.label = label;
            this.line = line;
            this.why = why;
        }
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-classreminders");
    private static final Ult[] ULTS = Ult.values();
    private static final Reminder[] REMINDERS = Reminder.values();
    /** A "now available" line this soon after a use is about the use before it: the shortest cooldown is 120 s. */
    private static final long STALE_MS = 100_000L;
    /** The two ready lines of one cooldown come this close together. */
    private static final long SAME_MS = 20_000L;

    public static final IslandConfig CFG = config();

    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    /** Used and not ready again yet, as far as chat said. */
    private static boolean cooling;
    /** The ready title of this cooldown has not been shown yet. */
    private static boolean owed;
    private static long usedAtMs, readyShownAtMs;

    private ClassReminders() {
    }

    private static IslandConfig config() {
        IslandConfig cfg = IslandConfig.of("classreminders", "settings").flag("sound", true);
        for (Reminder r : REMINDERS) {
            cfg.flag(r.key, true);
        }
        return cfg;
    }

    static void register() {
        ChatObserver.subscribe(ClassReminders::onChat);
    }

    private static void onChat(Component message) {
        if (!CFG.isEnabled() || !DungeonState.isInDungeon()) {
            return;
        }
        String line = ChatObserver.strip(message);
        if (line == null) {
            return;
        }
        line = line.trim();
        for (Ult u : ULTS) {
            if (line.startsWith(u.used)) {
                newRun();
                cooling = owed = true;
                usedAtMs = System.currentTimeMillis();
                return;
            }
            if (line.equals(u.ready) || line.equals(u.back)) {
                newRun();
                ready(u, line.equals(u.back));
                return;
            }
        }
        for (Reminder r : REMINDERS) {
            if (line.equals(r.line) && r.ult.cls == PartyTracker.selfClass()) {
                newRun();
                if (!cooling) {
                    remind(r, "Use " + r.ult.title + "!", r.why);
                }
            }
        }
    }

    private static void newRun() {
        if (RUN.newRun(Minecraft.getInstance().level)) {
            cooling = owed = false;
            usedAtMs = readyShownAtMs = 0L;
        }
    }

    private static void ready(Ult u, boolean back) {
        long now = System.currentTimeMillis();
        if (back) {
            if (now - usedAtMs < STALE_MS) {
                return;
            }
            owed |= now - readyShownAtMs > SAME_MS; // also after a use that chat never confirmed
        }
        cooling = false;
        // Dead: still owed, so the 30 s line brings it up once you are alive again.
        if (owed && !DungeonRun.ended() && remind(u == Ult.WISH ? Reminder.WISH_READY : Reminder.CASTLE_READY, u.title + " Ready", "")) {
            owed = false;
            readyShownAtMs = now;
        }
    }

    /** False when nothing was shown because you are dead. */
    private static boolean remind(Reminder r, String title, String why) {
        if (PartyTracker.selfDead(Minecraft.getInstance())) {
            return false;
        }
        if (CFG.on(r.key)) {
            LOGGER.info("[ClassReminders] {}", r);
            Alerts.showTitle(ModChat.value(title), ModChat.text(why), 0, 40, 10);
            if (CFG.on("sound")) {
                Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.5f);
            }
        }
        return true;
    }
}
