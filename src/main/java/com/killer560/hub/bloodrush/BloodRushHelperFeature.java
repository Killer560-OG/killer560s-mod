package com.killer560.hub.bloodrush;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.RouteCoords;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.HeldMap;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.WorldRenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Blood Rush Helper: on the blood rush a room's Wither Key drops only once its starred mobs are dead; this boxes them,
 * shares them out between the killers, numbers yours in kill order, fills in the next one, and drops each box as its mobs
 * die. Information only: it never moves, aims, clicks or chats.
 *
 * <p>A starred mob is claimed by the box its body overlapped most where first seen, else the nearest box of its room within
 * {@link #CLAIM_REACH}; a box shows until every mob it claimed is dead or the map shows the room cleared. Hypixel sends no
 * death, so a mob removed within {@link #DIES_ALONE} blocks, or within {@link #DIES_WITH_TAG} on the same tick as its name
 * tag, is dead. Shown rooms: the one you are in and the next on the rush once a wither door into it opens. Roles, the door
 * runner, Door Kills and the drop at fairy are in {@link BloodRushRoles}.
 *
 * <p>Boxes and split come from the shared table ({@link BloodRushData}): boxes in table order, and the plan for the entry
 * door and team size says which role kills which box. Without a plan every box is plain and numbered; a room the table does
 * not cover uses the jar's fallback boxes, a room in neither has none. Once your own boxes are done, the others' show as help.
 *
 * <p>Legit: depth-tested, the rush and its doors read off the hotbar map. Cheat build only: Through Walls, and Whole Rush Path.
 */
public final class BloodRushHelperFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Blood Rush", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);


    private static final Logger LOGGER = ModLog.get("killer560smod-bloodrush");

    /** A box further than this from a mob does not claim it. */
    static final double CLAIM_REACH = 5.0;
    /** Death rule: removed this close is dead... */
    static final double DIES_ALONE = 32.0;
    /** ...or this close on the same tick as its name tag. */
    static final double DIES_WITH_TAG = 48.0;
    private static final Pattern MORT_START = Pattern.compile("^\\[NPC\\] Mort: Here, I found this map when I first entered the dungeon\\.$");
    private static final Pattern BLOOD_DOOR_OPENED = Pattern.compile("^The BLOOD DOOR has been opened!?$");
    private static final Pattern WITHER_DOOR_OPENED = Pattern.compile("^[A-Za-z0-9_]{1,16} opened a WITHER door!?$");

    /** A starred mob of this world: where it was first seen, its body there, and its state. */
    private static final class Mob {
        final int id;
        final Vec3 first;
        final AABB body;
        int room;
        Entity entity;
        Entity tag;
        int tagGoneAt = -1;
        boolean dead;
        boolean looked;

        Mob(int id, Vec3 first, AABB body, int room, Entity entity, Entity tag) {
            this.id = id;
            this.first = first;
            this.body = body;
            this.room = room;
            this.entity = entity;
            this.tag = tag;
        }
    }

    /** A box of the shared table (its number is its place in the room's list): its space and the mobs it claimed. */
    static final class Box {
        AABB box;
        final List<Integer> mobs = new ArrayList<>();
        int alive;
        double cx;
        double cz;

        boolean done() {
            return !mobs.isEmpty() && alive == 0;
        }
    }

    /** What a box is to him: his (in kill order), help (his stack, or someone else's once his own are done), someone else's, or plain. */
    enum Look { MINE, HELP, THEIRS, PLAIN }

    /** One box as drawn, and the facts tests read. */
    record Spot(String room, AABB box, int argb, String label, boolean next, Look look, int order, int role, int mobs,
                int alive, boolean unseen) {
    }

    private static final Map<Integer, Mob> MOBS = new HashMap<>();
    /** The doorway (world x, z) he last walked into each room through. */
    private static final Map<Integer, double[]> WALKED_IN = new HashMap<>();
    /** Rooms the rush has been through, in order, and those it had when it reached fairy (null before). */
    private static final LinkedHashSet<Integer> RUSHED = new LinkedHashSet<>();
    /** Every room the rush path has held this run: a room judged on the path stays (a wither door turns normal once opened). */
    private static final LinkedHashSet<Integer> ON_PATH = new LinkedHashSet<>();
    private static Set<Integer> beforeFairy;
    private static int nextRoom = -1;
    private static volatile List<Spot> CACHED = List.of();
    /** Stream Safe: the boxes the legit build would show (current and next room only). */
    private static volatile List<Spot> legitSpots = List.of();
    private static volatile Map<Integer, double[]> LAST_DOORS = Map.of();
    private static Object level;
    private static int generation = Integer.MIN_VALUE;
    /** A same-run rejoin keeps the rush (rooms rushed, roles, blood open); only the world's entities are dropped. */
    private static final DungeonRun.Tracker RUN = new DungeonRun.Tracker();
    private static boolean bloodOpened;
    /** Set by build(): the player stands in a room on the rush path (read each frame by Secret Waypoints). */
    private static volatile boolean inRushRoom;
    /** The room he stands in is cleared and its wither door toward blood is open: its waypoints show again. */
    private static volatile boolean roomDone;
    private static boolean mortSeen;
    private static boolean wasInDungeon;
    private static boolean droppedSaid;
    private static int myTile = -1;
    private static int lastRoom = -1;
    /** The snapshot every room index kept here is numbered by; a new numbering maps them all over at once ({@link #renumber}). */
    private static DungeonLayout numberedBy;
    private static int ticks;
    private static int clock;
    /** An armor stand (a starred mob's name tag rides one) loaded since the last starred-mob scan; the scan runs on it, else
     *  every {@link #SCAN_EVERY} ticks (a tag renamed in place): it reads every stand's name, ~22 KB a time on a sim floor. */
    private static boolean standLoaded = true;
    private static int lastScan = Integer.MIN_VALUE / 2;
    private static final int SCAN_EVERY = 20;
    /** The table's boxes of each room in the world, by room name, while its frame stays the same. */
    private static final Map<String, Cached> SHARED = new HashMap<>();

    /** Each room's wither or blood door (world x, z) from the last rush path; a door runner's plan is keyed by it. */
    private static final Map<Integer, double[]> EXITS = new HashMap<>();

    private record Cached(int x, int z, int rot, int[][] src, List<AABB> boxes) {
    }
    private static String status = "idle";
    private static int statusPath = -1;
    private static int statusShown = -1;
    private BloodRushHelperFeature() {
    }

    public static void register() {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            WorldRenderUtils.initThroughWalls();
        }
        LiveMapFeature.addScanConsumer("BloodRush", () -> BloodRushConfig.getInstance().isEnabled());
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BloodRushHelper.tick", BloodRushHelperFeature::tick));
        ClientEntityEvents.ENTITY_LOAD.register((e, w) -> standLoaded |= e instanceof ArmorStand);
        com.killer560.hub.util.ChatObserver.subscribe(m -> onChat(com.killer560.hub.util.ChatObserver.strip(m)));
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> SAFE.draw(context,
                BloodRushConfig.getInstance().isThroughWalls() || BloodRushConfig.getInstance().isWholePath(),
                BloodRushHelperFeature::render, c -> renderBody(c, legitSpots, false)));
        com.killer560.hub.hud.HudElementRegistry.register(HUD);
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "blood_rush_roles"),
                (graphics, deltaTracker) -> {
                    Minecraft client = Minecraft.getInstance();
                    if (client.player == null || com.killer560.hub.hud.HudVisibility.menuOpen()
                            || com.killer560.hub.compat.McCompat.hudHidden(client) || !HUD.isEnabledInSettings()) {
                        return;
                    }
                    com.killer560.hub.hud.HudElementRegistry.drawAt(graphics, HUD);
                });
    }

    private static final String EXAMPLE_LINE = "BR roles: 1 Bob, 2 you, door Jim (2 killing)";

    /** The HUD line while role claims from party chat are known (who claimed what), else none. */
    public static List<String> hudLines() {
        if (!BloodRushConfig.getInstance().isEnabled() || !BloodRushRoles.claimsSeen()) {
            return List.of();
        }
        return List.of("BR roles: " + BloodRushRoles.summary());
    }

    /** The roles line: shown only while someone in the party has claimed a role in the usual form. Movable in the HUD editor. */
    public static final com.killer560.hub.hud.HudElement HUD = new com.killer560.hub.hud.BasicHud("blood_rush_roles", "Blood Rush Roles", 4, 120) {

        @Override
        public int width() {
            return 2 + Minecraft.getInstance().font.width(EXAMPLE_LINE);
        }

        @Override
        public int height() {
            return 2 + com.killer560.hub.hud.HudText.ROW;
        }

        @Override
        public boolean isEnabledInSettings() {
            return BloodRushConfig.getInstance().isEnabledRaw();
        }

        @Override
        public void render(net.minecraft.client.gui.GuiGraphicsExtractor graphics, int x, int y) {
            boolean example = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance())
                    instanceof com.killer560.hub.hud.HudEditorScreen;
            List<String> lines = example ? List.of(EXAMPLE_LINE) : hudLines();
            if (lines.isEmpty()) {
                return;
            }
            if (!example) {
                com.killer560.hub.hud.HudSeen.markDrawn(id());
            }
            var font = Minecraft.getInstance().font;
            graphics.text(font, lines.get(0), x + 1, y + 1, com.killer560.hub.gui.ThemeAccent.onDark(com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00)), true);
        }
    };

    /** Secret Waypoints asks each frame: hide them (Hide Secret Waypoints on, standing in a rush room). */
    public static boolean hidesSecretWaypoints() {
        BloodRushConfig c = BloodRushConfig.getInstance();
        return inRushRoom && !roomDone && !bloodOpened && c.isEnabled() && c.isHideSecrets();
    }

    /** A setting changed: rebuild on the next tick. */
    public static void invalidate() {
        ticks = 0;
    }

    private static void onChat(String raw) {
        if (raw == null) {
            return;
        }
        String msg = com.killer560.hub.util.ChatObserver.stripCodes(raw).trim();
        if (BloodRushRoles.onChat(msg, Minecraft.getInstance())) {
            ticks = 0;
            return;
        }
        if (BLOOD_DOOR_OPENED.matcher(msg).matches()) {
            if (!bloodOpened) {
                LOGGER.info("[BloodRush] the blood door is open: the rush is over, boxes cleared");
            }
            bloodOpened = true;
            CACHED = List.of();
        } else if (MORT_START.matcher(msg).matches()) {
            mortSeen = true;
            bloodOpened = false;
            RUSHED.clear();
            ON_PATH.clear();
            pathCache = null;
            beforeFairy = null;
            nextRoom = -1;
        } else if (WITHER_DOOR_OPENED.matcher(msg).matches()) {
            Minecraft.getInstance().execute(BloodRushHelperFeature::witherDoorOpened);
        }
    }

    /** "x opened a WITHER door!": the next rush room is the one beyond the shown wither door beside the rush so far. */
    private static void witherDoorOpened() {
        DungeonLayout layout = renumber(DungeonLayout.current());
        int cur = layout.currentRoom();
        int best = -1;
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (!HeldMap.isDoorCell(idx) || HeldMap.doorType(idx) != DungeonLayout.DOOR_WITHER) {
                continue;
            }
            int[] s = HeldMap.sides(idx);
            int a = layout.roomOfCell(s[0]);
            int b = layout.roomOfCell(s[1]);
            if (a < 0 || b < 0 || a == b) {
                continue;
            }
            boolean aIn = a == cur || RUSHED.contains(a);
            boolean bIn = b == cur || RUSHED.contains(b);
            if (aIn != bIn) {
                best = aIn ? b : a;
                if ((aIn ? a : b) == cur) {
                    break; // the door out of the room he is in wins
                }
            }
        }
        if (best >= 0) {
            nextRoom = best;
            if (beforeFairy == null && "FAIRY".equalsIgnoreCase(type(layout, best))) {
                reachFairy();
            }
            LOGGER.info("[BloodRush] wither door opened: next rush room {}", layout.name(best));
        }
        ticks = 0;
    }

    private static void reachFairy() {
        beforeFairy = new HashSet<>(RUSHED);
        BloodRushConfig cfg = BloodRushConfig.getInstance();
        if (BloodRushRoles.youDropped(cfg, true) && !droppedSaid) {
            droppedSaid = true;
            com.killer560.hub.util.ModChat.send("Blood Rush", com.killer560.hub.util.ModChat.text(
                    "Past fairy: you leave the rush - clear!"));
        }
    }

    private static boolean late(int room) {
        return beforeFairy != null && !beforeFairy.contains(room);
    }

    /** A rejoin of the same run: entity ids and the drawn spots belong to the world left; the rush itself stays. */
    private static void resetEntities() {
        MOBS.clear();
        CACHED = List.of();
        inRushRoom = false;
        myTile = -1;
        standLoaded = true;
    }

    private static void resetWorld() {
        resetEntities();
        WALKED_IN.clear();
        RUSHED.clear();
        ON_PATH.clear();
        beforeFairy = null;
        nextRoom = -1;
        pathCache = null;
        pathLayout = null;
        bloodOpened = false;
        mortSeen = false;
        droppedSaid = false;
        lastRoom = -1;
        numberedBy = null;
        SHARED.clear();
    }

    /** A new layout snapshot numbers its rooms afresh (DungeonLayout.numbersLike): every kept room index is mapped into it by its cell. Runs only when the numbering changed. */
    private static DungeonLayout renumber(DungeonLayout layout) {
        DungeonLayout old = numberedBy;
        numberedBy = layout;
        if (layout.numbersLike(old)) {
            return layout;
        }
        nextRoom = layout.sameRoom(old, nextRoom);
        lastRoom = layout.sameRoom(old, lastRoom);
        layout.sameRooms(old, RUSHED);
        layout.sameRooms(old, ON_PATH);
        if (beforeFairy != null) {
            layout.sameRooms(old, beforeFairy);
        }
        Map<Integer, double[]> walked = new HashMap<>(WALKED_IN);
        WALKED_IN.clear();
        walked.forEach((r, door) -> {
            int now = layout.sameRoom(old, r);
            if (now >= 0) {
                WALKED_IN.put(now, door);
            }
        });
        for (Mob m : MOBS.values()) {
            m.room = layout.sameRoom(old, m.room);
        }
        return layout;
    }

    private static void tick(Minecraft client) {
        long a = meterForTest ? meterNow() : 0;
        tickBody(client);
        if (meterForTest) {
            meteredForTest += meterNow() - a;
        }
    }

    private static void tickBody(Minecraft client) {
        clock++;
        int gen = DungeonModel.resetGeneration();
        boolean newRun = RUN.newRun(client.level);
        if (client.level != level || gen != generation || newRun) {
            if (newRun) {
                // Party-chat roles last until the dungeon they were for is over.
                BloodRushRoles.newWorld(wasInDungeon);
                wasInDungeon = false;
            }
            boolean sameRun = !newRun && gen == generation;
            level = client.level;
            generation = gen;
            if (sameRun) {
                resetEntities();
            } else {
                resetWorld();
            }
        }
        BloodRushConfig cfg = BloodRushConfig.getInstance();
        if (DungeonState.isInDungeon()) {
            wasInDungeon = true;
        }
        if (client.level == null || client.player == null || !DungeonState.isInDungeon() || DungeonState.isBossPhaseActive()) {
            if (!CACHED.isEmpty()) {
                CACHED = List.of();
            }
            status = !cfg.isEnabled() ? "off" : "not in a clear";
            return;
        }
        DungeonLayout layout = renumber(DungeonLayout.current());
        if (!cfg.isEnabled()) {
            if (!CACHED.isEmpty()) {
                CACHED = List.of();
            }
            status = "off";
            return;
        }
        if (bloodOpened) {
            if (!CACHED.isEmpty()) {
                CACHED = List.of();
            }
            status = "blood door open";
            return;
        }
        trackSteps(client, layout);
        watchTags(client);
        if (++ticks % 2 != 0) {
            return;
        }
        trackMobs(client, layout);
        CACHED = build(client, layout, cfg);
        legitSpots = SAFE.on() ? legitOnly(layout, cfg, CACHED) : List.of();
    }

    private static int tileAt(double x, double z) {
        int tx = Math.floorDiv((int) Math.floor(x) - (DungeonModel.START_X - 16), 32);
        int tz = Math.floorDiv((int) Math.floor(z) - (DungeonModel.START_Z - 16), 32);
        return tx < 0 || tz < 0 || tx > 5 || tz > 5 ? -1 : tx + tz * 6;
    }

    /**
     * Step rule: from one room's tile into the next tile over, belonging to another room, is through the doorway
     * between them, halfway between the two tiles' centres; a jump of more than one tile (a leap, a pearl) is no door.
     */
    private static void trackSteps(Minecraft client, DungeonLayout layout) {
        Vec3 p = client.player.position();
        int t = tileAt(p.x, p.z);
        int room = layout.roomAtWorld(p.x, p.z);
        if (room >= 0 && room != lastRoom) {
            RUSHED.add(room);
            if (beforeFairy == null && "FAIRY".equalsIgnoreCase(type(layout, room))) {
                reachFairy();
            }
            if (room == nextRoom) {
                nextRoom = -1;
            }
            lastRoom = room;
        }
        if (t < 0 || t == myTile) {
            return;
        }
        int was = myTile;
        myTile = t;
        if (was < 0) {
            return;
        }
        int a = layout.roomOfCell((was / 6) * 2 * DungeonLayout.GRID + (was % 6) * 2);
        int b = layout.roomOfCell((t / 6) * 2 * DungeonLayout.GRID + (t % 6) * 2);
        int dx = Math.abs(was % 6 - t % 6);
        int dz = Math.abs(was / 6 - t / 6);
        if (a < 0 || b < 0 || a == b || dx + dz != 1) {
            return;
        }
        double x = DungeonModel.START_X + 16.0 * ((was % 6) + (t % 6)) + 0.5;
        double z = DungeonModel.START_Z + 16.0 * ((was / 6) + (t / 6)) + 0.5;
        WALKED_IN.put(b, new double[]{x, z});
    }

    private static void watchTags(Minecraft client) {
        for (Mob m : MOBS.values()) {
            if (m.tag != null && m.tag.isRemoved() && client.level.getEntity(m.tag.getId()) instanceof ArmorStand again) {
                m.tag = again; // sent twice under one id
            }
            if (m.tag != null && m.tag.isRemoved() && m.tagGoneAt < 0) {
                m.tagGoneAt = clock;
            }
        }
    }

    private static void trackMobs(Minecraft client, DungeonLayout layout) {
        boolean scan = standLoaded || clock - lastScan >= SCAN_EVERY;
        if (scan) {
            standLoaded = false;
            lastScan = clock;
        }
        for (Entity e : scan && com.killer560.hub.modules.Modules.installed("mobesp")
                ? com.killer560.hub.mobesp.MobEspFeature.starredMobs(client) : List.<Entity>of()) {
            Mob m = MOBS.get(e.getId());
            if (m != null) {
                recordLook(client, layout, m, e);
                if (m.entity == null) {
                    // Back in view, even if its old entity was dropped as a kill while he was near (a teleport re-sends
                    // it): the scan only finds living mobs, so one it finds is not dead. Hypixel keeps a mob's id.
                    m.entity = e;
                    m.dead = false;
                    m.tag = tagOf(client, e);
                    m.tagGoneAt = -1;
                }
                continue;
            }
            Vec3 at = e.position();
            int room = layout.roomAtWorld(at.x, at.z);
            Mob nm = new Mob(e.getId(), at, e.getBoundingBox(), room, e, tagOf(client, e));
            MOBS.put(e.getId(), nm);
            recordLook(client, layout, nm, e);
        }
        Vec3 me = client.player.position();
        for (Mob m : MOBS.values()) {
            if (m.entity == null) {
                continue; // a mob the scan finds is alive and not removed, so the test below passes it over as before
            }
            Entity e = m.entity;
            if (e.isRemoved() && client.level.getEntity(m.id) instanceof net.minecraft.world.entity.LivingEntity again) {
                // Hypixel sends a room's mobs twice under the same ids after a warp in: the first copy reads as removed.
                m.entity = e = again;
                m.tag = tagOf(client, e);
                m.tagGoneAt = -1;
            }
            boolean died = !e.isAlive() || com.killer560.hub.modules.Modules.installed("mobesp")
                    && com.killer560.hub.mobesp.GhostMobs.dead(e);
            if (e.isRemoved() || died) {
                double d = Math.hypot(me.x - e.getX(), me.z - e.getZ());
                boolean withTag = m.tagGoneAt >= 0 && clock - m.tagGoneAt <= 2;
                if (died || d < DIES_ALONE || (d < DIES_WITH_TAG && withTag)) {
                    m.dead = true;
                }
                m.entity = null;
                m.tag = null;
            }
        }
    }

    /** The frame a miniboss's look is recorded in: the room's name and clay corner + rotation, or null while the map has not found them. */
    private static RouteCoords.Frame minibossFrame(DungeonLayout layout, int room) {
        String name = room < 0 ? null : layout.name(room);
        int[] cr = name == null ? null : layout.clayRotation(room);
        return cr == null ? null : new RouteCoords.Frame(name, cr[0], cr[1], cr[2]);
    }

    /** Test hook: whether a frame exists for the room named {@code name} on the live map now. */
    public static boolean testMinibossFrameKnown(String name) {
        DungeonLayout layout = DungeonLayout.capture();
        for (int r = 0; r < layout.roomCount(); r++) {
            if (name.equals(layout.name(r))) {
                return minibossFrame(layout, r) != null;
            }
        }
        throw new IllegalStateException("no room " + name);
    }

    /** A miniboss: remember where it stood, for the Dungeon Sim's Real Mob Looks (once a room, retried until the room's rotation is known). */
    private static void recordLook(Minecraft client, DungeonLayout layout, Mob m, Entity e) {
        if (m.looked || !(e instanceof net.minecraft.world.entity.player.Player p)) {
            return;
        }
        RouteCoords.Frame f = minibossFrame(layout, m.room);
        if (f != null) {
            m.looked = true;
            com.killer560.hub.dungeon.SimHooks.recordMiniboss(f.roomName(), f, p, client.level.players());
        }
    }

    /** The star name tag over a mob (the stand Mob ESP resolves it from), or null. */
    private static Entity tagOf(Minecraft client, Entity mob) {
        for (ArmorStand s : client.level.getEntitiesOfClass(ArmorStand.class, mob.getBoundingBox().inflate(0.6, 3.5, 0.6))) {
            if (s.hasCustomName() && s.getName().getString().contains("✯")) {
                return s;
            }
        }
        return null;
    }

    private static String type(DungeonLayout layout, int room) {
        RoomEntry e = layout.entry(room);
        return e == null || e.type == null ? "" : e.type;
    }

    static boolean isMobRoom(DungeonLayout layout, int room) {
        String t = type(layout, room).toUpperCase(Locale.ROOT);
        return t.equals("NORMAL") || t.equals("RARE") || t.equals("CHAMPION");
    }

    /**
     * The rush path: the rooms on the way from the Entrance to each wither door and the blood door (a side room merely
     * walked into is not on it), each entered by its Entrance-side door. Legit reads the doors the hotbar map shows;
     * {@code scanned} (Whole Rush Path, cheat build) the scanned dungeon's. Returns room -> its entrance-side door (x, z).
     */
    static Map<Integer, double[]> rushPath(DungeonLayout layout, boolean scanned) {
        long answers = HeldMap.answersVersion();
        if (pathCache == null || layout != pathLayout || scanned != pathScanned || answers != pathAnswers) {
            pathCache = computeRushPath(layout, scanned);
            ON_PATH.addAll(pathCache.keySet());
            pathLayout = layout;
            pathScanned = scanned;
            pathAnswers = answers;
            pathComputes++;
        }
        return pathCache;
    }

    /*
     * Rush path cache: the path is a pure function of the layout snapshot, the doors and rooms the hotbar map shows
     * (HeldMap.answersVersion), the rooms and the scanned flag; the cache keys on exactly those, compared field by field
     * with no allocation. nextRoom, the blood door chat and other settings only choose which rooms show (shownRooms).
     * The returned map is shared: read only.
     */
    private static Map<Integer, double[]> pathCache;
    private static DungeonLayout pathLayout;
    private static boolean pathScanned;
    private static long pathAnswers;
    /** Test counter: how many times the path was actually rebuilt. */
    static int pathComputes;

    static Map<Integer, double[]> computeRushPath(DungeonLayout layout, boolean scanned) {
        int n = layout.roomCount();
        List<List<int[]>> links = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            links.add(new ArrayList<>());
        }
        Set<Integer> ends = new HashSet<>(ON_PATH);
        EXITS.clear();
        int entrance = -1;
        for (int r = 0; r < n; r++) {
            String t = type(layout, r);
            if ("ENTRANCE".equalsIgnoreCase(t) || "Entrance".equalsIgnoreCase(layout.name(r))) {
                entrance = r;
            }
            if ("BLOOD".equalsIgnoreCase(t) && (scanned || shownOnMap(layout, r))) {
                ends.add(r);
            }
        }
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (!HeldMap.isDoorCell(idx)) {
                continue;
            }
            int type = scanned ? layout.doorType(idx) : (HeldMap.available() ? HeldMap.doorType(idx) : DungeonLayout.DOOR_NONE);
            if (type == DungeonLayout.DOOR_NONE) {
                continue;
            }
            int[] s = HeldMap.sides(idx);
            if (s[0] < 0 || s[1] < 0 || s[0] >= DungeonLayout.GRID * DungeonLayout.GRID
                    || s[1] >= DungeonLayout.GRID * DungeonLayout.GRID) {
                continue;
            }
            int a = layout.roomOfCell(s[0]);
            int b = layout.roomOfCell(s[1]);
            if (a == b) {
                continue;
            }
            if (a >= 0 && b >= 0) {
                links.get(a).add(new int[]{b, idx});
                links.get(b).add(new int[]{a, idx});
            }
            if (type == DungeonLayout.DOOR_WITHER || type == DungeonLayout.DOOR_BLOOD) {
                Vec3 w = DungeonLayout.doorCentre(idx);
                for (int r : new int[]{a, b}) {
                    if (r >= 0) { // the room behind the door is often not known yet
                        ends.add(r);
                        EXITS.put(r, new double[]{w.x, w.z});
                    }
                }
            }
        }
        Map<Integer, double[]> out = new HashMap<>();
        if (entrance < 0) {
            return out;
        }
        int[] parent = new int[n];
        int[] via = new int[n];
        java.util.Arrays.fill(parent, -2);
        parent[entrance] = -1;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(entrance);
        while (!q.isEmpty()) {
            int r = q.poll();
            for (int[] l : links.get(r)) {
                if (parent[l[0]] == -2) {
                    parent[l[0]] = r;
                    via[l[0]] = l[1];
                    q.add(l[0]);
                }
            }
        }
        out.put(entrance, null);
        for (int end : ends) {
            int r = end;
            while (r >= 0 && r < n && parent[r] >= 0 && !out.containsKey(r)) {
                Vec3 d = DungeonLayout.doorCentre(via[r]);
                out.put(r, new double[]{d.x, d.z});
                r = parent[r];
            }
        }
        return out;
    }

    private static boolean shownOnMap(DungeonLayout layout, int room) {
        int[] tiles = layout.tiles(room);
        if (tiles == null) {
            return false;
        }
        for (int t : tiles) {
            if (HeldMap.roomShown(t)) {
                return true;
            }
        }
        return false;
    }

    /** The rooms whose boxes show now. */
    private static List<Integer> shownRooms(DungeonLayout layout, BloodRushConfig cfg, Map<Integer, double[]> path) {
        List<Integer> out = new ArrayList<>();
        int cur = layout.currentRoom();
        List<Integer> want = new ArrayList<>();
        if (cfg.isWholePath()) {
            want.addAll(path.keySet());
        }
        want.add(cur);
        if (nextRoom >= 0) {
            want.add(nextRoom);
        }
        for (int r : want) {
            if (r < 0 || out.contains(r) || !isMobRoom(layout, r)
                    || com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, r)) {
                continue;
            }
            if (cfg.isAllRooms() || path.containsKey(r)) {
                out.add(r);
            }
        }
        if (path.size() != statusPath || out.size() != statusShown || !status.startsWith("rush ")) {
            statusPath = path.size();
            statusShown = out.size();
            status = "rush " + statusPath + " room(s), showing " + statusShown;
        }
        return out;
    }

    /** The current room is cleared on the map and the shown wither door to its next path room (the room whose way back is this door) is open. */
    private static boolean roomDone(DungeonLayout layout, Map<Integer, double[]> path) {
        int cur = layout.currentRoom();
        if (!com.killer560.hub.autoclear.AutoClearTargets.isClearedOnMap(layout, cur)) {
            return false;
        }
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (!HeldMap.isDoorCell(idx) || layout.doorType(idx) != DungeonLayout.DOOR_WITHER || layout.isLocked(idx)) {
                continue;
            }
            int[] s = HeldMap.sides(idx);
            int a = layout.roomOfCell(s[0]);
            int b = layout.roomOfCell(s[1]);
            int o = a == cur ? b : b == cur ? a : -1;
            double[] back = o < 0 ? null : path.get(o);
            Vec3 w = DungeonLayout.doorCentre(idx);
            if (back != null && back[0] == w.x && back[1] == w.z) {
                return true;
            }
        }
        return false;
    }

    private static List<Spot> legitOnly(DungeonLayout layout, BloodRushConfig cfg, List<Spot> all) {
        if (!cfg.isWholePath()) return all;
        String here = layout.name(layout.currentRoom());
        String next = nextRoom >= 0 ? layout.name(nextRoom) : null;
        return all.stream().filter(s -> s.room().equals(here) || s.room().equals(next)).toList();
    }

    private static List<Spot> build(Minecraft client, DungeonLayout layout, BloodRushConfig cfg) {
        List<Spot> out = new ArrayList<>();
        Vec3 me = client.player.position();
        Map<Integer, double[]> path = rushPath(layout, cfg.isWholePath());
        inRushRoom = path.containsKey(layout.currentRoom());
        roomDone = inRushRoom && roomDone(layout, path);
        Map<Integer, double[]> doors = new HashMap<>();
        for (int room : shownRooms(layout, cfg, path)) {
            String name = layout.name(room);
            List<Box> boxes = boxes(layout, room, name);
            if (boxes.isEmpty()) {
                continue;
            }
            double[] door = WALKED_IN.get(room);
            if (door == null) {
                door = path.get(room);
            }
            if (door == null) {
                door = new double[]{me.x, me.z};
            }
            doors.put(room, door);
            boolean late = late(room);
            Integer playing = BloodRushRoles.playing(cfg, late);
            BloodRushData.Plan plan = BloodRushData.isShared(name) || BloodRushData.isMini(name)
                    ? planOf(layout, room, name, boxes.size(), door, cfg, late) : null;
            BloodRushData.Look[] looks = looks(boxes.size(), plan, playing);
            List<int[]> mine = new ArrayList<>(); // {order, box index}
            for (int i = 0; i < looks.length; i++) {
                if (looks[i] != null && looks[i].kind() == BloodRushData.Kind.MINE) {
                    mine.add(new int[]{looks[i].n(), i});
                }
            }
            mine.sort(java.util.Comparator.comparingInt(a -> a[0]));
            int role = playing == null ? 0 : playing;
            boolean ownDone = true;
            boolean nextGiven = false;
            for (int[] m : mine) {
                Box b = boxes.get(m[1]);
                ownDone &= b.done();
                if (b.done()) {
                    continue;
                }
                boolean next = !nextGiven;
                nextGiven = true;
                int argb = b.mobs.isEmpty() ? cfg.getUnseenColor() : cfg.getMineColor();
                out.add(spot(name, b, argb, label(Integer.toString(m[0]), b), next, Look.MINE, m[0], role));
            }
            for (int i = 0; i < looks.length; i++) {
                Box b = boxes.get(i);
                BloodRushData.Look l = looks[i];
                if (b.done() || (l != null && l.kind() == BloodRushData.Kind.MINE)) {
                    continue;
                }
                if (l == null || l.kind() == BloodRushData.Kind.NONE) {
                    out.add(spot(name, b, cfg.getOthersColor(), label(Integer.toString(i + 1), b), false, Look.PLAIN, 0, 0));
                } else if (l.kind() == BloodRushData.Kind.STACK) {
                    out.add(spot(name, b, com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00), label("stack", b), false, Look.HELP, 0, role));
                } else {
                    boolean help = ownDone && playing != null && !mine.isEmpty();
                    if (!help && !cfg.isShowOthers()) {
                        continue;
                    }
                    String who = l.n() > 0 ? BloodRushRoles.holder(l.n()) : null;
                    String text = (help ? "help " : "") + "R" + (l.n() > 0 ? Integer.toString(l.n()) : "?") + (who != null ? " " + who : "");
                    out.add(spot(name, b, help ? com.killer560.hub.gui.ThemeAccent.light(0xFFFFAA00) : cfg.getOthersColor(), label(text, b),
                            false, help ? Look.HELP : Look.THEIRS, 0, l.n()));
                }
            }
        }
        LAST_DOORS = doors;
        return out.equals(CACHED) ? CACHED : List.copyOf(out);
    }

    /** What each box (by number, 1 up) is to him in {@code plan}; null entries are plain boxes (no plan: roles off, he left the
     *  rush, or the table has none for this door and team size). */
    static BloodRushData.Look[] looks(int count, BloodRushData.Plan plan, Integer playing) {
        BloodRushData.Look[] out = new BloodRushData.Look[count];
        for (int i = 0; plan != null && i < count; i++) {
            out[i] = BloodRushData.look(plan, i + 1, playing);
        }
        return out;
    }

    /** The shared plan for a room whose boxes come from the table, or null (see {@link #looks}). */
    private static BloodRushData.Plan planOf(DungeonLayout layout, int room, String name, int boxCount, double[] door,
                                            BloodRushConfig cfg, boolean late) {
        if (BloodRushRoles.count(cfg) == 0 || !(BloodRushRoles.onDoor(cfg) || BloodRushRoles.mine(cfg) != null)
                || BloodRushRoles.youDropped(cfg, late)) {
            return null;
        }
        int n = BloodRushRoles.planCount(cfg, late);
        if (BloodRushData.isMini(name)) { // a miniboss room: every role kills every box
            int[][] roles = new int[Math.max(1, n)][boxCount];
            for (int[] r : roles) {
                for (int i = 0; i < boxCount; i++) {
                    r[i] = i + 1;
                }
            }
            return new BloodRushData.Plan(roles, new int[roles.length][0]);
        }
        int[] cr = layout.clayRotation(room);
        if (cr == null) {
            return null;
        }
        RouteCoords.Frame f = new RouteCoords.Frame(name, cr[0], cr[1], cr[2]);
        BlockPos rel = RouteCoords.toRelativeBlock(f, new BlockPos((int) Math.floor(door[0]), 0, (int) Math.floor(door[1])));
        double[] w = EXITS.get(room);
        BlockPos wr = w == null ? null : RouteCoords.toRelativeBlock(f, new BlockPos((int) Math.floor(w[0]), 0, (int) Math.floor(w[1])));
        return BloodRushData.plan(name, rel.getX(), rel.getZ(), wr == null ? null : new int[]{wr.getX(), wr.getZ()}, n,
                BloodRushRoles.master(), BloodRushRoles.doorerKills(cfg, late));
    }

    private static String label(String text, Box b) {
        return b.alive > 1 ? text + " x" + b.alive : text;
    }

    private static Spot spot(String room, Box b, int argb, String label, boolean next, Look look, int order, int role) {
        return new Spot(room, b.box, argb, label, next, look, order, role, b.mobs.size(), b.alive, b.mobs.isEmpty());
    }

    /**
     * The room's boxes in table order ({@link BloodRushData#boxes}: the shared table's, else the jar's fallback; none for a room in
     * neither), each claiming the mobs whose body overlapped it most where first seen, else the nearest within {@link #CLAIM_REACH}.
     * A mob no box claims gets none.
     */
    private static List<Box> boxes(DungeonLayout layout, int room, String name) {
        List<Box> out = new ArrayList<>();
        int[] cr = layout.clayRotation(room);
        if (cr == null || name == null) {
            return out;
        }
        for (AABB a : worldBoxes(name, cr)) {
            Box bx = new Box();
            bx.box = a;
            out.add(bx);
        }
        for (Mob m : MOBS.values()) {
            if (m.room != room) {
                continue;
            }
            Box claim = null;
            double most = 0;
            for (Box b : out) {
                double o = overlap(m.body, b.box);
                if (o > most) {
                    most = o;
                    claim = b;
                }
            }
            if (claim == null) {
                double best = CLAIM_REACH * CLAIM_REACH;
                for (Box b : out) {
                    double g = gap(m.body, b.box);
                    if (g <= best) {
                        best = g;
                        claim = b;
                    }
                }
            }
            if (claim != null) {
                claim.mobs.add(m.id);
                if (!m.dead) {
                    claim.alive++;
                }
            }
        }
        return out;
    }

    /** The room's boxes in the world, cached until its frame or its table entry changes. */
    private static List<AABB> worldBoxes(String name, int[] cr) {
        Cached c = SHARED.get(name);
        int[][] src = BloodRushData.boxes(name);
        if (c != null && c.x == cr[0] && c.z == cr[1] && c.rot == cr[2] && c.src == src) {
            return c.boxes;
        }
        List<AABB> boxes = BloodRushData.worldBoxes(name, new RouteCoords.Frame(name, cr[0], cr[1], cr[2]));
        SHARED.put(name, new Cached(cr[0], cr[1], cr[2], src, boxes));
        return boxes;
    }

    private static double overlap(AABB a, AABB b) {
        double x = Math.min(a.maxX, b.maxX) - Math.max(a.minX, b.minX);
        double y = Math.min(a.maxY, b.maxY) - Math.max(a.minY, b.minY);
        double z = Math.min(a.maxZ, b.maxZ) - Math.max(a.minZ, b.minZ);
        return x > 0 && y > 0 && z > 0 ? x * y * z : 0;
    }

    private static double gap(AABB a, AABB b) {
        double x = Math.max(0, Math.max(a.minX, b.minX) - Math.min(a.maxX, b.maxX));
        double y = Math.max(0, Math.max(a.minY, b.minY) - Math.min(a.maxY, b.maxY));
        double z = Math.max(0, Math.max(a.minZ, b.minZ) - Math.min(a.maxZ, b.maxZ));
        return x * x + y * y + z * z;
    }

    private static void render(LevelRenderContext context) {
        long a = meterForTest ? meterNow() : 0;
        renderBody(context, CACHED, BloodRushConfig.getInstance().isThroughWalls());
        if (meterForTest) {
            meteredForTest += meterNow() - a;
        }
    }

    private static void renderBody(LevelRenderContext context, List<Spot> spots, boolean walls) {
        if (spots.isEmpty()) {
            return;
        }
        BloodRushConfig cfg = BloodRushConfig.getInstance();
        int n = spots.size();
        float base = cfg.isFilled() ? cfg.getFillOpacity() / 100f : 0f;
        // Two slots: Stream Safe draws the shown list and the legit one each frame.
        int slot = walls ? 0 : 1;
        Drawn d = DRAWN[slot];
        if (d == null || spots != d.spots() || base != d.base()) {
            // New arrays, never refilled ones: the frame graph runs the submitted geometry later in the frame.
            AABB[] boxes = new AABB[n];
            float[] line = new float[n * 4];
            float[] fill = new float[n * 4];
            net.minecraft.util.FormattedCharSequence[] text = new net.minecraft.util.FormattedCharSequence[n];
            for (int i = 0; i < n; i++) {
                Spot s = spots.get(i);
                boxes[i] = s.box();
                float[] c = WorldRenderUtils.argbToFloats(s.argb());
                System.arraycopy(c, 0, line, i * 4, 3);
                line[i * 4 + 3] = 1f;
                System.arraycopy(c, 0, fill, i * 4, 3);
                fill[i * 4 + 3] = base <= 0f ? 0f : s.next() ? Math.min(1f, Math.max(base * 2f, base + 0.15f)) : base;
                text[i] = net.minecraft.util.FormattedCharSequence.forward(s.label(), net.minecraft.network.chat.Style.EMPTY);
            }
            d = DRAWN[slot] = new Drawn(spots, base, boxes, line, fill, text);
        }
        if (base > 0f) {
            WorldRenderUtils.renderFilledBoxes(context, d.boxes(), d.fill(), n, 1f, walls);
        }
        if (cfg.getBoxStyle().outline()) {
            WorldRenderUtils.renderOutlineBoxes(context, d.boxes(), d.line(), n, cfg.getOutlineWidth(), walls);
        }
        drawLabels(context, spots, d.text(), walls);
    }

    /** The arrays one spot list draws with. */
    private record Drawn(List<Spot> spots, float base, AABB[] boxes, float[] line, float[] fill,
                         net.minecraft.util.FormattedCharSequence[] text) {
    }

    private static final Drawn[] DRAWN = new Drawn[2];

    private static void drawLabels(LevelRenderContext context, List<Spot> spots,
                                   net.minecraft.util.FormattedCharSequence[] seqs, boolean walls) {
        PoseStack poseStack = context.poseStack();
        if (poseStack == null) {
            return;
        }
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        Vec3 cam = McRender.cameraPos(context);
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            if (s.label().isEmpty()) {
                continue;
            }
            AABB b = s.box();
            double x = (b.minX + b.maxX) / 2 - cam.x;
            double y = b.maxY + 0.6 - cam.y;
            double z = (b.minZ + b.maxZ) / 2 - cam.z;
            double dist = Math.sqrt(x * x + y * y + z * z);
            float sc = 0.025f * (float) Math.min(6.0, Math.max(1.0, dist / 10.0));
            poseStack.pushPose();
            try {
                poseStack.translate(x, y, z);
                McRender.rotate(poseStack, McRender.cameraRotation(context));
                poseStack.scale(sc, -sc, sc);
                McRender.drawText(context, font, seqs[i], -McRender.textWidth(font, s.label()) / 2f,
                        -font.lineHeight / 2f, 0xFF000000 | s.argb(), false, poseStack,
                        walls ? net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH
                                : net.minecraft.client.gui.Font.DisplayMode.NORMAL,
                        0x40000000, 0xF000F0);
            } finally {
                poseStack.popPose();
            }
        }
    }

    /** Each box drawn now: "room|order|look|x0,y0,z0,x1,y1,z1|mobs|alive|unseen|next|label|role". */
    public static List<String> spotsForTest() {
        List<String> out = new ArrayList<>();
        for (Spot s : CACHED) {
            AABB b = s.box();
            out.add(String.format(Locale.ROOT, "%s|%d|%s|%.2f,%.2f,%.2f,%.2f,%.2f,%.2f|%d|%d|%b|%b|%s|%d", s.room(), s.order(),
                    s.look(), b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, s.mobs(), s.alive(), s.unseen(),
                    s.next(), s.label(), s.role()));
        }
        return out;
    }

    /** The door each shown room's split went by, "room|x,z". */
    public static List<String> doorsForTest() {
        DungeonLayout layout = DungeonLayout.current();
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, double[]> e : LAST_DOORS.entrySet()) {
            out.add(String.format(Locale.ROOT, "%s|%.2f,%.2f", layout.name(e.getKey()), e.getValue()[0], e.getValue()[1]));
        }
        return out;
    }

    /** Test hook: each tracked mob of a room as "id dead=.. entity=null|alive|removed first=x,y,z". */
    public static List<String> mobsForTest(int room) {
        List<String> out = new ArrayList<>();
        for (Mob m : MOBS.values()) {
            if (m.room == room) {
                out.add(m.id + " dead=" + m.dead + " entity=" + (m.entity == null ? "null" : m.entity.isRemoved() ? "removed" : "alive")
                        + " first=" + m.first.x + "," + m.first.y + "," + m.first.z);
            }
        }
        return out;
    }

    /** "status; blood door open: x; Mort: y; mobs tracked: n". */
    public static String statusForTest() {
        return status + "; inRush=" + inRushRoom + "; bloodOpened=" + bloodOpened + "; mort=" + mortSeen + "; mobs=" + MOBS.size() + "; next="
                + nextRoom + "; roles " + BloodRushRoles.stateForTest();
    }

    /** The rush path rooms the hotbar map gives now, by name. */
    public static List<String> mapRushRoomsForTest() {
        DungeonLayout layout = DungeonLayout.current();
        List<String> out = new ArrayList<>();
        for (int r : rushPath(layout, false).keySet()) {
            out.add(layout.name(r));
        }
        return out;
    }

    /** Rush path (room name -> entrance-side door "x,z") as the cache gives it, or recomputed from scratch when {@code fresh}. */
    public static java.util.TreeMap<String, String> pathForTest(boolean fresh) {
        DungeonLayout layout = DungeonLayout.current();
        java.util.TreeMap<String, String> out = new java.util.TreeMap<>();
        for (Map.Entry<Integer, double[]> e : (fresh ? computeRushPath(layout, false) : rushPath(layout, false)).entrySet()) {
            double[] d = e.getValue();
            out.put(layout.name(e.getKey()), d == null ? "-" : d[0] + "," + d[1]);
        }
        return out;
    }

    /** Bytes this thread allocates over {@code calls} path lookups: rebuilt every time ({@code fresh}, the pre-cache cost) or cached. */
    public static long pathAllocForTest(boolean fresh, int calls) {
        DungeonLayout layout = DungeonLayout.current();
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().threadId();
        rushPath(layout, false);
        long before = mx.getThreadAllocatedBytes(id);
        for (int i = 0; i < calls; i++) {
            if (fresh) {
                computeRushPath(layout, false);
            } else {
                rushPath(layout, false);
            }
        }
        return mx.getThreadAllocatedBytes(id) - before;
    }

    /** Test hook: count the bytes the helper's own tick and render allocate on the client thread (never on in play). */
    private static boolean meterForTest;
    private static long meteredForTest;

    private static com.sun.management.ThreadMXBean meterBean;

    private static long meterNow() {
        return meterBean.getCurrentThreadAllocatedBytes(); // getThreadMXBean() itself allocates, so it is asked once
    }

    /** Turns the allocation meter on or off (client thread) and returns the bytes counted since the last call, then zeroes it. */
    public static long allocMeterForTest(boolean on) {
        long b = meteredForTest;
        meteredForTest = 0;
        if (meterBean == null) {
            meterBean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        }
        meterForTest = on;
        return b;
    }

    /** How many times the rush path was rebuilt since the jar loaded. */
    public static int pathComputesForTest() {
        return pathComputes;
    }

    /** The shared table's plan as "role1;role2|stack1;stack2" (box numbers comma separated), or "none". */
    public static String planForTest(String room, int dx, int dz, int wx, int wz, int n, boolean master, boolean doorer) {
        BloodRushData.Plan p = BloodRushData.plan(room, dx, dz, wx == Integer.MIN_VALUE ? null : new int[]{wx, wz}, n, master, doorer);
        if (p == null) {
            return "none";
        }
        java.util.function.Function<int[][], String> f = a -> java.util.Arrays.stream(a)
                .map(r -> java.util.Arrays.stream(r).mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(",")))
                .collect(java.util.stream.Collectors.joining(";"));
        return f.apply(p.roles()) + "|" + f.apply(p.stacks());
    }

    /** The table's boxes of a room as "x1,y1,z1,x2,y2,z2;..." in table order, or "none" when it has none. */
    public static String tableBoxesForTest(String room) {
        int[][] b = BloodRushData.boxes(room);
        return b == null ? "none" : java.util.Arrays.stream(b).map(r -> java.util.Arrays.stream(r)
                .mapToObj(Integer::toString).collect(java.util.stream.Collectors.joining(","))).collect(java.util.stream.Collectors.joining(";"));
    }

    /** What each box of a table room is to him under the party's claims now, entered at room-relative (dx, dz):
     *  "mine=1,2;r1=3;none=4" (box numbers 1 up), or "none" without a plan. */
    public static String claimSplitForTest(String room, int dx, int dz) {
        BloodRushConfig cfg = BloodRushConfig.getInstance();
        int[][] table = BloodRushData.boxes(room);
        BloodRushData.Plan plan = table == null ? null : BloodRushData.plan(room, dx, dz, null,
                BloodRushRoles.planCount(cfg, false), BloodRushRoles.master(), false);
        if (plan == null) {
            return "none";
        }
        Integer playing = BloodRushRoles.playing(cfg, false);
        java.util.TreeMap<String, List<Integer>> by = new java.util.TreeMap<>();
        for (int i = 1; i <= table.length; i++) {
            BloodRushData.Look l = BloodRushData.look(plan, i, playing);
            String k = switch (l.kind()) {
                case MINE -> "mine";
                case STACK -> "stack";
                case THEIRS -> "r" + l.n();
                case NONE -> "none";
            };
            by.computeIfAbsent(k, x -> new java.util.ArrayList<>()).add(i);
        }
        return by.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue().stream().map(Object::toString)
                .collect(java.util.stream.Collectors.joining(","))).collect(java.util.stream.Collectors.joining(";"));
    }

    /** Table room names, comma separated. */
    public static String tableRoomsForTest() {
        return String.join(",", new java.util.TreeSet<>(BloodRushData.rooms()));
    }

    /** Forgets this world's mobs, doors and the blood door, as a new world would. */
    public static void resetForTest() {
        resetWorld();
    }
}
