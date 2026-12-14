package com.killer560.hub.doorhelpers;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;
import com.killer560.hub.compat.McBlocks;

/**
 * Auto Door Opener - port of (runs on tick end, clear
 * phase only, not while dead):
 * <ul>
 * <li>Aura: closest locked door (block at (door.x, 69, door.z)) whose center is within Range of the eyes.
 * <li>Triggerbot: the crosshair block, when it is within {@code blockInteractionRange}, at y 69..73, and within 2
 * blocks (x and z) of a locked door of the matching material - COAL_BLOCK for Wither, RED_TERRACOTTA for Blood.
 * <li>One attempt per Retry delay (the timer restarts on every attempt), optional main-hand swing,
 * nothing while a CONTAINER screen is open (see {@code ActionGate}).
 * </ul>
 * The click is the reference {@code AuraManager.interactBlock} -> {@code BlockInteract}: the face comes from
 * {@code VecUtils.getHitResult} (clip the block's outline shape from the eyes through its center; no shape = no
 * click), sent here through {@code gameMode.useItemOn} like {@code SecretAuraFeature}. The one-tick
 * "another use-item packet just went out, queue this one" spacer is not ported (no packet hook here; Retry delay
 * is at least 100ms anyway).
 * <p>
 * It clicks only a door of a type whose key the team holds (the pickup's chat lines, then the sidebar's Keys line),
 * never a door with no key, and stops when that door opens.
 */
public final class AutoDoorOpenerFeature {

    /** After a pickup line: covers the second before the sidebar's Keys line shows the key. */
    private static final int PENDING_WINDOW_TICKS = 60;

    private static long lastClick = 0L;

    private static int pendingTicks = 0;
    private static DoorScanner.DoorType pendingType = null;

    /** The team's keys, read off the sidebar (or chat) every KEY_CHECK_TICKS rather than every tick. */
    private static final int KEY_CHECK_TICKS = 10;
    private static int keyCheckTicks;
    private static boolean heldWither;
    private static boolean heldBlood;

    private AutoDoorOpenerFeature() {
    }

    /** Same three chat patterns {@code doorhelpers}' old Look At Door trusted for key state - arms the pending
     *  window for the matching door type. Not filtered by whose name is in the message: any party member
     *  obtaining the key means a door of that type is about to need clicking, same as the feature it replaces. */
    // The key and door lines are com.killer560.hub.doorkeys.DungeonKeys' (one anchored copy, shared with Dungeon
    // Autopilot's key tracking).
    private static final java.util.regex.Pattern KEY_OBTAINED_WITHER = com.killer560.hub.doorkeys.DungeonKeys.WITHER_OBTAINED;
    private static final java.util.regex.Pattern KEY_OBTAINED_BLOOD = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_OBTAINED;
    private static final java.util.regex.Pattern WITHER_KEY_PICKED_UP = com.killer560.hub.doorkeys.DungeonKeys.WITHER_PICKED_UP;
    private static final java.util.regex.Pattern BLOOD_KEY_PICKED_UP = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_PICKED_UP;
    private static final java.util.regex.Pattern WITHER_DOOR_OPENED = com.killer560.hub.doorkeys.DungeonKeys.WITHER_DOOR_OPENED;
    private static final java.util.regex.Pattern BLOOD_DOOR_OPENED = com.killer560.hub.doorkeys.DungeonKeys.BLOOD_DOOR_OPENED;

    static void onChat(String raw) {
        String msg = com.killer560.hub.util.ChatObserver.stripCodes(raw);
        if (msg == null) {
            return;
        }
        msg = msg.trim();
        if (!com.killer560.hub.doorkeys.DungeonKeys.mayBeKeyOrDoorLine(msg)) {
            return; // none of the lines below (fps-idle-1015)
        }
        keyCheckTicks = 0; // the team's key count may change with this line: read it again next tick
        // ANCHORED, because arming this makes the client SEND A CLICK.
        //
        // These were `contains`, so any player typing "has obtained Wither Key" in any channel armed a
        // 60-tick window in which the mod right-clicks the nearest locked door. That is a stranger causing an
        // automated interaction on his account - the exact shape of thing that gets people banned, triggered
        // by someone else. Hypixel's real line is "<Name> has obtained Wither Key!" with at most a rank in front,
        // and a player's message always carries their own name and a colon first.
        if (KEY_OBTAINED_WITHER.matcher(msg).matches() || WITHER_KEY_PICKED_UP.matcher(msg).matches()
                || msg.startsWith("RIGHT CLICK on a WITHER door")) {
            arm(DoorScanner.DoorType.WITHER);
        } else if (KEY_OBTAINED_BLOOD.matcher(msg).matches() || BLOOD_KEY_PICKED_UP.matcher(msg).matches()
                || msg.startsWith("RIGHT CLICK on the BLOOD DOOR")) {
            arm(DoorScanner.DoorType.BLOOD);
        } else if (WITHER_DOOR_OPENED.matcher(msg).matches()) {
            cancelIfPending(DoorScanner.DoorType.WITHER, "door already opened");
        } else if (BLOOD_DOOR_OPENED.matcher(msg).matches()) {
            cancelIfPending(DoorScanner.DoorType.BLOOD, "door already opened");
        }
    }

    private static void arm(DoorScanner.DoorType type) {
        if (pendingTicks > 0 && pendingType == type) {
            pendingTicks = PENDING_WINDOW_TICKS; // the pickup's second line ("RIGHT CLICK on ..."): no second log line
            return;
        }
        pendingType = type;
        pendingTicks = PENDING_WINDOW_TICKS;
        triggerAimDoor = null; // Triggerbot Delay counts from the first look inside this window, not an older one
        DoorHelpersFeature.LOGGER.info("[DoorHelpers] {} Key obtained - Auto Door Opener armed for {} ticks", type,
                PENDING_WINDOW_TICKS);
    }

    /**
     * Auto Blood Rush standing at a locked door whose key the team holds: keeps a {@link #PENDING_WINDOW_TICKS} window
     * for that door type open while it stands there (it calls this every tick until the door opens). The pickup window
     * alone is three seconds, and a blood rush usually picks the key up further than that from the door, so it arrived
     * to an opener that had already gone quiet and the blood door was never clicked. The clicks it lands are still
     * paced by Retry delay and gated as every other click here. False when Auto Door Opener is off (nothing will open
     * the door). An armed window is left running; no log line (Blood Rush says it once per door).
     */
    public static boolean armAtDoor(boolean blood) {
        if (!DoorHelpersConfig.getInstance().isAutoDoorEnabled()) {
            return false;
        }
        DoorScanner.DoorType type = blood ? DoorScanner.DoorType.BLOOD : DoorScanner.DoorType.WITHER;
        if (pendingTicks <= 0 || pendingType != type) {
            if (pendingType != type) {
                triggerAimDoor = null;
            }
            pendingType = type;
            pendingTicks = PENDING_WINDOW_TICKS;
        }
        return true;
    }

    private static void cancelIfPending(DoorScanner.DoorType type, String why) {
        if (pendingTicks > 0 && pendingType == type) {
            pendingTicks = 0;
            DoorHelpersFeature.LOGGER.info("[DoorHelpers] Auto Door Opener stood down ({})", why);
        }
    }

    /** Called by {@link DoorHelpersFeature} whenever the clear phase is left - a stale armed window from the
     *  previous room/run should not carry over. */
    static void cancelPending(String why) {
        keyCheckTicks = 0;
        if (pendingTicks > 0) {
            pendingTicks = 0;
            DoorHelpersFeature.LOGGER.info("[DoorHelpers] Auto Door Opener stood down ({})", why);
        }
    }

    /** Triggerbot Delay: the door the crosshair is on and since when (System.currentTimeMillis). */
    private static BlockPos triggerAimDoor;
    private static long triggerAimSinceMs;

    /** The body turn for a door the reported look does not reach (see util/TurnFirst); the camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();

    /** Every tick, whatever the gates: holds a turned body for its click and gives it back the tick after. */
    static void turnTick(Minecraft client) {
        TURN.tick(client.player);
    }

    static void tick(Minecraft client, DoorHelpersConfig cfg) {
        // The pickup window covers the second before the sidebar's Keys line shows the key; after it, a key the team
        // still holds keeps the opener on until its door opens (the window alone ran out before he reached the door).
        if (--keyCheckTicks <= 0) {
            keyCheckTicks = KEY_CHECK_TICKS;
            heldWither = com.killer560.hub.doorkeys.DungeonKeys.witherKeys() > 0;
            heldBlood = com.killer560.hub.doorkeys.DungeonKeys.bloodKey() == 1;
        }
        boolean window = pendingTicks > 0;
        if (window) {
            pendingTicks--;
        }
        boolean wither = heldWither || (window && pendingType == DoorScanner.DoorType.WITHER);
        boolean blood = heldBlood || (window && pendingType == DoorScanner.DoorType.BLOOD);
        if (!wither && !blood) {
            return;
        }
        // Screen rules live in ActionGate now, not here: a world action is refused while a CONTAINER
        // screen is open (server-visible) and allowed while a purely client-side one is - this mod's
        // menu, chat, pause. That is what the old "In Menus" toggle was reaching for, so it is gone.
        if (DoorHelpersFeature.isDead(client)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastClick < cfg.getAutoDoorRetryDelayMs()) {
            return;
        }
        List<DoorScanner.Door> matchingDoors = DoorScanner.lockedDoors(client);
        matchingDoors.removeIf(d -> d.type() == DoorScanner.DoorType.WITHER ? !wither : d.type() != DoorScanner.DoorType.BLOOD || !blood);
        BlockPos doorPos = switch (cfg.getAutoDoorMode()) {
            case AURA -> findClosestDoor(client.player, matchingDoors, cfg.getAutoDoorRange());
            case TRIGGERBOT -> findLookedAtDoor(client, matchingDoors);
        };
        if (doorPos == null) {
            triggerAimDoor = null;
            return;
        }
        // Triggerbot Delay: the crosshair has to stay on the same door this long first (0 = at once).
        if (cfg.getAutoDoorMode() == DoorHelpersConfig.OpenerMode.TRIGGERBOT) {
            if (!doorPos.equals(triggerAimDoor)) {
                triggerAimDoor = doorPos.immutable();
                triggerAimSinceMs = now;
            }
            if (now - triggerAimSinceMs < cfg.getAutoDoorTriggerDelayMs()) {
                return;
            }
        }
        // Real gap found (2026-09-21, gate audit): the comment at the top of this method has said since the
        // gate landed that "screen rules live in ActionGate now", and ActionGate.Actor.DOOR_OPENER was
        // declared for this feature - but nothing here ever called tryAct. So the old "In Menus" check was
        // deleted and NOTHING replaced it: this happily right-clicked a door with a container screen open
        // (the exact server-visible tell the gate exists to stop), and it could share a tick with Breaker
        // Aura / Secret Aura / a lever flick. Claimed here, as the last check before lastClick moves, so a
        // denied tick costs nothing - the same door is simply clicked on the next tick the gate allows.
        // A Shadow Assassin's leap puts the door outside the client's world border and vanilla drops the click before
        // sending it (util/ShadowAssassinLeap). It used to count as the window's one click anyway, so the door was never
        // clicked again. Hold the window (it does not run down) until the border lifts, up to HOLD_MAX_MS.
        if (holdForBorder(client, doorPos, now)) {
            if (window) {
                pendingTicks++;
            }
            return;
        }
        if (!com.killer560.hub.util.ActionGate.tryAct(com.killer560.hub.util.ActionGate.Actor.DOOR_OPENER)) {
            return;
        }
        // Aura mode can pick a door behind him: the BODY is turned to it this tick and the click goes next tick, the
        // camera held (util/TurnFirst; a block use the reported look misses draws GrimAC RotationPlace, testkit 419).
        BlockHitResult aimHit = hitResult(client, doorPos);
        if (aimHit != null && !TURN.readyBlock(client.player, client.level, doorPos, aimHit.getLocation(),
                client.player.getEyePosition().distanceTo(aimHit.getLocation()) + 1.0)) {
            return;
        }
        boolean sent = interactBlock(client, doorPos);
        if (cfg.isAutoDoorSwing()) {
            com.killer560.hub.compat.McCompat.swingUse(client.player);
        }
        lastClick = now;
        DoorHelpersFeature.LOGGER.info("[DoorHelpers] {} door at {}: click {}", wither && blood ? "key" : wither ? "WITHER" : "BLOOD",
                doorPos.toShortString(), sent ? "sent" : "not sent (refused client-side) - retried after Retry delay");
        if (sent) {
            // The pickup window is spent; a door the server left shut is clicked again after Retry delay while the
            // team still holds its key.
            pendingTicks = 0;
        }
    }

    private static BlockPos findClosestDoor(LocalPlayer player, List<DoorScanner.Door> doors, double range) {
        Vec3 eye = player.getEyePosition();
        double rangeSq = range * range;
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (DoorScanner.Door door : doors) {
            BlockPos pos = door.basePos();
            // Nearest point of the block, not its center. See BlockHits.boxDistanceSq.
            double distSq = com.killer560.hub.util.BlockHits.boxDistanceSq(eye, pos);
            if (distSq <= rangeSq && distSq < bestDist) {
                bestDist = distSq;
                best = pos;
            }
        }
        return best;
    }

    private static BlockPos findLookedAtDoor(Minecraft client, List<DoorScanner.Door> doors) {
        if (!(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        LocalPlayer player = client.player;
        double interactionRange = player.blockInteractionRange();
        if (player.getEyePosition().distanceToSqr(hit.getLocation()) > interactionRange * interactionRange) {
            return null;
        }
        BlockPos hitPos = hit.getBlockPos();
        int off = com.killer560.hub.livemap.DungeonLayout.simYOffset(); // Hypixel's heights, moved with the sim's floor
        if (hitPos.getY() < 69 + off || hitPos.getY() > 73 + off) {
            return null;
        }
        Block block = ClearWitherDoors.real(client.level, hitPos).getBlock();
        for (DoorScanner.Door door : doors) {
            if (Math.abs(hitPos.getX() - door.x()) > 2 || Math.abs(hitPos.getZ() - door.z()) > 2) {
                continue;
            }
            boolean matches = switch (door.type()) {
                case WITHER -> block == Blocks.COAL_BLOCK;
                case BLOOD -> block == McBlocks.RED_TERRACOTTA;
                default -> false;
            };
            if (matches) {
                return hitPos.immutable();
            }
        }
        return null;
    }

    /** The reference {@code BlockInteract.execute}. @return false when the block has no outline shape to hit, or vanilla refused
     *  the click before sending it. */
    private static boolean interactBlock(Minecraft client, BlockPos pos) {
        BlockHitResult hit = hitResult(client, pos);
        if (hit == null) {
            return false;
        }
        // FAIL is a click vanilla refused before sending (outside the world border): not the window's one click.
        return client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit)
                != net.minecraft.world.InteractionResult.FAIL;
    }

    private static Long borderHeldKey;
    private static long borderHeldSinceMs;

    /** True while the click on {@code pos} would be refused by the world border and the hold is under HOLD_MAX_MS. */
    private static boolean holdForBorder(Minecraft client, BlockPos pos, long now) {
        if (!com.killer560.hub.util.ShadowAssassinLeap.refuses(client, pos)) {
            if (borderHeldKey != null) {
                DoorHelpersFeature.LOGGER.info("[DoorHelpers] The world border lifted after {} ms - clicking the door at {}",
                        now - borderHeldSinceMs, pos.toShortString());
                borderHeldKey = null;
            }
            return false;
        }
        if (borderHeldKey == null || borderHeldKey != pos.asLong()) {
            borderHeldKey = pos.asLong();
            borderHeldSinceMs = now;
            DoorHelpersFeature.LOGGER.info("[DoorHelpers] The door at {} is outside the world border ({}) - click held until "
                    + "the border lifts", pos.toShortString(), com.killer560.hub.util.ShadowAssassinLeap.describe(client));
        }
        return now - borderHeldSinceMs < com.killer560.hub.util.ShadowAssassinLeap.HOLD_MAX_MS;
    }

    /** The reference {@code BlockPos.getHitResult(force = false)} (same as {@code BreakerAuraFeature.hitResult}). */
    static BlockHitResult hitResult(Minecraft client, BlockPos pos) {
        VoxelShape shape = client.level.getBlockState(pos).getShape(client.level, pos);
        if (shape.isEmpty()) {
            return null;
        }
        Vec3 eye = client.player.getEyePosition();
        Vec3 centre = shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
        Vec3 dir = centre.subtract(eye).normalize();
        Vec3 end = eye.add(dir.scale(eye.distanceTo(centre) + 1.5));
        return shape.clip(eye, end, pos);
    }
}
