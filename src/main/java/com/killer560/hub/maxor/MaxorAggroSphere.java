package com.killer560.hub.maxor;

import com.killer560.hub.cheatutils.WitherEspFeature;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Aggro Sphere (maxoraggro-1201): in F7/M7 Phase 1 Maxor takes aggro on whoever stands closest, so a see-through sphere
 * around him whose radius reaches the closest player is the aggro boundary: step inside and you take it. While YOU are the
 * closest, the sphere reaches the 2nd closest instead (your margin before someone else takes it) and uses its own color;
 * alone (solo, the sim) it reaches you.
 * Render only, nothing is sent. The boss and the party list are found on the tick (every {@link #RESCAN_TICKS}); the
 * frame only measures distances on interpolated positions, with no allocation, and the sphere's trig is cached in
 * {@link WorldRenderUtils#renderFilledSphere}. Drawn only in Phase 1 ({@link MaxorCrystalsFeature#inP1}); the refs
 * drop the tick the phase ends or the world changes.
 */
public final class MaxorAggroSphere {

    private static final int RESCAN_TICKS = 10;
    private static final float ALPHA = 0.18f;
    /** Amber's accent, which {@link ThemeAccent#accent} swaps for the active menu theme's. */
    private static final int AMBER = 0xFFCC6600;

    private static WitherBoss boss;
    private static final List<Player> PLAYERS = new ArrayList<>();
    private static ClientLevel levelSeen;
    private static int ticks;
    private static long framesDrawn;
    private static double lastRadius;
    private static boolean lastSelfClosest;

    private MaxorAggroSphere() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("MaxorAggroSphere.tick", MaxorAggroSphere::tick));
        LevelRenderEvents.COLLECT_SUBMITS.register(FeatureGuard.collectFeatures(
                FeatureBits.register("Maxor Aggro Sphere render", () -> MaxorConfig.getInstance().getAggroSphereRaw()),
                MaxorAggroSphere::render));
    }

    private static void clear() {
        boss = null;
        PLAYERS.clear();
        levelSeen = null;
    }

    private static void tick(Minecraft mc) {
        if (boss == null && PLAYERS.isEmpty() && !MaxorConfig.getInstance().getAggroSphereRaw()) return;
        if (mc.level == null || mc.player == null || !MaxorConfig.getInstance().isAggroSphereEnabled()
                || !MaxorCrystalsFeature.inP1()) {
            clear();
            return;
        }
        boolean fresh = mc.level != levelSeen;
        levelSeen = mc.level;
        if (!fresh && boss != null && !boss.isRemoved() && ++ticks % RESCAN_TICKS != 0) return;
        WitherBoss best = null;
        boolean bestNamed = false;
        double bestD = Double.MAX_VALUE;
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof WitherBoss w) || !WitherEspFeature.isRealWither(w)) continue;
            boolean named = w.getName().getString().contains("Maxor");
            double d = w.distanceToSqr(mc.player);
            if (named != bestNamed ? named : d < bestD) {
                best = w;
                bestNamed = named;
                bestD = d;
            }
        }
        boss = best;
        PLAYERS.clear();
        if (best == null) return;
        for (Player p : mc.level.players()) {
            if (p == mc.player || com.killer560.hub.util.PlayerKind.isPersonId(p.getUUID()) && p.isAlive() && !PartyTracker.isDead(p.getGameProfile().name())) {
                PLAYERS.add(p);
            }
        }
    }

    private static void render(LevelRenderContext context) {
        WitherBoss b = boss;
        Minecraft mc = Minecraft.getInstance();
        if (b == null || b.isRemoved() || mc.player == null || !SkyblockGate.allows()) return;
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double cx = Mth.lerp(pt, b.xo, b.getX()), cy = Mth.lerp(pt, b.yo, b.getY()), cz = Mth.lerp(pt, b.zo, b.getZ());
        double near = Double.MAX_VALUE, second = Double.MAX_VALUE;
        boolean nearIsMe = false;
        // Measured per frame from interpolated feet positions, so the sphere moves smoothly instead of stepping per tick.
        for (int i = 0; i < PLAYERS.size(); i++) {
            Player p = PLAYERS.get(i);
            double dx = Mth.lerp(pt, p.xo, p.getX()) - cx, dy = Mth.lerp(pt, p.yo, p.getY()) - cy, dz = Mth.lerp(pt, p.zo, p.getZ()) - cz;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < near) {
                second = near;
                near = d;
                nearIsMe = p == mc.player;
            } else if (d < second) {
                second = d;
            }
        }
        // Alone there is no 2nd closest: the sphere reaches you, the one Maxor aggros.
        double d2 = nearIsMe && second != Double.MAX_VALUE ? second : near;
        if (d2 == Double.MAX_VALUE) return; // you are not in the list yet
        double radius = Math.sqrt(d2);
        if (radius <= 0.05) return;
        MaxorConfig cfg = MaxorConfig.getInstance();
        int argb = nearIsMe ? cfg.getAggroSelfColor() : cfg.isAggroTheme() ? ThemeAccent.accent(AMBER) : cfg.getAggroColor();
        float[] c = WorldRenderUtils.argbToFloats(argb);
        WorldRenderUtils.renderFilledSphere(context, new Vec3(cx, cy, cz), radius, 16, 32, c[0], c[1], c[2], ALPHA,
                cfg.isAggroThroughWalls());
        framesDrawn++;
        lastRadius = radius;
        lastSelfClosest = nearIsMe;
    }

    /** Test hooks: frames the sphere was drawn, its last radius and whether it was the "you are closest" one. */
    public static long framesDrawn() { return framesDrawn; }
    public static double lastRadius() { return lastRadius; }
    public static boolean lastSelfClosest() { return lastSelfClosest; }
}
