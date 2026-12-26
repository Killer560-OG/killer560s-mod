package com.killer560.hub.scorecalc;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.List;

/**
 * Score Warning: two once-a-run reminders read off the Score Calculator's own numbers, so they never disagree with its HUD.
 * Pre-Boss Warning: when the Watcher says "You may pass", lists what is missing (crypts under 5, rooms not cleared, secrets short of S+); silent when nothing is.
 * Optionally Mage only, and Permanent: a title held until the boss ("DO NOT ENTER PORTAL" with or without the list, or a green "ENTER THE PORTAL").
 * Crypt Reminder: once the run's clock passes the set time with fewer than 5 crypts, outside the boss, a title and a chat line; optionally the count to party.
 */
public final class ScoreWarnings {

    private static int watcherDoneTick = -1;
    private static boolean preBossWarned = false;
    private static boolean cryptReminded = false;
    /** Wall time of Mort's "found this map" line, the first gate dropping; 0 until then (the Crypt Reminder counts from it). */
    private static long gateMs = 0L;
    private static int warningsShown = 0;
    private static String lastWarning = null;

    private ScoreWarnings() {
    }

    /** Either reminder is on: the calculator's tracking must run for them. */
    static boolean wanted() {
        ScoreCalculatorConfig cfg = ScoreCalculatorConfig.getInstance();
        return cfg.isPreBossWarning() || cfg.isCryptReminder();
    }

    static void reset() {
        watcherDoneTick = -1;
        preBossWarned = false;
        cryptReminded = false;
        gateMs = 0L;
        portalColor = 0;
        portalBlocks = java.util.List.of();
        portalSlabs = java.util.List.of();
        portalBox = null;
        portalScans = 0;
    }

    // Color Portal: from the Watcher's line until the boss, the nether portal blocks near him are tinted by the calculator's score.
    static final int PORTAL_RED = 0xFFFF3030;
    static final int PORTAL_YELLOW = 0xFFFFD700;
    static final int PORTAL_GREEN = 0xFF30FF30;
    private static volatile int portalColor = 0;
    private static volatile java.util.List<net.minecraft.core.BlockPos> portalBlocks = java.util.List.of();
    private static int portalFrames = 0;
    private static int portalScans = 0;

    public static int portalColorFor(int score) {
        return score >= 300 ? PORTAL_GREEN : score >= 270 ? PORTAL_YELLOW : PORTAL_RED;
    }

    /**
     * Up to 200 nether portal blocks within 12 chunks of the player (palette-first section asks), none in the floor's boss area: F7's boss arena holds 86 decorative
     * portal blocks that the scan at the Watcher's line would otherwise take and keep.
     */
    private static void scanPortal(net.minecraft.client.multiplayer.ClientLevel level, net.minecraft.world.level.ChunkPos at,
                                   int floor, java.util.Set<net.minecraft.core.BlockPos> out) {
        for (int cx = at.x() - 12; cx <= at.x() + 12 && out.size() < 200; cx++) {
            for (int cz = at.z() - 12; cz <= at.z() + 12 && out.size() < 200; cz++) {
                if (ScoreCalculatorFeature.pastRoomGrid(floor, cx << 4, cz << 4)
                        || !com.killer560.hub.util.ClientChunks.isLoaded(level, cx, cz)) {
                    continue;
                }
                var chunk = level.getChunk(cx, cz);
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    var section = sections[i];
                    if (section == null || section.hasOnlyAir()
                            || !section.maybeHas(st -> st.is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL))) {
                        continue;
                    }
                    int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
                    for (int x = 0; x < 16; x++) {
                        for (int z = 0; z < 16; z++) {
                            for (int y = 0; y < 16; y++) {
                                if (section.getBlockState(x, y, z).is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL)
                                        && !ScoreCalculatorFeature.pastRoomGrid(floor, (cx << 4) + x, (cz << 4) + z)) {
                                    out.add(new net.minecraft.core.BlockPos((cx << 4) + x, baseY + y, (cz << 4) + z));
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private static void updatePortal(ScoreCalculatorConfig cfg, ScoreCalculator.Result result) {
        if (!cfg.isPreBossWarning() || !cfg.isPreBossPortalColor() || watcherDoneTick < 0) {
            portalColor = 0;
            portalBox = null;
            return;
        }
        portalScore = result.total();
        portalColor = portalColorFor(portalScore);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        // The portal never moves: keep blocks found so far while they still read as portal (or their chunk is out of view). Look again every 2 s even with blocks known:
        // a room's own portal (Mushroom) found before Hypixel places the Watcher's must not stop the search for his.
        java.util.Set<net.minecraft.core.BlockPos> found = new java.util.LinkedHashSet<>();
        for (net.minecraft.core.BlockPos q : portalBlocks) {
            if (!com.killer560.hub.util.ClientChunks.isLoaded(mc.level, q.getX() >> 4, q.getZ() >> 4)
                    || mc.level.getBlockState(q).is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL)) {
                found.add(q);
            }
        }
        if (found.isEmpty() || portalScans++ % 4 == 0) {
            scanPortal(mc.level, mc.player.chunkPosition(), ScoreCalculator.floorNumber(com.killer560.hub.secrets.DungeonState.getFloor()), found);
        }
        java.util.List<net.minecraft.core.BlockPos> now = java.util.List.copyOf(found);
        if (!now.equals(portalBlocks)) {
            portalSlabs = buildSlabs(now);
        }
        portalBlocks = now;
        // Hide Portal Particles: the found blocks' box plus 2 blocks (portal particles drift a block or so), built once here.
        if (!cfg.isPreBossHidePortalParticles() || found.isEmpty()) {
            portalBox = null;
            return;
        }
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (net.minecraft.core.BlockPos q : found) {
            b[0] = Math.min(b[0], q.getX() - 2);
            b[1] = Math.min(b[1], q.getY() - 2);
            b[2] = Math.min(b[2], q.getZ() - 2);
            b[3] = Math.max(b[3], q.getX() + 3);
            b[4] = Math.max(b[4], q.getY() + 3);
            b[5] = Math.max(b[5], q.getZ() + 3);
        }
        portalBox = b;
    }

    private static volatile double[] portalBox = null;

    /** Hide Portal Particles: true for a portal particle inside the colored portal's box (only while it is being colored). */
    public static boolean hidesPortalParticle(net.minecraft.client.particle.Particle particle) {
        double[] b = portalBox;
        if (b == null || !(particle instanceof net.minecraft.client.particle.PortalParticle)) {
            return false;
        }
        net.minecraft.world.phys.AABB a = particle.getBoundingBox();
        double x = (a.minX + a.maxX) * 0.5;
        double y = (a.minY + a.maxY) * 0.5;
        double z = (a.minZ + a.maxZ) * 0.5;
        return x >= b[0] && x <= b[3] && y >= b[1] && y <= b[4] && z >= b[2] && z <= b[5];
    }

    /** One flat pane of a connected portal: its slab and the face drawn (with the face opposite it). */
    private record Slab(net.minecraft.world.phys.AABB slab, net.minecraft.core.Direction face) {
    }

    /** The panes of {@link #portalBlocks}, rebuilt only when the blocks change. */
    private static volatile java.util.List<Slab> portalSlabs = java.util.List.of();

    // One flat pane per connected portal, not a box per block: the inner faces of per-block boxes drew as lines.
    private static java.util.List<Slab> buildSlabs(java.util.List<net.minecraft.core.BlockPos> blocks) {
        java.util.List<Slab> out = new java.util.ArrayList<>();
        java.util.Set<net.minecraft.core.BlockPos> left = new java.util.HashSet<>(blocks);
        while (!left.isEmpty()) {
            net.minecraft.core.BlockPos seed = left.iterator().next();
            java.util.ArrayDeque<net.minecraft.core.BlockPos> q = new java.util.ArrayDeque<>();
            q.add(seed);
            left.remove(seed);
            int x0 = seed.getX(), y0 = seed.getY(), z0 = seed.getZ(), x1 = x0, y1 = y0, z1 = z0;
            while (!q.isEmpty()) {
                net.minecraft.core.BlockPos p = q.poll();
                x0 = Math.min(x0, p.getX()); y0 = Math.min(y0, p.getY()); z0 = Math.min(z0, p.getZ());
                x1 = Math.max(x1, p.getX()); y1 = Math.max(y1, p.getY()); z1 = Math.max(z1, p.getZ());
                for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
                    net.minecraft.core.BlockPos n = p.relative(d);
                    if (left.remove(n)) {
                        q.add(n);
                    }
                }
            }
            // The portal's thin axis: the one it spans a single block on (its pane sits in the block's middle).
            boolean thinX = x0 == x1 && z1 > z0;
            // A hair outside the portal's own faces (0.375 / 0.625) and only the two big faces drawn: coplanar faces z-fight.
            double m = 0.03;
            net.minecraft.world.phys.AABB slab = thinX
                    ? new net.minecraft.world.phys.AABB(x0 + 0.375 - m, y0, z0, x0 + 0.625 + m, y1 + 1, z1 + 1)
                    : new net.minecraft.world.phys.AABB(x0, y0, z0 + 0.375 - m, x1 + 1, y1 + 1, z0 + 0.625 + m);
            net.minecraft.core.Direction a = thinX ? net.minecraft.core.Direction.WEST : net.minecraft.core.Direction.NORTH;
            out.add(new Slab(slab, a));
        }
        return out;
    }

    static void renderPortal(net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext context) {
        int color = portalColor;
        if (color == 0 || portalBlocks.isEmpty()) return;
        float[] k = com.killer560.hub.util.WorldRenderUtils.argbToFloats(color);
        com.killer560.hub.util.BoxStyles.Key key = com.killer560.hub.util.BoxStyles.SCORE_WARNINGS;
        float fa = key.fillAlpha(0.55f);
        for (Slab sl : portalSlabs) {
            if (key.drawsFill()) {
                com.killer560.hub.util.WorldRenderUtils.renderFilledFace(context, sl.slab(), sl.face(), k[0], k[1], k[2], fa);
                com.killer560.hub.util.WorldRenderUtils.renderFilledFace(context, sl.slab(), sl.face().getOpposite(), k[0], k[1], k[2], fa);
            }
            if (key.drawsOutline()) com.killer560.hub.util.WorldRenderUtils.renderOutlineBox(context, sl.slab(), k[0], k[1], k[2], 1f, 2f);
        }
        portalFrames++;
    }

    /** Testkit: the portal tint now (0 = none) and how many portal blocks it covers. */
    public static int portalColor() { return portalColor; }

    private static volatile int portalScore = -1;

    /** Testkit: the score the portal color was picked from. */
    public static int portalScore() { return portalScore; }

    public static int portalBlockCount() { return portalBlocks.size(); }

    public static int portalFrames() { return portalFrames; }

    static void onRunStart() {
        gateMs = System.currentTimeMillis();
    }

    static void onWatcherDone(int runTicks) {
        if (watcherDoneTick < 0) {
            watcherDoneTick = runTicks;
        }
    }

    /** After every recalculation with real tab data (every half second at least, on each tab list refresh, and at once on the Watcher's line). */
    static void check(ScoreCalculatorConfig cfg, ScoreCalculator.Inputs in, ScoreCalculator.Result result, int runTicks) {
        if (in == null || result == null || in.inBoss()) {
            portalColor = 0;
            return;
        }
        updatePortal(cfg, result);
        // From the Watcher's "You have proven yourself" line (the Portal Entry split starts), not after blood's clear has counted: missing() counts blood as cleared until it has.
        if (cfg.isPreBossWarning() && watcherDoneTick >= 0 && (!cfg.isPreBossMageOnly() || playingMage())) {
            List<String> missing = missing(in, result);
            String detail = String.join(", ", missing);
            if (cfg.isPreBossPermanent()) {
                // Stays up until the boss and follows the score: red while anything is missing, green once nothing is.
                String title = missing.isEmpty() ? "§a§lENTER THE PORTAL" : "§c§lDO NOT ENTER PORTAL";
                String subtitle = missing.isEmpty() || !cfg.isPreBossListMissing() ? "" : "§e" + detail;
                boolean first = !preBossWarned;
                preBossWarned = true;
                hold(title, subtitle, first && cfg.isScoreWarningSound());
                if (first && !missing.isEmpty()) {
                    ModChat.send("Score Warning", ModChat.text("Before the boss: "), ModChat.value(detail),
                            ModChat.dim(" || score "), ModChat.value(String.valueOf(result.total())));
                }
            } else if (!preBossWarned) {
                preBossWarned = true;
                if (!missing.isEmpty()) {
                    show("§cBefore the boss!", "§e" + detail, cfg.isScoreWarningSound());
                    ModChat.send("Score Warning", ModChat.text("Before the boss: "), ModChat.value(detail),
                            ModChat.dim(" || score "), ModChat.value(String.valueOf(result.total())));
                }
            }
        }
        if (cfg.isCryptReminder() && !cryptReminded && gateMs > 0L
                && System.currentTimeMillis() - gateMs >= cfg.getCryptReminderSeconds() * 1000L) {
            cryptReminded = true;
            if (in.crypts() < 5) {
                String count = "Crypts: " + Math.max(0, in.crypts()) + "/5";
                show("§c" + count, "", cfg.isScoreWarningSound());
                ModChat.send("Score Warning", ModChat.text("Crypt reminder: "), ModChat.value(count));
                if (cfg.isCryptReminderParty()) {
                    com.killer560.hub.util.OutgoingChat.generated.accept(count, "pc");
                }
            }
        }
    }

    /** What still keeps the run from its best score before the boss: crypts under 5, rooms not cleared, secrets short of S+.
     *  Rooms count as the calculator does (blood cleared until Hypixel's "Cleared" line counts it, the boss room once entered). */
    static List<String> missing(ScoreCalculator.Inputs in, ScoreCalculator.Result result) {
        List<String> missing = new ArrayList<>();
        if (in.crypts() < 5) {
            missing.add("Crypts " + Math.max(0, in.crypts()) + "/5");
        }
        int cleared = Math.max(0, in.clearedPercent());
        if (result.totalRooms() > 0) {
            int done = in.completedRooms() + (in.bloodDone() ? 0 : 1) + 1;
            cleared = Math.max(cleared, Math.min(100, (int) Math.floor(done * 100.0 / result.totalRooms())));
        }
        if (cleared < 100) {
            missing.add("Cleared " + cleared + "%");
        }
        if (result.secretsRemaining() > 0) {
            missing.add(result.secretsRemaining() + " secrets for S+");
        }
        return missing;
    }

    private static boolean playingMage() {
        return com.killer560.hub.leapmenu.PartyTracker.selfClass() == com.killer560.hub.dungeonclass.DungeonClass.MAGE;
    }

    /** A title that stays up while it is refreshed (every check, half a second apart at most): one second each time, no fade
     *  in, so a refresh never blinks. Counted as a new warning only when its text changes. */
    private static void hold(String title, String subtitle, boolean sound) {
        Minecraft client = Minecraft.getInstance();
        String text = title + (subtitle.isEmpty() ? "" : " | " + subtitle);
        if (!text.equals(lastWarning)) {
            warningsShown++;
            lastWarning = text;
        }
        McCompat.setTimes(client, 0, 25, 5);
        McCompat.setTitle(client, Component.literal(title));
        McCompat.setSubtitle(client, Component.literal(subtitle));
        if (sound) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 0.8f, 1.0f));
        }
    }

    private static void show(String title, String subtitle, boolean sound) {
        Minecraft client = Minecraft.getInstance();
        warningsShown++;
        lastWarning = title + (subtitle.isEmpty() ? "" : " | " + subtitle);
        McCompat.setTimes(client, 5, 50, 10);
        McCompat.setTitle(client, Component.literal(title));
        McCompat.setSubtitle(client, Component.literal(subtitle));
        if (sound) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 0.8f, 1.0f));
        }
    }

    /** For the testkit: warnings shown since the client started. */
    public static int warningsShown() { return warningsShown; }

    /** For the testkit: the last warning's title and subtitle. */
    public static String lastWarning() { return lastWarning; }
}
