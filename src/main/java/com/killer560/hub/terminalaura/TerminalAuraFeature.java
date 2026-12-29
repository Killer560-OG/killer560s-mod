package com.killer560.hub.terminalaura;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.fastleap.LeapManager;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.BodyAim;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Terminal Aura (cheat only): right-clicks the "Inactive Terminal" armor stand in range to open it; solving is Auto Terminals' job.
 * <p>
 * The CAMERA never moves. A terminal the look misses draws GrimAC {@code Hitboxes}, so with Turn To Terminal on the
 * aura turns the BODY to it with {@link BodyAim} on one tick, clicks on the next, and gives the body back the tick after;
 * with it off the aim rides one movement packet ({@link com.killer560.hub.util.PacketLook}) and the click goes the tick after.
 */
public final class TerminalAuraFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-terminalaura");

    private static long lastClickMs = 0L;

    /** Whether a Terminal Aura click went out in the last {@code ms} (AP3 carries on under the terminal it opens). */
    public static boolean clickedWithinMs(long ms) {
        return System.currentTimeMillis() - lastClickMs < ms;
    }

    /** The body turn for a terminal the look misses; the camera stays put (see the class doc). */
    private static final BodyAim AIM = new BodyAim(() -> { });
    /** The stand the body was turned to last tick, clicked this tick; null when nothing is pending. */
    private static ArmorStand pendingStand;
    private static int pendingTicks;
    /** The last tick his left click was queued, and how long he still counts as clicking after it. */
    private static long lastAttackTick = -100L;
    private static final int CLICKING_TICKS = 4;
    /** Clicks the gate refused after a one-packet look, since the last one sent or the last look left out. */
    private static int refusedLooks;
    /** Clicks on {@link #lastStandId} with no screen opened since; past {@link #RETRY_FREE} they go once a second. */
    private static int unanswered;
    private static int lastStandId = -1;
    private static final int RETRY_FREE = 3;
    private static final long RETRY_GAP_MS = 1000L;

    private TerminalAuraFeature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return;
        TerminalAuraConfig.getInstance();
        // No other aim between the turn and the click a tick later: it would leave the server facing elsewhere.
        com.killer560.hub.util.TurnFirst.registerBodyOwner(() -> pendingStand != null, () -> false);
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((h, snd, c) -> com.killer560.hub.util.GrimHitBuffer.reset());
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("TerminalAuraFeature.tick", TerminalAuraFeature::tick));
        com.killer560.hub.util.ChatObserver.subscribe(TerminalAuraFeature::onChat);
        LOGGER.debug("[TerminalAura] Registered (default OFF)");
    }

    /**
     * Whether a movement key is HELD (the key states, never the velocity). The four directions and jump; sneak is not
     * counted, it is held through every etherwarp. No key counts while a screen is open.
     */
    private static boolean movementKeyHeld(Minecraft client) {
        var o = client.options;
        return McCompat.screen(client) == null
                && (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()
                || o.keyJump.isDown());
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        // First, so a turned body is always given back.
        AIM.tick(player, pendingStand != null);
        TerminalAuraConfig cfg = TerminalAuraConfig.getInstance();
        if (!cfg.isEnabled() || player == null || client.level == null || client.gameMode == null) {
            logGate(!cfg.isEnabled() ? "disabled" : "no player");
            if (pendingStand != null) {
                LOGGER.info("[TerminalAura] pending click on {} dropped: aura off or no player", TerminalStands.describe(pendingStand));
            }
            pendingStand = null;
            return;
        }
        boolean attack = ActionGate.hisClickQueued(client.options.keyAttack);
        if (attack) {
            lastAttackTick = ActionGate.currentTick();
        }
        if (pendingStand != null) {
            if (attack) {
                // His click goes this tick: with the body still turned it would miss what he sees (Hitboxes).
                AIM.giveBack(player);
                pendingStand = null;
                return;
            }
            clickPending(client, player);
            return;
        }
        // An open screen: a second click would queue another GUI over the one being solved.
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client) || player.isDeadOrDying()) {
            unanswered = 0;
            logGate(player.isDeadOrDying() ? "dead" : "a screen is open");
            return;
        }
        if (!Floor7Tracker.inF7Boss() || !Floor7Tracker.inPhase(Floor7Tracker.Phase.P3)) {
            logGate("not in F7 P3");
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastClickMs < cfg.getDelayMs()) {
            logGate("click delay");
            return;
        }
        if (cfg.isGroundOnly() && !player.onGround()) {
            logGate("Ground Only: in the air");
            return;
        }
        if (cfg.isPauseOnMovementKeys() && movementKeyHeld(client)) {
            logGate("movement key held");
            return;
        }
        if (cfg.isLeapDelayEnabled()
                && now - LeapManager.lastLeapMs() < (long) (cfg.getLeapDelaySeconds() * 1000.0)) {
            // Just leapt: the terminals here usually belong to whoever you leapt to.
            logGate("leap delay");
            return;
        }

        Target t = pick(client, player, cfg.getRange(), cfg.getFovDegrees());
        if (t == null) {
            logGate("no terminal in range/FOV");
            return;
        }
        if (t.stand().getId() == lastStandId && unanswered >= RETRY_FREE && now - lastClickMs < RETRY_GAP_MS) {
            // No terminal opened for the last clicks on this stand: one click a second, never a click every tick.
            logGate("no answer to " + unanswered + " clicks on " + TerminalStands.describe(t.stand()) + ": one a second");
            return;
        }
        logGate(null);
        boolean keys = com.killer560.hub.util.PacketLook.keysHeld(player);
        String how = t.lookHits() ? "its own look" : "a one-packet look";
        if (!t.lookHits() && (keys || !cfg.isTurnToTerminal() || Activities.isRunning("ap3"))) {
            // An AP3 route, the player walking or Turn To Terminal off: no body turn. The aim rides one movement packet
            // (util/PacketLook) and the click goes the tick after; a full aim must be grounded (airborne drew Hitboxes).
            net.minecraft.world.phys.AABB box = t.stand().getBoundingBox();
            java.util.function.BiPredicate<net.minecraft.world.phys.Vec3, net.minecraft.world.phys.Vec3> ray =
                    (a, b) -> box.contains(a) || box.clip(a, b).isPresent();
            if (!com.killer560.hub.util.PacketLook.struck(player, ray, cfg.getRange() + 1.0)
                    || !com.killer560.hub.util.PacketLook.standSafe()) {
                if (refusedLooks >= 2) {
                    // He clicks every other tick and each of ours met one of his: a tick without a look moves ours between them.
                    refusedLooks = 0;
                    return;
                }
                if (!keys) {
                    float[] aim = aimAt(player, t.stand());
                    com.killer560.hub.util.PacketLook.request(player, aim[0], aim[1]);
                    logGate("no turn: one-packet look at " + TerminalStands.describe(t.stand()));
                    return;
                }
                // Keys held: a pitch-only look, else the click goes with no look (accepted Hitboxes exception).
                com.killer560.hub.util.PacketLook.Moving m = com.killer560.hub.util.PacketLook.whileMoving(player, t.hit(), ray,
                        cfg.getRange() + 1.0);
                if (m == com.killer560.hub.util.PacketLook.Moving.WAIT) {
                    logGate("keys held: pitch-only look at " + TerminalStands.describe(t.stand()));
                    return;
                }
                if (m == com.killer560.hub.util.PacketLook.Moving.NO_LOOK && !com.killer560.hub.util.GrimHitBuffer.clear()) {
                    // After a missed entity click the server cancels any click whose look misses (GrimAC Reach cancelBuffer).
                    logGate("keys held: no-look click would be canceled (missed-hit buffer "
                            + com.killer560.hub.util.GrimHitBuffer.value() + ") at " + TerminalStands.describe(t.stand()));
                    return;
                }
                how = m == com.killer560.hub.util.PacketLook.Moving.CLICK ? "a pitch-only look" : "no look (keys held)";
            }
        }
        if (!t.lookHits() && cfg.isTurnToTerminal() && !keys && !Activities.isRunning("ap3")) {
            // Turn now, click next tick, after this tick's movement packet reports the turned look. While he is left
            // clicking, only on a tick of his click: the next one is then free for ours.
            if (!attack && ActionGate.currentTick() - lastAttackTick <= CLICKING_TICKS) {
                logGate("between his clicks");
                return;
            }
            float[] aim = aimAt(player, t.stand());
            AIM.turnTo(player, aim[0], aim[1]);
            pendingStand = t.stand();
            pendingTicks = 0;
            LOGGER.info("[TerminalAura] turning body to {} (look misses it): yaw {} -> {} pitch {} -> {} dist={} tick={}",
                    TerminalStands.describe(t.stand()), fmt(player.getYRot()), fmt(aim[0]), fmt(player.getXRot()), fmt(aim[1]),
                    fmt(player.getEyePosition().distanceTo(t.hit())), ActionGate.currentTick());
            return;
        }
        if (ActionGate.tryAct(ActionGate.Actor.TERMINAL_AURA)) {
            interact(client, player, t.stand(), t.hit());
            LOGGER.info("[TerminalAura] click sent with {}: {} dist={} onGround={} tick={}", how, TerminalStands.describe(t.stand()), fmt(player.getEyePosition().distanceTo(t.hit())), player.onGround(), ActionGate.currentTick());
            lastClickMs = now;
            refusedLooks = 0;
        } else {
            if (!t.lookHits()) refusedLooks++; // the look is not sent again here: his attack would lie between two aimed packets
            logGate("ActionGate refused (target " + TerminalStands.describe(t.stand()) + ")");
        }
    }

    /** His own "activated a terminal!": that stand still reads Inactive for up to a second, so it is marked done now. */
    private static void onChat(net.minecraft.network.chat.Component message) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null || !Floor7Tracker.inF7Boss()) return;
        java.util.regex.Matcher m = Floor7Tracker.Stage.TERM_COMPLETED.matcher(com.killer560.hub.util.ChatObserver.strip(message));
        if (m.matches() && "terminal".equals(m.group(3))
                && m.group(1).equalsIgnoreCase(com.killer560.hub.fastleap.Teammates.selfName())) {
            TerminalStands.markSolvedNear(client.level, client.player);
        }
    }

    private static String lastGateLogged = "init";

    /** One line when the reason the aura is holding changes (null = it has a target). */
    private static void logGate(String gate) {
        String g = gate == null ? "" : gate;
        if (g.equals(lastGateLogged)) return;
        lastGateLogged = g;
        if (gate == null) {
            LOGGER.info("[TerminalAura] target in range tick={}", ActionGate.currentTick());
        } else {
            LOGGER.info("[TerminalAura] held: {} tick={}", gate, ActionGate.currentTick());
        }
    }

    private static String fmt(double d) { return String.format(java.util.Locale.ROOT, "%.2f", d); }

    /** The click a body turn was made for, one tick later; retried for a few ticks if the ActionGate is busy. */
    private static void clickPending(Minecraft client, LocalPlayer player) {
        ArmorStand stand = pendingStand;
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client) || ++pendingTicks > 5) {
            LOGGER.info("[TerminalAura] pending click on {} dropped: {} (pendingTicks={}) tick={}", TerminalStands.describe(stand),
                    com.killer560.hub.util.ModScreens.blocksAutomation(client) ? "a screen opened" : "ActionGate busy for 5 ticks", pendingTicks,
                    ActionGate.currentTick());
            pendingStand = null;
            return;
        }
        Vec3 hit = hitFromEye(player, stand, TerminalAuraConfig.getInstance().getRange());
        if (hit == null || !TerminalStands.isInactiveTerminal(stand)) {
            LOGGER.info("[TerminalAura] pending click on {} dropped: stand gone, solved or out of range {} after the turn tick={}",
                    TerminalStands.describe(stand), fmt(TerminalAuraConfig.getInstance().getRange()), ActionGate.currentTick());
            pendingStand = null;
            return;
        }
        if (ActionGate.tryAct(ActionGate.Actor.TERMINAL_AURA)) {
            interact(client, player, stand, hit);
            LOGGER.info("[TerminalAura] click sent after body turn: {} dist={} waitedTicks={} yaw={} pitch={} tick={}",
                    TerminalStands.describe(stand), fmt(player.getEyePosition().distanceTo(hit)), pendingTicks,
                    fmt(player.getYRot()), fmt(player.getXRot()), ActionGate.currentTick());
            lastClickMs = System.currentTimeMillis();
            pendingStand = null;
        } else {
            LOGGER.info("[TerminalAura] pending click on {} held: ActionGate refused (try {}/5) tick={}",
                    TerminalStands.describe(stand), pendingTicks, ActionGate.currentTick());
        }
    }

    /**
     * A chosen terminal, the point on its box the line from the eye meets, and whether both the current look and the one
     * the server last heard hit that box (when not, the click needs the body turned to it first - see the class doc).
     */
    public record Target(ArmorStand stand, Vec3 hit, boolean lookHits) {
    }

    /**
     * The nearest terminal within {@code range} in any direction, or null, for AP3's Term Aura node. Deliberately does
     * NOT read {@link TerminalAuraConfig#isEnabled()}: the node owns the timing, the turn ({@link #aimAt}) and the retry,
     * and sends with {@link #clickNow}.
     */
    public static Target nearest(Minecraft client, Player player, double range) {
        return pick(client, player, range, TerminalAuraConfig.MAX_FOV);
    }

    /** {yaw, pitch} from the eye to the stand's box center; pitch within +-90, yaw in any wrapping (turn by delta). */
    public static float[] aimAt(Player player, ArmorStand stand) {
        Vec3 d = TerminalStands.center(stand).subtract(player.getEyePosition());
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        return new float[]{yaw, Mth.clamp(pitch, -90f, 90f)};
    }

    /**
     * Interacts with {@code stand} now, from where the eye is now, if it is still there and in range. Does NOT ask the
     * {@link ActionGate}: the caller (AP3's tick start) already has this tick's interaction.
     */
    public static boolean clickNow(Minecraft client, Player player, ArmorStand stand, double range) {
        if (client.gameMode == null || com.killer560.hub.util.ModScreens.blocksAutomation(client)) return false;
        Vec3 hit = hitFromEye(player, stand, range);
        if (hit == null) {
            LOGGER.info("[TerminalAura] AP3 term click refused: {} gone or out of range {}", TerminalStands.describe(stand),
                    fmt(range));
            return false;
        }
        interact(client, player, stand, hit);
        LOGGER.info("[TerminalAura] AP3 term click sent: {} dist={} tick={}", TerminalStands.describe(stand),
                fmt(player.getEyePosition().distanceTo(hit)), ActionGate.currentTick());
        return true;
    }

    /** Where the line from the eye to the stand meets its (inflated) box, or null if it is gone or out of range. */
    private static Vec3 hitFromEye(Player player, ArmorStand stand, double range) {
        Vec3 eyes = player.getEyePosition();
        if (!stand.isAlive() || stand.isRemoved()
                || com.killer560.hub.util.BlockHits.boxDistanceSq(eyes, stand.getBoundingBox()) > range * range) {
            return null;
        }
        return boxHit(stand.getBoundingBox().inflate(TerminalStands.INFLATE), eyes, TerminalStands.center(stand));
    }

    /** Where the line meets the box; the eye itself when it is inside it, as vanilla's own pick counts it (clip finds nothing from inside). */
    private static Vec3 boxHit(AABB box, Vec3 eyes, Vec3 to) {
        return box.contains(eyes) ? eyes : box.clip(eyes, to).orElse(null);
    }

    /** The interact and the swing; the caller has asked the ActionGate. */
    private static void interact(Minecraft client, Player player, ArmorStand stand, Vec3 hit) {
        unanswered = stand.getId() == lastStandId ? unanswered + 1 : 1;
        lastStandId = stand.getId();
        com.killer560.hub.util.ActionGate.holdHisUse(client);
        client.gameMode.interact(player, stand, new EntityHitResult(stand, hit), InteractionHand.MAIN_HAND);
        com.killer560.hub.compat.McCompat.swingUse(player);
    }

    /** The nearest terminal the aura may click, or null. */
    private static Target pick(Minecraft client, Player player, double range, int fovDegrees) {
        if (client.level == null || client.gameMode == null || range <= 0) return null;
        Vec3 eyes = player.getEyePosition();
        double rangeSqr = range * range;
        Vec3 look = player.getViewVector(1f).normalize();
        boolean fullCircle = fovDegrees >= TerminalAuraConfig.MAX_FOV;
        double minFovDot = Math.cos(Math.toRadians(fovDegrees / 2.0));
        // Sorted by distance; the entity list order is chunk and spawn order.
        List<ArmorStand> stands = new java.util.ArrayList<>(
                TerminalStands.near(client.level, player, range));
        stands.sort(java.util.Comparator.comparingDouble(
                st -> eyes.distanceToSqr(TerminalStands.center(st))));
        for (ArmorStand stand : stands) {
            Vec3 center = TerminalStands.center(stand);
            // A terminal does not open from below: skip any stand whose feet are above your eyes.
            if (eyes.y < stand.getY()) continue;
            if (!fullCircle && center.subtract(eyes).normalize().dot(look) < minFovDot) continue;
            // To the BOX: the center reads further than the server measures.
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eyes,
                    stand.getBoundingBox()) > rangeSqr) {
                continue;
            }
            // Aim at where the eye line meets the box, as a real right-click reports, not the origin.
            AABB box = stand.getBoundingBox().inflate(TerminalStands.INFLATE);
            Vec3 hit = boxHit(box, eyes, center);
            if (hit == null) continue;
            // The look the server has as well as the body's: another aura's aim can still be on the wire.
            float[] heard = com.killer560.hub.util.RightClick.heardLook();
            Vec3 sent = heard == null ? look : Vec3.directionFromRotation(heard[1], heard[0]);
            boolean lookHits = boxHit(box, eyes, eyes.add(look.scale(range + 1.0))) != null
                    && boxHit(box, eyes, eyes.add(sent.scale(range + 1.0))) != null;
            return new Target(stand, hit, lookHits);
        }
        return null;
    }
}
