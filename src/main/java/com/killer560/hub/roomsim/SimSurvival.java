package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The parts of survival mode that get in the way of practicing, taken back out: no fall damage, flight on demand, and
 * death turned into a trip back to the middle of the room. The death is canceled rather than respawned, because a
 * respawn would move him to the world spawn and break the run's own state.
 */
public final class SimSurvival {

    /** Where to put him back. Set when a room is built, so it is always the room he is actually in. */
    private static BlockPos homePoint;

    private SimSurvival() {
    }

    /** Remembered by the builder once it knows where the room's floor is. */
    public static void setHome(BlockPos pos) { homePoint = pos == null ? null : pos.immutable(); }

    private static int deaths;

    /** Deaths that sent a player home (a test hook: a save does not count). */
    public static int deaths() { return deaths; }

    public static void register() {
        // No fall damage: checked per damage rather than resetting fallDistance, so the landing, sound and animation stay as they were.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!(entity instanceof ServerPlayer) || !SimState.isActive()) return true;
            // The whole fall and fire TAGS rather than DamageTypes.FALL alone: IS_FIRE carries lava and IS_FALL is the set vanilla's FALL_DAMAGE rule switches off; drowning too. SimWorld.freezeWorld turns the game rules off as well.
            return !source.is(net.minecraft.tags.DamageTypeTags.IS_FALL)
                    && !source.is(net.minecraft.tags.DamageTypeTags.IS_FIRE)
                    && !source.is(net.minecraft.tags.DamageTypeTags.IS_DROWNING);
        });

        // Put the flames out too: lava still sets him alight, and a screen of fire is the damage's noise without the damage.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!SimState.isActive()) return;
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if (sp.isOnFire()) {
                    sp.clearFire();
                }
                // The sim runs on EASY (SimWorld), where hunger drains; a long practice must not lose sprint to an empty food bar.
                if (sp.getFoodData().getFoodLevel() < 20) {
                    sp.getFoodData().eat(20, 1.0f);
                }
            }
        });

        // Death goes back to the middle of the room instead of to a respawn screen.
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            // NOT a miniboss: SimMiniboss places them as ServerPlayers, which must be able to die.
            if (!(entity instanceof ServerPlayer player) || SimMiniboss.isPlaced(entity) || !SimState.isActive()) return true;
            // A mask or the Phoenix pet saves him in place; only an unsaved death goes home below.
            if (SimMasks.saveFromDeath(player)) return false;
            deaths++;
            player.setHealth(player.getMaxHealth());
            player.getFoodData().eat(20, 1.0f);
            player.clearFire();
            player.fallDistance = 0;
            BlockPos home = homePoint;
            if (home != null && player.level() instanceof ServerLevel level) {
                SimArrival.place(player, level, home.getX() + 0.5, home.getY(), home.getZ() + 0.5,
                        player.getYRot(), player.getXRot());
            }
            // What killed him, in the log: a death mid-puzzle sent him back with no word of why.
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info("Sim: {} died at {} ({}, {} damage) - back to {}",
                    player.getName().getString(), player.blockPosition().toShortString(), source.getMsgId(), amount,
                    home == null ? "nowhere" : home.toShortString());
            // A death in a started run counts for the team and for him (Skill's -2), co-op guests too.
            if (SimRun.hasStarted()) SimScore.died(player.getUUID());
            if (SimCoop.isHost(player)) {
                ModChat.send("Sim", ModChat.dim("back to the middle of the room"));
            } else {
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("back to the middle of the room")
                        .withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            return false;
        });

        // Flight is re-asserted: the server resets abilities on respawn and dimension change.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!flying && GUEST_FLY.isEmpty() || !SimState.isActive()) return;
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                if ((flying || GUEST_FLY.contains(sp.getUUID())) && !sp.getAbilities().mayfly) {
                    sp.getAbilities().mayfly = true;
                    sp.onUpdateAbilities();
                }
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
                // Sim-only, like /map: an ungated /fly would claim the name on Hypixel.
                dispatcher.register(ClientCommands.literal("fly")
                        .requires(src -> SimState.canAct(Minecraft.getInstance()))
                        .executes(ctx -> {
                            toggle();
                            return 1;
                        })));
    }

    private static boolean flying;
    /** Co-op guests who asked for flight for themselves (server thread); cleared with the sim. */
    private static final java.util.Set<java.util.UUID> GUEST_FLY = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Server thread: flight on or off for one player only (a co-op guest's request). */
    static void setFlight(ServerPlayer sp, boolean on) {
        if (on) GUEST_FLY.add(sp.getUUID()); else GUEST_FLY.remove(sp.getUUID());
        sp.getAbilities().mayfly = on || flying;
        if (!sp.getAbilities().mayfly) sp.getAbilities().flying = false;
        sp.onUpdateAbilities();
    }

    private static void toggle() {
        Minecraft client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null) return;
        flying = !flying;
        boolean on = flying;
        server.execute(() -> {
            for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                sp.getAbilities().mayfly = on;
                if (!on) {
                    // Dropped as well as disallowed, or he stays hovering with no way down.
                    sp.getAbilities().flying = false;
                }
                sp.onUpdateAbilities();
            }
        });
        ModChat.send("Sim", ModChat.text("Flight "), ModChat.value(on ? "ON" : "OFF"));
    }

    /** Turns flight back off and forgets the room, for leaving the sim. */
    public static void reset() {
        flying = false;
        GUEST_FLY.clear();
        homePoint = null;
    }
}
