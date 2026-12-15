package com.killer560.hub.qol;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCommands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.sounds.SoundEvents;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reminders: {@code /remind} opens {@link RemindersScreen}, where a note is set for a time from now ("10m", "1h30m", "2d")
 * or a clock time ("7:30 PM"), and the list is edited. When one is due the note shows in chat, and as a title and with a
 * ping if those are on; {@link RemindersHud} lists them with the time left. Kept between sessions in their own file, so
 * one due while the game was closed goes off the first time you are in a world again. No limit on how many; the
 * last {@link RemindersConfig#MAX_PAST} that went off stay under Past.
 */
public final class RemindersFeature {

    private static final String FEATURE = "Reminders";
    static final Pattern TIME = Pattern.compile("^(?:(\\d{1,3})d)?(?:(\\d{1,3})h)?(?:(\\d{1,4})m)?(?:(\\d{1,5})s)?$");
    static final Pattern CLOCK = Pattern.compile("^(\\d{1,2})(?::(\\d{2}))?(am|pm|a|p)?$");
    private static final DateTimeFormatter DATE_OUT = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final DateTimeFormatter CLOCK_OUT = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    private static int fired;
    private static String lastFired;
    private static String lastTitle;

    private RemindersFeature() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("remind").executes(c -> openCommand(""))
                        .then(ClientCommands.argument("typed", StringArgumentType.greedyString())
                                .executes(c -> openCommand(StringArgumentType.getString(c, "typed")))), () -> RemindersConfig.getInstance().isEnabled())));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RemindersFeature.tick",
                FeatureBits.register("Reminders tick", () -> RemindersConfig.getInstance().isEnabled()),
                RemindersFeature::tick));
        HudElementRegistry.register(new RemindersHud());
    }

    /** Opens the menu; anything typed after /remind ("10m Check the forge") only fills its form. */
    private static int openCommand(String typed) {
        if (!RemindersConfig.getInstance().isEnabled()) {
            ServerCommands.toServer(typed.isEmpty() ? "remind" : "remind " + typed);
            return 1;
        }
        Minecraft client = Minecraft.getInstance();
        // Next tick: the chat screen that sent the command closes itself after it returns.
        client.execute(() -> {
            Screen open = McCompat.screen(client);
            McCompat.setScreen(client, new RemindersScreen(open instanceof ChatScreen ? null : open, typed));
        });
        return 1;
    }

    /** Milliseconds for "1h30m", "45s", "2d"; -1 when it is not a time or is 0. */
    static long parseTime(String s) {
        if (s == null || s.isEmpty() || s.length() > 16) {
            return -1;
        }
        Matcher m = TIME.matcher(s.toLowerCase(Locale.ROOT).replace(" ", ""));
        if (!m.matches()) {
            return -1;
        }
        long ms = 0;
        long[] unit = {24L * 3600_000, 3600_000L, 60_000L, 1000L};
        for (int i = 0; i < 4; i++) {
            if (m.group(i + 1) != null) {
                ms += Long.parseLong(m.group(i + 1)) * unit[i];
            }
        }
        return ms <= 0 ? -1 : ms;
    }

    /**
     * The next time the clock reads {@code s} ("7:30 PM", "7pm", "19:30"), as epoch ms after {@code now}, or -1. An hour
     * 1-12 with no AM/PM is whichever of the two comes first.
     */
    static long parseClock(String s, long now) {
        if (s == null || s.length() > 12) {
            return -1;
        }
        Matcher m = CLOCK.matcher(s.toLowerCase(Locale.ROOT).replace(" ", "").replace(".", ""));
        if (!m.matches()) {
            return -1;
        }
        int h = Integer.parseInt(m.group(1));
        int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String ap = m.group(3);
        if (min > 59 || h > 23 || (ap != null && (h < 1 || h > 12))) {
            return -1;
        }
        if (ap != null) {
            return nextAt(h % 12 + (ap.startsWith("p") ? 12 : 0), min, now);
        }
        if (h == 0 || h > 12) {
            return nextAt(h, min, now);
        }
        return Math.min(nextAt(h % 12, min, now), nextAt(h % 12 + 12, min, now));
    }

    private static long nextAt(int hour, int min, long now) {
        ZonedDateTime n = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault());
        ZonedDateTime t = n.withHour(hour).withMinute(min).withSecond(0).withNano(0);
        if (!t.isAfter(n)) {
            t = t.plusDays(1);
        }
        return t.toInstant().toEpochMilli();
    }

    /** Where {@code r} (that very record) sits in the list now, or -1. */
    static int indexOf(RemindersConfig.Reminder r) {
        List<RemindersConfig.Reminder> rs = RemindersConfig.getInstance().reminders();
        for (int i = 0; r != null && i < rs.size(); i++) {
            if (rs.get(i) == r) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Adds a reminder, or replaces {@code old} (one that already went off is added anew with the edit). {@code when} is a
     * time from now, or with {@code at} a clock time. Returns why it was refused, or null when kept. A past {@code old}
     * leaves the Past list.
     */
    static String put(RemindersConfig.Reminder old, String when, boolean at, String note) {
        RemindersConfig cfg = RemindersConfig.getInstance();
        String w = when == null ? "" : when.trim();
        long now = System.currentTimeMillis();
        long due;
        if (at) {
            due = parseClock(w, now);
            if (due < 0) {
                return "\"" + cut(w) + "\" is not a clock time. Use 7:30 PM, 7pm or 19:30.";
            }
        } else {
            long ms = parseTime(w);
            if (ms < 0) {
                return "\"" + cut(w) + "\" is not a time. Use 10m, 1h30m, 45s or 2d.";
            }
            due = now + ms;
        }
        int index = indexOf(old);
        String text = text(note);
        if (index >= 0) {
            cfg.reminders().remove(index);
        }
        cfg.past().removeIf(p -> p == old);
        cfg.reminders().add(new RemindersConfig.Reminder(due, text, old != null && old.hud(), w, at));
        cfg.reminders().sort(Comparator.comparingLong(RemindersConfig.Reminder::dueMs));
        cfg.saveList();
        return null;
    }

    /** Keeps {@code old}'s time and takes the new note (an edit that left the time alone). */
    static void rename(RemindersConfig.Reminder old, String note) {
        int i = indexOf(old);
        if (i >= 0) {
            RemindersConfig.getInstance().reminders().set(i,
                    new RemindersConfig.Reminder(old.dueMs(), text(note), old.hud(), old.when(), old.at()));
            RemindersConfig.getInstance().saveList();
        }
    }

    /** Starts a past reminder again: the same time from now, or the next time the clock reads it. */
    static String restart(RemindersConfig.Reminder old) {
        return put(old, old.when(), old.at(), old.text());
    }

    static void deletePast(RemindersConfig.Reminder r) {
        RemindersConfig.getInstance().past().removeIf(p -> p == r);
        RemindersConfig.getInstance().saveList();
    }

    static void clearPast() {
        RemindersConfig.getInstance().past().clear();
        RemindersConfig.getInstance().saveList();
    }

    private static String text(String note) {
        String t = note == null ? "" : note.trim();
        return t.isEmpty() ? "Reminder" : t.length() > 200 ? t.substring(0, 200) : t;
    }

    private static String cut(String s) {
        return s.length() > 16 ? s.substring(0, 16) : s;
    }

    static void remove(RemindersConfig.Reminder r) {
        int i = indexOf(r);
        if (i >= 0) {
            RemindersConfig.getInstance().reminders().remove(i);
            RemindersConfig.getInstance().saveList();
        }
    }

    static void clear() {
        RemindersConfig cfg = RemindersConfig.getInstance();
        cfg.reminders().clear();
        cfg.saveList();
    }

    /** Flips {@code r}'s Show on HUD; returns the record that replaced it (or {@code r} when it is gone). */
    static RemindersConfig.Reminder toggleHud(RemindersConfig.Reminder r) {
        int i = indexOf(r);
        if (i < 0) {
            return r;
        }
        RemindersConfig.Reminder n = new RemindersConfig.Reminder(r.dueMs(), r.text(), !r.hud(), r.when(), r.at());
        RemindersConfig.getInstance().reminders().set(i, n);
        RemindersConfig.getInstance().saveList();
        return n;
    }

    private static void tick(Minecraft client) {
        RemindersConfig cfg = RemindersConfig.getInstance();
        if (!cfg.isEnabled() || client.player == null || cfg.reminders().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        RemindersConfig.Reminder r = cfg.reminders().get(0);
        if (r.dueMs() > now) {
            return;
        }
        cfg.reminders().remove(0);
        cfg.past().add(0, new RemindersConfig.Reminder(now, r.text(), r.hud(), r.when(), r.at()));
        if (cfg.past().size() > RemindersConfig.MAX_PAST) {
            cfg.past().remove(cfg.past().size() - 1);
        }
        cfg.saveList();
        fired++;
        lastFired = r.text();
        ModChat.send(FEATURE, ModChat.good("Reminder: "), ModChat.value(r.text()));
        if (cfg.isTitle()) {
            lastTitle = "§eReminder";
            com.killer560.hub.util.Alerts.showTitle(lastTitle, "§f" + r.text(), 0, 60, 10);
        }
        if (cfg.isSound()) {
            com.killer560.hub.util.Alerts.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.2f);
        }
    }

    /** "1h 2m", "12m 30s", "45s". */
    static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 86400) {
            return (s / 86400) + "d " + (s % 86400) / 3600 + "h";
        }
        if (s >= 3600) {
            return (s / 3600) + "h " + (s % 3600) / 60 + "m";
        }
        if (s >= 60) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        return s + "s";
    }

    /** "1h29m5s": a duration {@link #parseTime} reads back (the menu's Edit). */
    static String compact(long ms) {
        long s = Math.max(1, ms / 1000);
        StringBuilder b = new StringBuilder();
        long[] unit = {86400, 3600, 60, 1};
        String[] name = {"d", "h", "m", "s"};
        for (int i = 0; i < 4; i++) {
            if (s >= unit[i]) {
                b.append(s / unit[i]).append(name[i]);
                s %= unit[i];
            }
        }
        return b.toString();
    }

    /** "7:30 PM" for an epoch ms. */
    static String clock(long dueMs) {
        return CLOCK_OUT.format(Instant.ofEpochMilli(dueMs).atZone(ZoneId.systemDefault()));
    }

    /** When a past reminder went off: the clock time, with the date once it is not today. */
    static String fired(long ms, long now) {
        ZonedDateTime t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault());
        return t.toLocalDate().equals(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())
                ? clock(ms) : DATE_OUT.format(t);
    }

    /** Testkit: reminders that went off since the game started. */
    public static int fired() {
        return fired;
    }

    public static String lastFired() {
        return lastFired;
    }

    /** Testkit: the last title shown, or null. */
    public static String lastTitle() {
        return lastTitle;
    }
}
