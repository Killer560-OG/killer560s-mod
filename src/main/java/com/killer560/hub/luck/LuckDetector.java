package com.killer560.hub.luck;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.itemprotect.ItemProtect;
import com.killer560.hub.rngmeter.MagicFindTracker;
import com.killer560.hub.scoreboard.ScoreboardData;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds what How Lucky Are You counts, never from a player's chat line or a re-picked item:
 * <ul>
 * <li><b>Drop lines.</b> Hypixel's {@code RARE DROP!} ... {@code PET DROP!} lines, anchored at the start of the line, so
 *     typed chat (which starts with a channel, rank or name) never matches.</li>
 * <li><b>Slayer kills.</b> {@code SLAYER QUEST COMPLETE!} / {@code NICE! SLAYER BOSS SLAIN!} (once per 5 s) count one
 *     attempt at the boss and tier the sidebar showed in the last minute. The kill waits up to 3 s for Hypixel's
 *     "Zombie Slayer LVL 7 - ..." line so drops above his slayer level add nothing, and the slayer's RNG Meter raises its
 *     selected drop 1x to 3x as it fills.</li>
 * <li><b>Mob kills</b> ({@link LuckKills}): a mob he hit that dies counts one attempt at its wiki table.</li>
 * <li><b>Claims</b>: a Kuudra Paid Chest ({@link LuckKuudra}), a Crystal Nucleus loot message and a Superpairs claim
 *     each count an attempt with their items as drops.</li>
 * <li><b>Inventory gains</b> of a table item that has no drop line (dyes), only with no screen open. A gain is NOT a drop
 *     when the stack's Skyblock UUID was already seen in his inventory, when the same item left it in the last 10 minutes,
 *     or within 20 s of a drop line for the same item.</li>
 * </ul>
 * Dungeon chests are counted from the Croesus claim log instead ({@link LuckStore}).
 */
public final class LuckDetector {

    private static final Logger LOGGER = ModLog.get("killer560smod-luck");
    public static final String FEATURE = "Luck";

    /** A drop line. Group 1 the kind, 2 an amount, 3 the item, 4 the Magic Find. */
    static final Pattern DROP = Pattern.compile(
            "^(RARE|VERY RARE|CRAZY RARE|INSANE|PRAY TO RNGESUS|RNGESUS INCARNATE|PET) DROP!\\s+\\(?(?:(\\d{1,4})x )?"
                    + "(?:◆ )?([A-Za-z0-9'\\-:.,&! ]{1,64}?)\\)?"
                    + "(?:\\s+\\(\\+(\\d{1,6})%?[^)]{0,6}Magic Find!?\\))?(?:\\s+\\(\\+[^)]{1,20}\\))?$");
    static final Pattern SLAYER_DONE = Pattern.compile("^\\s*(?:SLAYER QUEST COMPLETE!|NICE! SLAYER BOSS SLAIN!)\\s*$");
    static final Pattern SLAYER_SIDEBAR = Pattern.compile("(Revenant Horror|Atoned Horror|Tarantula Broodfather|Conjoined Brood"
            + "|Sven Packmaster|Voidgloom Seraph|Inferno Demonlord|Riftstalker Bloodfiend|Bloodfiend)(?: (V|IV|III|II|I))?\\b");
    private static final Pattern PET_RARITY = Pattern.compile("^(?:COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC) ");
    /** Hypixel's line after a slayer kill: "Zombie Slayer LVL 7 - Next LVL in 46,100 XP!" or "... LVL 9 - LVL MAXED OUT!". Whole line, so chat never matches. */
    static final Pattern SLAYER_LEVEL = Pattern.compile("^(?:» )?(Zombie|Spider|Wolf|Enderman|Blaze|Vampire) Slayer LVL "
            + "(\\d{1,2}) - (?:Next LVL in [\\d,]{1,15} XP!|LVL MAXED OUT!)$");
    /** Credit for another player's kill; a Shard line names the mob (group 1), the loot line does not. */
    private static final Pattern LOOT_SHARE = Pattern.compile(
            "^LOOT SHARE You received (?:(?:a|an|\\d{1,3}) ([A-Za-z][A-Za-z' \\-]{0,40}?) Shards?\\b|loot\\b).*");
    /** "RNG Meter - 123,456 Stored XP" after a slayer kill (wording not seen live; a mismatch only skips the update). */
    static final Pattern METER_XP = Pattern.compile("^RNG Meter - ([\\d,]{1,15}) Stored XP$");
    /** The Crystal Nucleus loot message (the shelved Nucleus tracker's patterns, from the CrystalNucleusApi). */
    static final Pattern NUCLEUS_START = Pattern.compile("^\\s{0,64}CRYSTAL NUCLEUS LOOT BUNDLE\\s{0,64}$");
    static final Pattern NUCLEUS_END = Pattern.compile("^\\s{0,64}▬{20,128}\\s{0,64}$");
    private static final Pattern COUNT_PREFIX = Pattern.compile("^(\\d{1,6})x\\s+(.+)$");
    private static final Pattern COUNT_SUFFIX = Pattern.compile("^(.+?)\\s+x(\\d{1,6})$");
    /** Slayer XP per boss tier (Slayer page): the RNG Meter gains it from Tier III up. */
    private static final int[] SLAYER_XP = {0, 5, 25, 100, 500, 1500};
    private static final int[] VAMPIRE_XP = {0, 10, 25, 60, 120, 150};
    private static final long LEVEL_WAIT_MS = 3_000;
    private static final long MOB_MEMORY_MS = 15_000;

    private static final long QUEST_MEMORY_MS = 60_000;
    private static final long KILL_MEMORY_MS = 30_000;
    private static final long LOSS_MEMORY_MS = 10 * 60_000;
    private static final long CHAT_CREDIT_MS = 20_000;

    // Client thread only (chat subscribers and the tick both run there).
    private static String questActivity;
    private static long questSeenMs;
    private static String lastKillActivity;
    private static long lastKillMs;
    private static int ticks;
    /** A slayer kill waiting (up to {@link #LEVEL_WAIT_MS}) for Hypixel's level line, so locked drops are left out. */
    private record PendingKill(String activity, int magicFind, long atMs) {
    }
    private static PendingKill pendingKill;
    private static String lastMobActivity;
    private static long lastMobMs;
    /** The last distinct mob activities killed (newest first, at most 8), for drops of an Implosion's other mobs. */
    private static final java.util.ArrayDeque<String> RECENT_MOBS = new java.util.ArrayDeque<>();
    private static List<String> nucleusItems;
    private static long nucleusAtMs;
    /** The loot message ends with the bar it opens with, which ChatObserver drops as a repeat within 250 ms: the bundle also ends this long after its header. */
    private static final long NUCLEUS_MAX_MS = 1_500;

    private static Map<String, Integer> snapshot;
    private static final Set<String> SEEN_UUIDS = new HashSet<>();
    /** Item names whose stacks have carried a Skyblock UUID. */
    private static final Set<String> UUID_NAMES = new HashSet<>();
    /** Units per item name, kept as (time, count) batches oldest first, so a match is O(batches), not O(units). */
    private static final class Ledger {
        private record Batch(long atMs, int[] n) {
        }
        private final Map<String, Deque<Batch>> byName = new HashMap<>();

        void add(String name, int n, long now) {
            Deque<Batch> q = byName.computeIfAbsent(name, k -> new ArrayDeque<>());
            Batch last = q.peekLast();
            if (last != null && last.atMs() == now) {
                last.n()[0] += n;
            } else {
                q.addLast(new Batch(now, new int[] {n}));
            }
        }

        /** Takes up to {@code want} units of {@code name}, oldest first; returns how many it took. */
        int take(String name, int want) {
            Deque<Batch> q = byName.get(name);
            int got = 0;
            while (q != null && got < want && !q.isEmpty()) {
                Batch b = q.peekFirst();
                int t = Math.min(want - got, b.n()[0]);
                b.n()[0] -= t;
                got += t;
                if (b.n()[0] == 0) {
                    q.removeFirst();
                }
            }
            return got;
        }

        void expire(long now, long maxAgeMs) {
            byName.values().removeIf(q -> {
                while (!q.isEmpty() && now - q.peekFirst().atMs() > maxAgeMs) {
                    q.removeFirst();
                }
                return q.isEmpty();
            });
        }

        void clear() {
            byName.clear();
        }
    }
    private static final Ledger LOSSES = new Ledger();
    private static final Ledger CREDITS = new Ledger();

    // Test hooks (testkit reads them).
    static volatile String lastDecision = "";
    static volatile int excludedPickups;

    private LuckDetector() {
    }

    public static void register() {
        // Drop lines come straight from the system-chat event, not ChatObserver, which drops an identical line within
        // 250 ms (two mobs dying in one Implosion send identical drop lines a few ms apart).
        ChatObserver.subscribe(message -> {
            String raw = ChatObserver.raw(message);
            if (raw != null && !raw.contains("DROP!")) {
                onChat(raw);
            }
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            String raw = overlay ? null : ChatObserver.raw(message);
            if (raw != null && raw.contains("DROP!")) {
                onChat(raw);
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LuckDetector.onTick", LuckDetector::onTick));
    }

    private static boolean active() {
        return LuckConfig.getInstance().isEnabled() && SkyblockGate.allows();
    }

    static void onChat(String raw) {
        if (raw == null || !active()) {
            return;
        }
        if (nucleusItems != null) {
            onNucleusLine(raw);
            return;
        }
        if (!raw.contains("DROP!") && !raw.contains("SLAYER") && !raw.contains("Slayer LVL") && !raw.contains("RNG Meter")
                && !raw.contains("NUCLEUS") && !raw.contains(" hit ") && !raw.contains("LOOT SHARE")) {
            return;
        }
        String text = ChatFormatting.stripFormatting(raw);
        if (text == null) {
            return;
        }
        if (text.startsWith("Your ")) {
            Matcher ab = LuckKills.ABILITY.matcher(text.trim());
            if (ab.matches()) {
                LuckKills.onAbilityLine(ab.group(1), Integer.parseInt(ab.group(2)));
            }
            return;
        }
        if (NUCLEUS_START.matcher(text).matches()) {
            nucleusItems = new java.util.ArrayList<>();
            nucleusAtMs = System.currentTimeMillis();
            return;
        }
        text = text.trim();
        Matcher share = LOOT_SHARE.matcher(text);
        if (share.matches()) {
            LuckKills.onLootShare(share.group(1));
            return;
        }
        if (SLAYER_DONE.matcher(text).matches()) {
            onSlayerKill();
            return;
        }
        Matcher lvl = SLAYER_LEVEL.matcher(text);
        if (lvl.matches()) {
            onSlayerLevel(bossOfWord(lvl.group(1)), Integer.parseInt(lvl.group(2)));
            return;
        }
        Matcher meterXp = METER_XP.matcher(text);
        if (meterXp.matches()) {
            onMeterXp(meterXp.group(1));
            return;
        }
        Matcher m = DROP.matcher(text);
        if (!m.matches()) {
            return;
        }
        int amount = 1;
        int mf = -1;
        try {
            if (m.group(2) != null) {
                amount = Integer.parseInt(m.group(2));
            }
            if (m.group(4) != null) {
                mf = (int) Math.min(100_000, Long.parseLong(m.group(4)));
            }
        } catch (NumberFormatException ignored) {
        }
        String name = m.group(3).trim();
        if ("PET".equals(m.group(1))) {
            name = PET_RARITY.matcher(name).replaceFirst("");
        }
        onDrop(name, amount, "chat", mf >= 0 ? mf : magicFind());
    }

    private static void onSlayerKill() {
        long now = System.currentTimeMillis();
        if (now - lastKillMs < 5_000) {
            return; // the second of the two lines for one boss
        }
        refreshQuest();
        if (questActivity == null || now - questSeenMs > QUEST_MEMORY_MS) {
            lastDecision = "slayer kill with no quest on the sidebar - not counted";
            LOGGER.info("[Luck] A slayer boss died but no quest was on the sidebar in the last minute; not counted");
            return;
        }
        lastKillActivity = questActivity;
        lastKillMs = now;
        if (pendingKill != null) {
            finishSlayerKill(); // a second boss before the first one's level line: count the first as it stands
        }
        pendingKill = new PendingKill(questActivity, magicFind(questActivity), now);
        lastDecision = "slayer kill " + questActivity + " waiting for the level line";
    }

    /** "Zombie" (the level line's word) -> "revenant" (the table's boss key). */
    static String bossOfWord(String word) {
        return switch (word) {
            case "Zombie" -> "revenant";
            case "Spider" -> "tarantula";
            case "Wolf" -> "sven";
            case "Enderman" -> "voidgloom";
            case "Blaze" -> "inferno";
            default -> "vampire";
        };
    }

    private static String bossOf(String slayerActivity) {
        String[] p = slayerActivity.split(":");
        return p.length >= 2 ? p[1] : "";
    }

    private static int tierOf(String slayerActivity) {
        String[] p = slayerActivity.split(":");
        try {
            return p.length >= 3 ? Integer.parseInt(p[2]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void onSlayerLevel(String boss, int level) {
        LuckStore.setSlayerLevel(boss, level);
        if (pendingKill != null && bossOf(pendingKill.activity()).equals(boss)) {
            finishSlayerKill();
        }
    }

    /** "RNG Meter - 123,456 Stored XP" for the boss just killed: the meter's stored XP, as Hypixel says it. */
    private static void onMeterXp(String digits) {
        if (lastKillActivity == null || System.currentTimeMillis() - lastKillMs > KILL_MEMORY_MS) {
            return;
        }
        if (pendingKill != null) {
            finishSlayerKill(); // the roll used the meter before this kill's XP
        }
        String key = "slayer:" + bossOf(lastKillActivity);
        LuckStore.Meter m = LuckStore.meter(key);
        try {
            long xp = Long.parseLong(digits.replace(",", ""));
            if (m != null) {
                LuckStore.setMeter(key, new LuckStore.Meter(m.item(), xp, m.required()));
            }
        } catch (NumberFormatException ignored) {
        }
    }

    /** Counts the waiting slayer kill: drops above his slayer level add nothing, and the RNG Meter's selected drop is raised by its fill; then the meter gains the tier's slayer XP. */
    private static void finishSlayerKill() {
        PendingKill k = pendingKill;
        pendingKill = null;
        if (k == null) {
            return;
        }
        String boss = bossOf(k.activity());
        int level = LuckStore.slayerLevel(boss);
        String meterKey = "slayer:" + boss;
        LuckStore.Meter m = LuckStore.meter(meterKey);
        LuckMath.Bonus bonus = new LuckMath.Bonus(k.magicFind(), 0, level, m == null ? null : m.item(),
                m == null ? 0 : m.progress());
        LuckStore.attempt(k.activity(), bonus);
        int tier = tierOf(k.activity());
        int[] xp = "vampire".equals(boss) ? VAMPIRE_XP : SLAYER_XP;
        if (m != null && tier >= 3 && tier < xp.length) {
            LuckStore.setMeter(meterKey, new LuckStore.Meter(m.item(), m.xp() + xp[tier], m.required()));
        }
        lastDecision = "attempt " + k.activity() + " at " + k.magicFind() + "% MF, slayer level "
                + (level < 0 ? "unknown" : level) + (m == null ? "" : ", meter " + m.item() + " "
                + Math.round(m.progress() * 100) + "%");
        LOGGER.info("[Luck] {} kill counted at {}% Magic Find (slayer level {}{})", k.activity(), k.magicFind(),
                level < 0 ? "unknown" : level, m == null ? "" : ", RNG Meter on " + m.item());
    }

    /** The RNG Meter menu was read ({@code RngMeterOverlay}): remembers a slayer meter's selected drop and fill. Dungeon and other meters are not used. */
    public static void onMeterMenu(String title, String item, long current, long required) {
        if (title == null || item == null || item.isBlank() || required <= 0) {
            return;
        }
        String t = title.toLowerCase(Locale.ROOT);
        String[][] words = {{"revenant", "revenant"}, {"zombie", "revenant"}, {"tarantula", "tarantula"},
                {"spider", "tarantula"}, {"sven", "sven"}, {"wolf", "sven"}, {"voidgloom", "voidgloom"},
                {"enderman", "voidgloom"}, {"inferno", "inferno"}, {"blaze", "inferno"}, {"riftstalker", "vampire"},
                {"vampire", "vampire"}};
        java.util.Arrays.stream(words).filter(w -> t.contains(w[0])).findFirst().ifPresent(w ->
                LuckStore.setMeter("slayer:" + w[1], new LuckStore.Meter(item, Math.max(0, current), required)));
    }

    /** A mob he hit died ({@link LuckKills}): one attempt at its table, with his Looting and Magic Find. */
    static void onMobKill(String activity, int looting, String why) {
        long at = System.currentTimeMillis();
        if (at - lastMobMs > MOB_MEMORY_MS) {
            RECENT_MOBS.clear();
        }
        RECENT_MOBS.remove(activity);
        RECENT_MOBS.addFirst(activity);
        if (RECENT_MOBS.size() > 8) {
            RECENT_MOBS.removeLast();
        }
        lastMobActivity = activity;
        lastMobMs = at;
        KILLED_AT.put(activity, at); // bounded by the table's mob activities
        int mf = magicFind(activity);
        LuckStore.attempt(activity, new LuckMath.Bonus(mf, looting, -1, null, 0));
        lastDecision = "attempt " + activity + " at " + mf + "% MF, Looting " + looting + " (" + why + ")";
        LOGGER.info("[Luck] {} kill counted at {}% Magic Find, Looting {} ({})", activity, mf, looting, why);
    }

    /** One claim of {@code activity} holding {@code items}: an attempt, and each table item in it as a drop. */
    static void onClaim(String activity, List<String> items, String source) {
        DropTable table = DropTable.get();
        LuckStore.attempt(activity, LuckMath.Bonus.mf(0));
        int found = 0;
        for (String item : items) {
            DropTable.Drop d = table.find(activity, table.claimName(item, ""));
            if (d == null && !item.startsWith("Enchanted Book (")) {
                d = table.find(activity, "Enchanted Book (" + item + ")");
            }
            if (d != null) {
                LuckStore.drop(d.key(), 1, source, 0);
                found++;
                announce(d.key());
            }
        }
        lastDecision = "claim " + activity + ": " + found + " table item(s) of " + items.size();
        LOGGER.info("[Luck] {} claim counted ({} of its {} items in the table)", activity, found, items.size());
    }

    private static void onNucleusLine(String raw) {
        String plain = ChatFormatting.stripFormatting(raw);
        if (plain == null) {
            return;
        }
        if (NUCLEUS_END.matcher(plain).matches()) {
            finishNucleus();
            return;
        }
        if (nucleusItems.size() > 64) {
            nucleusItems = null; // never a loot message: stop reading
            return;
        }
        if (!plain.startsWith("    ")) {
            return; // the loot lines are indented four spaces; a player's line never is
        }
        String line = plain.trim();
        Matcher p = COUNT_PREFIX.matcher(line);
        Matcher s = COUNT_SUFFIX.matcher(line);
        String name = p.matches() ? p.group(2) : s.matches() ? s.group(1) : line;
        if (!name.isBlank()) {
            nucleusItems.add(name.trim());
        }
    }

    private static void finishNucleus() {
        List<String> items = nucleusItems;
        nucleusItems = null;
        if (items != null) {
            onClaim("nucleus", items, "nucleus");
        }
    }

    /** A Superpairs claim ({@code ExperimentsProfitTracker}): one attempt at its stake, with its rewards. */
    public static void onExperimentClaim(String game, String stakes, List<String> rewards) {
        if (!active() || !"Superpairs".equals(game) || stakes == null) {
            return;
        }
        java.util.stream.Stream.of("Metaphysical", "Transcendent", "Supreme").filter(stakes::contains).findFirst()
                .ifPresent(stake -> onClaim("experiment:" + stake, rewards, "experiment"));
    }

    /** A drop line or inventory gain for {@code name}: decides its key and records it. */
    static void onDrop(String name, int amount, String source, int mf) {
        if ("chat".equals(source)) {
            CREDITS.add(DropTable.normalize(name), 1, System.currentTimeMillis());
        }
        name = DropTable.get().tableName(name);
        String key = keyFor(DropTable.get(), name);
        if ("chat".equals(source)) {
            if (key.startsWith("other|") && PENDING_DROPS.size() < 16) {
                // Hypixel prints a drop as the mob dies, a tick or more before the kill is read: wait for it.
                PENDING_DROPS.add(new PendingDrop(name, amount, mf, ticks));
                return;
            }
        }
        record(name, amount, source, mf, key);
    }

    /** Drops whose mob was not known yet: settled once the kill had its ticks (or as "other" after them). */
    private record PendingDrop(String name, int amount, int mf, int tick) {
    }
    private static final List<PendingDrop> PENDING_DROPS = new java.util.ArrayList<>();
    private static final int DROP_WAIT_TICKS = 6;
    private static final long KILL_PROOF_MS = 3_000;

    private static void settleKills() {
        for (var it = UNPROVEN.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (ticks >= e.getValue() + DROP_WAIT_TICKS) {
                it.remove();
                if (System.currentTimeMillis() - KILLED_AT.getOrDefault(e.getKey(), 0L) > KILL_PROOF_MS) {
                    onMobKill(e.getKey(), 0, "drop line with no death seen");
                }
            }
        }
    }

    private static void settleDrops() {
        for (java.util.Iterator<PendingDrop> it = PENDING_DROPS.iterator(); it.hasNext(); ) {
            PendingDrop p = it.next();
            if (ticks >= p.tick() + DROP_WAIT_TICKS) {
                it.remove();
                record(p.name(), p.amount(), "chat", p.mf(), keyFor(DropTable.get(), p.name()));
            }
        }
    }

    private static final Map<String, Long> KILLED_AT = new HashMap<>();
    /** Mob drop lines waiting to see their kill. */
    private static final Map<String, Integer> UNPROVEN = new HashMap<>();

    private static void record(String name, int amount, String source, int mf, String key) {
        if ("chat".equals(source) && key.startsWith("mob:")) {
            UNPROVEN.putIfAbsent(key.substring(0, key.indexOf('|')), ticks);
        }
        LuckStore.drop(key, amount, source, mf);
        lastDecision = "drop " + key + " (" + source + ")";
        LOGGER.info("[Luck] Drop {} x{} from {} at {}% MF", key, amount, source, mf);
        if (key.startsWith("slayer:")) {
            // The RNG Meter's selected drop came: Hypixel takes its price off the stored XP (Pity and RNG Meters).
            String meterKey = "slayer:" + bossOf(key.substring(0, key.indexOf('|')));
            LuckStore.Meter m = LuckStore.meter(meterKey);
            if (m != null && DropTable.normalize(m.item()).equals(DropTable.normalize(name))) {
                LuckStore.setMeter(meterKey, new LuckStore.Meter(m.item(), Math.max(0, m.xp() - m.required()), m.required()));
            }
        }
        announce(key);
    }

    /** The drop's key: the mob or slayer boss just killed (more recent first), else the table's only line-dropped activity for it. */
    static String keyFor(DropTable table, String name) {
        long now = System.currentTimeMillis();
        String slayer = now - lastKillMs < KILL_MEMORY_MS ? lastKillActivity
                : questActivity != null && now - questSeenMs < QUEST_MEMORY_MS ? questActivity : null;
        String mob = lastMobActivity != null && now - lastMobMs < MOB_MEMORY_MS ? lastMobActivity : null;
        boolean mobFirst = mob != null && (slayer == null || lastMobMs > lastKillMs);
        for (String act : mobFirst ? new String[]{mob, slayer} : new String[]{slayer, mob}) {
            if (act == null) {
                continue;
            }
            DropTable.Drop d = table.find(act, name);
            if (d != null) {
                return d.key();
            }
        }
        if (mob != null) {
            // Several mobs died together (an Implosion): the drop is one of theirs whose table has the item.
            for (String act : RECENT_MOBS) {
                DropTable.Drop d = table.find(act, name);
                if (d != null) {
                    return d.key();
                }
            }
        }
        DropTable.Drop only = null;
        for (DropTable.Drop d : table.named(name)) {
            if (DropTable.claimOnly(d.activity())) {
                continue; // chest, bundle and experiment items arrive by claim, not by a line or a pickup
            }
            if (only != null && !only.activity().equals(d.activity())) {
                only = null;
                break;
            }
            only = d;
        }
        if (only != null && (slayer == null || !only.activity().startsWith("slayer:"))) {
            return only.key();
        }
        String recent = mobFirst ? mob : slayer != null ? slayer : mob;
        return (recent != null ? recent : "other") + "|" + name;
    }

    private static void announce(String key) {
        if (!LuckConfig.getInstance().isAnnounce()) {
            return;
        }
        String profile = com.killer560.hub.gui.profit.ProfitScope.currentSkyblockProfile();
        LuckConfig cfg = LuckConfig.getInstance();
        LuckStore.Row r = LuckStore.row(profile, key, false);
        if (r != null) {
            if (r.drop() == null || r.expected() <= 0) {
                ModChat.send(FEATURE, ModChat.value(r.name()), ModChat.dim(" counted (" + r.got() + " so far)"));
                return;
            }
            ModChat.send(FEATURE, ModChat.value(r.name()), ModChat.dim(" " + LuckMath.oneIn(r.drop().chance()) + ": "),
                    ModChat.text(r.got() + " got, " + LuckMath.expected(r.expected()) + " expected in "
                            + String.format(Locale.US, "%,d", r.attempts()) + " - "),
                    r.percentile() >= 0.5 ? ModChat.good(LuckMath.describe(r.percentile()))
                            : ModChat.bad(LuckMath.describe(r.percentile())));
            return;
        }
    }

    /** Magic Find now, for no mob in particular. */
    static int magicFind() {
        return magicFind("");
    }

    /**
     * Magic Find for an attempt at {@code activity}: the manual value, else the last one Hypixel printed on a drop line of
     * that mob or boss (bestiary and gear make it differ: 131-168 by mob on one evening), else the last on any line, this
     * session's first. 0 only before the first line ever.
     */
    static int magicFind(String activity) {
        LuckConfig cfg = LuckConfig.getInstance();
        if (cfg.getMagicFindMode() == LuckConfig.MagicFindMode.MANUAL) {
            return cfg.getManualMagicFind();
        }
        int own = LuckStore.seenMagicFind(activity);
        Integer seen = com.killer560.hub.modules.Modules.installed("rngmeter") ? MagicFindTracker.getLastMagicFind() : null;
        return own > 0 ? own : seen != null && seen > 0 ? seen : LuckStore.seenMagicFind("");
    }

    private static void refreshQuest() {
        Minecraft mc = Minecraft.getInstance();
        List<String> lines = mc.isSameThread() ? ScoreboardData.sidebarNow(mc) : ScoreboardData.sidebar();
        String found = questFrom(lines);
        if (found != null) {
            questActivity = found;
            questSeenMs = System.currentTimeMillis();
        }
    }

    /** The slayer activity a sidebar shows ("Revenant Horror V" -> slayer:revenant:5), or null. */
    static String questFrom(List<String> lines) {
        boolean inQuest = false;
        for (String line : lines) {
            String s = ChatFormatting.stripFormatting(line);
            if (s == null) {
                continue;
            }
            if (s.contains("Slayer Quest")) {
                inQuest = true;
                continue;
            }
            if (!inQuest) {
                continue;
            }
            Matcher m = SLAYER_SIDEBAR.matcher(s);
            if (m.find()) {
                String boss = switch (m.group(1)) {
                    case "Revenant Horror", "Atoned Horror" -> "revenant";
                    case "Tarantula Broodfather", "Conjoined Brood" -> "tarantula";
                    case "Sven Packmaster" -> "sven";
                    case "Voidgloom Seraph" -> "voidgloom";
                    case "Inferno Demonlord" -> "inferno";
                    default -> "vampire";
                };
                int tier = m.group(2) == null ? ("Atoned Horror".equals(m.group(1))
                        || "Conjoined Brood".equals(m.group(1)) ? 5 : 0) : roman(m.group(2));
                return tier == 0 ? null : "slayer:" + boss + ":" + tier;
            }
        }
        return null;
    }

    private static int roman(String r) {
        return switch (r) {
            case "I" -> 1;
            case "II" -> 2;
            case "III" -> 3;
            case "IV" -> 4;
            case "V" -> 5;
            default -> 0;
        };
    }

    private static boolean tableAsked;

    private static void onTick(Minecraft mc) {
        if (mc.player == null || !active()) {
            snapshot = null;
            PENDING_DROPS.clear();
            UNPROVEN.clear();
            return;
        }
        if (!tableAsked) {
            tableAsked = true;
            CompletableFuture.runAsync(DropTable::get); // 440 KB of JSON: at the first drop line it would freeze the game for a moment
        }
        if (++ticks % 20 == 0) {
            refreshQuest();
        }
        if (!PENDING_DROPS.isEmpty()) {
            settleDrops();
        }
        if (!UNPROVEN.isEmpty()) {
            settleKills();
        }
        if (nucleusItems != null && System.currentTimeMillis() - nucleusAtMs > NUCLEUS_MAX_MS) {
            finishNucleus(); // its closing bar was dropped as a repeat of the opening one
        }
        if (pendingKill != null && System.currentTimeMillis() - pendingKill.atMs() > LEVEL_WAIT_MS) {
            finishSlayerKill(); // no level line came: count it with the last level seen
        }
        if (McCompat.screen(mc) != null) {
            snapshot = null; // re-baseline after the screen closes: nothing moved in a menu is a drop
            return;
        }
        if (ticks % 5 == 0) {
            scanInventory(mc);
        }
    }

    private static void scanInventory(Minecraft mc) {
        DropTable table = DropTable.ready();
        if (table == null) {
            return;
        }
        long now = System.currentTimeMillis();
        LOSSES.expire(now, LOSS_MEMORY_MS);
        CREDITS.expire(now, CHAT_CREDIT_MS);
        Map<String, Integer> now0 = new HashMap<>();
        Map<String, String> newUuidName = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack st = mc.player.getInventory().getItem(i);
            if (st == null || st.isEmpty()) {
                continue;
            }
            String name = ChatFormatting.stripFormatting(st.getHoverName().getString());
            if (name == null || table.named(name).isEmpty()) {
                continue;
            }
            String norm = DropTable.normalize(name);
            now0.merge(norm, st.getCount(), Integer::sum);
            String uuid = ItemProtect.itemUuid(st);
            if (uuid != null && !uuid.isBlank()) {
                UUID_NAMES.add(norm);
                if (SEEN_UUIDS.add(uuid) && snapshot != null) {
                    newUuidName.put(uuid, name);
                }
            }
        }
        Map<String, Integer> before = snapshot;
        snapshot = now0;
        if (before == null) {
            return; // baseline (first tick, or a screen just closed): every UUID seen here is "his already"
        }
        for (Map.Entry<String, Integer> e : before.entrySet()) {
            int lost = e.getValue() - now0.getOrDefault(e.getKey(), 0);
            if (lost > 0) {
                LOSSES.add(e.getKey(), lost, now);
            }
        }
        for (Map.Entry<String, Integer> e : now0.entrySet()) {
            int gained = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (gained > 0) {
                onGain(e.getKey(), gained, newUuidName, table);
            }
        }
    }

    private static void onGain(String norm, int gained, Map<String, String> newUuidName, DropTable table) {
        int back = LOSSES.take(norm, gained);
        if (back > 0) {
            excludedPickups += back;
            lastDecision = "gain of " + norm + " ignored: it left the inventory in the last 10 minutes";
            LOGGER.info("[Luck] {} x{} came back into the inventory (thrown or moved out and picked up) - not a drop", norm, back);
        }
        int left = gained - back;
        left -= CREDITS.take(norm, left);
        if (left <= 0) {
            if (back == 0) {
                lastDecision = "gain of " + norm + " is the drop line's";
            }
            return;
        }
        boolean dye = false;
        String name = null;
        for (DropTable.Drop d : table.named(norm)) {
            if (DropTable.claimOnly(d.activity())) {
                continue; // a chest or bundle dye (Necron, Livid, Tentacle, Jade) comes by its claim
            }
            dye |= "dye".equals(d.category());
            name = d.name();
        }
        if (!dye) {
            // Inventory gains count only for items that drop without a line (dyes); the rest come by chat or claim.
            lastDecision = "gain of " + norm + " left to its drop line / claim";
            return;
        }
        boolean uuid = UUID_NAMES.contains(norm);
        int skipped = 0;
        for (int k = 0; k < left; k++) {
            if (uuid) {
                // Stacks of this item carry a Skyblock UUID: a real drop is a UUID never seen in his inventory before.
                String fresh = newUuidName.entrySet().stream().filter(e -> DropTable.normalize(e.getValue()).equals(norm))
                        .map(Map.Entry::getKey).findFirst().orElse(null);
                if (fresh == null) {
                    skipped = left - k;
                    break;
                }
                newUuidName.remove(fresh);
            }
            onDrop(name, 1, "inventory", magicFind());
        }
        if (skipped > 0) {
            excludedPickups += skipped;
            lastDecision = "gain of " + norm + " ignored: no new item UUID (an item he already had)";
            LOGGER.info("[Luck] {} x{} came back with a UUID already seen - not a drop", norm, skipped);
        }
    }

    /** Test hook: forget the inventory baseline, seen UUIDs, losses and slayer memory. */
    static void resetForTest() {
        snapshot = null;
        SEEN_UUIDS.clear();
        UUID_NAMES.clear();
        PENDING_DROPS.clear();
        LOSSES.clear();
        CREDITS.clear();
        questActivity = null;
        questSeenMs = 0;
        lastKillActivity = null;
        lastKillMs = 0;
        pendingKill = null;
        lastMobActivity = null;
        RECENT_MOBS.clear();
        lastMobMs = 0;
        nucleusItems = null;
        excludedPickups = 0;
        lastDecision = "";
        LuckKills.resetForTest();
        LuckKuudra.resetForTest();
    }
}
