package com.killer560.hub.maxor;

import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.witherdragons.ServerTickClock;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McEntities;

/**
 * Maxor's Crystals (F7/M7 phase 1): respawn timer, place timer with a personal best, unplaced-crystal alert and
 * the active-crystals counter. All default OFF ({@link MaxorConfig}). No pad coordinates ship: the highlight
 * boxes only End Crystals really in the world. A placement time can read ~50 ms high (seen on the next client tick).
 */
public final class MaxorCrystalsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-maxor");

    private static final Pattern PICKUP = Pattern.compile("^(\\w+) picked up an Energy Crystal!");
    private static final Pattern SPAWN = Pattern.compile(
            "^\\[BOSS] Maxor: THAT BEAM! IT HURTS! IT HURTS!!$|^\\[BOSS] Maxor: YOU TRICKED ME!$");
    private static final Pattern ACTIVE = Pattern.compile("^(\\d)/(\\d) Energy Crystals are now active!$");

    /** From the respawn line to the next set on its towers: 40 server ticks (measured against the tower crystal's add packet). */
    private static final int RESPAWN_TICKS = 40;
    /** The crystal's spawn Y and the 2D range from the player. */
    private static final int PLACE_Y = 224;
    private static final double PLACE_RANGE = 5.0;
    private static final int CRYSTAL_HOTBAR_SLOT = 8;
    /** How long the pickup-to-place stopwatch may stay armed before the entity scan gives up (see {@link #tick}). */
    private static final long STOPWATCH_TIMEOUT_MS = 60_000L;

    public static final HudElement HUD = new CrystalsHud();

    private static final Set<Integer> SEEN_CRYSTALS = new HashSet<>();

    private static Object lastLevel = null;
    private static boolean tickSubscribed = false;
    private static long pickupTimeMs = 0L;
    private static int tickTimer = -1;
    private static int activeCrystals = 0;
    private static int totalCrystals = 0;
    /** Crystal phases finished this world: each phase ends on its own "2/2 Energy Crystals are now active!" line. */
    private static int phasesDone = 0;
    /**
     * Server ticks left before the "Active" counter drops to 0 on its own; -1 when no laser line is pending. Backstop for a
     * client that never sees the next set's tower crystal ({@link #watchNextSet}); runs {@link #NEXT_SET_SLACK_TICKS} past the respawn.
     */
    private static int nextSetTicks = -1;
    private static final int NEXT_SET_SLACK_TICKS = 10;

    private MaxorCrystalsFeature() {
    }

    public static void register() {
        MaxorConfig.getInstance();
        // ChatObserver (not Fabric CHAT/GAME) so a line another mod canceled and re-added still arrives.
        ChatObserver.subscribe(MaxorCrystalsFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("MaxorCrystalsFeature.tick", MaxorCrystalsFeature::tick));
        ensureTickSubscribed();
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Maxor Crystals render", () -> MaxorConfig.getInstance().getHighlightRaw()), context -> {
            if (!SkyblockGate.allows()) return;
            MaxorCrystalsRenderer.render(context);
        }));
        LOGGER.debug("[Maxor] Registered (all features default OFF)");
    }

    private static void ensureTickSubscribed() {
        if (tickSubscribed) return;
        tickSubscribed = true;
        ServerTickClock.register();
        PerTickServerClock.register();
        PerTickServerClock.subscribe(MaxorCrystalsFeature::onServerTick);
    }

    public static void reset() {
        SEEN_CRYSTALS.clear();
        HIGHLIGHT_BOXES.clear();
        alertShown = false;
        pickupTimeMs = 0L;
        tickTimer = -1;
        activeCrystals = 0;
        totalCrystals = 0;
        phasesDone = 0;
        nextSetTicks = -1;
    }

    /** Countdown on this mod's shared server-tick clock. */
    private static void onServerTick() {
        if (tickTimer > 0) {
            if (--tickTimer == 0) {
                com.killer560.hub.util.TickAudit.predict("Maxor crystals", 0);
            }
        } else if (tickTimer == 0) {
            tickTimer = -1;
        }
        if (nextSetTicks > 0) {
            nextSetTicks--;
        } else if (nextSetTicks == 0) {
            nextSetReady("backstop, no tower crystal seen");
        }
    }

    /** The laser fired and the next set is on its towers: the pads are empty, so the counter reads 0 of the total. */
    private static void nextSetReady(String why) {
        if (nextSetTicks >= 0 && why.startsWith("crystal")) {
            com.killer560.hub.util.TickAudit.truth("Maxor crystals", why);
        }
        nextSetTicks = -1;
        if (totalCrystals > 0 && activeCrystals != 0) {
            LOGGER.info("[Maxor] next crystal set up ({}): active {}/{} -> 0/{}", why, activeCrystals, totalCrystals, totalCrystals);
            activeCrystals = 0;
        }
    }

    /** While a laser line is pending, the first End Crystal seen off the pylon height (on a tower) is the next set. */
    private static void watchNextSet(Minecraft client) {
        if (nextSetTicks < 0) return;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity.getType() == McEntities.END_CRYSTAL && (int) Math.floor(entity.getY()) != PLACE_Y) {
                nextSetReady("crystal on a tower at y " + (int) Math.floor(entity.getY()));
                return;
            }
        }
    }

    /** True while a laser line waits for the next set (the add-entity packet hook asks this first). */
    public static boolean awaitingNextSet() { return nextSetTicks >= 0; }

    /** Called from the add-entity packet hook ({@code WitherDragonsPackets.onAddEntity}) while {@link #awaitingNextSet()}. */
    public static void onEntityAdded(Entity entity) {
        if (nextSetTicks >= 0 && entity != null && entity.getType() == McEntities.END_CRYSTAL
                && (int) Math.floor(entity.getY()) != PLACE_Y) {
            nextSetReady("crystal on a tower at y " + (int) Math.floor(entity.getY()));
        }
    }

    /** The counter's numbers, for the testkit: {active, total}; total 0 means no line seen yet (row hidden). */
    /** Testkit: whether the HUD shows the Active line now (P1 only). */
    public static boolean counterShown() {
        return MaxorConfig.getInstance().isActiveCounterEnabled() && totalCrystals > 0 && inP1();
    }

    public static int phasesDone() { return phasesDone; }

    public static int[] activeCounter() { return new int[]{activeCrystals, totalCrystals}; }

    private static void onChat(Component message) {
        String plain = ChatObserver.strip(message);
        // PICKUP and ACTIVE need "Energy Crystal", SPAWN "Maxor".
        if (!plain.contains("Energy Crystal") && !plain.contains("Maxor")) return;
        MaxorConfig cfg = MaxorConfig.getInstance();

        if (cfg.isPlaceTimerEnabled()) {
            Matcher pickup = PICKUP.matcher(plain);
            if (pickup.find() && pickup.group(1).equalsIgnoreCase(selfName())) {
                pickupTimeMs = System.currentTimeMillis();
                // Seed SEEN_CRYSTALS so crystals already on their pads do not read as fresh spawns.
                snapshotVisibleCrystals();
            }
        }
        if (SPAWN.matcher(plain).matches()) {
            // Logged whether or not the switch is on, so a test shows which of the two it was.
            LOGGER.info("[Maxor] respawn line seen: switch={} countdown={} ticks", cfg.isSpawnTimerEnabled(), RESPAWN_TICKS);
            if (cfg.isSpawnTimerEnabled()) {
                tickTimer = RESPAWN_TICKS;
            }
            nextSetTicks = RESPAWN_TICKS + NEXT_SET_SLACK_TICKS;
            com.killer560.hub.util.TickAudit.predict("Maxor crystals", RESPAWN_TICKS);
        }
        Matcher active = ACTIVE.matcher(plain);
        if (active.matches()) {
            activeCrystals = Integer.parseInt(active.group(1));
            totalCrystals = Integer.parseInt(active.group(2));
            if (totalCrystals > 0 && activeCrystals == totalCrystals) phasesDone++;
        }
    }

    private static String selfName() {
        Minecraft client = Minecraft.getInstance();
        return client.getUser() == null ? "" : client.getUser().getName();
    }

    /**
     * Scans for the crystal you just placed, only while the pickup-to-place stopwatch runs (Place Timer on, own pickup
     * seen, F7/M7). {@link #STOPWATCH_TIMEOUT_MS} ends a scan whose placement is never seen.
     */
    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            reset();
        }
        if (client.player == null || client.level == null) {
            alertShown = false;
            return;
        }
        refreshAlert(client);
        refreshHighlightBoxes(client);
        watchNextSet(client);
        if (pickupTimeMs == 0L) {
            if (!SEEN_CRYSTALS.isEmpty()) {
                SEEN_CRYSTALS.clear();
            }
            return;
        }
        if (System.currentTimeMillis() - pickupTimeMs > STOPWATCH_TIMEOUT_MS) {
            pickupTimeMs = 0L;
            SEEN_CRYSTALS.clear();
            return;
        }
        if (!MaxorConfig.getInstance().isPlaceTimerEnabled()
                || !com.killer560.hub.secrets.DungeonState.isF7OrM7()) {
            return;
        }
        // Newly visible End Crystals; see the one-tick caveat in the class doc.
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity.getType() == McEntities.END_CRYSTAL && SEEN_CRYSTALS.add(entity.getId())) {
                onCrystalEntity(entity);
            }
        }
    }

    /** The crystal boxes {@link MaxorCrystalsRenderer} draws, refreshed once per client tick, not walked per frame. */
    private static final java.util.List<net.minecraft.world.phys.AABB> HIGHLIGHT_BOXES = new java.util.ArrayList<>();

    static java.util.List<net.minecraft.world.phys.AABB> highlightBoxes() { return HIGHLIGHT_BOXES; }

    private static void refreshHighlightBoxes(Minecraft client) {
        if (!MaxorConfig.getInstance().isHighlightEnabled() || !inP1()) {
            if (!HIGHLIGHT_BOXES.isEmpty()) {
                HIGHLIGHT_BOXES.clear();
            }
            return;
        }
        HIGHLIGHT_BOXES.clear();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity.getType() == McEntities.END_CRYSTAL) {
                HIGHLIGHT_BOXES.add(entity.getBoundingBox());
            }
        }
    }

    /** Whether the unplaced-crystal warning is up; recomputed once per client tick since the HUD asks three times a frame. */
    private static boolean alertShown = false;

    private static void refreshAlert(Minecraft client) {
        if (!MaxorConfig.getInstance().isPlaceAlertEnabled()) {
            alertShown = false;
            return;
        }
        boolean p1 = inP1();
        boolean holding = holdingUnplacedCrystal();
        CrystalsHud.logAlertChecks(client, p1, holding);
        alertShown = p1 && holding;
    }

    /** Marks every End Crystal currently in the world as already seen (called when the stopwatch arms). */
    private static void snapshotVisibleCrystals() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) return;
        SEEN_CRYSTALS.clear();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity.getType() == McEntities.END_CRYSTAL) {
                SEEN_CRYSTALS.add(entity.getId());
            }
        }
    }

    /** y == 224 and within 5 blocks (2D) of you stops the placement stopwatch. */
    public static void onCrystalEntity(Entity entity) {
        MaxorConfig cfg = MaxorConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isPlaceTimerEnabled() || pickupTimeMs == 0L || entity == null || client.player == null) return;
        if ((int) Math.floor(entity.getY()) != PLACE_Y) return;
        double dx = entity.getX() - client.player.getX();
        double dz = entity.getZ() - client.player.getZ();
        if (Math.sqrt(dx * dx + dz * dz) >= PLACE_RANGE) return;
        long elapsedMs = System.currentTimeMillis() - pickupTimeMs;
        pickupTimeMs = 0L;
        long best = cfg.getBestPlaceMs();
        boolean isPb = best == 0L || elapsedMs < best;
        if (isPb) {
            cfg.setBestPlaceMs(elapsedMs);
            cfg.save();
        }
        String seconds = String.format(Locale.US, "%.3f", elapsedMs / 1000.0);
        String previous = best == 0L ? "none" : String.format(Locale.US, "%.3fs", best / 1000.0);
        if (isPb) {
            ModChat.send("Maxor", ModChat.text("Crystal placed in "), ModChat.value(seconds + "s"),
                    ModChat.good(" (PB)"), ModChat.dim(" old best: " + previous));
        } else {
            ModChat.send("Maxor", ModChat.text("Crystal placed in "), ModChat.value(seconds + "s"),
                    ModChat.dim(" best: " + previous));
        }
    }

    /** F7 phase 1 only: chat-driven phase first, position fallback, via {@link Floor7Tracker}. */
    static boolean inP1() {
        if (!Floor7Tracker.inF7Boss()) return false;
        Floor7Tracker.Phase phase = Floor7Tracker.getPhase() == Floor7Tracker.Phase.UNKNOWN
                ? Floor7Tracker.getPhaseAt() : Floor7Tracker.getPhase();
        return phase == Floor7Tracker.Phase.P1;
    }

    /** Hotbar slot 8 holding an "Energy Crystal". */
    private static boolean holdingUnplacedCrystal() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return false;
        ItemStack stack = client.player.getInventory().getItem(CRYSTAL_HOTBAR_SLOT);
        if (stack == null || stack.isEmpty()) return false;
        return "energy crystal".equalsIgnoreCase(ChatObserver.strip(stack.getHoverName().getString()));
    }

    /** Movable/scalable in the HUD editor; drawn by {@code hud/HudInGameRenderer} (its id is in
     *  {@code UNDRAWN_ELEMENT_IDS}). Up to three lines: respawn countdown, unplaced-crystal alert, active counter. */
    private static final class CrystalsHud implements HudElement {

        @Override
        public String id() { return "maxor_crystals"; }

        @Override
        public String displayName() { return "Maxor's Crystals"; }

        @Override
        public int defaultX() { return com.killer560.hub.hud.F7HudSlots.x(com.killer560.hub.hud.F7HudSlots.MAXOR_CRYSTALS); }

        @Override
        public int defaultY() {
            // The F7 boss column on the right (hud/F7HudSlots).
            return com.killer560.hub.hud.F7HudSlots.y(com.killer560.hub.hud.F7HudSlots.MAXOR_CRYSTALS);
        }

        /** The last alert check written to the log, so a line is written only when one of the checks changes. */
        private static String lastAlertCheck = "";

        /** Writes the alert's inputs to the log whenever they change: the phase, the slot-9 item, and the verdict. */
        static void logAlertChecks(Minecraft client, boolean p1, boolean holding) {
            ItemStack slot = client.player == null ? ItemStack.EMPTY
                    : client.player.getInventory().getItem(CRYSTAL_HOTBAR_SLOT);
            String check = "inF7Boss=" + Floor7Tracker.inF7Boss() + " phase=" + Floor7Tracker.getPhase()
                    + " phaseAt=" + Floor7Tracker.getPhaseAt() + " p1=" + p1
                    + " slot9='" + (slot == null || slot.isEmpty() ? "(empty)" : ChatObserver.strip(slot.getHoverName().getString()))
                    + "' holding=" + holding;
            if (!check.equals(lastAlertCheck)) {
                lastAlertCheck = check;
                LOGGER.info("[Maxor] alert check: {} -> shown={}", check, p1 && holding);
            }
        }

        /** The rows drawn right now (the editor's sample or the live ones); render() and the box both read it. */
        private static String crystalLine;
        private static int crystalTicks;

        private static java.util.List<String> lines() {
            Minecraft client = Minecraft.getInstance();
            MaxorConfig cfg = MaxorConfig.getInstance();
            if (McCompat.screen(client) instanceof HudEditorScreen) {
                return java.util.List.of("§bCrystals: §f1.70", "§e⚠ §bCrystal §e⚠", "§6Active: §e2§7/§e5");
            }
            java.util.List<String> out = new java.util.ArrayList<>(3);
            if (cfg.isSpawnTimerEnabled() && tickTimer >= 0) {
                // Moves once a server tick, so it is cached rather than formatted per frame.
                int ticks = tickTimer;
                if (!client.isSameThread()) {
                    out.add("§bCrystals: §f" + String.format(Locale.US, "%.2f", ticks / 20.0));
                } else {
                    if (crystalLine == null || crystalTicks != ticks) {
                        crystalLine = "§bCrystals: §f" + String.format(Locale.US, "%.2f", ticks / 20.0);
                        crystalTicks = ticks;
                    }
                    out.add(crystalLine);
                }
            }
            if (alertShown && cfg.isPlaceAlertEnabled()) {
                out.add("§e⚠ §bCrystal §e⚠");
            }
            // P1 only.
            if (cfg.isActiveCounterEnabled() && totalCrystals > 0 && inP1()) {
                out.add("§6Active: §e" + activeCrystals + "§7/§e" + totalCrystals);
            }
            return out;
        }

        @Override
        public int width() { return com.killer560.hub.hud.HudText.width(lines()); }

        @Override
        public int height() { return com.killer560.hub.hud.HudText.height(lines().size(), 10); }

        @Override
        public boolean isEnabledInSettings() {
            // Settings only - F7/M7 is the draw stamp's half of the answer.
            MaxorConfig cfg = MaxorConfig.getInstance();
            return cfg.isSpawnTimerEnabled() || cfg.isPlaceAlertEnabled() || cfg.isActiveCounterEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            Minecraft client = Minecraft.getInstance();
            java.util.List<String> rows = lines();
            for (int row = 0; row < rows.size(); row++) {
                graphics.text(client.font, rows.get(row), x, y + row * 10, 0xFFFFFFFF, true);
            }
            // All three rows are optional, so the row count is the only honest "did anything land on screen" answer.
            if (!rows.isEmpty() && !(McCompat.screen(client) instanceof HudEditorScreen)) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
