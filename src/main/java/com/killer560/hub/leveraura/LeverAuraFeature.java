package com.killer560.hub.leveraura;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * In Boss's own lever clicking (the Secret Aura tab's "In Boss", once the separate Lever Aura) - F7/M7 P3 Section 2's
 * two section levers, cheat build only. The Lights device it used to flick as well is its own feature since 2026-10-15
 * ({@code lightsdevice.LightsDeviceFeature}; killer560: "Make lights have its own aura trigger and own triggerbot stuff
 * it should not be impacted by other auras"), so nothing here touches the six Lights levers any more.
 * <p>
 * S2's two section levers (27,124,127) and (23,132,138) are the (SecretAuraFeature#BOSS_LEVERS, the two inside
 * Floor7Tracker's S2 box x 19..111, z 121..145). Each is flicked while its "Not Activated" stand is above it - once after
 * S2 opens, and optionally once more beforehand ("early"). The stand check stops any re-click after they activated.
 * Section progress is {@link P3SectionTracker}'s, shared with the Lights Device; everything resets on a new run, and
 * nothing happens past S2.
 * <p>
 * Click is {@code SecretAuraFeature}'s: {@code gameMode.useItemOn} with a surface hit clipped from the eye, box range,
 * no line-of-sight check, never with a container open; a lever the reported look does not reach gets the body (never the
 * camera) turned to it a tick first (util/TurnFirst), while moving the tick before it comes into reach. Pacing is the
 * Lever Cooldown (50-1000 ms, +-10% jitter) since the previous flick's due tick, at most one a tick.
 */
public final class LeverAuraFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-leveraura");
    private static final String CHAT_TAG = "In Boss";

    /**  boss levers inside Section 2. */
    private static final List<BlockPos> S2_SECTION_LEVERS = List.of(
            new BlockPos(27, 124, 127), new BlockPos(23, 132, 138));

    /** Levers clicked before S2 opened (per run). */
    private static final Set<Long> clickedEarly = new HashSet<>();
    /** Levers clicked after S2 opened (per run). */
    private static final Set<Long> clickedS2 = new HashSet<>();
    /** Per lever (two at most), its last flick: {tick sent, powered then (1/0), retries so far}; cleared each run. */
    private static final Map<Long, long[]> sentFlicks = new HashMap<>();
    private static final int MAX_RETRIES = 3;
    /** ActionGate tick the next flick is due on, fractional so a CPS between whole ticks keeps its average. */
    private static double nextClickDueTick = 0.0;
    /** The tick a due flick first went to turning the body (TurnFirst), or -1: the flick is scheduled from there. */
    private static long turnStartTick = -1L;
    private static int lastGeneration = Integer.MIN_VALUE;
    private static int lastSection = 1;
    private LeverAuraFeature() {
    }

    private static String lastGateLogged = "init";
    /** Per lever, the last state code logged (logged again only on change). */
    private static final Map<Long, String> leverStateLogged = new HashMap<>();
    private static String lastHeldKey;
    private static long lastHeldTick;

    private static String reasonFor(boolean s2Open) {
        return s2Open ? "S2 section lever" : "S2 section lever (early)";
    }

    private static void logLever(BlockPos pos, String code, String detail, double distSq) {
        if (code.equals(leverStateLogged.get(pos.asLong()))) {
            return;
        }
        leverStateLogged.put(pos.asLong(), code);
        LOGGER.info("[LeverAura] lever {}: {} distToBox={} tick={}", pos.toShortString(), detail,
                distSq < 0 ? "n/a" : String.format(java.util.Locale.ROOT, "%.2f", Math.sqrt(distSq)), ActionGate.currentTick());
    }

    /** A chosen lever held back, once per key per 20 ticks (BloodCampFeature.logRefusal model). */
    private static void logHeld(String key, String detail) {
        long now = ActionGate.currentTick();
        if (key.equals(lastHeldKey) && now - lastHeldTick < 20) {
            return;
        }
        lastHeldKey = key;
        lastHeldTick = now;
        LOGGER.info("[LeverAura] flick held: {} tick={}", detail, now);
    }

    public static void register() {
        P3SectionTracker.register();
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("LeverAuraFeature.tick", LeverAuraFeature::tick));
        // A Blink Charge shot's ticks flick the levers he passes, as real ticks would (2026-10-25).
        com.killer560.hub.blink.BlinkCharge.addShotTickHook(LeverAuraFeature::tick);
        LOGGER.debug("[LeverAura] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    // Tick

    /** The body turn for a lever the reported look does not reach (see util/TurnFirst); the camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst().aura();

    private static void tick(Minecraft client) {
        // First, always: a body turned for a flick is held for it and given back the tick after.
        TURN.tick(client.player);
        P3SectionTracker.poll(client);
        if (P3SectionTracker.generation() != lastGeneration) {
            lastGeneration = P3SectionTracker.generation();
            resetRun();
        }
        int section = P3SectionTracker.section();
        if (section != lastSection) {
            LOGGER.info("[LeverAura] section {} -> {}", lastSection, section);
            lastSection = section;
        }
        LeverAuraConfig cfg = LeverAuraConfig.getInstance();
        String gate = null;
        if (!cfg.isEnabled()) {
            gate = "disabled";
        } else if (client.level == null || client.player == null || client.gameMode == null) {
            gate = "no player";
        } else if (!CheatUtils.isOnDungeonServer(client)) {
            gate = "not on hypixel/p3sim";
        } else if (!DungeonState.isF7OrM7() || !Floor7Tracker.inF7Boss()) {
            gate = "not in F7/M7 boss";
        } else if (Floor7Tracker.getPhaseAt() != Floor7Tracker.Phase.P3) {
            gate = "not in P3 area";
        } else if (section > 2) {
            gate = "past S2 (section " + section + ")";
        } else if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            gate = "a container screen is open";
        }
        if (!java.util.Objects.equals(gate, lastGateLogged)) {
            LOGGER.info("[LeverAura] gate: {} -> {} (section {}) tick={}", lastGateLogged == null ? "running" : lastGateLogged,
                    gate == null ? "running" : gate, section, ActionGate.currentTick());
            lastGateLogged = gate;
        }
        if (gate != null) {
            return;
        }

        boolean s2Open = section == 2;
        Vec3 eye = client.player.getEyePosition();
        double rangeSq = cfg.getRange() * cfg.getRange();
        double approachSq = (cfg.getRange() - 0.05) * (cfg.getRange() - 0.05);
        // An AP3 walk can carry him through a lever's reach in 2 ticks or fewer (HEE2-EE3 v3 missed the high lever that
        // way), so a lever in reach from next tick's eye (this tick's step, the fall counting in the air) has the body
        // turned now and is flicked in its first tick in reach.
        Vec3 v = client.player.getDeltaMovement();
        Vec3 eyeNext = new Vec3(eye.x + v.x, eye.y + (client.player.onGround() ? 0.0 : v.y), eye.z + v.z);

        BlockPos target = null;
        String reason = null;
        boolean approach = false;

        boolean sectionWanted = s2Open ? cfg.isSectionLevers() : cfg.isSectionLeversEarly();
        if (sectionWanted) {
            double best = Double.MAX_VALUE;
            for (BlockPos pos : S2_SECTION_LEVERS) {
                BlockState st = client.level.getBlockState(pos);
                if (st.getBlock() != Blocks.LEVER) {
                    logLever(pos, "notLever", "no lever block there (chunk not loaded or replaced)", -1);
                    continue;
                }
                // Nearest point of the block, not its center. See BlockHits.boxDistanceSq.
                double d = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
                boolean next = d > rangeSq;
                // 0.05 short of the range: the push of next tick's keys is not in eyeNext, and a lever predicted in reach by a
                // hair stayed out, so the turn aimed from an eye a tick early missed (leverap3-1109, low lever 4.50 vs 4.505).
                if (next && com.killer560.hub.util.BlockHits.boxDistanceSq(eyeNext, pos) > approachSq) {
                    logLever(pos, "outOfRange", "out of range " + String.format(java.util.Locale.ROOT, "%.2f", cfg.getRange()), d);
                    continue;
                }
                long key = pos.asLong();
                boolean wasClicked = (s2Open ? clickedS2 : clickedEarly).contains(key)
                        && !notTaken(client, pos, st, s2Open ? clickedS2 : clickedEarly);
                // An activated lever gets nothing (ap3auralook-1116: no aura turns the body while AP3 runs, so the
                // ap3leverturn-1115 turn-only flick that kept AP3's keys the same in both lever states is gone).
                if (wasClicked || !hasNotActivatedStand(client, pos)) {
                    logLever(pos, wasClicked ? "clicked" : "activated", wasClicked ? "already flicked this run"
                            : "no Not Activated stand above (already activated)", d);
                    continue;
                }
                logLever(pos, next ? "approach" : "eligible", next ? "in range next tick: turn first" : reasonFor(s2Open), d);
                // One in reach now goes before one only due next tick.
                double rank = next ? 1e9 + d : d;
                if (rank < best) {
                    best = rank;
                    target = pos;
                    approach = next;
                    reason = s2Open ? "S2 section lever" : "S2 section lever (early)";
                }
            }
        }


        long tick = ActionGate.currentTick();
        if (target == null) {
            turnStartTick = -1L;
            // The lever it turned for left reach unflicked: give the body back next tick, not after TurnFirst's whole wait
            // (an air walk held turned 8 ticks lost its line and fell off the HEE2-EE3 v3 landing, leverap3-1109).
            TURN.drop();
            return;
        }
        if (tick < nextClickDueTick) {
            logHeld("cooldown", "Lever cooldown: next flick due at tick " + String.format(java.util.Locale.ROOT, "%.2f", nextClickDueTick)
                    + " (now " + tick + ") lever " + target.toShortString());
            return;
        }
        // killer560 (2026-09-20): "make sure that stuff like breaker aura, and flicking levers aren't gonna go off in
        // the same packet". Last check before anything is mutated - a refusal must cost nothing, the same lever is
        // simply re-picked next tick. Target selection above is already nearest-first, one lever per tick.
        if (!ActionGate.tryAct(ActionGate.Actor.LEVER_AURA)) {
            logHeld("gate", "ActionGate refused LEVER_AURA, lever " + target.toShortString());
            return;
        }
        if (approach ? preTurn(client, target, eyeNext)
                : !click(client, cfg, target, reason, s2Open)) {
            // The body was turned to it this tick (or no hit yet): the flick goes next tick.
            if (turnStartTick < 0) {
                turnStartTick = tick;
            }
            return;
        }
        // A flick that needed a turn first counts from the tick the turn took, not the tick after: otherwise every
        // turned flick added its turn tick to the gap and 10 CPS measured about 8.
        long base = turnStartTick >= 0 ? turnStartTick : tick;
        turnStartTick = -1L;
        // Cooldown (2026-11-09): an unflicked lever goes the moment the cooldown since the last flick has passed (nothing
        // pending = nothing sent, no fixed rate); each cooldown is the set ms +-10% (never a metronome). One flick a tick
        // at most, so 50 ms is the shortest.
        nextClickDueTick = base + gapMs(cfg) / 50.0;
    }

    /**
     * A lever in reach only from next tick's eye: turn the body now (aimed from that eye) so the flick can go in its first
     * tick in reach. Never clicks. Always true (nothing went out; the flick is scheduled from this tick).
     */
    /** The lever and tick of the last one-packet look asked for in preTurn. */
    private static long askedPos = Long.MIN_VALUE;
    private static long askedTick = Long.MIN_VALUE;

    private static boolean preTurn(Minecraft client, BlockPos pos, Vec3 eyeNext) {
        if (com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().auraSkipsTurn()) {
            return true; // No Rotate: nothing is turned or asked of a packet
        }
        BlockHitResult hit = bestHit(client, pos, eyeNext);
        if (hit != null && (com.killer560.hub.ap3.Ap3Executor.isRunning()
                || com.killer560.hub.util.PacketLook.keysHeld(client.player))) {
            // The walk owns the body: no turn, but the look rides this tick's packet so the flick can go next tick.
            TURN.preLook(client.player, pos, hit.getLocation(), eyeNext, eyeNext.distanceTo(hit.getLocation()) + 1.0);
            askedPos = pos.asLong();
            askedTick = ActionGate.currentTick();
            return true;
        }
        // Already turned (a slow approach): keep that hold; asking again would read "hits" and give the body back early.
        // Never while AP3 runs or he holds a movement key: an aura never turns the walking body (owner 2026-11-16).
        if (hit != null && !TURN.isTurned() && !com.killer560.hub.ap3.Ap3Executor.isRunning()
                && !com.killer560.hub.util.PacketLook.keysHeld(client.player)
                && !TURN.readyBlock(client.player, client.level, pos, hit.getLocation(), eyeNext.distanceTo(hit.getLocation()) + 1.0)) {
            LOGGER.info("[LeverAura] turning body to lever {} a tick before it is in reach tick={}", pos.toShortString(),
                    ActionGate.currentTick());
        }
        return true;
    }

    /** False when nothing went out this tick (no hit yet, or the body was turned to the lever first; while AP3 runs,
     *  the aim waiting for a still tick's packet, util/PacketLook). */
    private static boolean click(Minecraft client, LeverAuraConfig cfg, BlockPos pos, String reason, boolean s2Open) {
        // A surface hit from the eye rather than the block's center: a point INSIDE the block is what GrimAC flagged on
        // Secret Aura (2026-09-28, PositionPlace at a distance the server itself accepted). See BlockHits. The best spot
        // on the outline, not its middle (leverbest-1112): the ray that enters the full cube soonest, which is what GrimAC
        // RotationPlace measures against 4.5.
        Vec3 eye = client.player.getEyePosition();
        BlockHitResult hit = bestHit(client, pos, eye);
        if (hit == null) {
            // Skip the tick rather than send a hit no ray could produce; the lever is not marked done, so the next
            // tick tries again once the geometry allows a real hit.
            logHeld("noHit", "no surface hit on lever " + pos.toShortString() + " from here");
            return false;
        }
        // A lever the look the server was told about does not reach (behind him) gets the BODY turned to it first,
        // the camera held: Secret Aura's identical click drew GrimAC RotationPlace from behind (testkit 419).
        double reach = eye.distanceTo(hit.getLocation()) + 1.0;
        if (!com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().auraSkipsTurn()
                && !TURN.readyBlock(client.player, client.level, pos, hit.getLocation(), reach)) {
            boolean packetLook = com.killer560.hub.ap3.Ap3Executor.isRunning() || com.killer560.hub.util.PacketLook.keysHeld(client.player);
            // No turn while AP3 runs or he walks: the aim rides one movement packet (util/PacketLook). A lever out of
            // reach next tick, or a tick that carries his use (a look in it is BadPacketsJ), has no packet to ride: it is clicked now on the heard look (owner exception, 2026-11-17
            // "Accept the flag": the one RotationPlace that may draw), else it was missed (his use or dig in the
            // approach tick kept the look from moving, 1109-boss-ee3route-same-use).
            Vec3 v = client.player.getDeltaMovement();
            Vec3 eyeNext = new Vec3(eye.x + v.x, eye.y + (client.player.onGround() ? 0.0 : v.y), eye.z + v.z);
            double r = cfg.getRange();
            // A look asked for last tick that did not land (his use or dig took that packet) is not asked again: the
            // lever may be in reach this one tick only.
            boolean asked = askedPos == pos.asLong() && askedTick == ActionGate.currentTick() - 1;
            boolean hisUse = ActionGate.hisUseGoesThisTick(client);
            boolean reachNext = com.killer560.hub.util.BlockHits.boxDistanceSq(eyeNext, pos) <= r * r;
            // A no-look click while GrimAC RotationPlace's buffer is up is CANCELED (util/GrimHitBuffer): with the lever
            // still in reach next tick and no use of his in this one, ask the look again instead (ee3-rowfix-1125: r34g's
            // high lever clicked on the heard look at 4.42 under his swap, thrown away, out of reach before the retry).
            // Not while his uses keep coming (a use tick carries no look either, and GrimHitBuffer reads a miss where the
            // server may not: in the same-use rows the no-look click at buffer 0.7 was taken).
            boolean canceled = !com.killer560.hub.util.GrimHitBuffer.placeClear() && !hisUse && reachNext
                    && !com.killer560.hub.util.PlaceRotationGuard.usedLately();
            if (!packetLook || !cfg.isNoLookClick() || canceled || (!(asked || hisUse) && reachNext)) {
                if (packetLook) {
                    logHeld("packetLook", "lever " + pos.toShortString() + " waits for a one-packet look (body untouched"
                            + (canceled ? ", a no-look click would be canceled" : "") + ")");
                } else {
                    LOGGER.info("[LeverAura] turning body to lever {} first (reported look does not reach it) tick={}",
                            pos.toShortString(), ActionGate.currentTick());
                }
                return false;
            }
            LOGGER.info("[LeverAura] no packet can carry a look to lever {}: clicked on the heard look (place buffer {}) tick={}",
                    pos.toShortString(), com.killer560.hub.util.GrimHitBuffer.placeValue(), ActionGate.currentTick());
        }
        // The click is the outline hit along the look the server was told about (the body's), the way a real click is
        // picked; the aimed point is only the fallback when the turn left the look a rounding short of it.
        BlockHitResult onLook = client.level.getBlockState(pos).getShape(client.level, pos)
                .clip(eye, eye.add(com.killer560.hub.util.TurnFirst.look(client.player).scale(reach)), pos);
        if (onLook != null) {
            hit = onLook;
        }
        (s2Open ? clickedS2 : clickedEarly).add(pos.asLong());
        BlockState before = client.level.getBlockState(pos);
        long[] prev = sentFlicks.get(pos.asLong());
        sentFlicks.put(pos.asLong(), new long[]{ActionGate.currentTick(),
                before.getBlock() == Blocks.LEVER && before.getValue(net.minecraft.world.level.block.LeverBlock.POWERED) ? 1 : 0,
                prev == null ? 0 : prev[2]});
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        LOGGER.info("[LeverAura] flick sent: lever {} ({}) face={} dist={} entry={} box={} powered={} swing={} tick={}",
                pos.toShortString(), reason, hit.getDirection(), String.format(java.util.Locale.ROOT, "%.3f",
                        eye.distanceTo(hit.getLocation())),
                String.format(java.util.Locale.ROOT, "%.3f", com.killer560.hub.util.BlockHits.entry(pos, eye, hit)),
                String.format(java.util.Locale.ROOT, "%.3f", Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos))),
                client.level.getBlockState(pos).getBlock() == Blocks.LEVER
                        ? client.level.getBlockState(pos).getValue(net.minecraft.world.level.block.LeverBlock.POWERED) : null,
                cfg.isSwingHand(), ActionGate.currentTick());
        if (cfg.isSwingHand()) {
            com.killer560.hub.compat.McCompat.swingUse(client.player);
        }
        if (cfg.isChatFeedback()) {
            ModChat.send(CHAT_TAG, ModChat.text("Flicked "), ModChat.value(pos.toShortString()), ModChat.dim(" (" + reason + ")"));
        }
        return true;
    }

    /**
     * {@link com.killer560.hub.util.BlockHits#best}, or null (logged, nothing turned) when even the best ray enters the
     * lever's cube beyond the block interaction range: GrimAC RotationPlace would flag that click, so the body is not
     * held for it and the next tick asks again from the new eye.
     */
    private static BlockHitResult bestHit(Minecraft client, BlockPos pos, Vec3 eye) {
        BlockHitResult hit = com.killer560.hub.util.BlockHits.best(client.level, pos, eye);
        if (hit == null) return null;
        double entry = com.killer560.hub.util.BlockHits.entry(pos, eye, hit);
        if (entry > client.player.blockInteractionRange()) {
            logHeld("entry", "lever " + pos.toShortString() + ": best look enters its block at "
                    + String.format(java.util.Locale.ROOT, "%.3f", entry) + " > " + client.player.blockInteractionRange());
            return null;
        }
        return hit;
    }

    /**
     * True when a flick sent earlier was not taken: a round trip later the lever still shows the state it had when the flick
     * went and its "Not Activated" stand is still there (the server dropped it - GrimAC cancels a missed block click while
     * its place buffer is up - or it never arrived). The lever then leaves the clicked set so it is flicked again, at most
     * {@link #MAX_RETRIES} times a run (leverplace0-1117: a route's lever must never be left unflicked). A changed lever
     * is taken and its record dropped.
     */
    private static boolean notTaken(Minecraft client, BlockPos pos, BlockState st, Set<Long> clicked) {
        long[] f = sentFlicks.get(pos.asLong());
        if (f == null) {
            return false;
        }
        boolean powered = st.getValue(net.minecraft.world.level.block.LeverBlock.POWERED);
        if (powered != (f[1] == 1)) {
            sentFlicks.remove(pos.asLong()); // taken
            return false;
        }
        long wait = Math.max(4, Math.min(40, Math.round(com.killer560.hub.util.PingTracker.automationMs() / 50.0) + 4));
        if (f[2] >= MAX_RETRIES || ActionGate.currentTick() - f[0] < wait || !hasNotActivatedStand(client, pos)) {
            return false;
        }
        f[2]++;
        clicked.remove(pos.asLong());
        LOGGER.info("[LeverAura] flick on {} not taken ({} ticks later the lever is unchanged and not activated): retry {} of {}",
                pos.toShortString(), ActionGate.currentTick() - f[0], f[2], MAX_RETRIES);
        return true;
    }

    /** One cooldown between flicks: the set ms, +-10%. */
    private static double gapMs(LeverAuraConfig cfg) {
        return cfg.getCooldownMs() * (0.9 + ThreadLocalRandom.current().nextDouble() * 0.2);
    }

    /** The reference isBossBlock / SecretAuraFeature#isBossLeverClickable: a "Not Activated" armor stand just above. */
    private static boolean hasNotActivatedStand(Minecraft client, BlockPos pos) {
        Vec3 above = Vec3.atCenterOf(pos.above());
        AABB box = new AABB(above, above).inflate(1.5);
        return !client.level.getEntitiesOfClass(ArmorStand.class, box,
                s -> s.getDisplayName() != null && "Not Activated".equals(s.getDisplayName().getString())).isEmpty();
    }

    private static void resetRun() {
        LOGGER.info("[LeverAura] new run (generation {}): clickedEarly={} clickedS2={} cleared", P3SectionTracker.generation(),
                clickedEarly.size(), clickedS2.size());
        leverStateLogged.clear();
        lastHeldKey = null;
        clickedEarly.clear();
        clickedS2.clear();
        sentFlicks.clear();
        nextClickDueTick = 0.0;
        turnStartTick = -1L;
        lastSection = P3SectionTracker.section();
    }

    /** True while In Boss is on and owns {@code pos} (its click-once rules): S2's two section levers while Section
     *  Levers is on. {@code SecretAuraFeature} skips these so the two can't both click the same lever inside the same
     *  second. The Lights levers are the Lights Device's, which Secret Aura leaves alone on its own rule. */
    public static boolean owns(BlockPos pos) {
        LeverAuraConfig cfg = LeverAuraConfig.getInstance();
        return cfg.isSectionLevers() && S2_SECTION_LEVERS.contains(pos);
    }
}
