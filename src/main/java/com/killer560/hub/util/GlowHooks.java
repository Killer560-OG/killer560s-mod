package com.killer560.hub.util;

import java.util.function.Function;
import java.util.function.Predicate;

import net.minecraft.world.entity.Entity;

/**
 * The vanilla glow outline our highlights force (util/mixin GlowMinecraftMixin, GlowEntityMixin), asked in one fixed
 * order: Dungeon Mob Highlight, Commission Mobs, then Hide Glow Outlines, then Thorn ESP. Hide Glow Outlines hides
 * Thorn ESP's glow, as it did when Thorn had its own pair of mixins. A module sets its slot; a jar without it keeps the no-op.
 */
public final class GlowHooks {

    public static volatile Predicate<Entity> mobGlow = e -> false;
    public static volatile Function<Entity, Integer> mobColor = e -> null;
    public static volatile Predicate<Entity> thornGlow = e -> false;
    public static volatile Function<Entity, Integer> thornColor = e -> null;

    private GlowHooks() {
    }

    /** Per entity per frame. */
    public static boolean glows(Entity entity, boolean vanilla) {
        boolean hidden = HighlightSuppression.hides();
        if (!hidden && (mobGlow.test(entity) || MiningHooks.shouldGlow.test(entity))) {
            return true;
        }
        if (com.killer560.hub.objecthider.ObjectHiderConfig.getInstance().isNoGlow()) {
            return false;
        }
        return vanilla || !hidden && thornGlow.test(entity);
    }

    /** Per glowing entity per frame: the outline's RGB. */
    public static int color(Entity entity, int vanilla) {
        Integer c = mobColor.apply(entity);
        if (c == null) {
            c = MiningHooks.glowColor.apply(entity);
        }
        if (c == null) {
            c = thornColor.apply(entity);
        }
        return c == null ? vanilla : c & 0xFFFFFF;
    }
}
