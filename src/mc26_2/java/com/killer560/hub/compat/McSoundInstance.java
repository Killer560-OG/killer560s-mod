package com.killer560.hub.compat;

import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/**
 * Base for the mod's own sound instances that supply their own sound (an imported file) instead of a registered event.
 * The vanilla resolve method is named differently per version, so a subclass overrides {@link #resolveCustom} instead
 * (null falls back to the vanilla lookup). 26.2 copy: overrides {@code resolve}. Same signatures in every version's copy.
 */
public abstract class McSoundInstance extends AbstractSoundInstance {
    protected McSoundInstance(Identifier id, SoundSource source, RandomSource random) {
        super(id, source, random);
    }

    /** The sound events to play, or null for vanilla's own lookup of the identifier. */
    protected WeighedSoundEvents resolveCustom(SoundManager soundManager) {
        return null;
    }

    /** Resolves any instance (vanilla's or ours) so its Sound, volume and pitch can be read. */
    public static WeighedSoundEvents resolve(SoundInstance instance, SoundManager soundManager) {
        return instance.resolve(soundManager);
    }

    @Override
    public WeighedSoundEvents resolve(SoundManager soundManager) {
        WeighedSoundEvents custom = resolveCustom(soundManager);
        return custom != null ? custom : super.resolve(soundManager);
    }
}
