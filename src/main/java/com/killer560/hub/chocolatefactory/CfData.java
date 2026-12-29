package com.killer560.hub.chocolatefactory;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ItemNbt;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the Chocolate Factory menus last said, per account, so the stats and alerts work while the menu is closed.
 * Every number is one the server showed; 0 or -1 means not seen yet.
 */
public final class CfData {

    public long chocolate;
    public long thisPrestige = -1;
    public long allTime = -1;
    public long maxChocolate;
    /** Chocolate this prestige the next prestige asks for; 0 once the lore shows no next prestige. */
    public long prestigeNeeds = -1;
    public int prestige;
    public double cps;
    public double raw;
    public double mult;
    public long savedAt;
    public int barn = -1;
    public int barnMax = -1;
    public int towerCharges = -1;
    public int towerMax;
    public int towerLevel;
    public double towerBonus;
    public int chargeHours = 8;
    public long towerEnds;
    public long towerNext;
    public long leaderboard;
    public double percentile = -1;
    public int hitmanEggs = -1;
    public int hitmanSlots = -1;
    public long hitmanSlotReady;
    public long hitmanAllReady;
    public long bestCost;
    public int totalRabbits;
    public long shopYear;
    public String goalName = "";
    public long goal;
    public List<Long> milestones = new ArrayList<>();
    public Map<String, Long> strayCount = new LinkedHashMap<>();
    public Map<String, Long> strayChoc = new LinkedHashMap<>();

    private static final Gson GSON = new Gson();
    private static CfData instance;
    /** The account's file {@link #instance} was read from. */
    private static SharedFile file;
    /** Handed out while the store is read on SharedWriter (a read can wait seconds on another instance's lock). */
    private static CfData pending;
    private static int generation;
    private static boolean dirty;

    static {
        // The in-game account switcher: what the old account had unsaved goes to its own file.
        SharedRecords.onAccountChange(() -> {
            save();
            instance = null;
            pending = null;
            dirty = false;
            generation++;
        });
    }

    /** Client thread. The saved record is read on SharedWriter; an empty one stands in until it lands. */
    public static CfData get() {
        if (instance != null) {
            return instance;
        }
        if (pending == null) {
            pending = new CfData();
            int g = generation;
            SharedFile from = file = SharedRecords.file(RecordCatalog.CHOCOLATE);
            SharedWriter.submit(() -> {
                CfData d = read(from);
                Minecraft.getInstance().execute(() -> land(g, d));
            });
        }
        return pending;
    }

    private static CfData read(SharedFile from) {
        CfData d = null;
        try {
            d = GSON.fromJson(SharedRecords.load(from), CfData.class);
        } catch (Exception ignored) {
        }
        return d == null ? new CfData() : d;
    }

    private static void land(int g, CfData loaded) {
        if (g != generation || pending == null) {
            return;
        }
        // Strays caught meanwhile are counters; the menu readings are read again on the next look.
        pending.strayCount.forEach((k, v) -> loaded.strayCount.merge(k, v, Long::sum));
        pending.strayChoc.forEach((k, v) -> loaded.strayChoc.merge(k, v, Long::sum));
        instance = loaded;
        pending = null;
    }

    static void changed() {
        dirty = true;
    }

    /** Writes off the render thread, only when something changed. */
    static void save() {
        if (!dirty) {
            return;
        }
        if (instance == null) {
            if (pending == null) {
                return;
            }
            // Rare: something must be written before the background read landed, so it is read here.
            land(generation, read(file));
        }
        dirty = false;
        JsonObject root = GSON.toJsonTree(instance).getAsJsonObject();
        SharedFile target = file;
        SharedWriter.submit(() -> SharedRecords.save(target, root));
    }

    private static final String NUM = "([\\d][\\d,]*(?:\\.\\d+)?[kKMBT]?)";
    private static final Pattern PER_SECOND = Pattern.compile("([\\d,]+(?:\\.\\d+)?) (?:Chocolate )?per second");
    private static final Pattern MULT = Pattern.compile("Total Multiplier: ([\\d.]+)x");
    private static final Pattern ALL_TIME = Pattern.compile("All-time Chocolate: " + NUM);
    private static final Pattern THIS_PRESTIGE = Pattern.compile("Chocolate this Prestige: " + NUM);
    private static final Pattern MAX_CHOC = Pattern.compile("Max Chocolate: " + NUM);
    private static final Pattern NEEDS = Pattern.compile("Requires " + NUM + " Chocolate this");
    private static final Pattern PRESTIGE = Pattern.compile("^Chocolate Factory ([IVXLC]+)$");
    private static final Pattern BARN = Pattern.compile("Your Barn: (\\d+)/(\\d+) Rabbits");
    private static final Pattern CHARGES = Pattern.compile("Charges:\\s*(\\d+)\\s*/\\s*(\\d+)");
    private static final Pattern STATUS = Pattern.compile("Status: (INACTIVE|ACTIVE)\\s*([\\dhms ]*)");
    private static final Pattern NEXT_CHARGE = Pattern.compile("Next Charge: ([\\dhms ]+)");
    private static final Pattern CHARGE_EVERY = Pattern.compile("every (\\d+) ?(?:h\\b|hours)");
    private static final Pattern TOWER_BONUS = Pattern.compile("\\+([\\d.]+)x");
    private static final Pattern PLACE = Pattern.compile("You are #([\\d,]+)");
    private static final Pattern TOP = Pattern.compile("top ([\\d.]+)% of players");
    private static final Pattern HIT_EGGS = Pattern.compile("Available eggs: (\\d+)");
    private static final Pattern HIT_SLOTS = Pattern.compile("Purchased slots: (\\d+)/");
    private static final Pattern HIT_SLOT_CD = Pattern.compile("Slot cooldown: ([\\dhms ]+)");
    private static final Pattern HIT_ALL_CD = Pattern.compile("All slots in: ([\\dhms ]+)");
    static final Pattern MILESTONE_NEEDS = Pattern.compile("Requires " + NUM + " all-time Chocolate");
    private static final Pattern DURATION = Pattern.compile("(\\d+)\\s*([dhms])");

    /** "1,482", "150M", "1.5B". */
    public static long amount(String s) {
        if (s == null || s.isEmpty()) {
            return -1;
        }
        double scale = switch (Character.toUpperCase(s.charAt(s.length() - 1))) {
            case 'K' -> 1e3;
            case 'M' -> 1e6;
            case 'B' -> 1e9;
            case 'T' -> 1e12;
            default -> 1;
        };
        try {
            double v = Double.parseDouble((scale == 1 ? s : s.substring(0, s.length() - 1)).replace(",", ""));
            return Math.round(v * scale);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "7h59m58s" or "8m 6s" in milliseconds. */
    public static long durationMs(String s) {
        long ms = 0;
        Matcher m = DURATION.matcher(s);
        while (m.find()) {
            ms += Long.parseLong(m.group(1)) * switch (m.group(2)) {
                case "d" -> 86_400_000L;
                case "h" -> 3_600_000L;
                case "m" -> 60_000L;
                default -> 1000L;
            };
        }
        return ms;
    }

    private static String text(List<ItemStack> slots, String namePart, int fallback) {
        int i = ChocolateFactoryMenu.findByName(slots, namePart, fallback);
        // Joined so a sentence the lore wraps onto two lines still matches.
        return String.join(" ", ChocolateFactoryMenu.lore(slots, i));
    }

    private static String group(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static double decimal(String s, double otherwise) {
        try {
            return s == null ? otherwise : Double.parseDouble(s.replace(",", ""));
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /** Takes in everything the factory menu shows. */
    void readFactory(List<ItemStack> slots, long now) {
        String name = ChocolateFactoryMenu.name(slots, ChocolateFactoryMenu.INFO_SLOT);
        long held = amount(group(Pattern.compile("^([\\d,]+) Chocolate"), name));
        String info = String.join(" ", ChocolateFactoryMenu.lore(slots, ChocolateFactoryMenu.INFO_SLOT));
        double perSecond = decimal(group(PER_SECOND, info), -1);
        if (held < 0 || perSecond < 0) {
            return; // not the factory's info item: keep what is known
        }
        chocolate = held;
        cps = perSecond;
        savedAt = now;
        long v = amount(group(ALL_TIME, info));
        if (v >= 0) {
            allTime = v;
        }
        int prestigeSlot = ChocolateFactoryMenu.findPrefix(slots, "Chocolate Factory ", 27);
        String pName = ChocolateFactoryMenu.name(slots, prestigeSlot);
        Matcher pm = PRESTIGE.matcher(pName);
        if (pm.matches()) {
            prestige = ChocolateFactoryMenu.romanTier(pName);
            String lore = String.join(" ", ChocolateFactoryMenu.lore(slots, prestigeSlot));
            long t = amount(group(THIS_PRESTIGE, lore));
            if (t >= 0) {
                thisPrestige = t;
            }
            maxChocolate = Math.max(0, amount(group(MAX_CHOC, lore)));
            long needs = amount(group(NEEDS, lore));
            prestigeNeeds = needs >= 0 ? needs : lore.contains("PRESTIGE ➜") ? prestigeNeeds : 0;
        }
        String production = text(slots, "Chocolate Production", ChocolateFactoryMenu.PRODUCTION_SLOT);
        mult = decimal(group(MULT, production), 1.0);
        String tower = text(slots, "Time Tower", ChocolateFactoryMenu.TIME_TOWER_SLOT);
        int towerSlot = ChocolateFactoryMenu.findByName(slots, "Time Tower", -1);
        if (towerSlot < 0) {
            towerCharges = -1;
        }
        towerLevel = towerSlot < 0 ? 0 : ChocolateFactoryMenu.romanTier(ChocolateFactoryMenu.name(slots, towerSlot));
        Matcher charges = CHARGES.matcher(tower);
        if (towerSlot >= 0 && charges.find()) {
            towerCharges = Integer.parseInt(charges.group(1));
            towerMax = Integer.parseInt(charges.group(2));
        }
        if (towerSlot >= 0) {
            towerBonus = decimal(group(TOWER_BONUS, tower), towerLevel * 0.1);
            chargeHours = (int) decimal(group(CHARGE_EVERY, tower), 8);
        }
        Matcher status = STATUS.matcher(tower);
        towerEnds = towerSlot >= 0 && status.find() && status.group(1).equals("ACTIVE")
                ? now + Math.max(1000L, durationMs(status.group(2))) : 0;
        String next = group(NEXT_CHARGE, tower);
        towerNext = next == null ? 0 : now + durationMs(next);
        // The rate shown already carries the multiplier (and the Time Tower while it runs).
        double permanent = towerEnds > now ? Math.max(0.01, mult - towerBonus) : mult;
        raw = mult > 0 ? cps / mult : cps;
        mult = permanent; // kept without the Time Tower, which is added back while it runs
        Matcher barnM = BARN.matcher(text(slots, "Rabbit Barn", 35));
        if (barnM.find()) {
            barn = Integer.parseInt(barnM.group(1));
            barnMax = Integer.parseInt(barnM.group(2));
        }
        String rank = text(slots, "Chocolate Factory Ranking", 52);
        leaderboard = Math.max(0, amount(group(PLACE, rank)));
        percentile = decimal(group(TOP, rank), -1);
        String hit = text(slots, "Rabbit Hitman", 51);
        String eggs = group(HIT_EGGS, hit);
        String bought = group(HIT_SLOTS, hit);
        if (eggs != null && bought != null) {
            hitmanEggs = Integer.parseInt(eggs);
            hitmanSlots = Integer.parseInt(bought);
            String one = group(HIT_SLOT_CD, hit);
            String all = group(HIT_ALL_CD, hit);
            hitmanSlotReady = one == null ? 0 : now + durationMs(one);
            hitmanAllReady = all == null ? 0 : now + durationMs(all);
        }
        changed();
    }

    /** Learns the all-time thresholds from the Milestones menu, for the next-milestone line at the last prestige. */
    void readMilestones(List<ItemStack> slots) {
        TreeSet<Long> all = new TreeSet<>(milestones);
        for (ItemStack stack : slots) {
            String n = group(MILESTONE_NEEDS, String.join(" ", ItemNbt.lore(stack)));
            if (n != null) {
                all.add(amount(n));
            }
        }
        if (all.size() != milestones.size()) {
            milestones = new ArrayList<>(all);
            changed();
        }
    }

    public boolean towerActive(long now) {
        return towerEnds > now;
    }

    /** Chocolate per second right now. */
    public double perSecond(long now) {
        return raw * (mult + (towerActive(now) ? towerBonus : 0));
    }

    public boolean atMax() {
        return maxChocolate > 0 && chocolate >= maxChocolate;
    }

    /** Chocolate made since the menu was last read. */
    public long made(long now) {
        if (savedAt <= 0 || atMax()) {
            return 0;
        }
        long boosted = Math.max(0, Math.min(now, towerEnds) - savedAt);
        long made = (long) (raw * mult * (now - savedAt) / 1000.0 + raw * towerBonus * boosted / 1000.0);
        return maxChocolate > 0 ? Math.min(made, maxChocolate - chocolate) : made;
    }

    /** Seconds from now until {@code missing} more chocolate than the last read is made: 0 now, -1 never. */
    public long secondsFor(long missing, long now) {
        if (missing <= 0) {
            return 0;
        }
        double base = raw * mult;
        if (base <= 0) {
            return -1;
        }
        double active = Math.max(0, towerEnds - savedAt) / 1000.0;
        double fast = raw * (mult + towerBonus);
        double secs = missing / fast < active ? missing / fast : active + (missing - active * fast) / base;
        return Math.max(0, (long) Math.ceil(secs - (now - savedAt) / 1000.0));
    }

    /** Charges now, counting the ones recharged since the read. */
    public int charges(long now) {
        int c = towerCharges;
        if (c < 0 || towerNext <= 0) {
            return c;
        }
        for (long t = towerNext; t <= now && c < towerMax; t += chargeHours * 3_600_000L) {
            c++;
        }
        return c;
    }

    /** When every charge is back, or 0 when already full or unknown. */
    public long towerFullAt(long now) {
        if (towerCharges < 0 || towerNext <= 0 || charges(now) >= towerMax) {
            return 0;
        }
        return towerNext + (towerMax - towerCharges - 1) * chargeHours * 3_600_000L;
    }

    /** The next all-time milestone above {@code now}'s all-time total, or 0 when unknown. */
    public long nextMilestone(long allTimeNow) {
        for (long m : milestones) {
            if (m > allTimeNow) {
                return m;
            }
        }
        return 0;
    }
}
