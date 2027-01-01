package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Real Hypixel dungeon "Lower Blaze"/"Higher Blaze" puzzle solver own
 * {@code BlazeSolver.kt}. Real blazes are rendered as real ArmorStands whose name text currently reads
 * {@code [LvN] <glyph> Blaze HP/MAXHP❤} - the bit between the level tag and "Blaze" is cosmetic (a
 * private-use font glyph Hypixel has already changed once) and is matched with a wildcard, never
 * literally; Lower Blaze must be solved by killing the HIGHEST-HP blaze first, Higher
 * Blaze the LOWEST-HP first (both real, confirmed Hypixel mechanics, ported directly). Needs no bundled
 * data at all - purely reads real live entity names, so it carries none of the other solvers'
 * cross-mod corner/rotation risk. Re-scans every 5 ticks (every tick while the blazes come in) so
 * the kill order stays live as blaze HP drops and blazes die; highlights the next 3 targets in distinct
 * colors (red/orange/yellow, everything else white) with optional connecting lines showing the order.
 * Never attacks anything - only highlights.
 */
public final class BlazeSolverFeature {

    // killer560, 2026-09-20: "blaze solver is broken". Hypixel dropped a private-use mob-type glyph
    // (currently U+E07C) between the level tag and "Blaze", so the old pattern's two literal spaces
    // matched nothing at all and the solver found zero blazes. The wildcard mirrors the
    // 3bce7b36 "fix blaze solver regex" and, being `.*` rather than their `.+`, survives the glyph being
    // changed or dropped again too. (The old `Lv+` was a typo - "L" then one-or-more "v".)
    private static final Pattern BLAZE_NAME = Pattern.compile("^\\[Lv\\d+].*Blaze [\\d,]+/([\\d,]+)❤$");
    // killer560, 2026-09-20: "the correct target should be green, the next yellow, the third red - it is
    // currently red-first". Re-ordered; nothing else about the kill-order logic changed.
    private static final float[][] COLORS = {
            {0.2f, 1.0f, 0.2f}, // 1st (correct target) - green
            {1.0f, 1.0f, 0.2f}, // 2nd (next) - yellow
            {1.0f, 0.2f, 0.2f}, // 3rd - red
    };
    private static final float[] REST_COLOR = {1.0f, 1.0f, 1.0f};

    private static List<Entity> orderedBlazes = new ArrayList<>();
    /** Ticks in this room, and how many of them an empty list is looked for every tick: a teleport's blazes come within 10. */
    private static int tickCounter = 0;
    private static final int LOOK_TICKS = 40;
    private static RoomEntry lastRoomEntry = null;

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-puzzlesolvers");
    /** Logging only: last room state and last kill order logged, so lines are written on CHANGE, never per tick. */
    private static final SolverLog LOG = new SolverLog(LOGGER, "[BlazeSolver]");

    private BlazeSolverFeature() {
    }

    /** A fresh Lower / Higher Blaze room holds this many blazes: a list this long is the whole room. */
    private static final int FULL_ROOM = 10;
    /** A shorter list counts as whole once no listed blaze has been on the client for fewer ticks than this (plus any
     *  server stall): after a teleport into the room Hypixel sends its blazes over several ticks (killer560's run of
     *  2026-11-27: 6 listed, 10 a scan later, and the "first" of the 6 was really 5th). */
    private static final int SETTLE_TICKS = 10;
    private static boolean settled = false;
    private static boolean lastKillSent = false;
    private static boolean sawList = false;
    private static Entity lastAlive;
    /** The newest listed blaze's entity id and the server-lag mark taken when it was first listed. */
    private static int newestId = Integer.MIN_VALUE;
    private static long newestLag = 0L;

    /**
     * Whether the kill order can be acted on: the room's full ten are listed, or nothing new has arrived for
     * {@link #SETTLE_TICKS} ticks (a room entered again mid-solve). False while the list may still be growing.
     */
    public static boolean isListSettled() {
        return settled;
    }

    /** Kill order (index 0 = next), alive blazes only - a copy, for AutoPuzzles. Empty outside Lower/Higher Blaze. */
    public static List<Entity> getOrderedBlazes() {
        List<Entity> copy = new ArrayList<>(orderedBlazes);
        copy.removeIf(BlazeSolverFeature::isDead);
        return copy;
    }


    /** A name stand's Blaze mob (about 2 blocks under it), found once per stand; cleared with the room. */
    private record Mob(Blaze blaze, boolean seenAlive) {
    }

    private static final Map<Integer, Mob> MOBS = new HashMap<>();

    /**
     * Whether a listed blaze is dead: its name stand is gone, or its mob has died. Hypixel can leave the stand up to
     * 26 ticks after the death (puzzle-audit-1130: 5 of 42 kills on 11-30, each drawing 2-3 shots at a dead blaze and
     * a "trying another spot" warp). A mob counts only once it was seen alive, so a server that sends no health never
     * marks a live blaze dead.
     */
    public static boolean isDead(Entity stand) {
        // Sent again under its id: alive, and it stays listed (the render drops the dead) until the list is read again.
        if (stand.isRemoved()) return stand.level().getEntity(stand.getId()) == null;
        Mob mob = MOBS.get(stand.getId());
        // A stand kept across a reset whose blaze was respawned: the old mob's removal is not this blaze's death.
        if (mob != null && mob.blaze().isRemoved()) {
            Blaze fresh = findMob(stand);
            if (fresh != null && fresh != mob.blaze() && !fresh.isDeadOrDying()) mob = null;
        }
        if (mob == null || (!mob.seenAlive() && !mob.blaze().isDeadOrDying())) {
            Blaze blaze = mob != null ? mob.blaze() : findMob(stand);
            if (blaze == null) return false;
            mob = new Mob(blaze, !blaze.isDeadOrDying());
            MOBS.put(stand.getId(), mob);
        }
        return mob.seenAlive() && (mob.blaze().isRemoved() || mob.blaze().isDeadOrDying());
    }

    private static Blaze findMob(Entity stand) {
        Blaze best = null;
        double bestD = Double.MAX_VALUE;
        for (Blaze b : stand.level().getEntitiesOfClass(Blaze.class, stand.getBoundingBox().inflate(0.8, 3.5, 0.8))) {
            double d = b.distanceToSqr(stand);
            if (b.getY() < stand.getY() && d < bestD) {
                best = b;
                bestD = d;
            }
        }
        return best;
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        com.killer560.hub.util.ChatObserver.subscribe(m -> {
            String t = com.killer560.hub.util.ChatObserver.strip(m);
            if (t != null && t.startsWith("You used the Architect's First Draft to reset ")) Minecraft.getInstance().execute(BlazeSolverFeature::resetState);
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BlazeSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("Blaze Solver tick", () -> BlazeSolverConfig.getInstance().isNeededRaw()), BlazeSolverFeature::tick));
        // COLLECT_SUBMITS (see docs/LESSONS-GUI.md, Blaze water): the boxes are submitted while the frame still gathers what to draw.
        final int renderBit = com.killer560.hub.util.FeatureBits.register("Blaze Solver render", () -> BlazeSolverConfig.getInstance().isEnabledRaw());
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            if (!com.killer560.hub.util.FeatureBits.on(renderBit)) return;
            onWorldRender(context);
        });
    }

    private static void tick(Minecraft client) {
        tickCounter++;
        tickInner(client);
    }

    /** Auto Blaze, at the start of its tick: what arrived since the last one is listed now, not at this tick's end. */
    public static void scanNow(Minecraft client) {
        if (!settled || replaced(client)) tickInner(client);
    }

    private static volatile boolean resetPending;

    /** The Architect's First Draft reset the room: drop the kill order and blaze state, scan again next tick. */
    static void resetState() {
        orderedBlazes = new ArrayList<>();
        MOBS.clear();
        settled = false;
        lastKillSent = false;
        sawList = false;
        lastAlive = null;
        tickCounter = 0;
        newestId = Integer.MIN_VALUE;
        resetPending = true;
    }

    private static void tickInner(Minecraft client) {
        // Boss check: the reference e42d3316 "reset when entering boss" (2026-09-14 port).
        if (!BlazeSolverConfig.getInstance().isNeeded() || !DungeonState.isInDungeon() || DungeonModel.isInBoss()) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "solver idle: enabled=" + BlazeSolverConfig.getInstance().isNeeded()
                        + " inDungeon=" + DungeonState.isInDungeon() + " inBoss=" + DungeonModel.isInBoss()
                        + " - kill order cleared");
            }
            orderedBlazes = new ArrayList<>();
            MOBS.clear();
            settled = false;
            lastKillSent = false;
            sawList = false;
            lastAlive = null;
            lastRoomEntry = null;
            return;
        }
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current != lastRoomEntry) {
            lastRoomEntry = current;
            tickCounter = 0;
            orderedBlazes = new ArrayList<>();
            MOBS.clear();
            settled = false;
            lastKillSent = false;
            sawList = false;
            lastAlive = null;
        }
        String roomName = current != null ? current.name : null;
        boolean isLower = "Lower Blaze".equals(roomName);
        boolean isHigher = "Higher Blaze".equals(roomName);
        if (!isLower && !isHigher) {
            if (!"none".equals(LOG.roomKey)) {
                LOG.room("none", "left the blaze room: now in " + (roomName == null ? "no known room" : roomName));
            }
            return;
        }
        if (!roomName.equals(LOG.roomKey)) {
            LOG.room(roomName, roomName + " detected: kill order is " + (isLower ? "highest" : "lowest")
                    + " max HP first");
        }
        boolean reset = resetPending;
        resetPending = false;
        boolean again = replaced(client);
        if (again) rescan(client, isLower); // before the last-kill check, which would read the old stands as dead
        checkLastKill();
        // Every tick while the room's blazes may still be coming in, so the autos wait no longer than the list needs.
        boolean idle = settled || orderedBlazes.isEmpty() && (sawList || tickCounter > LOOK_TICKS);
        if (again || !reset && idle && tickCounter % 5 != 0) return;
        rescan(client, isLower);
    }

    /** A listed stand was sent again under its id (Hypixel does, after a teleport): read now, not at the next idle scan. */
    private static boolean replaced(Minecraft client) {
        for (Entity e : orderedBlazes) {
            if (e.isRemoved() && client.level != null && client.level.getEntity(e.getId()) != null) return true;
        }
        return false;
    }

    /** Every blaze of a settled list is dead or its list emptied: the room is cleared; fires the Puzzle HUD once per room. */
    private static void checkLastKill() {
        if (lastKillSent) return;
        if (!orderedBlazes.isEmpty()) {
            sawList |= settled;
            if (!sawList) return;
            for (Entity e : orderedBlazes) {
                if (!isDead(e)) {
                    lastAlive = e;
                    return;
                }
            }
        } else if (!sawList) {
            return;
        }
        lastKillSent = true;
        com.killer560.hub.puzzlehud.PuzzleHudFeature.onBlazeCleared(System.currentTimeMillis(), nearestPlayerName());
    }

    /** Hypixel sends no solved line for this puzzle: the completer is the player nearest the last blaze to die. */
    private static String nearestPlayerName() {
        Entity last = lastAlive;
        if (last == null || last.level() == null) return null;
        Blaze mob = MOBS.containsKey(last.getId()) ? MOBS.get(last.getId()).blaze() : null;
        net.minecraft.world.phys.Vec3 at = mob != null ? mob.position() : last.position();
        String best = null;
        double bestD = 30 * 30;
        for (net.minecraft.client.player.AbstractClientPlayer p : last.level() instanceof net.minecraft.client.multiplayer.ClientLevel l ? l.players() : List.<net.minecraft.client.player.AbstractClientPlayer>of()) {
            double d = p.position().distanceToSqr(at);
            if (d < bestD) {
                bestD = d;
                best = p.getName().getString();
            }
        }
        return best;
    }

    private static void rescan(Minecraft client, boolean lowerRoom) {
        if (client.level == null) return;
        // Each stand's name is matched once and its max HP kept with it, so the sort never re-runs the regex.
        List<Object[]> hits = new ArrayList<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (!(entity instanceof ArmorStand)) continue;
            String name = plainName(entity);
            if (name.indexOf("Blaze") < 0) continue;
            Matcher matcher = BLAZE_NAME.matcher(name);
            if (matcher.matches()) {
                hits.add(new Object[] {entity, parseMaxHp(matcher)});
            }
        }
        Comparator<Object[]> byMaxHp = Comparator.comparingLong(h -> (Long) h[1]);
        hits.sort(lowerRoom ? byMaxHp.reversed() : byMaxHp);
        List<Entity> found = new ArrayList<>(hits.size());
        for (Object[] h : hits) {
            found.add((Entity) h[0]);
        }
        boolean cleared = found.isEmpty() && !orderedBlazes.isEmpty();
        Entity newest = null;
        for (Entity e : found) {
            if (newest == null || e.tickCount < newest.tickCount) newest = e;
        }
        if (newest != null && newest.getId() != newestId) {
            newestId = newest.getId();
            newestLag = com.killer560.hub.util.ServerLag.mark();
        }
        settled = found.size() >= FULL_ROOM || newest != null
                && newest.tickCount >= SETTLE_TICKS + com.killer560.hub.util.ServerLag.ticksSince(newestLag);
        orderedBlazes = found;
        logScan(found);
        if (cleared) com.killer560.hub.scorecalc.ScoreCalculatorFeature.onBlazeCleared();
    }

    /** Logging only: one line when the kill order (entity ids in order) changes - a kill, a new blaze loaded. */
    private static void logScan(List<Entity> found) {
        StringBuilder key = new StringBuilder();
        for (Entity e : found) {
            key.append(e.getId()).append(',');
        }
        String k = key.toString();
        if (k.equals(LOG.scanKey)) return;
        String previous = LOG.scanKey;
        LOG.scanKey = k;
        StringBuilder order = new StringBuilder();
        for (int i = 0; i < found.size() && i < 12; i++) {
            Entity e = found.get(i);
            order.append(' ').append(i + 1).append(":id").append(e.getId()).append(" maxHp=").append(maxHp(e))
                    .append(" at ").append(e.blockPosition().toShortString());
        }
        if (found.size() > 12) {
            order.append(" ...");
        }
        String event = previous == null ? "scan" : found.isEmpty() ? "all blazes gone (puzzle done or out of range)"
                : "kill order changed";
        LOGGER.info("[BlazeSolver] {}: blazes={} order:{}", event, found.size(), order.length() == 0 ? " none" : order);
    }

    /** Color codes stripped before matching, the same way {@code AutoPuzzlesFeature} reads entity names -
     *  a nametag that picks up formatting must not stop matching the way the cosmetic glyph did. */
    private static String plainName(Entity entity) {
        String raw = entity.getName().getString();
        String stripped = net.minecraft.ChatFormatting.stripFormatting(raw);
        return stripped != null ? stripped : raw;
    }

    private static long maxHp(Entity entity) {
        Matcher matcher = BLAZE_NAME.matcher(plainName(entity));
        return matcher.matches() ? parseMaxHp(matcher) : 0;
    }

    private static long parseMaxHp(Matcher matcher) {
        try {
            return Long.parseLong(matcher.group(1).replace(",", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Test hook (docs/TESTING-HOOKS.md): when set, the render draws these blazes in kill order and skips the room,
     *  dungeon and enabled checks, so a pixel test can put highlights anywhere. Null goes back to the real state. */
    private static volatile List<Entity> forcedForTest = null;

    public static void setForcedBlazesForTest(List<Entity> blazes) { forcedForTest = blazes; }

    private static void onWorldRender(LevelRenderContext context) {
        BlazeSolverConfig cfg = BlazeSolverConfig.getInstance();
        List<Entity> forced = forcedForTest;
        if (forced != null) {
            drawBlazes(context, cfg, forced);
            return;
        }
        List<Entity> shown = visibleBlazes(cfg);
        if (!shown.isEmpty()) drawBlazes(context, cfg, shown);
    }

    /** What the render draws: the live kill order in Lower / Higher Blaze, the dead dropped; empty anywhere else. */
    private static List<Entity> visibleBlazes(BlazeSolverConfig cfg) {
        if (!cfg.isEnabled() || orderedBlazes.isEmpty()) return List.of();
        RoomEntry current = DungeonModel.currentRoomEntry();
        if (current == null || (!"Lower Blaze".equals(current.name) && !"Higher Blaze".equals(current.name))) {
            return List.of();
        }
        orderedBlazes.removeIf(BlazeSolverFeature::isDead);
        return orderedBlazes;
    }

    /** For the testkit: how many blazes the render would draw this frame. */
    public static int visibleCountForTest() {
        return visibleBlazes(BlazeSolverConfig.getInstance()).size();
    }

    private static void drawBlazes(LevelRenderContext context, BlazeSolverConfig cfg, List<Entity> blazes) {
        Vec3 previousCenter = null;
        for (int i = 0; i < blazes.size(); i++) {
            Entity blaze = blazes.get(i);
            float[] color = i < COLORS.length ? COLORS[i] : REST_COLOR;
            AABB box = blaze.getBoundingBox().inflate(0.5, 1.0, 0.5).move(0.0, -1.0, 0.0);
            SolverEspRender.renderStyled(SolverEspConfig.Solver.BLAZE, Math.min(i, 3), context, box, color[0], color[1], color[2], 0.5f, 1f, 2f);

            if (cfg.isShowLines() && previousCenter != null && i <= 3) {
                SolverEspRender.renderLineStrip(com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.BLAZE, Math.min(i, 3), context, List.of(previousCenter, box.getCenter()),
                        color[0], color[1], color[2], 1f, 2f);
            }
            previousCenter = box.getCenter();
        }
    }
}
