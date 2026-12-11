package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.slf4j.Logger;

/**
 * The mod's own sounds, from {@code assets/killer560smod/sounds.json}.
 *
 * <p>{@code killer560smod:correction_alarm} is a synthesized siren wail (2.6 s, mono Ogg Vorbis) that plays when the
 * server corrects his position under an automation. The event is created with
 * {@link SoundEvent#createVariableRangeEvent} and NOT added to {@code BuiltInRegistries.SOUND_EVENT}: a client-side play
 * needs only the sounds.json entry, and a client-only entry in a synced registry is a mismatch waiting to happen.
 */
public final class ModSounds {

    private static final Logger LOGGER = ModLog.get("killer560smod-sounds");

    public static final SoundEvent CORRECTION_ALARM =
            SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("killer560smod", "correction_alarm"));

    /** The alarm is 2.6 s long; a burst of corrections inside that plays it once. */
    private static final long ALARM_MIN_GAP_MS = 3000L;

    private static long lastAlarmMs;
    private static int alarmsPlayed;
    /** Set by the Correction Alarm module: the volume now, 0 when the alarm is off. Unset (module not in the jar): silent. */
    public static volatile java.util.function.Supplier<Float> alarmVolume;
    private static int alarmsSuppressed;

    private ModSounds() {
    }

    /**
     * Plays the correction alarm, client-side only, at the Correction Alarm volume (Home tab), at most once every 3 s.
     * Safe from any thread. Does nothing when the alarm is switched off or its volume is 0.
     */
    public static void playCorrectionAlarm() {
        java.util.function.Supplier<Float> source = alarmVolume;
        float volume = source == null ? 0f : source.get();
        if (volume <= 0f) return;
        synchronized (ModSounds.class) {
            long now = System.currentTimeMillis();
            if (lastAlarmMs != 0L && now - lastAlarmMs < ALARM_MIN_GAP_MS) {
                alarmsSuppressed++;
                return;
            }
            lastAlarmMs = now;
            alarmsPlayed++;
        }
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            try {
                client.getSoundManager().play(SimpleSoundInstance.forUI(CORRECTION_ALARM, 1.0f, volume));
            } catch (RuntimeException e) {
                LOGGER.warn("[Sounds] correction alarm failed to play", e);
            }
        });
    }

    /** How many times the alarm actually started (the testkit reads this; the test client is muted). */
    public static int correctionAlarmsPlayed() { return alarmsPlayed; }

    /** Alarms skipped by the 3 s rate limit. */
    public static int correctionAlarmsSuppressed() { return alarmsSuppressed; }
}
