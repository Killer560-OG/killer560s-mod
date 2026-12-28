package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Auto Secret's wither door click: one right click on the door's lock block sent the way the mod's other world clicks are (START_CLIENT_TICK, body turned a tick before with the camera held, a real surface point within reach, through {@link ActionGate}).
 * A hotbar Wither Key item (only the sim has one) is selected first. With a team key (or the blood door) it is a LEFT click instead, which opens a door with any item: no slot change.
 */
final class WitherDoorOpener {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final String WITHER_KEY_ID = "WITHER_KEY";
    private static final BodyAim BODY = new BodyAim(() -> { });

    private enum Step { IDLE, AIM, CLICK }

    private static Step step = Step.IDLE;
    private static BlockPos lock;
    /** The door is the blood door: no wither key item is selected for it (the blood key is the team's, not an item). */
    private static boolean blood;
    /** This click is a LEFT click (a dig START): a door opens on one with any item held. */
    private static boolean left;
    private static String lastResult;
    /** When the world border began refusing the pending click (ms), or -1. */
    private static long borderHeldSinceMs = -1;
    /** Times the pending click turned again because the heard look no longer met the door. */
    private static int reaims;

    private WitherDoorOpener() {
    }

    static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("WitherDoorOpener.tick", WitherDoorOpener::tick));
    }

    /**
     * Asks for one click on {@code lockBlock}, sent over the next two START ticks; {@code bloodDoor} clicks the blood
     * door, holding whatever is in hand.
     */
    static void click(BlockPos lockBlock, boolean bloodDoor) {
        lock = lockBlock;
        blood = bloodDoor;
        step = Step.AIM;
        lastResult = null;
        borderHeldSinceMs = -1;
        reaims = 0;
    }

    /** Body and camera onto the door now (the arrival tick), unless the look the server heard already strikes it. */
    static void face(BlockPos lockBlock) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || com.killer560.hub.util.DigAim.heardLookStrikes(player, lockBlock)) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = BlockHits.surface(client.level, lockBlock, eye);
        if (hit != null) {
            aim(player, eye, hit);
        }
    }

    private static void aim(LocalPlayer player, Vec3 eye, BlockHitResult hit) {
        Vec3 d = hit.getLocation().subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        BODY.turnToShown(player, yaw, Mth.clamp(pitch, -90f, 90f));
    }

    static void cancel() {
        step = Step.IDLE;
        lock = null;
    }

    static boolean isBusy() {
        return step != Step.IDLE;
    }

    /** Why the last click was not sent, or null. */
    static String lastResult() {
        return lastResult;
    }

    /**
     * True when the team has a wither key: {@link com.killer560.hub.doorkeys.DungeonKeys} (the sidebar's count, else the
     * pickup / door chat lines - keys are the team's on Hypixel), or a key item in the hotbar (the sim's old key).
     */
    static boolean haveKey(LocalPlayer player) {
        return com.killer560.hub.doorkeys.DungeonKeys.witherKeys() > 0 || keySlot(player) >= 0;
    }

    private static int keySlot(LocalPlayer player) {
        if (player == null) {
            return -1;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (WITHER_KEY_ID.equals(ItemIdentity.skyblockId(player.getInventory().getItem(slot)))) {
                return slot;
            }
        }
        return -1;
    }

    /** SkyBlock items whose right click does something of its own (teleports, abilities, menus). */
    private static final java.util.Set<String> ACTIVE_ITEMS = java.util.Set.of("ASPECT_OF_THE_VOID", "ASPECT_OF_THE_END",
            "ETHERWARP_CONDUIT", "HYPERION", "ASTRAEA", "SCYLLA", "VALKYRIE", "NECRON_BLADE", "BAT_WAND", "STARRED_BAT_WAND",
            "SKYBLOCK_MENU", "INFINITE_SUPERBOOM_TNT", "SUPERBOOM_TNT", "BONZO_STAFF", "STARRED_BONZO_STAFF", "JERRY_STAFF",
            "ICE_SPRAY_WAND", "STARRED_ICE_SPRAY_WAND", "GYROKINETIC_WAND", "DUNGEONBREAKER", "SPRING_BOOTS",
            "GRAPPLING_HOOK", "TERMINATOR", "LAST_BREATH", "JUJU_SHORTBOW", "INK_WAND", "SOUL_WHIP", "FLOWER_OF_TRUTH");

    /**
     * The hotbar slot to click a door with when there is no key item: an empty hand first (the selected slot if it is
     * empty, else the first empty one) - the list below cannot know every ability - then the selected slot if it holds
     * nothing on {@link #ACTIVE_ITEMS}, then any such slot. -1 = keep the hand (every slot is an ability item).
     */
    private static int quietSlot(LocalPlayer player) {
        int selected = player.getInventory().getSelectedSlot();
        if (player.getInventory().getItem(selected).isEmpty()) {
            return selected;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (player.getInventory().getItem(slot).isEmpty()) {
                return slot;
            }
        }
        if (quiet(player, selected)) {
            return selected;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (quiet(player, slot)) {
                return slot;
            }
        }
        LOGGER.warn("[AutoSecret] every hotbar slot holds an ability item - clicking the door with the one in hand");
        return -1;
    }

    private static boolean quiet(LocalPlayer player, int slot) {
        var stack = player.getInventory().getItem(slot);
        if (stack.isEmpty()) {
            return true;
        }
        String id = ItemIdentity.skyblockId(stack);
        return id != null && !ACTIVE_ITEMS.contains(id);
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        BODY.tick(player, step == Step.CLICK);
        if (step == Step.IDLE || player == null || client.level == null || client.gameMode == null) {
            if (player == null) {
                step = Step.IDLE;
            }
            return;
        }
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = BlockHits.surface(client.level, lock, eye);
        double reach = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_REACH;
        if (hit == null || BlockHits.boxDistanceSq(eye, lock) > reach * reach) {
            fail(hit == null ? "the door block has no surface (already open?)" : "the door is out of reach");
            return;
        }
        if (step == Step.AIM) {
            // A left click opens the door with whatever is in hand, so it needs no slot change and, when the look the server already heard strikes the door (util/DigAim, GrimAC RotationBreak),
             // no turn tick: it goes now. Not with a Dungeonbreaker in hand or with only the sim's key item.
            left = (blood || com.killer560.hub.doorkeys.DungeonKeys.witherKeys() > 0)
                    && !"DUNGEONBREAKER".equals(ItemIdentity.skyblockId(player.getMainHandItem()));
            if (!left || !com.killer560.hub.util.DigAim.heardLookStrikes(player, lock)) {
                // Tick t: the slot (right click only) and the body's facing; this tick's movement packet reports it.
                // The key item when there is one (the sim's); otherwise a hand that does nothing on a right click (an Aspect of the Void would teleport; Hypixel's abilities fire on a block click too).
                int slot = left ? -1 : blood ? -1 : keySlot(player);
                if (!left && slot < 0) {
                    slot = quietSlot(player);
                }
                if (slot >= 0) {
                    com.killer560.hub.util.HotbarSelect.select(client, player, slot);
                }
                aim(player, eye, hit);
                step = Step.CLICK;
                return;
            }
            step = Step.CLICK;
        }
        // Tick t+1 (t for a left click on the heard look): at the START, before this tick's movement packet; the body
        // still faces the point.
        // A warp that landed since the aim leaves the heard look missing the door (GrimAC RotationPlace): aim again first.
        if (reaims < 2 && !com.killer560.hub.util.DigAim.heardLookStrikes(player, lock)) {
            reaims++;
            aim(player, eye, hit);
            return;
        }
        // A Shadow Assassin's leap puts the door outside the client's world border and vanilla drops the click unsent (util/ShadowAssassinLeap): held (still busy) until the border lifts, up to HOLD_MAX_MS.
        long nowMs = System.currentTimeMillis();
        if (com.killer560.hub.util.ShadowAssassinLeap.refuses(client, lock)) {
            if (borderHeldSinceMs < 0) {
                borderHeldSinceMs = nowMs;
                LOGGER.info("[AutoSecret] the {} door at {} is outside the world border ({}) - click held until the border "
                        + "lifts", blood ? "blood" : "wither", lock.toShortString(),
                        com.killer560.hub.util.ShadowAssassinLeap.describe(client));
            }
            if (nowMs - borderHeldSinceMs < com.killer560.hub.util.ShadowAssassinLeap.HOLD_MAX_MS) {
                return;
            }
        } else if (borderHeldSinceMs >= 0) {
            LOGGER.info("[AutoSecret] the world border lifted after {} ms - clicking the door", nowMs - borderHeldSinceMs);
            borderHeldSinceMs = -1;
        }
        if (!ActionGate.tryAct(left ? ActionGate.Actor.DOOR_TAP : ActionGate.Actor.DOOR_OPENER)) {
            return; // the same click goes on the next tick the gate allows
        }
        if (left) {
            if (!com.killer560.hub.util.DigWindow.mayDigOrHold(lock)) {
                return; // a dig already went this server tick (GrimAC MultiBreak): next tick
            }
            com.killer560.hub.util.BoomTap.atMove(client, player, lock, hit.getDirection());
            LOGGER.info("[AutoSecret] left-clicked the {} door at {} (face {})", blood ? "blood" : "wither",
                    lock.toShortString(), hit.getDirection());
            step = Step.IDLE;
            return;
        }
        com.killer560.hub.util.ActionGate.holdHisUse(client);
        if (client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit) == net.minecraft.world.InteractionResult.FAIL) {
            fail("refused client-side before sending (outside the world border)");
            return;
        }
        com.killer560.hub.compat.McCompat.swingUse(player);
        LOGGER.info("[AutoSecret] right-clicked the {} door at {} (face {}, from {})", blood ? "blood" : "wither",
                lock.toShortString(),
                hit.getDirection(), String.format(java.util.Locale.US, "%.2f %.2f %.2f", eye.x, eye.y, eye.z));
        step = Step.IDLE;
    }

    private static void fail(String why) {
        lastResult = why;
        LOGGER.info("[AutoSecret] wither door click not sent: {}", why);
        step = Step.IDLE;
    }
}
