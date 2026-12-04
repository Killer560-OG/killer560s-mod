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
 * The team's dungeon keys and the keys lying on the ground. Hypixel keys belong to the whole team
 * (hypixelskyblock.minecraft.wiki, Wither Key / Blood Key: "usable by any person within the dungeon, regardless of
 * whether or not they are the player who obtained it"), so possession is the team's:
 * <ul>
 *   <li>the sidebar's "Keys: ■ ✓ ■ 1x" line when there is one ({@link DungeonState#sidebarBloodKey},
 *       {@link DungeonState#sidebarWitherKeys}) - it is the server's own count;</li>
 *   <li>otherwise the chat lines: "&lt;name&gt; has obtained Wither Key!" adds one, "&lt;name&gt; opened a WITHER door!"
 *       spends one, "&lt;name&gt; has obtained Blood Key!" / "The BLOOD DOOR has been opened!" for the blood key. A
 *       teammate's pickup is the same line, so it counts the same.</li>
 * </ul>
 * A dropped key is a named armor stand ("Wither Key" / "Blood Key"), as {@link DoorKeysFeature} draws them.
 * Every pattern is anchored with a {@code [A-Za-z0-9_]{1,16}} name: these lines make automation click doors and travel,
 * and a player's chat always has a prefix before the name (CLAUDE.md, "anchor every chat pattern that gates an action").
 */
public final class DungeonKeys {

    /** A ranked player's pickup line carries the rank first ("[MVP+] Name has obtained Wither Key!", every one in his 12-03
     *  logs): without it no pickup was ever counted from chat, so the count waited up to 1 s for the sidebar (acperfect2-1204).
     *  A player's own chat has a colon after the name, so a rank in front does not open these to forging. */
    private static final String RANK = "(?:\\[[A-Z+]{1,10}\\] )?";
    public static final Pattern WITHER_OBTAINED = Pattern.compile("^" + RANK + "[A-Za-z0-9_]{1,16} has obtained Wither Key!?$");
    public static final Pattern BLOOD_OBTAINED = Pattern.compile("^" + RANK + "[A-Za-z0-9_]{1,16} has obtained Blood Key!?$");
    /** Hypixel has been seen both with and without a leading "A ". */
    public static final Pattern WITHER_PICKED_UP = Pattern.compile("^(?:A )?Wither Key was picked up!?$");
    public static final Pattern BLOOD_PICKED_UP = Pattern.compile("^(?:A )?Blood Key was picked up!?$");
    public static final Pattern WITHER_DOOR_OPENED = Pattern.compile("^[A-Za-z0-9_]{1,16} opened a WITHER door!?$");
    public static final Pattern BLOOD_DOOR_OPENED = Pattern.compile("^The BLOOD DOOR has been opened!?$");

    // ---- pickup range (killer560, 2026-10-06: confirmed in game that the Magnetic Talisman does NOT apply to keys) ----
    /**
     * SOURCED: Hypixel SkyBlock 0.27.2 (the Minister Update, a permanent addition - "the complete set of 'Minister Perks'"),
     * F22_Raptor's Folf Shard & Dungeon Improvements: "Increased the pickup range of Wither Keys and Blood Keys in the
     * Catacombs by 5 blocks" (hypixel.net patch notes; hypixelskyblock.minecraft.wiki Changelog/2026/October 6).
     */
    public static final double KEY_RANGE_BONUS = 5.0;
    /**
     * UNVERIFIED default for the base key pickup range: neither the wiki nor the patch notes give one. 1 block is
     * vanilla's own item pickup reach (26.1.2 {@code Player.aiStep}: the hitbox inflated by 1, 0.5, 1 - javap). The
     * Magnetic Talisman does NOT apply to keys (confirmed in game by killer560, 2026-10-06). A setting (Key Base Range)
     * so a measurement can replace it.
     */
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
     * Auto Secret's key trips and Auto Clear's (2026-10-19) both stand here.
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

    // ---- chat ahead of the sidebar (acbloodfirst-1118) ----
    // Hypixel redraws the sidebar's Keys line about once a second, so it shows a pickup or a door 0.05-1.0 s after the chat
    // line (his 11-18 logger: "has obtained Wither Key!" at 4:58:50.217, "Keys ... 1x" at 4:58:50.823). Read in between,
    // the sidebar said 0 keys and Blood First went to a puzzle or another room instead of the door. A chat change is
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

    /**
     * Whether {@code msg} could be one of the key or door lines above (or AutoDoorOpener's / Wither Doors' "RIGHT CLICK
     * on a WITHER door" / "... BLOOD DOOR"): every one of them contains "Key", "door" or "DOOR". A literal test in front
     * of six Matchers for every chat line (fps-idle-1015, 2026-10-15).
     */
    public static boolean mayBeKeyOrDoorLine(String msg) {
        return msg.contains("Key") || msg.contains("door") || msg.contains("DOOR");
    }

    /**
     * A new run in the same world (the sim): the next read forgets the chat counts, as a new world does. Without it a key
     * picked up in the run before stayed counted and the Autopilot went to a wither door it could not open
     * (keylost-stop-flake-1129: 13 "has obtained Wither Key!" against 7 door openings over one test session).
     */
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
