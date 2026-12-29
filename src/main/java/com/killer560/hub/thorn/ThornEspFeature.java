package com.killer560.hub.thorn;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.AbstractCow;
import net.minecraft.world.entity.animal.rabbit.Rabbit;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.util.MobStyle;

/**
 * Thorn ESP during the F4/M4 boss fight: the Spirit Bear (a Player named "Spirit Bear..."), the six spirit animals
 * (matched by vanilla class) and the Spirit Bow (an armor stand, drawn as a player-sized box on the ground under it).
 * Legit: only targets in line of sight. Through Walls is cheat only ({@link ThornConfig#isThroughWalls()}).
 */
public final class ThornEspFeature {

    static final com.killer560.hub.util.StreamSafeOverlay.Key SAFE =
            com.killer560.hub.util.StreamSafeOverlay.key("Thorn ESP", com.killer560.hub.util.StreamSafeOverlay.Category.MOBS);

    /** Whether anything it draws shows through walls (cheat build options, and the glow style's outline). */
    static boolean seesThroughWalls() {
        ThornConfig cfg = ThornConfig.getInstance();
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && (cfg.isThroughWalls() || cfg.isAllMobsThroughWalls()
                || cfg.isBatsThroughWalls() || cfg.getStyle() == MobStyle.GLOW);
    }


    /** Entity id -> ARGB, rebuilt every client tick. */
    private static volatile Map<Integer, Integer> inSight = Map.of();
    private static volatile Map<Integer, Integer> targets = Map.of();
    private static volatile Map<Integer, Integer> glowTargets = Map.of();
    /** Ids in {@link #targets} that are Spirit Bow stands (drawn with the ground box). */
    private static volatile Set<Integer> bowIds = Set.of();
    /** Ids in {@link #targets} drawn through walls by the cheat-only All Mobs / Bats switches, whatever Through Walls says. */
    private static volatile Set<Integer> forcedIds = Set.of();

    private ThornEspFeature() {
    }

    public static boolean shouldGlow(Entity entity) {
        Map<Integer, Integer> targets = glowTargets; // per entity per frame: no boxed id when nothing glows
        return entity != null && !targets.isEmpty() && targets.containsKey(entity.getId())
                && !com.killer560.hub.util.HighlightSuppression.iced.test(entity);
    }

    public static Integer glowColor(Entity entity) {
        Map<Integer, Integer> targets = glowTargets;
        return entity == null || targets.isEmpty() || com.killer560.hub.util.HighlightSuppression.iced.test(entity)
                ? null : targets.get(entity.getId());
    }

    /** The Mob-style targets, drawn on their models. */
    private static final com.killer560.hub.util.ModelHighlights.Targets MODEL = com.killer560.hub.util.ModelHighlights.owner();

    static void reset() {
        MODEL.clear();
        targets = Map.of();
        glowTargets = Map.of();
        bowIds = Set.of();
        forcedIds = Set.of();
    }

    /** Called every client tick while the Thorn fight is active. */
    static void tick(Minecraft client) {
        ThornConfig cfg = ThornConfig.getInstance();
        if (client.level == null || client.player == null || !cfg.isAnyEspEnabled()) {
            if (!targets.isEmpty()) {
                reset();
            }
            return;
        }
        boolean wantBear = cfg.isBearEspEnabled();
        boolean wantMobs = cfg.isMobEspEnabled();
        boolean wantBow = cfg.isBowEspEnabled();
        boolean wantThorn = cfg.isThornEspEnabled();
        boolean throughWalls = cfg.isThroughWalls();
        boolean forceMobs = cfg.isAllMobsThroughWalls();
        boolean forceBats = cfg.isBatsThroughWalls();
        Vec3 eye = client.player.getEyePosition();
        Map<Integer, Integer> found = new LinkedHashMap<>();
        java.util.HashSet<Integer> bows = new java.util.HashSet<>();
        java.util.HashSet<Integer> forced = new java.util.HashSet<>();

        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity == client.player || entity.isRemoved()) continue;
            // Cheat: each force switch is independent of the highlights below and never waits for a line of sight.
            if (entity instanceof Bat) {
                if (forceBats && entity.isAlive() && !entity.isInvisible()) {
                    found.put(entity.getId(), cfg.getMobColor());
                    forced.add(entity.getId());
                    continue;
                }
            } else if (forceMobs && isAnyMob(entity)) {
                found.put(entity.getId(), entity instanceof Ghast ? cfg.getThornColor()
                        : entity instanceof Player ? cfg.getBearColor() : cfg.getMobColor());
                forced.add(entity.getId());
                continue;
            }
            if (entity instanceof Player) {
                if (wantBear && SpiritBearTracker.isSpiritBear(entity) && entity.isAlive() && visible(client, eye, entity, throughWalls)) {
                    found.put(entity.getId(), cfg.getBearColor());
                }
            } else if (entity instanceof ArmorStand stand) {
                if (wantBow && isSpiritBow(stand) && visible(client, eye, stand, throughWalls)) {
                    found.put(stand.getId(), cfg.getBowColor());
                    bows.add(stand.getId());
                }
            } else if (entity instanceof Ghast) {
                if (wantThorn && entity.isAlive() && visible(client, eye, entity, throughWalls)) {
                    found.put(entity.getId(), cfg.getThornColor());
                }
            } else if (wantMobs && isKnownSpiritAnimal(entity) && entity.isAlive() && !entity.isInvisible()
                    && visible(client, eye, entity, throughWalls)) {
                found.put(entity.getId(), cfg.getMobColor());
            }
        }

        // Stream Safe: what the legit build would show stays in the frame (wanted by a highlight switch and in sight).
        Map<Integer, Integer> legit = new LinkedHashMap<>();
        boolean safe = SAFE.on() && seesThroughWalls();
        if (safe) {
            for (Map.Entry<Integer, Integer> e : found.entrySet()) {
                Entity entity = client.level.getEntity(e.getKey());
                if (entity == null) continue;
                boolean wanted = entity instanceof Player ? wantBear && SpiritBearTracker.isSpiritBear(entity)
                        : entity instanceof ArmorStand ? bows.contains(e.getKey())
                        : entity instanceof Ghast ? wantThorn : wantMobs && isKnownSpiritAnimal(entity) && !entity.isInvisible();
                if (wanted && visible(client, eye, entity, false)) legit.put(e.getKey(), e.getValue());
            }
        }
        inSight = legit;
        Map<Integer, Integer> snapshot = Map.copyOf(found);
        targets = snapshot;
        bowIds = Set.copyOf(bows);
        forcedIds = Set.copyOf(forced);
        MobStyle style = cfg.getStyle();
        glowTargets = style == MobStyle.GLOW ? safe ? legit : snapshot : Map.of();
        // The Mob styles are drawn on the models (a Spirit Bow keeps its box). Under Stream Safe only a target in sight is,
        // depth tested like the legit build.
        MODEL.clear();
        if (style.model()) {
            float width = cfg.getLineWidth();
            for (Map.Entry<Integer, Integer> e : (safe ? legit : snapshot).entrySet()) {
                if (bows.contains(e.getKey())) continue;
                MODEL.put(e.getKey(), e.getValue(), style, !safe && (throughWalls || forced.contains(e.getKey())), width);
            }
        }
    }

    /** A living, visible mob that is not a bat, a stand or a player - or the Spirit Bear, which Hypixel makes a player. */
    private static boolean isAnyMob(Entity entity) {
        if (entity instanceof Player) return SpiritBearTracker.isSpiritBear(entity) && entity.isAlive();
        return entity instanceof net.minecraft.world.entity.LivingEntity && !(entity instanceof ArmorStand)
                && entity.isAlive() && !entity.isInvisible();
    }

    /** The six spirit animals by vanilla class. */
    static boolean isKnownSpiritAnimal(Entity entity) {
        return entity instanceof Wolf || entity instanceof AbstractCow || entity instanceof Bat
                || entity instanceof Rabbit || entity instanceof Chicken || entity instanceof Sheep;
    }

    private static boolean isSpiritBow(ArmorStand stand) {
        String name = ChatFormatting.stripFormatting(stand.getName().getString());
        if ("Spirit Bow".equals(name)) return true;
        var held = stand.getMainHandItem();
        if (held.isEmpty()) return false;
        String heldName = ChatFormatting.stripFormatting(held.getHoverName().getString());
        return "Bow".equals(heldName);
    }

    private static boolean visible(Minecraft client, Vec3 eye, Entity target, boolean throughWalls) {
        if (throughWalls) return true;
        BlockHitResult result = client.level.clip(new ClipContext(
                eye, target.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        return result.getType() == HitResult.Type.MISS;
    }

    static void render(LevelRenderContext context, boolean legit) {
        Map<Integer, Integer> current = legit ? inSight : targets;
        ThornConfig cfg = ThornConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        MobStyle style = cfg.getStyle();
        // Stream Safe's overlay pass: a glow or a model highlight cannot leave the frame, so the hitbox stands in there.
        boolean overlay = !legit && SAFE.on() && seesThroughWalls();
        if (current.isEmpty() || client.level == null || style == MobStyle.GLOW && !overlay || !ThornFeature.inThornBoss()) {
            return;
        }
        boolean throughWalls = cfg.isThroughWalls();
        boolean filled = style.fill;
        boolean outlined = style.outline || style == MobStyle.GLOW;
        float lineWidth = cfg.getLineWidth();
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Set<Integer> bows = bowIds;
        Set<Integer> forced = forcedIds;
        for (Map.Entry<Integer, Integer> target : current.entrySet()) {
            Entity entity = client.level.getEntity(target.getKey());
            if (entity == null || entity.isRemoved() || com.killer560.hub.util.HighlightSuppression.iced.test(entity)) continue;
            boolean bow = bows.contains(entity.getId());
            if (!bow && !overlay && !style.hitbox(entity)) continue; // drawn on its model
            AABB box;
            if (bow) {
                box = bowBox(client, entity);
            } else {
                Vec3 lerped = entity.getPosition(partialTick);
                box = entity.getBoundingBox().move(lerped.subtract(entity.position()));
            }
            boolean walls = !legit && (throughWalls || forced.contains(entity.getId()));
            if (filled) {
                ThornEspRenderer.filled(context, box, target.getValue(), walls);
            }
            if (outlined) ThornEspRenderer.outline(context, box, target.getValue(), lineWidth, walls);
        }
    }

    /** A 0.5 x 1.975 x 0.5 box on the ground under the stand (up to 4 blocks down). */
    private static AABB bowBox(Minecraft client, Entity stand) {
        BlockPos pos = stand.blockPosition();
        BlockPos ground = pos;
        for (int i = 0; i <= 4; i++) {
            BlockPos below = pos.below(i);
            if (!client.level.getBlockState(below).isAir()) {
                ground = below;
                break;
            }
        }
        return AABB.ofSize(Vec3.atCenterOf(ground).add(0.0, 1.4875, 0.0), 0.5, 1.975, 0.5);
    }
}
