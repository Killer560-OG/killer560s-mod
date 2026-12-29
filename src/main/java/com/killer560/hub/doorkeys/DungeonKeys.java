package com.killer560.hub.doorkeys;

import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The team's dungeon keys (Hypixel keys belong to the whole team) and the keys lying on the ground: the sidebar's Keys line
 * when there is one, else the chat lines. Every pattern is anchored with a {@code [A-Za-z0-9_]{1,16}} name: these lines
 * make automation click doors and travel.
 */
public final class DungeonKeys {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-keys");

    /** A ranked player's pickup line carries the rank first ("[MVP+] Name has obtained Wither Key!"); a player's own chat
     *  has a colon after the name, so a rank in front does not open these to forging. */
    private static final String RANK = "(?:\\[[A-Z+]{1,10}\\] )?";
    public static final Pattern WITHER_OBTAINED = Pattern.compile("^" + RANK + "[A-Za-z0-9_]{1,16} has obtained Wither Key!?$");
    public static final Pattern BLOOD_OBTAINED = Pattern.compile("^" + RANK + "[A-Za-z0-9_]{1,16} has obtained Blood Key!?$");
    /** Hypixel has been seen both with and without a leading "A ". */
    public static final Pattern WITHER_PICKED_UP = Pattern.compile("^(?:A )?Wither Key was picked up!?$");
    public static final Pattern BLOOD_PICKED_UP = Pattern.compile("^(?:A )?Blood Key was picked up!?$");
    public static final Pattern WITHER_DOOR_OPENED = Pattern.compile("^[A-Za-z0-9_]{1,16} opened a WITHER door!?$");
    public static final Pattern BLOOD_DOOR_OPENED = Pattern.compile("^The BLOOD DOOR has been opened!?$");

    /** Hypixel SkyBlock 0.27.2 (Minister Update): the pickup range of Wither and Blood Keys in the Catacombs is +5 blocks. */
    public static final double KEY_RANGE_BONUS = 5.0;
    /** UNVERIFIED default base pickup range (no source gives one): 1 block, vanilla's item pickup reach. The Magnetic
     *  Talisman does not apply to keys. A setting, so a measurement can replace it. */
    public static final double DEFAULT_BASE_RANGE = 1.0;

    /** Blocks from his feet to a key within which it is picked up: base + the 0.27.2 bonus. */
    public static double pickupRange(double base) {
        return Math.max(0.0, base) + KEY_RANGE_BONUS;
    }

    /** A key on the ground: its entity id, where it is, and which key. */
    public record Dropped(int id, double x, double y, double z, boolean blood) {
    }

    private static int chatWither;
    private static boolean chatBlood;
    private static boolean bloodDoorOpened;
    private static Object level;
    private static volatile String lastPickupLine;
    /** Key pickups seen in chat (any key, anyone), never reset: a reader compares two reads. */
    private static volatile int pickups;
    /** The same, only his own ("<his name> has obtained ... Key!"). */
    private static volatile int ownPickups;
    private static volatile Vec3 ownPickupAt;

    /** A Wither Key stand seen lying, the game tick it dropped, and whether a trip or a pickup line has taken it. */
    private record Lying(Dropped key, long since, boolean done) {
    }

    private static final Map<Integer, Lying> LYING = new LinkedHashMap<>();
    private static int scanTicks;

    private DungeonKeys() {
    }

    /** A trip goes for this key: its pickup says nothing about how long a key lies before it is collected. */
    public static void fetching(int id) {
        LYING.compute(id, (k, v) -> new Lying(v == null ? null : v.key(), 0, true));
    }

    private static void watchLying(Minecraft client) {
        if (++scanTicks % 10 != 0 || !DungeonState.isInDungeon()) {
            return;
        }
        sync();
        for (Dropped k : dropped(client)) {
            Entity e = client.level.getEntity(k.id());
            if (!k.blood() && e != null && !LYING.containsKey(k.id())) {
                LYING.put(k.id(), new Lying(k, client.level.getGameTime() - e.tickCount, false));
            }
        }
    }

    /** One line per Wither Key obtained with no trip for it while he was out of its range: how long it had lain. */
    private static void logUnfetched(String line) {
        Minecraft client = Minecraft.getInstance();
        for (Map.Entry<Integer, Lying> en : LYING.entrySet()) {
            Lying l = en.getValue();
            if (l.done()) {
                continue;
            }
            en.setValue(new Lying(l.key(), l.since(), true));
            double d = client.player == null || client.level == null ? 0
                    : client.player.position().distanceTo(new Vec3(l.key().x(), l.key().y(), l.key().z()));
            if (d > pickupRange(DEFAULT_BASE_RANGE)) {
                LOGGER.info(String.format(java.util.Locale.US, "[Keys] Wither Key obtained with no trip for it: %d ticks"
                        + " after the drop, %.1f blocks from where it lay; chat: %s",
                        client.level.getGameTime() - l.since(), d, line));
            }
            return;
        }
    }

    public static void register() {
        ChatObserver.subscribe(m -> onChat(ChatObserver.strip(m)));
        ClientTickEvents.END_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.end("DungeonKeys.watchLying", DungeonKeys::watchLying));
        ClientEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            var player = Minecraft.getInstance().player;
            Dropped key = player == null ? null : keyOf(entity);
            if (key != null && flatDistance(player, key) > SURELY_IN_VIEW && !taken(key)) {
                LEFT_VIEW.put(key.id(), key);
            }
        });
    }

    /** Stands lying there at a pickup line of their kind, by id, and its tick. Two keys of a kind never lie at once (none in
     *  527 drops), and Hypixel takes the stand away 1 to 3 ticks after the line: until then it is no key to go for, and
     *  going then it did not leave his view. */
    private static final Map<Integer, Long> TAKEN = new HashMap<>();
    /** Longer than a taken stand stays: one still there then was not picked up. */
    private static final int TAKEN_TICKS = 20;

    private static boolean taken(Dropped key) {
        Long at = TAKEN.get(key.id());
        return at != null && ActionGate.currentTick() - at <= TAKEN_TICKS;
    }

    /** Keys whose stand left the client's view far off: still lying there. Forgotten on a pickup line of their kind, a new
     *  run, or once he is back near the spot. */
    private static final Map<Integer, Dropped> LEFT_VIEW = new HashMap<>();
    /** Flat blocks within which a stand that is there is always shown (vanilla's least view distance is 32). */
    private static final double SURELY_IN_VIEW = 24.0;

    /** No trip gets toward this key: not {@link #known} again until it is seen again. */
    public static void forgetFar(int id) {
        LEFT_VIEW.remove(id);
    }

    private static double flatDistance(Entity from, Dropped key) {
        return Math.hypot(from.getX() - key.x(), from.getZ() - key.z());
    }

    /** A pickup line, anyone's: the key of that kind is no longer lying anywhere. */
    private static void pickedUp(boolean blood) {
        LEFT_VIEW.values().removeIf(k -> k.blood() == blood);
        for (Dropped key : stands(Minecraft.getInstance())) {
            if (key.blood() == blood) {
                TAKEN.put(key.id(), ActionGate.currentTick());
            }
        }
    }

    static void onChat(String raw) {
        String msg = com.killer560.hub.util.ChatObserver.stripCodes(raw);
        if (msg == null) {
            return;
        }
        msg = msg.trim();
        sync();
        if (!mayBeKeyOrDoorLine(msg)) {
            return;
        }
        if (WITHER_OBTAINED.matcher(msg).matches()) {
            chatWither++;
            pickups++;
            countOwn(msg);
            lastPickupLine = msg;
            logUnfetched(msg);
            witherAhead(1);
            pickedUp(false);
        } else if (WITHER_PICKED_UP.matcher(msg).matches()) {
            // May come beside the "has obtained" line: never more than one key from it.
            chatWither = Math.max(chatWither, 1);
            pickups++;
            lastPickupLine = msg;
            logUnfetched(msg);
            pickedUp(false);
        } else if (WITHER_DOOR_OPENED.matcher(msg).matches()) {
            chatWither = Math.max(0, chatWither - 1);
            witherAhead(-1);
        } else if (BLOOD_OBTAINED.matcher(msg).matches() || BLOOD_PICKED_UP.matcher(msg).matches()) {
            chatBlood = true;
            pickups++;
            if (BLOOD_OBTAINED.matcher(msg).matches()) {
                countOwn(msg);
            }
            lastPickupLine = msg;
            bloodAhead(1);
            pickedUp(true);
        } else if (BLOOD_DOOR_OPENED.matcher(msg).matches()) {
            chatBlood = false;
            bloodDoorOpened = true;
            bloodAhead(0);
        }
    }

    // Hypixel redraws the sidebar's Keys line about once a second, so it lags the chat line by up to 1 s. A chat change is
    // laid over the sidebar value it was seen on until that value changes or SIDEBAR_LAG_MS passes.
    static final long SIDEBAR_LAG_MS = 2000L;
    private static int witherDelta;
    private static int witherBase = -1;
    private static long witherAt;
    private static int bloodNow = -1;
    private static int bloodBase = -1;
    private static long bloodAt;

    private static void witherAhead(int delta) {
        int s = DungeonState.sidebarWitherKeys();
        if (s < 0) {
            return;
        }
        if (pendingWither(s) < 0) {
            witherDelta = 0;
        }
        witherBase = s;
        witherDelta += delta;
        witherAt = System.currentTimeMillis();
    }

    private static void bloodAhead(int has) {
        bloodBase = DungeonState.sidebarBloodKey();
        bloodNow = has;
        bloodAt = System.currentTimeMillis();
    }

    /** The wither count with chat's not-yet-shown change on top, or -1 when there is none for this sidebar value. */
    private static int pendingWither(int sidebar) {
        if (witherDelta == 0 || sidebar != witherBase || System.currentTimeMillis() - witherAt > SIDEBAR_LAG_MS) {
            return -1;
        }
        return Math.max(0, sidebar + witherDelta);
    }

    /** Whether {@code msg} could be one of the key or door lines above (or a door-open prompt): every one contains "Key",
     *  "door" or "DOOR". A literal test in front of six Matchers for every chat line. */
    public static boolean mayBeKeyOrDoorLine(String msg) {
        return msg.contains("Key") || msg.contains("door") || msg.contains("DOOR");
    }

    /** A new run in the same world (the sim): the next read forgets the chat counts, as a new world does; else a key from
     *  the run before stayed counted. */
    public static void newRun() {
        level = null;
    }

    /** Chat counts belong to one run: a new world forgets them. */
    private static void sync() {
        Minecraft client = Minecraft.getInstance();
        Object now = client == null ? null : client.level;
        if (now != level) {
            level = now;
            chatWither = 0;
            chatBlood = false;
            witherDelta = 0;
            bloodNow = -1;
            bloodDoorOpened = false;
            LEFT_VIEW.clear();
            LYING.clear();
            TAKEN.clear();
        }
    }

    /** The team's wither keys: the sidebar's count when it shows one, else what chat said. */
    public static int witherKeys() {
        sync();
        int sidebar = DungeonState.sidebarWitherKeys();
        if (sidebar < 0) {
            return chatWither;
        }
        int ahead = pendingWither(sidebar);
        return ahead >= 0 ? ahead : sidebar;
    }

    /** Whether the team holds the blood key: 1 yes, 0 no, -1 unknown (no Keys line and no chat line yet). */
    public static int bloodKey() {
        sync();
        int sidebar = DungeonState.sidebarBloodKey();
        if (sidebar >= 0 && bloodNow >= 0 && sidebar == bloodBase
                && System.currentTimeMillis() - bloodAt <= SIDEBAR_LAG_MS) {
            return bloodNow;
        }
        return sidebar >= 0 ? sidebar : chatBlood ? 1 : -1;
    }

    /** Whether chat said the blood door opened in this run. */
    public static boolean bloodDoorOpened() {
        sync();
        return bloodDoorOpened;
    }

    /** Key pickups seen in chat so far (monotonic; compare two reads). */
    public static int pickups() {
        return pickups;
    }

    /** His own key pickups seen in chat so far (monotonic; compare two reads). */
    public static int ownPickups() {
        return ownPickups;
    }

    /** Where the key of the last of {@link #ownPickups} lay (where he stood, when no stand of it shows): he picks one up
     *  from 6 blocks, so an earlier room's leftover can be taken while standing in the next. */
    public static Vec3 ownPickupAt() {
        return ownPickupAt;
    }

    /** Counts a "has obtained" line that names the local player (a rank in front is skipped). */
    private static void countOwn(String msg) {
        var p = Minecraft.getInstance().player;
        String name = msg.substring(msg.startsWith("[") ? msg.indexOf("] ") + 2 : 0, msg.indexOf(" has obtained "));
        if (p != null && name.equals(p.getGameProfile().name())) {
            ownPickupAt = p.position();
            double near = pickupRange(DEFAULT_BASE_RANGE) + 1.0;
            for (Dropped k : dropped(Minecraft.getInstance())) {
                Vec3 lies = new Vec3(k.x(), k.y(), k.z());
                double d = p.position().distanceTo(lies);
                if (k.blood() == msg.contains("Blood Key") && d < near) {
                    near = d;
                    ownPickupAt = lies;
                }
            }
            ownPickups++;
        }
    }

    /** The last pickup line seen ("Bob has obtained Wither Key!"), for logs and tests. */
    public static String lastPickupLine() {
        return lastPickupLine;
    }

    /** Every dropped key the client can see that has not just been picked up. Client thread. */
    public static List<Dropped> dropped(Minecraft client) {
        List<Dropped> out = stands(client);
        out.removeIf(DungeonKeys::taken);
        return out;
    }

    /** Every key stand the client can see, one just picked up too (most are taken in the tick they drop). Client thread. */
    public static List<Dropped> stands(Minecraft client) {
        List<Dropped> out = new ArrayList<>();
        if (client == null || client.level == null) {
            return out;
        }
        for (Entity entity : client.level.entitiesForRendering()) {
            Dropped key = entity.isRemoved() ? null : keyOf(entity);
            if (key != null) {
                out.add(key);
            }
        }
        return out;
    }

    /**
     * {@link #dropped} plus the keys seen lying that have since left the client's view: what a trip can be planned to (a
     * Blood Rush said "none left to get" about a key 110 blocks behind him). Those have no entity to read. Client thread.
     */
    public static List<Dropped> known(Minecraft client) {
        List<Dropped> out = dropped(client);
        sync();
        if (client == null || client.player == null || LEFT_VIEW.isEmpty()) {
            return out;
        }
        for (Dropped seen : out) {
            LEFT_VIEW.remove(seen.id());
        }
        LEFT_VIEW.values().removeIf(k -> flatDistance(client.player, k) <= SURELY_IN_VIEW);
        out.addAll(LEFT_VIEW.values());
        return out;
    }

    private static Dropped keyOf(Entity entity) {
        // A key stand's name is a custom name; an unnamed stand is turned away before its name String is built.
        if (!(entity instanceof ArmorStand) || !entity.hasCustomName()) {
            return null;
        }
        String name = ChatFormatting.stripFormatting(entity.getName().getString());
        boolean blood = "Blood Key".equals(name);
        return blood || "Wither Key".equals(name)
                ? new Dropped(entity.getId(), entity.getX(), entity.getY(), entity.getZ(), blood) : null;
    }
}
