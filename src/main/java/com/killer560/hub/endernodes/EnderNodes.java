package com.killer560.hub.endernodes;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McPackets;
import com.killer560.hub.compat.McRender;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.util.BoxVerts;
import com.killer560.hub.util.ClientChunks;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.WorldRenderUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.Locale;

/**
 * Ender Nodes (The End, endernode-1128; killer560 11-28: "add ender node esp ... make an option for normal mode or cheat
 * which is esp. add tracer lines ... make it all toggleable"). An Ender Node is an ordinary block the server marks with
 * portal and witch particles a quarter block off each open face. Every such particle packet is mapped to the block and
 * face it floats off ({@link #OFF_NEAR} / {@link #OFF_FAR} past a block boundary on exactly one axis); a block is a node
 * once ONE face has collected {@link #MIN_PORTAL} portal and {@link #MIN_WITCH} witch particles. A node goes when its block
 * changes (mined), when its particles have stopped for {@link #SILENT_TTL} ticks with the player within
 * {@link #SILENT_RANGE} blocks, on a world change and on leaving The End. Nodes farther away are kept (their particles do
 * not reach the player). The map is bounded ({@link #MAX_NODES}).
 * <p>
 * The particle signature is taken from public descriptions and NOT yet confirmed on the server: every constant below is
 * here to be adjusted, and each node found or dropped logs one INFO line (logger killer560smod-endernodes, "[EnderNodes]");
 * the first {@link #MAX_SAMPLES} portal/witch packets per world that fit no face are logged too. Debug Messages repeats
 * those lines in chat (a release jar logs no INFO).
 * <p>
 * Draws only: Highlight Boxes, Tracer Lines (crosshair to the nearest N nodes) and Path Line ({@link EnderNodePath}) in
 * both builds, Through Walls in the cheat build. With Through Walls off a node is shown (box, tracer, path, chat line)
 * once it has been on screen with a clear line from his eye ({@link #look}) and then stays shown, in view or not, until
 * he can see that it is gone; with it on every node is shown at once. A shown node is always drawn through blocks: a box
 * that came and went with the line of sight flickered as he walked. Hide Node Particles drops a found node's own
 * particles after they are counted.
 * Sends nothing, moves nothing. Everything is off by default and only runs in The End.
 */
public final class EnderNodes {

    private static final Logger LOG = ModLog.get("killer560smod-endernodes");
    private static final int AMBER = 0xFFFFAA00;

    /** How far off a face the server puts a node's particle: the fraction of the coordinate just past the boundary. */
    static final double OFF_NEAR = 0.25, OFF_FAR = 0.75, EPS = 0.005;
    /** Particles of each kind ONE face needs before its block is a node. */
    static final int MIN_PORTAL = 5, MIN_WITCH = 5;
    static final int MAX_NODES = 512;
    /** A block that never became a node is forgotten this long after its last particle (ticks). */
    static final long CANDIDATE_TTL = 200;
    /** A node whose particles stopped this long (ticks) while the player is within SILENT_RANGE blocks is gone. */
    static final long SILENT_TTL = 60;
    static final double SILENT_RANGE = 8;
    private static final int SWEEP = 20, AIM = 5, MAX_SAMPLES = 12;
    public static final int MAX_TRACERS = 8;
    /** Through Walls off: ticks between looks, the unseen nodes tried per look, and the spots tried on each facing side. */
    private static final int LOOK = 4, LOOKS = 16;
    private static final double[][] SPOTS = {{0.5, 0.5}, {0.1, 0.1}, {0.1, 0.9}, {0.9, 0.1}, {0.9, 0.9},
            {0.5, 0.1}, {0.1, 0.5}, {0.5, 0.9}, {0.9, 0.5}};

    public static final IslandConfig CFG = IslandConfig.of("endernodes", "settings")
            .flag("boxes", false)
            .num("color", 0, Integer.MIN_VALUE, Integer.MAX_VALUE)
            .num("style", 0, 0, 2)
            .num("fillOpacity", 35, 5, 100)
            .num("pathColor", 0, Integer.MIN_VALUE, Integer.MAX_VALUE)
            .flag("debug", false)
            .flag("throughWalls", false)
            .flag("hideParticles", false)
            .flag("tracers", false)
            .num("tracerCount", 3, 1, MAX_TRACERS)
            .flag("path", false);

    /** One marked block: particles per face (Direction ordinal) and when it was first and last marked. */
    private static final class Node {
        final long pos;
        final long first;
        final BlockState state;
        final int[] portal = new int[6];
        final int[] witch = new int[6];
        long last;
        /** Has been on screen (Through Walls off shows it from then on). */
        boolean confirmed, seen;
        /** Why a shown node is gone, kept until he can see its spot (Through Walls off); null while it stands. */
        String goneWhy;

        Node(long pos, long now, BlockState state) {
            this.pos = pos;
            this.first = now;
            this.state = state;
        }
    }

    /** Main thread only. */
    private static final Long2ObjectOpenHashMap<Node> NODES = new Long2ObjectOpenHashMap<>();
    private static final BlockPos.MutableBlockPos CURSOR = new BlockPos.MutableBlockPos();
    private static final AABB[] NO_BOXES = new AABB[0];
    private static final Vec3[] NO_TRACERS = new Vec3[0];
    private static final Node[] NO_NODES = new Node[0];
    /** Through Walls off: the found nodes not yet seen, and the shown ones that are gone but not yet seen to be. */
    private static Node[] hidden = NO_NODES, stale = NO_NODES;
    private static int lookFrom, hiddenParticles;
    private static long lookedAt;
    private static final float[] NO_RGBA = new float[0];
    /** What the render pass draws; each array is replaced, never changed, so a frame's late callback keeps its own. */
    private static AABB[] boxes = NO_BOXES;
    private static float[] rgba = NO_RGBA;
    private static Vec3[] tracers = NO_TRACERS;
    private static float[] tracerRgba = {1f, 1f, 1f, 1f}, pathRgba = tracerRgba;
    /** Box Style: 0 Outline, 1 Fill, 2 Fill + Outline. */
    private static int style, tracerArgb, pathArgb, lastStyle;
    private static float fillAlpha, lastFillAlpha;
    private static int fillFrames, outlineFrames;
    private static float[] lastBoxRgba = NO_RGBA, lastTracerRgba = NO_RGBA, lastPathRgba = NO_RGBA;
    /** Settings as read at the last tick (the render pass and the packet hook never read the config). */
    private static boolean active, showBoxes, walls, debug, hideParticles;
    private static int argb;
    private static int version, aimedVersion = -1, pathVersion = -1;
    private static int samples;
    private static int level;
    private static int boxFrames, tracerFrames, lastBoxes, lastTracers;
    private static boolean lastWalls;
    private static final Vec3[] HEAD = new Vec3[2];
    private static final McRender.Geometry PATH = (pose, buffer) -> {
        float[] c = lastPathRgba;
        BoxVerts.lineStrip(pose, buffer, EnderNodePath.path, c[0], c[1], c[2], 1f, 3f);
    };
    private static final McRender.Geometry TRACER = (pose, buffer) -> {
        float[] c = lastTracerRgba;
        for (Vec3 t : tracers) {
            HEAD[1] = t;
            BoxVerts.lineStrip(pose, buffer, HEAD, c[0], c[1], c[2], 1f, 2f);
        }
    };

    private EnderNodes() {
    }

    public static void register() {
        int bit = FeatureBits.register("Ender Nodes", CFG::isEnabledRaw);
        WorldRenderUtils.initThroughWalls();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("EnderNodes.tick", bit, EnderNodes::tick));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(EnderNodes::clear));
        LevelRenderEvents.AFTER_TRANSLUCENT_FEATURES.register(FeatureGuard.afterFeatures(bit, context -> {
            if (active && !walls && hidden.length + stale.length > 0) {
                look(context);
            }
            AABB[] b = boxes;
            Vec3[] t = tracers;
            if (showBoxes && b.length > 0) {
                boxFrames++;
                lastBoxes = b.length;
                lastWalls = true;
                float[] colors = rgba;
                lastBoxRgba = colors;
                lastStyle = style;
                lastFillAlpha = fillAlpha;
                if (style != 0) {
                    fillFrames++;
                    WorldRenderUtils.renderFilledBoxes(context, b, colors, b.length, fillAlpha, true);
                }
                if (style != 1) {
                    outlineFrames++;
                    WorldRenderUtils.renderOutlineBoxes(context, b, colors, b.length, 2f, true);
                }
            }
            if (t.length > 0) {
                tracerFrames++;
                lastTracers = t.length;
                lastTracerRgba = tracerRgba;
                HEAD[0] = WorldRenderUtils.tracerOrigin(context);
                McRender.inCameraSpace(context, WorldRenderUtils.throughWallsLines(), TRACER);
            }
            if (EnderNodePath.path.length > 1) {
                EnderNodePath.frames++;
                lastPathRgba = pathRgba;
                McRender.inCameraSpace(context, WorldRenderUtils.throughWallsLines(), PATH);
            }
        }));
    }

    /** True in The End (the testkit sets the tab list's area). */
    static boolean inEnd() {
        return "THE_END".equals(IslandDetector.graphIsland());
    }

    private static boolean near(double fraction, double want) {
        return Math.abs(fraction - want) < EPS;
    }

    /** From the level-particles packet hook (main thread). True: a found node's particle that is not to be drawn. */
    public static boolean onParticlePacket(ClientboundLevelParticlesPacket packet) {
        if (!active) {
            return false;
        }
        ParticleType<?> type = McPackets.particle(packet).getType();
        boolean portal = type == ParticleTypes.PORTAL;
        if (!portal && type != ParticleTypes.WITCH) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return false;
        }
        double x = McPackets.particleX(packet), y = McPackets.particleY(packet), z = McPackets.particleZ(packet);
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        double fx = x - bx, fy = y - by, fz = z - bz;
        int face; // Direction ordinal: down, up, north, south, west, east
        if (near(fy, OFF_NEAR)) {
            by--;
            face = 1;
        } else if (near(fy, OFF_FAR)) {
            by++;
            face = 0;
        } else if (near(fx, OFF_NEAR)) {
            bx--;
            face = 5;
        } else if (near(fx, OFF_FAR)) {
            bx++;
            face = 4;
        } else if (near(fz, OFF_NEAR)) {
            bz--;
            face = 3;
        } else if (near(fz, OFF_FAR)) {
            bz++;
            face = 2;
        } else {
            sample(portal, x, y, z, packet, "fits no face");
            return false;
        }
        long key = BlockPos.asLong(bx, by, bz);
        long now = mc.level.getGameTime();
        Node n = NODES.get(key);
        if (n == null) {
            BlockState state = mc.level.getBlockState(CURSOR.set(bx, by, bz));
            if (state.isAir()) {
                sample(portal, x, y, z, packet, "no block behind it");
                return false;
            }
            if (NODES.size() >= MAX_NODES) {
                return false;
            }
            n = new Node(key, now, state);
            NODES.put(key, n);
        }
        n.last = now;
        (portal ? n.portal : n.witch)[face]++;
        if (!n.confirmed && n.portal[face] >= MIN_PORTAL && n.witch[face] >= MIN_WITCH) {
            n.confirmed = true;
            if (walls) {
                found(mc, n);
            }
            rebuild();
        }
        boolean hide = hideParticles && n.confirmed;
        hiddenParticles += hide ? 1 : 0;
        return hide;
    }

    /** Whether a node may be drawn or mentioned: with Through Walls off only once he has seen it. */
    private static boolean shown(Node n) {
        return n.confirmed && (walls || n.seen);
    }

    private static void found(Minecraft mc, Node n) {
        int face = 0;
        while (face < 5 && (n.portal[face] < MIN_PORTAL || n.witch[face] < MIN_WITCH)) {
            face++;
        }
        say(String.format(Locale.ROOT, "node found at %d %d %d block=%s face=%d portal=%s witch=%s after %d ticks, %.1f blocks away",
                BlockPos.getX(n.pos), BlockPos.getY(n.pos), BlockPos.getZ(n.pos), n.state.getBlock().getName().getString(), face,
                Arrays.toString(n.portal), Arrays.toString(n.witch), mc.level.getGameTime() - n.first, distance(mc, n.pos)));
    }

    /** Through Walls off: shows the unseen nodes he can see and drops the gone ones whose spot he can see. */
    private static void look(LevelRenderContext context) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || Math.abs(mc.level.getGameTime() - lookedAt) < LOOK) {
            return;
        }
        lookedAt = mc.level.getGameTime();
        var camera = context.levelState().cameraRenderState;
        if (camera == null || camera.cullFrustum == null) {
            return;
        }
        Vec3 eye = mc.player.getEyePosition();
        boolean changed = false;
        for (Node n : stale) {
            if (n.goneWhy != null && visible(mc, camera.cullFrustum, eye, n.pos) && NODES.remove(n.pos) != null) {
                say(n, n.goneWhy);
                changed = true;
            }
        }
        Node[] list = hidden;
        for (int k = 0, tried = 0; k < list.length && tried < LOOKS; k++) {
            lookFrom = (lookFrom + 1) % list.length;
            Node n = list[lookFrom];
            int x = BlockPos.getX(n.pos), y = BlockPos.getY(n.pos), z = BlockPos.getZ(n.pos);
            if (!camera.cullFrustum.isVisible(new AABB(x, y, z, x + 1, y + 1, z + 1))) {
                continue;
            }
            tried++;
            if (visible(mc, camera.cullFrustum, eye, n.pos)) {
                n.seen = true;
                changed = true;
                found(mc, n);
            }
        }
        if (changed) {
            rebuild();
        }
    }

    /** True when a ray from the eye reaches a spot on screen on a facing side of the block. */
    private static boolean visible(Minecraft mc, Frustum frustum, Vec3 eye, long pos) {
        int x = BlockPos.getX(pos), y = BlockPos.getY(pos), z = BlockPos.getZ(pos);
        if (!ClientChunks.isLoadedAt(mc.level, x, z)) {
            return false;
        }
        for (Direction d : Direction.values()) {
            Direction.Axis axis = d.getAxis();
            boolean high = d.getAxisDirection() == Direction.AxisDirection.POSITIVE;
            double plane = axis.choose(x, y, z) + (high ? 1 : 0);
            double from = axis.choose(eye.x, eye.y, eye.z);
            if (high ? from <= plane : from >= plane) {
                continue;
            }
            double in = high ? 0.999 : 0.001;
            for (double[] s : SPOTS) {
                double px = x + (axis == Direction.Axis.X ? in : s[0]);
                double py = y + (axis == Direction.Axis.Y ? in : axis == Direction.Axis.X ? s[0] : s[1]);
                double pz = z + (axis == Direction.Axis.Z ? in : s[1]);
                if (!frustum.pointInFrustum(px, py, pz)) {
                    continue;
                }
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, new Vec3(px, py, pz), ClipContext.Block.VISUAL,
                        ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() == HitResult.Type.MISS
                        || hit.getBlockPos().getX() == x && hit.getBlockPos().getY() == y && hit.getBlockPos().getZ() == z) {
                    return true;
                }
            }
        }
        return false;
    }

    /** From the block-update packet hook (main thread): a marked block that changed is no node any more. */
    public static void onBlockChanged(BlockPos pos) {
        if (NODES.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Node n = NODES.get(pos.asLong());
        if (n != null && mc.level != null && mc.level.getBlockState(pos) != n.state && !keep(n, "its block changed (mined)")) {
            NODES.remove(n.pos);
            gone(n, "its block changed (mined)");
        }
    }

    /** Through Walls off: a shown node that is gone stays until {@link #look} finds its spot in sight. True when kept. */
    private static boolean keep(Node n, String why) {
        if (walls || !shown(n)) {
            return false;
        }
        if (n.goneWhy == null) {
            n.goneWhy = why;
            lookedAt = Long.MIN_VALUE / 2;
            rebuild();
        }
        return true;
    }

    private static void gone(Node n, String why) {
        if (!n.confirmed) {
            return;
        }
        if (shown(n)) {
            say(n, why);
        }
        rebuild();
    }

    private static void say(Node n, String why) {
        Minecraft mc = Minecraft.getInstance();
        say(String.format(Locale.ROOT, "node gone at %d %d %d: %s, last particle %d ticks ago, %.1f blocks away",
                BlockPos.getX(n.pos), BlockPos.getY(n.pos), BlockPos.getZ(n.pos), why,
                mc.level.getGameTime() - n.last, distance(mc, n.pos)));
    }

    private static double distance(Minecraft mc, long pos) {
        return mc.player == null ? -1 : Math.sqrt(mc.player.distanceToSqr(BlockPos.getX(pos) + 0.5, BlockPos.getY(pos) + 0.5,
                BlockPos.getZ(pos) + 0.5));
    }

    /** The first few portal/witch packets of a world that marked nothing, for adjusting the constants. */
    private static void sample(boolean portal, double x, double y, double z, ClientboundLevelParticlesPacket packet, String why) {
        if (samples >= MAX_SAMPLES) {
            return;
        }
        samples++;
        say(String.format(Locale.ROOT, "unmatched %s particle at %.3f %.3f %.3f count=%d spread=%.2f/%.2f/%.2f speed=%.2f: %s",
                portal ? "portal" : "witch", x, y, z, McPackets.particleCount(packet), McPackets.particleXDist(packet),
                McPackets.particleYDist(packet), McPackets.particleZDist(packet), McPackets.particleMaxSpeed(packet), why));
    }

    private static void say(String line) {
        LOG.info("[EnderNodes] {}", line);
        if (debug) {
            ModChat.send("Ender Nodes", ModChat.text(line));
        }
    }

    private static void tick(Minecraft mc) {
        int world = System.identityHashCode(mc.level); // no reference kept: this tick stops while the switch is off
        if (world != level) { // a new world (lobby change, respawn into another one): its blocks are not these nodes
            level = world;
            if (!NODES.isEmpty()) {
                clear();
            }
        }
        boolean here = mc.level != null && mc.player != null && CFG.isEnabled() && inEnd();
        if (!here) {
            if (active || !NODES.isEmpty() || boxes.length > 0) {
                active = false;
                clear();
            }
            return;
        }
        active = true;
        showBoxes = CFG.on("boxes");
        debug = CFG.on("debug");
        hideParticles = CFG.on("hideParticles");
        boolean through = BuildVariant.CHEAT_FEATURES_ENABLED && CFG.on("throughWalls");
        if (through != walls) {
            walls = through;
            NODES.values().removeIf(n -> n.goneWhy != null);
            lookedAt = Long.MIN_VALUE / 2;
            tracers = NO_TRACERS;
            rebuild();
        }
        int color = color("color");
        if (color != argb) {
            argb = color;
            rebuild();
        }
        style = CFG.num("style");
        fillAlpha = CFG.num("fillOpacity") / 100f;
        if (color != tracerArgb) {
            tracerArgb = color;
            tracerRgba = BoxVerts.rgba(color, 1f);
        }
        int line = color("pathColor");
        if (line != pathArgb) {
            pathArgb = line;
            pathRgba = BoxVerts.rgba(line, 1f);
        }
        long now = mc.level.getGameTime();
        if (now % SWEEP == 0 && !NODES.isEmpty()) {
            sweep(mc, now);
        }
        if (CFG.on("tracers") && boxes.length > 0) {
            if (now % AIM == 0 || aimedVersion != version) {
                aim(mc, CFG.num("tracerCount"));
            }
        } else if (tracers.length > 0) {
            tracers = NO_TRACERS;
        }
        if (CFG.on("path")) {
            EnderNodePath.tick(mc, now, boxes, pathVersion != version);
            pathVersion = version;
        } else {
            EnderNodePath.drop();
        }
    }

    /** Once a second: drops blocks that changed, candidates that went quiet and nodes whose particles stopped nearby. */
    private static void sweep(Minecraft mc, long now) {
        ObjectIterator<Node> it = NODES.values().iterator();
        while (it.hasNext()) {
            Node n = it.next();
            int x = BlockPos.getX(n.pos), y = BlockPos.getY(n.pos), z = BlockPos.getZ(n.pos);
            String why = null;
            if (ClientChunks.isLoadedAt(mc.level, x, z) && mc.level.getBlockState(CURSOR.set(x, y, z)) != n.state) {
                why = "its block changed (mined)";
            } else if (!n.confirmed) {
                why = now - n.last > CANDIDATE_TTL ? "" : null;
            } else if (now - n.last > SILENT_TTL
                    && mc.player.distanceToSqr(x + 0.5, y + 0.5, z + 0.5) < SILENT_RANGE * SILENT_RANGE) {
                why = "its particles stopped";
            }
            if (why == null) {
                if (n.goneWhy != null) { // its particles came back
                    n.goneWhy = null;
                    rebuild();
                }
            } else if (!keep(n, why)) {
                it.remove();
                gone(n, why);
            }
        }
    }

    /** The boxes of the nodes and their colors, built again only when a node comes or goes or the color changes. */
    private static void rebuild() {
        int count = 0, away = 0, dead = 0;
        for (Node n : NODES.values()) {
            count += shown(n) ? 1 : 0;
            away += n.confirmed && !shown(n) ? 1 : 0;
            dead += n.goneWhy != null ? 1 : 0;
        }
        hidden = away == 0 ? NO_NODES : new Node[away];
        stale = dead == 0 ? NO_NODES : new Node[dead];
        for (Node n : NODES.values()) {
            if (n.confirmed && !shown(n)) {
                hidden[--away] = n;
            } else if (n.goneWhy != null) {
                stale[--dead] = n;
            }
        }
        AABB[] out = count == 0 ? NO_BOXES : new AABB[count];
        float[] colors = count == 0 ? NO_RGBA : new float[count * 4];
        float[] c = BoxVerts.rgba(argb, 1f);
        int i = 0;
        for (Node n : NODES.values()) {
            if (shown(n)) {
                int x = BlockPos.getX(n.pos), y = BlockPos.getY(n.pos), z = BlockPos.getZ(n.pos);
                out[i] = new AABB(x - 0.002, y - 0.002, z - 0.002, x + 1.002, y + 1.002, z + 1.002);
                System.arraycopy(c, 0, colors, i * 4, 4);
                i++;
            }
        }
        boxes = out;
        rgba = colors;
        version++;
        if (count == 0) {
            tracers = NO_TRACERS;
        }
    }

    /** The tracer targets: the centers of the {@code max} nodes nearest the player; a new array only when they change. */
    private static void aim(Minecraft mc, int max) {
        aimedVersion = version;
        AABB[] b = boxes;
        int n = Math.min(Math.clamp(max, 1, MAX_TRACERS), b.length);
        Vec3[] old = tracers;
        Vec3[] out = null;
        double floor = -1;
        for (int k = 0; k < n; k++) {
            AABB best = null;
            double bestD = Double.MAX_VALUE;
            for (AABB box : b) {
                double d = mc.player.distanceToSqr(box.minX + 0.502, box.minY + 0.502, box.minZ + 0.502);
                if (d > floor && d < bestD) {
                    bestD = d;
                    best = box;
                }
            }
            if (best == null) {
                n = k;
                break;
            }
            floor = bestD;
            double x = best.minX + 0.502, y = best.minY + 0.502, z = best.minZ + 0.502;
            if (out == null && (old.length <= k || old[k].x != x || old[k].y != y || old[k].z != z)) {
                out = Arrays.copyOf(old, n);
            }
            if (out != null) {
                out[k] = new Vec3(x, y, z);
            }
        }
        if (out != null) {
            tracers = out.length == n ? out : Arrays.copyOf(out, n);
        } else if (old.length != n) {
            tracers = Arrays.copyOf(old, n);
        }
    }

    /** Forgets everything (world change, leaving The End, switch off). */
    public static void clear() {
        NODES.clear();
        samples = 0;
        EnderNodePath.drop();
        tracers = NO_TRACERS;
        rebuild();
    }

    // Read by the testkit (docs/TESTING-HOOKS.md).

    /** Particle packets Hide Node Particles has dropped. */
    public static int hiddenParticles() {
        return hiddenParticles;
    }

    /** Shown nodes, as block positions ({@link BlockPos#asLong}). */
    public static long[] nodePositions() {
        long[] out = new long[boxes.length];
        int i = 0;
        for (Node n : NODES.values()) {
            if (shown(n)) {
                out[i++] = n.pos;
            }
        }
        return out;
    }

    /** Marked blocks, confirmed or not. */
    public static int trackedCount() {
        return NODES.size();
    }

    /** Frames the boxes / the tracers were submitted in, and what the last such frame drew. */
    public static int boxFrames() {
        return boxFrames;
    }

    public static int tracerFrames() {
        return tracerFrames;
    }

    public static int lastBoxes() {
        return lastBoxes;
    }

    public static int lastTracers() {
        return lastTracers;
    }

    /** The color a color row draws with: its own once set, else the Box Color, which follows the menu theme. */
    public static int color(String key) {
        int set = CFG.num(key);
        if (set == 0 && !key.equals("color")) {
            set = CFG.num("color");
        }
        return set == 0 ? ThemeAccent.accent(AMBER) : set;
    }

    /** Frames a filled / an outlined box pass was submitted in, and the style and fill alpha of the last box frame. */
    public static int fillFrames() {
        return fillFrames;
    }

    public static int outlineFrames() {
        return outlineFrames;
    }

    public static int lastStyle() {
        return lastStyle;
    }

    public static float lastFillAlpha() {
        return lastFillAlpha;
    }

    /** The red, green and blue (0-1) the last box / tracer / path frame drew with; empty before the first one. */
    public static float[] lastBoxRgb() {
        return rgb(lastBoxRgba);
    }

    public static float[] lastTracerRgb() {
        return rgb(lastTracerRgba);
    }

    public static float[] lastPathRgb() {
        return rgb(lastPathRgba);
    }

    private static float[] rgb(float[] c) {
        return c.length < 3 ? NO_RGBA : new float[]{c[0], c[1], c[2]};
    }

    public static boolean lastThroughWalls() {
        return lastWalls;
    }

    public static Vec3[] tracerPoints() {
        return tracers;
    }

    /** The Path Line: its corner points (player end first; empty when there is no way), frames it was drawn in and
     *  searches started. */
    public static Vec3[] pathPoints() {
        return EnderNodePath.path;
    }

    public static int pathFrames() {
        return EnderNodePath.frames;
    }

    public static int pathSearches() {
        return EnderNodePath.searches;
    }
}
