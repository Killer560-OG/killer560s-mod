package com.killer560.hub.leveraura;

import com.killer560.hub.modules.Activities;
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
 * In Boss's own lever clicking (the Secret Aura tab's "In Boss") for every F7/M7 P3 lever of sections 1 to 4 (two each),
 * cheat build only. The Lights device is its own feature ({@code lightsdevice.LightsDeviceFeature}); nothing here touches
 * its levers.
 * <p>
 * The levers are {@link #P3_LEVERS}. Each is flicked while its "Not Activated" stand is above it, never once that stand
 * reads Activated. Only S2's two also have an early flick, before S2 opens ("S2 Levers Early"); every other lever counts
 * as open from the start, so a tracker stuck on section 1 changes nothing. Section progress is {@link P3SectionTracker}'s,
 * shared with the Lights Device; everything resets on a new run.
 * <p>
 * Click is {@code SecretAuraFeature}'s: {@code gameMode.useItemOn} with a surface hit clipped from the eye, box range, no
 * line-of-sight check, never with a container open; a lever the reported look does not reach gets the body (never the
 * camera) turned to it a tick first (util/TurnFirst), while moving the tick before it comes into reach. Pacing is the
 * Lever Cooldown (50-1000 ms, +-10% jitter) since the previous flick's due tick, at most one a tick.
 */
public final class LeverAuraFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-leveraura");
    private static final String CHAT_TAG = "In Boss";

    /** A P3 lever and its section (1-4). */
    private record P3Lever(BlockPos pos, int section) {
    }

    /** Every Goldor P3 lever, two a section (Hypixel captures, bosssim/BossStations). */
    private static final List<P3Lever> P3_LEVERS = List.of(
            new P3Lever(new BlockPos(106, 124, 113), 1), new P3Lever(new BlockPos(94, 124, 113), 1),
            new P3Lever(new BlockPos(27, 124, 127), 2), new P3Lever(new BlockPos(23, 132, 138), 2),
            new P3Lever(new BlockPos(2, 122, 55), 3), new P3Lever(new BlockPos(14, 122, 55), 3),
            new P3Lever(new BlockPos(84, 121, 34), 4), new P3Lever(new BlockPos(86, 128, 46), 4));

    /** S2's levers clicked before S2 opened (per run). */
    private static final Set<Long> clickedEarly = new HashSet<>();
    /** Levers clicked once open (per run). */
    private static final Set<Long> clickedOpen = new HashSet<>();
    /** Per lever (two at most), its last flick: {tick sent, powered then (1/0), retries so far}; cleared each run. */
    private static final Map<Long, long[]> sentFlicks = new HashMap<>();
    private static final int MAX_RETRIES = 3;
    /** ActionGate tick the next flick is due on, fractional so a CPS between whole ticks keeps its average. */
    private static double nextClickDueTick = 0.0;
    /** The tick a due flick first went to turning the body (TurnFirst), or -1: the flick is scheduled from there. */
    private static long turnStartTick = -1L;
    private static int lastGeneration = Integer.MIN_VALUE;
    private static int lastSection = 1;
    /** ActionGate tick a section lever in reach last had its click held back (this aura's or Secret Aura's). */
    private static long leverHeldTick = Long.MIN_VALUE;
    private LeverAuraFeature() {
    }

    /** A section lever in reach is due and its click did not go out this tick. */
    public static void noteLeverHeld() {
        leverHeldTick = ActionGate.currentTick();
    }

    /** True in the tick a section lever's click was held back: AP3's Leap node lets it out first, or the leap takes him
     *  out of the lever's reach with it never flipped. */
    public static boolean leverHeld() {
        return leverHeldTick == ActionGate.currentTick();
    }

    private static String lastGateLogged = "init";
    /** Per lever, the last state code logged (logged again only on change). */
    private static final Map<Long, String> leverStateLogged = new HashMap<>();
    private static String lastHeldKey;
    private static long lastHeldTick;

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
        // A Blink Charge shot's ticks flick the levers he passes, as real ticks would.
        com.killer560.hub.blink.BlinkCharge.addShotTickHook(LeverAuraFeature::tick);
        LOGGER.debug("[LeverAura] Registered (cheatBuild={})", com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED);
    }

    // Tick

    /** The body turn for a lever the reported look does not reach (see util/TurnFirst); the camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst().zeroFlags();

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

        Vec3 eye = client.player.getEyePosition();
        double range = com.killer560.hub.cheatutils.CheatUtilsConfig.clickRange(cfg.getRange());
        double rangeSq = range * range;
        double approachSq = (range - 0.05) * (range - 0.05);
        // An AP3 walk can carry him through a lever's reach in 2 ticks or fewer, so a lever in reach from next tick's eye
        // (this tick's step, the fall counting in the air) has the body turned now and is flicked in its first tick in reach.
        Vec3 v = client.player.getDeltaMovement();
        Vec3 eyeNext = new Vec3(eye.x + v.x, eye.y + (client.player.onGround() ? 0.0 : v.y), eye.z + v.z);

        BlockPos target = null;
        String reason = null;
        boolean approach = false;
        boolean early = false;

        if (cfg.isSectionLevers()) {
            double best = Double.MAX_VALUE;
            for (P3Lever lv : P3_LEVERS) {
                BlockPos pos = lv.pos();
                boolean isEarly = lv.section() == 2 && section < 2;
                if (isEarly && !cfg.isSectionLeversEarly()) {
                    continue;
                }
                Set<Long> clickedSet = isEarly ? clickedEarly : clickedOpen;
                BlockState st = client.level.getBlockState(pos);
                if (st.getBlock() != Blocks.LEVER) {
                    logLever(pos, "notLever", "no lever block there (chunk not loaded or replaced)", -1);
                    continue;
                }
                // Nearest point of the block, not its center. See BlockHits.boxDistanceSq.
                double d = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
                boolean next = d > rangeSq;
                // 0.05 short of the range: the push of next tick's keys is not in eyeNext, so a lever predicted in reach by a
                // hair stayed out and the turn aimed from an eye a tick early missed.
                if (next && com.killer560.hub.util.BlockHits.boxDistanceSq(eyeNext, pos) > approachSq) {
                    // Every tick for every lever out of reach: no text unless it will be logged.
                    if (!"outOfRange".equals(leverStateLogged.get(pos.asLong()))) {
                        logLever(pos, "outOfRange", "out of range " + String.format(java.util.Locale.ROOT, "%.2f", cfg.getRange()), d);
                    }
                    continue;
                }
                long key = pos.asLong();
                boolean wasClicked = clickedSet.contains(key) && !notTaken(client, pos, st, clickedSet);
                // An activated lever gets nothing: no aura turns the body while AP3 runs.
                if (wasClicked || !hasNotActivatedStand(client, pos)) {
                    logLever(pos, wasClicked ? "clicked" : "activated", wasClicked ? "already flicked this run"
                            : "no Not Activated stand above (already activated)", d);
                    continue;
                }
                logLever(pos, next ? "approach" : "eligible", next ? "in range next tick: turn first" : "S" + lv.section() + " lever", d);
                // One in reach now goes before one only due next tick.
                double rank = next ? 1e9 + d : d;
                if (rank < best) {
                    best = rank;
                    target = pos;
                    approach = next;
                    early = isEarly;
                    reason = "S" + lv.section() + " lever" + (isEarly ? " (early)" : "");
                }
            }
        }


        long tick = ActionGate.currentTick();
        if (target == null) {
            turnStartTick = -1L;
            // The lever it turned for left reach unflicked: give the body back next tick, not after TurnFirst's whole wait
            // (an air walk held turned for 8 ticks lost its line).
            TURN.drop();
            return;
        }
        if (tick < nextClickDueTick) {
            if (!"cooldown".equals(lastHeldKey) || ActionGate.currentTick() - lastHeldTick >= 20) {
                logHeld("cooldown", "Lever cooldown: next flick due at tick "
                        + String.format(java.util.Locale.ROOT, "%.2f", nextClickDueTick) + " (now " + tick + ") lever "
                        + target.toShortString());
            }
            return;
        }
        // Last check before anything is mutated, so GrimAC never sees Breaker Aura and a lever flick in one packet; a
        // refusal costs nothing and the same lever is re-picked next tick. Target selection above is nearest-first.
        if (!ActionGate.tryAct(ActionGate.Actor.LEVER_AURA)) {
            logHeld("gate", "ActionGate refused LEVER_AURA, lever " + target.toShortString());
            if (!approach) {
                noteLeverHeld();
            }
            return;
        }
        if (approach ? preTurn(client, target, eyeNext)
                : !click(client, cfg, target, reason, early)) {
            // The body was turned to it this tick (or no hit yet): the flick goes next tick.
            if (turnStartTick < 0) {
                turnStartTick = tick;
            }
            return;
        }
        // A flick that needed a turn first counts from the tick the turn took, not the tick after, or every turned flick
        // adds its turn tick to the gap.
        long base = turnStartTick >= 0 ? turnStartTick : tick;
        turnStartTick = -1L;
        // Cooldown: an unflicked lever goes the moment the cooldown since the last flick has passed (nothing pending =
        // nothing sent); each cooldown is the set ms +-10%. One flick a tick at most, so 50 ms is the shortest.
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
        if (hit != null && (Activities.isRunning("ap3")
                || com.killer560.hub.util.PacketLook.keysHeld(client.player))) {
            // The walk owns the body: no turn, but the look rides this tick's packet so the flick can go next tick.
            TURN.preLook(client.player, pos, hit.getLocation(), eyeNext, eyeNext.distanceTo(hit.getLocation()) + 1.0);
            askedPos = pos.asLong();
            askedTick = ActionGate.currentTick();
            return true;
        }
        // Already turned (a slow approach): keep that hold; asking again would read "hits" and give the body back early.
        // Never while AP3 runs or he holds a movement key: an aura never turns the walking body.
        if (hit != null && !TURN.isTurned() && !Activities.isRunning("ap3")
                && !com.killer560.hub.util.PacketLook.keysHeld(client.player)
                && !TURN.readyBlock(client.player, client.level, pos, hit.getLocation(), eyeNext.distanceTo(hit.getLocation()) + 1.0)) {
            LOGGER.info("[LeverAura] turning body to lever {} a tick before it is in reach tick={}", pos.toShortString(),
                    ActionGate.currentTick());
        }
        return true;
    }

    /** False when nothing went out this tick (no hit yet, or the body was turned to the lever first; while AP3 runs,
     *  the aim waiting for a still tick's packet, util/PacketLook). */
    private static boolean click(Minecraft client, LeverAuraConfig cfg, BlockPos pos, String reason, boolean early) {
        // A surface hit from the eye, not the block's center: a point INSIDE the block is what GrimAC flagged
        // (PositionPlace). The best spot on the outline is the ray that enters the full cube soonest, which RotationPlace
        // measures against 4.5. See BlockHits.
        Vec3 eye = client.player.getEyePosition();
        BlockHitResult hit = bestHit(client, pos, eye);
        if (hit == null) {
            // Skip the tick rather than send a hit no ray could produce; the lever is not marked done, so the next
            // tick tries again once the geometry allows a real hit.
            logHeld("noHit", "no surface hit on lever " + pos.toShortString() + " from here");
            ActionGate.unclaim(ActionGate.Actor.LEVER_AURA); // nothing went out and no look moved: the tick is free
            return false;
        }
        // A lever the look the server was told about does not reach (behind him) gets the BODY turned to it first, the
        // camera held: an identical click drew GrimAC RotationPlace from behind.
        double reach = eye.distanceTo(hit.getLocation()) + 1.0;
        if (!com.killer560.hub.cheatutils.CheatUtilsConfig.getInstance().auraSkipsTurn()
                && !TURN.readyBlock(client.player, client.level, pos, hit.getLocation(), reach)) {
            boolean packetLook = Activities.isRunning("ap3") || com.killer560.hub.util.PacketLook.keysHeld(client.player);
            // No turn while AP3 runs or he walks: the aim rides one movement packet (util/PacketLook). A lever out of
            // reach next tick, or a tick that carries his use (a look in it is BadPacketsJ), has no packet to ride: it is
            // clicked now on the heard look (accepted: the one RotationPlace that may draw), else it was missed.
            Vec3 v = client.player.getDeltaMovement();
            Vec3 eyeNext = new Vec3(eye.x + v.x, eye.y + (client.player.onGround() ? 0.0 : v.y), eye.z + v.z);
            double r = com.killer560.hub.cheatutils.CheatUtilsConfig.clickRange(cfg.getRange());
            // A look asked for last tick that did not land (his use or dig took that packet) is not asked again: the
            // lever may be in reach this one tick only.
            boolean asked = askedPos == pos.asLong() && askedTick == ActionGate.currentTick() - 1;
            boolean hisUse = ActionGate.hisUseGoesThisTick(client);
            boolean reachNext = com.killer560.hub.util.BlockHits.boxDistanceSq(eyeNext, pos) <= r * r;
            // A no-look click while GrimAC RotationPlace's buffer is up is CANCELED (util/GrimHitBuffer): with the lever
            // still in reach next tick and no use of his in this one, ask the look again instead. Not while his uses keep
            // coming (a use tick carries no look either, and GrimHitBuffer reads a miss where the server may not).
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
                if (TURN.clickHeld()) {
                    ActionGate.unclaim(ActionGate.Actor.LEVER_AURA); // a held no-look click moved no look: the tick is free
                }
                noteLeverHeld();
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
        (early ? clickedEarly : clickedOpen).add(pos.asLong());
        BlockState before = client.level.getBlockState(pos);
        long[] prev = sentFlicks.get(pos.asLong());
        sentFlicks.put(pos.asLong(), new long[]{ActionGate.currentTick(),
                before.getBlock() == Blocks.LEVER && before.getValue(net.minecraft.world.level.block.LeverBlock.POWERED) ? 1 : 0,
                prev == null ? 0 : prev[2]});
        ActionGate.holdHisUse(client);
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
        if (entry > com.killer560.hub.cheatutils.CheatUtilsConfig.clickRange(client.player.blockInteractionRange())) {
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
     * {@link #MAX_RETRIES} times a run, so a route's lever is never left unflicked. A changed lever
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
        LOGGER.info("[LeverAura] new run (generation {}): clickedEarly={} clickedOpen={} cleared", P3SectionTracker.generation(),
                clickedEarly.size(), clickedOpen.size());
        leverStateLogged.clear();
        lastHeldKey = null;
        clickedEarly.clear();
        clickedOpen.clear();
        sentFlicks.clear();
        nextClickDueTick = 0.0;
        turnStartTick = -1L;
        lastSection = P3SectionTracker.section();
    }

    /** True for any of the eight P3 levers. */
    public static boolean isP3Lever(BlockPos pos) {
        for (P3Lever lv : P3_LEVERS) {
            if (lv.pos().equals(pos)) {
                return true;
            }
        }
        return false;
    }

    /** True while In Boss is on and owns {@code pos} (its click-once rules): every P3 lever while P3 Levers is on.
     *  {@code SecretAuraFeature} skips these so the two can't both click the same lever. The Lights levers are the
     *  Lights Device's, which Secret Aura leaves alone on its own rule. */
    public static boolean owns(BlockPos pos) {
        return LeverAuraConfig.getInstance().isSectionLevers() && isP3Lever(pos);
    }
}
