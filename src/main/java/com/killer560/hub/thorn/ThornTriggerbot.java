package com.killer560.hub.thorn;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Thorn Triggerbot (cheat only): in the Thorn fight with the Tribal Spear in hand it holds the use key, so vanilla
 * sends the throws and this class sends nothing. With "Only When Aimed" it holds only while the crosshair line meets
 * Thorn with no BLOCK in front (mobs in the way do not count). It releases only a hold it made itself.
 */
public final class ThornTriggerbot {

    static final String TRIBAL_SPEAR_ID = "TRIBAL_SPEAR";
    private static final double AIM_DISTANCE = 128.0;

    private static boolean holding = false;
    private static int ticksHeld = 0;

    private ThornTriggerbot() {
    }

    /** {@code active} is "in the Thorn fight". */
    static void tick(Minecraft client, boolean active) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return;
        LocalPlayer player = client.player;
        boolean want = active && player != null && client.level != null && com.killer560.hub.util.ModScreens.automationMayRun(client)
                && ThornConfig.getInstance().isTriggerbotEnabled() && !player.isDeadOrDying()
                && TRIBAL_SPEAR_ID.equals(ItemIdentity.skyblockId(player.getMainHandItem()))
                && (!ThornConfig.getInstance().isTriggerbotAimed() || aimedAtThorn(client, player));
        if (want) {
            if (!holding) {
                if (client.options.keyUse.isDown()) {
                    return; // he is holding it himself: leave his key alone
                }
                holding = true;
            }
            client.options.keyUse.setDown(true);
            ticksHeld++;
        } else {
            release(client);
        }
    }

    static void release(Minecraft client) {
        if (holding) {
            holding = false;
            client.options.keyUse.setDown(false);
        }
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
            if (hit == null) continue;
            HitResult wall = client.level.clip(new ClipContext(eyes, hit, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, player));
            if (wall.getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }
}
