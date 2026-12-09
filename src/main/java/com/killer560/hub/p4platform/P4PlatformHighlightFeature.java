package com.killer560.hub.p4platform;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.puzzlesolvers.SolverEspRender;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;

import java.util.regex.Pattern;

/**
 * Necron P4 platform highlight: boxes the fixed 3x3 to mine after Goldor dies. Armed by the "The Core entrance is
 * opening!" chat line (not Goldor's death line, which dialogue skipping can hide), with a positional fallback for
 * runs where it never arrived; stops on "All this, for nothing..." or once the 3x3 is mined out.
 */
public final class P4PlatformHighlightFeature {

    private static final Pattern CORE_OPENING_REGEX = Pattern.compile("^The Core entrance is opening!$");
    private static final Pattern GOLDOR_START_REGEX =
            Pattern.compile("^\\[BOSS] Goldor: Who dares trespass into my domain\\?$");

    private static final AABB PLATFORM_BOX = new AABB(53.0, 63.0, 113.0, 56.0, 64.0, 116.0);

    /** How close the player must be for the positional fallback to count; the core is its own arena region. */
    private static final double NEAR_PLATFORM_RANGE = 32.0;

    private static boolean platformActive = false;
    private static boolean wasInDungeon = false;
    private static boolean nearPlatform = false;
    private static int worldCheckCounter = 0;
    private static final int FULL = 0x1FF;
    private static final AABB[] BLOCKS = new AABB[9];
    static {
        for (int i = 0; i < 9; i++) {
            double x = PLATFORM_BOX.minX + i % 3, z = PLATFORM_BOX.minZ + i / 3;
            BLOCKS[i] = new AABB(x, PLATFORM_BOX.minY, z, x + 1, PLATFORM_BOX.maxY, z + 1);
        }
    }
    /** Bit i set while platform block i is in the world; only blocks present are drawn. */
    private static int present = 0;

    private P4PlatformHighlightFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        // ChatObserver, not Fabric CHAT/GAME: other mods can cancel a line via ALLOW_GAME and re-add their own copy.
        // Triggers are anchored server-format lines, so this mod's own client messages can't match.
        ChatObserver.subscribe(P4PlatformHighlightFeature::onChatMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("P4PlatformHighlightFeature", client -> tick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("P4 Platform render", () -> P4PlatformHighlightConfig.getInstance().isEnabledRaw()), P4PlatformHighlightFeature::onWorldRender));
    }

    private static void onChatMessage(Component message) {
        // Not gated on isEnabled(): state is tracked while off, or enabling after the Core line leaves platformActive false.
        String raw = ChatObserver.strip(message);
        if (!raw.startsWith("The Core ") && !raw.startsWith("[BOSS] ")) {
            return; // all three patterns are anchored on one of these
        }
        if (CORE_OPENING_REGEX.matcher(raw).matches()) {
            platformActive = true;
        } else if (GOLDOR_START_REGEX.matcher(raw).matches() || com.killer560.hub.fastleap.Floor7Tracker.P5_START.matcher(raw).matches()) {
            platformActive = false;
        }
    }

    private static void tick() {
        boolean inDungeon = DungeonState.isInDungeon();
        if (!inDungeon && wasInDungeon) {
            platformActive = false;
        }
        wasInDungeon = inDungeon;

        // Off means no world sampling at all (the chat state above is still tracked); it resamples within 5 ticks of being switched on.
        if (!P4PlatformHighlightConfig.getInstance().isEnabledRaw()) {
            nearPlatform = false;
            present = 0;
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !DungeonState.isF7OrM7()) {
            nearPlatform = false;
            present = 0;
            return;
        }
        // The near check runs every 5 ticks; the 9 block lookups run every tick while the highlight can show, so a broken block drops at once.
        if (++worldCheckCounter >= 5) {
            worldCheckCounter = 0;
            nearPlatform = client.player.position().distanceToSqr(PLATFORM_BOX.getCenter())
                    < NEAR_PLATFORM_RANGE * NEAR_PLATFORM_RANGE;
        }
        if (!platformActive && !nearPlatform || !client.level.isLoaded(BlockPos.containing(PLATFORM_BOX.getCenter()))) {
            present = 0;
            return;
        }
        present = presentMask(p -> !client.level.getBlockState(p).isAir());
    }

    /** Bit i of the result is set when {@code solid} says platform block i (x = i % 3, z = i / 3) is present. */
    public static int presentMask(java.util.function.Predicate<BlockPos> solid) {
        int mask = 0;
        for (int i = 0; i < 9; i++) {
            if (solid.test(new BlockPos((int) BLOCKS[i].minX, (int) BLOCKS[i].minY, (int) BLOCKS[i].minZ))) mask |= 1 << i;
        }
        return mask;
    }

    /** The boxes drawn for a presence mask: one merged box while all nine blocks are there, else one per present block. */
    public static java.util.List<AABB> boxesFor(int mask) {
        if (mask == FULL) return java.util.List.of(PLATFORM_BOX);
        java.util.ArrayList<AABB> out = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) if ((mask >> i & 1) != 0) out.add(BLOCKS[i]);
        return out;
    }

    /** @return true when the highlight should be on screen. */
    private static boolean shouldShow() { return (platformActive || nearPlatform) && present != 0; }

    private static void onWorldRender(LevelRenderContext context) {
        P4PlatformHighlightConfig cfg = P4PlatformHighlightConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isEnabled() || !shouldShow() || !DungeonState.isF7OrM7() || client.level == null) return;
        // Through SolverEspRender, not WorldRenderUtils: the box sits on the faces of the blocks it outlines, so depth-tested it z-fights away.
        // The shared waypoint rows (style, through walls, color slot 0, line width) rule it: cyan unless the player picked one.
        for (AABB box : boxesFor(present)) {
            SolverEspRender.renderWaypoint(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.P4_PLATFORM, 0, context, box,
                    0.2f, 1.0f, 1.0f, 2f);
        }
    }
}
