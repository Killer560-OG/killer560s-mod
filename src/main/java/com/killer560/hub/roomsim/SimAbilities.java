package com.killer560.hub.roomsim;

import com.killer560.hub.cheatutils.CheatUtils;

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
 * <p><b>Why it is the server and not the client (2026-10-04).</b> It used to react to the CLIENT's
 * {@code gameMode.useItem} and ignore the server's copy of the player. That meant a raw use packet - which is what
 * Auto Routes and the Interactive Map send on Hypixel - did nothing in here, and both grew sim-only branches that
 * called into this class directly instead. killer560: "If I make an auto route on sim it will still work the exact
 * same on main, right? That is my entire reason for creating the sim." Those branches are gone; the features send
 * exactly what they send on Hypixel, and the sim answers it the way Hypixel does. Hand use is the same path: the
 * client's own right click sends the same packet to the integrated server. The client-side callbacks below do
 * nothing but stop vanilla's client prediction (a TNT placement, a bow draw) for the items the server handles.
 *
 * <p><b>Why writing positions is correct here and forbidden everywhere else.</b> The standing rule in this mod is
 * never to write position or velocity, because Hypixel reconstructs which key combination could have produced a
 * delta and lags you back when none can. That rule is about a server that is not ours. In the sim the integrated
 * server IS ours, and a teleport is performed on the SERVER's player with a proper teleport, so the client gets the
 * same {@code ClientboundPlayerPositionPacket} Hypixel would send.
 *
 * <p>Everything here is gated on {@link SimState#canAct}, which additionally requires a singleplayer world and no
 * connected server. That gate is the whole safety story: if it were ever wrong, this file would be writing
 * positions on Hypixel.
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

    /**
     * Where an etherwarp puts the feet: the top of the block landed on, plus this. Hypixel's figure (and
     * what the mod's planner predicts with), after which ordinary gravity settles him. The sim used to land at
     * exactly + 1.0, and the planner and executors carried sim branches using 1.0 to match it; one number now.
     */
    public static final double ETHERWARP_LANDING_OFFSET = 0.05;

    /** Wither Impact throws you this far along your look. */
    private static final double WITHER_IMPACT_RANGE = 10.0;

    /**
     * Instant Transmission: 8 blocks, plus one per Transmission Tuner.
     *
     * <p>Taken from the wiki (2026-09-28): 8 blocks base on Aspect of the End, Aspect of the Void and the
     * Etherwarp Conduit alike, and a tuner adds a block to any of them, four maximum. The tuner count is read off
     * the item's own {@code tuned_transmission} tag the same way {@code EtherwarpHopper} reads it.
     *
     * <p>killer560 (2026-09-28): "Treat the default as 12 nearly no one plays with less", so the sim's own
     * Aspect of the Void is handed out fully tuned and lands 12 blocks out unless he changes it.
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
        // UseItemCallback and UseBlockCallback are COMMON events: in singleplayer each click fires them once on
        // the client (MultiPlayerGameMode, before the packet is sent) and once on the integrated server
        // (ServerPlayerGameMode, when the packet arrives). The server copy is the ability; the client copy only
        // decides whether vanilla's client-side prediction runs.
        UseItemCallback.EVENT.register((player, level, hand) -> player instanceof ServerPlayer sp
                ? onServerUse(sp, hand, null)
                : onClientUse(player, hand, null));
        // RIGHT-CLICKING A BLOCK is a different packet (ServerboundUseItemOnPacket), and it is why Superboom once
        // placed TNT: every sim item is a reskinned vanilla one, so vanilla's place-block handling has to be kept
        // off it on BOTH sides. killer560 (2026-09-30): "For superboom if i right click it then it actually places
        // the block and it shouldnt".
        UseBlockCallback.EVENT.register((player, level, hand, hitResult) -> SimDoors.isDoorBlock(hitResult.getBlockPos())
                ? InteractionResult.PASS   // a shut door's click is the door's (SimDoors), as Hypixel opens it with any item
                : player instanceof ServerPlayer sp
                ? onServerUse(sp, hand, hitResult)
                : onClientUse(player, hand, hitResult));
        // Every block click the server takes, whoever answers it (SimSecrets, SimRoomLevers... answer chests and levers
        // in the default phase, before this class would see them): only recorded, never answered - Hypixel's
        // firedInteract / interactResult, see storedClicks.
        UseBlockCallback.EVENT.addPhaseOrdering(CLICK_RECORD_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        UseBlockCallback.EVENT.register(CLICK_RECORD_PHASE, (player, level, hand, hitResult) -> {
            if (player instanceof ServerPlayer sp && simServer(sp)) {
                String id = CheatUtils.skyblockId(sp.getItemInHand(hand));
                storedClicks.put(sp.getUUID(), new StoredClick(sp.level().getServer().getTickCount(),
                        hitResult.getBlockPos().immutable(), id, id != null && isAbilityItem(id), false));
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
    }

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
     * verdict cleared. A ray that meets nothing is a right click in the air and fires, leaving the verdict stored.
     * <p>
     * killer560's real run (2026-10-14 17:22-17:29): six etherwarps a tick after a chest or lever click with the AOTV in
     * hand did nothing, and every retry 3 s later landed. Auto Routes sent each use in the tick it turned to the warp, so
     * the server still had the look Secret Aura clicked the chest with, and that ray met the chest.
     */
    static final double PAIR_TRACE = 4.5;
    /** The 1.8 sneaking eye height Hypixel's server traces the pairing ray from ({@code getHeadHeight}, 1.62 - 0.08). */
    static final double PAIR_SNEAK_EYE = 1.54;
    /**
     * A click whose ability fired on the block (a sneaking AOTV click on stone warps) is followed on Hypixel by the use
     * half in the same tick, which pairs with it; the sim's client hook answers that click itself, so vanilla never sends
     * the use half. Such a click's verdict is let go after this many server ticks - long enough for a use half the mod
     * sends itself (util/RightClick) to pair with it, short enough that a click made by hand leaves nothing stored.
     */
    static final int ABILITY_CLICK_PAIR_TICKS = 2;

    private record StoredClick(int serverTick, BlockPos pos, String skyblockId, boolean denied, boolean abilityFired) {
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
        if (c.abilityFired() && age <= ABILITY_CLICK_PAIR_TICKS) {
            // ONE RIGHT CLICK, ONE ABILITY. A click whose ability fired on the block (a sneaking AOTV click etherwarps) and
            // the use half that follows it are one right click: a vanilla player etherwarping onto a block in reach sends
            // both and warps once. Traced from where that etherwarp had just put him - and from the 1.8 eye, 0.27 above
            // the one the click was aimed from - the ray could miss, and the use half fired a SECOND etherwarp along the
            // same look: a path hop landing 11.2 blocks past its block (his Mod Only Test log, 2026-10-15 15:55:37, Flags
            // #18), which is what "ends up in a random spot" was. Testkit 96-ar-1015-pathland.
            storedClicks.remove(sp.getUUID());
            usesTakenAsClickHalf++;
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info(String.format(java.util.Locale.ROOT,
                    "[Sim] use of %s taken as the second half of the block click at %s whose ability already fired %d "
                            + "server tick(s) ago - one right click, one ability", id, c.pos().toShortString(), age));
            return true;
        }
        Vec3 eye = new Vec3(sp.getX(), sp.getY() + (sp.isShiftKeyDown() ? PAIR_SNEAK_EYE : 1.62), sp.getZ());
        Vec3 end = eye.add(com.killer560.hub.livemap.autoclear.TeleportUtils.getLook(yaw, pitch).scale(PAIR_TRACE));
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

    /** Lets go of a stored click whose ability fired on the block once its use half has had time to pair. */
    private static void expireAbilityClicks(MinecraftServer server) {
        int now = server.getTickCount();
        storedClicks.values().removeIf(c -> c.abilityFired() && now - c.serverTick() > ABILITY_CLICK_PAIR_TICKS);
    }

    /** Whether this skyblock id is a right-click ability the sim's server implements. */
    private static boolean isAbilityItem(String id) {
        return ETHERWARP_ITEMS.contains(id) || WITHER_BLADES.contains(id) || TACTICAL_INSERTION.equals(id)
                || SimItems.consumesUse(id);
    }

    /**
     * A BUTTON, LEVER OR CHEST WINS OVER THE ITEM, as vanilla and Hypixel both do: the block's own use runs first
     * and the item is only used when you sneak. Consuming these meant an AOTV or a Hyperion in hand turned every Tic
     * Tac Toe button press into an Instant Transmission or a Wither Impact (2026-10-04, "auto tictactoe isn't
     * working on sim"). Asked identically on both sides so they cannot disagree about who owns the click.
     */
    private static boolean blockWins(Player player, Level level, BlockHitResult hit) {
        net.minecraft.world.level.block.Block clicked = level.getBlockState(hit.getBlockPos()).getBlock();
        // A WITHER ESSENCE too (by Hypixel's own skull profile, the rule every client feature uses): on Hypixel a
        // right click on one collects it whatever is held - Secret Aura never swaps items for a skull. Missing it
        // here meant an AOTV or Hyperion in hand fired its ability on the essence and it was never collected
        // (killer560 2026-10-05, "secret aura isn't grabbing skulls"; scenario 99-sim-essence-aura).
        return !player.isShiftKeyDown()
                && (clicked instanceof net.minecraft.world.level.block.ButtonBlock
                || clicked instanceof net.minecraft.world.level.block.LeverBlock
                || clicked instanceof net.minecraft.world.level.block.ChestBlock
                || com.killer560.hub.secrets.SecretsFeature.isWitherEssence(level, hit.getBlockPos())
                // The Redstone Key, and its node once the key is found: a click places or takes it, never an ability.
                || com.killer560.hub.secrets.SecretsFeature.isRedstoneKey(level, hit.getBlockPos())
                || SimRedstoneKey.isReadyNode(hit.getBlockPos())
                || com.killer560.hub.roomsim.puzzles.SimTicTacToePuzzle.isCell(hit.getBlockPos()));
    }

    /**
     * The client half of a right click: never an ability, only "let vanilla predict this or not".
     *
     * <p>SUCCESS makes Fabric's client hook send the very packet vanilla would have sent (a use packet carrying
     * the player's real rotation, or a use-on-block packet) without running the item's vanilla client use first,
     * so a Superboom is not predicted as a TNT placement and a Terminator does not start drawing. PASS leaves
     * vanilla alone, which also sends the packet. Either way the server decides.
     */
    private static InteractionResult onClientUse(Player player, InteractionHand hand, BlockHitResult onBlock) {
        Minecraft client = Minecraft.getInstance();
        // A guest predicts too (read-only; its own server, the host, fires the ability).
        if (!(SimState.canAct(client) || SimState.isGuest(client)) || player != client.player) return InteractionResult.PASS;
        String id = CheatUtils.skyblockId(player.getItemInHand(hand));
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
        // An item the server is about to refuse in a trap room (an ender pearl): no client prediction of a throw
        // the server will not make.
        if (trapLocked(id, SimState.currentRoomName())) return sendHeldSlotFirst(client);
        return InteractionResult.PASS;
    }

    /**
     * Tells the server which slot is held BEFORE the use packet goes, then answers SUCCESS.
     *
     * <p>Fabric's client {@code UseItemCallback} hook sits on {@code MultiPlayerGameMode.useItem} AT the call to
     * {@code ensureHasSentCarriedItem}, before it (fabric-events-interaction 5.2.2, javap), and a SUCCESS cancels the
     * method there. So vanilla's "send the selected slot first" never ran for any item this class answers: a swap
     * and a use in the same tick - which is every Auto Puzzles reposition made with sneak already held (Auto Routes
     * sends its slot itself, RouteExecutor.select) - reached the integrated server as a use of the PREVIOUS item, with the slot packet
     * following on the next tick. In the 93-solve runs of 2026-10-04 each reposition that came right after a shot
     * fired the Terminator along the etherwarp's aim and timed out (client "warp sent ... holding ASPECT_OF_THE_VOID",
     * server "use TERMINATOR slot 1"); in Ice Path those arrows landed on the silverfish's next cell and shoved it.
     * Hypixel never saw this - there the callback passes and vanilla sends the slot first - so the sim now does
     * exactly what vanilla would have done at that point.
     */
    /**
     * Block clicks this client hook has claimed for an ability item ({@link #onClientUse} with a block, only goes up).
     * On Hypixel the same click is a block whose right click PASSes on the client (stone, with a sword or shovel), so
     * vanilla's {@code startUseItem} goes on to send the use half in the same tick and the 1.8 server pairs the two. This
     * hook answers the click instead (SUCCESS keeps vanilla's prediction off a reskinned block item), which used to end
     * {@code startUseItem} there: only the block half went out, util/RightClick kept that click unpaired for good, and
     * every later warp whose server ray met a wall waited a tick for it (96-ar-chain after 96-ar-awaitskip's Hyperion
     * click, 2026-10-15). {@code mixin/SimUseHalfMixin} reads this around vanilla's {@code useItemOn} call and lets
     * {@code startUseItem} carry on to the use half, as on Hypixel; the sim's server pairs it with the click
     * ({@link #ABILITY_CLICK_PAIR_TICKS}), one right click, one ability.
     */
    public static int blockClicksClaimed() { return blockClicksClaimed; }

    private static int blockClicksClaimed;

    private static InteractionResult sendHeldSlotFirst(Minecraft client) {
        if (client.gameMode instanceof com.killer560.hub.dungeonextras.mixin.MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
        }
        return InteractionResult.SUCCESS;
    }

    /** True on the integrated server of a live sim session. */
    static boolean simServer(ServerPlayer sp) {
        Minecraft client = Minecraft.getInstance();
        return SimState.canAct(client) && client.getSingleplayerServer() == sp.level().getServer();
    }

    /**
     * The server half: a use packet (or use-on-block packet) has arrived, and this is what Hypixel's server does
     * with it. Position, rotation and sneak are the SERVER player's - the rotation is the one the use packet
     * carried ({@code handleUseItem} snaps the server player to it before calling {@code useItem}).
     */
    private static InteractionResult onServerUse(ServerPlayer sp, InteractionHand hand, BlockHitResult onBlock) {
        if (!simServer(sp)) return InteractionResult.PASS;
        ItemStack held = sp.getItemInHand(hand);
        String id = CheatUtils.skyblockId(held);
        if (id == null) return InteractionResult.PASS;
        // A bare use first: is it the second half of a stored block click (storedClicks)? Then nothing happens.
        if (onBlock == null && takenAsClickHalf(sp, id)) return InteractionResult.FAIL;
        boolean ours = isAbilityItem(id);
        if (onBlock != null && (!ours || blockWins(sp, sp.level(), onBlock))) return InteractionResult.PASS;
        String room = SimState.roomNameAt(sp.getBlockX(), sp.getBlockZ());
        if (trapLocked(id, room)) {
            // The line only for an item that HAS an ability: Hypixel does not say it for a plain item or a pearl.
            if (ours) {
                sayTrapLocked(sp, room);
            }
            // FAIL, not PASS: PASS would let the item's VANILLA behavior through, and an ender pearl is vanilla
            // all the way down - it would still throw and still teleport him out of the trap.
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
                    c.denied(), true));
        }
        boolean fired;
        if (ETHERWARP_ITEMS.contains(id) && sneaking && !sp.onGround() && dropAirWarps > 0) {
            dropAirWarps--; // testkit replay of a Hypixel warp used in the air that never landed (creeperbeams-1118)
            fired = false;
        } else if (ETHERWARP_ITEMS.contains(id) && sneaking && onBlock == null && dropWarpAfterClick
                && clickGap(sp) >= 0 && clickGap(sp) <= 1) { // >= 0: a click kept from an earlier world's higher tick
            warpsDroppedAfterClick++; // testkit: Hypixel dropped most warps used the tick after a lever click (11-30)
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
            // Anything this class does not handle gets one more chance: SimItems owns the Spirit Sceptre,
            // Superboom and the rest, and there is exactly one place a right-click is resolved.
            fired = SimItems.useOnServer(sp, id, onBlock);
        }
        // On a block the click is consumed even when the ability declines: a Superboom aimed at plain stone should
        // do nothing at all - not place a block of TNT.
        return fired || onBlock != null ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    /**
     * Teleports onto the block being looked at, if it is a place you could stand - from the server's copy of him.
     *
     * <p>The ray is the PLANNER'S walk ({@code TeleportUtils.traverseVoxels}, sneaking eye height) along the Etherwarp
     * Overlay's look (vanilla {@code getLookAngle}, since 2026-11-02 - see the line below), run against the server's own
     * level, so a hop lands where the overlay's box is and where the Interactive Map's path search and Auto Routes'
     * recorded look say it will - the same model of Hypixel's etherwarp the mod uses everywhere else. A
     * chained hop resolves from where the previous one put him, because the server player is already there, which
     * is what lets hops chain one a tick (killer560, 2026-10-04: "the interactive map etherwarp on sim is really
     * slow"). The overlay's resolver is the same traversal with the same clearance rule.
     *
     * <p>The feet land at the top of the target's real collision box plus {@link #ETHERWARP_LANDING_OFFSET}, and
     * gravity does the rest, as on Hypixel.
     */
    /**
     * NaN, or the eye height the next etherwarps cast from (testkit 93-solve-icefill-1118-recovery): on Hypixel the same
     * look from the same spot landed on two different blocks four seconds apart (killer560, 2026-11-18, Ice Fill), as
     * if cast from 1.27 once and from 1.54 the next time.
     */
    public static volatile double etherwarpEyeForTest = Double.NaN;

    private static boolean etherwarp(ServerPlayer sp, ItemStack held) {
        ServerLevel level = (ServerLevel) sp.level();
        double range = ETHERWARP_RANGE + tuners(held);
        // The LOOK is the Etherwarp Overlay's: vanilla's view vector of the server player's rotation (getLookAngle, Mth's
        // sine table), not TeleportUtils.getLook (Math.sin). The two differ by up to ~1e-4 rad, which only matters where
        // the ray passes a voxel corner - and on a carpeted floor it meets the full-cube carpet voxels a block or more
        // before the carpet he looks at, grazing corner after corner, so there the sim landed one carpet off the box the
        // overlay drew (testkit 1102-sim-ew-carpet-room, Wizard: box -96 -40 -122, sim -96 -40 -121). killer560
        // (2026-11-02): the overlay's prediction is right on Hypixel and the trouble was only on the sim. Planned aims
        // (EtherSearch.holds, +-0.01 degrees) hold under both, so the planner's hops land as before.
        Vec3 look = sp.getLookAngle();
        double eyeForTest = etherwarpEyeForTest;
        Vec3 from = new Vec3(sp.getX(), sp.getY() + (Double.isNaN(eyeForTest)
                ? com.killer560.hub.livemap.autoclear.TeleportUtils.eyeHeight(true) : eyeForTest), sp.getZ());
        Vec3 to = from.add(look.scale(range));
        var hit = com.killer560.hub.livemap.autoclear.TeleportUtils.traverseVoxels(level,
                from.x, from.y, from.z, to.x, to.y, to.z, true);
        if (!hit.succeeded() || hit.pos() == null) {
            // The exact ray the server resolved, so a refused hop can be compared with the plan's (2026-10-06: the
            // plan's yaw 173.65981 arrived as 173.65979 and caught a block corner - see EtherSearch.AIM_MARGIN).
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info(String.format(java.util.Locale.ROOT,
                    "[Sim] etherwarp refused: feet (%.4f, %.4f, %.4f) yaw %.5f pitch %.5f range %.1f, stopped at %s %s",
                    sp.getX(), sp.getY(), sp.getZ(), sp.getYRot(), sp.getXRot(), range, hit.pos(), hit.state()));
            // No chat line: Hypixel says nothing for an etherwarp with no target (killer560, 2026-10-16: "remove this
            // line"); the refusal is the log line above.
            return false;
        }
        BlockPos target = hit.pos();
        double standY = com.killer560.hub.etherwarpoverlay.EtherwarpOverlayFeature.standYOn(level, target);
        teleport(sp, target.getX() + 0.5, standY + ETHERWARP_LANDING_OFFSET, target.getZ() + 0.5);
        return true;
    }

    /**
     * The plain right-click teleport: straight along your look, stopping at whatever is in the way.
     *
     * <p>Shares {@link #witherImpact}'s stop-at-the-wall handling rather than repeating it, because getting that
     * wrong in only one of the two would be worse than not having it.
     */
    private static boolean instantTransmission(ServerPlayer sp, ItemStack held) {
        double range = instantTransmissionRange(held);
        Vec3 modeled = dashShortBlocks > 0.0 ? dashTarget(sp.level(), sp, range) : null;
        if (modeled != null) {
            // Testkit replay of Hypixel cutting a teleport short with "There are blocks in the way!" (his Creeper Beams
            // run 2026-11-18: 1-3 blocks short of the model's landing, line first, then the position).
            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("There are blocks in the way!"));
            range = Math.max(1.0, modeled.distanceTo(sp.position()) - dashShortBlocks);
        }
        return dash(sp, range);
    }

    /** Testkit knobs (server thread reads them): every Instant Transmission goes this many blocks short, and this many
     *  sneaking AOTV uses made in the air do nothing. 0 is Hypixel-as-modeled. */
    private static volatile double dashShortBlocks;
    private static volatile int dropAirWarps;
    /** Testkit knob: a sneaking AOTV use one server tick or less after a block click does nothing, as Hypixel dropped
     *  83-87% of them on killer560's 2026-11-30 runs (puzzle-audit-1130, testkit 93-solve-waterboard-afterclick). */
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

    /**
     * How far an Instant Transmission goes with this item, in blocks.
     *
     * <p>Public for the teleport logger, so the range it checks Hypixel against is the sim's own number and
     * not a second copy of the base-plus-tuners rule.
     */
    public static double instantTransmissionRange(ItemStack held) { return INSTANT_TRANSMISSION_BASE + tuners(held); }

    /** Tuners on this item, read off its own tag - capped, because Hypixel caps it at four. */
    private static int tuners(ItemStack held) {
        var data = held.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data == null ? 0 : Math.min(MAX_TUNERS, Math.max(0, data.copyTag().getIntOr("tuned_transmission", 0)));
    }

    /**
     * Wither Impact: the dash, and then the blast it lands with.
     *
     * <p>killer560 (2026-10-01): "the hyperion does not do its aoe damage either." On Hypixel the ability's whole
     * point is that it puts you in the middle of a pack and then detonates there. The blast is a sphere at where he
     * LANDED, not where he aimed. Damage and radius are approximations, not Hypixel's real formula - sim mobs have
     * one health, so what matters is which of them are inside it.
     */
    private static boolean witherImpact(ServerPlayer sp) {
        // The blast goes off whether or not the dash moved him: on Hypixel a Hyperion used straight down at the floor
        // teleports nowhere and still implodes where he stands - the usual way a mimic is killed the moment its chest
        // opens (Auto Routes' Kill Mimic does exactly that). Before 2026-10-05 the sim skipped the blast whenever
        // nothing along the look fitted, so a downward hype did nothing at all.
        // killer560 (2026-11-09): in the boss fight the Hyperion does not teleport, it still blasts where he stands.
        // A dash that goes nowhere says so, as Hypixel does (his 11-27 run: four such lines on one held hop).
        if (!com.killer560.hub.bosssim.BossFight.running() && (refuseWitherDashes > 0 && refuseWitherDashes-- > 0
                || !dash(sp, WITHER_IMPACT_RANGE))) {
            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("There are blocks in the way!"));
        }
        witherBlast(sp);
        return true;
    }

    /**
     * Wither Impact's radius, in blocks: 6, Hypixel's own - hypixelskyblock.minecraft.wiki, Wither Impact (2026-10-06):
     * "Teleports 10 blocks ahead of you dealing 10,000 Damage damage to nearby enemies within a 6 block radius." It was
     * 5 here. Measured from the box of the mob to his center, as before.
     */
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
            // The BOX is a box and the blast is a sphere - the corners of an axis-aligned box reach 1.7x further
            // than its faces. Same check, same reason as the Spirit Sceptre.
            if (target.getBoundingBox().distanceToSqr(centre) > WITHER_BLAST_RADIUS * WITHER_BLAST_RADIUS) continue;
            target.hurtServer(level, source, WITHER_BLAST_DAMAGE);
            hit++;
        }
        // One line per Wither Impact: where it went off and what it hit, so a Kill Mimic that left the mimic alive
        // says whether the blast missed or never came.
        com.killer560.hub.util.ModLog.get("killer560smod-sim").info("[Sim] Wither Impact at {} (pitch {}): {} mob(s) hit", sp.blockPosition().toShortString(),
                Float.toString(sp.getXRot()), hit);
        if (hit > 0) {
            level.playSound(null, sp.getX(), sp.getY(), sp.getZ(),
                    net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value(),
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.6f, 1.2f);
        }
    }

    /** How finely {@link #dashTarget} walks the look vector. */
    private static final double STEP = 0.25;

    /**
     * Where a dash of {@code range} along {@code player}'s look would land, or null when the player cannot move.
     *
     * <p>Public and side-effect free so the teleport logger can ask the sim what it WOULD do and print that beside
     * what Hypixel actually did; a logger comparing Hypixel against a copy of the model would agree with the model
     * no matter how wrong the model was. Takes the level and player it runs against: the sim's server passes its
     * own level and the {@link ServerPlayer}.
     *
     * <p><b>This model was MEASURED, not reasoned about.</b> killer560 ran 52 Instant Transmissions on real
     * Hypixel on 2026-09-30 with the teleport logger. What the log shows Hypixel actually does:
     * <ul>
     *   <li><b>It lands you on a block.</b> 51 of 52 landings sat exactly on a block center in x and z, and
     *       52 of 52 on a whole y - which is also what the mod's planner predicts for an AOTV hop
     *       ({@code ClearNode.AotvNode}, block + 1.0). Etherwarp is the one with the 1.05.</li>
     *   <li><b>It travels along the look vector, not along the ground.</b></li>
     *   <li><b>It never lifts you.</b> Looking down 35 degrees moved him 1.6 blocks with no change in height;
     *       looking straight up moved him straight up - it simply follows where you are pointing.</li>
     * </ul>
     */
    public static Vec3 dashTarget(Level level, Player player, double range) {
        if (player == null || level == null) return null;
        // THE BODY'S AIM, NOT THE CAMERA'S. getLookAngle reads getXRot/getYRot, which on the server is the
        // rotation the use packet carried - what Hypixel receives. (On the client, getViewVector would read
        // ViewFreeze's held view while an auto turns him; that bug is why "ice fill starts completing it then
        // freezes part way through", killer560 2026-10-04.)
        return dashTarget(level, player, player.position(), player.getLookAngle(), range);
    }

    /**
     * {@link #dashTarget(Level, Player, double)} for a hypothetical start and look: where the same dash would land if
     * he stood at {@code from} looking along {@code look}. Side-effect free, for Auto Clear's choice between a
     * Hyperion hop and an etherwarp (autoclear.AttackPlanner) - the same model, so the client's prediction and the
     * sim's answer cannot disagree.
     */
    public static Vec3 dashTarget(Level level, Player player, Vec3 from, Vec3 look, double range) {
        if (player == null || level == null || from == null || look == null) return null;
        net.minecraft.world.phys.AABB box = player.getBoundingBox().move(from.subtract(player.position()));
        Vec3 best = null;
        // Once the look has driven the travel into something it stays at the height it settled at for the rest
        // of the walk. Null until that happens.
        Double lockedY = null;
        // HOW FAR A SETTLED WALK MAY RUN: to where the EYE's look meets a block, and no further. The Auto Ice
        // Fill hops one tile at a time by aiming from the eye at the next tile's feet position, which on Hypixel
        // lands exactly there (killer560, 2026-10-02: "auto ice fill tends to start working but then it'll stop
        // after only a few teleports").
        Vec3 eye = from.add(player.getEyePosition().subtract(player.position()));
        BlockHitResult eyeHit = level.clip(new ClipContext(eye, eye.add(look.scale(range)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double settledLimit = eyeHit != null && eyeHit.getType() == HitResult.Type.BLOCK
                ? eyeHit.getLocation().distanceTo(eye) : range;
        for (double d = STEP; d <= range + 1.0e-6; d += STEP) {
            if (lockedY != null && d > settledLimit + 1.0e-6) break;
            Vec3 full = from.add(look.scale(d));
            Vec3 candidate = snap(lockedY == null ? full : new Vec3(full.x, lockedY, full.z));
            if (candidate.equals(best)) {
                continue;   // the same block as the last step - nothing new to test
            }
            if (fits(level, player, box, from, candidate)) {
                best = candidate;
                continue;
            }
            if (lockedY != null) {
                // ONE BLOCK UP, but only onto something the eye's look passes over - Auto Ice Fill climbing from
                // one slab to the next. Bounded by the look itself, so it cannot become the old origin-raising
                // step-up that stacked into a six-block climb.
                Vec3 up = new Vec3(candidate.x, lockedY + 1.0, candidate.z);
                if (up.y <= full.y + player.getEyeHeight() && fits(level, player, box, from, up)) {
                    lockedY = up.y;
                    best = up;
                    continue;
                }
            }
            if (lockedY == null) {
                // A BLOCKED VERTICAL SETTLES AT THE NEAREST HEIGHT THAT FITS, between where the look wanted to put
                // him and the height he started at. Aiming down settles on the floor he stands on (his Hypixel
                // log: 35 degrees down moved him 1.6 blocks at the SAME height); aiming up settles on the last
                // block below the roof (2026-10-01: "teleport me as much up as it can without puting my head into
                // the roof").
                double fromY = Math.floor(from.y);
                double dir = candidate.y > fromY ? -1.0 : 1.0;
                Vec3 settled = null;
                for (double y = candidate.y + dir;
                        dir < 0 ? y >= fromY : y <= fromY;
                        y += dir) {
                    Vec3 lower = new Vec3(candidate.x, y, candidate.z);
                    if (fits(level, player, box, from, lower)) {
                        settled = lower;
                        break;
                    }
                }
                // Never a step BACKWARD. Looking straight up at a low ceiling settles on his own block, which is
                // not a teleport - it is undoing the one he already has.
                if (settled != null
                        && (best == null || from.distanceToSqr(settled) > from.distanceToSqr(best))) {
                    lockedY = settled.y;
                    best = settled;
                    continue;
                }
            }
            break;
        }
        // HIS OWN BLOCK IS NOT A TELEPORT. Aimed straight down (Kill Mimic's Hyperion), the only spot that fits is the
        // block he stands in, and snap() centers it - so a player standing off-center was moved up to 0.7 blocks
        // sideways by a "teleport" that, on Hypixel, goes nowhere (witherImpact's own note). Auto Routes then took
        // its next etherwarp from the shifted spot (2026-10-11, investigating "the auto routes kill the mimic then
        // teleport in the direction of the mimic"). The step-backward rule above already meant this; it only
        // compared distances, which an off-center start defeats.
        if (best != null && Math.floor(best.x) == Math.floor(from.x) && Math.floor(best.z) == Math.floor(from.z)
                && best.y == Math.floor(from.y)) {
            return null;
        }
        return best;
    }

    /**
     * Puts a position on the block Hypixel would have landed you on: centered in x and z, whole in y.
     *
     * <p>{@code floor} rather than {@code round} on y because the landing is the block you stand ON.
     */
    private static Vec3 snap(Vec3 at) { return new Vec3(Math.floor(at.x) + 0.5, Math.floor(at.y), Math.floor(at.z) + 0.5); }

    private static boolean dash(ServerPlayer sp, double range) {
        Vec3 best = dashTarget(sp.level(), sp, range);
        if (best == null) {
            // Nothing along the look vector fits, so he stays put - which is what the server does too. Three of
            // the 54 logged clicks produced no movement at all.
            return false;
        }
        teleport(sp, best.x, best.y, best.z);
        return true;
    }

    /** Whether the player's own box fits at {@code to}. */
    private static boolean fits(Level level, Player player, net.minecraft.world.phys.AABB box, Vec3 from, Vec3 to) {
        return level.noCollision(player, box.move(to.subtract(from)));
    }

    /** Ticks left before a planted insertion pulls him back, or 0 when none is planted. Server thread. */
    private static int insertionTicks;

    /**
     * Ticks left in which a left click is treated as the tail of a right-click ability rather than a beam.
     *
     * <p>Using an ability makes the client swing the arm, and that swing reads as an attack press - so
     * teleporting with Hyperion also fired the mage beam. killer560 (2026-09-30): "Dont make hyperion left
     * click when i teleport as well." Set by both halves of a click (the client's, and the server's when a
     * packet arrives), counted down on the client tick.
     */
    private static volatile int abilityGraceTicks;

    /** How long that grace lasts. Two ticks is enough to cover the swing without swallowing a real click. */
    private static final int ABILITY_GRACE_TICKS = 2;

    /**
     * Abilities are off inside a trap room.
     *
     * <p>killer560 (2026-10-01): "Make it so in trap I cannot etherwarp or teleport or use any ability. I can
     * use abilities to go into it but not while in it. THis does not apply to dungeon breaker or super boom."
     *
     * <p>"While in it" is the whole rule, so it is checked at the moment the packet arrives against the room the
     * SERVER has him standing in - a warp that starts outside and lands inside is allowed, and that is the one he
     * named. The Dungeon Breaker is a LEFT-click tool (a START_DESTROY_BLOCK packet) and never reaches this path;
     * Superboom is in {@link #TRAP_ALLOWED}.
     *
     * <p>The room's own type decides, not its name: {@code RoomEntry.type} is what the map and the generator
     * already call a trap room. The name is only a fallback for a room the database does not know.
     */
    // Ender pearls too (killer560, 2026-10-17: "I should be able to pearl in trap room") - a pearl is not an ability.
    private static final java.util.Set<String> TRAP_ALLOWED = java.util.Set.of("SUPERBOOM_TNT", "ENDER_PEARL");

    private static boolean trapLocked(String skyblockId, String room) {
        if (skyblockId == null || room == null) return false;
        // Teleport Maze too. killer560 (2026-10-01): "disable all abilites and dungeon breaker in teleprot maze."
        // The chambers are sealed by iron bars; an etherwarp, a teleport or a pearl skips the whole puzzle, so the trap
        // room's allow list does not apply here.
        if (isTeleportMaze(room)) return !"SUPERBOOM_TNT".equals(skyblockId);
        if (TRAP_ALLOWED.contains(skyblockId)) return false;
        var entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(room);
        String type = entry == null ? null : entry.type;
        return type == null
                ? room.toLowerCase(java.util.Locale.ROOT).contains("trap")
                : type.equalsIgnoreCase("trap");
    }

    /**
     * No etherwarp inside Boulder. killer560 (2026-10-04): "I should not be able to etherwarp in that room."
     *
     * <p>Etherwarp only - a sneaking use with an etherwarp item, whoever sends it - and only while he is STANDING
     * in the room. Instant Transmission is left alone: it stops at a box like any wall, while an etherwarp lands
     * on top of one, and the boxes' barrier ceiling is what keeps the far side of the room behind the puzzle.
     */
    private static boolean etherwarpLocked(String room) { return room != null && room.equalsIgnoreCase("Boulder"); }

    /**
     * Hypixel's own refusal, from the server: "You cannot do that in this room!" is what his 2026-09-24 and 2026-10-14
     * logs show for a use in Boulder (killer560, 2026-10-16: the sim says what Hypixel says, nothing of its own). The
     * sim's old wording stays in the log.
     */
    private static void sayEtherwarpLocked(ServerPlayer sp) {
        long now = System.currentTimeMillis();
        if (now - lastTrapMessageMs < 1000L) return;
        lastTrapMessageMs = now;
        SIM_LOG.info("[Sim] No etherwarp in Boulder - solve it and walk.");
        sp.sendSystemMessage(net.minecraft.network.chat.Component.literal("You cannot do that in this room!")
                .withStyle(net.minecraft.ChatFormatting.RED));
    }

    private static final org.slf4j.Logger SIM_LOG = com.killer560.hub.util.ModLog.get("killer560smod-sim");

    static boolean isTeleportMaze(String room) { return room != null && room.equalsIgnoreCase("Teleport Maze"); }

    /** Said at most once a second, or holding right-click fills chat with it. */
    private static volatile long lastTrapMessageMs = 0L;

    /** Hypixel's line for a trap room ("You cannot use abilities in this room!", his 2026-10-15 log in New Trap). */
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

    /**
     * How long an insertion waits before returning you. killer560 (2026-09-30): "tactical insertion goes off
     * after 3 seconds atuomatically not after you click it again."
     */
    private static final int INSERTION_DELAY_TICKS = 60;

    private static boolean tacticalInsertion(ServerPlayer sp) {
        insertion = sp.position();
        insertionOwner = sp.getUUID();
        insertionTicks = INSERTION_DELAY_TICKS;
        // No chat line. killer560 (2026-09-30): "Remove the tactical insertion lines that appear in chat."
        return true;
    }

    /**
     * Counts a planted insertion down on the server and pulls him back when it expires. Dropped the moment the
     * sim is not live, so leaving the sim or dying cannot strand a pending teleport.
     */
    private static void serverTick(MinecraftServer server) {
        SimLaunchItems.tick(server);
        SimTeammates.tick(server);
        if (!storedClicks.isEmpty()) {
            expireAbilityClicks(server);
        }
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
     * sends. Rotation is RELATIVE and zero: the client keeps exactly the camera it has, whatever it turned to
     * since the packet left - an ability that also span the camera would be unusable.
     */
    private static void teleport(ServerPlayer sp, double x, double y, double z) {
        // level() rather than serverLevel(): ServerPlayer has no serverLevel() accessor in 26.1.2, and a
        // ServerPlayer's level is always a ServerLevel.
        sp.teleportTo((ServerLevel) sp.level(), x, y, z, Set.of(Relative.Y_ROT, Relative.X_ROT), 0f, 0f, false);
        SimLeap.noteTeleport(sp);
        // Ice Fill judges every landing, not one position a tick: two hops handled in one server tick are two
        // tiles stood on (2026-10-05).
        com.killer560.hub.roomsim.puzzles.SimIceFillPuzzle.onTeleport(sp);
        // Hypixel picks up the item he lands on in the same step that moves him: its take packet arrives right behind
        // the position packet, before the client's next tick sees the landing (killer560's 2026-10-14 Hypixel log,
        // Red Blue #3 -> #4). Vanilla, and the sim until now, picked it up a server tick later.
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
        SimLaunchItems.reset();
        SimLeap.reset();
        SimTeammates.reset();
    }
}
