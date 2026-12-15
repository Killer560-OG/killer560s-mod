package com.killer560.hub.witherdoors;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Wither Doors highlight. Wither and Blood doors are told apart by their anchor block ({@link WitherDoorScanner.DoorType}).
 * Key state comes from the key chat lines (any party member's key counts). "Show All Doors" (which also draws through
 * walls) is gated on {@link BuildVariant#CHEAT_FEATURES_ENABLED}. The highlight list is rebuilt on the client tick at
 * most every {@link #CACHE_TTL_MS}; the frame path only walks the cached list, and everything short-circuits while the
 * feature is off.
 */
public final class WitherDoorsFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Wither Doors", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);


    /** One ready-to-draw box. {@code fr/fg/fb} is the fill color: the outline's own unless a custom Fill Color is set. */
    record DoorBox(AABB box, float r, float g, float b, float fr, float fg, float fb) {
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-witherdoors");

    private static boolean witherKeyHeld = false;
    private static volatile String lastPick = "none";
    private static volatile int keyDoorIdx = -1;

    /** Testkit: the door cell the key color goes to, and whether the map path ("path") or distance picked it. */
    public static int keyDoorIdx() { return keyDoorIdx; }

    public static String lastPick() { return lastPick; }
    private static boolean bloodKeyHeld = false;
    private static Object lastLevel = null;
    /** A sim floor rebuilt in the same world is a new floor: its door cells must be scanned again. */
    private static int lastGeneration = Integer.MIN_VALUE;

    /** A waypoint label over a door the held map shows. */
    record DoorLabel(Vec3 pos, String text, int argb) {
    }

    /** The per-tick snapshot the render path walks. Never rebuilt from inside a frame. */
    private static final List<DoorBox> CACHED = new ArrayList<>();
    private static final List<DoorLabel> LABELS = new ArrayList<>();
    /** Stream Safe with Show All Doors: the held map's doors, which the legit build would show, stay in the frame. */
    private static final List<DoorBox> LEGIT = new ArrayList<>();
    private static final List<DoorLabel> LEGIT_LABELS = new ArrayList<>();
    private static long cacheStampMs = 0L;
    /** Matches the scanner's 10-tick (~500ms) rescan cadence. */
    private static final long CACHE_TTL_MS = 500L;
    private static int lastRoom = -1;

    /** Half-width of the highlighted opening and half-thickness of the wall (an approximation). A door is 3 blocks thick
     *  around its anchor block, so {@code HALF_THIN} reaches one block past the anchor each way. */
    private static final double HALF_OPEN = 1.5;
    private static final double HALF_THIN = 1.55;
    private static final double DOOR_Y_MIN = 69.0;
    private static final double DOOR_Y_MAX = 73.0;


    private WitherDoorsFeature() {
    }

    public static void register() {
        // The through-walls pipelines must exist before the level renderer precompiles the list.
        WitherDoorsRenderer.init();
        com.killer560.hub.util.WorldRenderUtils.initThroughWalls();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("WitherDoorsFeature.tick", WitherDoorsFeature::tick));
        // Through ChatObserver, which catches a throw per listener: a raw GAME listener that throws drops the connection.
        com.killer560.hub.util.ChatObserver.subscribe(message -> onChat(com.killer560.hub.util.ChatObserver.strip(message)));
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> SAFE.draw(context, WitherDoorsConfig.getInstance().isShowAllDoors(),
                WitherDoorsFeature::onWorldRender, WitherDoorsFeature::renderLegit));
        LOGGER.debug("[WitherDoors] Registered (cheatBuild={})", BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    /** Whether the party has a Wither Key (Hypixel's pickup lines, until a wither door is opened). Read by Auto Clear. */
    public static boolean isWitherKeyHeld() { return witherKeyHeld; }

    /** Forces the next client tick to rebuild the highlight snapshot (config change, world change). */
    public static void invalidateCache() { cacheStampMs = 0L; }

    // DungeonKeys' patterns: a ranked player's line is "[MVP+] Name has obtained Wither Key!".
    private static final java.util.regex.Pattern KEY_OBTAINED_WITHER = com.killer560.hub.doorkeys.DungeonKeys.WITHER_OBTAINED;
    private static final java.util.regex.Pattern WITHER_KEY_PICKED_UP = com.killer560.hub.doorkeys.DungeonKeys.WITHER_PICKED_UP;
    private static final java.util.regex.Pattern KEY_OBTAINED_BLOOD = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_OBTAINED;
    private static final java.util.regex.Pattern BLOOD_KEY_PICKED_UP = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_PICKED_UP;
    private static final java.util.regex.Pattern WITHER_DOOR_OPENED = com.killer560.hub.doorkeys.DungeonKeys.WITHER_DOOR_OPENED;
    private static final java.util.regex.Pattern BLOOD_DOOR_OPENED = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_DOOR_OPENED;

    private static void onChat(String raw) {
        String msg = com.killer560.hub.util.ChatObserver.stripCodes(raw);
        if (msg == null) return;
        msg = msg.trim();
        if (msg.startsWith("[NPC] Mort: ") && MORT_START.matcher(msg).matches()) {
            mortLevel = Minecraft.getInstance().level;
            invalidateCache();
            return;
        }
        if (!com.killer560.hub.doorkeys.DungeonKeys.mayBeKeyOrDoorLine(msg)) {
            return;
        }
        // Anchored patterns, so a player typing a key line cannot recolor a door.
        if (KEY_OBTAINED_WITHER.matcher(msg).matches() || WITHER_KEY_PICKED_UP.matcher(msg).matches()
                || msg.startsWith("RIGHT CLICK on a WITHER door")) {
            if (!witherKeyHeld) {
                witherKeyHeld = true;
                invalidateCache();
            }
        } else if (KEY_OBTAINED_BLOOD.matcher(msg).matches() || BLOOD_KEY_PICKED_UP.matcher(msg).matches()
                || msg.startsWith("RIGHT CLICK on the BLOOD DOOR")) {
            if (!bloodKeyHeld) {
                bloodKeyHeld = true;
                invalidateCache();
            }
        } else if (WITHER_DOOR_OPENED.matcher(msg).matches()) {
            witherKeyHeld = false;
            invalidateCache();
        } else if (BLOOD_DOOR_OPENED.matcher(msg).matches()) {
            bloodKeyHeld = false;
            invalidateCache();
        }
    }

    private static void tick(Minecraft client) {
        int generation = com.killer560.hub.dungeon.DungeonModel.resetGeneration();
        if (client.level != lastLevel || generation != lastGeneration) {
            lastLevel = client.level;
            lastGeneration = generation;
            WitherDoorScanner.reset();
            MapDoors.reset();
            witherKeyHeld = false;
            bloodKeyHeld = false;
            invalidateCache();
        }
        WitherDoorsConfig cfg = WitherDoorsConfig.getInstance();
        String gate = gate(client, cfg);
        if (gate != null) {
            CACHED.clear();
            LABELS.clear();
            cacheStampMs = 0L;
            if (FairyDoor.door() >= 0) {
                FairyDoor.off();
            }
            return;
        }
        if (!cfg.isShowAllDoors()) {
            // Only the held map's doors, and nothing before the run has started (Mort's countdown).
            if (FairyDoor.door() >= 0) {
                FairyDoor.off();
            }
            if (!runStarted()) {
                CACHED.clear();
                LABELS.clear();
                cacheStampMs = 0L;
                setStatus("waiting for the run to start");
                return;
            }
        } else {
            WitherDoorScanner.tick(client);
            // Every tick, not on the cache's 500 ms, so it clears on the step in.
            if (cfg.isFairyDoor()) {
                FairyDoor.tick(client);
            }
        }
        // His own room, from his position (never the map): a step into another room switches the doors at once.
        int room = com.killer560.hub.livemap.DungeonLayout.current().currentRoom();
        if (room != lastRoom) {
            lastRoom = room;
            invalidateCache();
        }
        long now = System.currentTimeMillis();
        if (cacheStampMs != 0L && now - cacheStampMs < CACHE_TTL_MS) return;
        cacheStampMs = now;
        rebuild(client, cfg);
    }

    /** @return null while Wither Doors may render, else the reason. */
    private static String gate(Minecraft client, WitherDoorsConfig cfg) {
        if (!cfg.isEnabled()) return "disabled";
        if (client.level == null || client.player == null) return "no-player";
        // Or the dungeon sim, a singleplayer world with no server address.
        if (!CheatUtils.isOnDungeonServer(client) && !com.killer560.hub.dungeon.SimHooks.isActive()) {
            return "not on hypixel/p3sim/sim";
        }
        if (!DungeonState.isInDungeon()) return "not in dungeon";
        if (DungeonState.isBossPhaseActive()) return "in boss";
        return null;
    }

    private static void rebuild(Minecraft client, WitherDoorsConfig cfg) {
        CACHED.clear();
        LABELS.clear();
        if (!cfg.isShowAllDoors()) {
            rebuildFromMap(client, cfg);
            return;
        }
        LEGIT.clear();
        LEGIT_LABELS.clear();
        if (SAFE.on() && runStarted()) {
            rebuildFromMap(client, cfg);
            LEGIT.addAll(CACHED);
            LEGIT_LABELS.addAll(LABELS);
            CACHED.clear();
            LABELS.clear();
        }
        setStatus("show all doors");
        addFairyDoor(client, cfg);
        List<WitherDoorScanner.Door> locked = WitherDoorScanner.lockedDoors(client);
        if (locked.isEmpty()) return;
        Vec3 eye = client.player.getEyePosition();
        WitherDoorScanner.Door nearestWither = null;
        WitherDoorScanner.Door bloodDoor = null;
        double nearestDistSq = Double.MAX_VALUE;
        for (WitherDoorScanner.Door door : locked) {
            if (door.type() == WitherDoorScanner.DoorType.WITHER) {
                double distSq = eye.distanceToSqr(center(door));
                if (distSq < nearestDistSq) {
                    nearestDistSq = distSq;
                    nearestWither = door;
                }
            } else if (door.type() == WitherDoorScanner.DoorType.BLOOD) {
                bloodDoor = door; // exactly one Blood door per dungeon
            }
        }

        // The door to open, not the nearest (see rebuildFromMap).
        try {
            com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
            int next = layout == null ? -1 : com.killer560.hub.livemap.autoclear.BloodRush.nextDoor(layout);
            for (WitherDoorScanner.Door door : locked) {
                if (door.type() == WitherDoorScanner.DoorType.WITHER && door.idx() == next) {
                    nearestWither = door;
                    nearestDistSq = eye.distanceToSqr(center(door));
                }
            }
        } catch (RuntimeException ignored) {
            // the nearest by distance stays
        }
        boolean showAll = cfg.isShowAllDoors();

        // The Fairy door, when it is a shut wither door, is drawn here in the Fairy Door color (FairyDoor.shutDoor).
        int fairyShut = cfg.isFairyDoor() ? FairyDoor.shutDoor() : -1;
        if (nearestWither != null) {
            int color = nearestWither.idx() == fairyShut ? cfg.getFairyDoorColor()
                    : witherKeyHeld ? cfg.getWitherReadyColor() : cfg.getWitherLockedColor();
            addBox(nearestWither, color);
        }
        if (!showAll) return;
        for (WitherDoorScanner.Door door : locked) {
            if (door.type() == WitherDoorScanner.DoorType.WITHER && door != nearestWither) {
                addBox(door, door.idx() == fairyShut ? cfg.getFairyDoorColor() : cfg.getWitherLockedColor());
            }
        }
        if (bloodDoor != null) {
            int color = bloodKeyHeld ? cfg.getBloodReadyColor() : cfg.getBloodLockedColor();
            addBox(bloodDoor, color);
        }
    }

    /**
     * Without Show All Doors, both builds: the doors the held map shows ({@link MapDoors}) - every wither door, the
     * nearest in the key color once a Wither Key is held, the Blood door, and the Fairy door once known. Depth-tested
     * boxes, each with a waypoint label that reads through walls.
     */
    private static void rebuildFromMap(Minecraft client, WitherDoorsConfig cfg) {
        List<MapDoors.Door> doors = MapDoors.doors(client);
        setStatus(MapDoors.status());
        Vec3 eye = client.player.getEyePosition();
        MapDoors.Door nearest = null;
        // The door to open: the first locked door on the map's room path toward Blood (BloodRush.nextDoor); straight-line
        // distance only when the map has no answer.
        int next = -1;
        try {
            com.killer560.hub.livemap.DungeonLayout layout = com.killer560.hub.livemap.DungeonLayout.current();
            next = layout == null ? -1 : com.killer560.hub.livemap.autoclear.BloodRush.nextDoor(layout);
        } catch (RuntimeException e) {
            next = -1;
        }
        for (MapDoors.Door d : doors) {
            if (d.kind() == MapDoors.Kind.WITHER && d.idx() == next) {
                nearest = d;
            }
        }
        lastPick = nearest != null ? "path" : "distance";
        double nearestSq = Double.MAX_VALUE;
        for (MapDoors.Door d : nearest != null ? List.<MapDoors.Door>of() : doors) {
            if (d.kind() == MapDoors.Kind.WITHER) {
                double sq = eye.distanceToSqr(Vec3.atCenterOf(d.pos()));
                if (sq < nearestSq) {
                    nearestSq = sq;
                    nearest = d;
                }
            }
        }
        keyDoorIdx = nearest == null ? -1 : nearest.idx();
        for (MapDoors.Door d : doors) {
            Vec3 c = new Vec3(d.pos().getX() + 0.5, d.pos().getY() + (DOOR_Y_MAX - DOOR_Y_MIN) / 2.0, d.pos().getZ() + 0.5);
            int color;
            String label;
            switch (d.kind()) {
                case BLOOD -> {
                    color = bloodKeyHeld ? cfg.getBloodReadyColor() : cfg.getBloodLockedColor();
                    label = "Blood Door";
                }
                case FAIRY -> {
                    if (!cfg.isFairyDoor()) continue;
                    color = cfg.getFairyDoorColor();
                    label = "Fairy Door";
                }
                default -> {
                    color = d == nearest && witherKeyHeld ? cfg.getWitherReadyColor() : cfg.getWitherLockedColor();
                    label = "Wither Door";
                }
            }
            boolean wallAlongZ = (d.idx() % com.killer560.hub.livemap.DungeonLayout.GRID) % 2 == 1;
            addBox(d.pos().getX(), d.pos().getZ(), d.pos().getY(), wallAlongZ, color);
            if (cfg.isDoorLabels()) {
                LABELS.add(new DoorLabel(new Vec3(c.x, d.pos().getY() + (DOOR_Y_MAX - DOOR_Y_MIN) + 0.6, c.z), label, color));
            }
        }
    }

    /** "[NPC] Mort: ..." - the run's first line, sent when his countdown ends (Split Timers' RUN_START, anchored). */
    private static final java.util.regex.Pattern MORT_START = java.util.regex.Pattern.compile(
            "^\\[NPC\\] Mort: (?:Here, I found this map when I first entered the dungeon\\.|Right-click the Orb for spells, and Left-click \\(or Drop\\) to use your Ultimate!)$");
    /** The world Mort's opening line came in; a sim rebuild in the same world keeps it. */
    private static Object mortLevel;

    /**
     * Whether the run has started, so there is a map to look at. On Hypixel: Mort's opening line was seen in this world,
     * or the held map is already read, or this world is a rejoin of a live run. In the sim: its own countdown said GO.
     */
    public static boolean runStarted() {
        if (com.killer560.hub.dungeon.SimHooks.isActive()) {
            return com.killer560.hub.dungeon.SimHooks.runStarted() || !com.killer560.hub.dungeon.SimHooks.isGeneratedFloor();
        }
        return mortLevel != null && mortLevel == Minecraft.getInstance().level || com.killer560.hub.secrets.DungeonRun.resumed() || com.killer560.hub.livemap.LiveMapReads.mapItemCalibrated();
    }

    private static String status = "idle";

    /** What Wither Doors did on its last rebuild, for tests and the log. */
    public static String status() { return status; }

    private static void setStatus(String s) {
        if (!s.equals(status)) {
            status = s;
            LOGGER.info("[WitherDoors] {}", s);
        }
    }

    /** Test hook: the doors the held-map rule would draw now, as {cell, kind ordinal (0 wither, 1 blood, 2 fairy)}. */
    public static List<int[]> mapDoorsNow() {
        List<int[]> out = new ArrayList<>();
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return out;
        for (MapDoors.Door d : MapDoors.doors(client)) {
            out.add(new int[]{d.idx(), d.kind().ordinal()});
        }
        return out;
    }

    /** Test hook: door cells whose doorway he has looked into this run, and whether each was empty. */
    public static java.util.Map<Integer, Boolean> seenDoorways() { return MapDoors.seen(); }

    /** Test hook: the waypoint labels the last rebuild produced. */
    public static List<String> cachedLabels() {
        List<String> out = new ArrayList<>();
        for (DoorLabel l : LABELS) {
            out.add(l.text());
        }
        return out;
    }

    private static Vec3 center(WitherDoorScanner.Door door) {
        return new Vec3(door.x() + 0.5, door.y() + (DOOR_Y_MAX - DOOR_Y_MIN) / 2.0, door.z() + 0.5);
    }

    private static void addBox(WitherDoorScanner.Door door, int argb) {
        addBox(door.x(), door.z(), door.y(), door.wallAlongZ(), argb);
    }

    /** The Fairy Door ({@link FairyDoor}): a wither door's box, style and fill, in its own color. */
    private static void addFairyDoor(Minecraft client, WitherDoorsConfig cfg) {
        int cell = cfg.isFairyDoor() ? FairyDoor.door() : -1;
        if (cell < 0) return;
        net.minecraft.core.BlockPos pos = com.killer560.hub.livemap.DungeonLayout.doorBlock(cell);
        // A door cell with an odd column joins rooms side by side in x, so its wall runs along z.
        boolean wallAlongZ = (cell % com.killer560.hub.livemap.DungeonLayout.GRID) % 2 == 1;
        addBox(pos.getX(), pos.getZ(), pos.getY(), wallAlongZ, cfg.getFairyDoorColor());
    }

    /**
     * The door's box, grown a fixed 0.06 so its edges never share a plane with the door's own blocks: at 80+ blocks the
     * depth buffer cannot tell them apart and the outline flickers. Fixed, so it never changes with the player's spot.
     */
    public static AABB doorBox(int x, int z, double yMin, boolean wallAlongZ) {
        double cx = x + 0.5;
        double cz = z + 0.5;
        double yMax = yMin + (DOOR_Y_MAX - DOOR_Y_MIN);
        AABB box = wallAlongZ
                ? new AABB(cx - HALF_THIN, yMin, cz - HALF_OPEN, cx + HALF_THIN, yMax, cz + HALF_OPEN)
                : new AABB(cx - HALF_OPEN, yMin, cz - HALF_THIN, cx + HALF_OPEN, yMax, cz + HALF_THIN);
        return box.inflate(0.06);
    }

    private static void addBox(int x, int z, double yMin, boolean wallAlongZ, int argb) {
        float[] rgba = com.killer560.hub.util.WorldRenderUtils.argbToFloats(argb);
        WitherDoorsConfig cfg = WitherDoorsConfig.getInstance();
        float[] fill = cfg.isCustomFillColor() ? com.killer560.hub.util.WorldRenderUtils.argbToFloats(cfg.getFillColor()) : rgba;
        AABB box = doorBox(x, z, yMin, wallAlongZ);
        CACHED.add(new DoorBox(box, rgba[0], rgba[1], rgba[2], fill[0], fill[1], fill[2]));
    }

    /** The boxes the last rebuild produced, for tests: {minX, minY, minZ, maxX, maxY, maxZ, r, g, b} each (color 0..1). */
    public static List<double[]> cachedBoxes() {
        List<double[]> out = new ArrayList<>();
        for (DoorBox b : CACHED) {
            out.add(new double[]{b.box().minX, b.box().minY, b.box().minZ, b.box().maxX, b.box().maxY, b.box().maxZ,
                    b.r(), b.g(), b.b()});
        }
        return out;
    }

    private static void renderLegit(LevelRenderContext context) {
        WitherDoorsConfig cfg = WitherDoorsConfig.getInstance();
        if (CACHED.isEmpty() && LABELS.isEmpty()) return;
        WitherDoorsRenderer.draw(context, LEGIT, cfg.isShowThroughWalls(), cfg.getStyle(), cfg.getFillOpacity() / 100f);
        WitherDoorsRenderer.drawLabels(context, LEGIT_LABELS);
    }

    private static void onWorldRender(LevelRenderContext context) {
        // The tick decides what is in here, so no per-frame gate re-check.
        if (CACHED.isEmpty() && LABELS.isEmpty()) return;
        WitherDoorsConfig cfg = WitherDoorsConfig.getInstance();
        WitherDoorsRenderer.draw(context, CACHED, cfg.isThroughWalls(), cfg.getStyle(), cfg.getFillOpacity() / 100f);
        WitherDoorsRenderer.drawLabels(context, LABELS);
    }
}
