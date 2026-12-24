package com.killer560.hub.runedisabler;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;

/** The particle families runes are told apart by, one bit each, and the family of every particle that belongs to one. */
final class Looks {

    static final int LAVA = 1, GREEN = 1 << 1, WHITE_SMOKE = 1 << 2, BLACK_SMOKE = 1 << 3, POTION = 1 << 4, DUST = 1 << 5,
            WATER = 1 << 6, SNOW = 1 << 7, SLIME = 1 << 8, VOID = 1 << 9, BLOCK = 1 << 10, LEAVES = 1 << 11, SOUL = 1 << 12,
            FIREWORK = 1 << 13, FLAME = 1 << 14, WITCH = 1 << 15, ENCHANT = 1 << 16, HEART = 1 << 17, NOTE = 1 << 18,
            CRIT = 1 << 19, ITEM = 1 << 20;
    /** The lightning bolt: an entity, so no particle has it. */
    static final int BOLT = 1 << 21;
    /** What a rune with a drawn shape can be made of, while its particle has not been recorded. */
    static final int SHAPE = DUST | POTION | ITEM | BLOCK | LEAVES | SNOW;

    private static final Reference2IntOpenHashMap<ParticleType<?>> OF = new Reference2IntOpenHashMap<>();

    static {
        // Never BUBBLE or FISHING: a fishing bobber's own signs.
        put(LAVA, ParticleTypes.DRIPPING_LAVA, ParticleTypes.FALLING_LAVA, ParticleTypes.LANDING_LAVA, ParticleTypes.LAVA);
        put(GREEN, ParticleTypes.HAPPY_VILLAGER);
        put(WHITE_SMOKE, ParticleTypes.CLOUD, ParticleTypes.POOF, ParticleTypes.WHITE_SMOKE);
        put(BLACK_SMOKE, ParticleTypes.SMOKE, ParticleTypes.LARGE_SMOKE);
        put(POTION, ParticleTypes.ENTITY_EFFECT, ParticleTypes.EFFECT, ParticleTypes.INSTANT_EFFECT);
        put(DUST, ParticleTypes.DUST, ParticleTypes.DUST_COLOR_TRANSITION);
        put(WATER, ParticleTypes.DRIPPING_WATER, ParticleTypes.FALLING_WATER, ParticleTypes.SPLASH, ParticleTypes.RAIN);
        put(SNOW, ParticleTypes.ITEM_SNOWBALL, ParticleTypes.SNOWFLAKE);
        put(SLIME, ParticleTypes.ITEM_SLIME);
        put(VOID, ParticleTypes.MYCELIUM);
        put(BLOCK, ParticleTypes.BLOCK, ParticleTypes.BLOCK_CRUMBLE, ParticleTypes.DUST_PILLAR, ParticleTypes.FALLING_DUST);
        put(LEAVES, ParticleTypes.CHERRY_LEAVES, ParticleTypes.PALE_OAK_LEAVES, ParticleTypes.TINTED_LEAVES);
        put(SOUL, ParticleTypes.SOUL, ParticleTypes.SCULK_SOUL, ParticleTypes.SOUL_FIRE_FLAME, ParticleTypes.TRIAL_OMEN,
                ParticleTypes.RAID_OMEN);
        put(FIREWORK, ParticleTypes.FIREWORK);
        put(FLAME, ParticleTypes.FLAME);
        put(WITCH, ParticleTypes.WITCH);
        put(ENCHANT, ParticleTypes.ENCHANT);
        put(HEART, ParticleTypes.HEART);
        put(NOTE, ParticleTypes.NOTE);
        put(CRIT, ParticleTypes.CRIT);
        put(ITEM, ParticleTypes.ITEM);
    }

    private Looks() {
    }

    private static void put(int look, ParticleType<?>... types) {
        for (ParticleType<?> t : types) {
            OF.put(t, look);
        }
    }

    /** The family's bit, 0 for a particle no rune uses. */
    static int of(ParticleType<?> type) {
        return OF.getInt(type);
    }
}
