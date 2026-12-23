package com.killer560.hub.terminaltrigger;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.terminalaura.TerminalStands;
import com.killer560.hub.util.ActionGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.HashSet;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Terminal Triggerbot (cheat only), like {@code SecretTriggerbotFeature} for P3 terminals: look at an unopened
 * terminal, wait the delay, click it once. Unlike {@code TerminalAuraFeature} it only acts on what the crosshair is
 * on and never moves the camera. If the crosshair leaves by the time the delay ends the click is dropped. Each
 * terminal is clicked at most once per world (a reopened one is a new entity).
 * <p>
 * Terminals are marker armor stands and do not reliably appear in {@code Minecraft#hitResult}, so "looking at" is
 * {@link TerminalStands#raycast} against their bounding boxes.
 */
public final class TerminalTriggerbotFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-terminaltriggerbot");

    private static final Set<Integer> clicked = new HashSet<>();

    private static int pendingEntityId = -1;
    /** The stand last clicked, marked done only once a window opens; retried after {@link #NO_WINDOW_TICKS} without one. */
    private static int sentId = -1;
    private static long sentTick;
    private static final int NO_WINDOW_TICKS = 20;
    /** The client tick ({@link ActionGate#currentTick}) the pending click is due on; delays are whole ticks. */
    private static long triggerAtTick = 0L;
    private static long lastClickTick = Long.MIN_VALUE / 4;
    private static Object lastLevel = null;

    private TerminalTriggerbotFeature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return;
        TerminalTriggerbotConfig.getInstance();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("TerminalTriggerbotFeature.tick", TerminalTriggerbotFeature::tick));
        LOGGER.debug("[TerminalTriggerbot] Registered (default OFF)");
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            clicked.clear();
            pendingEntityId = -1;
            sentId = -1;
        }
        LocalPlayer player = client.player;
        long now = ActionGate.currentTick();
        if (sentId != -1 && player != null) {
            if (player.containerMenu != player.inventoryMenu) {
                clicked.add(sentId);
                sentId = -1;
            } else if (now - sentTick > NO_WINDOW_TICKS) {
                LOGGER.info("[TerminalTriggerbot] no terminal window {} ticks after the click on stand {} - it may click again",
                        NO_WINDOW_TICKS, sentId);
                sentId = -1;
            }
        }
        TerminalTriggerbotConfig cfg = TerminalTriggerbotConfig.getInstance();
        if (!cfg.isEnabled()) {
            pendingEntityId = -1;
            return;
        }
        if (player == null || client.level == null || client.gameMode == null) return;
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client) || player.isDeadOrDying()
                || !Floor7Tracker.inF7Boss() || !Floor7Tracker.inPhase(Floor7Tracker.Phase.P3)) {
            // A screen is open right after a successful click: drop the pending trigger.
            pendingEntityId = -1;
            return;
        }
        if (now - lastClickTick < ActionGate.delayTicks(cfg.getCooldownMs())) return;

        TerminalStands.Hit hit = TerminalStands.raycast(client.level, player, cfg.getRange(),
                1.0f);
        if (hit == null || clicked.contains(hit.stand().getId()) || hit.stand().getId() == sentId) {
            pendingEntityId = -1;
            return;
        }
        int id = hit.stand().getId();
        if (pendingEntityId != id) {
            // Crosshair just landed on this one: start its delay (0 ms clicks on this same tick). The test uses
            // the camera as it is now (1.0), the rotation the tick's movement packet will report.
            pendingEntityId = id;
            triggerAtTick = now + ActionGate.delayTicks(cfg.getDelayMs());
        }
        if (now < triggerAtTick) return;
        // Tick gate, checked before `clicked`/lastClickMs move: a denied tick leaves pendingEntityId armed for the next.
        if (!ActionGate.tryAct(ActionGate.Actor.TERMINAL_AURA)) return;
        client.gameMode.interact(player, hit.stand(), new EntityHitResult(hit.stand(), hit.point()),
                InteractionHand.MAIN_HAND);
        com.killer560.hub.compat.McCompat.swingUse(player);
        sentId = id;
        sentTick = now;
        lastClickTick = now;
        pendingEntityId = -1;
    }
}
