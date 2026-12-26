package com.killer560.hub.dungeonextras;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.WorldRenderUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Breaker Aura (cheat build): while holding a DUNGEONBREAKER with charges, breaks the blocks the player has PICKED (pick key)
 * once they are within Reach of the eyes. Nothing unpicked is ever broken. Each dig is one {@code START_DESTROY_BLOCK} through
 * {@code MultiPlayerGameMode#startPrediction} plus a main-hand swing. Charges are read from lore ("Charges: N/M"), with locally
 * spent charges subtracted until the lore changes.
 */
public final class BreakerAuraFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonextras");
    /**
     * How long a block that was just attempted is left alone: four ticks, enough to stop it being hammered while the
     * server is still answering, short enough that a break that did not take is retried at once.
     */
    private static final long RETRY_MS = 200L;

    public static final Set<Block> BLACKLIST = Set.of(
            Blocks.BARRIER, Blocks.BEDROCK, Blocks.COMMAND_BLOCK, Blocks.CHAIN_COMMAND_BLOCK,
            Blocks.REPEATING_COMMAND_BLOCK, Blocks.SKELETON_SKULL, Blocks.SKELETON_WALL_SKULL,
            Blocks.WITHER_SKELETON_SKULL, Blocks.WITHER_SKELETON_WALL_SKULL, Blocks.TNT,
            Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.END_PORTAL_FRAME, Blocks.END_PORTAL,
            Blocks.PISTON, Blocks.PISTON_HEAD, Blocks.STICKY_PISTON, Blocks.MOVING_PISTON,
            Blocks.LEVER, Blocks.STONE_BUTTON, Blocks.PLAYER_HEAD, Blocks.PLAYER_WALL_HEAD);
    // Obsidian is not here: it is dug over time and never zero-pinged (see OBSIDIAN below).

    private static final Map<BlockPos, Long> RECENT = new HashMap<>();
    /** The block-prediction sequence of each RECENT dig: it is dug again only once the server has acked that sequence
     *  (its answer is in and the block still stands), or after {@link #RETRY_FALLBACK_MS}. */
    private static final Map<BlockPos, Integer> RECENT_SEQ = new HashMap<>();
    /** A retry with no ack (a server that never sends one) still goes, this long after the dig. */
    private static final long RETRY_FALLBACK_MS = 1500L;
    /**
     * The obsidian block being dug, if any. Obsidian takes time: it is held until the server's block update says it is
     * gone, and no other dig goes out meanwhile (a START for another block would end it). See ObsidianDig.
     */
    private static final com.killer560.hub.dungeonbreaker.ObsidianDig OBSIDIAN =
            new com.killer560.hub.dungeonbreaker.ObsidianDig(LOGGER, "[DungeonExtras] Breaker Aura");
    /** Edge state for the pick key, so holding it toggles once rather than every tick. */
    private static boolean selectKeyWasDown;
    private static int cooldownTicks = 0;
    /**
     * How much further than the break reach a picked block may be and still arm the hand swap (blocks), so the
     * settling window is spent before arrival: a sprint covers a little under a block a tick. It only brings the swap
     * forward; nothing outside the real reach is broken, and with Auto Swap off it does nothing.
     */
    private static final double PRE_SWAP_REACH_MARGIN = 1.5;
    private static int lastLoreCharges = -1;
    private static String lastSkipReason = null;
    private static boolean wasActive = false;
    private static ClientLevel editLevel;

    // Logging only: nothing below changes what the aura does.
    /** Blocks sent this run, watched for the server's answer: pos -> {session tick sent, zero ping 1/0}. */
    private static final Map<BlockPos, long[]> SENT_WATCH = new HashMap<>();
    /** How long a sent block is watched before its outcome is logged as "no change". */
    private static final int SENT_WATCH_TICKS = 40;
    private static String lastLogKey;
    private static long lastLogTick;
    private static String lastInactiveWhy;

    /** At most once per 20 ticks for the same key (BloodCampFeature.logRefusal's shape). */
    private static void logRated(String key, String fmt, Object... args) {
        long now = com.killer560.hub.util.SessionRecorderSink.tick();
        if (key.equals(lastLogKey) && now - lastLogTick < 20) {
            return;
        }
        lastLogKey = key;
        lastLogTick = now;
        LOGGER.info(fmt, args);
    }

    private static String fmt2(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    /** Why the aura is not active, in plain words - read-only. */
    private static String inactiveWhy(Minecraft client, DungeonExtrasConfig cfg) {
        if (!cfg.isBreakerAuraEnabled()) {
            return "switched off";
        }
        if (cfg.isBreakerAuraEditMode()) {
            return "Breaker Aura edit mode on";
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            return "no player/level/gameMode";
        }
        if (!DungeonState.isInDungeon()) {
            return "not in a dungeon";
        }
        if (!inBoss()) {
            // A constant, not a concatenation: this runs every tick while the aura is on in a dungeon outside a boss,
            // and inBoss() false already means both flags are false.
            return "not in a boss (bossPhase=false, mapBoss=false)";
        }
        return "active";
    }

    /**
     * Where every pick stands right now, for the idle line - read-only, and only built when that line is about to be
     * written (on a change of reason), never every tick.
     */
    private static String pickCensus(LocalPlayer player, ClientLevel level, double reach) {
        int total = 0, unloaded = 0, air = 0, recent = 0, far = 0, invalid = 0, ok = 0;
        double nearest = Double.MAX_VALUE;
        String nearestPos = "-";
        Vec3 eye = player.getEyePosition();
        double reachSq = reach * reach;
        for (BlockPos pos : selectedBlocks()) {
            total++;
            if (!level.isLoaded(pos)) {
                unloaded++;
                continue;
            }
            if (level.getBlockState(pos).isAir()) {
                air++;
                continue;
            }
            double d = eyeToBlockSq(eye, pos);
            if (d < nearest) {
                nearest = d;
                nearestPos = pos.toShortString();
            }
            if (RECENT.containsKey(pos)) {
                recent++;
            } else if (d > reachSq) {
                far++;
            } else if (!isValidTarget(level, pos)) {
                invalid++;
            } else {
                ok++;
            }
        }
        return "picks=" + total + " unloaded=" + unloaded + " alreadyAir=" + air + " recentlyTried=" + recent
                + " outOfReach=" + far + " invalid/protected=" + invalid + " eligible=" + ok + " reach=" + fmt2(reach)
                + " nearest=" + nearestPos + (nearest == Double.MAX_VALUE ? "" : " at " + fmt2(Math.sqrt(nearest)));
    }

    /** One tick of the outcome watch: the server's answer to each block sent, read from the client's copy. */
    private static void watchSent(ClientLevel level) {
        if (SENT_WATCH.isEmpty() || level == null) {
            return;
        }
        long now = com.killer560.hub.util.SessionRecorderSink.tick();
        var it = SENT_WATCH.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            long sentAt = e.getValue()[0];
            boolean zeroPing = e.getValue()[1] == 1L;
            long age = now - sentAt;
            if (!level.isLoaded(pos)) {
                LOGGER.info("[BreakerAura] outcome unknown: pos={} chunk unloaded {} tick(s) after the START", pos.toShortString(), age);
                it.remove();
                continue;
            }
            BlockState st = level.getBlockState(pos);
            if (!zeroPing && st.isAir()) {
                LOGGER.info("[BreakerAura] outcome: pos={} gone {} tick(s) after the START (server's block update)",
                        pos.toShortString(), age);
                it.remove();
            } else if (zeroPing && !st.isAir()) {
                LOGGER.info("[BreakerAura] outcome: pos={} PUT BACK as {} {} tick(s) after the zero-ping START - the"
                        + " server refused the break", pos.toShortString(), st.getBlock().getName().getString(), age);
                it.remove();
            } else if (age >= SENT_WATCH_TICKS) {
                LOGGER.info("[BreakerAura] outcome: pos={} after {} tick(s): {}", pos.toShortString(), age,
                        zeroPing ? "still air (zero-ping prediction held, the server agreed)"
                                : "STILL " + st.getBlock().getName().getString() + " - the server never broke it");
                it.remove();
            }
        }
    }

    // Auto Swap: a slot change and a break never share a tick, so the swap arms a configurable delay and the first
    // break only goes out once it has run down.
    private static int swappedFromSlot = -1;
    /** The slot Auto Swap put the breaker in; a hand moved off it by anything else is not swapped back. */
    private static int swappedToSlot = -1;
    private static int swapArmedTicks = 0;
    /** Blocks sent so far in the current Multi Break run (back to back, one a tick); 0 between runs. */
    private static int multiBreakRun = 0;
    private static int idleSinceSwapTicks = 0;
    private static boolean warnedNoBreakerInHotbar = false;

    private BreakerAuraFeature() {
    }

    private static void resetState() {
        RECENT.clear();
        RECENT_SEQ.clear();
        lastSkipReason = null;
        lastLoreCharges = -1;
        swappedFromSlot = -1;
        swapArmedTicks = 0;
        idleSinceSwapTicks = 0;
        warnedNoBreakerInHotbar = false;
        if (!SENT_WATCH.isEmpty()) {
            LOGGER.info("[BreakerAura] state reset: {} sent block(s) still awaiting an outcome dropped from the watch",
                    SENT_WATCH.size());
        }
        SENT_WATCH.clear(); // logging-only state
    }

    //
    // Census of wasted ticks: the ceiling is 20 breaks a second (one automated interaction per client tick). Counts
    // every tick the aura was live with something to break and says where each went, every five seconds, only while working.
    private static long censusFrom;
    private static int cTicks, cSent, cGate, cAim, cWindow, cNoFace, cCooldown, cSwapWait, cOutOfReach, cObsidian;

    /** How far ahead of him a block is, along the way he is moving (negative = behind). */
    private static double ahead(BlockPos pos, Vec3 feet, double dirX, double dirZ) {
        return (pos.getX() + 0.5 - feet.x) * dirX + (pos.getZ() + 0.5 - feet.z) * dirZ;
    }

    /**
     * Is this block in the corridor he is walking down? Half his body (0.3) plus half a block (0.5), rounded up a
     * little, and it has to be in front of him rather than behind.
     */
    private static boolean inTheWay(BlockPos pos, Vec3 feet, double dirX, double dirZ) {
        double dx = pos.getX() + 0.5 - feet.x;
        double dz = pos.getZ() + 0.5 - feet.z;
        if (dx * dirX + dz * dirZ < -0.5) {
            return false; // behind him
        }
        return Math.abs(dx * dirZ - dz * dirX) <= 0.9; // sideways distance from the line he is walking
    }

    /** Ticks in a row a pick in reach waited for a look (reset by any aim or dig); at {@link #URGENT_AFTER_TICKS} the
     *  aim may leave his walk (BreakerAim.aim). */
    private static int aimWaits;
    private static long aimWaitTick;
    private static final int URGENT_AFTER_TICKS = 10;

    private static boolean urgent(List<BlockPos> order, Vec3 feet, double dirX, double dirZ) {
        if (aimWaits >= URGENT_AFTER_TICKS && com.killer560.hub.util.SessionRecorderSink.tick() - aimWaitTick <= 1) {
            return true;
        }
        for (BlockPos p : order) {
            if (inHisWay(p, feet, dirX, dirZ)) {
                return true;
            }
        }
        return false;
    }

    /** A pick his body will run into: ahead within his width along the way he moves, at his body's height; or any pick
     *  while his keys push him and he gets nowhere (pressed against it). */
    private static boolean inHisWay(BlockPos pos, Vec3 feet, double dirX, double dirZ) {
        if (pos.getY() + 1 <= feet.y || pos.getY() >= feet.y + 1.8) {
            return false;
        }
        if (Double.isNaN(dirX)) {
            return true;
        }
        double dx = pos.getX() + 0.5 - feet.x;
        double dz = pos.getZ() + 0.5 - feet.z;
        return dx * dirX + dz * dirZ > 0 && Math.abs(dx * dirZ - dz * dirX) < 0.8;
    }

    private static void census(String bucket) {
        cTicks++;
        switch (bucket) {
            case "sent" -> cSent++;
            case "gate" -> cGate++;
            case "aim" -> cAim++;
            case "window" -> cWindow++;
            case "face" -> cNoFace++;
            case "cooldown" -> cCooldown++;
            case "swap" -> cSwapWait++;
            case "obsidian" -> cObsidian++;
            default -> cOutOfReach++;
        }
        long now = System.currentTimeMillis();
        if (censusFrom == 0) {
            censusFrom = now;
            return;
        }
        if (now - censusFrom < 5_000L) {
            return;
        }
        double secs = (now - censusFrom) / 1000.0;
        if (cSent > 0 || cGate > 0 || cAim > 0 || cWindow > 0 || cObsidian > 0) {
            LOGGER.info("[DungeonExtras] Breaker Aura {} tick(s) over {}s: {} sent ({} a second, ceiling 20)"
                            + " | {} gate gave the tick away | {} aiming or waiting on a look | {} another dig had the"
                            + " server tick | {} no face | {} cooldown | {} waiting on the swap"
                            + " | {} holding an obsidian dig | {} nothing in reach",
                    cTicks, String.format("%.1f", secs), cSent, String.format("%.1f", cSent / secs),
                    cGate, cAim, cWindow, cNoFace, cCooldown, cSwapWait, cObsidian, cOutOfReach);
        }
        censusFrom = now;
        cTicks = cSent = cGate = cAim = cWindow = cNoFace = cCooldown = cSwapWait = cOutOfReach = cObsidian = 0;
    }

    private static void skip(String reason) {
        if (!reason.equals(lastSkipReason)) {
            lastSkipReason = reason;
            LOGGER.info("[DungeonExtras] Breaker Aura idle: {}", reason);
        }
    }

    /**
     * The pick key: look at a block and press it to mark it for breaking; press it again on a marked block to unmark it.
     * <p>
     * Does nothing while the aura is switched off or a screen is open, so a stray press or typing cannot mark blocks.
     */
    private static void tickSelectKey(Minecraft client) {
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        int key = cfg.getBreakerAuraSelectKey();
        if (!cfg.isBreakerAuraEnabled() || McCompat.screen(client) != null || client.player == null || client.level == null || client.getWindow() == null) {
            selectKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), key);
        boolean pressed = down && !selectKeyWasDown;
        selectKeyWasDown = down;
        if (!pressed) {
            return;
        }
        if (!(client.hitResult instanceof BlockHitResult hit)) {
            LOGGER.info("[BreakerAura] pick key pressed: not looking at a block (hit={})",
                    client.hitResult == null ? "none" : client.hitResult.getType());
            ModChat.send("Breaker Aura", ModChat.text("Look at a block to pick it."));
            return;
        }
        BlockPos pos = hit.getBlockPos();
        if (client.level.getBlockState(pos).isAir()) {
            LOGGER.info("[BreakerAura] pick key pressed: pos={} is air, nothing picked", pos.toShortString());
            return;
        }
        BreakerAuraStore store = BreakerAuraStore.getInstance();
        String k = key(pos);
        if (store.removePick(k)) {
            store.save();
            pickChat("Unpicked ", pos, store);
            return;
        }
        if (!isValidTarget(client.level, pos)) {
            BlockState bs = client.level.getBlockState(pos);
            LOGGER.info("[BreakerAura] pick refused: pos={} block={} reason={}", pos.toShortString(),
                    bs.getBlock().getName().getString(),
                    bs.hasBlockEntity() ? "has a block entity" : BLACKLIST.contains(bs.getBlock()) ? "blacklisted block"
                            : bs.getDestroySpeed(client.level, pos) < 0f ? "unbreakable"
                            : "protected by BreakerGuard (Fairy room or secret)");
            ModChat.send("Breaker Aura", ModChat.text("That one cannot be broken - "),
                    ModChat.value(client.level.getBlockState(pos).getBlock().getName().getString()));
            return;
        }
        if (!store.addPick(k)) {
            // Only the cap can refuse here (the key is well-formed and was not picked): say so instead of "Picked".
            ModChat.send("Breaker Aura", ModChat.text("Pick limit reached ("), ModChat.value(String.valueOf(BreakerAuraStore.MAX_PICKED)),
                    ModChat.text(") - unpick a block first."));
            return;
        }
        store.save();
        pickChat("Picked ", pos, store);
    }

    private static void pickChat(String verb, BlockPos pos, BreakerAuraStore store) {
        ModChat.send("Breaker Aura", ModChat.text(verb), ModChat.value(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()),
                ModChat.dim(" (" + store.pickedKeys().size() + " picked)"));
    }

    /**
     * Draw the picked blocks. Outlined by default; Fill / Filled Outline and the through-walls Waypoint display are
     * settings. Only in a dungeon, and only while Breaker Aura is switched on or the list is being edited.
     */
    static void onWorldRender(net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext context) {
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        // Being in a dungeon is the real condition: elsewhere this would walk up to MAX_PICKED (4000) blocks a frame for nothing.
        if (!com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return;
        }
        // Drawn only when the feature is ON, or when the list is being edited.
        if (!cfg.isBreakerAuraEnabled() && !cfg.isBreakerAuraEditMode()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return;
        }
        double reachSq = cfg.getBreakerAuraReach() * cfg.getBreakerAuraReach();
        Vec3 eye = client.player.getEyePosition();
        // HIGHLIGHT is depth-tested, every loaded pick. WAYPOINT draws through walls and is culled to the render distance
        // (horizontal, from the camera). Both culls come BEFORE any world lookup or copy: a config holds up to MAX_PICKED.
        boolean waypoint = cfg.getBreakerAuraDisplay() == DungeonExtrasConfig.BreakerDisplay.WAYPOINT;
        DungeonExtrasConfig.BreakerStyle style = cfg.getBreakerAuraStyle();
        List<BlockPos> picks = selectedBlocks();
        AABB[] allBoxes = selectedBoxesCache;
        AABB[] cull = selectedCullCache;
        int n = picks.size();
        if (n == 0) {
            return;
        }
        net.minecraft.client.renderer.culling.Frustum view = WorldRenderUtils.cullFrustum(context);
        Vec3 cam = com.killer560.hub.compat.McRender.cameraPos(context);
        double maxH = client.options.getEffectiveRenderDistance() * 16.0;
        double maxHSq = maxH * maxH;
        if (renderScratch.length < n) {
            renderScratch = new int[Math.max(n, renderScratch.length * 2)];
        }
        int[] vis = renderScratch;
        int count = 0;
        for (int i = 0; i < n; i++) {
            if (view != null && !view.isVisible(cull[i])) {
                continue;
            }
            BlockPos pos = picks.get(i);
            if (waypoint) {
                double dx = pos.getX() + 0.5 - cam.x;
                double dz = pos.getZ() + 0.5 - cam.z;
                if (dx * dx + dz * dz > maxHSq) {
                    continue;
                }
            }
            if (!client.level.isLoaded(pos) || client.level.getBlockState(pos).isAir()) {
                continue;
            }
            // Brighter once it is close enough to actually be broken, so the reach is visible too. In reach is
            // stored as the index, out of reach as its complement (~i < 0), so no second array is needed.
            vis[count++] = eyeToBlockSq(eye, pos) <= reachSq ? i : ~i;
        }
        if (count == 0) {
            return;
        }
        // A COPY for the draw callbacks: on 26.2 inCameraSpace runs them later in the frame, after a tick may have
        // rebuilt the pick cache (docs/LESSONS.md, the inCameraSpace live-list entry). Exactly-sized, once a frame.
        AABB[] boxes = new AABB[count];
        float[] rgba = new float[count * 4];
        BlockPos[] precise = cfg.isBreakerAuraPrecise() ? new BlockPos[count] : null;
        for (int j = 0; j < count; j++) {
            int v = vis[j];
            boolean inReach = v >= 0;
            boxes[j] = allBoxes[inReach ? v : ~v];
            if (precise != null) precise[j] = picks.get(inReach ? v : ~v);
            int c = j * 4;
            rgba[c] = 1.0f;
            rgba[c + 1] = inReach ? 0.55f : 0.30f;
            rgba[c + 2] = 0.0f;
            rgba[c + 3] = inReach ? 0.95f : 0.55f;
        }
        drawPickBoxes(context, boxes, precise, rgba, count, waypoint, style);
    }

    /**
     * The picked-block draw, shared with Auto Routes' breaker node display ({@code AutoRoutesRenderer}): fill first,
     * then outline - two flat passes, never interleaved per box (SecretWaypointsRenderer's crash note). A fill alone is
     * stronger than one under an outline, so the block stays readable either way. {@code waypoint} draws through walls.
     * The arrays must be fresh for this frame (see {@link WorldRenderUtils#renderOutlineBoxes}).
     * {@code precise}: each box's block for Precise Outline, or null for the plain boxes.
     */
    public static void drawPickBoxes(net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext context,
                                     AABB[] boxes, BlockPos[] precise, float[] rgba, int count, boolean waypoint,
                                     DungeonExtrasConfig.BreakerStyle style) {
        if (style != DungeonExtrasConfig.BreakerStyle.OUTLINE) {
            float alpha = style == DungeonExtrasConfig.BreakerStyle.FILL ? 0.45f : 0.30f;
            if (precise == null) {
                WorldRenderUtils.renderFilledBoxes(context, boxes, rgba, count, alpha, waypoint);
            } else {
                fillShapes(context, boxes, precise, rgba, count, alpha, waypoint);
            }
        }
        if (style == DungeonExtrasConfig.BreakerStyle.FILL) {
            return;
        }
        if (precise == null) {
            WorldRenderUtils.renderOutlineBoxes(context, boxes, rgba, count, 2.0f, waypoint);
            return;
        }
        com.killer560.hub.compat.McRender.inCameraSpace(context,
                waypoint ? com.killer560.hub.util.EspTypes.LINES_THRU : com.killer560.hub.util.EspTypes.LINES, (pose, buf) -> {
                    for (int i = 0; i < count; i++) {
                        com.killer560.hub.util.BlockOutline.lines(pose, buf, precise[i], boxes[i],
                                rgba[i * 4], rgba[i * 4 + 1], rgba[i * 4 + 2], rgba[i * 4 + 3], 2.0f);
                    }
                });
    }

    /** The fill over each block's own shape: one box per part of it, in the block's color. */
    private static void fillShapes(net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext context,
                                   AABB[] boxes, BlockPos[] precise, float[] rgba, int count, float alpha, boolean waypoint) {
        ClientLevel level = Minecraft.getInstance().level;
        List<AABB> parts = new ArrayList<>(count);
        float[] colors = new float[count * 4];
        for (int i = 0; i < count; i++) {
            com.killer560.hub.util.BlockOutline shape = com.killer560.hub.util.BlockOutline.of(level, precise[i]);
            for (AABB part : shape == null ? new AABB[]{boxes[i]} : shape.boxes()) {
                if (colors.length < (parts.size() + 1) * 4) colors = java.util.Arrays.copyOf(colors, colors.length * 2);
                System.arraycopy(rgba, i * 4, colors, parts.size() * 4, 4);
                parts.add(part);
            }
        }
        WorldRenderUtils.renderFilledBoxes(context, parts.toArray(new AABB[0]), colors, parts.size(), alpha, waypoint);
    }

    /** Render-thread scratch for the indices that survive the cull (negative = out of reach); reused, not per frame. */
    private static int[] renderScratch = new int[64];

    private static String key(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    private static BlockPos parse(String k) {
        String[] a = k.split(",");
        if (a.length != 3) {
            return null;
        }
        try {
            return new BlockPos(Integer.parseInt(a[0].trim()), Integer.parseInt(a[1].trim()),
                    Integer.parseInt(a[2].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // The picked set only changes on a pick, unpick, clear or config switch, so the parsed result is cached, invalidated on
    // BreakerAuraStore's VERSION counter (identity alone is not enough: a config switch reloads INTO the same store slot).
    private static int selectedBlocksCacheVersion = -1;
    private static List<BlockPos> selectedBlocksCache = List.of();
    /** The drawn box of each pick, same order as {@link #selectedBlocksCache}, built with it. Immutable once published, so a draw callback may hold them. */
    private static AABB[] selectedBoxesCache = new AABB[0];
    /** Each of {@link #selectedBoxesCache} grown for the frustum test, built with it. */
    private static AABB[] selectedCullCache = new AABB[0];

    /** Every picked block IN THE ACTIVE CONFIG, for the renderer and the planner. */
    public static List<BlockPos> selectedBlocks() {
        int v = BreakerAuraStore.version();
        if (v != selectedBlocksCacheVersion) {
            List<BlockPos> out = new ArrayList<>();
            for (String k : BreakerAuraStore.getInstance().pickedKeys()) {
                BlockPos p = parse(k);
                if (p != null) {
                    out.add(p);
                }
            }
            AABB[] boxes = new AABB[out.size()];
            AABB[] cull = new AABB[boxes.length];
            for (int i = 0; i < boxes.length; i++) {
                boxes[i] = new AABB(out.get(i)).inflate(0.002);
                cull[i] = boxes[i].inflate(WorldRenderUtils.CULL_MARGIN);
            }
            selectedBoxesCache = boxes;
            selectedCullCache = cull;
            selectedBlocksCache = out;
            selectedBlocksCacheVersion = v;
        }
        return selectedBlocksCache;
    }

    /** Forget every pick in the active config - the tab's button and {@code /breakeraura clear}. */
    public static int clearSelection() {
        BreakerAuraStore store = BreakerAuraStore.getInstance();
        int n = store.clear();
        store.save();
        return n;
    }

    /**
     * Put the breaker in his hand and start the settling window. A slot change cannot be followed by a break on the
     * same tick (the server has to see the held item change first), so THIS tick is the first tick of the wait,
     * hence the minus one.
     */
    private static void armSwap(LocalPlayer player, DungeonExtrasConfig cfg, int selected, int breakerSlot) {
        if (swappedFromSlot < 0) {
            swappedFromSlot = selected;
        }
        swappedToSlot = breakerSlot;
        // START_CLIENT_TICK, so HotbarSelect sends it now, ahead of this tick's movement packet. Were it ever called
        // outside a tick the slot would go out at the start of the next one, so that tick waits too: no dig shares a
        // tick with a deferred swap.
        boolean deferred = !HotbarSelect.inTick();
        HotbarSelect.select(Minecraft.getInstance(), player, breakerSlot);
        swapArmedTicks = Math.max(0, cfg.getBreakerAuraSwapDelayTicks() - 1) + (deferred ? 1 : 0);
        LOGGER.info("[DungeonExtras] Breaker Aura swapped {} -> {} for the breaker, first break in {} tick(s).",
                selected, breakerSlot, swapArmedTicks);
    }

    /**
     * Squared distance from the eye to the NEAREST POINT OF THE BLOCK, which is what the server measures a break
     * against, not to its center (up to half a block further on each axis, so a wall approached from the side and
     * below would be called out of range while the server allows it).
     */
    private static double eyeToBlockSq(Vec3 eye, BlockPos pos) {
        double cx = Math.max(pos.getX(), Math.min(eye.x, pos.getX() + 1.0));
        double cy = Math.max(pos.getY(), Math.min(eye.y, pos.getY() + 1.0));
        double cz = Math.max(pos.getZ(), Math.min(eye.z, pos.getZ() + 1.0));
        double dx = eye.x - cx;
        double dy = eye.y - cy;
        double dz = eye.z - cz;
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean isPicked(BlockPos pos) {
        return BreakerAuraStore.getInstance().isPicked(key(pos));
    }

    static void onClientTick(Minecraft client) {
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        // Edit Mode ends by itself when he leaves the world it was turned on in, so a forgotten Edit Mode never leaves
        // the picks drawn while the aura is off.
        if (cfg.isBreakerAuraEditMode()) {
            if (editLevel == null) {
                editLevel = client.level;
            } else if (client.level != editLevel) {
                editLevel = null;
                cfg.setBreakerAuraEditMode(false);
                cfg.save();
                LOGGER.info("[BreakerAura] Edit Mode turned off: left the world it was turned on in");
            }
        } else {
            editLevel = null;
        }
        if (!PENDING.isEmpty()) {
            expirePending(client);
        }
        // Picking comes first (it does nothing while the aura is off).
        if (!cfg.isBreakerAuraRespectEditMode() || !isRouteEditModeActive()) {
            tickSelectKey(client);
        }
        // EDIT MODE breaks nothing: picking above still runs, but the aura stands down so blocks can be added and
        // removed from a wall without it disappearing.
        boolean active = cfg.isBreakerAuraEnabled() && !cfg.isBreakerAuraEditMode()
                && client.player != null && client.level != null
                && client.gameMode != null && DungeonState.isInDungeon() && inBoss();
        if (active != wasActive) {
            wasActive = active;
            LOGGER.info("[DungeonExtras] Breaker Aura {}.", active ? "active" : "inactive");
            LOGGER.info("[BreakerAura] {}: why={} reach={} cooldown={} multiBreak={} zeroPing={} autoSwap={} picks={}"
                            + " tick={}", active ? "active" : "inactive", inactiveWhy(client, cfg),
                    fmt2(cfg.getBreakerAuraReach()), cfg.getBreakerAuraCooldownTicks(), cfg.isBreakerAuraMultiBreak(),
                    cfg.isBreakerAuraZeroPing(), cfg.isBreakerAuraAutoSwap(), selectedBlocks().size(),
                    com.killer560.hub.util.SessionRecorderSink.tick());
            if (!active) {
                OBSIDIAN.abandon(client, "Breaker Aura inactive");
                restoreSlot(client, "turned off");
            }
            resetState();
        }
        // His walk is his own whatever the aura aimed last tick (BreakerAim: yaw back to his view before he moves).
        BreakerAim.startTick(client, active);
        if (!active) {
            // Only on a change of reason: "switched off" is the normal state and must not repeat every tick.
            String why = inactiveWhy(client, cfg);
            if (!why.equals(lastInactiveWhy)) {
                lastInactiveWhy = why;
                LOGGER.info("[BreakerAura] inactive: {}", why);
            }
            return;
        }
        lastInactiveWhy = null;
        watchSent(client.level);
        // Placing route nodes means right-clicking blocks next to you, which the aura would chew through. Auto Routes
        // owns the only real edit mode in the mod; AP3 has none.
        if (cfg.isBreakerAuraRespectEditMode() && isRouteEditModeActive()) {
            OBSIDIAN.abandon(client, "Auto Routes edit mode");
            restoreSlot(client, "edit mode");
            skip("Auto Routes edit mode is active");
            return;
        }
        if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            // Mirrors ActionGate's WORLD rule (container screens only, not this mod's own menu),
            // but cheaper, and it keeps the swap-back from firing mid-menu.
            OBSIDIAN.abandon(client, "a container screen opened");
            skip("a container screen is open");
            return;
        }
        if (!(client.gameMode instanceof MultiPlayerGameModeInvoker invoker)) {
            skip("startPrediction invoker not applied");
            return;
        }
        LocalPlayer player = client.player;
        ClientLevel level = client.level;

        // An obsidian dig under way holds the hand until the server answers (ObsidianDig): its swing every tick, its
        // STOP when the client's progress is full, and nothing else sent meanwhile. Its charge was spent on its START.
        if (OBSIDIAN.active()) {
            double r = cfg.getBreakerAuraReach();
            // A STOP or restarted START is judged on the look (RotationBreak): a server teleport turns the body off the
            // block mid-dig, so it waits while the look is turned back.
            BlockPos dug = OBSIDIAN.target();
            com.killer560.hub.dungeonbreaker.ObsidianDig.Result res = OBSIDIAN.tick(client, player, r * r,
                    () -> {
                        if (com.killer560.hub.util.DigWindow.handDigsThisTick(client)) {
                            return false;
                        }
                        if (!BreakerAim.digReady(player, dug)) {
                            BreakerAim.aimFor(client, player, dug, false);
                            return false;
                        }
                        return ActionGate.tryAct(ActionGate.Actor.BREAKER_AURA);
                    }, null);
            if (res == com.killer560.hub.dungeonbreaker.ObsidianDig.Result.RUNNING) {
                lastSkipReason = null;
                idleSinceSwapTicks = 0;
                BreakerAim.keep(); // its STOP is judged on the look too
                census("obsidian");
                return;
            }
            LOGGER.info("[BreakerAura] obsidian dig ended: result={} tick={} - back to picking targets this tick", res,
                    com.killer560.hub.util.SessionRecorderSink.tick());
        }

        int breakerSlot = findBreakerHotbarSlot(player);
        int selected = player.getInventory().getSelectedSlot();
        boolean autoSwap = cfg.isBreakerAuraAutoSwap();
        if (autoSwap && breakerSlot < 0) {
            // "If the breaker is not in the hotbar at all, do nothing and say so once - never rummage the inventory."
            if (!warnedNoBreakerInHotbar) {
                warnedNoBreakerInHotbar = true;
                ModChat.send("Breaker Aura", ModChat.text("Auto Swap is on but there is no "),
                        ModChat.value("Dungeon Breaker"), ModChat.text(" in your hotbar - leaving your hand alone."));
            }
            // The breaker running out of charges mid-run lands here, so this is also where the hand has to go
            // back - otherwise Auto Swap leaves you holding a spent breaker for the rest of the floor.
            restoreSlot(client, "no Dungeon Breaker with charges left in the hotbar");
            skip("auto swap on, no Dungeon Breaker in the hotbar");
            return;
        }
        // Without Auto Swap the breaker has to already be in the main hand, exactly as before.
        ItemStack source = autoSwap && breakerSlot >= 0 ? player.getInventory().getItem(breakerSlot) : player.getMainHandItem();
        int charges = com.killer560.hub.dungeonbreaker.BreakerCharges.charges(source);
        if (charges != lastLoreCharges) {
            LOGGER.info("[BreakerAura] tracked charges: {} -> {} slot={} tick={}",
                    lastLoreCharges, charges, autoSwap && breakerSlot >= 0 ? breakerSlot : selected,
                    com.killer560.hub.util.SessionRecorderSink.tick());
            lastLoreCharges = charges;
        }
        int available = charges;
        if (available <= 0) {
            skip(charges <= 0
                    ? (autoSwap ? "no Dungeon Breaker charges in the hotbar" : "no Dungeon Breaker charges in main hand")
                    : "no charges left");
            return;
        }

        long now = System.currentTimeMillis();
        // A dig is sent again only once the server has answered it: on a fixed timer a busy server's answer was still
        // on its way and the block was dug again after it broke, which GrimAC flags as AirLiquidBreak. The server acks a
        // dig's sequence once handled, so a block still standing after the ack was really refused.
        boolean blinkHeld = !RECENT.isEmpty() && com.killer560.hub.blink.BlinkCharge.blockChangesHeld();
        RECENT.entrySet().removeIf(e -> {
            long age = now - e.getValue();
            if (age <= RETRY_MS) {
                return false;
            }
            Integer seq = RECENT_SEQ.get(e.getKey());
            // Blink Charge holding a block change: the ack came but the break it answers may be the held one, so a dig
            // again would go on a block the server has broken (experimental RotationBreak).
            boolean due = (seq == null || seq < 0 || com.killer560.hub.util.ChestWindows.acked(seq)) && !blinkHeld
                    || age > RETRY_FALLBACK_MS;
            if (due) {
                RECENT_SEQ.remove(e.getKey());
            }
            return due;
        });

        // PICKED BLOCKS ONLY: what breaks is exactly what was picked, inside the normal Reach (to the side, ahead, or
        // the block being stood on).
        double reach = cfg.getBreakerAuraReach();
        List<BlockPos> targets = collectPickedTargets(player, level, reach, now);
        // Blink Charge groups his breaks that come back close together into one catch-up (BlinkCharge.catchUpForOwnBreak).
        com.killer560.hub.blink.BlinkCharge.ownDigsComing(!targets.isEmpty());

        // ARMED ON APPROACH, not on arrival: a swap cannot be followed by a break on the same tick, so the widened radius spends
        // the settling window while walking in. It decides ONE thing, whether to arm the hand early; idle is judged on the real
        // reach, so Swap Back still fires on its own timer.
        List<BlockPos> approaching = targets.isEmpty() && autoSwap && selected != breakerSlot
                ? collectPickedTargets(player, level, reach + PRE_SWAP_REACH_MARGIN, now)
                : targets;

        if (targets.isEmpty()) {
            String idleWhy = approaching.isEmpty()
                    ? "no picked blocks in reach"
                    : "breaker coming to hand, a picked block is nearly in reach";
            if (!idleWhy.equals(lastSkipReason)) {
                // Built only on a change of reason, so the full pick walk is not paid every idle tick.
                LOGGER.info("[BreakerAura] idle: {} | {} | charges={} available={} cooldown={} swapArmed={} tick={}",
                        idleWhy, pickCensus(player, level, reach), charges, available, cooldownTicks, swapArmedTicks,
                        com.killer560.hub.util.SessionRecorderSink.tick());
            }
            skip(idleWhy);
            // The cooldown is the gap between two breaks, and a tick with nothing to break is part of that gap.
            // It is decremented before the idle return so it cannot freeze while idle.
            if (cooldownTicks > 0) {
                cooldownTicks--;
            }
            census(approaching.isEmpty() ? "reach" : "swap");
            // Arm the hand while he is still walking in, so the settling window is spent before he arrives and
            // the break can go out on the very tick the block comes into reach.
            if (!approaching.isEmpty() && swapArmedTicks <= 0) {
                armSwap(player, cfg, selected, breakerSlot);
            } else if (swapArmedTicks > 0) {
                swapArmedTicks--;
            }
            if (autoSwap && swappedFromSlot >= 0 && cfg.isBreakerAuraSwapBack()
                    && ++idleSinceSwapTicks >= cfg.getBreakerAuraSwapBackIdleTicks()) {
                restoreSlot(client, "no picked block left in reach");
            }
            return;
        }
        lastSkipReason = null;
        idleSinceSwapTicks = 0;

        if (autoSwap && selected != breakerSlot) {
            // Also while a swap is still armed: his own hotbar change undid it, and the settling count only runs with the
            // breaker in hand, so waiting here left the aura stuck for good (1110-fhb-breaker-autoswap-swap).
            armSwap(player, cfg, selected, breakerSlot);
            return;
        }
        if (swapArmedTicks > 0) {
            // Settling window after a slot change; the break goes out once the server has plausibly seen the swap.
            swapArmedTicks--;
            census("swap");
            LOGGER.debug("[BreakerAura] held: settling after the swap, {} tick(s) left, {} target(s) in reach",
                    swapArmedTicks, targets.size());
            return;
        }
        if (cooldownTicks > 0) {
            cooldownTicks--;
            census("cooldown");
            LOGGER.debug("[BreakerAura] held: cooldown, {} tick(s) left, {} target(s) in reach", cooldownTicks,
                    targets.size());
            return;
        }

        // ONE dig a tick, whatever Multi Break says (GrimAC's experimental MultiBreak flags a second dig before the server's
        // next tick packet). Multi Break means consecutive ticks with no cooldown; OFF waits the cooldown after each. Blocks in
        // his way go first, ordered by how far AHEAD they are (the hole opens at his feet), then nearest-first; standing still
        // it is plain nearest-first.
        boolean multiBreak = cfg.isBreakerAuraMultiBreak();
        // Burst Multi Break (owner exception, flags GrimAC's experimental MultiBreak, and RotationBreak on an unaimed
        // pick; its label says so): everything in reach this tick, charges the only limit, no aim, no DigWindow hold,
        // the cooldown after each burst.
        boolean burst = cfg.isBreakerAuraBurstMultiBreak();
        int allowed = burst ? available : 1;
        Vec3 feet = player.position();
        Vec3 vel = player.getDeltaMovement();
        double speed = Math.hypot(vel.x, vel.z);
        final double dirX;
        final double dirZ;
        if (speed > 0.05) {
            dirX = vel.x / speed;
            dirZ = vel.z / speed;
        } else {
            dirX = Double.NaN; // standing still: nothing is "ahead", so the order stands
            dirZ = Double.NaN;
        }
        List<BlockPos> order = new ArrayList<>(targets);
        order.sort((a, b) -> {
            if (!Double.isNaN(dirX)) {
                int ia = inTheWay(a, feet, dirX, dirZ) ? 0 : 1;
                int ib = inTheWay(b, feet, dirX, dirZ) ? 0 : 1;
                if (ia != ib) {
                    return Integer.compare(ia, ib);
                }
                if (ia == 0) {
                    return Double.compare(ahead(a, feet, dirX, dirZ), ahead(b, feet, dirX, dirZ));
                }
            }
            return Double.compare(Vec3.atCenterOf(a).distanceToSqr(feet),
                    Vec3.atCenterOf(b).distanceToSqr(feet));
        });
        int sent = 0;
        boolean gateRefused = false;
        // ONE claim for the whole tick. The gate still makes the aura take its turn among the other actors and stand
        // down for a screen, a teleport, a world swap or a higher-priority actor; having won the tick it sends one break.
        if (!burst && !order.isEmpty() && (!com.killer560.hub.util.DigWindow.open()
                || com.killer560.hub.util.DigWindow.handDigsThisTick(client))) {
            // Something already dug (or queued a dig for) this server tick - a route's breaker or boom - or his held left
            // click digs in this tick's handleKeybinds, after us. A second block now is GrimAC MultiBreak;
            // it goes next tick (util/DigWindow).
            com.killer560.hub.util.DigWindow.mayDigOrHold(order.get(0));
            logRated("window", "[BreakerAura] held: a dig already went this server tick (GrimAC MultiBreak), {} target(s)"
                    + " in reach, first {}", order.size(), order.get(0).toShortString());
            census("window"); // another dig owns this server tick
            return;
        }
        if (!order.isEmpty() && ActionGate.hisUseGoesThisTick(client)) {
            // His right click goes in this tick's handleKeybinds, after us: any dig before a use_item in one server tick is
            // GrimAC PacketOrderI (type=place/use, digging=true, experimental; 1112-blink-ownbreak-use-nocharge). His click
            // goes first; we dig next tick (ActionGate does the same for his attack click).
            logRated("use", "[BreakerAura] held: his right click goes this tick (GrimAC PacketOrderI), {} target(s) in reach",
                    order.size());
            census("gate");
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.BREAKER_AURA)) {
            gateRefused = true;
            logRated("gate", "[BreakerAura] held: ActionGate refused BREAKER_AURA this tick, {} target(s) in reach,"
                    + " first {}", order.size(), order.isEmpty() ? "-" : order.get(0).toShortString());
            order = List.of();
        }
        if (!order.isEmpty()) {
            LOGGER.debug("[BreakerAura] plan: {} target(s) allowed={} available={} moving={} speed={} first={}",
                    order.size(), allowed, available, !Double.isNaN(dirX), speed, order.get(0).toShortString());
        }
        // AIMED, every dig (GrimAC RotationBreak): only a pick the look the server already has strikes
        // is dug - first in the order above that is - and the look for the next one is set in the same tick (BreakerAim).
        // With none struck, this tick aims (pitch only, or a yaw turn while he is not walking) and digs nothing.
        List<BlockPos> inReach = order;
        // A pick he will walk into (or one he presses against, or one waiting 10 ticks) is struck with a look off his
        // walk when no walk-keeping look reaches it.
        // Burst digs every pick in reach on whatever look he has, as before d2da5856.
        boolean urgent = !burst && urgent(order, feet, dirX, dirZ);
        boolean trigger = cfg.isBreakerAuraTriggerbot();
        if (!burst && !order.isEmpty()) {
            BlockPos ready = null;
            for (BlockPos p : order) {
                if (BreakerAim.digReady(player, p)) {
                    ready = p;
                    break;
                }
            }
            if (ready == null && trigger) {
                skip("Triggerbot: the look the server has is not on the block");
                census("aim");
                return;
            }
            if (ready == null) {
                String how = null;
                BlockPos aimed = null;
                for (BlockPos p : order) {
                    how = BreakerAim.aimFor(client, player, p, urgent);
                    if (how != null) {
                        aimed = p;
                        break;
                    }
                }
                long tickNow = com.killer560.hub.util.SessionRecorderSink.tick();
                aimWaits = aimed == null ? (tickNow - aimWaitTick <= 1 ? aimWaits + 1 : 1) : 0;
                aimWaitTick = tickNow;
                logRated("aim", "[BreakerAura] aim: no pick on the look the server has - {} ({} target(s) in reach)",
                        aimed == null ? "no look that keeps his walk strikes one, waiting " + aimWaits + " tick(s): "
                                + BreakerAim.lastWait()
                                : "aimed " + how + " at " + aimed.toShortString() + ", dug next tick", order.size());
                skip(aimed == null ? "no look that keeps your walk strikes a pick" : "aiming at the next pick");
                census("aim");
                return;
            }
            order = List.of(ready);
            aimWaits = 0;
        }
        for (BlockPos pos : order) {
            if (sent >= allowed) {
                break;
            }
            BlockHitResult hit = hitResult(player, level, pos);
            if (hit == null) {
                logRated("noface " + pos.toShortString(), "[BreakerAura] skip: pos={} block={} - no face (empty"
                        + " outline shape or the clip missed it)", pos.toShortString(),
                        level.getBlockState(pos).getBlock().getName().getString());
                continue;
            }
            if (com.killer560.hub.dungeonbreaker.ObsidianDig.isObsidian(level.getBlockState(pos))) {
                // Obsidian takes time: it is dug ALONE, held until the server breaks it, and never zero-pinged (a
                // client-side hole over obsidian the server still has is a ghost hole). Blocks already sent this tick go
                // first; it starts on a later tick.
                if (sent > 0) {
                    LOGGER.info("[BreakerAura] obsidian deferred: pos={} - {} other block(s) already sent this tick,"
                            + " its dig starts alone on a later tick", pos.toShortString(), sent);
                    continue;
                }
                ForeignBreakerProbe.ours();
                LOGGER.info("[BreakerAura] chose obsidian: pos={} face={} boxDist={} charges={} available={} tick={}"
                                + " - starting a held dig", pos.toShortString(), hit.getDirection(),
                        fmt2(Math.sqrt(eyeToBlockSq(player.getEyePosition(), pos))), charges, available,
                        com.killer560.hub.util.SessionRecorderSink.tick());
                OBSIDIAN.start(client, player, pos, hit.getDirection(), null);
                RECENT.put(pos, now);
                sent++;
                break;
            }
            // Say so before sending, so the outbound probe files this under OURS rather than under whatever other
            // mod happens to be running - see ForeignBreakerProbe.
            ForeignBreakerProbe.ours();
            if (burst) {
                com.killer560.hub.util.DigWindow.burst();
            }
            String blockName = level.getBlockState(pos).getBlock().getName().getString(); // before any prediction
            boolean stands = standsOn(player, pos);
            // Inside a Blink Charge shot the break is predicted at once (the shot's next ticks move him into that spot). A break
            // vanilla would make instantly is predicted as vanilla and GrimAC do; left standing it would stop him where GrimAC
            // has him walking on (Simulation flags).
            boolean vanillaInstant = level.getBlockState(pos).getDestroyProgress(player, level, pos) >= 1.0f;
            boolean predict = cfg.isBreakerAuraZeroPing() || stands || vanillaInstant
                    || com.killer560.hub.blink.BlinkCharge.inShot();
            if (predict && Activities.isRunning("blinkcharge")
                    && level.getBlockState(pos).getDestroyProgress(player, level, pos) < 1.0f) {
                // While Blink Charge holds the ping answers, never predict a break GrimAC does not predict: only an instant break by
                // vanilla rules is set to air at once; a Dungeon Breaker on stone bricks is Hypixel's instant break, not vanilla's,
                // so predicting it walks through a wall GrimAC still has (Simulation flags). Blink's shot pauses at the wall instead.
                predict = false;
                pend(pos.immutable());
            }
            breakBlock(invoker, level, pos, hit.getDirection(), predict);
            LOGGER.info("[BreakerAura] START_DESTROY_BLOCK sent: pos={} block={} face={} seq={} boxDist={} reach={}"
                            + " zeroPing={} standsOn={} predictedAir={} charges={} available={} #{} of {} this tick tick={}",
                    pos.toShortString(), blockName, hit.getDirection(), lastSentSeq,
                    fmt2(Math.sqrt(eyeToBlockSq(player.getEyePosition(), pos))), fmt2(reach),
                    cfg.isBreakerAuraZeroPing(), stands, lastSentPredicted, charges,
                    available - sent, sent + 1, Math.min(allowed, order.size()),
                    com.killer560.hub.util.SessionRecorderSink.tick());
            if (SENT_WATCH.size() < 256) {
                SENT_WATCH.put(pos.immutable(), new long[]{com.killer560.hub.util.SessionRecorderSink.tick(),
                        lastSentPredicted ? 1L : 0L});
            }
            RECENT.put(pos, now);
            RECENT_SEQ.put(pos.immutable(), lastSentSeq);
            sent++;
        }
        if (sent == 0) {
            // Two different reasons, kept apart: the gate handing this tick to a higher-priority actor is throughput,
            // a block with no reachable face is geometry.
            skip(gateRefused ? "the action gate gave this tick to something else"
                    : "no reachable face on any block in reach");
            census(gateRefused ? "gate" : "face");
            return;
        }
        census("sent");
        com.killer560.hub.blink.BlinkCharge.ownDigsComing(targets.size() > sent);
        // The next pick's look rides this tick's movement packet (the dig just sent is still judged on the look the
        // server had: GrimAC tries (lastYaw, lastPitch) too). A pick the current look already strikes needs no turn. Burst
        // never turns him (the old burst did not).
        BlockPos dugNow = order.get(0);
        if (!burst && inReach.stream().anyMatch(p -> !p.equals(dugNow) && BreakerAim.digReady(player, p))) {
            BreakerAim.keep();
        } else if (!burst) {
            for (BlockPos p : inReach) {
                if (!p.equals(dugNow) && BreakerAim.aimFor(client, player, p, urgent) != null) {
                    break;
                }
            }
        }
        // One swing however many went out: a hand swings once a tick whatever it is doing.
        com.killer560.hub.compat.McCompat.swingAttack(player);
        // MINUS ONE, because the wait is checked on a later tick and that check costs a tick of its own (a cooldown of
        // 1 would otherwise mean break, skip, break).
        // Multi Break: no cooldown while blocks of this run are still in reach - the next goes next tick; the cooldown
        // applies once the run is over (nothing else in reach this tick).
        boolean moreInRun = multiBreak && inReach.size() > sent;
        cooldownTicks = moreInRun ? 0 : Math.max(0, cfg.getBreakerAuraCooldownTicks() - 1);
        multiBreakRun = moreInRun ? multiBreakRun + sent : 0;
        LOGGER.info("[BreakerAura] tick done: sent={} of {} target(s) | charges={} | swing | cooldown"
                        + " now {} tick(s) | multiBreak={} run={} | tick={}", sent, targets.size(), charges,
                cooldownTicks, multiBreak, moreInRun ? multiBreakRun : "end", com.killer560.hub.util.SessionRecorderSink.tick());
    }

    /** True while Auto Routes is in its block-placing edit mode. AP3 has no edit mode to ask about (see notes). */
    private static boolean isRouteEditModeActive() {
        try {
            return com.killer560.hub.modules.Modules.installed("autoroutes") && com.killer560.hub.autoroutes.AutoRoutesFeature.isEditMode();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Puts the hand back where Auto Swap found it. No-op unless we are the ones who moved it. */
    private static void restoreSlot(Minecraft client, String why) {
        int back = swappedFromSlot;
        swappedFromSlot = -1;
        swapArmedTicks = 0;
        idleSinceSwapTicks = 0;
        LocalPlayer player = client.player;
        if (back < 0 || back > 8 || player == null || player.connection == null) {
            return;
        }
        int held = player.getInventory().getSelectedSlot();
        // Something else moved the hand off the breaker (Fast Leap to the leap item, his own key): leave it there
        // (a swap back would undo e.g. AP3's leap swap).
        if (held == back || held != swappedToSlot) {
            return;
        }
        HotbarSelect.select(client, player, back);
        LOGGER.info("[DungeonExtras] Breaker Aura swapped back to slot {} ({}).", back, why);
    }

    /** First hotbar slot holding a DUNGEONBREAKER with charges left, or -1. Hotbar only - never the inventory. */
    private static int findBreakerHotbarSlot(LocalPlayer player) {
        return java.util.stream.IntStream.range(0, 9)
                .filter(i -> com.killer560.hub.dungeonbreaker.BreakerCharges.charges(player.getInventory().getItem(i)) > 0).findFirst().orElse(-1);
    }

    /**
     * Is this block holding him up (the box he stands in, lowered a hair, touches it from above)? Such a block is always
     * predicted gone on the tick its dig is sent, as vanilla and GrimAC do for an instant break; left standing, a movement packet
     * in that gap would claim ground over air (GroundSpoof / Simulation). A refused break is put back by the sequence ack.
     */
    private static boolean standsOn(LocalPlayer player, BlockPos pos) {
        return pos.getY() < player.getY() && new AABB(pos).intersects(player.getBoundingBox().move(0.0, -0.05, 0.0));
    }

    /** Digs sent unpredicted while Blink Charge held the answers: the wall is there until the server says not. */
    private static final java.util.Map<BlockPos, Long> PENDING = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long PENDING_MAX_MS = 3000L;

    /**
     * The chunk mesher (any thread) draws a {@link #PENDING} wall as air. Blink Charge holds the server's block change
     * until its ping's answer goes, about a second, but not the break sound, so the block would stand a second after
     * it. Only its look changes: the world keeps the block until the held change applies.
     */
    public static boolean drawnAsAir(int x, int y, int z) {
        return !PENDING.isEmpty() && PENDING.containsKey(new BlockPos(x, y, z));
    }

    private static void pend(BlockPos pos) {
        PENDING.put(pos, System.currentTimeMillis());
        remesh(pos);
    }

    private static void unpend(BlockPos pos) {
        if (PENDING.remove(pos) != null) {
            remesh(pos);
        }
    }

    /** Every tick while walls are pending, aura on or off: a refused or timed-out wall is drawn again, a new world drops all. */
    private static void expirePending(Minecraft client) {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<BlockPos, Long> e : PENDING.entrySet()) {
            BlockPos pos = e.getKey();
            if (client.level == null || now - e.getValue() > PENDING_MAX_MS || client.level.getBlockState(pos).isAir()) {
                unpend(pos);
            }
        }
    }

    private static void remesh(BlockPos pos) {
        ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        if (level != null) {
            level.setSectionDirtyWithNeighbors(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        }
    }

    static {
        com.killer560.hub.blink.BlinkCharge.addShotPause(BreakerAuraFeature::pendingWallAhead);
    }

    /**
     * A wall he asked the server to break, still there on the client and in the box his next two ticks sweep: a Blink
     * shot waits. Only blocks his move would strike count, since each pause costs ~1 s of held answers.
     */
    private static String pendingWallAhead(net.minecraft.client.Minecraft mc) {
        if (PENDING.isEmpty() || mc.player == null || mc.level == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        LocalPlayer p = mc.player;
        net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
        AABB near = p.getBoundingBox().expandTowards(v.x * 2, 0.0, v.z * 2).inflate(0.3, 0.0, 0.3);
        String found = null;
        for (java.util.Iterator<java.util.Map.Entry<BlockPos, Long>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            java.util.Map.Entry<BlockPos, Long> e = it.next();
            BlockPos pos = e.getKey();
            if (now - e.getValue() > PENDING_MAX_MS || mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty()) {
                it.remove();
                remesh(pos);
                continue;
            }
            if (found == null && near.intersects(new AABB(pos))) {
                found = "Breaker Aura's wall at " + pos.toShortString() + " is not broken on the server yet";
            }
        }
        return found;
    }

    /** Logging only: the sequence and prediction of the last {@link #breakBlock}, read by its caller's log line. */
    private static int lastSentSeq = -1;
    private static boolean lastSentPredicted;

    private static void breakBlock(MultiPlayerGameModeInvoker invoker, ClientLevel level, BlockPos pos,
                                   Direction face, boolean zeroPing) {
        lastSentSeq = -1;
        lastSentPredicted = false;
        invoker.killer560smod$invokeStartPrediction(level, sequence -> {
            lastSentSeq = sequence;
            // Obsidian never reaches here: it is dug over time by ObsidianDig and never zero-pinged (predicting it
            // makes a ghost hole). Never for barrier, bedrock or anything unbreakable either: the server never breaks
            // them, so air here is a ghost hole.
            var state = level.getBlockState(pos);
            com.killer560.hub.dungeonbreaker.BreakerCharges.noteDig(pos, state);
            boolean unbreakable = state.is(Blocks.BARRIER) || state.is(Blocks.BEDROCK)
                    || state.getDestroySpeed(level, pos) < 0f;
            if (zeroPing && !unbreakable) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                lastSentPredicted = true;
            }
            return new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK, pos, face, sequence);
        });
    }

    /**
     * The blocks he has PICKED that are in reach and still there, the whole target list. A broken pick stops matching; one out
     * of reach waits. No floor guard, on purpose: a picked block he is standing on breaks like any other.
     */
    private static List<BlockPos> collectPickedTargets(LocalPlayer player, ClientLevel level, double reach,
                                                       long now) {
        List<BlockPos> out = new ArrayList<>();
        Vec3 eye = player.getEyePosition();
        double reachSq = reach * reach;
        BlockPos looked = null;
        boolean trigger = DungeonExtrasConfig.getInstance().isBreakerAuraTriggerbot();
        if (trigger && Minecraft.getInstance().hitResult instanceof net.minecraft.world.phys.BlockHitResult bhr
                && bhr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            looked = bhr.getBlockPos();
        }
        for (BlockPos pos : selectedBlocks()) {
            if (trigger && !pos.equals(looked)) {
                continue;
            }
            // Reach first: plain arithmetic, so a few thousand saved picks across the floor cost no world lookups
            // on a tick (this runs every tick, twice while the hand is being armed).
            if (eyeToBlockSq(eye, pos) > reachSq) {
                continue;
            }
            // Dug already, its block change held until GrimAC applies it (Blink Charge): digging it again is a dig on
            // what GrimAC already has as air (AirLiquidBreak).
            Long dugAt = PENDING.get(pos);
            if (dugAt != null) {
                if (System.currentTimeMillis() - dugAt > PENDING_MAX_MS || level.getBlockState(pos).isAir()) {
                    unpend(pos);
                } else {
                    continue;
                }
            }
            if (level.isLoaded(pos) && level.getBlockState(pos).isAir()) {
                // `if (level.getBlockState(targetBlock).isAir) { activeBreakerBlocks.remove(targetBlock) }`.
                // A pick that has been broken stops being a target - but it stays SAVED, because his picks are a
                // route he runs every time and the blocks outlive the run that cleared them.
                continue;
            }
            // A pick the running AP3 route slides along stays: breaking it moves him off the walk.
            if (com.killer560.hub.pathfinding.MoveHooks.ap3.keeps(level, pos)) {
                continue;
            }
            // RECENT: tried a moment ago; give the server time to answer
            if (!RECENT.containsKey(pos) && isValidTarget(level, pos)) {
                out.add(pos);
            }
        }
        return out;
    }

    /**
     * Whether a route planner should treat this block as air: true only while Breaker Aura is actually on and the
     * block is one it would break.
     */
    public static boolean plannerTreatsAsAir(ClientLevel level, BlockPos pos) {
        DungeonExtrasConfig cfg = DungeonExtrasConfig.getInstance();
        if (!cfg.isBreakerAuraEnabled() || !inBoss()) {
            return false;
        }
        // Only a block he has actually picked is one the route may count on being gone - the aura breaks nothing
        // else. Treating every breakable block as air would let a route plan straight through a wall the aura will
        // never touch.
        return isPicked(pos) && isValidTarget(level, pos) && !com.killer560.hub.pathfinding.MoveHooks.ap3.keeps(level, pos);
    }

    /**
     * Breaker Aura acts only in a boss fight (during a clear, only the breaker node breaks blocks). Boss is the F7/M7 boss phase
     * ({@link DungeonState#isBossPhaseActive}, which /killer560 sim forces on) or any floor's boss room
     * ({@link com.killer560.hub.livemap.LiveMapFeature#isInBoss}, latched once he is in it). A sim clear is not a boss.
     */
    public static boolean inBoss() {
        return DungeonState.isBossPhaseActive() || com.killer560.hub.livemap.LiveMapFeature.isInBoss();
    }

    private static boolean isValidTarget(ClientLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.hasBlockEntity() || level.getBlockEntity(pos) != null) {
            return false;
        }
        // BreakerGuard: a Fairy room, or a secret with "Don't break secrets" on
        return !BLACKLIST.contains(state.getBlock()) && !com.killer560.hub.dungeonbreaker.BreakerGuard.protects(level, pos)
                && state.getDestroySpeed(level, pos) >= 0f;
    }

    /** The reference {@code BlockPos.getHitResult}: clip the block's own outline shape from the eyes through its center. */
    private static BlockHitResult hitResult(LocalPlayer player, ClientLevel level, BlockPos pos) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 centre = shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
        Vec3 dir = centre.subtract(eye).normalize();
        Vec3 end = eye.add(dir.scale(eye.distanceTo(centre) + 1.5));
        return shape.clip(eye, end, pos);
    }
}
