package com.killer560.hub.bosssim;

import com.killer560.hub.roomsim.SimState;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.UUID;

/**
 * A sim terminal takes a click when the client makes it, so nothing that drops the packet on its way out, and no body in
 * the line (a teammate, Goldor), eats it. The packet stays the normal way in: this one waits {@link #WAIT} server ticks
 * and acts only if the packet never reached the terminal. Singleplayer sim only.
 */
final class BossTermClicks {

    private static final Logger LOGGER = ModLog.get("killer560smod-bosssim");
    private static final int WAIT = 4;

    /** Server thread. */
    private static BossStations.Station wanted;
    private static ServerPlayer by;
    private static int due;
    /** The last packet click: it can be handled before the client's own ask for the same click runs. */
    private static BossStations.Station heard;
    private static int heardAt;

    private BossTermClicks() {
    }

    static void register() {
        // Ahead of every default listener: one that answers anything but PASS ends the event there.
        UseEntityCallback.EVENT.addPhaseOrdering(BossSim.FIRST, Event.DEFAULT_PHASE);
        AttackEntityCallback.EVENT.addPhaseOrdering(BossSim.FIRST, Event.DEFAULT_PHASE);
        UseEntityCallback.EVENT.register(BossSim.FIRST, (player, level, hand, entity, hit) -> client(player, level, hand, entity));
        AttackEntityCallback.EVENT.register(BossSim.FIRST, (player, level, hand, entity, hit) -> client(player, level, hand, entity));
        ServerTickEvents.END_SERVER_TICK.register(BossTermClicks::tick);
    }

    /** The packet reached the terminal: nothing left to stand in for. Server thread. */
    static void arrived(BossStations.Station term, MinecraftServer server) {
        heard = term;
        heardAt = server.getTickCount();
        if (wanted == term) {
            wanted = null;
        }
    }

    private static InteractionResult client(Player player, Level level, InteractionHand hand, Entity target) {
        Minecraft mc = Minecraft.getInstance();
        if (level.isClientSide() && hand == InteractionHand.MAIN_HAND && player == mc.player && active(mc)) {
            Entity stand = target instanceof ArmorStand ? target
                    : target instanceof Player || target instanceof WitherBoss ? behind(mc.player) : null;
            if (stand != null) {
                MinecraftServer server = mc.getSingleplayerServer();
                int id = stand.getId();
                UUID who = player.getUUID();
                server.execute(() -> want(server, who, id));
            }
        }
        return InteractionResult.PASS;
    }

    /** His own sim world only, never a server. A Blink of ours holds packets on purpose: nothing may reach past it. */
    static boolean active(Minecraft mc) {
        return SimState.canAct(mc) && !mc.player.isSpectator()
                && !com.killer560.hub.pathfinding.MoveHooks.blinkHolding.getAsBoolean();
    }

    /** The terminal stand he is looking at through a body, within reach and with no block in the way. */
    private static ArmorStand behind(LocalPlayer p) {
        Vec3 eye = p.getEyePosition();
        Vec3 end = eye.add(p.getViewVector(1f).scale(p.entityInteractionRange()));
        ArmorStand best = null;
        Vec3 at = null;
        for (ArmorStand s : p.level().getEntitiesOfClass(ArmorStand.class, new AABB(eye, end).inflate(1))) {
            String name = s.getCustomName() == null ? "" : ChatFormatting.stripFormatting(s.getCustomName().getString());
            if (!"Inactive Terminal".equals(name) && !"CLICK HERE".equals(name)) {
                continue;
            }
            Vec3 hit = s.getBoundingBox().clip(eye, end).orElse(null);
            if (hit != null && (at == null || eye.distanceToSqr(hit) < eye.distanceToSqr(at))) {
                best = s;
                at = hit;
            }
        }
        if (at == null || p.level().clip(new ClipContext(eye, at, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p))
                .getType() != HitResult.Type.MISS) {
            return null;
        }
        return best;
    }

    private static void want(MinecraftServer server, UUID who, int id) {
        ServerPlayer sp = server.getPlayerList().getPlayer(who);
        if (sp == null || !BossSim.serverOk(sp)) {
            return;
        }
        Entity e = sp.level().getEntity(id);
        BossStations.Station term = e == null ? null : BossStations.terminalOf(e);
        if (term != null && wanted != term && (heard != term || Math.abs(server.getTickCount() - heardAt) > 1)
                && sp.isWithinEntityInteractionRange(e.getBoundingBox(), 3.0)) {
            wanted = term;
            by = sp;
            due = server.getTickCount() + WAIT;
        }
    }

    private static void tick(MinecraftServer server) {
        // A count far from due belongs to a world that has since closed.
        if (wanted == null || Math.abs(due - server.getTickCount()) <= WAIT && server.getTickCount() < due) {
            return;
        }
        BossStations.Station term = wanted;
        wanted = null;
        if (by.level().getServer() == server && BossSim.serverOk(by)) {
            LOGGER.info("[BossSim] S{} {} click taken from the client: its packet never arrived", term.section(), term.label());
            BossSim.clickTerminal(by, term, InteractionHand.MAIN_HAND);
        }
    }
}
