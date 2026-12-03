package com.killer560.hub.qol;

import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCommands;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvents;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reminders : {@code /remind <time> <note>} - "10m Check the forge", "1h30m Cookie" - shows the note
 * as a title, in chat and with a ping once the time is up. Reminders are kept between sessions in their own file, so one
 * due while the game was closed goes off the first time you are in a world again. {@code /remind list} shows them,
 * {@code /remind remove <n>} and {@code /remind clear} take them away. At most 20; times up to 7 days.
 */
public final class RemindersFeature {

    private static final String FEATURE = "Reminders";
    static final Pattern TIME = Pattern.compile("^(?:(\\d{1,3})d)?(?:(\\d{1,3})h)?(?:(\\d{1,4})m)?(?:(\\d{1,5})s)?$");
    static final long MAX_MS = 7L * 24 * 3600 * 1000;

    private static int fired;
    private static String lastFired;
    private static String lastTitle;

    private RemindersFeature() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("remind")
                        .executes(c -> command(""))
                        .then(ClientCommands.argument("args", StringArgumentType.greedyString())
                                .suggests((c, b) -> {
                                    for (String s : new String[]{"list", "clear", "remove", "10m", "1h"}) {
                                        b.suggest(s);
                                    }
                                    return b.buildFuture();
                                })
                                .executes(c -> command(StringArgumentType.getString(c, "args"))))));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RemindersFeature.tick",
                FeatureBits.register("Reminders tick", () -> RemindersConfig.getInstance().isEnabled()),
                RemindersFeature::tick));
    }

    /** Milliseconds for "1h30m", "45s", "2d"; -1 when it is not a time or is 0 or over 7 days. */
    static long parseTime(String s) {
        if (s == null || s.isEmpty() || s.length() > 16) {
            return -1;
        }
        Matcher m = TIME.matcher(s.toLowerCase(Locale.ROOT));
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
        return ms <= 0 || ms > MAX_MS ? -1 : ms;
    }

    static int command(String args) {
        RemindersConfig cfg = RemindersConfig.getInstance();
        if (!cfg.isEnabled()) {
            ServerCommands.toServer(args.isEmpty() ? "remind" : "remind " + args);
            return 1;
        }
        String a = args.trim();
        String lower = a.toLowerCase(Locale.ROOT);
        if (a.isEmpty()) {
            ModChat.send(FEATURE, ModChat.text("Usage: "), ModChat.value("/remind <time> <note>"),
                    ModChat.dim(" (10m, 1h30m, 2d), /remind list, /remind remove <n>, /remind clear"));
            return 1;
        }
        if (lower.equals("list")) {
            list(cfg);
            return 1;
        }
        if (lower.equals("clear")) {
            int n = cfg.reminders().size();
            cfg.reminders().clear();
            cfg.saveList();
            ModChat.send(FEATURE, ModChat.text("Cleared " + n + " reminder" + (n == 1 ? "" : "s") + "."));
            return 1;
        }
        if (lower.startsWith("remove")) {
            String num = a.substring(6).trim();
            int i;
            try {
                i = Integer.parseInt(num);
            } catch (NumberFormatException e) {
                i = -1;
            }
            if (i < 1 || i > cfg.reminders().size()) {
                ModChat.send(FEATURE, ModChat.bad("No reminder " + num + "."), ModChat.dim(" /remind list numbers them."));
                return 1;
            }
            RemindersConfig.Reminder r = cfg.reminders().remove(i - 1);
            cfg.saveList();
            ModChat.send(FEATURE, ModChat.text("Removed "), ModChat.value(r.text()));
            return 1;
        }
        int space = a.indexOf(' ');
        String time = space < 0 ? a : a.substring(0, space);
        String text = space < 0 ? "" : a.substring(space + 1).trim();
        long ms = parseTime(time);
        if (ms < 0) {
            ModChat.send(FEATURE, ModChat.bad("\"" + (time.length() > 16 ? time.substring(0, 16) : time)
                    + "\" is not a time."), ModChat.dim(" Use 10m, 1h30m, 45s or 2d (up to 7 days)."));
            return 1;
        }
        if (cfg.reminders().size() >= RemindersConfig.MAX_REMINDERS) {
            ModChat.send(FEATURE, ModChat.bad("You already have " + RemindersConfig.MAX_REMINDERS + " reminders."));
            return 1;
        }
        String note = text.isEmpty() ? "Reminder" : text.length() > 200 ? text.substring(0, 200) : text;
        add(System.currentTimeMillis() + ms, note);
        ModChat.send(FEATURE, ModChat.text("I will remind you in "), ModChat.value(duration(ms)),
                ModChat.text(": "), ModChat.value(note));
        return 1;
    }

    /** Adds a reminder due at {@code dueMs}. Package-private for a harness. */
    static void add(long dueMs, String text) {
        RemindersConfig cfg = RemindersConfig.getInstance();
        cfg.reminders().add(new RemindersConfig.Reminder(dueMs, text));
        cfg.reminders().sort(Comparator.comparingLong(RemindersConfig.Reminder::dueMs));
        cfg.saveList();
    }

    private static void list(RemindersConfig cfg) {
        List<RemindersConfig.Reminder> rs = cfg.reminders();
        if (rs.isEmpty()) {
            ModChat.send(FEATURE, ModChat.text("No reminders."));
            return;
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < rs.size(); i++) {
            RemindersConfig.Reminder r = rs.get(i);
            ModChat.send(FEATURE, ModChat.value((i + 1) + ". "), ModChat.text(r.text()),
                    ModChat.dim(" in " + duration(r.dueMs() - now)));
        }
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
        cfg.saveList();
        fired++;
        lastFired = r.text();
        ModChat.send(FEATURE, ModChat.good("Reminder: "), ModChat.value(r.text()));
        if (cfg.isTitle()) {
            lastTitle = "§eReminder";
            DungeonAlertsFeature.showTitle(lastTitle, "§f" + r.text(), 0, 60, 10);
        }
        if (cfg.isSound()) {
            DungeonAlertsFeature.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 1.2f);
        }
    }

    /** "1h 2m", "12m 30s", "45s". */
    static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) {
            return (s / 3600) + "h " + (s % 3600) / 60 + "m";
        }
        if (s >= 60) {
            return (s / 60) + "m " + (s % 60) + "s";
        }
        return s + "s";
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
