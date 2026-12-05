package com.killer560.hub.powdermining;

import com.killer560.hub.dungeonalerts.DungeonAlertsFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

/**
 * Powder Break Sounds: the server breaks mined blocks, so their break and hit sounds reach SoundManager.play, where
 * ClickSounds.replace calls this: within RANGE of him while powder mining they are muted or (breaks only) swapped. Particles stay.
 */
public final class PowderBreakSound {

    private static final double RANGE = 6.0;

    private PowderBreakSound() {
    }

    /** Every sound handed to SoundManager.play: the same instance, a replacement, or null to drop it. */
    public static SoundInstance replace(SoundInstance in) {
        PowderMiningConfig cfg = PowderMiningConfig.getInstance();
        if (!cfg.isBreakSound() || in.isRelative()) {
            return in;
        }
        Identifier id = in.getIdentifier();
        String path = id == null ? "" : id.getPath();
        boolean isBreak = path.endsWith(".break");
        if (!path.startsWith("block.") || !(isBreak || path.endsWith(".hit")) || !PowderMining.activeRecently()) {
            return in;
        }
        Player p = Minecraft.getInstance().player;
        if (p == null || p.distanceToSqr(in.getX(), in.getY(), in.getZ()) > RANGE * RANGE) {
            return in;
        }
        return isBreak && !cfg.isBreakSoundMute() ? SimpleSoundInstance.forUI(cfg.getBreakSoundChoice().sound(),
                cfg.getBreakSoundPitch(), cfg.getBreakSoundVolume()) : null;
    }

    /** The Test button. */
    public static void play(PowderMiningConfig cfg) {
        DungeonAlertsFeature.playSound(cfg.getBreakSoundChoice().sound(), cfg.getBreakSoundVolume(),
                cfg.getBreakSoundPitch());
    }
}
