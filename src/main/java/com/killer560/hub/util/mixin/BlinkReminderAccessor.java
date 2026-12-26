package com.killer560.hub.util.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Vanilla's position reminder count (a still player resends his position every 20 ticks), see BlinkCharge#dropStash. */
@Mixin(LocalPlayer.class)
public interface BlinkReminderAccessor {

    @Accessor("positionReminder")
    int killer560$positionReminder();

    @Accessor("positionReminder")
    void killer560$setPositionReminder(int ticks);

    /** The yaw the last movement packet reported (util/PlaceRotationGuard#beforeUse). */
    @Accessor("yRotLast")
    float killer560$yRotLast();

    @Accessor("xRotLast")
    float killer560$xRotLast();

    /** What vanilla believes the server last heard (invwalk/InventoryWalkFeature#standUpForMenu). */
    @Accessor("lastSentInput")
    void killer560$setLastSentInput(net.minecraft.world.entity.player.Input input);

    /** Whether vanilla believes the server last heard a sprint (invwalk/InventoryWalkFeature#holdForWalk). */
    @Accessor("wasSprinting")
    boolean killer560$wasSprinting();
}
