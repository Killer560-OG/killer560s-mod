package com.killer560.hub.smoothtp;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Smooth Teleport: when a teleport ability moves the player, the CAMERA glides from where it was to the landing over a
 * short time instead of snapping.
 *
 * <p><b>Purely visual.</b> Nothing here writes the player's position, sends a packet or touches rotation. The only
 * write is {@code Camera.setPosition} at the end of {@code Camera.alignWithEntity} ({@code mixin/SmoothTpCameraMixin}),
 * once per frame. The crosshair pick casts from {@code Entity.getEyePosition}, never the camera, so clicks and every
 * automation ray use the landed position from the first tick.
 *
 * <p><b>What counts as a teleport.</b> A server position packet that answers a use of a teleport item this client sent:
 * every outbound use packet holding a teleport item is queued with the item's range and the look it was sent with. The
 * server answers in order, so a position packet belongs to the oldest waiting use it fits (inside the item's range plus
 * slack, and along the look) and the uses before that one were refused. A use the server has acknowledged without
 * moving him waits only {@link #ANSWERED_MS} longer. Anything else (lag-back, correction, /warp, server tp) cancels any
 * glide and the camera is where the player is on the next frame: a correction is honored, never smoothed over.
 *
 * <p><b>Glide.</b> The way left to fly is a line of offsets from the camera's vanilla position (already at the
 * landing), so walking or falling after the landing shows at once. A landing adds its hop to the end: a fast chain is
 * one flight along the landings, never a shortcut through the walls between them. Each landing sets one steady speed
 * for all that is left: there after the set time, or after the time two landings take when they come faster than that,
 * so the camera stays within about two landings of him. First person only: a detached camera would show the model
 * ahead of itself, so the glide ends instead.
 */
public final class SmoothTeleport {

    private static final Logger LOGGER = ModLog.get("killer560smod-smoothtp");

    /** How long a sent use may wait for its position packet. Hypixel answers well inside a second; this is slack. */
    static final long PENDING_MS = 2000;
    /** How much longer once the server has acknowledged the use, which it does after moving him. */
    static final long ANSWERED_MS = 150;
    /** Blocks beyond the item's own range a landing may be (eye vs feet, standing on top of the target block). */
    static final double RANGE_SLACK = 3.0;
    /** A landing this close to where he was moved nothing worth gliding. */
    static final double MIN_GLIDE = 0.5;
    /** The landing must lie within ~60 degrees of the look the use was sent with. */
    static final double MIN_COS = 0.5;
    /** Landings closer together than this are one step of a chain when its pace is taken. */
    static final long SAME_STEP_NS = 25_000_000L;
    /** The least time a chain's glide is given: two landings at one a tick. */
    static final long MIN_CHAIN_NS = 100_000_000L;
    static final int MAX_POINTS = 16;

    enum Kind { ETHERWARP, INSTANT_TRANSMISSION, WITHER_IMPACT, OTHER }

    private static final class PendingUse {
        final int sequence;
        final Kind kind;
        final double range;
        final Vec3 look;
        long deadlineMs = System.currentTimeMillis() + PENDING_MS;

        PendingUse(int sequence, Kind kind, double range, Vec3 look) {
            this.sequence = sequence;
            this.kind = kind;
            this.range = range;
            this.look = look;
        }
    }

    private static final ArrayDeque<PendingUse> PENDING = new ArrayDeque<>();

    // ---- glide state (render thread) --------------------------------------------------------------------------
    /** Where the camera was drawn last frame, and in which level - the start of the next glide. */
    private static Vec3 lastDrawn;
    private static Level lastDrawnLevel;
    /** The way left as x, y, z offsets from the vanilla camera: where it is drawn, the landings ahead, zero. */
    private static final double[] WAY = new double[3 * MAX_POINTS];
    /** Points in {@link #WAY}; 0 when nothing glides. */
    private static int points;
    /** A landing came since the last frame: that frame takes the new speed. */
    private static boolean landed;
    /** Blocks per nanosecond; 0 until the glide's first frame. */
    private static double speed;
    private static long lastFrameNs;
    private static long lastLandingNs = System.nanoTime() - 1_000_000_000L;
    /** Time between the last two steps of landings. */
    private static long stepNs;

    private static String lastDecision = "none";

    private SmoothTeleport() {
    }

    public static void register() {
        SmoothTeleportConfig.getInstance();
    }

    // ---- outbound: a use of a teleport item -------------------------------------------------------------------

    /** From {@code SmoothTpOutboundMixin}, for every packet this client sends. Read-only. */
    public static void onPacketSent(Packet<?> packet) {
        if (!(packet instanceof ServerboundUseItemPacket) && !(packet instanceof ServerboundUseItemOnPacket)) return;
        InteractionHand hand;
        int sequence;
        Vec3 look;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        if (!SmoothTeleportConfig.getInstance().isEnabled()) {
            // Off: no look vector, no tag copy. (PENDING is emptied on the next position packet.)
            if (mc.isSameThread() && !PENDING.isEmpty()) {
                PENDING.clear();
            }
            return;
        }
        if (packet instanceof ServerboundUseItemPacket use) {
            hand = McPackets.useItemHand(use);
            sequence = McPackets.useItemSequence(use);
            // The rotation the server snaps to before using the item (handleUseItem).
            look = Vec3.directionFromRotation(McPackets.useItemXRot(use), McPackets.useItemYRot(use));
        } else if (packet instanceof ServerboundUseItemOnPacket useOn) {
            hand = McPackets.useItemOnHand(useOn);
            sequence = McPackets.useItemOnSequence(useOn);
            look = Vec3.directionFromRotation(player.getXRot(), player.getYRot());
        } else {
            return;
        }
        if (!mc.isSameThread()) return;
        ItemStack held = player.getItemInHand(hand);
        // The sneak the server knows counts too: an automation's can be ahead of the key.
        Kind kind = kindOf(held, player.isShiftKeyDown() || player.getLastSentInput().shift());
        if (kind == null) return;
        if (PENDING.size() >= 32) {
            PENDING.removeFirst();
        }
        PENDING.addLast(new PendingUse(sequence, kind, rangeOf(kind, held), look));
    }

    /** From {@code SmoothTpPositionMixin}, on the client thread: the server has handled every use up to {@code sequence}. */
    public static void onUsesAnswered(int sequence) {
        if (PENDING.isEmpty()) return;
        long last = System.currentTimeMillis() + ANSWERED_MS;
        for (PendingUse use : PENDING) {
            if (use.sequence <= sequence) {
                use.deadlineMs = Math.min(use.deadlineMs, last);
            }
        }
    }

    /** Which teleport this item does, or null for an item that does not teleport. */
    static Kind kindOf(ItemStack stack, boolean sneaking) {
        CompoundTag tag = tag(stack);
        if (tag == null) return null;
        String id = tag.getStringOr("id", "");
        boolean ether = tag.getIntOr("ethermerge", 0) == 1 || "ETHERWARP_CONDUIT".equals(id);
        if (ether && sneaking) return Kind.ETHERWARP;
        return switch (id) {
            case "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID", "ETHERWARP_CONDUIT" -> Kind.INSTANT_TRANSMISSION;
            case "HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE" -> Kind.WITHER_IMPACT;
            case "SINSEEKER_SCYTHE", "ASPECT_OF_THE_LEECH_1", "ASPECT_OF_THE_LEECH_2" -> Kind.OTHER;
            default -> null;
        };
    }

    /** Hypixel's ranges: 57 etherwarp and 8 Instant Transmission plus the item's own tuners (docs/LESSONS.md), 10 for
     *  Wither Impact; Sinseeker 4 plus tuners and Leech 3/4 are the numbers. */
    static double rangeOf(Kind kind, ItemStack stack) {
        CompoundTag tag = tag(stack);
        int tuners = tag == null ? 0 : Math.max(0, Math.min(4, tag.getIntOr("tuned_transmission", 0)));
        return switch (kind) {
            case ETHERWARP -> 57 + tuners;
            case INSTANT_TRANSMISSION -> 8 + tuners;
            case WITHER_IMPACT -> 10;
            case OTHER -> 4 + tuners;
        };
    }

    private static CompoundTag tag(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : com.killer560.hub.util.ItemNbt.view(data);
    }

    private static boolean kindEnabled(SmoothTeleportConfig cfg, Kind kind) {
        return switch (kind) {
            case ETHERWARP -> cfg.isEtherwarp();
            case INSTANT_TRANSMISSION -> cfg.isInstantTransmission();
            case WITHER_IMPACT -> cfg.isWitherImpact();
            case OTHER -> cfg.isOtherTeleports();
        };
    }

    // ---- inbound: the server moved him ------------------------------------------------------------------------

    /**
     * From {@code SmoothTpPositionMixin}, on the client thread, BEFORE vanilla applies the packet: {@code from} is
     * where the client still has him, {@code to} where the packet puts him. Decides glide or snap; moves nothing.
     */
    public static void onServerPosition(Vec3 from, Vec3 to) {
        SmoothTeleportConfig cfg = SmoothTeleportConfig.getInstance();
        if (!cfg.isEnabled()) {
            PENDING.clear();
            cut();
            return;
        }
        long now = System.currentTimeMillis();
        PENDING.removeIf(use -> now > use.deadlineMs);
        Vec3 move = to.subtract(from);
        double dist = move.length();
        PendingUse use = takeAnswered(move, dist);
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.zpew.ZeroPingEtherwarp.claims(to)) {
            // Zero Ping Etherwarp already drew him there; a glide from the old spot would jump the camera back.
            cut();
            lastDecision = "zero ping etherwarp already there";
            return;
        }
        if (use == null) {
            // Not ours: a correction, a lag-back, a warp. Honor it - no glide, and stop any glide in progress.
            lastDecision = String.format(Locale.ROOT, "snap (no waiting use fits) %.2f blocks%s", dist,
                    isGliding() ? ", glide canceled" : "");
            LOGGER.debug("[SmoothTeleport] {}", lastDecision);
            cut();
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (!kindEnabled(cfg, use.kind) || lastDrawn == null || player == null || lastDrawnLevel != player.level()) {
            cut();
        }
        if (lastDrawn == null || !isGliding() && dist < MIN_GLIDE) {
            lastDecision = String.format(Locale.ROOT, "%s %.2f blocks, not glided", use.kind, dist);
            return;
        }
        addHop(move);
        lastDecision = String.format(Locale.ROOT, "glide %s %.2f blocks over %d ms", use.kind, dist, cfg.getDurationMs());
        LOGGER.debug("[SmoothTeleport] {}", lastDecision);
    }

    /** The oldest waiting use this move answers, or null. It leaves the queue with those before it, which were refused. */
    private static PendingUse takeAnswered(Vec3 move, double dist) {
        for (PendingUse use : PENDING) {
            if (!fits(use, move, dist)) continue;
            while (PENDING.removeFirst() != use) {
                // refused
            }
            return use;
        }
        return null;
    }

    private static boolean fits(PendingUse use, Vec3 move, double dist) {
        if (!(dist <= use.range + RANGE_SLACK)) return false;
        if (dist < MIN_GLIDE) return true;
        // Etherwarp aims the EYE at the block it lands on, Instant Transmission moves the feet along the look: accept
        // either reading of the direction.
        return move.normalize().dot(use.look) >= MIN_COS || move.subtract(0, 1.62, 0).normalize().dot(use.look) >= MIN_COS;
    }

    /** The vanilla camera is about to jump by {@code move}: the way so far stays where it is, and the hop is added. */
    private static void addHop(Vec3 move) {
        if (points == 0) {
            points = 1;
            WAY[0] = WAY[1] = WAY[2] = 0;
        } else if (points == MAX_POINTS) {
            points--;
            System.arraycopy(WAY, 6, WAY, 3, 3 * (points - 1));
        }
        for (int i = 0; i < 3 * points; i += 3) {
            WAY[i] -= move.x;
            WAY[i + 1] -= move.y;
            WAY[i + 2] -= move.z;
        }
        WAY[3 * points] = WAY[3 * points + 1] = WAY[3 * points + 2] = 0;
        points++;
        landed = true;
        long now = System.nanoTime();
        if (now - lastLandingNs > SAME_STEP_NS) {
            stepNs = now - lastLandingNs;
            lastLandingNs = now;
        }
    }

    // ---- the camera (render thread, every frame) --------------------------------------------------------------

    /**
     * From {@code SmoothTpCameraMixin} at the end of {@code Camera.alignWithEntity}: where to draw from this frame,
     * given where vanilla put the camera. Returns {@code vanilla} itself when there is nothing to do.
     */
    public static Vec3 cameraPosition(Entity cameraEntity, boolean detached, Vec3 vanilla) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || cameraEntity != player) {
            cancel();
            lastDrawn = null;
            lastDrawnLevel = null;
            return vanilla;
        }
        Level level = player.level();
        Vec3 out = vanilla;
        if (isGliding()) {
            if (detached || lastDrawnLevel != level || !SmoothTeleportConfig.getInstance().isEnabled()) {
                cancel();
            } else {
                out = advance(vanilla);
            }
        }
        lastDrawn = out;
        lastDrawnLevel = level;
        return out;
    }

    /** This frame's spot: as far along the way as the time since the last frame, or {@code vanilla} on arrival. */
    private static Vec3 advance(Vec3 vanilla) {
        long now = System.nanoTime();
        if (landed) {
            landed = false;
            WAY[0] = lastDrawn.x - vanilla.x;
            WAY[1] = lastDrawn.y - vanilla.y;
            WAY[2] = lastDrawn.z - vanilla.z;
            if (speed == 0) {
                lastFrameNs = now;
            }
            double left = 0;
            for (int i = 1; i < points; i++) {
                left += hop(i);
            }
            speed = left / Math.min(SmoothTeleportConfig.getInstance().getDurationMs() * 1_000_000L,
                    Math.max(MIN_CHAIN_NS, 2 * stepNs));
        }
        double go = speed * (now - lastFrameNs);
        lastFrameNs = now;
        int next = 1;
        double length = 0;
        while (next < points && (length = hop(next)) <= go) {
            go -= length;
            next++;
        }
        if (next == points) {
            cancel();
            return vanilla;
        }
        int from = 3 * (next - 1);
        for (int i = 0; i < 3; i++) {
            WAY[i] = WAY[from + i] + (WAY[from + 3 + i] - WAY[from + i]) * go / length;
        }
        System.arraycopy(WAY, 3 * next, WAY, 3, 3 * (points - next));
        points -= next - 1;
        return new Vec3(vanilla.x + WAY[0], vanilla.y + WAY[1], vanilla.z + WAY[2]);
    }

    /** Length of the way's piece that ends at point {@code i}. */
    private static double hop(int i) {
        double x = WAY[3 * i] - WAY[3 * i - 3];
        double y = WAY[3 * i + 1] - WAY[3 * i - 2];
        double z = WAY[3 * i + 2] - WAY[3 * i - 1];
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static void cancel() {
        points = 0;
        speed = 0;
        landed = false;
    }

    /** Shows him where he is on the next frame, whatever else lands before it. */
    private static void cut() {
        cancel();
        lastDrawn = null;
    }

    /** True while the camera is drawn somewhere other than where vanilla would put it. */
    public static boolean isGliding() { return points > 0; }

    public static String lastDecision() { return lastDecision; }
}
