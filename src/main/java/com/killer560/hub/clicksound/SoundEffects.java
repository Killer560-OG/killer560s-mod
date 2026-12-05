package com.killer560.hub.clicksound;

import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import org.slf4j.Logger;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Sound Effects tab's replace step. {@link ClickSounds#replace} hands every non-click game sound here; an enabled
 * {@link SoundEffect} with a choice other than Default is played where the game's was (same position, pitch, volume)
 * and the game's is canceled by {@code SoundManagerClickMixin}. The game's instance must be resolved first: unresolved,
 * its {@code getVolume()} and {@code getPitch()} throw.
 */
public final class SoundEffects {

    private static final Logger LOGGER = ModLog.get("killer560smod-soundeffects");

    /** One game event can be several sounds in one tick (a knockback crit is two attack sounds): play the choice once. */
    private static final long SAME_EVENT_NANOS = 50_000_000L;
    private static final double SAME_EVENT_DIST_SQ = 1.0;

    private static volatile int replaced;
    private static volatile int merged;
    private static volatile int fallbacks;
    private static volatile String lastEffect = "";
    private static volatile String lastPlayedId = "";
    private static volatile float lastVolume;
    private static final int[] REPLACED_BY_EFFECT = new int[SoundEffect.values().length];
    /** Effect + choice pairs already reported as missing, so the chat line is said once, not on every hit. */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private static SoundEffect lastMergeEffect;
    private static long lastMergeNanos;
    private static double lastX;
    private static double lastY;
    private static double lastZ;

    private SoundEffects() {
    }

    /**
     * The instance to play for {@code in}: the chosen effect sound, {@code in} itself (not an effect, off, Default, or the
     * choice is missing), or null when this is a second sound of an event whose replacement already played.
     */
    static SoundInstance replace(SoundInstance in) {
        SoundEffectConfig cfg = SoundEffectConfig.getInstance();
        if (!cfg.anyOn()) {
            return in;
        }
        SoundEffect effect = SoundEffect.of(in.getIdentifier());
        if (effect == null || !cfg.isOn(effect)) {
            return in;
        }
        String choice = cfg.getChoice(effect);
        if (ClickSounds.DEFAULT_ID.equals(choice)) {
            return in;
        }
        try {
            // Checked first: it needs neither the availability test (a file stat for an import) nor the resolve below.
            long now = System.nanoTime();
            if (effect == lastMergeEffect && now - lastMergeNanos < SAME_EVENT_NANOS
                    && distSq(in) < SAME_EVENT_DIST_SQ) {
                merged++;
                return null;
            }
            SoundManager sounds = Minecraft.getInstance().getSoundManager();
            // An import's file is stat'ed once, by make() (null when it is gone); a preset is a map lookup here.
            if (!choice.startsWith(ClickSounds.IMPORT_PREFIX) && !ClickSounds.available(choice, sounds)) {
                return missing(effect, choice, in);
            }
            // Resolve the game's instance first (no Sound until then); it is never played, so this only reads its volume and pitch.
            float volume = 1.0f;
            try {
                com.killer560.hub.compat.McSoundInstance.resolve(in, sounds);
                volume = in.getVolume();
            } catch (RuntimeException ignored) {
                // use the default volume; make() reads the pitch the same careful way
            }
            // The row's volume scales the game's: the engine clamps one instance to 1.0, so above that the rest is
            // layered copies (ClickSounds.playLayers), and 0% plays nothing at all.
            float gain = volume * cfg.getVolume(effect);
            SoundInstance made = gain <= 0f ? null : ClickSounds.make(choice, Math.min(gain, 1.0f), in);
            if (made == null && gain > 0f) {
                return missing(effect, choice, in);
            }
            if (gain > 1.0f) {
                ClickSounds.playLayers(choice, gain, in);
            }
            lastVolume = gain;
            lastMergeEffect = effect;
            lastMergeNanos = now;
            lastX = in.getX();
            lastY = in.getY();
            lastZ = in.getZ();
            replaced++;
            REPLACED_BY_EFFECT[effect.ordinal()]++;
            lastEffect = effect.key;
            lastPlayedId = made == null ? ClickSounds.SILENT_ID : String.valueOf(made.getIdentifier());
            ClickSounds.recordPlayed(lastPlayedId);
            return made;
        } catch (RuntimeException e) {
            LOGGER.warn("[SoundEffects] could not play the {} sound, using the game's", effect.key, e);
            return in;
        }
    }

    /** The chosen sound is gone: the game's plays, and chat says so once per effect and choice. */
    private static SoundInstance missing(SoundEffect effect, String choice, SoundInstance in) {
        fallbacks++;
        if (WARNED.add(effect.key + "|" + choice)) {
            ModChat.send("Sound Effects", ModChat.text(effect.label + ": "),
                    ModChat.bad(ClickSounds.label(choice) + " is missing"),
                    ModChat.text(", playing the game's sound."));
        }
        return in;
    }

    private static double distSq(SoundInstance in) {
        double dx = in.getX() - lastX;
        double dy = in.getY() - lastY;
        double dz = in.getZ() - lastZ;
        return dx * dx + dy * dy + dz * dz;
    }

    public static int replaced() {
        return replaced;
    }

    public static int replaced(String key) {
        for (SoundEffect e : SoundEffect.values()) {
            if (e.key.equals(key)) {
                return REPLACED_BY_EFFECT[e.ordinal()];
            }
        }
        return 0;
    }

    public static int merged() {
        return merged;
    }

    public static int fallbacks() {
        return fallbacks;
    }

    public static String lastEffect() {
        return lastEffect;
    }

    public static float lastVolume() {
        return lastVolume;
    }

    public static String lastPlayedId() {
        return lastPlayedId;
    }
}
