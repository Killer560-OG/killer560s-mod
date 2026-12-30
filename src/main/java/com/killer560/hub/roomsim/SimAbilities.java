package com.killer560.hub.roomsim;

import com.killer560.hub.util.ItemNbt;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * Hypixel's movement abilities, reimplemented locally for the dungeon sim - as SERVER behavior.
 *
 * <p>Etherwarp, Instant Transmission, Wither Impact and Tactical Insertion are all server behavior on Hypixel:
 * the client sends a use packet ({@code ServerboundUseItemPacket}, or {@code ServerboundUseItemOnPacket} when the
 * crosshair is on a block), the server reads its own copy of the player - position, the rotation the packet
 * carried, the sneak state from {@code ServerboundPlayerInputPacket}, the held item - and moves him with a
 * position packet. This class answers those same packets on the integrated server, through Fabric's
 * {@code UseItemCallback} / {@code UseBlockCallback}, which fire inside {@code ServerPlayerGameMode.useItem} /
 * {@code useItemOn} for the {@link ServerPlayer}.
 *
 * <p><b>Server, not client:</b> a raw use packet (what Auto Routes and the Interactive Map send on Hypixel) must work
 * unchanged in the sim, so features send exactly what they send on Hypixel and this answers it. Hand use is the same
 * path. The client-side callbacks below only stop vanilla's client prediction (a TNT placement, a bow draw).
 *
 * <p><b>Writing positions is correct only here:</b> the never-write-position rule is about a server that is not ours;
 * the integrated server IS ours, and a proper teleport of the SERVER's player gives the client the same
 * {@code ClientboundPlayerPositionPacket} Hypixel would send.
 *
 * <p>Everything is gated on {@link SimState#canAct} (singleplayer, no connected server). If that gate were ever wrong,
 * this file would be writing positions on Hypixel.
 */
public final class SimAbilities {

    /** Items whose sneak-right-click is an etherwarp on Hypixel. */
    private static final Set<String> ETHERWARP_ITEMS = Set.of(
            "ASPECT_OF_THE_VOID", "ASPECT_OF_THE_END", "ETHERWARP_CONDUIT");

    /** The wither blades. All four carry Wither Impact. */
    private static final Set<String> WITHER_BLADES = Set.of(
            "HYPERION", "VALKYRIE", "SCYLLA", "ASTRAEA");

    private static final String TACTICAL_INSERTION = "TACTICAL_INSERTION";

    /** Hypixel's etherwarp range, before Transmission Tuners. */
    private static final double ETHERWARP_RANGE = 57.0;

    /** Where an etherwarp puts the feet: the top of the block landed on, plus this (Hypixel's figure, what the planner predicts with). */
    public static final double ETHERWARP_LANDING_OFFSET = 0.05;

    /** Wither Impact throws you this far along your look. */
    private static final double WITHER_IMPACT_RANGE = 10.0;

    /**
     * Instant Transmission: 8 blocks, plus one per Transmission Tuner (four maximum), read off the item's
     * {@code tuned_transmission} tag as {@code EtherwarpHopper} does. The sim's own Aspect of the Void is handed out
     * fully tuned (12 blocks).
     */
    private static final double INSTANT_TRANSMISSION_BASE = 8.0;
    private static final int MAX_TUNERS = 4;

    /** Where Tactical Insertion will put you back, or null when none is planted. Server thread only. */
    private static volatile Vec3 insertion;
    private static volatile java.util.UUID insertionOwner;

    private SimAbilities() {
    }

    public static void register() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (abilityGraceTicks > 0) {
                abilityGraceTicks--;
            }
        });
        // The insertion's return is the server's own timer, as on Hypixel.
        ServerTickEvents.END_SERVER_TICK.register(SimAbilities::serverTick);
        SimLeap.register();
        // COMMON events: each click fires once on the client (before the packet) and once on the integrated server.
        // The server copy is the ability; the client copy only decides whether vanilla's prediction runs.
        UseItemCallback.EVENT.register((player, level, hand) -> player instanceof ServerPlayer sp
                ? onServerUse(sp, hand, null)
                : onClientUse(player, hand, null));
        // A block click is a different packet (ServerboundUseItemOnPacket); every sim item is a reskinned vanilla one,
        // so vanilla's place-block handling must be kept off it on BOTH sides (Superboom would place TNT).
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> SimDoors.isDoorBlock(hitResult.getBlockPos())
                ? InteractionResult.PASS   // a shut door's click is the door's (SimDoors), as Hypixel opens it with any item
                : player instanceof ServerPlayer sp
                ? onServerUse(sp, hand, hitResult)
                : onClientUse(player, hand, hitResult));
        // Records every block click the server takes, whoever answers it (never answers): see PAIR_TRACE.
        UseBlockCallback.EVENT.addPhaseOrdering(CLICK_RECORD_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.register(CLICK_RECORD_PHASE, (player, level, hand, hitResult) -> {
            if (player instanceof ServerPlayer sp && simServer(sp)) {
                String id = ItemNbt.skyblockId(sp.getItemInHand(hand));
                storedClicks.put(sp.getUUID(), new StoredClick(sp.level().getServer().getTickCount(),
                        hitResult.getBlockPos().immutable(), id, id != null && isAbilityItem(id), false, 0));
                net.minecraft.world.level.block.Block clicked = level.getBlockState(hitResult.getBlockPos()).getBlock();
                // an unsneaked lever or button click only: an etherwarp's own use_item_on is sneaking, whatever it hits
                if (!sp.isShiftKeyDown() && (clicked instanceof net.minecraft.world.level.block.LeverBlock
                        || clicked instanceof net.minecraft.world.level.block.ButtonBlock)) {
                    lastBlockClick.put(sp.getUUID(), sp.level().getServer().getTickCount());
                    if (dropWarpAfterClick) {
                        com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] block click on {} at {}",
                                clicked, hitResult.getBlockPos());
                    }
                }
            }
            return InteractionResult.PASS;
        });
        // A crouched click with an item skips a chest or lever in vanilla, not on Hypixel. Last: answering earlier
        // hides the click from the secret count, the mimic and the room levers.
        UseBlockCallback.EVENT.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, CROUCHED_PHASE);
        UseBlockCallback.EVENT.register(CROUCHED_PHASE, (player, level, hand, hitResult) -> {
            if (player instanceof ServerPlayer sp && simServer(sp) && sp.isSecondaryUseActive()
                    && hand == InteractionHand.MAIN_HAND && !sp.getItemInHand(hand).isEmpty()
                    && crouchable(level.getBlockState(hitResult.getBlockPos()).getBlock())) {
                level.getBlockState(hitResult.getBlockPos()).useWithoutItem(level, sp, hitResult);
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        });
    }

    private static final net.minecraft.resources.Identifier CROUCHED_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "sim_crouched_secret");

    private static final net.minecraft.resources.Identifier CLICK_RECORD_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "sim_click_record");

    /**
     * Hypixel's 1.8 server pairs a bare use with the right click on a block before it (util/RightClick has the whole
     * account; CraftBukkit 1.8 {@code PlayerInteractManager.firedInteract/interactResult} and the face-255 branch of
     * {@code PlayerConnection.a(PacketPlayInBlockPlace)}). A click on a block stores its verdict - here: the item DENIED
     * when it is an ability item, as Hypixel denies an Aspect of the Void that opened a chest. A bare use traces
     * {@link #PAIR_TRACE} blocks from the eye along the look the server last HEARD - the last movement packet's, not the
     * use packet's own (a 1.8 use carries none) - and when that ray meets a block while a verdict is stored, the use is
     * taken as the click's second half: no ability, the verdict replayed (denied = nothing at all, no chat line), and the
     * verdict cleared. A ray that meets nothing is a right click in the air and fires, leaving the verdict stored. The
     * verdict is let go {@code ClickGap.CLICK_TO_WARP_TICKS} client tick ends after the click ({@link #noteTickEnd}).
     */
    static final double PAIR_TRACE = 4.5;
    /** The 1.8 sneaking eye height Hypixel's server traces the pairing ray from ({@code getHeadHeight}, 1.62 - 0.08). */
    static final double PAIR_SNEAK_EYE = 1.54;

    private record StoredClick(int serverTick, BlockPos pos, String skyblockId, boolean denied, boolean abilityFired,
                               int clientTicksOld) {
    }

    private static final java.util.Map<java.util.UUID, StoredClick> storedClicks = new java.util.concurrent.ConcurrentHashMap<>();
    /** The look each player's last movement packet told the server, taken as a use packet arrives (before vanilla snaps
     *  him to the use packet's own rotation) - {@code SimUseLookMixin}. */
    private static final java.util.Map<java.util.UUID, float[]> heardLook = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile int usesTakenAsClickHalf;

    /** Uses the sim's server took as the second half of a stored block click and dropped - read by the testkit. */
    public static int usesTakenAsClickHalf() { return usesTakenAsClickHalf; }

    /** From {@code SimUseLookMixin}, on the server thread, as a use packet arrives: the look he was last heard with. */
    public static void noteUseArrives(ServerPlayer sp) {
        if (sp != null) {
            heardLook.put(sp.getUUID(), new float[]{sp.getYRot(), sp.getXRot()});
        }
    }

    /** From {@code SimUseLookMixin}, on the server thread, as one of his client's ticks ends. */
    public static void noteTickEnd(ServerPlayer sp) {
        storedClicks.computeIfPresent(sp.getUUID(), (k, c) -> c.clientTicksOld() + 1 >= com.killer560.hub.util.ClickGap.CLICK_TO_WARP_TICKS
                ? null : new StoredClick(c.serverTick(), c.pos(), c.skyblockId(), c.denied(), c.abilityFired(), c.clientTicksOld() + 1));
    }

    /**
     * True (and logged) when this bare use pairs with a stored block click whose verdict denied the item: Hypixel then
     * does nothing with it. Clears the stored click whenever the ray meets a block, as the server does.
     */
    private static boolean takenAsClickHalf(ServerPlayer sp, String id) {
        StoredClick c = storedClicks.get(sp.getUUID());
        float[] look = heardLook.remove(sp.getUUID());
        if (c == null) return false;
        float yaw = look != null ? look[0] : sp.getYRot();
        float pitch = look != null ? look[1] : sp.getXRot();
        int age = sp.level().getServer().getTickCount() - c.serverTick();
        if (c.abilityFired()) {
            // One right click, one ability: a click whose ability fired on the block and the use half after it are one
            // click. Traced from the new spot the ray could miss and fire a SECOND etherwarp along the same look.
            storedClicks.remove(sp.getUUID());
            usesTakenAsClickHalf++;
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info(String.format(java.util.Locale.ROOT,
                    "[Sim] use of %s taken as the second half of the block click at %s whose ability already fired %d "
                            + "server tick(s) ago - one right click, one ability", id, c.pos().toShortString(), age));
            return true;
        }
        Vec3 eye = new Vec3(sp.getX(), sp.getY() + (sp.isShiftKeyDown() ? PAIR_SNEAK_EYE : 1.62), sp.getZ());
        Vec3 end = eye.add(com.killer560.hub.util.RightClick.look(yaw, pitch).scale(PAIR_TRACE));
        BlockHitResult ray = sp.level().clip(new net.minecraft.world.level.ClipContext(eye, end,
                net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, sp));
        if (ray == null || ray.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) {
            return false; // a right click in the air: it fires, and the click stays stored
        }
        storedClicks.remove(sp.getUUID());
        if (!c.denied()) return false;
        usesTakenAsClickHalf++;
        com.killer560.hub.util.ModLog.get("killer560smod-sim").info(String.format(java.util.Locale.ROOT,
                "[Sim] use of %s taken as the second half of the block click at %s with %s %d server tick(s) ago: the "
                        + "server's last-heard look (%.2f / %.2f) meets %s at %s - dropped, as on Hypixel", id,
                c.pos().toShortString(), c.skyblockId(), sp.level().getServer().getTickCount() - c.serverTick(),
                net.minecraft.util.Mth.wrapDegrees(yaw), pitch, sp.level().getBlockState(ray.getBlockPos()).getBlock()
                        .getName().getString(), ray.getBlockPos().toShortString()));
        return true;
    }

    /** Forgets every stored block click, as a fresh server would (the testkit, between cases). */
    public static void forgetStoredClicks() {
        storedClicks.clear();
        lastBlockClick.clear();
        heardLook.clear();
    }

    /** Whether this skyblock id is a right-click ability the sim's server implements. */
    private static boolean isAbilityItem(String id) {
        return ETHERWARP_ITEMS.contains(id) || WITHER_BLADES.contains(id) || TACTICAL_INSERTION.equals(id)
                || SimItems.consumesUse(id);
    }

    /**
     * A button, lever or chest wins over the item, as on Hypixel: the block's own use runs first. A secret (chest,
     * lever, essence, Redstone Key) takes the click crouched too; a button or board cell only standing. Asked identically
     * on both sides so they cannot disagree about who owns the click.
     */
    private static boolean blockWins(Player player, Level level, BlockHitResult hit) {
        net.minecraft.world.level.block.Block clicked = level.getBlockState(hit.getBlockPos()).getBlock();
        // A wither essence too (by its skull profile): a right click collects it whatever is held.
        return crouchable(clicked)
                || com.killer560.hub.secrets.SecretSkulls.isWitherEssence(level, hit.getBlockPos())
                // The Redstone Key, and its node once the key is found: a click places or takes it, never an ability.
                || com.killer560.hub.secrets.SecretSkulls.isRedstoneKey(level, hit.getBlockPos())
                || SimRedstoneKey.isReadyNode(hit.getBlockPos())
                || !player.isShiftKeyDown() && (clicked instanceof net.minecraft.world.level.block.ButtonBlock
                || com.killer560.hub.roomsim.puzzles.SimTicTacToePuzzle.isCell(hit.getBlockPos()));
    }

    /** A chest or lever: vanilla would skip these for a crouched click with an item, Hypixel does not. */
    private static boolean crouchable(net.minecraft.world.level.block.Block block) {
        return block instanceof net.minecraft.world.level.block.LeverBlock
                || block instanceof net.minecraft.world.level.block.ChestBlock;
    }

    /**
     * The client half of a right click: never an ability, only "let vanilla predict this or not". SUCCESS sends the
     * packet vanilla would have sent without running the item's client use (no TNT placement, no bow draw); PASS leaves
     * vanilla alone. Either way the server decides.
     */
    private static InteractionResult onClientUse(Player player, InteractionHand hand, BlockHitResult onBlock) {
        Minecraft client = Minecraft.getInstance();
        // A guest predicts too (read-only; its own server, the host, fires the ability).
        if (!(SimState.canAct(client) || SimState.isGuest(client)) || player != client.player) return InteractionResult.PASS;
        String id = ItemNbt.skyblockId(player.getItemInHand(hand));
        if (id == null) return InteractionResult.PASS;
        if (onBlock != null) {
            if (!isAbilityItem(id) || blockWins(player, player.level(), onBlock)) return InteractionResult.PASS;
            markAbilityUsed();
            blockClicksClaimed++; // mixin/SimUseHalfMixin: vanilla's right click still sends its use half after this
            return sendHeldSlotFirst(client);
        }
        if (isAbilityItem(id)) {
            markAbilityUsed();
            return sendHeldSlotFirst(client);
        }
        // An item the server will refuse in a trap room (an ender pearl): no predicted throw.
        if (trapLocked(id, SimState.currentRoomName(), player)) return sendHeldSlotFirst(client);
        return InteractionResult.PASS;
    }

    /**
     * Block clicks this client hook has claimed for an ability item ({@link #onClientUse} with a block, only goes up).
     * On Hypixel such a click PASSes on the client, so vanilla's {@code startUseItem} goes on to send the use half in
     * the same tick and the server pairs the two; answering the click here would end {@code startUseItem} and leave
     * util/RightClick's click unpaired. {@code mixin/SimUseHalfMixin} reads this around {@code useItemOn} and lets
     * {@code startUseItem} carry on.
     */
    public static int blockClicksClaimed() { return blockClicksClaimed; }

    private static int blockClicksClaimed;

    /**
     * Tells the server which slot is held BEFORE the use packet goes, then answers SUCCESS. Fabric's client hook sits
     * before vanilla's {@code ensureHasSentCarriedItem} and a SUCCESS cancels the method there, so without this a swap
     * and a use in the same tick reached the server as a use of the PREVIOUS item.
     */
    private static InteractionResult sendHeldSlotFirst(Minecraft client) {
        if (client.gameMode instanceof com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
        }
        return InteractionResult.SUCCESS;
    }

    /** True on the integrated server of a live sim session. */
    static boolean simServer(ServerPlayer sp) {
        Minecraft client = Minecraft.getInstance();
        return SimState.canAct(client) && client.getSingleplayerServer() == sp.level().getServer();
    }

    /** The server half: what Hypixel's server does with a use (or use-on-block) packet. Position, rotation and sneak are the SERVER player's; the rotation is the packet's ({@code handleUseItem} snaps to it first). */
    private static InteractionResult onServerUse(ServerPlayer sp, InteractionHand hand, BlockHitResult onBlock) {
        if (!simServer(sp)) return InteractionResult.PASS;
        ItemStack held = sp.getItemInHand(hand);
        String id = ItemNbt.skyblockId(held);
        if (id == null) return InteractionResult.PASS;
        // A bare use first: is it the second half of a stored block click (storedClicks)? Then nothing happens.
        if (onBlock == null && takenAsClickHalf(sp, id)) return InteractionResult.FAIL;
        boolean ours = isAbilityItem(id);
        if (onBlock != null && (!ours || blockWins(sp, sp.level(), onBlock))) return InteractionResult.PASS;
        String room = SimState.roomNameAt(sp.getBlockX(), sp.getBlockZ());
        if (trapLocked(id, room, sp)) {
            // The line only for an item with an ability (not a plain item or a pearl).
            if (ours) {
                sayTrapLocked(sp, room);
            }
            // FAIL, not PASS: PASS lets vanilla through and an ender pearl would still teleport him out of the trap.
            return InteractionResult.FAIL;
        }
        if (!ours) return InteractionResult.PASS;
        boolean sneaking = sp.isShiftKeyDown();
        if (ETHERWARP_ITEMS.contains(id) && sneaking && etherwarpLocked(room)) {
            sayEtherwarpLocked(sp);
            return InteractionResult.FAIL;
        }
        markAbilityUsed();
        if (onBlock != null) {
            // The ability fires on the block: on Hypixel the client's use half follows in the same tick and pairs with it.
            storedClicks.computeIfPresent(sp.getUUID(), (k, c) -> new StoredClick(c.serverTick(), c.pos(), c.skyblockId(),
                    c.denied(), true, c.clientTicksOld()));
        }
        boolean fired;
        if (ETHERWARP_ITEMS.contains(id) && sneaking && !sp.onGround() && dropAirWarps > 0) {
            dropAirWarps--; // testkit replay of a warp used in the air that never landed
            fired = false;
        } else if (ETHERWARP_ITEMS.contains(id) && sneaking && onBlock == null && dropWarpAfterClick
                && clickGap(sp) >= 0 && clickGap(sp) <= 1) { // >= 0: a click kept from an earlier world's higher tick
            warpsDroppedAfterClick++; // testkit: Hypixel dropped most warps used the tick after a lever click
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] etherwarp used the tick after a block click"
                    + " - dropped (test model of Hypixel 2026-11-30)");
            fired = false;
        } else if (ETHERWARP_ITEMS.contains(id)) {
            fired = sneaking ? etherwarp(sp, held) : instantTransmission(sp, held);
        } else if (WITHER_BLADES.contains(id)) {
            fired = witherImpact(sp);
        } else if (TACTICAL_INSERTION.equals(id)) {
            fired = tacticalInsertion(sp);
        } else {
            // SimItems owns the Spirit Sceptre, Superboom and the rest.
            fired = SimItems.useOnServer(sp, id, onBlock);
        }
        // On a block the click is consumed even when the ability declines (a Superboom on stone must not place TNT).
        return fired || onBlock != null ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    /** Testkit: NaN, or the eye height the next etherwarps cast from (on Hypixel the same look from the same spot once landed on two blocks, as if cast from 1.27 then 1.54). */
    public static volatile double etherwarpEyeForTest = Double.NaN;

    /**
     * Teleports onto the block being looked at, if it is a place you could stand, from the server's copy of him. The ray
     * is the planner's walk ({@code TeleportUtils.traverseVoxels}, sneaking eye height) along {@link #castLook}, run on
     * the server's level, so a hop lands where the overlay's box and the planners say; a chained hop
     * resolves from where the last one put him. The feet land at the target's collision top plus
     * {@link #ETHERWARP_LANDING_OFFSET}, and gravity does the rest.
     */
    private static boolean etherwarp(ServerPlayer sp, ItemStack held) {
        ServerLevel level = (ServerLevel) sp.level();
        double range = ETHERWARP_RANGE + tuners(held);
        Vec3 look = castLook(sp);
        double eyeForTest = etherwarpEyeForTest;
        Vec3 from = new Vec3(sp.getX(), sp.getY() + (Double.isNaN(eyeForTest)
                ? com.killer560.hub.dungeon.SimHost.ether.eye() : eyeForTest), sp.getZ());
        Vec3 to = from.add(look.scale(range));
        var hit = com.killer560.hub.dungeon.SimHost.ether.ray(level,
                from.x, from.y, from.z, to.x, to.y, to.z);
        if (!hit.succeeded() || hit.pos() == null) {
            // The exact ray the server resolved, so a refused hop can be compared with the plan's.
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info(String.format(java.util.Locale.ROOT,
                    "[Sim] etherwarp refused: feet (%.4f, %.4f, %.4f) yaw %.5f pitch %.5f range %.1f, stopped at %s %s",
                    sp.getX(), sp.getY(), sp.getZ(), sp.getYRot(), sp.getXRot(), range, hit.pos(), hit.state()));
            // No chat line: Hypixel says nothing for an etherwarp with no target.
            return false;
        }
        BlockPos target = hit.pos();
        if (mazeLocked(target)) {
            SIM_LOG.info("[Sim] No etherwarp into the Teleport Maze (to {})", target.toShortString());
            sayNotInThisRoom(sp);
            return false;
        }
        double standY = com.killer560.hub.dungeon.SimHost.ether.standY(level, target);
        teleport(sp, target.getX() + 0.5, standY + ETHERWARP_LANDING_OFFSET, target.getZ() + 0.5);
        return true;
    }

    /** The plain right-click teleport: straight along your look, stopping at whatever is in the way ({@code DashModel.plainLanding}, as measured). */
    private static boolean instantTransmission(ServerPlayer sp, ItemStack held) {
        double range = instantTransmissionRange(held);
        Vec3 best = plainLanding(sp, range);
        Vec3 modeled = dashShortBlocks > 0.0 ? best : null;
        if (modeled != null) {
            // Testkit replay of Hypixel cutting a teleport short with "There are blocks in the way!" (line first, then the position).
            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("There are blocks in the way!"));
            best = plainLanding(sp, Math.max(1.0, modeled.distanceTo(sp.position()) - dashShortBlocks));
        }
        if (best != null) {
            teleport(sp, best.x, best.y, best.z);
        }
        return best != null;
    }

    private static Vec3 plainLanding(ServerPlayer sp, double range) {
        return com.killer560.hub.dungeon.DashModel.plainLanding(sp.level(), sp.position(), sp.getEyeHeight(), castLook(sp), range);
    }

    /** Hypixel casts teleports along Math.sin's look, not vanilla's sine table: ~1e-4 rad apart, a block apart at a corner. */
    private static Vec3 castLook(ServerPlayer sp) {
        return com.killer560.hub.util.RightClick.look(sp.getYRot(), sp.getXRot());
    }

    /** Testkit knobs (server thread reads them): every Instant Transmission goes this many blocks short, and this many
     *  sneaking AOTV uses made in the air do nothing. 0 is Hypixel-as-modeled. */
    private static volatile double dashShortBlocks;
    private static volatile int dropAirWarps;
    /** Testkit knob: a sneaking AOTV use one server tick or less after a block click does nothing, as Hypixel dropped most of them. */
    private static volatile boolean dropWarpAfterClick;
    private static volatile int warpsDroppedAfterClick;
    private static final java.util.Map<java.util.UUID, Integer> lastBlockClick = new java.util.concurrent.ConcurrentHashMap<>();

    private static int clickGap(ServerPlayer sp) {
        return sp.level().getServer().getTickCount() - lastBlockClick.getOrDefault(sp.getUUID(), Integer.MIN_VALUE / 2);
    }

    public static void setTestDropWarpAfterClick(boolean on) {
        dropWarpAfterClick = on;
        lastBlockClick.clear();
        warpsDroppedAfterClick = 0;
    }

    /** Warps the {@link #setTestDropWarpAfterClick} model dropped since it was set - read by the testkit. */
    public static int warpsDroppedAfterClick() {
        return warpsDroppedAfterClick;
    }

    /** Testkit knob: the next {@code n} Wither Impact dashes are refused (the blast still goes off where he stands). */
    private static volatile int refuseWitherDashes;

    public static void setTestRefuseWitherDashes(int n) {
        refuseWitherDashes = n;
    }

    public static void setTestDashShort(double blocks, int airWarpsToDrop) {
        dashShortBlocks = blocks;
        dropAirWarps = airWarpsToDrop;
    }

    /**
     * Kept for the testkit's sim scenario, which calls it reflectively by this signature: an Instant Transmission
     * for the singleplayer player, resolved on the integrated server exactly as a use packet would be.
     */
    @SuppressWarnings("unused")
    private static boolean instantTransmission(Minecraft client, ItemStack held) {
        var server = client.getSingleplayerServer();
        if (!SimState.canAct(client) || server == null) return false;
        java.util.UUID uuid = client.player.getUUID();
        ItemStack copy = held.copy();
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp != null) {
                instantTransmission(sp, copy);
            }
        });
        return true;
    }

    /** How far an Instant Transmission goes with this item, in blocks; public so the teleport logger uses the sim's own number. */
    public static double instantTransmissionRange(ItemStack held) { return com.killer560.hub.dungeon.DashModel.instantTransmissionRange(held); }

    /** Tuners on this item, read off its own tag - capped, because Hypixel caps it at four. */
    private static int tuners(ItemStack held) {
        return com.killer560.hub.dungeon.DashModel.tuners(held);
    }

    /** Wither Impact: the dash, then a blast sphere at where he LANDED. Damage is an approximation (sim mobs have one health); what matters is who is inside. */
    private static boolean witherImpact(ServerPlayer sp) {
        // The blast goes off whether or not the dash moved him (a Hyperion used straight down implodes where he stands,
        // as Kill Mimic relies on), and in the boss fight it never teleports. A dash that goes nowhere says so.
        boolean accepted = takeImpact(sp);
        if (!com.killer560.hub.bosssim.BossFight.running() && (refuseWitherDashes > 0 && refuseWitherDashes-- > 0
                || !dash(sp, WITHER_IMPACT_RANGE)) && accepted) {
            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("There are blocks in the way!"));
        }
        // A refused cast has no line, blast, sound or shield. Whether Hypixel still dashes is unmeasured, so it does here.
        if (!accepted) {
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] Wither Impact refused: 1 server tick after an accepted one");
            return true;
        }
        witherBlast(sp);
        // Wither Shield's healing (on Hypixel half the shield turns into health when it ends): a tenth of max health at once
        // here, so a Hide When Low wait heals in the sim as Wither Impacts heal him there (ac-hide-low-1129).
        sp.heal(sp.getMaxHealth() * 0.1f);
        return true;
    }

    /** Hypixel refuses a Wither Impact 1 server tick after an accepted one (alpha, 16 of 16) and takes one from 2 up. */
    private static final int IMPACT_GAP_TICKS = 2;
    private static final java.util.Map<java.util.UUID, Integer> impactTick = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean takeImpact(ServerPlayer sp) {
        int now = sp.level().getServer().getTickCount();
        Integer last = impactTick.get(sp.getUUID());
        if (last != null && now >= last && now - last < IMPACT_GAP_TICKS) return false;   // now < last: a new server
        impactTick.put(sp.getUUID(), now);
        return true;
    }

    /** Wither Impact's radius in blocks (Hypixel's own: 6), measured from the mob's box to his center. */
    public static final double WITHER_BLAST_RADIUS = 6.0;

    /** Enough to kill anything in the sim outright; sim mobs have one health anyway. */
    private static final float WITHER_BLAST_DAMAGE = 10_000f;

    /** Runs on the server thread, straight after the dash's teleport has moved the server player. */
    private static void witherBlast(ServerPlayer sp) {
        ServerLevel level = (ServerLevel) sp.level();
        Vec3 centre = sp.position().add(0, sp.getBbHeight() / 2.0, 0);
        var box = net.minecraft.world.phys.AABB.ofSize(centre,
                WITHER_BLAST_RADIUS * 2, WITHER_BLAST_RADIUS * 2, WITHER_BLAST_RADIUS * 2);
        var source = level.damageSources().playerAttack(sp);
        int hit = 0;
        for (net.minecraft.world.entity.LivingEntity target
                : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box,
                        e -> e.isAlive() && e != sp)) {
            // The query box's corners reach 1.7x further than the sphere; same check as the Spirit Sceptre.
            if (target.getBoundingBox().distanceToSqr(centre) > WITHER_BLAST_RADIUS * WITHER_BLAST_RADIUS) continue;
            if (target.isInvulnerable()) continue;   // the tag stands over the mobs are, and Hypixel's line counts no such
            target.hurtServer(level, source, WITHER_BLAST_DAMAGE);
            hit++;
        }
        com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] Wither Impact at {} (pitch {}): {} mob(s) hit", sp.blockPosition().toShortString(),
                Float.toString(sp.getXRot()), hit);
        SimClassAbilities.hitLine(sp, "Implosion", new double[]{hit, hit * WITHER_BLAST_DAMAGE});
        if (hit > 0) {
            level.playSound(null, sp.getX(), sp.getY(), sp.getZ(),
                    net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.6f, 1.2f);
        }
    }

    /** Where a dash of {@code range} along the look lands (dungeon/DashModel, shared with Auto Clear's prediction). */
    public static Vec3 dashTarget(Level level, Player player, double range) {
        return com.killer560.hub.dungeon.DashModel.dashTarget(level, player, range);
    }

    public static Vec3 dashTarget(Level level, Player player, Vec3 from, Vec3 look, double range) {
        return com.killer560.hub.dungeon.DashModel.dashTarget(level, player, from, look, range);
    }


    private static boolean dash(ServerPlayer sp, double range) {
        Vec3 best = dashTarget(sp.level(), sp, range);
        if (best == null) {
            // Nothing along the look fits, so he stays put, as on the server.
            return false;
        }
        teleport(sp, best.x, best.y, best.z);
        return true;
    }


    /** Ticks left before a planted insertion pulls him back, or 0 when none is planted. Server thread. */
    private static int insertionTicks;

    /** Ticks left in which a left click is the tail of a right-click ability, not a beam (the ability's arm swing reads as an attack press). Set by both halves of a click, counted down on the client tick. */
    private static volatile int abilityGraceTicks;

    /** Enough to cover the swing without swallowing a real click. */
    private static final int ABILITY_GRACE_TICKS = 2;

    /** Abilities that still work in a trap room (a pearl is not an ability; the Dungeon Breaker is a left-click tool and never reaches this path). */
    private static final java.util.Set<String> TRAP_ALLOWED = java.util.Set.of("SUPERBOOM_TNT", "ENDER_PEARL");

    /**
     * Abilities are off while the SERVER has him standing in a trap room (a warp that starts outside and lands inside
     * is allowed, as is one from its doorway). The room's database type decides; the name is only a fallback for an unknown room.
     */
    private static boolean trapLocked(String skyblockId, String room, Player player) {
        if (skyblockId == null || room == null
                || !com.killer560.hub.livemap.DungeonLayout.inServerRoom(player.getX(), player.getZ())) return false;
        // Teleport Maze too, without the allow list: its chambers are sealed by bars and any teleport or pearl skips the puzzle.
        if (isTeleportMaze(room)) return !"SUPERBOOM_TNT".equals(skyblockId);
        if (TRAP_ALLOWED.contains(skyblockId)) return false;
        var entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(room);
        String type = entry == null ? null : entry.type;
        return type == null
                ? room.toLowerCase(java.util.Locale.ROOT).contains("trap")
                : type.equalsIgnoreCase("trap");
    }

    /** No etherwarp while STANDING in Boulder. Instant Transmission is left alone: it stops at a box like a wall, while an etherwarp lands on top of one. */
    private static boolean etherwarpLocked(String room) { return room != null && room.equalsIgnoreCase("Boulder"); }

    /** No etherwarp from outside lands in the Teleport Maze either (his 12-28 1:27 AM run: ten refused, 3.5 blocks and more
     *  inside); its doorway takes one. */
    private static boolean mazeLocked(BlockPos target) {
        return isTeleportMaze(SimState.roomNameAt(target.getX(), target.getZ()))
                && com.killer560.hub.livemap.DungeonLayout.inServerRoom(target.getX() + 0.5, target.getZ() + 0.5);
    }

    private static void sayNotInThisRoom(ServerPlayer sp) {
        sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("You cannot do that in this room!")
                .withStyle(net.minecraft.ChatFormatting.RED));
    }

    /** Hypixel's own refusal for a use in Boulder; the sim's own wording stays in the log. */
    private static void sayEtherwarpLocked(ServerPlayer sp) {
        long now = System.currentTimeMillis();
        if (now - lastTrapMessageMs < 1000L) return;
        lastTrapMessageMs = now;
        SIM_LOG.info("[Sim] No etherwarp in Boulder - solve it and walk.");
        sayNotInThisRoom(sp);
    }

    private static final org.slf4j.Logger SIM_LOG = com.killer560.hub.util.ModLog.get("killer560smod-sim");

    static boolean isTeleportMaze(String room) { return room != null && room.equalsIgnoreCase("Teleport Maze"); }

    /** Said at most once a second, or holding right-click fills chat with it. */
    private static volatile long lastTrapMessageMs = 0L;

    /** Hypixel's line for a trap room. */
    private static void sayTrapLocked(ServerPlayer sp, String room) {
        long now = System.currentTimeMillis();
        if (now - lastTrapMessageMs < 1000L) return;
        lastTrapMessageMs = now;
        boolean maze = isTeleportMaze(room);
        SIM_LOG.info("[Sim] {} - walk it.", maze ? "No abilities in the Teleport Maze" : "No abilities in a trap room");
        sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("You cannot use abilities in this room!")
                .withStyle(net.minecraft.ChatFormatting.RED));
    }

    public static boolean usedAbilityRecently() { return abilityGraceTicks > 0; }

    /** Called by every ability entry point, so one place decides what counts as "just used". */
    private static void markAbilityUsed() { abilityGraceTicks = ABILITY_GRACE_TICKS; }

    /** How long an insertion waits before returning you (3 seconds, automatically). */
    private static final int INSERTION_DELAY_TICKS = 60;

    private static boolean tacticalInsertion(ServerPlayer sp) {
        insertion = sp.position();
        insertionOwner = sp.getUUID();
        insertionTicks = INSERTION_DELAY_TICKS;
        return true;
    }

    /**
     * Counts a planted insertion down on the server and pulls him back when it expires. Dropped the moment the
     * sim is not live, so leaving the sim or dying cannot strand a pending teleport.
     */
    private static void serverTick(MinecraftServer server) {
        SimLaunchItems.tick(server);
        SimTeammates.tick(server);
        if (insertion == null) return;
        if (!SimState.canAct(Minecraft.getInstance())) {
            insertion = null;
            insertionTicks = 0;
            return;
        }
        if (--insertionTicks > 0) return;
        Vec3 back = insertion;
        java.util.UUID owner = insertionOwner;
        insertion = null;
        ServerPlayer sp = owner == null ? null : server.getPlayerList().getPlayer(owner);
        if (sp != null) {
            teleport(sp, back.x, back.y, back.z);
        }
    }

    /**
     * Moves the SERVER's player with a proper teleport, so the client receives the same position packet Hypixel
     * sends. Rotation is RELATIVE and zero: the client keeps the camera it has.
     */
    private static void teleport(ServerPlayer sp, double x, double y, double z) {
        SimKeyRoom.beforeTeleport(sp);
        sp.teleportTo((ServerLevel) sp.level(), x, y, z, Set.of(Relative.Y_ROT, Relative.X_ROT), 0f, 0f, false);
        SimLeap.noteTeleport(sp);
        // Ice Fill judges every landing, not one position a tick.
        com.killer560.hub.roomsim.puzzles.SimIceFillPuzzle.onTeleport(sp);
        // Hypixel picks up the item he lands on in the same step (vanilla does it a server tick later).
        SimSecretItems.pickupOnLanding(sp);
    }

    /** Chat belongs on the client thread; the abilities run on the server's. */
    static void onClient(Runnable r) { Minecraft.getInstance().execute(r); }

    /** Dropped when a sim session ends, so a marker cannot survive into the next map. */
    public static void reset() {
        insertion = null;
        insertionTicks = 0;
        storedClicks.clear();
        heardLook.clear();
        impactTick.clear();
        SimLaunchItems.reset();
        SimLeap.reset();
        SimTeammates.reset();
    }
}
