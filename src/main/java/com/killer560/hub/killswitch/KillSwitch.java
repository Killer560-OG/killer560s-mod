package com.killer560.hub.killswitch;

import com.killer560.hub.autoupdate.BuildInfo;
import com.killer560.hub.gui.FeatureCards;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.relay.RelayEndpoint;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.onlinecount.OnlinePresence;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps features and on/off settings with a dangerous bug off, from a list signed with the release key. Checked at start and
 * every few minutes on its own thread; a failed check keeps the last good list, kept on disk. Nothing about the player is
 * sent, and nothing here can turn a setting on.
 */
public final class KillSwitch {

    static final Logger LOGGER = ModLog.get("killer560smod-blocklist");
    private static final Path FILE = ModPaths.config("killer560smod-blocklist.txt");
    private static final String SERVICE = "blocklist-relay";
    /** Where no socket is up to bring a new list; with one, a check an hour. */
    private static final long EVERY_MINUTES = 5, SOCKET_CHECK_MS = 60 * 60_000L;
    private static long checkedAt;

    /** The newest list seen; an older number never replaces it. */
    private static volatile BlockList list = new BlockList(-1, List.of());
    /** What each blocked setting is blocked by. A setting the list let go stays until the next world, so nothing starts by itself. */
    private static final Map<Switch, BlockList.Entry> BLOCKED = new ConcurrentHashMap<>();
    private static final Set<Switch> RELEASED = new HashSet<>();
    /** Entries whose chat message was sent this session, and messages waiting for a world. */
    private static final Set<String> TOLD = new HashSet<>();
    private static final Set<String> WAITING = new LinkedHashSet<>();
    private static long shownAt;
    /** Cards that guard the player's items, name or way to the fix: off is their dangerous side, so "*" leaves them alone. */
    static final Set<String> PROTECTS = Set.of("ItemProtectTab", "StreamSafeTab", "StreamerModeTab", "NickhiderTab",
            "FingerprintScrambleTab", "AutoUpdateTab", "BanReportTab", "CrashReportTab", "CorrectionAlarmTab");

    private static volatile ScheduledExecutorService checker;

    private KillSwitch() {
    }

    public static void start() {
        Switch.client = Thread.currentThread();
        ClientPlayConnectionEvents.JOIN.register((h, s, c) -> c.execute(KillSwitch::joined));
        ClientLifecycleEvents.CLIENT_STARTED.register(c -> {
            checker = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-blocklist");
                t.setDaemon(true);
                return t;
            });
            checker.execute(KillSwitch::loadSaved);
            checker.scheduleWithFixedDelay(KillSwitch::checkIfDue, 0, EVERY_MINUTES, TimeUnit.MINUTES);
        });
    }

    private static void loadSaved() {
        try {
            if (Files.exists(FILE)) {
                take(Files.readAllBytes(FILE), false);
            }
        } catch (Exception e) {
            LOGGER.warn("[BlockList] saved list unreadable: {}", e.toString());
        }
    }

    private static void checkIfDue() {
        if (OnlinePresence.socket.get() != OnlinePresence.Socket.UP || System.currentTimeMillis() - checkedAt >= SOCKET_CHECK_MS) check();
    }

    /** The number of the list held, 0 for none. */
    public static synchronized long number() { return Math.max(0, list.number()); }

    /** A list the relay sent over the sim-invite socket. Network thread: the check and the file are not for it. */
    public static void pushed(String file) {
        var to = checker;
        if (to != null) to.execute(() -> take(file.getBytes(StandardCharsets.UTF_8), true));
    }

    private static void check() {
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            HttpRequest req = HttpRequest.newBuilder(URI.create(ModNet.url(SERVICE, RelayEndpoint.DEFAULT_BASE_URL + "/blocklist?n=" + number())))
                    .timeout(Duration.ofSeconds(15)).GET().build();
            HttpResponse<byte[]> res = ModNet.send(http, req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() == 200) {
                take(res.body(), true);
            }
            if (res.statusCode() < 500) checkedAt = System.currentTimeMillis();
        } catch (Exception e) {
            LOGGER.debug("[BlockList] check failed: {}", e.toString());
        }
    }

    /** Takes a signed list newer than the one held. Returns what became of it. */
    static synchronized String take(byte[] file, boolean save) {
        BlockList l = BlockList.read(file);
        if (l == null) {
            LOGGER.warn("[BlockList] a list that is not signed with the release key was ignored");
            return "bad signature";
        }
        if (l.number() <= list.number()) {
            if (l.number() < list.number()) {
                LOGGER.warn("[BlockList] list {} ignored: {} is newer", l.number(), list.number());
            }
            return "old";
        }
        list = l;
        if (save) {
            try {
                Files.createDirectories(FILE.getParent());
                Files.write(FILE, file);
            } catch (Exception e) {
                LOGGER.warn("[BlockList] could not keep the list: {}", e.toString());
            }
        }
        Minecraft.getInstance().execute(() -> apply(l, new BlockList.Build(BuildInfo.commitTime(), BuildInfo.minecraft(),
                BuildInfo.variant(), BuildInfo.release() ? "release" : "dev")));
        return "taken";
    }

    /** Client thread: blocks what the list names for this build, and marks what it no longer names. */
    static void apply(BlockList l, BlockList.Build build) {
        List<BlockList.Entry> entries = l.entries().stream().filter(e -> e.applies(build)).toList();
        if (entries.isEmpty() && BLOCKED.isEmpty()) {
            return;
        }
        Switch.watching = true;
        Set<Switch> wanted = new HashSet<>();
        for (BlockList.Entry e : entries) {
            boolean known = false;
            for (BaseTab tab : ModScreen.allLeaves()) {
                if (e.feature().equals("*") && !PROTECTS.contains(ModScreen.id(tab)) || e.feature().equals(ModScreen.id(tab))) {
                    known = true;
                    try {
                        block(e, tab, wanted);
                    } catch (RuntimeException ex) {
                        LOGGER.warn("[BlockList] {} failed on {}", e.id(), tab.name, ex);
                    }
                }
            }
            if (!known) {
                LOGGER.warn("[BlockList] {}: this build has no card {}", e.id(), e.feature());
            }
        }
        RELEASED.clear();
        BLOCKED.keySet().stream().filter(s -> !wanted.contains(s)).forEach(RELEASED::add);
        if (Minecraft.getInstance().level == null) {
            release();
        }
        FeatureCards.invalidate();
        FeatureBits.changed();
        LOGGER.info("[BlockList] list {}: {} entries for this build, {} settings off", l.number(), entries.size(), wanted.size());
    }

    private static void block(BlockList.Entry e, BaseTab tab, Set<Switch> wanted) {
        boolean was = looking;
        looking = true;
        try {
            blockRows(e, tab, wanted);
        } finally {
            looking = was;
        }
    }

    /** Whether the rows are being read for the list: Skyblock Only must not hide a setting then, off Skyblock or at the title. */
    public static boolean looking() {
        return looking && Minecraft.getInstance().isSameThread();
    }

    private static volatile boolean looking;

    private static void blockRows(BlockList.Entry e, BaseTab tab, Set<Switch> wanted) {
        Map<Switch, String> named = switches(tab, e.setting());
        if (named.isEmpty()) {
            if (!e.feature().equals("*")) {
                LOGGER.warn("[BlockList] {}: this build has no switch {} / {}", e.id(), e.feature(), e.setting());
            }
            return;
        }
        wanted.addAll(named.keySet());
        boolean wasOn = false;
        List<SettingsButtonWidget> rows = switchRows(tab.searchScanWidgets());
        Map<Switch, String> fresh = new LinkedHashMap<>(named);
        fresh.keySet().removeIf(s -> s.state != Switch.FREE);
        fresh.keySet().forEach(s -> s.state = Switch.TURNING_OFF);
        try {
            for (SettingsButtonWidget row : rows) {
                if (row.isOn() && fresh.containsValue(row.parts().label())) {
                    wasOn = true;
                    if (fresh.entrySet().stream().noneMatch(n -> n.getKey().keyed && n.getValue().equals(row.parts().label()))) {
                        row.press(); // the feature's own off path: it lets go of keys, camera and menus
                    }
                }
            }
        } finally {
            for (Switch s : named.keySet()) {
                s.state = Switch.BLOCKED;
                BLOCKED.put(s, e);
            }
        }
        if (wasOn && TOLD.add(e.id())) {
            WAITING.add((e.setting() == null ? tab.name : tab.name + ", " + e.setting()) + " was turned off. " + e.text());
            tell();
        }
    }

    /** The settings an entry names, each with its row's label: the rows called {@code setting}, or all the card's switch stands
     *  for (every row of a card that has none). */
    static Map<Switch, String> switches(BaseTab tab, String setting) {
        List<Row> rows = resolve(tab, setting);
        boolean master = setting == null && rows.stream().anyMatch(Row::master);
        Map<Switch, String> out = new LinkedHashMap<>();
        for (Row r : rows) {
            if (r.shows() != null && (setting != null ? r.label().equalsIgnoreCase(setting) : r.master() || !master)) {
                out.put(r.shows(), r.label());
            }
        }
        return out;
    }

    /** An on/off row of a card; {@code shows} is the setting behind it, null when nothing the mod keeps turns it off. */
    record Row(String label, boolean master, Switch shows) {
    }

    /**
     * The card's on/off rows. A row reads its own setting, those above it and often "only here" ones, so each setting read
     * for a row in question is tried: the card is built with that one off, and the setting that turns off this row and the
     * fewest others is its own. {@code wanted} null asks for the card's switch, "" for every row.
     */
    static List<Row> resolve(BaseTab tab, String wanted) {
        boolean was = Switch.watching;
        boolean looked = looking;
        Switch.watching = true;
        looking = true;
        try {
            Map<SettingsButtonWidget, List<Switch>> read = new IdentityHashMap<>();
            READ.set(read);
            List<AbstractWidget> built = scan(tab, null);
            READ.remove();
            List<SettingsButtonWidget> rows = switchRows(built);
            Set<SettingsButtonWidget> masters = Collections.newSetFromMap(new IdentityHashMap<>());
            masters.addAll(tab.masterToggles(built));
            Set<Switch> tries = new LinkedHashSet<>();
            for (SettingsButtonWidget r : rows) {
                if (r.isOn() && (wanted == null ? masters.isEmpty() || masters.contains(r)
                        : wanted.isEmpty() || wanted.equalsIgnoreCase(r.parts().label()))) {
                    tries.addAll(read.getOrDefault(r, List.of()));
                }
            }
            Map<Switch, Set<Integer>> turnsOff = new HashMap<>();
            for (Switch t : tries) {
                List<SettingsButtonWidget> without = switchRows(scan(tab, t));
                Set<Integer> off = new HashSet<>();
                for (int i = 0; i < rows.size(); i++) {
                    SettingsButtonWidget now = nth(without, rows, i);
                    if (now != null && rows.get(i).isOn() && !now.isOn()) {
                        off.add(i);
                    }
                }
                turnsOff.put(t, off);
            }
            List<Row> out = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                Switch own = null;
                for (Switch t : read.getOrDefault(rows.get(i), List.of())) {
                    // The last read wins a tie, but of two getters of one table the inner one, which every reader goes through.
                    if (turnsOff.getOrDefault(t, Set.of()).contains(i) && (own == null || turnsOff.get(t).size() <= turnsOff.get(own).size()
                            && !(t.keyed && own.keyed && t.key().equals(own.key())))) {
                        own = t;
                    }
                }
                out.add(new Row(rows.get(i).parts().label(), masters.contains(rows.get(i)), own));
            }
            return out;
        } finally {
            READ.remove();
            Switch.watching = was;
            looking = looked;
        }
    }

    /** Where {@link #built} puts what each row read; client thread only, set while a card is resolved. */
    private static final ThreadLocal<Map<SettingsButtonWidget, List<Switch>>> READ = new ThreadLocal<>();

    private static List<AbstractWidget> scan(BaseTab tab, Switch dark) {
        Switch.reads = new ArrayList<>();
        Switch.dark = dark;
        try {
            return tab.searchScanWidgets();
        } finally {
            Switch.reads = null;
            Switch.dark = null;
        }
    }

    /** Settings the row being made read, taken when its label was made; null unless a card is being resolved. */
    public static List<Switch> rowReads() {
        List<Switch> r = Switch.reads;
        if (r != null) {
            Switch.reads = new ArrayList<>();
        }
        return r;
    }

    public static void built(SettingsButtonWidget row, List<Switch> read) {
        Map<SettingsButtonWidget, List<Switch>> to = READ.get();
        if (to != null && read != null) {
            to.put(row, read);
        }
    }

    /** The row in {@code from} that is {@code rows[i]}: the same label, the same one of that name. */
    private static SettingsButtonWidget nth(List<SettingsButtonWidget> from, List<SettingsButtonWidget> rows, int i) {
        String label = rows.get(i).parts().label();
        long before = rows.subList(0, i).stream().filter(r -> r.parts().label().equals(label)).count();
        return from.stream().filter(r -> r.parts().label().equals(label)).skip(before).findFirst().orElse(null);
    }

    private static List<SettingsButtonWidget> switchRows(List<AbstractWidget> built) {
        return built.stream().filter(w -> w instanceof SettingsButtonWidget b && b.isSwitch()).map(w -> (SettingsButtonWidget) w).toList();
    }

    private static void joined() {
        release();
        tell();
    }

    private static void release() {
        for (Switch s : RELEASED) {
            s.state = Switch.FREE;
            BLOCKED.remove(s);
        }
        RELEASED.clear();
        Switch.watching = !BLOCKED.isEmpty();
        FeatureCards.invalidate();
        FeatureBits.changed();
    }

    private static void tell() {
        if (Minecraft.getInstance().player != null) {
            WAITING.forEach(t -> ModChat.send("Safety", ModChat.text(t)));
            WAITING.clear();
        }
    }

    /** Why {@code s} is kept off, or null. */
    public static String reason(Switch s) {
        BlockList.Entry e = s.state == Switch.BLOCKED ? BLOCKED.get(s) : null;
        return e == null ? null : e.text();
    }

    /** The setting whose value a row being built just read; null while nothing is blocked. */
    public static Switch rowSwitch() {
        return Switch.watching ? Switch.takeLast() : null;
    }

    /** Something tried to turn a blocked setting on. */
    static void refused(Switch s) {
        String why = reason(s);
        if (why != null) {
            show(why);
        }
    }

    public static void show(String why) {
        long now = System.currentTimeMillis();
        if (now - shownAt > 3000) {
            shownAt = now;
            ModOverlayMessage.show("§c" + why, 4000);
        }
    }
}
