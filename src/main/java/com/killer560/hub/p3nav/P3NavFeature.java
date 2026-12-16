package com.killer560.hub.p3nav;

import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.Map;

/**
 * P3 Nav: F7/M7 Phase 3 (Goldor) navigation aids, default OFF ({@link P3NavConfig}).
 * <ul>
 * <li><b>Gate Highlight</b>: draws a section gate's box while its probe block still stands.</li>
 * <li><b>Terminal / Device ESP</b>: highlights the current section's terminals while their armor stand is still
 * named <i>Inactive Terminal</i> (Hypixel renames it on completion), and un-flicked levers/devices by their
 * "Not Activated" hologram.</li>
 * </ul>
 * The floor comes from {@code DungeonState}, the phase and section from {@link Floor7Tracker}.
 * Through Walls is cheat-build only ({@link P3NavConfig#isTerminalThroughWalls()}).
 */
public final class P3NavFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("P3 Terminal ESP", com.killer560.hub.util.StreamSafeOverlay.Category.BLOCKS);


    private static final Logger LOGGER = ModLog.get("killer560smod-p3nav");

    /** Gate probe block and box per section. */
    private record Gate(BlockPos probe, AABB box) {
    }

    private static final Map<Integer, Gate> GATES = Map.of(
            1, new Gate(new BlockPos(103, 134, 123), new AABB(95, 114, 122, 106, 134, 124)),
            2, new Gate(new BlockPos(17, 134, 135), new AABB(18, 114, 127, 19, 134, 138)),
            3, new Gate(new BlockPos(5, 134, 49), new AABB(14, 114, 51, 1, 134, 49)));

    /** Terminal stand positions per section (index 0 is section 1); a stand matches within {@code distanceToSqr <= 1.5}. */
    private static final List<List<Vec3>> TERMINALS = List.of(
            List.of(new Vec3(110, 113, 73), new Vec3(110, 119, 79), new Vec3(90, 112, 92), new Vec3(90, 122, 101)),
            List.of(new Vec3(68, 109, 122), new Vec3(59, 119, 123), new Vec3(47, 109, 122), new Vec3(39, 108, 142),
                    new Vec3(40, 124, 123)),
            List.of(new Vec3(-2, 109, 112), new Vec3(-2, 119, 93), new Vec3(18, 123, 93), new Vec3(-2, 109, 77)),
            List.of(new Vec3(41, 109, 30), new Vec3(44, 121, 30), new Vec3(67, 109, 30), new Vec3(72, 114, 47)));

    private static final double TERMINAL_MATCH_DIST_SQ = 1.5;

    /** Section bounds from {@link Floor7Tracker}'s {@code getStageAt()} ranges and {@code getPhaseAt()} y band (100 &lt; y &lt;= 155); S1/S2 overlap slightly, so test S1 first. */
    private static final AABB[] SECTION_BOXES = {
            new AABB(89, 100, 30, 113, 155, 122),
            new AABB(19, 100, 121, 111, 155, 145),
            new AABB(-6, 100, 51, 19, 155, 143),
            new AABB(-2, 100, 27, 90, 155, 51)};

    /** Hypixel's hologram over an unfinished terminal; becomes "Terminal Active" on completion. */
    private static final String INACTIVE_TERMINAL = "Inactive Terminal";
    /** Hypixel's hologram over an un-flicked lever/device (see {@code leveraura/LeverAuraFeature}). */
    private static final String NOT_ACTIVATED = "Not Activated";

    /** A marker armor stand has a zero-size bounding box; fall back to a normal stand's size around it. */
    private static final double MARKER_HALF_WIDTH = 0.3;
    private static final double MARKER_HEIGHT = 1.975;

    private P3NavFeature() {
    }

    public static void register() {
        P3NavConfig.getInstance();
        P3NavRenderer.init();
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("P3 Nav render", () -> P3NavConfig.getInstance().getGateHighlightRaw() || P3NavConfig.getInstance().getTerminalEspRaw() || P3NavConfig.getInstance().getDeviceEspRaw()), P3NavFeature::render));
        LOGGER.debug("[P3Nav] Registered (Gate Highlight and Terminal/Device ESP both default OFF)");
    }

    private static void render(LevelRenderContext context) {
        if (!SkyblockGate.allows()) return;
        P3NavConfig cfg = P3NavConfig.getInstance();
        boolean wantGate = cfg.isGateHighlightEnabled();
        boolean wantTerminals = cfg.isTerminalEspEnabled();
        boolean wantDevices = cfg.isDeviceEspEnabled();
        if (!wantGate && !wantTerminals && !wantDevices) return;
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !inP3()) return;
        int section = playerSection();
        if (wantGate) {
            renderGate(context, client, cfg, section);
        }
        if (wantTerminals || wantDevices) {
            boolean safe = SAFE.start(context, cfg.isTerminalThroughWalls());
            try {
                renderStands(context, client, cfg, section, wantTerminals, wantDevices, cfg.isTerminalThroughWalls());
            } finally {
                SAFE.stop(safe);
            }
            if (safe) renderStands(context, client, cfg, section, wantTerminals, wantDevices, false);
        }
    }

    /** Chat-driven P3 phase, with the position-based phase as a fallback when Goldor's opening line never arrived. */
    private static boolean inP3() {
        return Floor7Tracker.getPhase() == Floor7Tracker.Phase.P3
                || Floor7Tracker.getPhaseAt() == Floor7Tracker.Phase.P3;
    }

    /** The P3 section 1-4, or 0 when it can't be resolved. */
    private static int playerSection() {
        Floor7Tracker.Stage at = Floor7Tracker.getStageAt();
        if (at.number >= 1 && at.number <= 4) return at.number;
        Floor7Tracker.Stage tracked = Floor7Tracker.getStage();
        return tracked.number >= 1 && tracked.number <= 4 ? tracked.number : 0;
    }

    private static void renderGate(LevelRenderContext context, Minecraft client, P3NavConfig cfg, int section) {
        Gate gate = GATES.get(section);
        if (gate == null) {
            // Section 4 has no gate (the Core entrance opens instead), and neither does an unresolved section.
            return;
        }
        if (cfg.getGateHideDestroyedRaw() && !gateStanding(client, gate)) return;
        P3NavRenderer.draw(context, gate.box(), cfg.getGateColor(), cfg.getGateStyle(), cfg.getGateLineWidth(), false);
    }

    /** The gate is up while its probe block is still cracked/infested stone brick. */
    private static boolean gateStanding(Minecraft client, Gate gate) {
        var state = client.level.getBlockState(gate.probe());
        return state.is(Blocks.CRACKED_STONE_BRICKS) || state.is(Blocks.INFESTED_STONE_BRICKS);
    }

    private static void renderStands(LevelRenderContext context, Minecraft client, P3NavConfig cfg, int section,
                                     boolean wantTerminals, boolean wantDevices, boolean throughWalls) {
        boolean onlyCurrent = cfg.getTerminalCurrentSectionOnlyRaw();
        if (onlyCurrent && section == 0) return;
        // The matching stands are gathered once a tick; the frames in between only draw them.
        long tick = client.level.getGameTime();
        int key = (section << 3) | (onlyCurrent ? 4 : 0) | (wantTerminals ? 2 : 0) | (wantDevices ? 1 : 0);
        if (standsLevel.get() != client.level || tick != standsTick || key != standsKey) {
            standsLevel = new java.lang.ref.WeakReference<>(client.level);
            standsTick = tick;
            standsKey = key;
            STANDS.clear();
            STAND_IS_TERMINAL.clear();
            for (Entity entity : client.level.entitiesForRendering()) {
                if (!(entity instanceof ArmorStand stand)) continue;
                Component custom = stand.getCustomName();
                if (custom == null) continue;
                int kind = standKind(custom);
                if (kind == KIND_NONE) continue;
                boolean terminal = kind == KIND_TERMINAL;
                boolean device = kind == KIND_DEVICE;
                if (terminal ? !wantTerminals : (!device || !wantDevices)) continue;
                int standSection = sectionOf(stand, terminal);
                if (standSection == 0 || (onlyCurrent && standSection != section)) continue;
                STANDS.add(stand);
                STAND_IS_TERMINAL.add(terminal);
            }
        }
        for (int i = 0; i < STANDS.size(); i++) {
            int color = STAND_IS_TERMINAL.get(i) ? cfg.getTerminalColor() : cfg.getDeviceColor();
            P3NavRenderer.draw(context, boxOf(STANDS.get(i)), color, cfg.getTerminalStyle(), cfg.getTerminalLineWidth(),
                    throughWalls);
        }
    }

    private static final java.util.List<ArmorStand> STANDS = new java.util.ArrayList<>();
    private static final java.util.List<Boolean> STAND_IS_TERMINAL = new java.util.ArrayList<>();
    private static java.lang.ref.WeakReference<Object> standsLevel = new java.lang.ref.WeakReference<>(null);
    private static long standsTick = -1;
    private static int standsKey;

    // Name-derived answer per name Component (identity-keyed: a custom name is replaced, never edited), so the per-frame loop does no string work. Render thread only; emptied on a Language change or past 4096.
    private static final byte KIND_NONE = 0;
    private static final byte KIND_TERMINAL = 1;
    private static final byte KIND_DEVICE = 2;
    private static final java.util.Map<Component, Byte> STAND_KINDS = new java.util.IdentityHashMap<>();
    private static net.minecraft.locale.Language standKindsLanguage;

    private static int standKind(Component custom) {
        net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
        if (language != standKindsLanguage || STAND_KINDS.size() > 4096) {
            STAND_KINDS.clear();
            standKindsLanguage = language;
        }
        Byte known = STAND_KINDS.get(custom);
        if (known != null) return known;
        String name = ChatFormatting.stripFormatting(custom.getString());
        byte kind = name == null ? KIND_NONE
                : INACTIVE_TERMINAL.equals(name) ? KIND_TERMINAL
                : NOT_ACTIVATED.equals(name) ? KIND_DEVICE : KIND_NONE;
        STAND_KINDS.put(custom, kind);
        return kind;
    }

    // Section per stand, recomputed only when the stand moves (this runs per stand per frame). Render thread only; emptied on a new level or past 1024.
    private static final java.util.Map<ArmorStand, double[]> SECTION_CACHE = new java.util.IdentityHashMap<>();
    private static Object sectionCacheLevel;

    private static int sectionOf(ArmorStand stand, boolean terminal) {
        Object level = stand.level();
        if (level != sectionCacheLevel || SECTION_CACHE.size() > 1024) {
            SECTION_CACHE.clear();
            sectionCacheLevel = level;
        }
        Vec3 pos = stand.position();
        double[] known = SECTION_CACHE.get(stand);
        if (known != null && known[0] == pos.x && known[1] == pos.y && known[2] == pos.z && (known[4] != 0.0) == terminal) {
            return (int) known[3];
        }
        int section = terminal ? terminalSection(stand) : deviceSection(pos);
        SECTION_CACHE.put(stand, new double[]{pos.x, pos.y, pos.z, section, terminal ? 1.0 : 0.0});
        return section;
    }

    /** A stand within 1.5 (squared) of a listed position belongs to that section. */
    private static int terminalSection(ArmorStand stand) {
        for (int i = 0; i < TERMINALS.size(); i++) {
            for (Vec3 pos : TERMINALS.get(i)) {
                if (stand.distanceToSqr(pos) <= TERMINAL_MATCH_DIST_SQ) return i + 1;
            }
        }
        // Not in the table: fall back to the section box so the terminal is still highlighted.
        return sectionAt(stand.position());
    }

    /** A device stand just outside its section box (a wall-mounted lever) takes the nearest box within {@link #DEVICE_BOX_SLACK} blocks. */
    private static final double DEVICE_BOX_SLACK = 8.0;
    private static final java.util.Set<String> LOGGED_DEVICES = new java.util.HashSet<>();

    private static int deviceSection(Vec3 pos) {
        int inside = sectionAt(pos);
        int result = inside;
        if (result == 0) {
            double best = DEVICE_BOX_SLACK * DEVICE_BOX_SLACK;
            for (int i = 0; i < SECTION_BOXES.length; i++) {
                double d = distanceSqToBox(SECTION_BOXES[i], pos);
                if (d <= best) {
                    best = d;
                    result = i + 1;
                }
            }
        }
        String key = (int) Math.floor(pos.x) + "," + (int) Math.floor(pos.y) + "," + (int) Math.floor(pos.z);
        if (LOGGED_DEVICES.add(key)) {
            LOGGER.info("[P3Nav] device at {} -> section {} ({})", key, result, inside == 0 ? "outside every box" : "inside");
        }
        return result;
    }

    private static double distanceSqToBox(AABB box, Vec3 p) {
        double dx = Math.max(Math.max(box.minX - p.x, 0.0), p.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - p.y, 0.0), p.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - p.z, 0.0), p.z - box.maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    private static int sectionAt(Vec3 pos) {
        return sectionAt(pos.x, pos.y, pos.z);
    }

    /** The P3 section (1-4) whose box holds the point, 0 for none. */
    public static int sectionAt(double x, double y, double z) {
        for (int i = 0; i < SECTION_BOXES.length; i++) {
            if (SECTION_BOXES[i].contains(x, y, z)) return i + 1;
        }
        return 0;
    }

    /** The {@code Entity.renderBoundingBox}; these stands never move, so no interpolation is needed. */
    private static AABB boxOf(ArmorStand stand) {
        AABB box = stand.getBoundingBox();
        if (box.getXsize() > 0.05 && box.getYsize() > 0.05) return box;
        Vec3 pos = stand.position();
        return new AABB(pos.x - MARKER_HALF_WIDTH, pos.y, pos.z - MARKER_HALF_WIDTH,
                pos.x + MARKER_HALF_WIDTH, pos.y + MARKER_HEIGHT, pos.z + MARKER_HALF_WIDTH);
    }
}
