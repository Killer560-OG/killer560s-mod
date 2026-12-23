package com.killer560.hub.f7spots;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.Floor7Tracker;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import com.killer560.hub.witherdragons.P5State;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * The F7/M7 boss room's three spot cards, all default OFF: Last Breath Helper (the M7 dragons), Wither Aim Spots (Storm and Goldor,
 * with Storm Bow) and Standing Spots. Drawn by {@link F7SpotsRenderer}; floor, phase and dragons come from {@code DungeonState},
 * {@link Floor7Tracker} and {@code witherdragons}, no detection of its own.
 */
public final class F7SpotsFeature {

    /** How far Add Spot Where You Aim looks for a block, and how far out it saves the point when there is none. */
    private static final double AIM_REACH = 100;
    private static final double OPEN_AIR = 20;

    private F7SpotsFeature() {
    }

    public static void register() {
        StormBowFeature.register();
        P5State.trackDragons(() -> LastBreathHelperConfig.getInstance().isEnabled());
        layer("Last Breath Helper render", () -> LastBreathHelperConfig.getInstance().isEnabledRaw(), F7SpotsRenderer::dragonSpots);
        layer("Wither Aim Spots render", () -> WitherAimSpotsConfig.getInstance().isEnabledRaw(), F7SpotsRenderer::witherSpots);
        layer("Standing Spots render", () -> StandingSpotsConfig.getInstance().isEnabledRaw(), F7SpotsRenderer::standingSpots);
    }

    private static void layer(String name, BooleanSupplier on, BiConsumer<LevelRenderContext, LocalPlayer> draw) {
        LevelRenderEvents.COLLECT_SUBMITS.register(FeatureGuard.collectFeatures(FeatureBits.register(name, on), context -> {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && SkyblockGate.allows() && Floor7Tracker.inF7Boss()) {
                draw.accept(context, player);
            }
        }));
    }

    /** Saves the point he aims at for the dragon phase and his class. */
    public static void addDragonSpot() {
        LastBreathHelperConfig cfg = LastBreathHelperConfig.getInstance();
        boolean here = Floor7Tracker.inF7Boss() && F7SpotsRenderer.currentPhase() == Floor7Tracker.Phase.P5;
        addAimSpot("Last Breath Helper", cfg.spots(), cfg::save, here ? AimSituation.ANY : null,
                "Do this in the M7 dragon fight: aim at the point, then press Add Spot Where You Aim.");
    }

    /** Saves the point he aims at for the wither he is fighting and his class. */
    public static void addWitherSpot() {
        WitherAimSpotsConfig cfg = WitherAimSpotsConfig.getInstance();
        AimSituation wither = Floor7Tracker.inF7Boss() ? AimSituation.of(F7SpotsRenderer.currentPhase()) : AimSituation.ANY;
        addAimSpot("Wither Aim Spots", cfg.spots(), cfg::save, wither == AimSituation.ANY ? null : wither,
                "Do this while you fight Maxor, Storm, Goldor or Necron: aim at the point, then press Add Spot Where You Aim.");
    }

    /** {@code situation} null: he is not where this card's spots are, so {@code how} is said and nothing saved. */
    private static void addAimSpot(String card, SpotList<AimSpot> spots, Runnable save, AimSituation situation, String how) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || situation == null) {
            ModChat.send(card, ModChat.text(how));
            return;
        }
        HitResult hit = player.pick(AIM_REACH, 1f, false);
        Vec3 at = hit.getType() == HitResult.Type.MISS
                ? player.getEyePosition().add(player.getLookAngle().scale(OPEN_AIR)) : hit.getLocation();
        DungeonClass self = P5State.selfClass();
        int n = spots.all().size() + 1;
        spots.add(new AimSpot(round(at.x), round(at.y), round(at.z), "Aim " + n, situation,
                self == null ? AimSpot.ANY_CLASS : self.name(), 0));
        save.run();
        ModChat.send(card, ModChat.text("Saved Aim " + n + " at "),
                ModChat.value(String.format(Locale.US, "%.2f, %.2f, %.2f", at.x, at.y, at.z)),
                ModChat.dim(" (" + (situation == AimSituation.ANY ? "" : situation.label + ", ")
                        + (self == null ? "every class" : self.displayName()) + ")"));
    }

    /** Saves the block he stands on for the phase and floor he is on. */
    public static void addStandingSpot() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !Floor7Tracker.inF7Boss()) {
            ModChat.send("Standing Spots", ModChat.text("Do this in the F7 or M7 boss room: stand on the spot, then press Add Spot Here."));
            return;
        }
        StandingSpotsConfig cfg = StandingSpotsConfig.getInstance();
        BlockPos pos = player.blockPosition();
        String phase = F7SpotsRenderer.currentPhase().name();
        String floor = DungeonState.getFloor();
        int n = cfg.spots().all().size() + 1;
        cfg.spots().add(new WalkWaypoint(pos.getX(), pos.getY(), pos.getZ(), "Spot " + n, 0, phase,
                floor == null ? WalkWaypoint.BOTH_FLOORS : floor.toUpperCase(Locale.ROOT)));
        cfg.save();
        ModChat.send("Standing Spots", ModChat.text("Saved Spot " + n + " at "),
                ModChat.value(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()),
                ModChat.dim(" (" + phase + (floor == null ? "" : ", " + floor) + ")"));
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
