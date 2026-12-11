package com.killer560.hub.util;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.util.function.Supplier;

/** The alert sounds a player can pick; saved by name. */
public enum SoundChoice {
    EXPERIENCE_ORB("Experience Orb", () -> SoundEvents.EXPERIENCE_ORB_PICKUP),
    PLING("Note Pling", () -> SoundEvents.NOTE_BLOCK_PLING.value()),
    HARP("Note Harp", () -> SoundEvents.NOTE_BLOCK_HARP.value()),
    BELL("Note Bell", () -> SoundEvents.NOTE_BLOCK_BELL.value()),
    CHIME("Note Chime", () -> SoundEvents.NOTE_BLOCK_CHIME.value()),
    AMETHYST("Amethyst Chime", () -> SoundEvents.AMETHYST_BLOCK_CHIME),
    LEVEL_UP("Level Up", () -> SoundEvents.PLAYER_LEVELUP),
    ARROW_HIT("Arrow Hit", () -> SoundEvents.ARROW_HIT_PLAYER),
    ITEM_PICKUP("Item Pickup", () -> SoundEvents.ITEM_PICKUP),
    VILLAGER_YES("Villager Yes", () -> SoundEvents.VILLAGER_YES),
    ANVIL("Anvil Land", () -> SoundEvents.ANVIL_LAND),
    BLAZE_HURT("Blaze Hurt", () -> SoundEvents.BLAZE_HURT);

    public final String label;
    private final Supplier<SoundEvent> sound;

    SoundChoice(String label, Supplier<SoundEvent> sound) {
        this.label = label;
        this.sound = sound;
    }

    public SoundEvent sound() {
        return sound.get();
    }

    public static SoundChoice byName(String name) {
        for (SoundChoice c : values()) {
            if (c.name().equals(name)) {
                return c;
            }
        }
        return EXPERIENCE_ORB;
    }
}
