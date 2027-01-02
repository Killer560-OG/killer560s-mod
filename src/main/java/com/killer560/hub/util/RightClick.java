package com.killer560.hub.util;

import com.killer560.hub.compat.McPackets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Sends an item use the way a vanilla client's right click reaches Hypixel's 1.8 server, so that server never takes it
 * as the tail of an earlier right click on a block.
 * <p>
 * A 1.8 right click on a block is two packets (the click, then a use) and the server pairs them: a bare use whose ray
 * (4.5 blocks from the eye along the look the server last heard) meets a block while a click's verdict is stored is taken
 * as that click's second packet and fires no ability. {@link #mustTurnFirst} is true while that would happen, so the
 * caller turns first and sends next tick; {@link #beforeUse} sends the block half first when the use's own look meets a
 * block within reach. A click counts for {@link ClickGap#CLICK_TO_WARP_TICKS} ticks only ({@link #unpaired()}).
 * <p>
 * Fed by {@code RightClickSendMixin} from every packet leaving the client. Client thread only. Any unpaired block click
 * made with an item in hand counts, since the client cannot see the verdict.
 */
public final class RightClick {

    private static final Logger LOGGER = ModLog.get("killer560smod-rightclick");

    /** CraftBukkit 1.8's survival trace length for a bare use. */
    public static final double SERVER_TRACE = 4.5;
    /** Sneaking eye heights the server may trace from: the modern pose's and 1.8's (1.62 - 0.08). */
    private static final double[] SNEAK_EYES = {1.27, 1.54};
    private static final double[] STAND_EYES = {1.62};
    /** A use this many ticks or fewer after a block click gets its INFO line even once the click is paired. */
    private static final long LOG_AFTER_CLICK_TICKS = 40;
    /** How close the use's look must be to the last reported one to count as already told. */
    private static final float SAME_LOOK_DEGREES = 0.05f;

    /** What the server was last told by a movement packet. */
    private static boolean sentKnown;
    private static double sentX;
    private static double sentY;
    private static double sentZ;
    private static float sentYaw;
    private static float sentPitch;

    /** A right click on a block whose verdict the server may still hold. */
    private static boolean unpaired;
    private static long clickTick = Long.MIN_VALUE / 2;
    private static BlockPos clickPos;
    /** {@link #clickPos} is a block that takes the click ({@link #takesClick}). */
    private static boolean clickTaken;
    /** The use {@link #onUse} judged last, and whether it was the second half of a click such a block took. */
    private static ServerboundUseItemPacket judgedUse;
    private static boolean useTaken;
    /** {@link #judgedUse} followed its own click on a block ({@link #castLook(ServerboundUseItemPacket, Vec3)}). */
    private static boolean useHalf;
    /** {@link #itemUsesSent} when {@link #clickPos} was clicked. */
    private static int usesAtClick = -1;
    private static volatile int lastUseOnSequence = -1;

    /** The prediction sequence of the last block click that left this client (the server acks it, util/ChestWindows). */
    public static int lastUseOnSequence() { return lastUseOnSequence; }
    private static int containerClicks;

    /** Block clicks sent on a block that opens a chest window. */
    public static int containerClicks() { return containerClicks; }

    private static volatile int lastUseSequence = -1;

    /** The prediction sequence of the last use (right click in the air) that left this client; the server acks it after
     *  handling it, in the tick it handled it ({@code ChestWindows#acked}). */
    public static int lastUseSequence() { return lastUseSequence; }
    private static String clickItem;
    private static Level level;

    /** For the once-per-click "turned first" line. */
    private static long loggedTurnClick = Long.MIN_VALUE;
    private static String loggedTurnWho;

    /** Uses that went out bare while a verdict was stored and the server's ray met a block - read by the testkit. */
    private static int barePairedUses;
    /** Block halves this class sent ahead of a use. */
    private static int blockHalvesSent;

    private RightClick() {
    }


    private static int positionsSent;

    /** Position packets sent, teleport answers not counted (only goes up). */
    public static int positionsSent() { return positionsSent; }

    private static int sentAtTeleport = -1;

    /** No position packet has gone since the last answered server teleport: GrimAC refuses a step up in the next one. */
    public static boolean firstMoveOwed() { return sentAtTeleport == positionsSent; }

    /** A movement packet is leaving: what the server will know of his position and look. */
    public static void onMove(LocalPlayer player, ServerboundMovePlayerPacket p) {
        checkLevel(player);
        if (p.hasPosition()) {
            positionsSent++;
            sentX = p.getX(sentX);
            sentY = p.getY(sentY);
            sentZ = p.getZ(sentZ);
        }
        if (p.hasRotation()) {
            sentYaw = p.getYRot(sentYaw);
            sentPitch = p.getXRot(sentPitch);
        }
        if (p.hasPosition() && p.hasRotation()) {
            sentKnown = true;
        }
    }

    private static net.minecraft.world.phys.Vec3 answered;

    /** Where the last teleport answer put him for the server, once: null after the first ask. */
    public static net.minecraft.world.phys.Vec3 takeAnswered() {
        net.minecraft.world.phys.Vec3 at = answered;
        answered = null;
        return at;
    }

    /** The server just teleported him: vanilla's answer bypasses the send tap, so adopt the client's position and look as
     *  what the server has heard. */
    public static void onTeleportAnswered(LocalPlayer player) {
        checkLevel(player);
        if (player == null || player.isPassenger()) {
            return; // a passenger's answer is a vehicle packet, not a position-and-look one
        }
        answered = player.position();
        sentAtTeleport = positionsSent;
        sentX = player.getX();
        sentY = player.getY();
        sentZ = player.getZ();
        sentYaw = player.getYRot();
        PlaceRotationGuard.onTeleportAnswered(sentYaw);
        sentPitch = player.getXRot();
        sentKnown = true;
        lookAnswered = true;
        previousAnswer = ActionGate.currentTick() == answerTick ? lastAnswer : null;
        answerTick = ActionGate.currentTick();
        lastAnswer = player.position();
        teleportAnswered(lastAnswer);
    }

    private static Vec3 lastAnswer;
    private static Vec3 previousAnswer;
    private static long answerTick;

    /** Where the teleport answer before the newest one put him, when both came in this tick; else null. */
    public static Vec3 previousTeleportAnswer() {
        return ActionGate.currentTick() - answerTick > 1 ? null : previousAnswer;
    }

    private static boolean lookAnswered;

    /**
     * From sendPosition: the look a teleport's answer gave the server, when vanilla would keep his from it; else null.
     * Vanilla sends a look only when it differs from the last one it SENT, and an answer does not count as one: automation
     * that turns back to exactly that look after a teleport would walk by one look while the server has another.
     */
    public static float[] lookLostToTeleport(LocalPlayer player, float lastYaw, float lastPitch) {
        boolean answered = lookAnswered;
        lookAnswered = false;
        return answered && sentKnown && player.getYRot() == lastYaw && player.getXRot() == lastPitch
                && (lastYaw != sentYaw || lastPitch != sentPitch) ? new float[]{sentYaw, sentPitch} : null;
    }

    /** A teleport item's use the server has not answered yet: the feet it left from, its tick, {@link #usesSent} and reach. */
    private record Teleport(Vec3 from, long tick, int use, double reach, int sequence, boolean waitFor) {
    }

    /** The use leaving now is a route's or a map trip's warp, not his own click. */
    public static boolean warpSend;

    /** Oldest first: the server answers them in order, and two can be in flight (two Wither Impacts a few ticks apart). */
    private static final ArrayDeque<Teleport> teleports = new ArrayDeque<>();
    private static Vec3 landedAt;
    private static long landedTick;
    private static int landedUse;

    private static void teleportAnswered(Vec3 at) {
        long now = ActionGate.currentTick();
        // A refused or blocked use is never answered: it ages out.
        while (!teleports.isEmpty() && now - teleports.peek().tick > 2L * eatenRetryTicks()) {
            teleports.poll();
        }
        Teleport t = teleports.peek();
        // The second of two casts leaves from the client's old spot but moves him on from the first one's landing.
        if (t == null || at.distanceTo(t.from) > t.reach
                && (landedAt == null || at.distanceTo(landedAt) > t.reach)) {
            return;
        }
        teleports.poll();
        landedAt = at;
        landedTick = now;
        landedUse = t.use;
    }

    /** True once, just after it came in, when {@code at} is where a teleport item used no later than use number
     *  {@code use} put him. (An older one says nothing: a correction may put him back on the very spot.) */
    public static boolean earlierTeleportLandedAt(Vec3 at, int use) {
        if (landedAt == null || landedUse > use || ActionGate.currentTick() - landedTick > 1
                || at.distanceTo(landedAt) > 0.1) {
            return false;
        }
        landedUse = Integer.MAX_VALUE;
        return true;
    }

    /**
     * Whether a teleport item used no later than use number {@code use}, by no route or map trip and not straight down (that
     * cast leaves him where he is), may still move him: neither its teleport nor its ack is in. One refused on a click's second half gets neither, so this ends after a while.
     */
    public static boolean teleportDue(int use) {
        if (teleports.isEmpty()) {
            return false;
        }
        long now = ActionGate.currentTick();
        for (Teleport t : teleports) {
            if (t.waitFor && t.use <= use && now - t.tick <= eatenRetryTicks() && !ChestWindows.ran(t.sequence)) {
                return true;
            }
        }
        return false;
    }

    /** Item uses and item-in-hand block clicks that have left this client, ever (only goes up), whoever sent them. */
    public static int usesSent() { return usesSent; }

    private static int usesSent;

    /** Bare item-use packets that have left this client, ever (only goes up), not block clicks. Senders compare it per
     *  tick: BadPacketsJ flags a second use in one tick with a different look. */
    public static int itemUsesSent() { return itemUsesSent; }

    private static int itemUsesSent;

    /** A bare item use has already left this client in this tick. */
    public static boolean useWentThisTick() { return itemUseTick == ActionGate.currentTick(); }

    /** The last bare item use: its tick, the feet and eye the server traced it from and the two looks it may have used. */
    private static long itemUseTick = Long.MIN_VALUE / 2;
    private static Vec3 itemUseFeet;
    private static Vec3 itemUseEye;
    private static Vec3 itemUseLook;
    private static Vec3 itemUseHeardLook;
    /** Position packets the uses still unanswered may excuse: a double click casts twice before the first teleport is in. */
    private static int itemUseOwed;

    /**
     * True when a server position packet landing his feet at {@code feet} is the last item use's own teleport (Instant
     * Transmission, an etherwarp, Wither Impact): it comes within two retry windows of the use and lands ahead of
     * {@code now} along a look the server may have traced. Each use excuses one packet; a setback behind him or off the look is still a correction.
     */
    public static boolean ownTeleport(Vec3 now, Vec3 feet) {
        if (itemUseOwed == 0 || ActionGate.currentTick() - itemUseTick > 2L * eatenRetryTicks()
                || !alongLook(now, feet, itemUseLook) && !alongLook(now, feet, itemUseHeardLook)) {
            return false;
        }
        itemUseOwed--;
        return true;
    }

    /** Feet moved ahead along {@code look} and within 3 blocks of the eye's line (a landing is block-centered, feet below the eye). */
    private static boolean alongLook(Vec3 now, Vec3 feet, Vec3 look) {
        Vec3 d = feet.subtract(itemUseEye);
        // He has walked on since the use: a setback is ahead of the use feet but behind him.
        return feet.subtract(now).dot(look) > 0 && feet.subtract(itemUseFeet).dot(look) >= 0.5 && d.subtract(look.scale(d.dot(look))).lengthSqr() <= 9.0;
    }

    /** A lever as it read when it was clicked from this client, and when (real time, like the answer). */
    private record LeverClick(BlockState as, long atMs) {
    }

    private static final long LEVER_ANSWER_MS = 1000;
    private static final Map<BlockPos, LeverClick> LEVER_CLICKS = new HashMap<>();

    /**
     * True while a lever clicked from this client less than a second ago, by him or by any feature, still reads as it did
     * then. The client never flips a lever ahead of the server, so a second click before the answer would put it back.
     */
    public static boolean leverAnswerDue(BlockPos pos, BlockState now) {
        LeverClick c = LEVER_CLICKS.get(pos);
        return c != null && c.as() == now && System.currentTimeMillis() - c.atMs() < LEVER_ANSWER_MS;
    }

    /** A right click on a block is leaving. */
    public static void onUseOn(LocalPlayer player, ServerboundUseItemOnPacket p) {
        checkLevel(player);
        if (!player.getItemInHand(McPackets.useItemOnHand(p)).isEmpty()) {
            usesSent++;
        }
        // An empty-hand click stores a verdict that cannot deny an item and replaces an earlier one.
        unpaired = !player.getItemInHand(McPackets.useItemOnHand(p)).isEmpty();
        clickTick = ActionGate.currentTick();
        clickPos = McPackets.useItemOnHitResult(p).getBlockPos().immutable();
        clickTaken = takesClick(player.level(), clickPos);
        usesAtClick = itemUsesSent;
        BlockState clicked = player.level().getBlockState(clickPos);
        if (clicked.getBlock() instanceof ChestBlock || clicked.getBlock() instanceof EnderChestBlock
                || clicked.getBlock() instanceof BarrelBlock || clicked.getBlock() instanceof ShulkerBoxBlock) {
            containerClicks++;
        }
        // Sneaking with an item in hand uses the item, not the lever.
        if (clicked.getBlock() instanceof LeverBlock && !(unpaired && player.getLastSentInput().shift())) {
            long now = System.currentTimeMillis();
            LEVER_CLICKS.values().removeIf(c -> now - c.atMs() >= LEVER_ANSWER_MS);
            LEVER_CLICKS.put(clickPos, new LeverClick(clicked, now));
        }
        clickItem = itemId(player, McPackets.useItemOnHand(p));
        lastUseOnSequence = McPackets.useItemOnSequence(p);
        if (SkyblockGate.inOtherGame()) {
            return;
        }
        LOGGER.info("[RightClick] block click seq {} at {} face {} with {} (slot {}) | server look {} | shift {} | screen {}{}",
                McPackets.useItemOnSequence(p), clickPos.toShortString(), McPackets.useItemOnHitResult(p).getDirection(), clickItem,
                player.getInventory().getSelectedSlot() + 1, sentLook(), player.getLastSentInput().shift(), screen(),
                clickTaken ? " | the block takes the click" : "");
    }

    private static final java.util.Set<String> WITHER_BLADES =
            java.util.Set.of("HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE", "NECRON_BLADE");

    /** A use is leaving: the server traces it now, along the look it last heard. */
    public static void onUse(LocalPlayer player, ServerboundUseItemPacket p) {
        checkLevel(player);
        useHalf = ownBlockHalf();
        usesSent++;
        itemUsesSent++;
        boolean waiting = ActionGate.currentTick() - itemUseTick <= 2L * eatenRetryTicks();
        itemUseTick = ActionGate.currentTick();
        itemUseFeet = sentFeet(player);
        itemUseEye = sentEye(player, null);
        itemUseLook = Vec3.directionFromRotation(McPackets.useItemXRot(p), McPackets.useItemYRot(p));
        itemUseHeardLook = Vec3.directionFromRotation(sentPitch, sentYaw);
        String used = itemId(player, McPackets.useItemHand(p));
        boolean blade = WITHER_BLADES.contains(used);
        if (blade || "ASPECT_OF_THE_VOID".equals(used) || "ASPECT_OF_THE_END".equals(used)) {
            // Wither Impact moves him 10 blocks, Instant Transmission 12, an etherwarp (sneaking) 61.
            double reach = blade ? 11.0 : player.getLastSentInput().shift() ? 62.0 : 13.0;
            if (teleports.size() >= 16) {
                teleports.poll();
            }
            teleports.add(new Teleport(itemUseFeet, itemUseTick, usesSent, reach, McPackets.useItemSequence(p),
                    !warpSend && Math.abs(McPackets.useItemXRot(p)) < 85f));
            itemUseOwed = waiting ? Math.min(itemUseOwed + 1, 4) : 1; // capped: a blocked cast is never answered
        } else {
            itemUseOwed = 1;
        }
        BlockHitResult ray = useRay(player, p);
        String rayText = ray == null ? "meets nothing in " + SERVER_TRACE + " (a right click in the air)"
                : "meets " + blockName(player, ray.getBlockPos()) + " at " + ray.getBlockPos().toShortString()
                + String.format(Locale.US, " %.2f away", ray.getLocation().distanceTo(sentEye(player, ray)));
        String clickText = !unpaired ? "no unpaired block click"
                : "unpaired block click at " + (clickPos == null ? "?" : clickPos.toShortString()) + " with " + clickItem
                + " " + (ActionGate.currentTick() - clickTick) + " tick(s) ago";
        // A block half sent this same tick pairs as it should; an older click eats the use.
        boolean sameTick = unpaired && clickTick == ActionGate.currentTick();
        judgedUse = p;
        useTaken = sameTick && ray != null && clickTaken;
        boolean pairs = unpaired() && ray != null && !sameTick;
        boolean spent = pairs && spending;
        if (pairs && !spent) {
            barePairedUses++;
        }
        lastUseSequence = McPackets.useItemSequence(p);
        AutoHooks.useSent.used(player, McPackets.useItemHand(p));
        String line = String.format(Locale.US, "[RightClick] use seq %d with %s (slot %d) rot %.2f/%.2f | server look %s"
                        + " | shift %s | screen %s | %s | server ray %s%s", McPackets.useItemSequence(p), itemId(player, McPackets.useItemHand(p)),
                player.getInventory().getSelectedSlot() + 1, McPackets.useItemYRot(p), McPackets.useItemXRot(p), sentLook(),
                player.getLastSentInput().shift(), screen(), clickText, rayText,
                spent ? " -> pairs with that click on purpose (a use with no ability): the click is paired now"
                        : pairs ? " -> Hypixel takes this use as that click's second half: no ability, it replays the click's verdict"
                        : sameTick && ray != null ? " -> pairs with its own block half (one right click)"
                        + (useTaken ? ": the block takes the click, no ability" : "") : "");
        if (SkyblockGate.inOtherGame()) {
            LOGGER.debug(line);
        } else if (pairs && !spent) {
            LOGGER.warn(line);
        } else if (unpaired || ActionGate.currentTick() - clickTick <= LOG_AFTER_CLICK_TICKS) {
            LOGGER.info(line);
        } else {
            LOGGER.debug(line);
        }
        // Cleared only when every look the server may trace meets a block; a spend was offered as the second half on
        // purpose, so it always clears (else a corner where only one eye's ray met resent it every tick).
        if (spent || ray != null && serverRay(player, sentFeet(player), sentYaw, sentPitch, true) != null) {
            unpaired = false;
        }
    }


    /**
     * True when a use sent now at {@code yaw}/{@code pitch} would be taken as the second half of an earlier block click.
     * The caller then sends nothing this tick, turns to the look, and asks again next tick. {@code who} null: no log line.
     */
    public static boolean mustTurnFirst(LocalPlayer player, float yaw, float pitch, String who) {
        return mustTurnFirst(player, null, yaw, pitch, who);
    }

    /**
     * {@link #mustTurnFirst(LocalPlayer, float, float, String)} for a use the server resolves from {@code serverFeet}
     * (null = the last movement packet's spot). Also true while the look is told, its ray meets a block from there and
     * the client is not standing there yet: the pairing click can only go once he has landed.
     */
    public static boolean mustTurnFirst(LocalPlayer player, Vec3 serverFeet, float yaw, float pitch, String who) {
        return mustTurnFirst(player, serverFeet, yaw, pitch, who, false);
    }

    /**
     * Asked while no use goes this tick (a sneak wait): with {@code early} the look judged is the one this tick's
     * movement packet will report (the body's own), so the turn happens now and the use needs no extra tick.
     */
    public static boolean mustTurnFirst(LocalPlayer player, Vec3 serverFeet, float yaw, float pitch, String who,
            boolean early) {
        if (player == null) return false;
        if (npcEats(player, serverFeet, yaw, pitch)) {
            npcTurns++;
            if (who != null) {
                LOGGER.info("{}: turning to the use's look first - the server's last look {} is on an NPC, and Hypixel drops a "
                        + "warp sent from there", who, sentLook());
            }
            return true;
        }
        if (!unpaired()) return false;
        if (early && sentKnown && !sameLook(player, yaw, pitch)
                && (Math.abs(Mth.wrapDegrees(player.getYRot() - sentYaw)) > SAME_LOOK_DEGREES
                || Math.abs(player.getXRot() - sentPitch) > SAME_LOOK_DEGREES)) {
            checkLevel(player);
            if (unpaired && serverRay(player, serverFeet != null ? serverFeet : sentFeet(player), player.getYRot(),
                    player.getXRot()) != null) {
                return true;
            }
        }
        if (!unpaired) return false;
        checkLevel(player);
        if (!unpaired) return false;
        Vec3 feet = serverFeet != null ? serverFeet : sentFeet(player);
        if (sameLook(player, yaw, pitch)) {
            if (serverFeet == null || player.position().distanceTo(serverFeet) <= 0.5
                    || serverRay(player, feet, sentYaw, sentPitch) == null) {
                return false; // beforeUse pairs it if its ray meets a block; a ray in the air needs nothing
            }
            if (who != null && (loggedTurnClick != clickTick || !who.equals(loggedTurnWho + "/land"))) {
                loggedTurnClick = clickTick;
                loggedTurnWho = who + "/land";
                LOGGER.info("{}: waiting for the landing - the look is told and meets a block within reach, so the use needs "
                        + "the click on that block first, and that goes from where the server has him", who);
            }
            return true;
        }
        BlockHitResult ray = serverRay(player, feet, sentYaw, sentPitch);
        if (ray == null) {
            return false; // the bare use is a right click in the air: it fires, and the click stays unpaired
        }
        if (who != null && (loggedTurnClick != clickTick || !who.equals(loggedTurnWho))) {
            loggedTurnClick = clickTick;
            loggedTurnWho = who;
            LOGGER.info("{}: turning to the use's look first ({} / {}) - the server's last look {} meets {} at {}, and the "
                            + "block click at {} with {} {} tick(s) ago is unpaired: a use now would be taken as its second "
                            + "half (Hypixel drops it). The use goes next tick.", who,
                    String.format(Locale.US, "%.2f", Mth.wrapDegrees(yaw)), String.format(Locale.US, "%.2f", pitch),
                    sentLook(), blockName(player, ray.getBlockPos()), ray.getBlockPos().toShortString(),
                    clickPos == null ? "?" : clickPos.toShortString(), clickItem, ActionGate.currentTick() - clickTick);
        }
        return true;
    }

    /**
     * Hypixel ignores a use while the look it LAST HEARD points at an NPC within about 4.5 blocks, whatever look the use
     * carries. True when it does and has not yet heard the use's look ({@code serverFeet} null: the last reported spot).
     * A use aimed through the NPC itself is not helped.
     */
    public static boolean npcEats(LocalPlayer player, Vec3 serverFeet, float yaw, float pitch) {
        checkLevel(player);
        if (!sentKnown || sameLook(player, yaw, pitch) || !(player.level() instanceof ClientLevel world)) return false;
        Vec3 feet = serverFeet != null ? serverFeet : sentFeet(player);
        Vec3 eye = feet.add(0, player.getLastSentInput().shift() ? 1.27 : 1.62, 0);
        Vec3 heard = look(sentYaw, sentPitch);
        Vec3 end = eye.add(heard.scale(NPC_REACH));
        for (Entity e : world.entitiesForRendering()) {
            // Every clickable NPC carries a "CLICK" stand; its name line and hitbox both count, with a block of margin.
            if (!(e instanceof ArmorStand) || e.distanceToSqr(feet) > 36 || !e.hasCustomName()
                    || !"CLICK".equals(ChatObserver.strip(e.getCustomName().getString()))) {
                continue;
            }
            AABB box = new AABB(e.getX() - 1, e.getY() - 0.75, e.getZ() - 1, e.getX() + 1, e.getY() + 2.75, e.getZ() + 1);
            if (box.contains(eye) ? heard.x * (e.getX() - eye.x) + heard.z * (e.getZ() - eye.z) > 0
                    : box.clip(eye, end).isPresent()) {
                return true;
            }
        }
        return false;
    }

    private static final double NPC_REACH = 5.0;
    private static int npcTurns;

    /** Times {@link #mustTurnFirst} held a use for an NPC (ever; only goes up) - read by the testkit. */
    public static int npcTurns() { return npcTurns; }

    /**
     * Right before a use: when a block click may be unpaired and the server's ray along the reported look meets a block,
     * sends the block half of a vanilla right click first so the use pairs with it.
     *
     * @return true when a block half was sent
     */
    public static boolean beforeUse(Minecraft client, LocalPlayer player, float yaw, float pitch, String who) {
        if (!unpaired() || player == null || client.level == null || client.gameMode == null) return false;
        if (flightFeet != null) return false; // he is not there yet to click a block: mustTurnFirst let the use go as one in the air
        checkLevel(player);
        if (!unpaired || !sameLook(player, yaw, pitch)) {
            return false; // not told yet: mustTurnFirst said its ray meets nothing, so the use goes as one in the air
        }
        BlockHitResult srv = serverRay(player, sentYaw, sentPitch);
        if (srv == null) return false;
        return sendBlockHalf(client, player, yaw, pitch, who, srv);
    }

    /**
     * {@link #beforeUse} for a plain use at the current look (a leap, a rod, a pearl): clicks the block the crosshair
     * meets first. Does not wait for the server to hear the look. It
     * costs no tick, so it goes for a click of any age.
     *
     * @return true when a block half was sent
     */
    public static boolean beforePlainUse(Minecraft client, LocalPlayer player, String who) {
        if (!unpaired || player == null || client.level == null || client.gameMode == null) return false;
        checkLevel(player);
        if (!unpaired) return false;
        return sendBlockHalf(client, player, player.getYRot(), player.getXRot(), who,
                serverRay(player, sentYaw, sentPitch));
    }

    /** The block half: the client's own pick along the look. {@code srv} (may be null) is what the server's ray meets. */
    private static boolean sendBlockHalf(Minecraft client, LocalPlayer player, float yaw, float pitch, String who,
                                         BlockHitResult srv) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(look(yaw, pitch).scale(player.blockInteractionRange()));
        BlockHitResult hit = client.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                player));
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) {
            if (srv == null) return false;
            // The server's ray meets a block this client's pick just misses: click the one the server's ray meets.
            hit = srv;
        }
        boolean sneaking = player.getLastSentInput().shift();
        if (!sneaking && opens(client.level.getBlockState(hit.getBlockPos()).getBlock())) {
            LOGGER.warn("{}: the look meets {} at {}, which a right click would open - the use goes alone and Hypixel may "
                            + "take it as the block click's second half", who, blockName(player, hit.getBlockPos()),
                    hit.getBlockPos().toShortString());
            return false;
        }
        if (!(client.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker)) return false;
        invoker.killer560smod$invokeEnsureHasSentCarriedItem();
        BlockHitResult click = hit;
        invoker.killer560smod$invokeStartPrediction(client.level,
                sequence -> new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, click, sequence));
        blockHalvesSent++;
        LOGGER.info("{}: sent the block half of the right click first - {} at {} face {} - so the use pairs with it", who,
                blockName(player, hit.getBlockPos()), hit.getBlockPos().toShortString(), hit.getDirection());
        return true;
    }

    /** The block a vanilla right click along {@code yaw}/{@code pitch} would click from this client's eye, or null. */
    private static BlockHitResult clientPick(Minecraft client, LocalPlayer player, float yaw, float pitch) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = eye.add(look(yaw, pitch).scale(player.blockInteractionRange()));
        BlockHitResult hit = client.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                player));
        return hit == null || hit.getType() != HitResult.Type.BLOCK ? null : hit;
    }

    /**
     * True when a use at {@code yaw}/{@code pitch} could only go out to be dropped: the server's ray along it from
     * {@code serverFeet} (null: the last movement packet's spot) meets a block within {@link #SERVER_TRACE}, so it needs a
     * block half, but this client's own look reaches no block it may click. The 1.8 sneaking eye is 0.27 above the modern
     * one, so the two rays can disagree.
     */
    public static boolean unpairable(Minecraft client, LocalPlayer player, Vec3 serverFeet, float yaw, float pitch) {
        if (!unpaired() || player == null || client.level == null) return false;
        checkLevel(player);
        if (!unpaired) return false;
        Vec3 feet = serverFeet != null ? serverFeet : sentFeet(player);
        boolean traced = sameLook(player, yaw, pitch) || serverRay(player, feet, sentYaw, sentPitch) != null;
        if (!traced || serverRay(player, feet, yaw, pitch) == null) {
            return false; // goes as a right click in the air (or with the heard look's verdict): nothing to pair
        }
        BlockHitResult hit = clientPick(client, player, yaw, pitch);
        if (hit == null) return true;
        return !player.getLastSentInput().shift() && opens(client.level.getBlockState(hit.getBlockPos()).getBlock());
    }

    /**
     * The chest, hopper or lever a use now at {@code yaw}/{@code pitch} would go to instead of firing its ability: a block
     * click is unpaired (or, {@code clickComing}, will be), so the server takes the use as its second half, and those blocks
     * keep a crouched right click too. Null when the use fires; with nothing to pair it does whatever it meets.
     */
    public static BlockPos keptBy(LocalPlayer player, float yaw, float pitch, boolean clickComing) {
        checkLevel(player);
        Vec3 feet = sentFeet(player);
        if (!clickComing && (!unpaired() || !sameLook(player, yaw, pitch)
                && serverRay(player, feet, sentYaw, sentPitch) == null)) {
            return null;
        }
        BlockHitResult hit = serverRay(player, feet, yaw, pitch);
        Block b = hit == null ? null : player.level().getBlockState(hit.getBlockPos()).getBlock();
        return b instanceof net.minecraft.world.level.block.ChestBlock || b instanceof net.minecraft.world.level.block.HopperBlock
                || b instanceof LeverBlock ? hit.getBlockPos().immutable() : null;
    }

    /**
     * When {@link #unpairable} holds for the etherwarp look onto {@code target}: another look from {@code eye} that lands
     * on {@code target} too and is not unpairable, nearest to the old look first. Null when the look is fine or none
     * works. The caller turns to it and the warp goes next tick.
     */
    public static float[] reaimIfUnpairable(Minecraft client, LocalPlayer player, Vec3 serverFeet, Vec3 eye, BlockPos target,
                                            double dist, float yaw, float pitch, String who) {
        AutoHooks.EtherRays rays = AutoHooks.etherRays;
        if (rays == null || target == null || eye == null || !unpairable(client, player, serverFeet, yaw, pitch)) return null;
        float[] best = null;
        double bestCost = Double.MAX_VALUE;
        boolean bestFirm = false;
        for (double[] o : REAIM_POINTS) {
            Vec3 point = new Vec3(target.getX() + o[0], target.getY() + o[1], target.getZ() + o[2]);
            float[] r = rays.direction(eye, point);
            if (r == null || !target.equals(rays.landing(eye, r[0], r[1], dist))) continue;
            float ny = yaw + Mth.wrapDegrees(r[0] - yaw);
            float np = Mth.clamp(r[1], -90f, 90f);
            if (unpairable(client, player, serverFeet, ny, np)) continue;
            // A look that lands only for its exact floats can hit the neighbor once the server reads the yaw a few bits off.
            boolean firm = rays.holdsOn(eye, r[0], np, dist, target);
            double cost = Math.abs(ny - yaw) + Math.abs(np - pitch);
            if (firm && !bestFirm || firm == bestFirm && cost < bestCost) {
                bestCost = cost;
                best = new float[]{ny, np};
                bestFirm = firm;
            }
        }
        if (best != null) {
            LOGGER.info("{}: re-aimed {} / {} -> {} / {} at {} - the server's ray along the old look meets a block this "
                            + "client's look cannot reach, so no click could pair the use; the new look's rays agree. The "
                            + "warp goes next tick.", who, String.format(Locale.US, "%.2f", Mth.wrapDegrees(yaw)),
                    String.format(Locale.US, "%.2f", pitch), String.format(Locale.US, "%.2f", Mth.wrapDegrees(best[0])),
                    String.format(Locale.US, "%.2f", best[1]), target.toShortString());
            reaims++;
        } else {
            LOGGER.warn("{}: the old look cannot be paired and no other look lands on {} with rays that agree - sending it "
                    + "as it is", who, target.toShortString());
        }
        return best;
    }

    /**
     * The look to warp onto {@code target} while the sneak is fresh: Hypixel casts from the standing or the crouched eye,
     * so the look must land from both. The planned look when it does, else the nearest pairable one that does. Null when
     * none holds for both: the caller waits one tick for the sneak to age.
     */
    public static float[] aimForBothEyes(Minecraft client, LocalPlayer player, Vec3 serverFeet, Vec3 feet, BlockPos target,
                                         double dist, float yaw, float pitch) {
        AutoHooks.EtherRays rays = AutoHooks.etherRays;
        if (rays == null) return new float[]{yaw, pitch};
        Vec3 up = feet.add(0, 1.62, 0);
        Vec3 down = feet.add(0, rays.sneakEyeHeight(), 0);
        if (rays.landsOn(up, yaw, pitch, dist, target)) {
            return new float[]{yaw, pitch};
        }
        float[] best = null;
        double bestCost = Double.MAX_VALUE;
        for (double[] o : REAIM_POINTS) {
            float[] r = rays.direction(down, new Vec3(target.getX() + o[0], target.getY() + o[1], target.getZ() + o[2]));
            if (r == null) continue;
            float ny = yaw + Mth.wrapDegrees(r[0] - yaw);
            float np = Mth.clamp(r[1], -90f, 90f);
            double cost = Math.abs(ny - yaw) + Math.abs(np - pitch);
            if (cost < bestCost && rays.holdsOn(down, ny, np, dist, target) && rays.holdsOn(up, ny, np, dist, target)
                    && !unpairable(client, player, serverFeet, ny, np)) {
                bestCost = cost;
                best = new float[]{ny, np};
            }
        }
        return best;
    }

    /** Points inside the target block's faces a re-aimed etherwarp may aim at: a 5x5 grid on the top, 3x3 on each side. */
    public static final double[][] REAIM_POINTS = reaimPoints();

    private static double[][] reaimPoints() {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        double[] g5 = {0.1, 0.3, 0.5, 0.7, 0.9};
        double[] g3 = {0.2, 0.5, 0.8};
        for (double x : g5) {
            for (double z : g5) {
                out.add(new double[]{x, 0.97, z});
            }
        }
        for (double a : g3) {
            for (double y : g3) {
                out.add(new double[]{0.03, y, a});
                out.add(new double[]{0.97, y, a});
                out.add(new double[]{a, y, 0.03});
                out.add(new double[]{a, y, 0.97});
            }
        }
        // Off the tenths lattice: lines from a block's center to the points above often run through an edge (fragile aim).
        double[][] off = {{0.37, 0.61}, {0.63, 0.39}, {0.41, 0.43}, {0.59, 0.57}, {0.23, 0.62}, {0.77, 0.38},
                {0.62, 0.23}, {0.38, 0.77}};
        for (double[] p : off) {
            out.add(new double[]{p[0], 0.97, p[1]});
        }
        return out.toArray(new double[0][]);
    }

    private static int reaims;

    /** Warps re-aimed by {@link #reaimIfUnpairable} - read by the testkit. */
    public static int reaims() { return reaims; }

    /** Whether the server's last-heard look is {@code yaw}/{@code pitch} (any wrapping, within 0.05 degrees). */
    public static boolean heard(LocalPlayer player, float yaw, float pitch) { return sameLook(player, yaw, pitch); }

    /**
     * Pairs the stored block click with a harmless use (the caller's just-selected item has no right-click ability, e.g.
     * the Dungeon Breaker) BEFORE the real one goes, for when {@link #reaimIfUnpairable} cannot cure it: the server's ray
     * meets a block while this client's look reaches none. The packet carries {@code useYaw}/{@code usePitch}, the look
     * the caller turns to next tick, so BadPacketsJ sees matching looks; Hypixel traces the heard look either way.
     *
     * @return true when the use was sent
     */
    public static boolean spendStoredClick(Minecraft client, LocalPlayer player, String who, float useYaw, float usePitch) {
        if (!unpaired() || !sentKnown || player == null || client.level == null
                || !(client.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker)) {
            return false;
        }
        checkLevel(player);
        if (!unpaired || player.getMainHandItem().isEmpty()) return false;
        BlockHitResult srv = serverRay(player, sentYaw, sentPitch);
        if (srv == null || clientPick(client, player, sentYaw, sentPitch) != null) {
            return false; // nothing to pair it with, or a vanilla right click here would click a block first
        }
        float yaw = useYaw;
        float pitch = usePitch;
        String clickWas = clickPos == null ? "?" : clickPos.toShortString();
        String with = clickItem;
        invoker.killer560smod$invokeEnsureHasSentCarriedItem();
        spending = true;
        try {
            invoker.killer560smod$invokeStartPrediction(client.level,
                    sequence -> new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, sequence, yaw, pitch));
        } finally {
            spending = false;
        }
        storedClicksSpent++;
        LOGGER.info("{}: paired the block click at {} with {} by a use of {} first - the server's ray meets {} at {}, "
                        + "this client's look reaches no block, so the warp would have been that click's second half. "
                        + "The warp goes next tick.", who, clickWas, with, itemId(player, InteractionHand.MAIN_HAND),
                blockName(player, srv.getBlockPos()), srv.getBlockPos().toShortString());
        return true;
    }

    /** {@link #spendStoredClick} is sending: its use pairs on purpose, so it is not counted as an eaten one. */
    private static boolean spending;
    private static int storedClicksSpent;

    /** Stored block clicks {@link #spendStoredClick} paired with a harmless use - read by the testkit. */
    public static int storedClicksSpent() { return storedClicksSpent; }

    /** The look the server last heard in a movement packet (the running yaw as sent, never wrapped), or null. */
    public static float[] heardLook() {
        if (!sentKnown) return null;
        // A move Blink Charge banked passed this tap but never reached the server: its look is still owed, so the server
        // has the last look on the wire (a dig on the banked aim draws experimental RotationBreak).
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && AutoHooks.blink.lookOwed()) {
            return AutoHooks.blink.wireLook();
        }
        return new float[]{sentYaw, sentPitch};
    }

    /**
     * The look Hypixel casts a right click along: one on a block in reach ({@code onBlock}) fires the item from its block
     * half, along the look the server heard before it; one in the air goes along the look its use packet carries.
     */
    public static float[] castLook(boolean onBlock, float yaw, float pitch) {
        float[] heard = onBlock ? heardLook() : null;
        return heard != null ? heard : new float[]{yaw, pitch};
    }

    /** {@link #castLook(boolean, float, float)} of a use as it leaves, the server's copy of him at {@code feet}. Either send tap may ask first. */
    public static float[] castLook(ServerboundUseItemPacket use, Vec3 feet) {
        boolean onBlock = (use == judgedUse ? useHalf : ownBlockHalf())
                && Vec3.atCenterOf(clickPos).distanceToSqr(feet) < 64.0; // a 1.8 server drops a farther block click unread
        return castLook(onBlock, McPackets.useItemYRot(use), McPackets.useItemXRot(use));
    }

    /** The use leaving now is the second half of a click sent this tick on a block that leaves the click to the item. */
    private static boolean ownBlockHalf() {
        return clickPos != null && clickTick == ActionGate.currentTick() && !clickTaken && usesAtClick == itemUsesSent;
    }

    /**
     * An action waits for the server to hear a look: when Blink Charge banked the turn, this tick goes out with it.
     * True when it did (the action goes next tick).
     */
    public static boolean askForLook() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !AutoHooks.blink.lookOwed()) return false;
        AutoHooks.blink.lookMustGo();
        return true;
    }

    /**
     * Whether a block click may still take a use as its second half. From {@link ClickGap#CLICK_TO_WARP_TICKS} ticks on it
     * takes none on Hypixel: 109 of 115 teleports fired with the heard look on a block, 95%, as with it on nothing (96%).
     * Both clocks must agree: a Blink burst sends three tick ends at once.
     */
    public static boolean unpaired() {
        return unpaired && Math.min(ClickGap.sinceClick(), ActionGate.currentTick() - clickTick) < ClickGap.CLICK_TO_WARP_TICKS;
    }

    /** Uses this class judged the server would take as an earlier block click's second half (ever; only goes up). A
     *  sender compares it before and after its own use: when it went up, that use is expected to do nothing. */
    public static int barePairedUses() { return barePairedUses; }

    /**
     * How long a sender waits for the landing of a use {@link #barePairedUses} judged eaten before sending it again: the
     * measured round trip times 1.5 in ticks, plus 2 (min 3). The eaten use cleared the server's stored verdict, so the
     * second goes as a right click in the air. Callers add {@link ServerLag} on top.
     */
    public static int eatenRetryTicks() {
        // Before the first pong the tab-list latency (about 1 ms on Hypixel) is too short to bet a second warp on.
        int ping = PingTracker.hasMeasurement() ? PingTracker.automationMs() : Math.max(PingTracker.tabListMs(), 300);
        return Math.max(3, (int) Math.ceil(ping * 1.5 / 50.0) + 2);
    }

    public static int blockHalvesSent() { return blockHalvesSent; }

    public static void reset() {
        LEVER_CLICKS.clear();
        unpaired = false;
        clickPos = null;
        clickTaken = false;
        judgedUse = null;
        useTaken = false;
        useHalf = false;
        clickItem = null;
        sentKnown = false;
        teleports.clear();
        landedAt = null;
    }


    private static void checkLevel(LocalPlayer player) {
        Level now = player == null ? null : player.level();
        if (now != level) {
            level = now;
            reset(); // a new world is a new server-side player: nothing stored, nothing heard
        }
    }

    /** Whether {@code yaw}/{@code pitch} (any wrapping) is the look the server last heard. */
    private static boolean sameLook(LocalPlayer player, float yaw, float pitch) {
        if (!sentKnown) return false;
        // The look only: the server traces from its own copy of his position (serverRay).
        return Math.abs(Mth.wrapDegrees(yaw - sentYaw)) <= SAME_LOOK_DEGREES
                && Math.abs(Mth.clamp(pitch, -90f, 90f) - sentPitch) <= SAME_LOOK_DEGREES;
    }

    /** The server's 4.5-block trace for a bare use, from the last reported position along {@code yaw}/{@code pitch}:
     *  the first block it meets from any eye height the server may use, or null. */
    private static BlockHitResult serverRay(LocalPlayer player, float yaw, float pitch) {
        return serverRay(player, sentFeet(player), yaw, pitch);
    }

    /** A block click is unpaired and a bare use from {@code feet} along {@code yaw}/{@code pitch} may meet a block (it may
     *  be taken as that click's second half). */
    public static boolean mayPairFrom(LocalPlayer player, Vec3 feet, float yaw, float pitch) {
        return unpaired() && player != null && serverRay(player, feet, yaw, pitch) != null;
    }

    /** {@link #mayPairFrom(LocalPlayer, Vec3, float, float)} along the look the server last heard; true while none is known. */
    public static boolean mayPairFrom(LocalPlayer player, Vec3 feet) {
        return unpaired && (!sentKnown || mayPairFrom(player, feet, sentYaw, sentPitch));
    }

    /** Where the last movement packet (or teleport answer) put him for the server; his position when none is known. */
    public static Vec3 heardFeet(LocalPlayer player) { return sentFeet(player); }

    private static Vec3 sentFeet(LocalPlayer player) {
        return flightFeet != null ? flightFeet : sentKnown ? new Vec3(sentX, sentY, sentZ) : player.position();
    }

    /** Where the server has him for the use being sent right now, warps still in flight; null = where he last reported. */
    private static Vec3 flightFeet;

    /** Runs {@code send} with every judgment made from {@code feet}, the landing of the warps still in flight (null: the
     *  last reported spot). */
    public static void sendFrom(Vec3 feet, Runnable send) {
        flightFeet = feet;
        try {
            send.run();
        } finally {
            flightFeet = null;
        }
    }

    private static BlockHitResult serverRay(LocalPlayer player, Vec3 feet, float yaw, float pitch) {
        return serverRay(player, feet, yaw, pitch, false);
    }

    /**
     * The trace from every eye height the server may use and along every look it may compute: 1.8's
     * ({@link #look}, Math.sin) and the sine table's ({@code Vec3.directionFromRotation}, wrapped and running yaw); they
     * differ by ~1e-4 rad, which decides a ray through a block's exact corner. {@code every} false: the nearest block any
     * of them meets. True: null unless every one of them meets a block.
     */
    private static BlockHitResult serverRay(LocalPlayer player, Vec3 feet, float yaw, float pitch, boolean every) {
        Level lvl = player.level();
        if (lvl == null) return null;
        Vec3[] dirs = {look(yaw, pitch), Vec3.directionFromRotation(pitch, yaw),
                Vec3.directionFromRotation(pitch, Mth.wrapDegrees(yaw))};
        BlockHitResult best = null;
        for (double h : player.getLastSentInput().shift() ? SNEAK_EYES : STAND_EYES) {
            Vec3 eye = new Vec3(feet.x, feet.y + h, feet.z);
            for (Vec3 d : dirs) {
                BlockHitResult hit = lvl.clip(new ClipContext(eye, eye.add(d.scale(SERVER_TRACE)), ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, player));
                boolean meets = hit != null && hit.getType() == HitResult.Type.BLOCK;
                if (every && !meets) return null;
                if (meets && (best == null || hit.getLocation().distanceToSqr(eye) < best.getLocation().distanceToSqr(eye))) {
                    best = hit;
                }
            }
        }
        return best;
    }

    /**
     * When the use at the body's look could only be dropped ({@link #unpairable}): the nearest look a few hundredths of a
     * degree off that is fine; null when the look is fine or none works. For uses with no block to aim at.
     */
    public static float[] nudgeIfUnpairable(Minecraft client, LocalPlayer player, String who) {
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        if (!unpairable(client, player, null, yaw, pitch)) return null;
        for (float step : NUDGE_DEGREES) {
            for (float[] o : new float[][]{{step, 0}, {-step, 0}, {0, step}, {0, -step}}) {
                float np = Mth.clamp(pitch + o[1], -90f, 90f);
                if (!unpairable(client, player, null, yaw + o[0], np)) {
                    LOGGER.info("{}: the server's ray along {} / {} may meet a block this client's look cannot click - nudged "
                                    + "{} / {} so the use is not dropped", who, String.format(Locale.US, "%.2f",
                                    Mth.wrapDegrees(yaw)), String.format(Locale.US, "%.2f", pitch),
                            String.format(Locale.US, "%+.2f", o[0]), String.format(Locale.US, "%+.2f", o[1]));
                    return new float[]{yaw + o[0], np};
                }
            }
        }
        return null;
    }

    private static final float[] NUDGE_DEGREES = {0.05f, 0.15f, 0.4f};

    private static Vec3 sentEye(LocalPlayer player, BlockHitResult ray) {
        return sentFeet(player).add(0, player.getLastSentInput().shift() ? 1.27 : 1.62, 0);
    }

    /**
     * A block that takes a right click for itself: one vanilla opens or flips, or one with a menu (the Crafting Table, an
     * anvil). Hypixel gives such a click to the block and fires no item ability, sneaking or not.
     */
    public static boolean takesClick(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        net.minecraft.world.level.block.state.BlockState s = level.getBlockState(pos);
        return opens(s.getBlock()) || s.getMenuProvider(level, pos) != null;
    }

    /**
     * True when {@code use} is the second half of a right click on a block that takes the click ({@link #takesClick}):
     * the block click left this tick and the server's ray for the use meets a block, so the server pairs the two and
     * nothing comes of the right click but the block's own answer. Measured on Hypixel while sneaking with an Aspect of
     * the Void: no warp from a click on a chest (opened or not), a hopper or a lever. A use whose ray meets nothing is a
     * right click in the air and still fires, whatever was clicked before it. Either send tap may ask first.
     */
    public static boolean takenByBlock(LocalPlayer player, ServerboundUseItemPacket use) {
        return use == judgedUse ? useTaken
                : clickTaken && unpaired && clickTick == ActionGate.currentTick() && useRay(player, use) != null;
    }

    /** The ray the server traces a use along: the look it last heard. */
    private static BlockHitResult useRay(LocalPlayer player, ServerboundUseItemPacket p) {
        return serverRay(player, sentYaw, sentPitch);
    }

    /** A block a right click without sneaking would open or flip instead of using the item. */
    private static boolean opens(Block b) {
        return b instanceof BaseEntityBlock || b instanceof LeverBlock || b instanceof ButtonBlock || b instanceof DoorBlock
                || b instanceof TrapDoorBlock || b instanceof FenceGateBlock;
    }

    /** 1.8's look vector (Math.sin, not Mth's table): etherwarp and teleport planning cast along it. */
    public static Vec3 look(float yaw, float pitch) {
        double f2 = -Math.cos(-pitch * 0.017453292f);
        return new Vec3(Math.sin(-yaw * 0.017453292f - 3.1415927f) * f2, Math.sin(-pitch * 0.017453292f),
                Math.cos(-yaw * 0.017453292f - 3.1415927f) * f2);
    }

    private static String sentLook() {
        if (!sentKnown) return "(none yet)";
        return String.format(Locale.US, "%.2f/%.2f from (%.2f, %.2f, %.2f)%s", Mth.wrapDegrees(sentYaw), sentPitch, sentX,
                sentY, sentZ, flightFeet == null ? "" : " (in flight to " + flightFeet + ")");
    }

    private static String itemId(LocalPlayer player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (stack.isEmpty()) return "an empty hand";
        String id = ItemNbt.skyblockId(stack);
        return id != null ? id : stack.getItem().toString();
    }

    private static String blockName(LocalPlayer player, BlockPos pos) {
        return player.level().getBlockState(pos).getBlock().getName().getString();
    }

    private static String screen() {
        var s = com.killer560.hub.compat.McCompat.screen(Minecraft.getInstance());
        return s == null ? "none" : s.getClass().getSimpleName();
    }
}
