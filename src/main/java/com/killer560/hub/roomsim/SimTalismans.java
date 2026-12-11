package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Autostep and Gravity Talismans on the sim host (Sim Settings, saved with the loadout), as attribute modifiers the
 * vanilla server syncs to the client's own physics, as Hypixel does: Autostep raises the step height to one full block
 * (off while sneaking), Gravity raises gravity from 0.08 to 0.2 a tick (both read off his client's ticks on Hypixel).
 */
public final class SimTalismans {

    public static final double STEP_HEIGHT = 1.0;
    public static final double GRAVITY = 0.2;
    private static final Identifier STEP_ID = Identifier.fromNamespaceAndPath("killer560smod", "sim_autostep_talisman");
    private static final Identifier GRAVITY_ID = Identifier.fromNamespaceAndPath("killer560smod", "sim_gravity_talisman");

    private SimTalismans() {
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SimTalismans::serverTick);
    }

    private static void serverTick(MinecraftServer server) {
        var owner = server.getSingleplayerProfile();
        if (owner == null) return;
        ServerPlayer sp = server.getPlayerList().getPlayer(owner.id());
        if (sp == null || !SimAbilities.simServer(sp)) return;
        set(sp, Attributes.STEP_HEIGHT, STEP_ID, SimLoadout.autostep() && !sp.isShiftKeyDown(), STEP_HEIGHT);
        set(sp, Attributes.GRAVITY, GRAVITY_ID, SimLoadout.gravity(), GRAVITY);
    }

    /** Adds or removes the modifier that brings {@code attr} to {@code value}; touches nothing when it is already right. */
    private static void set(ServerPlayer sp, Holder<Attribute> attr, Identifier id, boolean on, double value) {
        AttributeInstance inst = sp.getAttribute(attr);
        if (inst == null || inst.hasModifier(id) == on) return;
        if (on) {
            inst.addOrUpdateTransientModifier(new AttributeModifier(id, value - inst.getBaseValue(), AttributeModifier.Operation.ADD_VALUE));
        } else {
            inst.removeModifier(id);
        }
    }
}
