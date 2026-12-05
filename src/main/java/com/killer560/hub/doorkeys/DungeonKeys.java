package com.killer560.hub.doorkeys;

import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The team's dungeon keys (Hypixel keys belong to the whole team) and the keys lying on the ground: the sidebar's Keys line
 * when there is one, else the chat lines. Every pattern is anchored with a {@code [A-Za-z0-9_]{1,16}} name: these lines
 * make automation click doors and travel.
 */
public final class DungeonKeys {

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

    /** Stay this far inside the pickup range: the landing is a block, the range a measurement of feet. */
    public static final double STAND_MARGIN = 0.75;

    /**
     * The landing block (etherwarpable, inside the dungeon) whose feet position is within {@code reach} of the key and
     * nearest to {@code from} - the shortest warp that still puts the key in range. Null when none is. Client thread.
     */
    public static net.minecraft.core.BlockPos standWithin(net.minecraft.world.phys.Vec3 key, double reach,
                                                          net.minecraft.world.phys.Vec3 from) {
        return standWithin(key, reach, from, java.util.Set.of());
    }

    /** {@link #standWithin}, never one of {@code exclude} (stands a trip could not reach). */
    public static net.minecraft.core.BlockPos standWithin(net.minecraft.world.phys.Vec3 key, double reach,
                                                          net.minecraft.world.phys.Vec3 from,
                                                          java.util.Set<net.minecraft.core.BlockPos> exclude) {
        int r = (int) Math.ceil(reach);
        net.minecraft.core.BlockPos centre = net.minecraft.core.BlockPos.containing(key);
        net.minecraft.core.BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -4; dy <= 3; dy++) {
                    net.minecraft.core.BlockPos p = centre.offset(dx, dy, dz);
                    net.minecraft.world.phys.Vec3 feet = new net.minecraft.world.phys.Vec3(p.getX() + 0.5, p.getY() + 1.0,
                            p.getZ() + 0.5);
                    if (feet.distanceTo(key) > reach) {
                        continue;
                    }
                    double toHim = feet.distanceToSqr(from);
                    if (toHim >= bestD || exclude.contains(p)
                            || !com.killer560.hub.livemap.autoclear.TeleportUtils.etherwarpable(p)
                            || !com.killer560.hub.livemap.autoclear.TeleportUtils.underCover(p)) {
                        continue;
                    }
                    bestD = toHim;
                    best = p.immutable();
                }
            }
        }
        return best;
    }

    /** A key on the ground: its entity id, where it is, and which key. */
    public record Dropped(int id, double x, double y, double z, boolean blood) {
    }

    private static int chatWither;
    private static boolean chatBlood;
    private static Object level;
    private static volatile String lastPickupLine;
    /** Key pickups seen in chat (any key, anyone), never reset: a reader compares two reads. */
    private static volatile int pickups;

    private DungeonKeys() {
    }

    public static void register() {
        ChatObserver.subscribe(m -> onChat(ChatObserver.strip(m)));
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
            lastPickupLine = msg;
            witherAhead(1);
        } else if (WITHER_PICKED_UP.matcher(msg).matches()) {
            // May come beside the "has obtained" line: never more than one key from it.
            chatWither = Math.max(chatWither, 1);
            pickups++;
            lastPickupLine = msg;
        } else if (WITHER_DOOR_OPENED.matcher(msg).matches()) {
            chatWither = Math.max(0, chatWither - 1);
            witherAhead(-1);
        } else if (BLOOD_OBTAINED.matcher(msg).matches() || BLOOD_PICKED_UP.matcher(msg).matches()) {
            chatBlood = true;
            pickups++;
            lastPickupLine = msg;
            bloodAhead(1);
        } else if (BLOOD_DOOR_OPENED.matcher(msg).matches()) {
            chatBlood = false;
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

    /** Key pickups seen in chat so far (monotonic; compare two reads). */
    public static int pickups() {
        return pickups;
    }

    /** The last pickup line seen ("Bob has obtained Wither Key!"), for logs and tests. */
    public static String lastPickupLine() {
        return lastPickupLine;
    }

    /** Every dropped key the client can see. Client thread. */
    public static List<Dropped> dropped(Minecraft client) {
        List<Dropped> out = new ArrayList<>();
        if (client == null || client.level == null) {
            return out;
        }
        for (Entity entity : client.level.entitiesForRendering()) {
            // A key stand's name is a custom name; an unnamed stand is turned away before its name String is built.
            if (!(entity instanceof ArmorStand) || entity.isRemoved() || !entity.hasCustomName()) {
                continue;
            }
            String name = ChatFormatting.stripFormatting(entity.getName().getString());
            if ("Wither Key".equals(name) || "Blood Key".equals(name)) {
                out.add(new Dropped(entity.getId(), entity.getX(), entity.getY(), entity.getZ(), "Blood Key".equals(name)));
            }
        }
        return out;
    }
}
