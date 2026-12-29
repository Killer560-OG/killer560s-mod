package com.killer560.hub.etherwarpoverlay;

import com.killer560.hub.util.mixin.CustomDataTagAccessor;
import com.killer560.hub.util.BlockOutline;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McRender;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.rendertype.RenderType;

/**
 * Etherwarp landing-prediction overlay: a "Show Guess" box only, pure rendering that never touches the player's position. While
 * holding an Etherwarp item (or the Conduit) and sneaking, it raycasts a voxel traversal along the exact look direction up to the
 * max distance (57 blocks, extended by "tuned_transmission") and highlights the landing: green if safe, red if not.
 */
public final class EtherwarpOverlayFeature {

    private static final String ETHERWARP_CONDUIT_ID = "ETHERWARP_CONDUIT";

    private record EtherPos(boolean succeeded, BlockPos pos, BlockState state, String why) {
        static final EtherPos NONE = new EtherPos(false, null, null, "no block in range along the look");
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-etherwarpoverlay");

    /** What the last frame did: "drawn ..." or why it drew nothing (testkit reads it; one string write a frame). */
    private static volatile String lastOutcome = "never";

    private EtherwarpOverlayFeature() {
    }

    public static String lastOutcome() {
        return lastOutcome;
    }

    public static void register() {
        // COLLECT_SUBMITS, while the frame is still gathering what to draw: AFTER_TRANSLUCENT_FEATURES runs after the
        // frame's submitted geometry on 26.2, so the box was dropped or drawn a frame late from the previous camera.
        LevelRenderEvents.COLLECT_SUBMITS.register(EtherwarpOverlayFeature::onWorldRender);
    }

    /**
     * Where the server's etherwarp ray meets its block this frame (the ray's entry into that voxel, from the eye the server
     * casts from), or null when the overlay drew nothing. The crosshair is moved onto it ({@link #crosshairOffset}).
     */
    private static volatile Vec3 serverAim;
    /** Frames the crosshair was moved by more than a hundredth of a GUI pixel - read by the testkit. */
    private static int crosshairMoves;
    private static volatile float lastCrosshairDy;

    public static int crosshairMoves() {
        return crosshairMoves;
    }

    public static float lastCrosshairDy() {
        return lastCrosshairDy;
    }

    public static Vec3 serverAim() {
        return serverAim;
    }

    /**
     * p3sim casts the warp from 1.8.9's sneaking eye (1.54) while the camera sits at 1.27, so the box sits above where the plain
     * crosshair points. The GUI offset (pixels, +y down) that puts the crosshair on {@link #serverAim}; zero on Hypixel, null when
     * there is nothing to move it for.
     */
    public static float[] crosshairOffset(int guiWidth, int guiHeight) {
        Vec3 aim = serverAim;
        if (aim == null || !EtherwarpOverlayConfig.getInstance().isEnabled()
                || !EtherwarpOverlayConfig.getInstance().isServerCrosshair()) {
            return null;
        }
        Minecraft client = Minecraft.getInstance();
        net.minecraft.client.Camera camera = client.gameRenderer.mainCamera();
        if (camera == null || camera.isDetached()) {
            return null;
        }
        org.joml.Vector3fc f = camera.forwardVector();
        double fx = f.x(), fy = f.y(), fz = f.z();
        // The camera's basis from its forward vector: right is horizontal (no roll), up = right x forward.
        double h = Math.sqrt(fx * fx + fz * fz);
        if (h < 1e-6) {
            return null; // straight up or down: no stable right vector
        }
        double rx = -fz / h, rz = fx / h;
        double ux = -(rz * fy), uy = rz * fx - rx * fz, uz = rx * fy;
        Vec3 cam = camera.position();
        double dx = aim.x - cam.x, dy = aim.y - cam.y, dz = aim.z - cam.z;
        double depth = dx * fx + dy * fy + dz * fz;
        if (depth < 0.05) {
            return null;
        }
        double tanHalf = Math.tan(Math.toRadians(camera.getFov()) / 2.0);
        double aspect = (double) guiWidth / Math.max(1, guiHeight);
        double ndcX = (dx * rx + dz * rz) / depth / (tanHalf * aspect);
        double ndcY = (dx * ux + dy * uy + dz * uz) / depth / tanHalf;
        float ox = (float) (ndcX * guiWidth / 2.0);
        float oy = (float) (-ndcY * guiHeight / 2.0);
        if (Math.abs(ox) > guiWidth || Math.abs(oy) > guiHeight) {
            return null;
        }
        if (Math.abs(ox) > 0.01f || Math.abs(oy) > 0.01f) {
            crosshairMoves++;
        }
        lastCrosshairDy = oy;
        return new float[]{ox, oy};
    }

    private static void onWorldRender(LevelRenderContext context) {
        serverAim = null;
        EtherwarpOverlayConfig cfg = EtherwarpOverlayConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isEnabled() || McCompat.screen(client) != null || client.player == null || client.level == null) {
            lastOutcome = "off";
            return;
        }

        ItemStack mainHand = client.player.getMainHandItem();
        if (!client.player.isShiftKeyDown()) {
            // Not sneaking: only the bare conduit shows the overlay (the test below), and that is an id read. Asked
            // first so whatever he is holding is not lore-scanned every frame just to be turned away (FPS sweep).
            CompoundTag held = com.killer560.hub.util.ItemNbt.view(mainHand);
            String heldId = held == null || !held.contains("id") ? null : held.getStringOr("id", null);
            if (!ETHERWARP_CONDUIT_ID.equals(heldId)) {
                lastOutcome = "not sneaking";
                return;
            }
        }
        CompoundTag etherData = getEtherwarpData(mainHand);
        if (etherData == null) {
            lastOutcome = "no etherwarp item";
            return;
        }
        // (Not sneaking with anything but the bare conduit already returned above, so no second sneak test is needed.)

        double distance = 57.0 + etherData.getIntOr("tuned_transmission", 0);
        // While Zero Ping Etherwarp has a warp pending, cast from where it will land (chained warps aim from there).
        // ZPEW is cheat-only: a legit jar folds the prediction out and casts from the player.
        Vec3 zpewFeet = com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? com.killer560.hub.zpew.ZeroPingEtherwarp.predictedFeet() : null;
        Vec3 castFeet = zpewFeet != null ? zpewFeet : client.player.position();
        EtherPos etherPos = getEtherPos(client.level, castFeet, client.player, distance);
        if (cfg.isSteadyCheck() && etherPos.succeeded()) {
            etherPos = steady(client.level, castFeet, client.player, distance, etherPos);
        }
        if (cfg.isExplainMiss()) {
            explain(etherPos);
        }
        if (etherPos.pos() != null && zpewFeet == null) {
            // The spot the server's ray meets: where it enters the voxel it stopped on (a zpew-predicted cast starts
            // somewhere the camera is not, so there is no crosshair to move for it).
            Vec3 start = castStart(castFeet, client.player);
            Vec3 look = com.killer560.hub.util.RightClick.look(client.player.getYRot(), client.player.getXRot());
            serverAim = new AABB(etherPos.pos()).clip(start, start.add(look.scale(distance + 2.0))).orElse(null);
        }
        if (!etherPos.succeeded() && !cfg.isShowWhenFailed()) {
            lastOutcome = "failed " + etherPos.pos();
            return;
        }
        if (etherPos.pos() == null) {
            lastOutcome = "no target";
            return;
        }
        lastOutcome = "drawn " + etherPos.pos().toShortString() + (etherPos.succeeded() ? " ok" : " failed");

        Vec3 cam = McRender.cameraPos(context);
        BlockOutline precise = cfg.isPreciseOutline() ? BlockOutline.of(client.level, etherPos.pos()) : null;
        // Color + style are user-picked (defaults: green/red outline). Style semantics match Simon Says. Never let a render
        // exception escape into the frame.
        try {
            float[] c = WorldRenderUtils.argbToFloats(etherPos.succeeded() ? cfg.getSafeColor() : cfg.getFailedColor());
            final float lw = cfg.getLineWidth();
            final boolean thru = cfg.isShowThroughBlocks();
            EtherwarpOverlayConfig.Style style = cfg.getStyle();
            float fillAlpha = style == EtherwarpOverlayConfig.Style.FILLED ? c[3] : c[3] * 0.5f;
            McRender.Geometry fill;
            McRender.Geometry lines;
            // The geometry is pulled 1% toward the camera so lines on the block's own faces never tie with them for depth.
            // Scaling about the eye keeps the same pixels; only depth changes.
            float scale = 1f;
            if (precise != null) {
                scale = (float) (1 - TOWARDS_CAMERA);
                fill = (pose, buf) -> precise.drawFill(pose.pose(), buf, c[0], c[1], c[2], fillAlpha);
                lines = (pose, buf) -> precise.drawLines(pose, buf, c[0], c[1], c[2], 1f, lw);
            } else {
                List<AABB> shapeBoxes = realBoxesFor(client.level, etherPos.pos());
                List<AABB> boxes = new ArrayList<>(shapeBoxes.size());
                for (AABB box : shapeBoxes) {
                    boxes.add(towardsCamera(box, cam));
                }
                // A stair outlines its merged shape, so no line runs where its boxes meet.
                List<float[]> edges = shapeBoxes.size() > 1 ? outlineEdgesFor(client.level, etherPos.pos(), cam) : null;
                fill = (pose, buf) -> boxes.forEach(b -> WorldRenderUtils.filledBoxVertices(pose, buf, b, c[0], c[1], c[2], fillAlpha));
                // Only the edges of the faces turned toward him: back edges would show through a stair's open corner.
                lines = (pose, buf) -> outline(pose, buf, boxes, edges, cam, c, lw);
            }
            if (style != EtherwarpOverlayConfig.Style.OUTLINE) {
                submit(context, cam, scale, com.killer560.hub.util.EspTypes.fill(thru), fill);
            }
            if (style != EtherwarpOverlayConfig.Style.FILLED) {
                submit(context, cam, scale, com.killer560.hub.util.EspTypes.lines(thru), lines);
            }
        } catch (Exception e) {
            LOGGER.warn("[EtherwarpOverlay] Render failed: {}", e.toString());
        }
    }

    /**
     * Hands the box to the frame's submit collector, in camera space, rather than the level's immediate buffer source: neither render
     * type writes depth, so a chest (a block ENTITY drawn after) would paint over the box. Collector geometry is drawn by
     * {@code CustomFeatureRenderer} after the model parts of the same pass, so it lands on top.
     */
    private static void submit(LevelRenderContext context, Vec3 cam, float scale, RenderType type, McRender.Geometry geometry) {
        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.scale(scale, scale, scale);
        poseStack.translate(-cam.x, -cam.y, -cam.z);
        McRender.submitGeometry(context.submitNodeCollector(), poseStack, type, geometry);
        poseStack.popPose();
    }

    /** How far toward the camera the drawn box is pulled, as a fraction of its distance. */
    static final double TOWARDS_CAMERA = 0.01;

    /** {@code box} scaled about {@code cam} by 1 - TOWARDS_CAMERA: the same on screen, a little nearer in depth. */
    static AABB towardsCamera(AABB box, Vec3 cam) {
        double k = 1.0 - TOWARDS_CAMERA;
        return new AABB(cam.x + (box.minX - cam.x) * k, cam.y + (box.minY - cam.y) * k, cam.z + (box.minZ - cam.z) * k,
                cam.x + (box.maxX - cam.x) * k, cam.y + (box.maxY - cam.y) * k, cam.z + (box.maxZ - cam.z) * k);
    }

    private static void outline(PoseStack.Pose pose, com.mojang.blaze3d.vertex.VertexConsumer buf, List<AABB> boxes,
                                List<float[]> edges, Vec3 cam, float[] c, float lw) {
        if (edges == null) {
            boxes.forEach(b -> WorldRenderUtils.frontOutlineVertices(pose, buf, b, cam, c[0], c[1], c[2], 1f, lw));
            return;
        }
        float k = (float) (1 - TOWARDS_CAMERA);
        float cx = (float) cam.x, cy = (float) cam.y, cz = (float) cam.z;
        for (float[] e : edges) {
            float sx = cx + (e[0] - cx) * k, sy = cy + (e[1] - cy) * k, sz = cz + (e[2] - cz) * k;
            float ex = cx + (e[3] - cx) * k, ey = cy + (e[4] - cy) * k, ez = cz + (e[5] - cz) * k;
            float dx = ex - sx, dy = ey - sy, dz = ez - sz;
            buf.addVertex(pose, sx, sy, sz).setColor(c[0], c[1], c[2], 1f).setNormal(pose, dx, dy, dz).setLineWidth(lw);
            buf.addVertex(pose, ex, ey, ez).setColor(c[0], c[1], c[2], 1f).setNormal(pose, dx, dy, dz).setLineWidth(lw);
        }
    }

    /** Per block state: a multi-box shape's merged outline edges at the origin, {sx,sy,sz,ex,ey,ez, mask of the faces
     *  it borders (bit axis*2 + (outward normal positive ? 1 : 0))}. Bounded like {@link #SHAPE_BOXES}. Render thread only. */
    private static final java.util.Map<BlockState, List<float[]>> SHAPE_EDGES = new java.util.HashMap<>();

    /** The edges of the block at {@code pos}'s merged outline shape that border a face turned toward {@code cam}
     *  (all of them when {@code cam} is null), in world coordinates. No edge lies where two boxes of the shape meet. */
    public static List<float[]> outlineEdgesFor(Level level, BlockPos pos, Vec3 cam) {
        BlockState state = level.getBlockState(pos);
        List<float[]> origin = SHAPE_EDGES.get(state);
        if (origin == null) {
            origin = new ArrayList<>();
            var shape = state.getShape(level, pos);
            List<AABB> boxes = shape.toAabbs();
            final List<float[]> out = origin;
            shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> out.add(edgeWithFaces(boxes, x1, y1, z1, x2, y2, z2)));
            if (SHAPE_EDGES.size() >= SHAPE_CACHE_MAX) {
                SHAPE_EDGES.clear();
            }
            SHAPE_EDGES.put(state, origin);
        }
        double[] p = {pos.getX(), pos.getY(), pos.getZ()};
        double[] cc = cam == null ? null : new double[]{cam.x, cam.y, cam.z};
        List<float[]> res = new ArrayList<>(origin.size());
        for (float[] e : origin) {
            int mask = (int) e[6];
            boolean front = cc == null;
            for (int bit = 0; bit < 6 && !front; bit++) {
                if ((mask >> bit & 1) == 0) {
                    continue;
                }
                int axis = bit >> 1;
                double plane = p[axis] + e[axis];
                front = (bit & 1) == 1 ? cc[axis] > plane : cc[axis] < plane;
            }
            if (front) {
                res.add(new float[]{(float) (p[0] + e[0]), (float) (p[1] + e[1]), (float) (p[2] + e[2]),
                        (float) (p[0] + e[3]), (float) (p[1] + e[4]), (float) (p[2] + e[5])});
            }
        }
        return res;
    }

    private static float[] edgeWithFaces(List<AABB> boxes, double x1, double y1, double z1, double x2, double y2, double z2) {
        double[] m = {(x1 + x2) / 2, (y1 + y2) / 2, (z1 + z2) / 2};
        int ax = x1 != x2 ? 0 : y1 != y2 ? 1 : 2;
        int b = (ax + 1) % 3, c = (ax + 2) % 3;
        int mask = 0;
        for (int o = 0; o < 2; o++) {
            int ob = o == 0 ? b : c, other = o == 0 ? c : b;
            for (int so = -1; so <= 1; so += 2) {
                boolean plus = solidAt(boxes, m, ob, 1, other, so), minus = solidAt(boxes, m, ob, -1, other, so);
                if (plus != minus) {
                    mask |= 1 << (ob * 2 + (plus ? 0 : 1));
                }
            }
        }
        return new float[]{(float) x1, (float) y1, (float) z1, (float) x2, (float) y2, (float) z2, mask};
    }

    /** Whether the point {@code m} nudged by {@code sa} along axis {@code a} and {@code sb} along axis {@code b} is inside a box. */
    private static boolean solidAt(List<AABB> boxes, double[] m, int a, int sa, int b, int sb) {
        double[] q = m.clone();
        q[a] += sa * 1e-3;
        q[b] += sb * 1e-3;
        for (AABB box : boxes) {
            if (box.contains(q[0], q[1], q[2])) {
                return true;
            }
        }
        return false;
    }

    /** Per block state: the boxes of its outline shape at the origin (a stair is its steps; every other block is its bounding box once, so a cauldron, hopper or fence is one clean box, not its legs and walls).
     *  Bounded; cleared when it grows past {@link #SHAPE_CACHE_MAX}. Render thread only. */
    private static final java.util.Map<net.minecraft.world.level.block.state.BlockState, List<AABB>> SHAPE_BOXES = new java.util.HashMap<>();
    private static final int SHAPE_CACHE_MAX = 256;

    /** The outline shape's boxes of the block at {@code pos}, moved there (a full cube for an empty shape). Public for the testkit. */
    public static List<AABB> realBoxesFor(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        List<AABB> origin = SHAPE_BOXES.get(state);
        if (origin == null) {
            var shape = state.getShape(level, pos);
            origin = shape.isEmpty() ? List.of(new AABB(0, 0, 0, 1, 1, 1))
                    : state.getBlock() instanceof net.minecraft.world.level.block.StairBlock ? List.copyOf(shape.toAabbs()) : List.of(shape.bounds());
            if (SHAPE_BOXES.size() >= SHAPE_CACHE_MAX) {
                SHAPE_BOXES.clear();
            }
            SHAPE_BOXES.put(state, origin);
        }
        List<AABB> out = new ArrayList<>(origin.size());
        for (AABB b : origin) {
            out.add(b.move(pos));
        }
        return out;
    }

    /** Runs on the main hand every frame, so it reads the live backing tag through the read-only {@link CustomDataTagAccessor}
     *  instead of {@code CustomData#copyTag}'s deep copy. Never mutates the returned tag. */
    private static CompoundTag getEtherwarpData(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = ((CustomDataTagAccessor) (Object) data).killer560smod$getTag();
        if (tag == null) {
            return null;
        }
        String id = tag.contains("id") ? tag.getStringOr("id", null) : null;
        // ethermerge==1 and the bare conduit's id are not the only ways to hold an etherwarp: the third test is the item's own
        // lore ("Ability: Etherwarp"), whatever its tags look like.
        boolean isEtherItem = tag.getIntOr("ethermerge", 0) == 1
                || ETHERWARP_CONDUIT_ID.equals(id)
                || loreMentionsEtherwarp(stack);
        return isEtherItem ? tag : null;
    }

    /** Whether the item's own tooltip says it has Etherwarp: read from the LORE rather than a list of ids, since Hypixel changes
     *  which items can etherwarp. */
    private static boolean loreMentionsEtherwarp(ItemStack stack) {
        var lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return false;
        }
        // Asked every frame while he sneaks with any Skyblock item in hand. ItemLore is an immutable record the server REPLACES, so
        // the answer for the same lore object cannot change: flatten its lines once, not every frame.
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (lore == lastLore && language == lastLoreLanguage) {
            return lastLoreEtherwarp;
        }
        boolean found = false;
        for (var line : lore.lines()) {
            String text = line.getString();
            if (text.contains("Etherwarp") || text.contains("etherwarp")) {
                found = true;
                break;
            }
        }
        lastLore = lore;
        lastLoreLanguage = language;
        lastLoreEtherwarp = found;
        return found;
    }

    private static Object lastLore;
    private static net.minecraft.locale.Language lastLoreLanguage;
    private static boolean lastLoreEtherwarp;

    /**
     * The block an etherwarp from here would actually land on, or null if there is nowhere legal; the dungeon sim teleports to the
     * SAME place this overlay draws. Returns the block to stand ON; the caller decides the feet position.
     */
    public static BlockPos resolveTarget(Level level, Vec3 position,
                                         net.minecraft.world.entity.player.Player player, double distance) {
        EtherPos pos = getEtherPos(level, position, player, distance);
        return pos != null && pos.succeeded() ? pos.pos() : null;
    }

    /**
     * {@link #resolveTarget} along a given look and stance instead of the body's own: the warp as the SERVER resolves it
     * ({@link com.killer560.hub.util.RightClick#castLook}, docs/LESSONS-AUTOMATION.md, right clicks on 1.8).
     */
    public static BlockPos resolveTargetAlong(Level level, Vec3 feet, net.minecraft.world.entity.player.Player player,
                                              double distance, float yaw, float pitch, boolean sneaking) {
        double eyeHeight = player.getPose() == Pose.SWIMMING ? 0.4
                : sneaking ? com.killer560.hub.livemap.autoclear.TeleportUtils.sneakEye() : 1.62;
        Vec3 start = new Vec3(feet.x, feet.y + eyeHeight, feet.z);
        Vec3 look = com.killer560.hub.util.RightClick.look(yaw, pitch);
        EtherPos pos = traverseVoxels(level, start, start.add(look.x * distance, look.y * distance, look.z * distance));
        return pos != null && pos.succeeded() ? pos.pos() : null;
    }

    /** {@link #resolveTargetAlong}, kept only when the same cast from {@link #HOVER} higher lands on the same block (else null). */
    public static BlockPos resolveTargetSteady(Level level, Vec3 feet, net.minecraft.world.entity.player.Player player,
                                               double distance, float yaw, float pitch, boolean sneaking) {
        BlockPos settled = resolveTargetAlong(level, feet, player, distance, yaw, pitch, sneaking);
        return settled != null && settled.equals(resolveTargetAlong(level, feet.add(0.0, HOVER, 0.0), player, distance, yaw,
                pitch, sneaking)) ? settled : null;
    }

    /**
     * How far a right click by {@code player} right now would etherwarp (57 plus Tuned Transmission), or -1 when it would not: no
     * etherwarp item in the main hand, or not sneaking with anything but the bare conduit.
     */
    public static double etherwarpDistance(net.minecraft.world.entity.player.Player player) {
        if (player == null) {
            return -1;
        }
        ItemStack mainHand = player.getMainHandItem();
        CompoundTag data = getEtherwarpData(mainHand);
        if (data == null) {
            return -1;
        }
        if (!player.isShiftKeyDown()) {
            String id = data.contains("id") ? data.getStringOr("id", null) : null;
            if (!ETHERWARP_CONDUIT_ID.equals(id)) {
                return -1;
            }
        }
        return 57.0 + data.getIntOr("tuned_transmission", 0);
    }

    /** {@link com.killer560.hub.livemap.autoclear.TeleportUtils#standYOn}. */
    public static double standYOn(Level level, BlockPos target) {
        return com.killer560.hub.livemap.autoclear.TeleportUtils.standYOn(level, target);
    }

    /**
     * Where the etherwarp ray starts: the feet plus the eye height Hypixel casts from (1.62 standing, 0.4 swimming, the modern
     * 1.27 sneaking, except p3sim.net's 1.8.9 1.54: {@link com.killer560.hub.livemap.autoclear.TeleportUtils#sneakEye}).
     */
    public static Vec3 castStart(Vec3 position, net.minecraft.world.entity.player.Player player) {
        double eyeHeight = player.getPose() == Pose.SWIMMING ? 0.4
                : player.isCrouching() ? com.killer560.hub.livemap.autoclear.TeleportUtils.sneakEye() : 1.62;
        return new Vec3(position.x, position.y + eyeHeight, position.z);
    }

    /** The eye Hypixel casts from can sit {@link #HOVER} higher for a tick after a landing or jump. */
    private static final double HOVER = 0.05;

    /** {@code first} (from the settled eye) kept only when the hovering eye lands on the same block, else a failure naming both. */
    private static EtherPos steady(Level level, Vec3 feet, net.minecraft.world.entity.player.Player player, double distance,
                                   EtherPos first) {
        EtherPos hover = getEtherPos(level, feet.add(0.0, HOVER, 0.0), player, distance);
        if (hover.succeeded() && hover.pos().equals(first.pos())) {
            return first;
        }
        return new EtherPos(false, first.pos(), first.state(), "unsteady: the settled eye lands on " + first.pos().toShortString()
                + " but the hovering eye " + (hover.succeeded() ? "on " + hover.pos().toShortString() : "has no landing"));
    }

    private static String lastWhy;
    private static long lastWhyAt;

    /** One chat line with the reason a landing is refused: again only when the reason changes, or after 3 s. */
    private static void explain(EtherPos pos) {
        if (pos.succeeded()) {
            lastWhy = null;
            return;
        }
        long now = System.currentTimeMillis();
        String why = pos.pos() == null ? pos.why() : pos.why() + " (" + pos.pos().toShortString() + ")";
        if (why.equals(lastWhy) && now - lastWhyAt < 3000L) {
            return;
        }
        lastWhy = why;
        lastWhyAt = now;
        com.killer560.hub.util.ModChat.send("Etherwarp", com.killer560.hub.util.ModChat.text("No landing: " + why));
    }

    private static EtherPos getEtherPos(Level level, Vec3 position, net.minecraft.world.entity.player.Player player,
                                         double distance) {
        Vec3 start = castStart(position, player);
        Vec3 lookAngle = com.killer560.hub.util.RightClick.look(player.getYRot(), player.getXRot());
        Vec3 end = start.add(lookAngle.x * distance, lookAngle.y * distance, lookAngle.z * distance);
        return traverseVoxels(level, start, end);
    }

    private static EtherPos traverseVoxels(Level level, Vec3 start, Vec3 end) {
        double x0 = start.x, y0 = start.y, z0 = start.z;
        double x1 = end.x, y1 = end.y, z1 = end.z;

        double x = Math.floor(x0), y = Math.floor(y0), z = Math.floor(z0);
        double endX = Math.floor(x1), endY = Math.floor(y1), endZ = Math.floor(z1);

        double dirX = x1 - x0, dirY = y1 - y0, dirZ = z1 - z0;

        int stepX = (int) Math.signum(dirX);
        int stepY = (int) Math.signum(dirY);
        int stepZ = (int) Math.signum(dirZ);

        double invDirX = dirX != 0.0 ? 1.0 / dirX : Double.MAX_VALUE;
        double invDirY = dirY != 0.0 ? 1.0 / dirY : Double.MAX_VALUE;
        double invDirZ = dirZ != 0.0 ? 1.0 / dirZ : Double.MAX_VALUE;

        double tDeltaX = Math.abs(invDirX * stepX);
        double tDeltaY = Math.abs(invDirY * stepY);
        double tDeltaZ = Math.abs(invDirZ * stepZ);

        double tMaxX = Math.abs((x + Math.max(stepX, 0) - x0) * invDirX);
        double tMaxY = Math.abs((y + Math.max(stepY, 0) - y0) * invDirY);
        double tMaxZ = Math.abs((z + Math.max(stepZ, 0) - z0) * invDirZ);

        for (int i = 0; i < 1000; i++) {
            BlockPos blockPos = new BlockPos((int) x, (int) y, (int) z);
            BlockState state = level.getBlockState(blockPos);

            boolean isPassable = isPassable(state);
            boolean isSolid = !isPassable;

            if (isSolid) {
                var collisionShape = state.getCollisionShape(level, blockPos);
                int collisionTop = (int) Math.ceil(collisionShape.isEmpty() ? 0.0 : collisionShape.max(Direction.Axis.Y));
                int clearanceBaseY = blockPos.getY() + Math.max(1, collisionTop);

                BlockPos feetPos = new BlockPos(blockPos.getX(), clearanceBaseY, blockPos.getZ());
                BlockState feetState = level.getBlockState(feetPos);
                if (!isPassable(feetState) || blocksFeet(feetState)) {
                    return new EtherPos(false, blockPos, state, "no room to stand: the block above the target is in the way");
                }

                BlockPos headPos = new BlockPos(blockPos.getX(), clearanceBaseY + 1, blockPos.getZ());
                BlockState headState = level.getBlockState(headPos);
                if (!isPassable(headState) || blocksFeet(headState)) {
                    return new EtherPos(false, blockPos, state, "no room for your head: the second block above the target is in the way");
                }

                return new EtherPos(true, blockPos, state, null);
            }

            if (x == endX && y == endY && z == endZ) {
                return EtherPos.NONE;
            }

            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return EtherPos.NONE;
    }

    /** The one etherwarp pass-through table ({@link TeleportUtils#flagsOf}), shared with Auto Clear, Auto Routes and the puzzles. */
    private static boolean isPassable(BlockState state) {
        return (TeleportUtils.flagsOf(state) & TeleportUtils.PASSABLE) != 0;
    }

    private static boolean blocksFeet(BlockState state) {
        return (TeleportUtils.flagsOf(state) & TeleportUtils.BLOCKS_FEET) != 0 || state.getBlock() instanceof VineBlock;
    }
}
