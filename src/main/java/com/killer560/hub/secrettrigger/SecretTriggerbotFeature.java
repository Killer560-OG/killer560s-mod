package com.killer560.hub.secrettrigger;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.cheatutils.SecretAuraFeature;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.TicTacToeSecret;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Secret Triggerbot: when the crosshair ({@code mc.hitResult}, so within vanilla reach) is on a secret, wait the
 * delay, optionally swap to a hotbar slot, click that exact hit once, optionally swap back.
 * <ul>
 * <li>Secret = chest / trapped chest / lever / Wither Essence or Redstone Key skull.
 * <li>Each type has its own switch. Never while a screen is open; in boss only the P3 levers, and only with Levers In
 * Boss on. Water Board and Three Weirdos are skipped entirely; in Tic Tac Toe only the lever that opens the secret chest,
 * and that chest only once the lever is down ({@link TicTacToeSecret}).
 * <li>Each position is clicked at most once per world; secrets {@link SecretAuraFeature} marked done are never
 * clicked, and a confirmed loot (by anyone) is shared back to it.
 * <li>If the crosshair left the block when the delay ends, the click is dropped without swapping.
 * </ul>
 */
public final class SecretTriggerbotFeature {

    private static final Set<String> SKIP_ROOMS = Set.of("Water Board", "Three Weirdos");
    private static final long CHEST_GUI_CONFIRM_MS = 2000;

    private static final Set<Long> clicked = new HashSet<>();
    /** Lever POWERED state when first under the crosshair; a change means it was flipped. */
    private static final Map<Long, Boolean> leverSeenState = new HashMap<>();

    private static BlockPos pendingPos = null;
    private static long triggerAtMs = 0;
    private static int originalSlot = -1;
    private static boolean swapBackPending = false;
    private static long lastClickMs = 0;
    private static BlockPos lastClickedChest = null;
    /** A chest Hypixel answered "locked": clickable again once the crosshair has left it. */
    private static BlockPos lockedChest = null;
    private static Object lastLevel = null;
    private static int lastGeneration = 0;

    private SecretTriggerbotFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("SecretTriggerbotFeature.tick", SecretTriggerbotFeature::tick));
        // Secret Aura has no chat listener of its own.
        com.killer560.hub.util.ChatObserver.subscribe(message -> {
            String line = com.killer560.hub.util.ChatObserver.strip(message).trim();
            if (com.killer560.hub.util.ChestWindows.LOCKED_LINE.equals(line)) {
                if (lastClickedChest != null && System.currentTimeMillis() - lastClickMs <= 1500L) {
                    lockedChest = lastClickedChest;
                    lastClickedChest = null;
                }
                SecretAuraFeature.noteChestLocked();
            } else if (com.killer560.hub.util.ChestWindows.OPENING_LINE.equals(line)) {
                releaseLocked();
                SecretAuraFeature.noteOpening();
            }
        });
    }

    /** The chest that answered "locked" may be clicked again. */
    private static void releaseLocked() {
        if (lockedChest != null) {
            clicked.remove(lockedChest.asLong());
            lockedChest = null;
        }
    }

    private static void tick(Minecraft client) {
        // A new run resets too: positions repeat when the same room is rebuilt.
        int generation = DungeonModel.resetGeneration();
        if (client.level != lastLevel) {
            lastLevel = client.level;
            lastGeneration = generation;
            reset("world change");
        } else if (generation != lastGeneration) {
            lastGeneration = generation;
            reset("map reset (new run)");
        }
        LocalPlayer player = client.player;
        if (client.level == null || player == null || client.gameMode == null) return;
        SecretTriggerbotConfig cfg = SecretTriggerbotConfig.getInstance();
        if (!cfg.isEnabled()) {
            // Switched off mid-swap: forget the swap-back slot.
            pendingPos = null;
            originalSlot = -1;
            swapBackPending = false;
            return;
        }
        long now = System.currentTimeMillis();
        updateDone(client, now);

        String gate = null;
        boolean inBoss = DungeonModel.isInBoss();
        if (!CheatUtils.isOnDungeonServer(client)) {
            gate = "not on hypixel/p3sim";
        } else if (!DungeonState.isInDungeon()) {
            gate = "not in dungeon";
        } else if (com.killer560.hub.util.ActionGate.containerScreenOpen(client)) {
            gate = "a container screen is open";
        } else if (inBoss && !cfg.types.leversInBoss) {
            gate = "in boss";
        }
        RoomEntry room = gate == null && !inBoss ? DungeonModel.currentRoomEntry() : null;
        String roomName = room == null ? null : room.name;
        if (gate == null && roomName != null && SKIP_ROOMS.contains(roomName)) {
            gate = "skipped room " + roomName;
        }
        if (gate != null) {
            // Dropping covers both the skipped rooms and the screen/boss pause.
            dropPending(cfg);
            return;
        }

        if (swapBackPending) {
            swapBackPending = false;
            if (originalSlot >= 0 && originalSlot <= 8 && player.getInventory().getSelectedSlot() != originalSlot) {
                swapTo(player, originalSlot);
            }
            originalSlot = -1;
            return;
        }

        if (pendingPos == null) {
            if (now - lastClickMs < cfg.getCooldownMs()) return;
            BlockHitResult hit = crosshairBlock(client);
            if (hit == null) return;
            BlockPos pos = hit.getBlockPos();
            if (isDone(pos) || !isSecret(client, pos, roomName, inBoss)) return;
            pendingPos = pos.immutable();
            triggerAtMs = now + cfg.getDelayMs();
        }
        if (now < triggerAtMs) return;

        BlockHitResult hit = crosshairBlock(client);
        if (hit == null || !hit.getBlockPos().equals(pendingPos) || isDone(pendingPos)
                || !isSecret(client, pendingPos, roomName, inBoss)) {
            dropPending(cfg);
            return;
        }
        if (standsDown()) return;
        if (cfg.isSwapEnabled()) {
            int slot = cfg.getSwapSlot() - 1;
            int selected = player.getInventory().getSelectedSlot();
            if (selected != slot) {
                if (originalSlot == -1) {
                    originalSlot = selected;
                }
                swapTo(player, slot);
                return; // click next tick
            }
        }

        // The ActionGate sits above every state change below: a refused tick leaves pendingPos/lastClickMs/clicked
        // untouched, so the target is clicked a tick later.
        if (standsDown() || !com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.SECRET_TRIGGER)) {
            return;
        }
        BlockPos pos = pendingPos;
        pendingPos = null;
        BlockState state = client.level.getBlockState(pos);
        client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        com.killer560.hub.compat.McCompat.swingUse(player);
        clicked.add(pos.asLong());
        lastClickMs = now;
        lastClickedChest = isChest(state.getBlock()) ? pos : null;
        if (cfg.isSwapEnabled() && cfg.isSwapBack() && originalSlot != -1) {
            swapBackPending = true;
        } else {
            originalSlot = -1;
        }
    }

    /** Stands down while the map trip or Auto Clear runs (a swap would fight the executor's hotbar), and while Auto Clear's held use aims the crosshair. */
    private static boolean standsDown() {
        return Activities.isRunning("mapwarps")
                || com.killer560.hub.autoclear.ClearHooks.holdsSecretClicks.getAsBoolean();
    }

    /** Drops a pending trigger; if we already swapped for it, swap back (when enabled) once active again. */
    private static void dropPending(SecretTriggerbotConfig cfg) {
        pendingPos = null;
        if (originalSlot != -1 && !swapBackPending) {
            if (cfg.isSwapBack()) {
                swapBackPending = true;
            } else {
                originalSlot = -1;
            }
        }
    }

    /** A secret of a type switched on, minus Tic Tac Toe's rules; in boss only a P3 lever still to be flicked. */
    private static boolean isSecret(Minecraft client, BlockPos pos, String roomName, boolean inBoss) {
        if (!SecretTriggerbotConfig.getInstance().types.allows(client.level, pos, inBoss)) return false;
        BlockState state = client.level.getBlockState(pos);
        boolean lever = state.getBlock() == Blocks.LEVER;
        if (com.killer560.hub.util.RightClick.leverAnswerDue(pos, state)) return false;
        if (inBoss) return lever && SecretAuraFeature.isBossLeverClickable(client, pos, state);
        if (lever) {
            // The S2 Lights levers belong to the Lights Device's own Triggerbot.
            if (DungeonState.isF7OrM7() && com.killer560.hub.dungeon.LightsLevers.has(pos)) return false;
            // Dummy levers are no secret.
            if (com.killer560.hub.secrets.DummyLevers.isDummy(pos)) return false;
            return TicTacToeSecret.mayFlick(roomName, pos);
        }
        return !isChest(state.getBlock()) || !TicTacToeSecret.isShut(pos);
    }

    private static boolean isChest(Block block) { return block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST; }

    private static boolean isDone(BlockPos pos) { return clicked.contains(pos.asLong()) || SecretAuraFeature.isDone(pos); }

    /** Runs before the screen gate: an opened chest GUI means the looked-at or just-clicked chest was looted. */
    private static void updateDone(Minecraft client, long now) {
        BlockHitResult hit = crosshairBlock(client);
        if (hit == null || !hit.getBlockPos().equals(lockedChest)) {
            releaseLocked();
        }
        if (McCompat.screen(client) instanceof ContainerScreen) {
            if (lastClickedChest != null && now - lastClickMs < CHEST_GUI_CONFIRM_MS) {
                markDone(lastClickedChest, "chest GUI opened after click");
                lastClickedChest = null;
            } else if (hit != null && isChest(client.level.getBlockState(hit.getBlockPos()).getBlock())) {
                markDone(hit.getBlockPos(), "chest GUI opened while looking at it");
            }
        }
        if (hit != null) {
            BlockPos pos = hit.getBlockPos();
            BlockState state = client.level.getBlockState(pos);
            if (state.getBlock() == Blocks.LEVER) {
                leverSeenState.putIfAbsent(pos.asLong(), state.getValue(LeverBlock.POWERED));
            } else if (com.killer560.hub.util.ChestWindows.lidOpen(client.level, pos)) {
                markDone(pos, "chest opened");
            }
        }
        if (!leverSeenState.isEmpty()) {
            leverSeenState.entrySet().removeIf(e -> {
                BlockPos pos = BlockPos.of(e.getKey());
                BlockState st = client.level.getBlockState(pos);
                if (st.getBlock() != Blocks.LEVER || !st.getValue(LeverBlock.POWERED).equals(e.getValue())) {
                    markDone(pos, "lever flipped");
                    return true;
                }
                return false;
            });
        }
    }

    private static void markDone(BlockPos pos, String why) {
        clicked.add(pos.asLong());
        if (!SecretAuraFeature.isDone(pos)) {
            SecretAuraFeature.markDone(pos, "triggerbot: " + why);
        }
    }

    private static BlockHitResult crosshairBlock(Minecraft client) {
        return client.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK ? bhr : null;
    }

    private static void swapTo(LocalPlayer player, int slot) {
        com.killer560.hub.util.HotbarSelect.select(Minecraft.getInstance(), player, slot);
    }

    private static void reset(String why) {
        clicked.clear();
        lockedChest = null;
        leverSeenState.clear();
        pendingPos = null;
        originalSlot = -1;
        swapBackPending = false;
        lastClickedChest = null;
    }
}
