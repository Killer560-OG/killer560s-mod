package com.killer560.hub.thorn;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.islands.Islands;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModScreens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Thorn Triggerbot (cheat only): in the Thorn fight with the Tribal Spear in hand it holds the use key while the
 * crosshair line meets Thorn with no block in front (mobs in the way do not count), so vanilla sends the throws and this
 * class sends nothing. It releases only a hold it made itself.
 */
public final class ThornTriggerbot {

    static final String TRIBAL_SPEAR_ID = "TRIBAL_SPEAR";
    private static final double AIM_DISTANCE = 128.0;

    private static boolean holding = false;
    private static int ticksHeld = 0;

    private ThornTriggerbot() {
    }

    /** At the START of the tick, before vanilla reads the key: the look judged here is the look a throw goes out with. */
    static void tick(Minecraft client) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return;
        KeyMapping use = client.options.keyUse;
        if (wanted(client)) {
            if (!holding && use.isDown()) return; // he is holding it himself: leave his key alone
            holding = true;
            press(use, true);
            ticksHeld++;
        } else if (holding) {
            holding = false;
            // A press he made during the hold stays his, but not under a screen, which takes the release of his button.
            press(use, McCompat.screen(client) == null && Islands.physical(client, use));
        }
    }

    /** With the game's Use Item option on Toggle, setDown(true) flips the key and setDown(false) does nothing. */
    private static void press(KeyMapping use, boolean down) {
        use.setDown(down);
        if (use.isDown() != down) use.setDown(true);
    }

    private static boolean wanted(Minecraft client) {
        LocalPlayer player = client.player;
        return player != null && client.level != null && ThornConfig.getInstance().isTriggerbotEnabled()
                && ThornFeature.inThornBoss() && ModScreens.automationMayRun(client) && !MacroStop.emergencyHeld()
                && !player.isDeadOrDying() && TRIBAL_SPEAR_ID.equals(ItemIdentity.skyblockId(heldThisTick(client, player)))
                && aimedAtThorn(client, player);
    }

    /** What a use in this tick is made with: vanilla takes a queued hotbar key first. */
    private static ItemStack heldThisTick(Minecraft client, LocalPlayer player) {
        for (int i = 8; i >= 0; i--) {
            if (ActionGate.hisClickQueued(client.options.keyHotbarSlots[i])) return player.getInventory().getItem(i);
        }
        return player.getMainHandItem();
    }

    /** For the testkit: whether the use key is held now, and total ticks held. */
    public static boolean isHolding() { return holding; }

    public static int ticksHeld() { return ticksHeld; }

    /** The crosshair line meets Thorn's box with no block in between; entities in between are ignored. */
    static boolean aimedAtThorn(Minecraft client, LocalPlayer player) {
        Vec3 eyes = player.getEyePosition(1.0f);
        Vec3 end = eyes.add(player.getViewVector(1.0f).scale(AIM_DISTANCE));
        for (Entity e : client.level.entitiesForRendering()) {
            if (!(e instanceof Ghast) || !e.isAlive()) continue;
            AABB box = e.getBoundingBox();
            Vec3 hit = box.contains(eyes) ? eyes : box.clip(eyes, end).orElse(null);
            if (hit != null && client.level.clip(new SpearLine(eyes, hit, player)).getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    /** Only a block with a collision counts (not a sapling), by its drawn shape: a wall collides half a block above its top. */
    private static final class SpearLine extends ClipContext {
        SpearLine(Vec3 from, Vec3 to, Entity thrower) {
            super(from, to, Block.OUTLINE, Fluid.NONE, thrower);
        }

        @Override
        public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            return state.getCollisionShape(level, pos).isEmpty() ? Shapes.empty() : super.getBlockShape(state, level, pos);
        }
    }
}
