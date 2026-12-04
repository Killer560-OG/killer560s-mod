package com.killer560.hub.terminalaura;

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
 * Terminal Aura - opens P3 terminals by itself when you walk past one, cheat build only, default OFF.
 * A port of the {@code TerminalAura} (credited there to Kyleen), asked for by killer560 2026-09-16:
 * "it should be just like every other aura that you have implemented just for terminals".
 * <p>
 * This only <i>opens</i> a terminal - it right-clicks the "Inactive Terminal" armor stand. Solving what
 * is inside is Auto Terminals' job, and the two are independent: with Auto Terminals off, this just saves
 * the click that opens the GUI.
 * <p>
 * The CAMERA never moves. A terminal your look already hits is clicked as it is. One your look misses - behind you
 * at Aura FOV Any - drew GrimAC's {@code Hitboxes} flag (testkit 414, 2026-10-07), because the interact named an
 * entity the reported rotation does not point at. With Turn To Terminal on (the default) the aura turns your BODY to
 * it with {@link BodyAim} on one tick, so that tick's movement packet reports a look that hits the stand, clicks on
 * the next, and gives the body back to your view the tick after; the camera is held still throughout.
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
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((h, snd, c) -> com.killer560.hub.util.GrimHitBuffer.reset());
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("TerminalAuraFeature.tick", TerminalAuraFeature::tick));
        LOGGER.debug("[TerminalAura] Registered (default OFF)");
    }

    /**
     * Whether a movement key is being HELD, which is not the same question as whether the player is moving.
     *
     * <p>killer560 (2026-10-01): "holding any movement key at all whatsoever, not necessarily having velocity."
     * So this reads the key states and never the velocity. The two genuinely differ, and in both directions:
     * walking into a wall holds a key with no velocity at all, and being knocked across the platform by Goldor
     * gives plenty of velocity with no key down. He asked for the key.
     *
     * <p>The four directions and jump. SNEAK is deliberately NOT one of them: it does not move you, and it is
     * held down for the whole of an etherwarp, so counting it would switch the aura off every time he warped
     * between terminals - which is the opposite of useful. Say the word and it goes in.
     *
     * <p>Same idiom as {@code BloodRush.userInput}, including the open-screen test: a key cannot be "held" for
     * movement while a GUI has the keyboard.
     */
    private static boolean movementKeyHeld(Minecraft client) {
        var o = client.options;
        return McCompat.screen(client) == null
                && (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()
                || o.keyJump.isDown());
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        // Before every other check, so a body turned for a terminal is always given back - even if the aura was
        // switched off or a screen opened in between.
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
        if (pendingStand != null) {
            clickPending(client, player);
            return;
        }
        // Any open screen means a terminal (or anything else) is already up - clicking another one
        // underneath it would queue a second GUI on top of the one being solved.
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
            // Just landed from a leap: the terminals around the landing spot usually belong to whoever
            // you leapt to, so hold off rather than stealing the one they were walking into.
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
        if (!t.lookHits() && (keys || com.killer560.hub.ap3.Ap3Executor.isRunning())) {
            // An AP3 route walks by this body, or he does: no turn (ap3auralook-1116; owner 11-16 "My auras can never
            // affect my movement"). The aim rides one movement packet (util/PacketLook) and the click goes the tick after;
            // a full aim must be grounded (airborne drew Hitboxes, 1116-movingclick-probe), a pitch-only one need not be.
            net.minecraft.world.phys.AABB box = t.stand().getBoundingBox();
            java.util.function.BiPredicate<net.minecraft.world.phys.Vec3, net.minecraft.world.phys.Vec3> ray =
                    (a, b) -> box.contains(a) || box.clip(a, b).isPresent();
            if (!com.killer560.hub.util.PacketLook.struck(player, ray, cfg.getRange() + 1.0)
                    || !com.killer560.hub.util.PacketLook.standSafe()) {
                if (!keys) {
                    float[] aim = aimAt(player, t.stand());
                    com.killer560.hub.util.PacketLook.request(player, aim[0], aim[1]);
                    logGate("AP3 route runs: no turn, look misses " + TerminalStands.describe(t.stand()));
                    return;
                }
                // Keys held: a pitch-only look, else the click goes with no look (Hitboxes, his accepted exception).
                com.killer560.hub.util.PacketLook.Moving m = com.killer560.hub.util.PacketLook.whileMoving(player, t.hit(), ray,
                        cfg.getRange() + 1.0);
                if (m == com.killer560.hub.util.PacketLook.Moving.WAIT) {
                    logGate("keys held: pitch-only look at " + TerminalStands.describe(t.stand()));
                    return;
                }
                if (m == com.killer560.hub.util.PacketLook.Moving.NO_LOOK && !com.killer560.hub.util.GrimHitBuffer.clear()) {
                    // A missed entity click in the last few makes the server cancel any click whose look misses
                    // (GrimAC Reach cancelBuffer): wait for a look that meets the stand instead of clicking into nothing.
                    logGate("keys held: no-look click would be canceled (missed-hit buffer "
                            + com.killer560.hub.util.GrimHitBuffer.value() + ") at " + TerminalStands.describe(t.stand()));
                    return;
                }
                how = m == com.killer560.hub.util.PacketLook.Moving.CLICK ? "a pitch-only look" : "no look (keys held)";
            }
        }
        if (!t.lookHits() && cfg.isTurnToTerminal() && !keys && !com.killer560.hub.ap3.Ap3Executor.isRunning()) {
            // Turn this tick, click next tick, once this tick's movement packet has reported the turned look.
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
        } else {
            logGate("ActionGate refused (target " + TerminalStands.describe(t.stand()) + ")");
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
        if (hit == null) {
            LOGGER.info("[TerminalAura] pending click on {} dropped: stand gone or out of range {} after the turn tick={}",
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
     * A chosen terminal, the point on its box the line from the eye meets, and whether the current look ray already
     * hits that box (when it does not, the click needs the body turned to it first - see the class doc).
     */
    public record Target(ArmorStand stand, Vec3 hit, boolean lookHits) {
    }

    /**
     * The nearest terminal within {@code range} in any direction, or null - for AP3's Term Aura node. killer560
     * (2026-09-22): "once I step onto it if there is a term in my range it will click it to open it once... It should
     * effectively toggle term aura for a packet if that makes sense. But not actually turn the setting on or off" - so
     * this deliberately does NOT read {@link TerminalAuraConfig#isEnabled()}. The node owns the timing, the body turn
     * ({@link #aimAt}) and the retry, and sends with {@link #clickNow}.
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
        // Sorted by distance, so "the nearest terminal" is what actually happens.
        //
        // This walked getEntitiesOfClass order and took the first one in range, which is chunk and spawn
        // order - not distance. With two terminals close together it could reach past the one he is standing
        // at for the one behind it. The class doc already claimed nearest; now it is true.
        List<ArmorStand> stands = new java.util.ArrayList<>(
                TerminalStands.near(client.level, player, range));
        stands.sort(java.util.Comparator.comparingDouble(
                st -> eyes.distanceToSqr(TerminalStands.center(st))));
        for (ArmorStand stand : stands) {
            Vec3 center = TerminalStands.center(stand);
            // Since Hypixel's 2026 terminal update a terminal does not open from below: the reference (another mod's fork,
            // 077adbe/44eac98, 2026-10-07) skips any stand whose feet are above your EYES, not your feet.
            if (eyes.y < stand.getY()) continue;
            if (!fullCircle && center.subtract(eyes).normalize().dot(look) < minFovDot) continue;
            // To the BOX. The center reads further than the server measures, so a terminal at the edge of
            // the 3.0 entity limit was refused when it was really in range.
            if (com.killer560.hub.util.BlockHits.boxDistanceSq(eyes,
                    stand.getBoundingBox()) > rangeSqr) {
                continue;
            }
            // Aim the interact at where the line from your eyes actually meets the stand's box, the same
            // point a real right-click would report - not at the entity's origin.
            AABB box = stand.getBoundingBox().inflate(TerminalStands.INFLATE);
            Vec3 hit = boxHit(box, eyes, center);
            if (hit == null) continue;
            // One per pass, so the delay actually paces them. The ActionGate is asked after the target is chosen
            // but before anything is sent or lastClickMs moves, so a denied tick costs nothing.
            boolean lookHits = boxHit(box, eyes, eyes.add(look.scale(range + 1.0))) != null;
            return new Target(stand, hit, lookHits);
        }
        return null;
    }
}
