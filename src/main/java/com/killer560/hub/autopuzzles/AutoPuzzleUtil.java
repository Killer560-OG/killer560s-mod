package com.killer560.hub.autopuzzles;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.function.Predicate;

/**
 * Shared helpers for the Auto Puzzles ports (aim vectors, etherwarp voxel walk, item use, swaps).
 * A use-with-rotation never sends a wrapped yaw: it is {@code currentYaw + wrapDegrees(targetYaw - currentYaw)}, and the
 * rotation is set only for the duration of the use packet's prediction call.
 */
public final class AutoPuzzleUtil {

    public static final float EYE_STANDING = 1.62f;
    public static final float EYE_SNEAKING = 1.27f;

    private static long lastSwapTick = Long.MIN_VALUE;
    /** Server position packets (teleports) handled so far: a warp or Instant Transmission landed (anywhere) or was
     *  corrected once this moves past the count taken at its use. Fed by {@code PuzzlePacketMixin}. */
    private static long serverPositions;

    public static void onServerPosition() {
        serverPositions++;
    }

    static long serverPositions() {
        return serverPositions;
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autopuzzles");

    /** Logging only: when each refusal key last logged, so a refusal repeated every tick logs once per 20 ticks. */
    private static final java.util.Map<String, Long> REFUSAL_LOGGED = new java.util.HashMap<>();

    private static long logTick() {
        return com.killer560.hub.util.SessionRecorderSink.tick();
    }

    /** Whether a line for {@code key} may go out now (on its first occurrence, then at most once per 20 ticks). */
    private static boolean mayLog(String key) {
        long now = logTick();
        Long last = REFUSAL_LOGGED.get(key);
        if (last != null && now - last < 20 && now >= last) {
            return false;
        }
        if (REFUSAL_LOGGED.size() > 64) {
            REFUSAL_LOGGED.clear();
        }
        REFUSAL_LOGGED.put(key, now);
        return true;
    }

    private static String fmt3(Vec3 v) {
        return v == null ? "null" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", v.x, v.y, v.z);
    }

    private static String fmt2(double d) {
        return String.format(java.util.Locale.ROOT, "%.2f", d);
    }

    /** The held item's Skyblock id, or its vanilla item when it has none - for log lines. */
    private static String heldName(LocalPlayer player) {
        if (player == null) {
            return "null";
        }
        ItemStack held = player.getMainHandItem();
        if (held == null || held.isEmpty()) {
            return "empty";
        }
        String id = skyblockId(held);
        return id != null ? id : String.valueOf(held.getItem());
    }

    /** testkit: movement key names treated as physically held. */
    public static volatile java.util.Set<String> heldForTest;

    /** Whether he holds a movement key himself (the real keyboard, not what an auto set), for the walks that must hand over to him. */
    public static boolean userMoving(Minecraft client) {
        for (net.minecraft.client.KeyMapping m : new net.minecraft.client.KeyMapping[]{client.options.keyUp,
                client.options.keyDown, client.options.keyLeft, client.options.keyRight, client.options.keyJump}) {
            if (held(client, m)) {
                return true;
            }
        }
        return false;
    }

    /** Whether he holds this movement key himself, whatever an auto set the mapping to. */
    public static boolean held(Minecraft client, net.minecraft.client.KeyMapping m) {
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            return false; // the keys go to the screen: typing in chat is not him moving
        }
        java.util.Set<String> forced = heldForTest;
        if (forced != null) {
            return forced.contains(m.getName());
        }
        com.mojang.blaze3d.platform.InputConstants.Key key = com.mojang.blaze3d.platform.InputConstants.getKey(m.saveString());
        return key != null && key != com.mojang.blaze3d.platform.InputConstants.UNKNOWN
                && key.getType() != com.mojang.blaze3d.platform.InputConstants.Type.MOUSE
                && com.killer560.hub.compat.McInput.isNativeKeyDown(client.getWindow(), key.getValue());
    }

    private AutoPuzzleUtil() {
    }

    /** {yaw, pitch} from {@code from} to {@code to} (the reference getDirection, wrapped - only ever used as a target). */
    public static float[] direction(Vec3 from, Vec3 to) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double distXZ = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) -Math.toDegrees(Math.atan2(dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, distXZ));
        return new float[]{Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch)};
    }

    /** The reference getLook. */
    public static Vec3 look(float yaw, float pitch) {
        double f2 = -Math.cos(-pitch * 0.017453292f);
        return new Vec3(Math.sin(-yaw * 0.017453292f - 3.1415927f) * f2, Math.sin(-pitch * 0.017453292f),
                Math.cos(-yaw * 0.017453292f - 3.1415927f) * f2);
    }

    /** Right-click the held item with the given rotation on the use packet only (see class doc).
     *  Passes through {@link ActionGate}; false means nothing was sent this tick, so do not advance any state on it.
     *  @return false if the gate held this tick back, or the server must hear the look first (util/RightClick) */
    public static boolean useItemRotated(Minecraft client, LocalPlayer player, float targetYaw, float targetPitch) {
        // His right click goes out in this tick's handleKeybinds: two uses in one tick (an Ice Fill hop twice), his on our look.
        if (ActionGate.actWaitsForHisUse(client)) {
            if (mayLog("use-his")) {
                LOGGER.info("[PuzzleUtil] use held: his right click goes this tick - item={} tick={}", heldName(player), logTick());
            }
            return false;
        }
        // A right click on a block may be waiting on the server for its second half while the server's look meets a block
        // (util/RightClick): a use now would be taken as that click's end. The body turns to the use's look now (camera
        // held), nothing is sent or claimed - the caller sees the same false as a gate-denied tick - and it goes next tick.
        if (com.killer560.hub.util.RightClick.mustTurnFirst(player, targetYaw, targetPitch, "[AutoPuzzles] Use")) {
            if (mayLog("use-turnfirst")) {
                LOGGER.info("[PuzzleUtil] use held: the server must hear the look first - body turned to yaw={} pitch={}"
                        + " (from {}/{}), item={} tick={}", fmt2(targetYaw), fmt2(targetPitch), fmt2(player.getYRot()),
                        fmt2(player.getXRot()), heldName(player), logTick());
            }
            ViewFreeze.hold(player.getYRot(), player.getXRot());
            float turnYaw = player.getYRot() + Mth.wrapDegrees(targetYaw - player.getYRot());
            player.setYRot(turnYaw);
            player.setYHeadRot(turnYaw);
            player.setXRot(Mth.clamp(targetPitch, -90f, 90f));
            return false;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.PUZZLE_WORLD)) {
            if (mayLog("use-gate")) {
                LOGGER.info("[PuzzleUtil] use held: ActionGate denied this tick (another action or a teleport settle)"
                        + " - item={} tick={}", heldName(player), logTick());
            }
            return false;
        }
        float realYaw = player.getYRot();
        float realPitch = player.getXRot();
        // Held across the swap as well: this one restores the rotation in its finally, but the camera can still
        // catch the changed value for a frame, which is a flick in the middle of a solve.
        ViewFreeze.hold(realYaw, realPitch);
        float yaw = realYaw + Mth.wrapDegrees(targetYaw - realYaw);
        float pitch = Mth.clamp(targetPitch, -90f, 90f);
        player.setYRot(yaw);
        player.setXRot(pitch);
        // The rotation is left where the shot needed it, on purpose: do not restore it here. Restoring made the aim exist only
        // inside the use packet, which draws GrimAC BadPacketsJ on every shot. Left in place, the next tick's sendPosition
        // reports it the ordinary way. His body ends a shot facing the target; the CAMERA does not move (ViewFreeze).
        com.killer560.hub.util.RightClick.beforeUse(client, player, yaw, pitch, "[AutoPuzzles] Use");
        LOGGER.info("[PuzzleUtil] use sent: item={} yaw={} pitch={} (was {}/{}) from {} sneaking={} tick={}",
                heldName(player), fmt2(yaw), fmt2(pitch), fmt2(realYaw), fmt2(realPitch), fmt3(player.position()),
                player.isShiftKeyDown(), logTick());
        com.killer560.hub.zpew.ZpewSource zpew = com.killer560.hub.zpew.ZeroPingEtherwarp.sending(com.killer560.hub.zpew.ZpewSource.AUTO_PUZZLES);
        try {
            com.killer560.hub.util.HeldKeys.useItem(client, player);
        } finally {
            com.killer560.hub.zpew.ZeroPingEtherwarp.done(zpew);
        }
        return true;
    }

    /**
     * Visible camera rotation, unwrapped per this mod's rule. The real yaw and pitch move, but {@link ViewFreeze} holds the
     * view from the first rotation of a run. The hold is a lease renewed on each rotation, so a canceled puzzle cannot leave
     * him looking the wrong way.
     */
    public static void rotateCamera(LocalPlayer player, float targetYaw, float targetPitch) {
        ViewFreeze.hold(player.getYRot(), player.getXRot());
        float yaw = player.getYRot() + Mth.wrapDegrees(targetYaw - player.getYRot());
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(Mth.clamp(targetPitch, -90f, 90f));
    }

    /** "x, y, z" for log lines. */
    public static String fmt(BlockPos pos) {
        return pos == null ? "null" : pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    public static Vec3 eyePosition(LocalPlayer player, boolean forceSneak) {
        float h = player.isCrouching() || forceSneak ? EYE_SNEAKING : EYE_STANDING;
        return new Vec3(player.getX(), player.getY() + h, player.getZ());
    }

    /**
     * The reference {@code player.at(pos)}: {@code BlockPos(x, ceil(y - 1), z) == pos}, or hovering up to
     * {@link #LANDING_HOVER} over its top, since an etherwarp lands him 0.05 over the block and gravity sets him down a tick later.
     */
    public static boolean at(LocalPlayer player, BlockPos pos) {
        BlockPos floor = new BlockPos(Mth.floor(player.getX()), (int) Math.floor(Math.ceil(player.getY() - 1.0)), Mth.floor(player.getZ()));
        if (floor.equals(pos)) {
            return true;
        }
        double over = player.getY() - (pos.getY() + 1.0);
        return over >= 0.0 && over < LANDING_HOVER && Mth.floor(player.getX()) == pos.getX()
                && Mth.floor(player.getZ()) == pos.getZ();
    }

    /** How far over a block's top an etherwarp landing leaves him for its first tick (0.05), with a hair to spare. */
    static final double LANDING_HOVER = 0.08;

    /** The reference {@code isMoving}. */
    public static boolean isMoving(LocalPlayer player) {
        return player.getDeltaMovement().x != 0.0 || player.getDeltaMovement().z != 0.0 || player.input.hasForwardImpulse();
    }

    public static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = ItemNbt.view(stack); // read-only, no deep copy (fps-auto-1015)
        return tag.contains("id") ? tag.getStringOr("id", null) : null;
    }

    public static boolean loreContains(ItemStack stack, String needle) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return false;
        }
        String want = needle.toLowerCase(java.util.Locale.ROOT);
        for (Component line : lore.lines()) {
            String s = ChatFormatting.stripFormatting(line.getString());
            if (s != null && s.toLowerCase(java.util.Locale.ROOT).contains(want)) {
                return true;
            }
        }
        return false;
    }

    public static final String SHORTBOW_LORE = "Shortbow: Instantly shoots!";

    public static boolean isShortbow(ItemStack stack) {
        return loreContains(stack, SHORTBOW_LORE);
    }

    /** What {@link #holdShortbow} found. */
    public enum BowState {
        /** A shortbow is in the main hand now - shoot. */
        HELD,
        /** One is in the hotbar and the swap to it was sent (or held back to next tick) - shoot on a later tick. */
        SWAPPING,
        /** No hotbar slot holds a shortbow. */
        NONE
    }

    /**
     * Finds a shortbow in the hotbar and swaps to it, the one way Auto Ice Path, Auto Blaze and Auto Creeper Beams get a bow.
     * A shortbow is any item whose color-stripped lore has {@value #SHORTBOW_LORE} ({@link #loreContains}). The swap is a
     * plain slot change ({@link #swapTo}), so the shot belongs on a later tick.
     */
    public static BowState holdShortbow(Minecraft client, LocalPlayer player) {
        if (isShortbow(player.getMainHandItem())) {
            return BowState.HELD;
        }
        for (int i = 0; i < 9; i++) {
            if (isShortbow(player.getInventory().getItem(i))) {
                swapTo(client, player, AutoPuzzleUtil::isShortbow);
                return BowState.SWAPPING;
            }
        }
        if (mayLog("bow-none")) {
            LOGGER.info("[PuzzleUtil] no shortbow in the hotbar - held={} tick={}", heldName(player), logTick());
        }
        return BowState.NONE;
    }

    public static boolean isAotv(ItemStack stack) {
        String id = skyblockId(stack);
        return "ASPECT_OF_THE_VOID".equals(id) || "ASPECT_OF_THE_END".equals(id);
    }

    public static boolean hasTerminator(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            if ("TERMINATOR".equals(ItemNbt.baseId(player.getInventory().getItem(i)))) {
                return true;
            }
        }
        return false;
    }

    /** The reference SwapManager: hotbar swap to the first matching item, at most one swap per client tick and none behind a
     *  use, click or attack of the same tick (GrimAC PacketOrderE; {@code HotbarSelect.swapWouldFlag}).
     *  @return true if that item is now (or already was) selected; false also for a swap held back, so ask again next tick */
    public static boolean swapTo(Minecraft client, LocalPlayer player, Predicate<ItemStack> predicate) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || !predicate.test(stack)) {
                continue;
            }
            com.killer560.hub.util.HotbarSelect.claimHand();
            if (inv.getSelectedSlot() == i) {
                return true;
            }
            long tick = client.level == null ? 0 : client.level.getGameTime();
            String behind = tick == lastSwapTick ? "swap" : com.killer560.hub.util.HotbarSelect.orderConflict();
            if (behind != null) {
                if (mayLog("swap-same-tick")) {
                    LOGGER.info("[PuzzleUtil] swap held: a {} went out this tick - slot {} ({}) waits, tick={}", behind, i,
                            skyblockId(stack), logTick());
                }
                return false;
            }
            if (com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
                if (mayLog("swap-order")) {
                    LOGGER.info("[PuzzleUtil] swap held: a {} went out this server tick - slot {} waits, tick={}",
                            com.killer560.hub.util.HotbarSelect.orderConflict(), i, logTick());
                }
                return false;
            }
            lastSwapTick = tick;
            LOGGER.info("[PuzzleUtil] swap sent: slot {} -> {} (item {}) tick={}", inv.getSelectedSlot(), i,
                    skyblockId(stack) != null ? skyblockId(stack) : String.valueOf(stack.getItem()), logTick());
            com.killer560.hub.util.HotbarSelect.select(client, player, i);
            return true;
        }
        if (mayLog("swap-none")) {
            LOGGER.info("[PuzzleUtil] swap refused: no hotbar slot holds the wanted item - held={} tick={}",
                    heldName(player), logTick());
        }
        return false;
    }

    /** Auto Secret (the Autopilot too) runs, so a trip follows a puzzle's last click at once. */
    static boolean tripFollows() {
        return Activities.isRunning("autosecret");
    }

    /**
     * Right before a puzzle's last click with a trip to follow: the hand it goes from, taken now if need be (vanilla's order: slot, then
     * click). Hypixel takes the trip's first warp two ticks after a click made with an empty hand or the Dungeon Breaker, three after one made
     * with the AOTV ({@link com.killer560.hub.util.ClickGap}); the empty hand first, for only its click never makes a later warp wait for a turn
     * ({@link com.killer560.hub.util.RightClick#mustTurnFirst}). False: none of the three in the hotbar, or no swap can go this tick.
     */
    static boolean handForLastClick(Minecraft client, LocalPlayer player) {
        boolean aotv = isAotv(player.getMainHandItem());
        int slot = ItemIdentity.findEmptyHotbarSlot(player);
        if (slot < 0) {
            slot = ItemIdentity.findHotbarSlotById(player, ItemIdentity.BREAKER_ID);
        }
        if (com.killer560.hub.util.HotbarSelect.swapWouldFlag()) {
            return aotv || slot == player.getInventory().getSelectedSlot();
        }
        if (slot >= 0) {
            com.killer560.hub.util.HotbarSelect.select(client, player, slot);
            return true;
        }
        return aotv || swapTo(client, player, AutoPuzzleUtil::isAotv);
    }

    /** Ticks a last click left on is given for its answer before the puzzle is gone back to (3 to 6 on Hypixel at a 100 ms round trip). */
    static int answerWindow() {
        return 10 + (Math.max(0, com.killer560.hub.util.PingTracker.automationMs()) + 49) / 50;
    }

    // ------------------------------------------------------------------ arrows (the reference VecUtils)

    /** Where Hypixel spawns every arrow of a shortbow, side arrows too: the middle of the eye, 0.1 down (standing or sneaking). */
    public static Vec3 arrowOrigin(Vec3 eye) {
        return eye.add(0, -0.1, 0);
    }

    /** Where a drawn bow's arrow, a pearl and other thrown items start: beside the eye, on the right hand. */
    public static Vec3 handOrigin(Vec3 eye, float yaw) {
        double r = Math.toRadians(yaw);
        return new Vec3(eye.x - Math.cos(r) * 0.16, eye.y - 0.1, eye.z - Math.sin(r) * 0.16);
    }

    /** A shortbow's look from the eye {@code from} onto {@code to}: yaw from the XZ angle, pitch by binary search on a 3.0
     *  speed / 0.99 drag / 0.05 gravity arrow simulation. @return {yaw, pitch} (yaw NOT wrapped - raw atan2 - 90) */
    public static float[] arrowDirection(Vec3 from, Vec3 to) {
        float yaw = (float) Math.toDegrees(Math.atan2(to.z - from.z, to.x - from.x)) - 90.0f;
        Vec3 origin = arrowOrigin(from);
        double dist = (to.x - origin.x) * (to.x - origin.x) + (to.z - origin.z) * (to.z - origin.z);
        float minPitch = -90.0f;
        float maxPitch = 90.0f;
        for (int i = 0; i < 20; i++) {
            float mid = (minPitch + maxPitch) / 2f;
            if (simulateHitY(origin, yaw, mid, dist) > to.y) {
                minPitch = mid;
            } else {
                maxPitch = mid;
            }
        }
        return new float[]{yaw, (minPitch + maxPitch) / 2f};
    }

    private static double simulateHitY(Vec3 origin, float yaw, float pitch, double dist) {
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double px = origin.x;
        double py = origin.y;
        double pz = origin.z;
        double mx = -Math.sin(yawRad) * Math.cos(pitchRad) * 3.0;
        double my = -Math.sin(pitchRad) * 3.0;
        double mz = Math.cos(yawRad) * Math.cos(pitchRad) * 3.0;
        for (int tick = 0; tick <= 100; tick++) {
            px += mx;
            py += my;
            pz += mz;
            double currDist = (px - origin.x) * (px - origin.x) + (pz - origin.z) * (pz - origin.z);
            if (currDist >= dist) {
                return py;
            }
            mx *= 0.99;
            my = my * 0.99 - 0.05;
            mz *= 0.99;
        }
        return py;
    }

    /** The reference isPathClear: vanilla collider clip from {@code from} to {@code target} misses. */
    public static boolean isPathClear(Level level, LocalPlayer player, Vec3 from, Vec3 target) {
        BlockHitResult result = level.clip(new ClipContext(from, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return result.getType() == HitResult.Type.MISS;
    }

    /**
     * Whether a block on the way surely ends an arrow's flight. Bars and chests do not count: Hypixel sends a lone bar as
     * a full cross and still lets arrows past its post, and the chest on a Blaze room's pole climbs as each blaze dies.
     */
    static boolean surelyStops(Level level, LocalPlayer player, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player) {
            @Override
            public VoxelShape getBlockShape(BlockState state, BlockGetter world, BlockPos pos) {
                return state.getBlock() instanceof IronBarsBlock || state.getBlock() instanceof ChestBlock ? Shapes.empty()
                        : super.getBlockShape(state, world, pos);
            }
        }).getType() != HitResult.Type.MISS;
    }

    // ------------------------------------------------------------------ etherwarp (the reference TeleportUtils)

    /** @return {yaw, pitch} to etherwarp onto {@code to} from {@code from}, or null if no visible face point. */
    public static float[] etherwarpDirection(Level level, Vec3 from, BlockPos to, double dist) {
        if (from.distanceToSqr(to.getX(), to.getY(), to.getZ()) > (dist + 2) * (dist + 2)) {
            return null;
        }
        Vec3 visible = visiblePoint(level, from, to);
        return visible == null ? null : direction(from, visible);
    }

    /**
     * The aim for an etherwarp that will actually land on {@code to}, for {@link AutoReposition}. {@link #etherwarpDirection}
     * aims at the top-center point, which the voxel walk files under the air above; this aims inside the face and checks the
     * real hop, so it is tried first, with the reference answer as the fallback.
     */
    public static float[] etherwarpAim(Level level, LocalPlayer player, BlockPos to) {
        Vec3 eye = eyePosition(player, true);
        com.killer560.hub.livemap.autoclear.TeleportUtils.Rotation r =
                com.killer560.hub.livemap.autoclear.TeleportUtils.getEtherwarpDirection(eye, to, 57.0);
        return r != null ? new float[]{r.yaw(), r.pitch()} : etherwarpDirection(level, eye, to, 61.0);
    }

    private static final double[][] VISIBLE_OFFSETS = {
            {0.5, 1.0, 0.5}, {0.0, 0.5, 0.5}, {1.0, 0.5, 0.5}, {0.5, 0.5, 0.0}, {0.5, 0.5, 1.0}, {0.5, 0.0, 0.5},
            {0.0, 0.001, 0.001}, {0.0, 0.001, 0.999}, {0.0, 0.999, 0.001}, {0.0, 0.999, 0.999},
            {1.0, 0.001, 0.001}, {1.0, 0.001, 0.999}, {1.0, 0.999, 0.001}, {1.0, 0.999, 0.999},
            {0.001, 0.001, 0.0}, {0.001, 0.999, 0.0}, {0.999, 0.001, 0.0}, {0.999, 0.999, 0.0},
            {0.001, 0.001, 1.0}, {0.001, 0.999, 1.0}, {0.999, 0.001, 1.0}, {0.999, 0.999, 1.0},
            {0.001, 0.0, 0.001}, {0.001, 0.0, 0.999}, {0.999, 0.0, 0.001}, {0.999, 0.0, 0.999},
            {0.001, 1.0, 0.001}, {0.001, 1.0, 0.999}, {0.999, 1.0, 0.001}, {0.999, 1.0, 0.999},
    };

    /** The reference getVisiblePoint with the default etherwarp rayCast. */
    public static Vec3 visiblePoint(Level level, Vec3 from, BlockPos to) {
        for (double[] o : VISIBLE_OFFSETS) {
            Vec3 target = new Vec3(to.getX() + o[0], to.getY() + o[1], to.getZ() + o[2]);
            BlockPos hit = traverseEtherwarp(level, from, target);
            if (to.equals(hit)) {
                return target;
            }
        }
        return null;
    }

    /** The reference traverseVoxels(etherwarp = true): the first non-passable block along the segment (only its
     *  position is used by getVisiblePoint), or null. */
    public static BlockPos traverseEtherwarp(Level level, Vec3 start, Vec3 end) {
        double x0 = start.x, y0 = start.y, z0 = start.z;
        double x = Math.floor(x0), y = Math.floor(y0), z = Math.floor(z0);
        double endX = Math.floor(end.x), endY = Math.floor(end.y), endZ = Math.floor(end.z);
        double dirX = end.x - x0, dirY = end.y - y0, dirZ = end.z - z0;
        int stepX = (int) Math.signum(dirX), stepY = (int) Math.signum(dirY), stepZ = (int) Math.signum(dirZ);
        double invDirX = dirX != 0.0 ? 1.0 / dirX : Double.MAX_VALUE;
        double invDirY = dirY != 0.0 ? 1.0 / dirY : Double.MAX_VALUE;
        double invDirZ = dirZ != 0.0 ? 1.0 / dirZ : Double.MAX_VALUE;
        double tDeltaX = Math.abs(invDirX * stepX);
        double tDeltaY = Math.abs(invDirY * stepY);
        double tDeltaZ = Math.abs(invDirZ * stepZ);
        double tMaxX = Math.abs((x + Math.max(stepX, 0) - x0) * invDirX);
        double tMaxY = Math.abs((y + Math.max(stepY, 0) - y0) * invDirY);
        double tMaxZ = Math.abs((z + Math.max(stepZ, 0) - z0) * invDirZ);
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 1000; i++) {
            mut.set(x, y, z);
            BlockState state = level.getBlockState(mut);
            if (com.killer560.hub.livemap.autoclear.TeleportUtils.stopsRay(state)) {
                return mut.immutable();
            }
            if (x == endX && y == endY && z == endZ) {
                return null;
            }
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                tMaxZ += tDeltaZ;
                z += stepZ;
            }
        }
        return null;
    }

    /** The one etherwarp pass-through table, {@link com.killer560.hub.livemap.autoclear.TeleportUtils#flagsOf}. */
    public static boolean isPassable(BlockState state) {
        return (com.killer560.hub.livemap.autoclear.TeleportUtils.flagsOf(state)
                & com.killer560.hub.livemap.autoclear.TeleportUtils.PASSABLE) != 0;
    }

    // ---- Interactive Map pathing

    /**
     * Starts an Interactive-Map-powered walk to {@code target} through {@code livemap.autoclear.ClearExecutor.etherPath}.
     * Declines when Interactive Map is off, since its own tick handler would cancel the path.
     * {@code onArrive} runs once the walk is server-confirmed complete.
     * @return true once a walk is queued (or he was already there); false if nothing started this tick, so try again later
     */
    public static boolean pathIfMapOn(BlockPos target, Runnable onArrive) {
        return pathIfMapOn(target, onArrive, false);
    }

    /** {@link #pathIfMapOn}; {@code exact} asks for that block rather than a landing near it
     *  ({@code ClearExecutor.etherPathExact}). */
    public static boolean pathIfMapOn(BlockPos target, Runnable onArrive, boolean exact) {
        return pathIfMapOn(target, onArrive, exact, false);
    }

    /** {@link #pathIfMapOn}; {@code arrive}: that block, over on its confirmed landing, the AOTV kept in hand ({@code ClearExecutor.etherPathArrive}). */
    static boolean pathIfMapOn(BlockPos target, Runnable onArrive, boolean exact, boolean arrive) {
        // The one place the section-wide walking toggle is enforced. Every auto-puzzle walk comes through here,
        // so there is exactly one check rather than one per puzzle - and no way to add a new walk that forgets it.
        if (!AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()) {
            if (mayLog("path-off")) {
                LOGGER.info("[PuzzleUtil] map walk refused: Auto Puzzle pathing is off - target {} tick={}", fmt(target),
                        logTick());
            }
            return false;
        }
        if (!com.killer560.hub.livemap.LiveMapConfig.getInstance().isInteractiveMapEnabled()) {
            if (mayLog("path-map-off")) {
                LOGGER.info("[PuzzleUtil] map walk refused: Interactive Map is off - target {} tick={}", fmt(target),
                        logTick());
            }
            return false;
        }
        if (Activities.isRunning("mapwarps")) {
            if (mayLog("path-busy")) {
                LOGGER.info("[PuzzleUtil] map walk held: the Interactive Map is already moving him - target {} tick={}",
                        fmt(target), logTick());
            }
            return false;
        }
        LOGGER.info("[PuzzleUtil] map walk queued: target {} exact={} from {} tick={}", fmt(target), exact,
                Minecraft.getInstance().player == null ? "null" : fmt3(Minecraft.getInstance().player.position()),
                logTick());
        PuzzleHooks.note.accept(PuzzleHooks.GENERIC);
        if (arrive) {
            com.killer560.hub.livemap.autoclear.ClearExecutor.etherPathArrive(target, onArrive);
        } else if (exact) {
            com.killer560.hub.livemap.autoclear.ClearExecutor.etherPathExact(target, onArrive);
        } else {
            com.killer560.hub.livemap.autoclear.ClearExecutor.etherPath(target, onArrive);
        }
        mapTripOurs = true;
        return true;
    }

    /** {@code ClearExecutor.planAheadFirst}, so the walk soon asked for starts without a search. False: pathing or the map is off. */
    static boolean planFirstIfMapOn(java.util.List<BlockPos> goals, java.util.function.Consumer<BlockPos> chosen) {
        if (!AutoPuzzlesConfig.getInstance().isAutoPuzzlePathingEnabled()
                || !com.killer560.hub.livemap.LiveMapConfig.getInstance().isInteractiveMapEnabled()) {
            return false;
        }
        com.killer560.hub.livemap.autoclear.ClearExecutor.planAheadFirst(goals, chosen);
        return true;
    }

    /** True from a puzzle auto's own Interactive Map trip ({@link #pathIfMapOn}) until it is over. */
    private static boolean mapTripOurs = false;
    /** An Interactive Map trip (anyone's) was running at the last {@link #turnTick}. */
    private static boolean mapFlying = false;

    // ---- chest secrets

    /**
     * The farthest a puzzle click is sent from, squared, to the block's box: {@code TurnFirst.CLICK_REACH}, the limit the
     * click's own turn uses. An auto that counted a block at the server's full 4.5 as in reach never moved closer and never clicked.
     */
    public static final double BLOCK_REACH_SQ =
            com.killer560.hub.util.TurnFirst.CLICK_REACH * com.killer560.hub.util.TurnFirst.CLICK_REACH;

    /**
     * Nearest CHEST/TRAPPED_CHEST within {@code rangeSq} of the player's eyes, or null. Self-contained, for autos that
     * aura a chest of their own even with Secret Aura off.
     */
    public static BlockPos nearestChest(Minecraft client, LocalPlayer player, double rangeSq) {
        Vec3 eye = player.getEyePosition();
        double range = Math.sqrt(rangeSq);
        BlockPos min = BlockPos.containing(eye.x - range, eye.y - range, eye.z - range);
        BlockPos max = BlockPos.containing(eye.x + range, eye.y + range, eye.z + range);
        BlockPos best = null;
        double bestDistSq = rangeSq;
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            Block block = client.level.getBlockState(pos).getBlock();
            if (block != net.minecraft.world.level.block.Blocks.CHEST
                    && block != net.minecraft.world.level.block.Blocks.TRAPPED_CHEST) {
                continue;
            }
            // To the BOX, not the center. The center reads up to half a block further, so a chest picked by
            // center distance can sit outside the 4.5 the server actually enforces - and then every click at
            // it is refused, or flagged. Same measure BlockHits uses everywhere else.
            double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = pos.immutable();
            }
        }
        return best;
    }

    /**
     * Every CHEST / TRAPPED_CHEST inside a room-relative box, as world positions. The corners go through
     * {@link com.killer560.hub.puzzlesolvers.PuzzleCoords} (sim shift and room rotation), and each chunk section's palette is
     * asked first ({@code maybeHas}). Null, "not known yet", when any chunk under the box is not loaded, since a missing
     * chunk reads as air.
     */
    public static java.util.List<BlockPos> chestsInRoom(Level level, int[] clayAndRotation, int relMinX, int relMinY,
                                                        int relMinZ, int relMaxX, int relMaxY, int relMaxZ) {
        BlockPos a = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(relMinX, relMinY, relMinZ, clayAndRotation);
        BlockPos b = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(relMaxX, relMaxY, relMaxZ, clayAndRotation);
        int minX = Math.min(a.getX(), b.getX());
        int maxX = Math.max(a.getX(), b.getX());
        int minY = Math.min(a.getY(), b.getY());
        int maxY = Math.max(a.getY(), b.getY());
        int minZ = Math.min(a.getZ(), b.getZ());
        int maxZ = Math.max(a.getZ(), b.getZ());
        if (!com.killer560.hub.util.ClientChunks.allLoaded(level, minX, minZ, maxX, maxZ)) {
            if (mayLog("chests-unloaded")) {
                LOGGER.info("[PuzzleUtil] chest scan not answered: a chunk under {},{}..{},{} is not loaded yet tick={}",
                        minX, minZ, maxX, maxZ, logTick());
            }
            return null;
        }
        java.util.List<BlockPos> found = new java.util.ArrayList<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunk(cx, cz);
                int x0 = Math.max(minX, cx << 4);
                int x1 = Math.min(maxX, (cx << 4) + 15);
                int z0 = Math.max(minZ, cz << 4);
                int z1 = Math.min(maxZ, (cz << 4) + 15);
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    int sectionMinY = chunk.getSectionYFromSectionIndex(i) << 4;
                    int sectionMaxY = sectionMinY + 15;
                    if (sectionMaxY < minY || sectionMinY > maxY) {
                        continue;
                    }
                    var section = sections[i];
                    if (section == null || section.hasOnlyAir() || !section.maybeHas(state ->
                            state.is(net.minecraft.world.level.block.Blocks.CHEST)
                                    || state.is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST))) {
                        continue;
                    }
                    int y0 = Math.max(minY, sectionMinY);
                    int y1 = Math.min(maxY, sectionMaxY);
                    for (int x = x0; x <= x1; x++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int y = y0; y <= y1; y++) {
                                Block block = section.getBlockState(x & 15, y & 15, z & 15).getBlock();
                                if (block == net.minecraft.world.level.block.Blocks.CHEST
                                        || block == net.minecraft.world.level.block.Blocks.TRAPPED_CHEST) {
                                    found.add(new BlockPos(x, y, z));
                                }
                            }
                        }
                    }
                }
            }
        }
        return found;
    }

    // ------------------------------------------------------------------ standing spots in reach of a block

    /**
     * Standable blocks (solid, two clear above, etherwarpable, inside the live map's room) from which both the standing and
     * sneaking eye reach every target's box within {@code reach}; {@code needSight} also needs the standing eye to see each
     * center. Nearest to {@code prefer} first.
     */
    public static java.util.List<BlockPos> reachSpots(Minecraft client, java.util.List<BlockPos> targets, double reach,
                                                     boolean needSight, Vec3 prefer) {
        return reachSpots(client, targets, reach, needSight, prefer, false);
    }

    /** {@link #reachSpots}; {@code standingOnly}: only the standing eye has to reach (Secret Aura clicks standing). */
    public static java.util.List<BlockPos> reachSpots(Minecraft client, java.util.List<BlockPos> targets, double reach,
                                                     boolean needSight, Vec3 prefer, boolean standingOnly) {
        java.util.List<BlockPos> out = new java.util.ArrayList<>();
        if (client.level == null || client.player == null || targets.isEmpty()) {
            return out;
        }
        int idx = com.killer560.hub.dungeon.DungeonModel.currentRoomIndex();
        int[] bounds = idx < 0 ? null : com.killer560.hub.dungeon.DungeonModel.roomWorldBounds(idx);
        BlockPos a = targets.get(0);
        int minX = a.getX();
        int maxX = a.getX();
        int minY = a.getY();
        int maxY = a.getY();
        int minZ = a.getZ();
        int maxZ = a.getZ();
        for (BlockPos t : targets) {
            minX = Math.min(minX, t.getX());
            maxX = Math.max(maxX, t.getX());
            minY = Math.min(minY, t.getY());
            maxY = Math.max(maxY, t.getY());
            minZ = Math.min(minZ, t.getZ());
            maxZ = Math.max(maxZ, t.getZ());
        }
        int r = (int) Math.ceil(reach) + 1;
        double reachSq = reach * reach;
        for (int x = minX - r; x <= maxX + r; x++) {
            for (int z = minZ - r; z <= maxZ + r; z++) {
                if (bounds != null && (x < bounds[0] || x > bounds[2] || z < bounds[1] || z > bounds[3])) {
                    continue;
                }
                for (int y = minY - r - 2; y <= maxY + r - 1; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (targets.contains(pos) || isPassable(client.level.getBlockState(pos))
                            || !client.level.getBlockState(pos.above()).isAir()
                            || !client.level.getBlockState(pos.above(2)).isAir()) {
                        continue;
                    }
                    Vec3 stand = new Vec3(x + 0.5, y + 1, z + 0.5);
                    Vec3 eyeUp = stand.add(0, EYE_STANDING, 0);
                    Vec3 eyeDown = stand.add(0, EYE_SNEAKING, 0);
                    boolean ok = true;
                    for (BlockPos t : targets) {
                        if (com.killer560.hub.util.BlockHits.boxDistanceSq(eyeUp, t) > reachSq
                                || (!standingOnly && com.killer560.hub.util.BlockHits.boxDistanceSq(eyeDown, t) > reachSq)
                                || (needSight && !sees(client, eyeUp, t))) {
                            ok = false;
                            break;
                        }
                    }
                    if (ok && com.killer560.hub.livemap.autoclear.EtherwarpPathfinder.isEtherwarpable(pos)) {
                        out.add(pos);
                    }
                }
            }
        }
        Vec3 p = prefer == null ? client.player.position() : prefer;
        out.sort(java.util.Comparator.comparingDouble((BlockPos b) -> Vec3.atCenterOf(b).distanceToSqr(p)));
        return out;
    }

    /**
     * A first etherwarp for when none of {@code goals} can be aimed at from here: the standable block (within 10 of a goal)
     * he can warp onto and from whose sneaking eye a goal can be warped onto, or null. A covered alcove has no line in.
     */
    public static BlockPos hopToward(Minecraft client, LocalPlayer player, java.util.List<BlockPos> goals) {
        if (client.level == null) {
            return null;
        }
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        int tried = 0;
        for (BlockPos goal : goals) {
            if (++tried > 6) {
                break;
            }
            for (int dx = -10; dx <= 10; dx++) {
                for (int dz = -10; dz <= 10; dz++) {
                    for (int dy = -4; dy <= 6; dy++) {
                        BlockPos b = goal.offset(dx, dy, dz);
                        if (isPassable(client.level.getBlockState(b)) || !client.level.getBlockState(b.above()).isAir()
                                || !client.level.getBlockState(b.above(2)).isAir()) {
                            continue;
                        }
                        double d = b.distSqr(goal);
                        if (d >= bestD || !com.killer560.hub.livemap.autoclear.TeleportUtils.underCover(b)) {
                            continue;
                        }
                        Vec3 eyeThere = new Vec3(b.getX() + 0.5, b.getY() + 1 + EYE_SNEAKING, b.getZ() + 0.5);
                        if (com.killer560.hub.livemap.autoclear.TeleportUtils.getEtherwarpDirection(eyeThere, goal, 57.0)
                                == null || etherwarpAim(client.level, player, b) == null) {
                            continue;
                        }
                        best = b;
                        bestD = d;
                    }
                }
            }
            if (best != null) {
                return best;
            }
        }
        return best;
    }

    /** Whether a ray from {@code eye} to the center of {@code target} meets nothing before it. */
    public static boolean sees(Minecraft client, Vec3 eye, BlockPos target) {
        Vec3 centre = Vec3.atCenterOf(target);
        HitResult hit = client.level.clip(new ClipContext(eye, centre, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                client.player));
        return hit.getType() == HitResult.Type.MISS
                || (hit instanceof BlockHitResult b && b.getBlockPos().equals(target));
    }

    /** testkit (a Grim session, no room): an automation's chest click on {@code pos} as an aura sends it, armed as while one runs. */
    static boolean chestClickForTest(net.minecraft.core.BlockPos pos) {
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        int before = com.killer560.hub.util.ChestWindows.count();
        if (!gateWorldClick(client, pos)
                || !interactBlock(client, pos)) {
            return false;
        }
        com.killer560.hub.util.ChestWindows.armForTest(before);
        return true;
    }

    /** Claims this client tick's single automated interaction for the puzzle autos. Every {@link #interactBlock} caller passes
     *  this first, as its last check before touching its own attempt state, so a denied tick costs nothing: it is not inside
     *  {@code interactBlock} because that returns false for "no shape", a permanent failure.
     *  @return true at most once per client tick, mod-wide */
    public static boolean gateWorldClick() {
        return gateWorldClick(ActionGate.Actor.PUZZLE_WORLD);
    }

    private static boolean gateWorldClick(ActionGate.Actor actor) {
        // His right click goes out in this tick's handleKeybinds, after us: two block clicks in one tick (GrimAC MultiPlace).
        if (ActionGate.actWaitsForHisUse(Minecraft.getInstance())) {
            return false;
        }
        if (!ActionGate.tryAct(actor)) {
            if (mayLog("click-gate")) {
                LOGGER.info("[PuzzleUtil] click held: ActionGate denied this tick (another action or a teleport settle)"
                        + " tick={}", logTick());
            }
            return false;
        }
        // Every puzzle click claims this gate, so the click-only autos (Quiz, Three Weirdos) read as working too, though they
        // never move him.
        PuzzleHooks.note.accept(PuzzleHooks.GENERIC);
        return true;
    }

    /** The body turn for a puzzle click the reported look does not reach (util/TurnFirst); the camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst(() -> { },
            FreeCam::anyEngaged);

    /** Every puzzle tick, FIRST, whatever the gates: holds a turned body for its click and gives it back after. */
    static void turnTick(Minecraft client) {
        TURN.tick(client.player);
        boolean flying = Activities.isRunning("mapwarps");
        if (mapFlying && !flying) {
            ActionGate.mapTripEnded(); // Auto Secret's and his own trips too: the settle held the first click 6 ticks
        }
        mapFlying = flying;
        if (mapTripOurs) {
            // A trip asked of the Interactive Map lands him where the auto wanted him, so the gate's 6-tick teleport settle must not
            // hold the auto's next shot or warp. Renewed every tick of the trip and once on its last.
            com.killer560.hub.util.ActionGate.expectSelfTeleport(ActionGate.Actor.PUZZLE_WORLD, ActionGate.TELEPORT_SETTLE_TICKS);
            if (!Activities.isRunning("mapwarps")) {
                mapTripOurs = false;
            }
        }
    }

    /**
     * {@link #gateWorldClick()} for a click on {@code pos}: false also when the reported look does not reach it, in which
     * case the body was turned to it this tick and the click goes later. A block use the reported look misses draws GrimAC RotationPlace.
     */
    public static boolean gateWorldClick(Minecraft client, BlockPos pos) {
        return gateWorldClick(client, pos, ActionGate.Actor.PUZZLE_WORLD);
    }

    /**
     * The actor for a click whose target its auto reads again every tick: a landing leaves nothing stale, so where the gate's teleport
     * settle would hold PUZZLE_WORLD it goes as QUIZ_PRESS, which waits only the one quiet tick after the server moved him (a click
     * beside the accept is lost or draws RotationPlace). Any other tick stays PUZZLE_WORLD: a change of actor can cost a tick's yield.
     */
    static ActionGate.Actor freshClick() {
        return ActionGate.teleportSettles(ActionGate.Actor.PUZZLE_WORLD) ? ActionGate.Actor.QUIZ_PRESS : ActionGate.Actor.PUZZLE_WORLD;
    }

    /** As above for an actor of its own (Auto Quiz's {@code QUIZ_PRESS}, {@link #freshClick}). */
    public static boolean gateWorldClick(Minecraft client, BlockPos pos, ActionGate.Actor actor) {
        if (!gateWorldClick(actor)) {
            return false;
        }
        if (pos == null) {
            return true; // nothing to aim at; the caller's own null handling decides
        }
        BlockHitResult aim = clickAim(client, pos, client.player.getEyePosition());
        if (aim == null) {
            return true;
        }
        if (!TURN.readyBlock(client.player, client.level, pos, aim.getLocation(),
                client.player.getEyePosition().distanceTo(aim.getLocation()) + 1.0)) {
            if (mayLog("click-turn " + pos.asLong())) {
                LOGGER.info("[PuzzleUtil] click held: the reported look does not reach {} - body turned, click next tick:"
                                + " eye={} aimPoint={} boxDist={} reach={} tick={}", fmt(pos),
                        fmt3(client.player.getEyePosition()), fmt3(aim.getLocation()),
                        fmt2(Math.sqrt(com.killer560.hub.util.BlockHits.boxDistanceSq(client.player.getEyePosition(), pos))),
                        fmt2(Math.sqrt(BLOCK_REACH_SQ)), logTick());
            }
            return false;
        }
        // The server judges the click by the look it last heard, so a body turned earlier this tick would click before the
        // movement packet that reports it. Held back a tick: the turn is heard in this tick's packet and the click goes the next.
        boolean heard = heardLookMeets(client.player, client.player.getEyePosition(), pos);
        if (!heard) {
            com.killer560.hub.util.RightClick.askForLook();
        }
        if (!heard && mayLog("click-heard " + pos.asLong())) {
            float[] h = com.killer560.hub.util.RightClick.heardLook();
            LOGGER.info("[PuzzleUtil] click held: the look the server last heard ({}) misses {} - waits a tick for the"
                            + " turn's movement packet: body={}/{} tick={}",
                    h == null ? "none sent" : fmt2(h[0]) + "/" + fmt2(h[1]), fmt(pos), fmt2(client.player.getYRot()),
                    fmt2(client.player.getXRot()), logTick());
        }
        return heard;
    }

    /**
     * Whether the look the server last heard in a movement packet ({@code util/RightClick.heardLook}) meets {@code pos}'s shape
     * from {@code eye}, within the distance to its surface and a block. A block click is judged against that look.
     */
    public static boolean heardLookMeets(LocalPlayer player, Vec3 eye, BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || pos == null || player == null) {
            return true;
        }
        BlockHitResult aim = com.killer560.hub.util.BlockHits.surface(client.level, pos, eye);
        if (aim == null) {
            return true;
        }
        Vec3 end = eye.add(heardLook(player).scale(eye.distanceTo(aim.getLocation()) + 1.0));
        VoxelShape shape = client.level.getBlockState(pos).getShape(client.level, pos);
        return shape.isEmpty() ? new net.minecraft.world.phys.AABB(pos).clip(eye, end).isPresent()
                : shape.clip(eye, end, pos) != null;
    }

    /** The heard look as a unit vector ({@link #heardLookMeets}). */
    static Vec3 heardLook(LocalPlayer player) {
        float[] heard = com.killer560.hub.util.RightClick.heardLook();
        if (heard == null) {
            return com.killer560.hub.util.TurnFirst.look(player);
        }
        float yaw = heard[0] * Mth.DEG_TO_RAD;
        float pitch = heard[1] * Mth.DEG_TO_RAD;
        float cp = Mth.cos(pitch);
        return new Vec3(-Mth.sin(yaw) * cp, -Mth.sin(pitch), Mth.cos(yaw) * cp);
    }

    /**
     * Whether the look the server was last told (the body's, never the camera's) meets {@code pos} within reach from where he
     * stands, so {@link #gateWorldClick(Minecraft, BlockPos)} lets the click through. Same test as {@code TurnFirst.readyBlock}.
     */
    public static boolean aimedAt(LocalPlayer player, BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || pos == null) {
            return true;
        }
        Vec3 eye = settledEye(player);
        BlockHitResult aim = com.killer560.hub.util.BlockHits.surface(client.level, pos, eye);
        if (aim == null) {
            return true; // nothing to aim at; the click's own null handling decides
        }
        double reach = eye.distanceTo(aim.getLocation()) + 1.0;
        VoxelShape shape = client.level.getBlockState(pos).getShape(client.level, pos);
        Vec3 end = eye.add(com.killer560.hub.util.TurnFirst.look(player).scale(reach));
        return shape.isEmpty() ? new net.minecraft.world.phys.AABB(pos).clip(eye, end).isPresent()
                : shape.clip(eye, end, pos) != null;
    }

    /** The point a click on {@code pos} is aimed at, so a turn made ahead is the one the click's own check accepts. */
    private static BlockHitResult clickAim(Minecraft client, BlockPos pos, Vec3 eye) {
        BlockHitResult aim = com.killer560.hub.util.BlockHits.surface(client.level, pos, eye);
        // A spot can be in reach of the block and not of the face toward its middle: aimed there the click is held for good.
        return aim != null && eye.distanceTo(aim.getLocation()) > com.killer560.hub.util.TurnFirst.CLICK_REACH
                ? com.killer560.hub.util.BlockHits.best(client.level, pos, eye) : aim;
    }

    /**
     * Turns the BODY onto {@code pos} from his standing eye, under {@code camera} (engaged if none is held), so the next
     * movement packet reports the look and the click can go the very next tick. Nothing is sent; no-op when already looking at it.
     * @return true when the body was turned
     */
    static boolean aimBodyAt(LocalPlayer player, BlockPos pos, FreeCam camera) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || pos == null || aimedAt(player, pos)) {
            return false;
        }
        Vec3 eye = settledEye(player);
        BlockHitResult aim = clickAim(client, pos, eye);
        if (aim == null) {
            return false;
        }
        if (!FreeCam.anyEngaged()) {
            // Under another puzzle camera already (Water Board's chest under Auto Water's), that one keeps the view and
            // hands the body back; a second engaged here would let go of it on its own release and jump the view.
            camera.engage(player);
        }
        float[] dir = direction(eye, aim.getLocation());
        if (mayLog("aim " + pos.asLong())) {
            LOGGER.info("[PuzzleUtil] body turned onto {} ahead of its click: yaw={} pitch={} (was {}/{}) eye={} tick={}",
                    fmt(pos), fmt2(dir[0]), fmt2(dir[1]), fmt2(player.getYRot()), fmt2(player.getXRot()), fmt3(eye),
                    logTick());
        }
        rotateCamera(player, dir[0], dir[1]);
        com.killer560.hub.util.HandDigAim.modAims();
        return true;
    }

    /**
     * {@link #aimBodyAt(LocalPlayer, BlockPos, FreeCam)} for an entity's box (a Three Weirdos NPC): the body turns onto the
     * point of the box nearest the line to its center, so the reported look meets it (else GrimAC Hitboxes).
     * @return true when the body was turned
     */
    static boolean aimBodyAt(LocalPlayer player, net.minecraft.world.phys.AABB box, FreeCam camera) {
        return player != null && aimBodyAt(player, box, camera, settledEye(player));
    }

    /** The same from {@code eye}, where he will be when the act goes. */
    static boolean aimBodyAt(LocalPlayer player, net.minecraft.world.phys.AABB box, FreeCam camera, Vec3 eye) {
        if (box == null) {
            return false;
        }
        if (box.contains(eye)) {
            return false;
        }
        Vec3 aim = box.clip(eye, box.getCenter()).orElse(box.getCenter());
        double reach = eye.distanceTo(aim) + 1.0;
        if (box.clip(eye, eye.add(com.killer560.hub.util.TurnFirst.look(player).scale(reach))).isPresent()) {
            return false; // the reported look meets it already
        }
        if (!FreeCam.anyEngaged()) {
            camera.engage(player);
        }
        float[] dir = direction(eye, box.getCenter());
        if (mayLog("aim-box")) {
            LOGGER.info("[PuzzleUtil] body turned onto an entity box at {} ahead of its interact: yaw={} pitch={}"
                            + " (was {}/{}) tick={}", fmt3(box.getCenter()), fmt2(dir[0]), fmt2(dir[1]),
                    fmt2(player.getYRot()), fmt2(player.getXRot()), logTick());
        }
        rotateCamera(player, dir[0], dir[1]);
        com.killer560.hub.util.HandDigAim.modAims();
        return true;
    }

    /**
     * His STANDING eye where he will be next tick: on an etherwarp's landing tick he hovers up to {@link #LANDING_HOVER}
     * over the block and gravity sets him on it the tick after, so a look aimed from the hovering eye can pass a small
     * target's edge by from the settled one, and the click's own check (from the settled eye) turns him again.
     */
    static Vec3 settledEye(LocalPlayer player) {
        // Crouched and staying so for the click (the gate tests from that eye): aimed from the standing one the two turns fight.
        boolean staysCrouched = player.isCrouching() && Minecraft.getInstance().options.keyShift.isDown()
                && com.killer560.hub.util.ItemNbt.takesCrouchedClick(player.getMainHandItem());
        return new Vec3(player.getX(), settledFeet(player) + (staysCrouched ? EYE_SNEAKING : EYE_STANDING), player.getZ());
    }

    /** Client tick of the last landing any AutoReposition saw. Kept here, not there: this class ships in jars without the puzzle autos. */
    static long landingTick = Long.MIN_VALUE;

    /** His feet once gravity has set him on the block an etherwarp landed him over. A teleport leaves {@code onGround} as it was on
     *  the old spot, so the landing's own tick is asked for by itself. */
    static double settledFeet(LocalPlayer player) {
        double feet = player.getY();
        double top = Math.floor(feet);
        return (!player.onGround() || landingTick == com.killer560.hub.util.ActionGate.currentTick()) && feet - top < LANDING_HOVER ? top : feet;
    }

    /** The same for an entity (a Three Weirdos NPC): an interact the reported look misses draws GrimAC Hitboxes.
     *  The turn tick is the exception: Auto Three Weirdos turns the body onto the next weirdo ahead of its talk. */
    public static boolean gateWorldClick(Minecraft client, net.minecraft.world.entity.Entity entity) {
        if (!gateWorldClick(freshClick())) {
            return false;
        }
        Vec3 eye = client.player.getEyePosition();
        net.minecraft.world.phys.AABB box = entity.getBoundingBox();
        Vec3 aim = box.clip(eye, box.getCenter()).orElse(box.getCenter());
        if (!TURN.readyBox(client.player, box, aim, eye.distanceTo(aim) + 1.0)) {
            if (mayLog("entity-turn " + entity.getId())) {
                LOGGER.info("[PuzzleUtil] interact held: the reported look does not reach entity {} at {} - body turned,"
                                + " interact next tick: eye={} aimPoint={} dist={} tick={}", entity.getId(),
                        fmt3(entity.position()), fmt3(eye), fmt3(aim), fmt2(eye.distanceTo(aim)), logTick());
            }
            return false;
        }
        // As for a block: an interact is judged by the heard look, and a body turned this tick is not heard yet.
        boolean heard = box.contains(eye) || box.clip(eye, eye.add(heardLook(client.player).scale(eye.distanceTo(aim) + 1.0)))
                .isPresent();
        if (!heard) {
            com.killer560.hub.util.RightClick.askForLook();
        }
        if (!heard && mayLog("entity-heard " + entity.getId())) {
            LOGGER.info("[PuzzleUtil] interact held: the look the server last heard misses entity {} at {} - waits a tick"
                    + " dist={} tick={}", entity.getId(), fmt3(entity.position()), fmt2(eye.distanceTo(aim)), logTick());
        }
        return heard;
    }

    /** No-rotate block interact: {@code useItemOn} with the eye-to-shape-center ray clipped against the real shape, then a
     *  main-hand swing. Callers claim the tick with {@link #gateWorldClick()} first.
     *  @return false (nothing sent) if the block has no shape */
    public static boolean interactBlock(Minecraft client, BlockPos pos) {
        PuzzleHooks.note.accept(PuzzleHooks.GENERIC);
        BlockState state = client.level.getBlockState(pos);
        VoxelShape shape = state.getShape(client.level, pos);
        if (shape.isEmpty()) {
            LOGGER.info("[PuzzleUtil] block click refused: {} at {} has no shape - nothing sent tick={}", state.getBlock(),
                    fmt(pos), logTick());
            return false;
        }
        Vec3 eyes = client.player.getEyePosition();
        Vec3 centre = shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
        Vec3 dir = centre.subtract(eyes).normalize();
        Vec3 end = eyes.add(dir.scale(eyes.distanceTo(centre) + 1.5));
        BlockHitResult hit = shape.clip(eyes, end, pos);
        if (hit == null) {
            // Only reached when the ray misses the outline entirely. The two paths above already clip from the eye, which is what
            // matters, so this last-resort center is left alone.
            hit = new BlockHitResult(centre, Direction.getApproximateNearest(eyes.subtract(centre)), pos, false);
        }
        double boxDistSq = com.killer560.hub.util.BlockHits.boxDistanceSq(eyes, pos);
        LOGGER.info("[PuzzleUtil] block click sent: {} at {} face={} hit={} eye={} boxDist={} reach={}{} item={}"
                        + " sneaking={} tick={}", state.getBlock(), fmt(pos), hit.getDirection(), fmt3(hit.getLocation()),
                fmt3(eyes), fmt2(Math.sqrt(boxDistSq)), fmt2(Math.sqrt(BLOCK_REACH_SQ)),
                boxDistSq > BLOCK_REACH_SQ ? " OUT OF REACH" : "", heldName(client.player),
                client.player.isShiftKeyDown(), logTick());
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        com.killer560.hub.compat.McCompat.swingUse(client.player);
        return true;
    }
}
