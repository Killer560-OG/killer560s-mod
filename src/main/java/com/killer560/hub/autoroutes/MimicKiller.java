package com.killer560.hub.autoroutes;

import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SlotLoan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Kill Mimic: after OUR click on a trapped chest ({@link AwaitEvents#onLocalBlockClick}) it waits for the route to be between nodes,
 * swaps to the item, aims and uses it: a wither blade once straight down, a Spirit Sceptre every interact delay until the mimic is seen
 * dying, the Mimic Timeout, or a movement key. The first {@link RouteExecutor#BAT_DOWN_USES} sceptre uses go straight down, the rest AT
 * the mimic while its bat can reach it. Then the held slot goes back. While it runs a route starts no node ({@link #isBusy}).
 */
public final class MimicKiller {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoroutes");

    /** Longest it waits for a running node to finish before giving up on the mimic. */
    private static final int PENDING_TIMEOUT = 100;
    private static final int AIM_TIMEOUT = 20;
    /**
     * Every straight-down Kill Mimic use goes out at exactly this pitch, with either item, in either mode. Legit mode turns the camera
     * there and waits for it to read exactly 90.0; obvious mode sends it in the packet.
     */
    static final float STRAIGHT_DOWN = 90f;
    /** Legit Hyperion: how long it keeps aiming down before giving up WITHOUT using it. */
    private static final int AIM_GIVE_UP = 60;

    /** RESTORE: finished; the slot he held goes back on the first tick a swap does not follow a use (GrimAC PacketOrderE). */
    private enum State { IDLE, PENDING, AIM, USING, SWAP, RESTORE }
    /** Longest a RESTORE waits for a tick with no use before it hands the slot back anyway. */
    private static final int RESTORE_MAX_TICKS = 10;

    private static State state = State.IDLE;
    /** The item in use now: HYPERION or SPIRIT_SCEPTRE (Both runs the Hyperion, then the sceptre). */
    private static AutoRoutesConfig.KillMimic mode;
    /** Both: the Spirit Sceptre's hotbar slot while it still has to follow the Hyperion, else -1. */
    private static int sceptreSlot = -1;
    /** Both: ticks after the Hyperion use before the sceptre follows, so a kill by the Hyperion is seen first. */
    private static final int BOTH_WAIT = 3;
    private static int itemSlot;
    private static final SlotLoan HAND = new SlotLoan();
    private static int armedAt;
    private static int stateTicks;
    private static int lastUseTick;
    private static int uses;
    private static boolean[] keysAtStart;
    /** The trapped chest this run is for (its center). */
    private static Vec3 chestAt;
    /** Past this from the chest, nothing it sends can reach the mimic (the mimic stays within AwaitEvents' 8 of its chest): he has left it. */
    private static final double LEFT_CHEST = 16.0;
    /** ChestWindows.count() when the chest was clicked; the client tick its window came (-1 none yet); lag mark then. */
    private static int windowMark;
    private static int windowAt = -1;
    private static long windowLag;
    /** Ticks after the chest's window with no mimic by it before it counts as a plain chest, plus any server stall since the window. */
    private static final int NO_MIMIC_TICKS = 4;

    private MimicKiller() {
    }

    /** Auto Clear (its Secret Aura clicks the trapped chest) needs no Auto Routes switch to have the mimic killed. */
    static boolean worksWithoutRoutes() {
        return state != State.IDLE || com.killer560.hub.modules.Modules.installed("autoclear") && com.killer560.hub.autoclear.AutoClearFeature.isAvailable();
    }

    public static boolean isBusy() {
        return state != State.IDLE;
    }

    /** Lets go now (his left click skipped the node it held): the slot he held goes back, as when it finishes. */
    static void cancel(Minecraft client, String why) {
        if (state != State.IDLE) {
            finish(client, client.player, why);
        }
    }

    /** From {@link AwaitEvents}: we just clicked a trapped chest. */
    static void onTrappedChestClicked(Minecraft client, BlockPos chest) {
        if (com.killer560.hub.macrostop.MacroStop.movementHeld()) return;
        AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
        AutoRoutesConfig.KillMimic m = cfg.getKillMimic();
        LocalPlayer player = client.player;
        if (m == AutoRoutesConfig.KillMimic.OFF || state != State.IDLE || player == null || !(cfg.isEnabled() || worksWithoutRoutes())
                || !com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            LOGGER.info("[Mimic] trapped chest at {} not acted on: mode={} state={} player null={} enabled={} inDungeon={}",
                    chest.toShortString(), m, state, player == null, cfg.isEnabled(),
                    com.killer560.hub.secrets.DungeonState.isInDungeon());
            return;
        }
        if (cfg.masterSkipNow()) {
            LOGGER.info("[Mimic] trapped chest at {} not acted on: Master Mode, Skip Kills on", chest.toShortString());
            return;
        }
        int slot = ItemIdentity.findHotbarSlot(player, m.itemId());
        int bat = m == AutoRoutesConfig.KillMimic.BOTH ? ItemIdentity.findHotbarSlot(player, "BAT_WAND") : -1;
        if (m == AutoRoutesConfig.KillMimic.BOTH) {
            // Both: the Hyperion first and the sceptre after it; with only one of the two in the hotbar, that one alone.
            boolean hype = slot >= 0;
            slot = hype ? slot : bat;
            bat = hype ? bat : -1;
            m = hype ? AutoRoutesConfig.KillMimic.HYPERION : AutoRoutesConfig.KillMimic.SPIRIT_SCEPTRE;
        }
        if (slot < 0) {
            LOGGER.info("[Mimic] trapped chest at {} not acted on: no {} in the hotbar", chest.toShortString(), m.label());
            AutoRoutesFeature.chatBad("Kill Mimic: no " + (cfg.getKillMimic() == AutoRoutesConfig.KillMimic.BOTH
                    ? "wither blade or Spirit Sceptre" : m == AutoRoutesConfig.KillMimic.HYPERION ? "wither blade"
                    : "Spirit Sceptre") + " in the hotbar.");
            return;
        }
        mode = m;
        sceptreSlot = bat;
        chestAt = Vec3.atCenterOf(chest);
        windowMark = com.killer560.hub.util.ChestWindows.count();
        windowAt = -1;
        itemSlot = slot;
        armedAt = AwaitEvents.now();
        uses = 0;
        aimedAt = null;
        state = State.PENDING;
        stateTicks = 0;
        LOGGER.info("[AutoRoutes] Kill Mimic: trapped chest at {} - {} from slot {}", chest.toShortString(), m.label(),
                slot + 1);
    }

    /** Every client tick, before the route's own tick. */
    static void tick(Minecraft client) {
        if (state == State.IDLE) {
            return;
        }
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null) {
            finish(client, null, "world change");
            return;
        }
        stateTicks++;
        if (state == State.RESTORE) {
            if (com.killer560.hub.util.HotbarSelect.swapWouldFlag() && stateTicks <= RESTORE_MAX_TICKS) {
                return;
            }
            LOGGER.info("[Mimic] slot {} handed back {} tick(s) after finishing (no use before it in that server tick)",
                    HAND.slot(player) + 1, stateTicks);
            RouteExecutor.giveBack(client, player, HAND);
            state = State.IDLE;
            return;
        }
        if (AwaitEvents.mimicKilledSince(armedAt)) {
            finish(client, player, "mimic killed after " + uses + " use(s)");
            return;
        }
        // Not every trapped chest is the mimic: one that opens as a plain chest with no new baby zombie by it a few ticks later has none.
        if (windowAt < 0 && com.killer560.hub.util.ChestWindows.since(windowMark)) {
            windowAt = AwaitEvents.now();
            windowLag = com.killer560.hub.util.ServerLag.mark();
        }
        if (windowAt >= 0 && AwaitEvents.liveMimic(client) == null
                && AwaitEvents.now() - windowAt > NO_MIMIC_TICKS + com.killer560.hub.util.ServerLag.ticksSince(windowLag)) {
            finish(client, player, "the chest opened as a plain chest - no mimic came out in "
                    + (AwaitEvents.now() - windowAt) + " tick(s)");
            return;
        }
        if (chestAt != null && player.position().distanceTo(chestAt) > LEFT_CHEST) {
            finish(client, player, String.format(java.util.Locale.ROOT,
                    "he left the trapped chest (%.1f blocks from it) - nothing from here reaches its mimic",
                    player.position().distanceTo(chestAt)));
            return;
        }
        if (HAND.overruled(player)) {
            finish(client, player, "you picked another slot"); // the next use would go with his item
            return;
        }
        boolean legit = AutoRoutesConfig.getInstance().isLegitMode();
        switch (state) {
            case PENDING -> {
                // Also wait out an aura's body turn: its hand-back a tick later writes the rotation and would undo the aim.
                if (com.killer560.hub.util.HotbarSelect.swapWouldFlag() && stateTicks <= PENDING_TIMEOUT) {
                    // The chest click that armed this (or any right click) left in this server tick: the swap goes next tick, never after it (GrimAC PacketOrderE).
                    logWait(AwaitEvents.now(), "pending-orderE", "pending: a " + com.killer560.hub.util.HotbarSelect
                            .orderConflict() + " already went out this server tick - the swap goes next tick");
                    return;
                }
                com.killer560.hub.util.TurnFirst.clearWatch(player);
                if (!RouteExecutor.mayYieldToMimic() || com.killer560.hub.util.TurnFirst.anyTurnOut()) {
                    boolean nodeBusy = !RouteExecutor.mayYieldToMimic();
                    logWait(AwaitEvents.now(), nodeBusy ? "pending-node" : "pending-turn", "pending " + stateTicks + "/"
                            + PENDING_TIMEOUT + " tick(s): " + (nodeBusy ? "a route node is acting"
                            : "an aura's body turn is still out"));
                    if (stateTicks > PENDING_TIMEOUT) {
                        finish(client, player, "the route's node never finished");
                    }
                    return;
                }
                HAND.mark(player);
                LOGGER.info("[Mimic] start: selecting slot {} ({}) from slot {}, {} aim, waited {} tick(s), tick={}",
                        itemSlot + 1, mode.label(), HAND.slot(player) + 1, legit ? "camera" : "packet", stateTicks,
                        AwaitEvents.now());
                RouteExecutor.select(client, player, itemSlot);
                keysAtStart = movementKeys(client);
                if (legit) {
                    RouteRotation.beginApproach(player.getYRot(), STRAIGHT_DOWN, false, 0f, 0f);
                }
                state = State.AIM;
                stateTicks = 0;
            }
            case AIM -> {
                if (tookControl(client)) {
                    finish(client, player, "you moved");
                    return;
                }
                // The route lets go of sneak while this holds it; a sceptre's use, or a legit one, goes out once the server
                // has shift up. A bare Wither Impact is the same sneaking.
                boolean sneakDown = (legit || mode != AutoRoutesConfig.KillMimic.HYPERION)
                        && player.getLastSentInput().shift() && stateTicks <= AIM_TIMEOUT;
                boolean turning = legit && !RouteRotation.settled(1.0f) && stateTicks <= AIM_TIMEOUT;
                if (legit && player.getXRot() != STRAIGHT_DOWN) {
                    // NEVER at any other pitch: keep aiming (re-issued if something moved the approach), and past AIM_GIVE_UP give up with nothing used.
                    if (stateTicks > AIM_GIVE_UP) {
                        AutoRoutesFeature.chatBad("Kill Mimic: could not aim straight down - nothing used.");
                        finish(client, player, String.format(java.util.Locale.ROOT,
                                "gave up: pitch %s after %d ticks, %s not used", Float.toString(player.getXRot()),
                                stateTicks, mode.label()));
                        return;
                    }
                    logWait(AwaitEvents.now(), "aim-pitch", "aiming down: camera pitch " + player.getXRot() + " after "
                            + stateTicks + " tick(s) (gives up at " + AIM_GIVE_UP + ")");
                    if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                        RouteRotation.beginApproach(player.getYRot(), STRAIGHT_DOWN, false, 0f, 0f);
                    }
                    return;
                }
                if (sneakDown || turning) {
                    logWait(AwaitEvents.now(), sneakDown ? "aim-sneak" : "aim-turn", sneakDown
                            ? "use held: the server still has sneak down (tick " + stateTicks + " of " + AIM_TIMEOUT + ")"
                            : "use held: camera still turning (tick " + stateTicks + " of " + AIM_TIMEOUT + ")");
                    return;
                }
                // The trapped chest click that armed this is unpaired on the server, whose look still points at the chest: it must hear the straight-down look first (util/RightClick).
                if (RouteExecutor.turnFirst(player, player.getYRot(), STRAIGHT_DOWN, "[AutoRoutes] Kill Mimic")) {
                    return;
                }
                if (yieldsToHisClick(client)) {
                    return;
                }
                use(client, player);
                if (mode == AutoRoutesConfig.KillMimic.HYPERION && sceptreSlot >= 0
                        && !AutoRoutesConfig.getInstance().masterOneTryNow()) {
                    // Both: the sceptre follows if the mimic still lives (the top of tick finishes first when it died).
                    state = State.SWAP;
                    stateTicks = 0;
                    return;
                }
                if (mode == AutoRoutesConfig.KillMimic.HYPERION) {
                    // Once: Wither Impact straight down implodes where he stands.
                    finish(client, player, "wither impact used");
                    return;
                }
                if (AutoRoutesConfig.getInstance().masterOneTryNow()) {
                    finish(client, player, "Master Mode, One Try: one use sent");
                    return;
                }
                state = State.USING;
                stateTicks = 0;
            }
            case SWAP -> {
                if (tookControl(client)) {
                    finish(client, player, "you moved");
                    return;
                }
                // The Hyperion's use left this server tick: the swap goes next tick, never after it (PacketOrderE).
                if (stateTicks < BOTH_WAIT || com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
                    return;
                }
                LOGGER.info("[AutoRoutes] Kill Mimic: the mimic lives {} tick(s) after the Hyperion - Spirit Sceptre from slot {}",
                        stateTicks, sceptreSlot + 1);
                RouteExecutor.select(client, player, sceptreSlot);
                mode = AutoRoutesConfig.KillMimic.SPIRIT_SCEPTRE;
                sceptreSlot = -1;
                uses = 0; // the sceptre's own first uses go straight down, then at the mimic
                state = State.USING;
                stateTicks = 0;
            }
            case USING -> {
                if (tookControl(client)) {
                    finish(client, player, "you moved");
                    return;
                }
                // Spirit Sceptre: the longest it keeps using for one mimic, the Mimic Timeout setting.
                int useTimeout = AutoRoutesConfig.getInstance().getMimicTimeoutTicks();
                if (stateTicks > useTimeout) {
                    AutoRoutesFeature.chatBad(String.format(java.util.Locale.US,
                            "Kill Mimic: the mimic did not die in %.1f s.", useTimeout / 20.0));
                    finish(client, player, "timed out");
                    return;
                }
                int delay = Math.max(1, AutoRoutesConfig.getInstance().getInteractDelayTicks());
                // Past the first two uses straight down, the rest go AT the mimic while its bat can reach it (a floor blast reaches six blocks).
                if (uses >= RouteExecutor.BAT_DOWN_USES) {
                    net.minecraft.world.entity.monster.zombie.Zombie mimic = AwaitEvents.liveMimic(client);
                    if (mimic != null && RouteExecutor.sceptreReaches(client, player, mimic)) {
                        tickAimedUse(client, player, mimic, legit, delay);
                        return;
                    }
                    if (aimedAt != null) {
                        aimedAt = null;
                        LOGGER.info("[AutoRoutes] Kill Mimic: {} - back to straight down", mimic == null
                                ? "no live mimic seen by the chest" : "the mimic is out of the sceptre's reach");
                    }
                }
                // Each further Spirit Sceptre use too: only while the camera reads exactly 90.0 in legit mode.
                if (legit && player.getXRot() != STRAIGHT_DOWN) {
                    if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                        RouteRotation.beginApproach(player.getYRot(), STRAIGHT_DOWN, false, 0f, 0f);
                    }
                    return;
                }
                if (AwaitEvents.now() - lastUseTick >= delay && !yieldsToHisClick(client)
                        && !RouteExecutor.turnFirst(player, player.getYRot(), STRAIGHT_DOWN, "[AutoRoutes] Kill Mimic")) {
                    use(client, player);
                }
            }
            default -> {
            }
        }
    }

    /** The mimic the aimed uses are going at, or null while they go straight down (for the once-per-change log lines). */
    private static Integer aimedAt;
    /** How near the look the server last heard must be to the mimic's for an obvious-mode use to go at it. */
    private static final float TOLD_DEGREES = 2f;
    /** Legit mode: how near the camera must be to the mimic's look before a use goes (the bat node's tolerance). */
    private static final float LEGIT_AIM_TOLERANCE = 6f;

    /**
     * One tick of a Spirit Sceptre use AT the mimic's center, from his eye (yaw a delta on his running value, pitch within +-90). Obvious
     * mode turns the body and uses only once the server has heard that look in a movement packet (else BadPacketsJ); legit mode eases the
     * camera and uses once within {@link #LEGIT_AIM_TOLERANCE}. Uses stay an interact delay apart.
     */
    private static void tickAimedUse(Minecraft client, LocalPlayer player,
                                     net.minecraft.world.entity.monster.zombie.Zombie mimic, boolean legit, int delay) {
        net.minecraft.world.phys.Vec3 at = mimic.getBoundingBox().getCenter();
        var r = com.killer560.hub.livemap.autoclear.TeleportUtils.getDirection(player.getEyePosition(), at);
        float yaw = player.getYRot() + net.minecraft.util.Mth.wrapDegrees(r.yaw() - player.getYRot());
        float pitch = net.minecraft.util.Mth.clamp(r.pitch(), -90f, 90f);
        if (aimedAt == null || aimedAt != mimic.getId()) {
            aimedAt = mimic.getId();
            LOGGER.info("[AutoRoutes] Kill Mimic: {} uses went down - now aiming the Spirit Sceptre at the mimic at {} "
                            + "({} blocks)", uses, String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", at.x, at.y, at.z),
                    String.format(java.util.Locale.ROOT, "%.1f", player.getEyePosition().distanceTo(at)));
        }
        boolean due = AwaitEvents.now() - lastUseTick >= delay;
        if (legit) {
            if (!RouteRotation.isActive() || RouteRotation.settled(1.0f)) {
                RouteRotation.beginApproach(yaw, pitch, false, 0f, 0f);
            }
            float error = (float) Math.hypot(net.minecraft.util.Mth.wrapDegrees(yaw - player.getYRot()),
                    pitch - player.getXRot());
            if (!due || error > LEGIT_AIM_TOLERANCE || yieldsToHisClick(client)
                    || RouteExecutor.turnFirst(player, player.getYRot(), player.getXRot(), "[AutoRoutes] Kill Mimic")) {
                return;
            }
            aimedUse(client, player, player.getYRot(), player.getXRot(), at);
            return;
        }
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        boolean told = heard != null && Math.abs(net.minecraft.util.Mth.wrapDegrees(heard[0] - yaw)) <= TOLD_DEGREES
                && Math.abs(heard[1] - pitch) <= TOLD_DEGREES;
        if (!told) {
            RouteExecutor.aimBody(player, yaw, pitch);
            return;
        }
        // The look exactly as the server heard it, expressed on his running yaw.
        float useYaw = player.getYRot() + net.minecraft.util.Mth.wrapDegrees(heard[0] - player.getYRot());
        if (!due || yieldsToHisClick(client) || RouteExecutor.turnFirst(player, useYaw, heard[1], "[AutoRoutes] Kill Mimic")) {
            return;
        }
        aimedUse(client, player, useYaw, heard[1], at);
    }

    private static void aimedUse(Minecraft client, LocalPlayer player, float yaw, float pitch,
                                 net.minecraft.world.phys.Vec3 at) {
        RouteExecutor.useHeldItem(client, player, yaw, pitch, false);
        uses++;
        lastUseTick = AwaitEvents.now();
        LOGGER.info("[AutoRoutes] Kill Mimic: {} used at the mimic (use {}, yaw {} pitch {}, {} blocks)", mode.label(),
                uses, Float.toString(yaw), Float.toString(pitch),
                String.format(java.util.Locale.ROOT, "%.1f", player.getEyePosition().distanceTo(at)));
    }

    private static int useYields;

    /** His click goes first: a right click of his for up to 10 ticks in a row (so a held one cannot stall Kill Mimic), his
     *  attack by {@code ActionGate.useWaitsForHisAttack}. */
    private static boolean yieldsToHisClick(Minecraft client) {
        if (com.killer560.hub.util.ActionGate.hisClickQueued(client.options.keyUse) && useYields < 10) {
            useYields++;
            return true;
        }
        useYields = 0;
        return com.killer560.hub.util.ActionGate.useWaitsForHisAttack(client);
    }

    private static void use(Minecraft client, LocalPlayer player) {
        RouteExecutor.useHeldItem(client, player, player.getYRot(), STRAIGHT_DOWN, false);
        if (mode == AutoRoutesConfig.KillMimic.HYPERION) {
            RouteExecutor.expectStillAnswer(); // the Wither Impact's own teleport
        }
        uses++;
        lastUseTick = AwaitEvents.now();
        // The pitch the use went out at in legit mode is the camera's (obvious mode sends 90 in the packet).
        LOGGER.info("[AutoRoutes] Kill Mimic: {} used straight down (use {}, {} pitch {})", mode.label(), uses,
                AutoRoutesConfig.getInstance().isLegitMode() ? "camera" : "packet",
                AutoRoutesConfig.getInstance().isLegitMode()
                        ? Float.toString(player.getXRot()) : "90.0");
    }

    private static String lastWaitKey;
    private static long lastWaitTick;

    /** A per-tick wait, once per reason per 20 ticks. */
    private static void logWait(long now, String key, String detail) {
        if (key.equals(lastWaitKey) && now - lastWaitTick < 20) {
            return;
        }
        lastWaitKey = key;
        lastWaitTick = now;
        LOGGER.info("[Mimic] held: {} (tick {})", detail, now);
    }

    private static void finish(Minecraft client, LocalPlayer player, String why) {
        LOGGER.info("[AutoRoutes] Kill Mimic done: {}", why);
        LOGGER.info("[Mimic] finished in state {} after {} tick(s) since the chest click, {} use(s), restoring slot {}: {}",
                state, AwaitEvents.now() - armedAt, uses,
                player != null && state != State.PENDING && HAND.owed(player) ? HAND.slot(player) + 1 : "none",
                why);
        lastWaitKey = null;
        boolean restore = player != null && state != State.PENDING && HAND.owed(player);
        if (state == State.AIM || state == State.USING || state == State.SWAP) {
            if (AutoRoutesConfig.getInstance().isLegitMode()) {
                // The camera is the route's again: its next node aims where it needs.
                RouteRotation.clear();
            }
        }
        if (restore && state != State.RESTORE && com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            // The use that finished it left in this server tick: the slot goes back next tick, still busy so the route waits (GrimAC PacketOrderE).
            state = State.RESTORE;
            stateTicks = 0;
            return;
        }
        if (restore) {
            RouteExecutor.giveBack(client, player, HAND);
        }
        HAND.forget();
        state = State.IDLE;
    }

    private static boolean[] movementKeys(Minecraft client) {
        var o = client.options;
        return new boolean[]{o.keyUp.isDown(), o.keyDown.isDown(), o.keyLeft.isDown(), o.keyRight.isDown(),
                o.keyJump.isDown()};
    }

    /** A movement key pressed since it started (a key already held then - the walk to the chest - is not one). */
    private static boolean tookControl(Minecraft client) {
        if (com.killer560.hub.compat.McCompat.screen(client) != null || keysAtStart == null) {
            return false;
        }
        boolean[] now = movementKeys(client);
        for (int i = 0; i < now.length; i++) {
            if (now[i] && !keysAtStart[i]) {
                return true;
            }
            if (!now[i]) {
                keysAtStart[i] = false;
            }
        }
        return false;
    }
}
