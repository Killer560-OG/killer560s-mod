package com.killer560.hub.maskinvincibility;

import com.killer560.hub.dungeonalerts.SecretSound.SoundChoice;
import com.killer560.hub.sounddisabler.SoundDisabler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;

/**
 * The Proc Sound: the player's own sound (picker, volume, pitch) played when a mask pops, with the game's sound for that
 * pop hidden. The hide covers game sounds near the player in a short window after the proc line, never the player's own
 * hurt and attack sounds, and only while Proc Sound is on.
 */
public final class MaskProcSound {

    private static final long WINDOW_NANOS = 250_000_000L;
    private static final double NEAR_SQ = 4.0 * 4.0;

    private static volatile long procNanos;
    private static volatile int played;
    private static volatile int hidden;
    private static volatile String lastPlayedId = "";
    private static volatile String lastHiddenId = "";

    private MaskProcSound() {
    }

    /** A mask just popped and Proc Sound is on. */
    static void onProc(MaskInvincibilityConfig cfg) {
        procNanos = System.nanoTime();
        play(cfg);
    }

    /** Plays the chosen sound with every sound hook bypassed (Sound Disabler and Sound Effects must not mute it). */
    public static void play(MaskInvincibilityConfig cfg) {
        Minecraft mc = Minecraft.getInstance();
        var event = SoundChoice.byName(cfg.getProcSoundId()).sound();
        float volume = cfg.getProcSoundVolume();
        float pitch = cfg.getProcSoundPitch();
        mc.execute(() -> {
            if (com.killer560.hub.modules.Modules.installed("sounddisabler")) {
                SoundDisabler.playUnchanged(SimpleSoundInstance.forUI(event, pitch, volume));
            } else {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
            }
            played++;
            lastPlayedId = String.valueOf(event.location());
        });
    }

    /** True for the game's own sound of this pop: positional, near the player, just after the proc line. */
    public static boolean hides(SoundInstance in) {
        long t = procNanos;
        if (t == 0 || System.nanoTime() - t > WINDOW_NANOS || in.isRelative()) {
            return false;
        }
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        Minecraft mc = Minecraft.getInstance();
        if (!cfg.isEnabled() || !cfg.isProcSound() || mc.player == null) {
            return false;
        }
        Identifier id = in.getIdentifier();
        String path = id == null ? "" : id.getPath();
        if (!(path.startsWith("entity.") || path.startsWith("item.")) || path.startsWith("entity.player.")
                || mc.player.distanceToSqr(in.getX(), in.getY(), in.getZ()) > NEAR_SQ) {
            return false;
        }
        hidden++;
        lastHiddenId = String.valueOf(id);
        return true;
    }

    public static int played() { return played; }

    public static int hidden() { return hidden; }

    public static String lastPlayedId() { return lastPlayedId; }

    public static String lastHiddenId() { return lastHiddenId; }
}
