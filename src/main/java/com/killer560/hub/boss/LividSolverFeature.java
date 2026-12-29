package com.killer560.hub.boss;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.puzzlesolvers.SolverEspRender;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import com.killer560.hub.compat.McBlocks;

/**
 * Real Hypixel Floor 5 boss (Livid) solver. Livid spawns
 * 8 real fake copies plus 1 real one, distinguishable only by a real wool block that appears at a fixed
 * real world position ({@code (5, 108, 43)}, with the {@code (5, 108, 40)} as a fallback - the
 * boss arena itself is a fixed, non-randomized room, so unlike every dungeon puzzle solver this mod has
 * ported this needs no room-rotation transform at all) the instant the fight starts, whose color maps to
 * one specific real Livid's real display name ("&lt;Color&gt; Livid"). That clue is re-read twice a
 * second, not once, and the highlight is drawn in the identified Livid's own color, with an optional
 * line to it (skipped while you have the real Blindness effect, since you can't see anything then
 * anyway); a real countdown shows Livid's opening invulnerability. Never attacks - only highlights.
 */
public final class LividSolverFeature {

    private static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Livid Solver", com.killer560.hub.util.StreamSafeOverlay.Category.MOBS);


    private enum Livid {
        // Box/line color is the Livid's own wool color, so "which one did it pick?" is answerable at a
        // glance - killer560, 2026-09-20: "the color changes at some point and ours stays red the whole time".
        VENDETTA("Vendetta", McBlocks.WHITE_WOOL, 1.00f, 1.00f, 1.00f, "White"),
        CROSSED("Crossed", McBlocks.MAGENTA_WOOL, 0.85f, 0.25f, 0.85f, "Magenta"),
        ARCADE("Arcade", McBlocks.YELLOW_WOOL, 1.00f, 0.90f, 0.20f, "Yellow"),
        SMILE("Smile", McBlocks.LIME_WOOL, 0.45f, 0.95f, 0.25f, "Lime"),
        DOCTOR("Doctor", McBlocks.GRAY_WOOL, 0.55f, 0.55f, 0.55f, "Gray"),
        PURPLE("Purple", McBlocks.PURPLE_WOOL, 0.55f, 0.25f, 0.80f, "Purple"),
        SCREAM("Scream", McBlocks.BLUE_WOOL, 0.25f, 0.40f, 0.95f, "Blue"),
        FROG("Frog", McBlocks.GREEN_WOOL, 0.25f, 0.65f, 0.25f, "Green"),
        HOCKEY("Hockey", McBlocks.RED_WOOL, 1.00f, 0.20f, 0.20f, "Red");

        final String entityName;
        final Block wool;
        final float[] color;
        /** The wool's color as a player would say it, for the party announcement. */
        final String colorName;

        Livid(String entityName, Block wool, float r, float g, float b, String colorName) {
            this.entityName = entityName;
            this.wool = wool;
            this.color = new float[]{r, g, b};
            this.colorName = colorName;
        }
    }

    // Other implementations both read (5,108,43); the reference reads (5,108,40). Ours was the, checked once
    // and then never again. Both are tried now, primary first, so a run where only the other one carries
    // the clue (and p3sim, which need not place both) still resolves.
    private static final BlockPos[] WOOL_LOCATIONS = {new BlockPos(5, 108, 43), new BlockPos(5, 108, 40)};
    private static final String LIVID_START_LINE =
            "[BOSS] Livid: Welcome, you've arrived right on time. I am Livid, the Master of Shadows.";

    /** 10 ticks = the 0.5s re-check killer560 asked for. The reference re-reads the wool every single tick
     *  and the reference re-reads it on every block update; a one-shot read was our bug. */
    private static final int RESOLVE_INTERVAL_TICKS = 10;
    /** Livid's opening invulnerability from his welcome line: 390 before SkyBlock 0.27.2, 350 since (the reference 1.2.9
     *  dungeon/solvers/LividSolver.kt, its old "todo: change to 350" applied in the 0.27.2 release). */
    private static final int INVULN_TICKS = 350;

    private static Livid currentLivid = null;
    private static Entity lividEntity = null;
    private static final com.killer560.hub.util.Sight LIVID_SIGHT = new com.killer560.hub.util.Sight();
    private static int lineFrames;

    /** Frames the line to the Livid was drawn in (testkit). */
    public static int lineFrames() {
        return lineFrames;
    }
    private static int invulnTicks = 0;
    private static final com.killer560.hub.util.PerTickServerClock.Step STEP = new com.killer560.hub.util.PerTickServerClock.Step();
    private static boolean wasOnFloor5 = false;
    private static int resolveCounter = 0;
    /** Hide Wrong Livids is live this tick (floor 5, the right Livid found): read by the entity render hook every frame,
     *  so the off case costs one field read. */
    private static volatile boolean hideActive = false;
    /** Party announcement: the answer must hold this many resolves (2 s) before it is sent, so an early or changing
     *  clue is not announced; at most {@link #MAX_ANNOUNCES} per run, and never the same Livid twice in a row. */
    private static final int ANNOUNCE_STABLE_RESOLVES = 4;
    private static final int MAX_ANNOUNCES = 2;
    private static int stableResolves = 0;
    /** Livid's welcome line was seen this run. */
    private static boolean fightStarted = false;
    /** The wool is only the answer once his Blindness is over and the Livids move (it can change behind the blindness), so
     *  every output waits for this. A Livid that never moves counts once the opening invulnerability is over. */
    private static boolean confirmed = false;
    private static Vec3 seenAt = null;
    private static Entity seenEntity = null;
    private static ClientLevel watchedLevel = null;
    private static int watchedTick = -1;
    private static Livid announced = null;
    private static int announces = 0;
    private static int iceSprayAlerts = 0;
    private static String lastAnnouncement = null;

    private LividSolverFeature() {
    }

    public static void register() {
        // Shared solver highlight pipelines must exist before the level renderer precompiles them.
        SolverEspRender.init();
        // ChatObserver, not Fabric CHAT/GAME: other implementations can cancel a server line via
        // ALLOW_GAME and re-add their own copy straight to ChatComponent, which Fabric listeners never see.
        // Triggers here are exact/anchored server-format lines, so this mod's own client-side messages (which
        // ChatObserver also delivers) can't match. Overlay (action bar) lines are not delivered - none needed.
        ChatObserver.subscribe(LividSolverFeature::onMessage);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LividSolverFeature.tick", com.killer560.hub.util.FeatureBits.register("Livid Solver tick", () -> LividSolverConfig.getInstance().isDetectingRaw()), LividSolverFeature::tick));
        // After translucent TERRAIN, not features: water is drawn after the features pass, so a highlight
        // drawn there ended up painted over by any water behind/around it (killer560, 2026-09-21).
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectTerrain(
                com.killer560.hub.util.FeatureBits.register("Livid Solver render", () -> LividSolverConfig.getInstance().isEnabledRaw()), context -> SAFE.draw(context, com.killer560.hub.puzzlesolvers.SolverEspConfig.getInstance().isThroughWalls(
                        com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.LIVID), LividSolverFeature::onWorldRender, c -> {
                    com.killer560.hub.puzzlesolvers.SolverEspRender.legitPass = true;
                    try {
                        onWorldRender(c);
                    } finally {
                        com.killer560.hub.puzzlesolvers.SolverEspRender.legitPass = false;
                    }
                })));
    }

    static boolean onFloor5() {
        String floor = DungeonState.getFloor();
        return "F5".equals(floor) || "M5".equals(floor);
    }

    private static void onMessage(Component message) {
        if (!LividSolverConfig.getInstance().isDetecting() || !onFloor5()) {
            return;
        }
        String raw = ChatObserver.strip(message);
        if (raw.equals(LIVID_START_LINE)) {
            invulnTicks = INVULN_TICKS;
            fightStarted = true;
            com.killer560.hub.util.TickAudit.predict("Livid", INVULN_TICKS);
        }
    }

    private static void tick(Minecraft client) {
        int step = STEP.take();
        boolean onFloor5 = LividSolverConfig.getInstance().isDetecting() && DungeonState.isInDungeon() && onFloor5();
        if (!onFloor5 && wasOnFloor5) {
            reset();
        }
        wasOnFloor5 = onFloor5;
        if (!onFloor5) {
            return;
        }
        watchedLevel = client.level;

        if (invulnTicks > 0) {
            invulnTicks = Math.max(0, invulnTicks - step); // server ticks (2026-11-03)
            if (invulnTicks == 0) {
                com.killer560.hub.util.TickAudit.predict("Livid", 0);
                onInvulnEnded(client);
            }
        }

        observe(client);
    }

    /** Once a tick: Blindness, the wool clue (every {@link #RESOLVE_INTERVAL_TICKS}) and whether it can be believed yet. */
    private static void observe(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || client.player == null || client.player.tickCount == watchedTick && level == watchedLevel) {
            return;
        }
        if (watchedLevel != level) {
            reset();
            watchedLevel = level;
        }
        watchedTick = client.player.tickCount;
        boolean blind = client.player.hasEffect(MobEffects.BLINDNESS);
        if (blind && (!confirmed || invulnTicks > 0)) {
            confirmed = false;
            hideActive = false;
            seenAt = null;
            stableResolves = 0;
        }
        // Re-read, never locked in: the clue can arrive late or change.
        if (++resolveCounter < RESOLVE_INTERVAL_TICKS) {
            return;
        }
        resolveCounter = 0;
        resolve(level, blind);
        hideActive = confirmed && lividEntity != null && !lividEntity.isRemoved() && LividSolverConfig.getInstance().isEnabled()
                && LividSolverConfig.getInstance().isHideWrong();
    }

    /** The real Livid's entity name ("Hockey Livid") once the clue can be believed, else null. Works whether or not the
     *  solver is switched on (Boss Health picks the real Livid's name tag with it). */
    public static String realLividName(ClientLevel level) {
        if (level == null) {
            return null;
        }
        if (!LividSolverConfig.getInstance().isDetecting()) {
            observe(Minecraft.getInstance());
        }
        return confirmed && currentLivid != null ? currentLivid.entityName + " Livid" : null;
    }

    private static void resolve(ClientLevel level, boolean blind) {
        Livid resolved = null;
        for (BlockPos woolPos : WOOL_LOCATIONS) {
            Block block = level.getBlockState(woolPos).getBlock();
            for (Livid livid : Livid.values()) {
                if (livid.wool == block) {
                    resolved = livid;
                    break;
                }
            }
            if (resolved != null) {
                break;
            }
        }
        // No wool in range right now (chunk not loaded yet, clue not placed yet): keep whatever we had
        // rather than throwing away a good answer mid-fight.
        if (resolved != null && resolved != currentLivid) {
            currentLivid = resolved;
            lividEntity = null;
            stableResolves = 0;
            confirmed &= invulnTicks == 0;
        }
        if (currentLivid == null) {
            hideActive = false;
            return;
        }
        String targetName = currentLivid.entityName + " Livid";
        if (lividEntity == null || lividEntity.isRemoved() || !lividEntity.getName().getString().equals(targetName)) {
            lividEntity = null;
            for (Entity entity : level.entitiesForRendering()) {
                if (entity instanceof Player && entity.getName().getString().equals(targetName)) {
                    lividEntity = entity;
                    break;
                }
            }
        }
        if (blind) {
            return;
        }
        if (resolved == currentLivid) {
            stableResolves++;
        }
        if (lividEntity != null && (seenAt == null || seenEntity != lividEntity)) {
            seenEntity = lividEntity;
            seenAt = lividEntity.position();
        }
        if (!confirmed && stableResolves >= ANNOUNCE_STABLE_RESOLVES
                && (fightStarted && invulnTicks == 0 || lividEntity != null && seenAt != null && moved(lividEntity.position()))) {
            confirmed = true;
        }
        maybeAnnounce();
    }

    /** A block sideways from where he was first seen (falling into place does not count). */
    private static boolean moved(Vec3 now) {
        double dx = now.x - seenAt.x;
        double dz = now.z - seenAt.z;
        return dx * dx + dz * dz >= 1.0;
    }

    /** Ice Spray cue (the reference LividSolver "Ice Spray Livid!"): his opening invulnerability just ran out. */
    private static void onInvulnEnded(Minecraft client) {
        if (!LividSolverConfig.getInstance().isEnabled() || !LividSolverConfig.getInstance().isIceSprayAlert()) {
            return;
        }
        iceSprayAlerts++;
        com.killer560.hub.compat.McCompat.setTimes(client, 0, 30, 5);
        com.killer560.hub.compat.McCompat.setTitle(client, Component.literal("§bIce Spray Livid!"));
        com.killer560.hub.compat.McCompat.setSubtitle(client, Component.empty());
        client.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(), 1.0f, 0.5f));
    }

    /** Announce Color (the reference LividColor's party message): opt-in, sent below the client dispatcher. */
    private static void maybeAnnounce() {
        if (!confirmed || !LividSolverConfig.getInstance().isEnabled() || !LividSolverConfig.getInstance().isAnnounceColor() || currentLivid == null || currentLivid == announced
                || announces >= MAX_ANNOUNCES || stableResolves < ANNOUNCE_STABLE_RESOLVES) {
            return;
        }
        String message = "Livid is " + currentLivid.colorName + " (" + currentLivid.entityName + " Livid)";
        if (com.killer560.hub.util.OutgoingChat.command("pc " + message)) {
            announced = currentLivid;
            announces++;
            lastAnnouncement = message;
        }
    }

    /**
     * Hide Wrong Livids: every Livid player that is not the real one, and the name tags of
     * those clones, are not drawn. Render only: the entities stay in the world, hittable and visible to every scan.
     * Called from the entity render hook ({@code ObjectHiderRenderMixin}) for every entity every frame.
     */
    public static boolean shouldHideEntity(Entity entity) {
        // The config is asked here too: with the solver switched off the tick stops and hideActive stays set.
        if (!hideActive || !LividSolverConfig.getInstance().isEnabled() || !LividSolverConfig.getInstance().isHideWrong()) {
            return false;
        }
        Entity real = lividEntity;
        if (real == null || entity == real) {
            return false;
        }
        if (entity instanceof net.minecraft.client.player.RemotePlayer) {
            String name = entity.getName().getString();
            return name.endsWith(" Livid") && name.length() <= 20;
        }
        if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand && entity.hasCustomName()) {
            Component custom = entity.getCustomName();
            if (custom != null && custom.getString().contains("Livid")) {
                double dx = entity.getX() - real.getX();
                double dz = entity.getZ() - real.getZ();
                return dx * dx + dz * dz > 4.0; // the real Livid's own tag stands over him
            }
        }
        return false;
    }

    private static void onWorldRender(LevelRenderContext context) {
        LividSolverConfig cfg = LividSolverConfig.getInstance();
        if (!cfg.isEnabled() || !confirmed || lividEntity == null || lividEntity.isRemoved() || currentLivid == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && client.player.hasEffect(MobEffects.BLINDNESS)) {
            return;
        }
        // Match Livid (killer560, 2026-10-18): the highlight and the tracer take the Livid's own color. Custom: the two
        // colors set in the menu, each on its own.
        boolean match = cfg.getColourMode() == LividSolverConfig.ColourMode.MATCH;
        float[] hc = match ? currentLivid.color : WorldRenderUtils.argbToFloats(cfg.getHighlightColour());
        float[] tc = hc;
        com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver solver = com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.LIVID;
        AABB box = lividEntity.getBoundingBox();
        // The solver's Waypoint Style: an outline, or a see-through full block (SolverEspRender does the drawing).
        if (com.killer560.hub.util.HighlightSuppression.iced.test(lividEntity)) {
            // The iced box is what shows; the line below stays.
        } else {
            SolverEspRender.renderStyled(solver, -1, context, box, hc[0], hc[1], hc[2], 0.45f, 1f, 2f);
        }
        // killer560, 2026-09-20: "add an option to draw a line to the correct livid".
        if (cfg.isShowLine() && client.player != null
                && (SolverEspRender.throughWalls(solver)
                || LIVID_SIGHT.to(client, lividEntity))) {
            lineFrames++;
            Vec3 target = box.getCenter();
            // WorldRenderUtils.tracerOrigin(context), not client.player.getEyePosition() - see that method's doc for
            // the head-instead-of-crosshair bug killer560 reported on doorkeys/wither ESP's tracers (this one
            // moves the same way).
            SolverEspRender.renderLineStrip(solver, context, List.of(WorldRenderUtils.tracerOrigin(context), target),
                    tc[0], tc[1], tc[2], 1f, cfg.getTracerThickness());
        }
    }

    private static void reset() {
        currentLivid = null;
        lividEntity = null;
        invulnTicks = 0;
        resolveCounter = 0;
        hideActive = false;
        stableResolves = 0;
        fightStarted = false;
        confirmed = false;
        seenAt = null;
        seenEntity = null;
        announced = null;
        announces = 0;
    }

    /** For the testkit: Ice Spray titles shown since the client started. */
    /** Ticks of Livid's opening invulnerability left (0 before his welcome line and once it is over). */
    public static int invulnTicks() {
        return invulnTicks;
    }

    /** The real Livid's entity once the solver found him and the clue can be believed, else null. */
    public static Entity realLivid() {
        Entity e = confirmed ? lividEntity : null;
        return e == null || e.isRemoved() ? null : e;
    }

    public static int iceSprayAlerts() {
        return iceSprayAlerts;
    }

    /** For the testkit: the last party announcement sent, or null. */
    public static String lastAnnouncement() {
        return lastAnnouncement;
    }

    /** For the testkit: the identified Livid's entity name ("Hockey Livid"), or null. */
    public static String currentLividName() {
        return currentLivid == null ? null : currentLivid.entityName + " Livid";
    }

    /** The invuln timer's text: "120t", or "6.0s" when Timer Unit is Seconds (killer560, 2026-11-01). */
    static String timerText(int ticks) {
        boolean seconds = LividSolverConfig.getInstance().isTimerSeconds();
        // Asked every frame (render and width) but moves once a tick.
        if (timerCached == null || ticks != timerCachedTicks || seconds != timerCachedSeconds) {
            String t = seconds ? String.format(java.util.Locale.US, "%.1fs", ticks / 20.0) : ticks + "t";
            if (!Minecraft.getInstance().isSameThread()) return t;
            timerCached = t;
            timerCachedTicks = ticks;
            timerCachedSeconds = seconds;
        }
        return timerCached;
    }

    private static String timerCached;
    private static int timerCachedTicks;
    private static boolean timerCachedSeconds;

    public static final class InvulnTimerHudElement extends BasicHud {
        public InvulnTimerHudElement() {
            super("livid_invuln_timer", "Livid Invulnerability Timer", 10, 400);
        }


        @Override
        public int width() {
            // The drawn text (2026-10-07 box audit: it was a fixed 140 round "Livid: 120t").
            return Minecraft.getInstance().font.width("§aLivid: " + timerText(Math.max(0, invulnTicks)));
        }

        @Override
        public int height() {
            return com.killer560.hub.hud.HudText.ROW;
        }

        @Override
        public boolean isEnabledInSettings() {
            // Settings only. Livid only exists on floor 5, but that is the draw stamp's half of the answer -
            // render() below is what knows whether the timer was actually on screen.
            LividSolverConfig cfg = LividSolverConfig.getInstance();
            return cfg.isEnabled() && cfg.isShowTimer();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            if (!LividSolverConfig.getInstance().isEnabled() || !LividSolverConfig.getInstance().isShowTimer()
                    || HudVisibility.hidesHud() || invulnTicks <= 0) {
                return;
            }
            String color = invulnTicks > INVULN_TICKS * 2 / 3 ? "§a" : invulnTicks > INVULN_TICKS / 3 ? "§e" : "§c";
            String text = color + "Livid: " + timerText(invulnTicks);
            HudSeen.markDrawn(id());
            graphics.text(Minecraft.getInstance().font, text, x, y, 0xFFFFFFFF, false);
        }
    }
}
