package com.killer560.hub.chocolatefactory;

import com.killer560.hub.chocolatefactory.egg.HoppityCalendar;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** The stats panel's lines, as label and value, in the player's order. */
public final class CfStats {

    /** Every line the panel can show. EMPTY_n are spacers. */
    public enum Line {
        HEADER("Title"), CURRENT("Current Chocolate"), THIS_PRESTIGE("This Prestige"), ALL_TIME("All-time"),
        TIME_TO_PRESTIGE("Time To Prestige"), EMPTY("Blank Line 1"), PER_SECOND("Per Second"), PER_MINUTE("Per Minute"),
        PER_HOUR("Per Hour"), PER_DAY("Per Day"), EMPTY_2("Blank Line 2"), MULTIPLIER("Chocolate Multiplier"), BARN("Barn"),
        TIME_TOWER("Time Tower"), TIME_TOWER_FULL("Full Tower Charges"), LEADERBOARD_POS("Leaderboard Position"),
        TIME_TO_BEST_UPGRADE("Best Upgrade"),
        // Off until picked.
        RAW_PER_SECOND("Raw Per Second"), CHOCOLATE_UNTIL_PRESTIGE("Chocolate To Prestige"), EMPTY_3("Blank Line 3"),
        EMPTY_4("Blank Line 4"), EMPTY_5("Blank Line 5"), HITMAN_HEADER("Rabbit Hitman Title"),
        AVAILABLE_HITMAN_EGGS("Available Hitman Eggs"), OPEN_HITMAN_SLOTS("Open Hitman Slots"),
        HITMAN_SLOT_COOLDOWN("Hitman Slot Cooldown"), HITMAN_ALL_SLOTS("All Hitman Slots Cooldown"),
        HITMAN_FULL_SLOTS("Full Hitman Slots"), HITMAN_28_SLOTS("Hitman Claims");

        public final String label;

        Line(String label) {
            this.label = label;
        }

        public boolean defaultOn() {
            return ordinal() <= TIME_TO_BEST_UPGRADE.ordinal();
        }

        public boolean blank() {
            return name().startsWith("EMPTY");
        }
    }

    /** How a value is colored: the theme's accent, or a fixed good/bad/quiet meaning. */
    public enum Tone { ACCENT, GOOD, BAD, QUIET, TITLE }

    public record Row(Line line, String label, String value, Tone tone) {
        public String plain() {
            return value.isEmpty() ? label : label + ": " + value;
        }
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, MMM d h:mm a", Locale.US);

    private CfStats() {
    }

    public static List<Row> rows(CfData d, long now, List<Line> shown) {
        List<Row> out = new ArrayList<>();
        long made = d.made(now);
        double perSecond = d.perSecond(now);
        boolean lastPrestige = d.prestigeNeeds == 0;
        for (Line l : shown) {
            switch (l) {
                case HEADER -> out.add(new Row(l, "Chocolate Factory" + (d.prestige > 0 ? " " + roman(d.prestige) : ""), "", Tone.TITLE));
                case CURRENT -> add(out, l, "Current Chocolate", number(d.chocolate + made) + (d.atMax() ? " Max!" : ""),
                        d.atMax() ? Tone.BAD : Tone.ACCENT);
                case THIS_PRESTIGE -> {
                    if (d.prestige != 1 && d.thisPrestige >= 0) {
                        add(out, l, "This Prestige", number(d.thisPrestige + made), Tone.ACCENT);
                    }
                }
                case ALL_TIME -> {
                    if (d.allTime >= 0) {
                        add(out, l, "All-time", number(d.allTime + made), Tone.ACCENT);
                    }
                }
                case PER_SECOND -> add(out, l, "Per Second", number(perSecond), Tone.ACCENT);
                case PER_MINUTE -> add(out, l, "Per Minute", number(perSecond * 60), Tone.ACCENT);
                case PER_HOUR -> add(out, l, "Per Hour", number(perSecond * 3600), Tone.ACCENT);
                case PER_DAY -> add(out, l, "Per Day", number(perSecond * 86400), Tone.ACCENT);
                case MULTIPLIER -> add(out, l, "Chocolate Multiplier",
                        String.format(Locale.US, "%.3f", d.mult + (d.towerActive(now) ? d.towerBonus : 0)), Tone.ACCENT);
                case BARN -> {
                    if (d.barnMax >= 0) {
                        add(out, l, "Barn", d.barn + "/" + d.barnMax + " Rabbits", Tone.ACCENT);
                    }
                }
                case LEADERBOARD_POS -> add(out, l, "Position", "#" + (d.leaderboard > 0 ? number(d.leaderboard) : "???")
                        + (d.percentile >= 0 ? " Top " + d.percentile + "%" : ""), Tone.ACCENT);
                case TIME_TOWER -> {
                    if (d.towerCharges >= 0) {
                        add(out, l, "Time Tower", d.towerActive(now) ? "Active" : d.charges(now) + "/" + d.towerMax + " Charges",
                                d.towerActive(now) ? Tone.GOOD : Tone.ACCENT);
                    }
                }
                case TIME_TOWER_FULL -> {
                    if (d.towerCharges >= 0) {
                        long at = d.towerFullAt(now);
                        boolean full = d.charges(now) >= d.towerMax;
                        add(out, l, "Full Tower Charges", full ? "Now" : at == 0 ? "?" : time((at - now) / 1000),
                                full ? Tone.GOOD : Tone.ACCENT);
                        if (full || at != 0) {
                            add(out, l, "Happens at", full ? "Now"
                                    : DATE.format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())), Tone.ACCENT);
                        }
                    }
                }
                case TIME_TO_PRESTIGE, CHOCOLATE_UNTIL_PRESTIGE -> prestigeRow(out, l, d, now, made, lastPrestige);
                case RAW_PER_SECOND -> add(out, l, "Raw Per Second", number(d.raw), Tone.ACCENT);
                case TIME_TO_BEST_UPGRADE -> {
                    if (d.bestCost > 0) {
                        until(out, l, "Best Upgrade", d.secondsFor(d.bestCost - d.chocolate, now));
                    }
                }
                case HITMAN_HEADER -> {
                    if (d.hitmanSlots >= 0) {
                        out.add(new Row(l, "Rabbit Hitman", "", Tone.TITLE));
                    }
                }
                case AVAILABLE_HITMAN_EGGS, OPEN_HITMAN_SLOTS, HITMAN_SLOT_COOLDOWN, HITMAN_ALL_SLOTS, HITMAN_FULL_SLOTS,
                        HITMAN_28_SLOTS -> hitmanRow(out, l, d, now);
                default -> out.add(new Row(l, "", "", Tone.QUIET));
            }
        }
        return out;
    }

    private static void prestigeRow(List<Row> out, Line l, CfData d, long now, long made, boolean lastPrestige) {
        boolean time = l == Line.TIME_TO_PRESTIGE;
        if (!lastPrestige) {
            if (d.prestigeNeeds < 0 || d.thisPrestige < 0) {
                return;
            }
            long missing = d.prestigeNeeds - d.thisPrestige;
            if (time) {
                until(out, l, "Time To Prestige", d.secondsFor(missing, now));
            } else {
                boolean ready = missing - made <= 0;
                add(out, l, "Chocolate To Prestige", ready ? "Prestige Available" : number(missing - made),
                        ready ? Tone.GOOD : Tone.ACCENT);
            }
            return;
        }
        long next = d.nextMilestone(d.allTime + made);
        if (next <= 0) {
            return;
        }
        if (time) {
            until(out, l, "Time To Next Milestone", d.secondsFor(next - d.allTime, now));
        } else {
            add(out, l, "Chocolate To Next Milestone", number(next - d.allTime - made), Tone.ACCENT);
        }
    }

    private static final long SLOT_MS = 20 * 60_000L;

    private static void hitmanRow(List<Row> out, Line l, CfData d, long now) {
        if (d.hitmanSlots < 0) {
            return;
        }
        int eggs = Math.max(0, d.hitmanEggs);
        long allLeft = Math.max(0, d.hitmanAllReady - now);
        int open = d.hitmanSlots - eggs - (int) ((allLeft + SLOT_MS - 1) / SLOT_MS);
        switch (l) {
            case AVAILABLE_HITMAN_EGGS -> add(out, l, "Available Hitman Eggs", eggs > 0 ? "" + eggs : "None",
                    eggs > 0 ? Tone.ACCENT : Tone.QUIET);
            case OPEN_HITMAN_SLOTS -> add(out, l, "Open Hitman Slots", "" + Math.max(0, open), Tone.ACCENT);
            case HITMAN_SLOT_COOLDOWN -> ready(out, l, "Hitman Slot Cooldown", d.hitmanSlotReady - now);
            case HITMAN_ALL_SLOTS -> ready(out, l, "All Hitman Slots Cooldown", allLeft);
            default -> {
                if (!HoppityCalendar.huntActive(now)) {
                    return;
                }
                if (l == Line.HITMAN_FULL_SLOTS) {
                    add(out, l, "Full Hitman Slots", open <= 0 ? "Cooldown..." : time((nthEgg(open, now) - now) / 1000), Tone.ACCENT);
                } else {
                    // Every purchased slot claimed: each needs to be off cooldown and needs an egg to spawn for it.
                    long slots = open >= d.hitmanSlots - eggs ? 0 : allLeft;
                    long eggsReady = open > 0 ? nthEgg(open, now) - now : 0;
                    ready(out, l, d.hitmanSlots + " Hitman Claims", Math.max(slots, eggsReady));
                }
            }
        }
    }

    /** When the {@code n}th meal egg from now spawns. */
    private static long nthEgg(int n, long now) {
        long t = now;
        for (int i = 0; i < Math.min(n, 100); i++) {
            long soonest = Long.MAX_VALUE;
            for (HoppityCalendar.Meal m : HoppityCalendar.Meal.values()) {
                soonest = Math.min(soonest, HoppityCalendar.nextSpawn(m, t));
            }
            t = soonest;
        }
        return t;
    }

    private static void ready(List<Row> out, Line l, String label, long ms) {
        add(out, l, label, ms <= 0 ? "All Ready" : time(ms / 1000), ms <= 0 ? Tone.GOOD : Tone.ACCENT);
    }

    private static void until(List<Row> out, Line l, String label, long secs) {
        add(out, l, label, secs < 0 ? "Never" : secs == 0 ? "Now" : time(secs), secs < 0 ? Tone.BAD : secs == 0 ? Tone.GOOD : Tone.ACCENT);
    }

    private static void add(List<Row> out, Line l, String label, String value, Tone tone) {
        out.add(new Row(l, label, value, tone));
    }

    /** "1d 13h 59m 4s", at most {@code units} parts. */
    public static String time(long secs, int units) {
        long[] parts = {secs / 86400, secs % 86400 / 3600, secs % 3600 / 60, secs % 60};
        String[] suffix = {"d", "h", "m", "s"};
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 4 && units > 0; i++) {
            if (parts[i] > 0 || (i == 3 && b.isEmpty())) {
                b.append(b.isEmpty() ? "" : " ").append(parts[i]).append(suffix[i]);
                units--;
            }
        }
        return b.toString();
    }

    public static String time(long secs) {
        return time(Math.max(0, secs), 4);
    }

    /** "3,780.72". */
    public static String number(double v) {
        return v == Math.rint(v) ? String.format(Locale.US, "%,d", (long) v)
                : String.format(Locale.US, "%,.2f", v);
    }

    static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n > 0 && n < r.length ? r[n] : "" + n;
    }

    /** The lines to show, in order: {@code order} and {@code hidden} are comma-separated enum names; a line the saved
     *  order does not know goes at the end with its default. */
    public static List<Line> order(String order) {
        List<Line> out = new ArrayList<>();
        for (String s : order.split(",")) {
            for (Line l : Line.values()) {
                if (l.name().equals(s) && !out.contains(l)) {
                    out.add(l);
                }
            }
        }
        Arrays.stream(Line.values()).filter(l -> !out.contains(l)).forEach(out::add);
        return out;
    }
}
