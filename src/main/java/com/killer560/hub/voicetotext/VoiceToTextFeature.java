package com.killer560.hub.voicetotext;

import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonParser;
import com.killer560.hub.notify.ModOverlayMessage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import com.killer560.hub.compat.McCompat;

/**
 * Voice To Text: push-to-talk or Open Mic speech sent to chat, fully offline with Vosk. A small English model (~40MB) and
 * the Vosk library (~26MB, {@link VoskLibrary}) are downloaded once on first use, checksum-verified, never bundled.
 * <p>
 * Every Vosk/JNA reference is confined to methods called only after the feature starts listening, never at init, and is
 * wrapped in a broad catch so a native-library problem fails as a caught error with a chat message.
 */
public final class VoiceToTextFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-voicetotext");
    private static final String MODEL_URL = ModNet.url("vosk", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip");
    private static final String MODEL_DIR_NAME = "vosk-model-small-en-us-0.15";
    /** The model zip's exact size and SHA-256: any other file is refused before it is unpacked. */
    private static final long MODEL_ZIP_BYTES = 41_205_931L;
    private static final String MODEL_SHA256 = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498";

    private enum State { IDLE, PREPARING_MODEL, READY, RECORDING, TRANSCRIBING, ERROR }

    private static volatile State state = State.IDLE;
    /** The org.vosk.Model, held as Object: Vosk lives in {@link VoskLibrary}'s child class loader and cannot be named
     *  from here. Set last, after {@link #vosk}, so a non-null model always has its library. */
    private static volatile Object loadedModel;
    private static volatile VoskLibrary vosk;
    private static TargetDataLine line;
    private static ByteArrayOutputStream capturedAudio;
    private static Thread captureThread;
    private static boolean keyWasDown = false;
    /** Set while a menu or chat is open and the push-to-talk key is held: the press is ignored until the key is let go. */
    private static boolean ignoreUntilReleased = false;
    /** Push to Talk is blocked for a second after a menu or chat closes. */
    private static final long CLOSE_BLOCK_MS = 1000L;
    private static long blockedUntilMs = 0L;
    private static boolean menuWasOpen = false;
    /** Open Mic only: whether this "enabled" session has already been armed (one attempt per session, not a loop). */
    private static boolean openMicArmed = false;
    /** The recording in progress is Open Mic's continuous one (the mic stays open across utterances). */
    private static volatile boolean openMicSession = false;
    /** Transcribes Open Mic utterances one at a time, off the capture thread, so listening never pauses. */
    private static final java.util.concurrent.ExecutorService OPEN_MIC_TRANSCRIBER =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-voice-openmic");
                t.setDaemon(true);
                return t;
            });
    /** Test hook: replaces Vosk for Open Mic utterances (the testkit has no model and no microphone). */
    private static volatile java.util.function.Function<byte[], String> testTranscriber;
    private static final java.util.concurrent.atomic.AtomicLong utterances = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong sent = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong ignored = new java.util.concurrent.atomic.AtomicLong();
    private static volatile String lastSent = "";
    private static volatile int lastUtteranceBytes;

    private VoiceToTextFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("VoiceToTextFeature", client -> tick()));
    }

    private static void tick() {
        VoiceToTextConfig cfg = VoiceToTextConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        boolean pushToTalk = cfg.getMode() == VoiceToTextConfig.Mode.PUSH_TO_TALK;
        if (!cfg.isEnabled() || client.getWindow() == null || (pushToTalk && cfg.getPushToTalkKeyCode() == com.killer560.hub.util.KeyUtil.NONE)) {
            // Stop an in-progress recording as a key release would, so the mic is always closed.
            if (state == State.RECORDING) {
                if (openMicSession) {
                    stopOpenMic();
                } else {
                    stopRecordingAndTranscribe(false);
                }
            }
            keyWasDown = false;
            openMicArmed = false;
            return;
        }
        // A menu or chat open: voice to text stays off, and an open mic closes its mic.
        boolean menuOpen = McCompat.screen(client) != null;
        if (menuOpen) {
            menuWasOpen = true;
            openMicArmed = false;
            if (state == State.RECORDING && openMicSession) {
                stopOpenMic();
            }
        }
        if (!pushToTalk) {
            if (menuOpen) return;
            if (state == State.RECORDING && !openMicSession) {
                stopRecordingAndTranscribe(false); // switched from Push To Talk mid-recording
            }
            // Open Mic: armed once per enabled session, not every tick (a failing mic would spam chat).
            if (!openMicArmed && state != State.RECORDING && state != State.TRANSCRIBING && state != State.PREPARING_MODEL) {
                openMicArmed = true;
                overlay("[Voice] Open Mic: listening...", 2000);
                onKeyPressed(); // reused: preps the speech model on first use, then starts recording
            }
            return;
        }
        openMicArmed = false;
        if (state == State.RECORDING && openMicSession) {
            stopOpenMic(); // switched to Push To Talk: Open Mic's mic must not stay open
        }
        // A push-to-talk press only counts with no screen open; opening one mid-recording reads as a release.
        boolean held = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), cfg.getPushToTalkKeyCode());
        if (!menuOpen && menuWasOpen) {
            menuWasOpen = false;
            blockedUntilMs = System.currentTimeMillis() + CLOSE_BLOCK_MS;
        }
        boolean blocked = menuOpen || System.currentTimeMillis() < blockedUntilMs;
        if (blocked) {
            if (held) {
                ignoreUntilReleased = true;
            }
        } else if (!held) {
            ignoreUntilReleased = false;
        }
        boolean down = !blocked && !ignoreUntilReleased && held;
        if (down && !keyWasDown) {
            onKeyPressed();
        } else if (!down && keyWasDown) {
            onKeyReleased();
        }
        keyWasDown = down;
    }

    private static void onKeyPressed() {
        if (state == State.RECORDING) return;
        if (state == State.PREPARING_MODEL) {
            overlay("[Voice] Still preparing the speech model...", 1500);
            return;
        }
        if (state == State.TRANSCRIBING) {
            // A second recording would be left open when the finishing transcription resets the state.
            return;
        }
        if (loadedModel == null) {
            state = State.PREPARING_MODEL;
            // Engine (~26MB) and model (~40MB) are fetched on first use; say how much is really coming.
            Path voiceDir = voiceDirectory();
            boolean needEngine = !VoskLibrary.isCached(voiceDir);
            boolean needModel = !Files.exists(modelDirectory().resolve("conf"));
            String size = needEngine && needModel ? "~66MB" : needEngine ? "~26MB" : "~40MB";
            overlay(needEngine || needModel
                    ? "[Voice] Preparing speech recognition (first use only, may download " + size + ")..."
                    : "[Voice] Preparing speech model...", 4000);
            Thread prepare = new Thread(VoiceToTextFeature::prepareModelAndStartRecording, "killer560smod-voice-prepare");
            prepare.setDaemon(true);
            prepare.start();
            return;
        }
        startRecording();
    }

    /** Every status line goes through here: with Show Status On HUD off only a failure (a red line) still shows. */
    private static void overlay(String text, long durationMs) {
        if (!VoiceToTextConfig.getInstance().isShowStatusHud() && !text.startsWith("§c")) return;
        ModOverlayMessage.show(text, durationMs);
    }

    /** A download's progress line, sent to the render thread whenever the whole percent changes. */
    private static java.util.function.LongConsumer downloadProgress(String what, long total) {
        int[] last = {-1};
        return done -> {
            int pct = (int) Math.min(100L, done * 100L / Math.max(1L, total));
            if (pct != last[0]) {
                last[0] = pct;
                Minecraft.getInstance().execute(() -> overlay("[Voice] Downloading " + what + ": " + pct + "%", 3000));
            }
        };
    }

    private static void onKeyReleased() {
        if (state != State.RECORDING) return;
        stopRecordingAndTranscribe(false);
    }

    // Model preparation (background thread only)

    private static void prepareModelAndStartRecording() {
        try {
            // Engine first: a machine Vosk cannot run on finds out before the 40MB model download.
            VoskLibrary lib = VoskLibrary.load(voiceDirectory(), VoskLibrary.DOWNLOAD_URL, url ->
                    Minecraft.getInstance().execute(() ->
                            overlay("[Voice] Downloading speech engine (~26MB, first use only)...", 8000)),
                    pct -> Minecraft.getInstance().execute(() ->
                            overlay("[Voice] Downloading speech engine: " + pct + "%", 3000)));
            Path modelDir = modelDirectory();
            if (!Files.exists(modelDir.resolve("conf"))) {
                Minecraft.getInstance().execute(() ->
                        overlay("[Voice] Downloading speech model (~40MB, first use only)...", 8000));
                downloadAndExtractModel(modelDir);
            }
            vosk = lib;
            loadedModel = lib.newModel(modelDir.toString());
            // The only log sign that the downloaded engine loaded (Vosk logs to stderr).
            LOGGER.info("[VoiceToText] Speech model loaded ({} via {})", loadedModel.getClass().getName(),
                    loadedModel.getClass().getClassLoader().getName());
            state = State.READY;
            Minecraft.getInstance().execute(() -> {
                boolean openMic = VoiceToTextConfig.getInstance().getMode() == VoiceToTextConfig.Mode.OPEN_MIC;
                overlay(openMic ? "§a[Voice] Speech model ready - listening now."
                        : "§a[Voice] Speech model ready - hold the key again to talk.", 2500);
                // Push To Talk records only if the key is still down now.
                if (VoiceToTextConfig.getInstance().isEnabled() && (openMic || keyWasDown)) {
                    startRecording();
                }
            });
        } catch (Throwable t) {
            LOGGER.warn("[VoiceToText] Failed to prepare speech model", t);
            state = State.ERROR;
            Minecraft.getInstance().execute(() ->
                    overlay("§c[Voice] Failed to set up speech recognition: " + t.getMessage(), 4000));
        }
    }

    /** {@code config/killer560/social/voicetotext/killer560smod-voice-model/}: the model folder and the engine jar. */
    private static Path voiceDirectory() { return ModPaths.config("killer560smod-voice-model"); }

    private static Path modelDirectory() { return voiceDirectory().resolve(MODEL_DIR_NAME); }

    private static final long MAX_MODEL_EXTRACTED_BYTES = 1024L * 1024 * 1024;

    private static void downloadAndExtractModel(Path modelDir) throws IOException {
        Path parent = modelDir.getParent();
        Files.createDirectories(parent);
        Path zipFile = parent.resolve("model-download.zip");
        LOGGER.info("[VoiceToText] Downloading speech model from {}", MODEL_URL);
        // Extracted beside the final folder and moved in only when whole ("conf" marks a model as present).
        Path staging = parent.resolve("model-extract.tmp");
        try {
            java.net.URLConnection conn = ModNet.open(MODEL_URL);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(120_000);
            if (conn instanceof java.net.HttpURLConnection http && http.getResponseCode() != java.net.HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + http.getResponseCode() + " from " + MODEL_URL);
            }
            try (InputStream in = conn.getInputStream()) {
                com.killer560.hub.util.BoundedDownload.toFile(in, zipFile, MODEL_ZIP_BYTES, "speech model download",
                        downloadProgress("speech model", MODEL_ZIP_BYTES));
            }
            if (!MODEL_SHA256.equals(VoskLibrary.sha256(zipFile))) {
                throw new IOException("the downloaded speech model failed its integrity check - not using it");
            }
            LOGGER.info("[VoiceToText] Extracting speech model...");
            deleteTree(staging);
            Files.createDirectories(staging);
            long extracted = 0;
            try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(zipFile))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    Path target = staging.resolve(entry.getName()).normalize();
                    if (!target.startsWith(staging)) {
                        continue; // zip-slip guard
                    }
                    if (entry.isDirectory()) {
                        Files.createDirectories(target);
                    } else {
                        Files.createDirectories(target.getParent());
                        try (java.io.OutputStream out = Files.newOutputStream(target)) {
                            extracted += com.killer560.hub.util.BoundedDownload.copyCapped(zip, out,
                                    MAX_MODEL_EXTRACTED_BYTES - extracted, "speech model extraction");
                        }
                    }
                }
            }
            Path built = staging.resolve(MODEL_DIR_NAME);
            if (!Files.exists(built.resolve("conf"))) {
                throw new IOException("the downloaded speech model archive is not the expected model");
            }
            deleteTree(modelDir);
            Files.move(built, modelDir);
        } finally {
            Files.deleteIfExists(zipFile);
            deleteTree(staging);
        }
        LOGGER.info("[VoiceToText] Speech model ready at {}", modelDir);
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (java.util.stream.Stream<Path> walk = Files.walk(root)) {
            for (Path p : (Iterable<Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator) {
                Files.deleteIfExists(p);
            }
        }
    }

    // Recording (main thread starts/stops a dedicated capture thread)

    private static final AudioFormat FORMAT = new AudioFormat(16000f, 16, 1, true, false);

    /** Every input device that can record in {@link #FORMAT}, by its Java Sound mixer name. */
    public static List<String> microphones() {
        List<String> out = new ArrayList<>();
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
        for (javax.sound.sampled.Mixer.Info mi : AudioSystem.getMixerInfo()) {
            try {
                if (AudioSystem.getMixer(mi).isLineSupported(info) && !out.contains(mi.getName())) {
                    out.add(mi.getName());
                }
            } catch (Exception ignored) {
                // a device that errors on query is just not offered
            }
        }
        return out;
    }

    /** The chosen microphone if it is still plugged in, otherwise the system default. */
    private static TargetDataLine openMicrophone(DataLine.Info info) throws Exception {
        String wanted = VoiceToTextConfig.getInstance().getMicrophone();
        if (!wanted.isEmpty()) {
            for (javax.sound.sampled.Mixer.Info mi : AudioSystem.getMixerInfo()) {
                if (mi.getName().equals(wanted)) {
                    javax.sound.sampled.Mixer mixer = AudioSystem.getMixer(mi);
                    if (mixer.isLineSupported(info)) return (TargetDataLine) mixer.getLine(info);
                }
            }
            overlay("§e[Voice] \"" + wanted + "\" isn't available - using the default microphone.", 3000);
        }
        return (TargetDataLine) AudioSystem.getLine(info);
    }

    private static void startRecording() {
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
            if (!AudioSystem.isLineSupported(info)) {
                overlay("§c[Voice] No compatible microphone found.", 3000);
                state = State.READY;
                return;
            }
            line = openMicrophone(info);
            line.open(FORMAT);
            line.start();
            capturedAudio = new ByteArrayOutputStream();
            state = State.RECORDING;
            boolean openMic = VoiceToTextConfig.getInstance().getMode() == VoiceToTextConfig.Mode.OPEN_MIC;
            openMicSession = openMic;
            if (!openMic) {
                overlay("[Voice] Listening... (release key to send)", 60_000);
            }
            TargetDataLine recordingLine = line;
            OpenMicSegmenter segmenter = openMic
                    ? new OpenMicSegmenter(VoiceToTextConfig.getInstance().getOpenMicSilenceMs()) : null;

            captureThread = new Thread(() -> {
                byte[] buffer = new byte[4096];
                while (state == State.RECORDING && line == recordingLine && recordingLine.isOpen()) {
                    int read = recordingLine.read(buffer, 0, buffer.length);
                    if (read <= 0) continue;
                    if (segmenter == null) {
                        synchronized (capturedAudio) {
                            capturedAudio.write(buffer, 0, read);
                        }
                        continue; // Push To Talk: the key release stops it, no auto-cut needed
                    }
                    // Open Mic: each finished utterance is transcribed while the next is already being listened to.
                    OpenMicSegmenter.Result r = segmenter.feed(buffer, read, System.currentTimeMillis());
                    if (r.action() == OpenMicSegmenter.Action.FINALISE) {
                        onUtterance(r.audio());
                    }
                }
            }, "killer560smod-voice-capture");
            captureThread.setDaemon(true);
            captureThread.start();
        } catch (Throwable t) {
            LOGGER.warn("[VoiceToText] Failed to start microphone capture", t);
            overlay("§c[Voice] Failed to access microphone: " + t.getMessage(), 3000);
            state = State.READY;
        }
    }

    /** Ends an Open Mic session: closes the mic, drops a half-said utterance (nothing was finished), back to READY. */
    private static void stopOpenMic() {
        openMicSession = false;
        state = State.READY;
        TargetDataLine capturedLine = line;
        line = null;
        if (capturedLine != null) {
            capturedLine.stop();
            capturedLine.close();
        }
    }

    /** One finished Open Mic utterance: transcribed off-thread, then sent on the render thread. */
    private static void onUtterance(byte[] audio) {
        utterances.incrementAndGet();
        lastUtteranceBytes = audio.length;
        OPEN_MIC_TRANSCRIBER.execute(() -> {
            String text;
            try {
                java.util.function.Function<byte[], String> stub = testTranscriber;
                text = stub != null ? stub.apply(audio) : transcribe(audio);
            } catch (Throwable t) {
                LOGGER.warn("[VoiceToText] Open Mic transcription failed", t);
                return;
            }
            Minecraft.getInstance().execute(() -> deliverOpenMic(text));
        });
    }

    /** Words Vosk's small model returns for breath, a cough or room noise. A result made only of these is not sent. */
    private static final java.util.Set<String> NOISE_WORDS = java.util.Set.of(
            "the", "a", "an", "huh", "uh", "um", "hm", "hmm", "mm", "mhm", "ah", "oh", "eh", "er");

    static boolean isNoiseOnly(String text) {
        if (text == null || text.isBlank()) return true;
        for (String word : text.trim().toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!NOISE_WORDS.contains(word)) return false;
        }
        return true;
    }

    private static void deliverOpenMic(String text) {
        VoiceToTextConfig cfg = VoiceToTextConfig.getInstance();
        if (!cfg.isEnabled() || cfg.getMode() != VoiceToTextConfig.Mode.OPEN_MIC) {
            return; // switched off or to Push To Talk while this was being transcribed
        }
        if (isNoiseOnly(text)) {
            ignored.incrementAndGet();
            return;
        }
        String clean = text.trim();
        overlay("[Voice] \"" + clean + "\"", 3000);
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            send(client, clean);
            sent.incrementAndGet();
            lastSent = clean;
        }
    }

    /** Replaces Vosk for Open Mic utterances; null restores it. */
    public static void testSetTranscriber(java.util.function.Function<byte[], String> transcriber) {
        testTranscriber = transcriber;
    }

    /** Testkit: runs 16 kHz 16-bit mono PCM through Open Mic's real path in 4096-byte chunks stamped 128 ms apart from
     *  {@code startMs}; returns the utterances finished. */
    public static int testFeedOpenMic(byte[] pcm, long startMs) {
        OpenMicSegmenter segmenter = new OpenMicSegmenter(VoiceToTextConfig.getInstance().getOpenMicSilenceMs());
        int finished = 0;
        long now = startMs;
        for (int off = 0; off < pcm.length; off += 4096) {
            int len = Math.min(4096, pcm.length - off);
            byte[] chunk = java.util.Arrays.copyOfRange(pcm, off, off + len);
            now += len / 32;
            OpenMicSegmenter.Result r = segmenter.feed(chunk, len, now);
            if (r.action() == OpenMicSegmenter.Action.FINALISE) {
                onUtterance(r.audio());
                finished++;
            }
        }
        return finished;
    }

    public static long testSent() { return sent.get(); }

    public static long testIgnored() { return ignored.get(); }

    /** @param restartIfOpenMic listen again once transcribed and sent: true for Open Mic's silence cut, false for a
     *  Push-to-Talk release or a shutdown. */
    private static void stopRecordingAndTranscribe(boolean restartIfOpenMic) {
        state = State.TRANSCRIBING;
        TargetDataLine capturedLine = line;
        line = null;
        if (capturedLine != null) {
            capturedLine.stop();
            capturedLine.close();
        }
        if (!restartIfOpenMic) {
            overlay("[Voice] Transcribing...", 2000);
        }

        new Thread(() -> {
            try {
                if (captureThread != null) {
                    captureThread.join(500);
                }
                byte[] audio;
                synchronized (capturedAudio) {
                    audio = capturedAudio.toByteArray();
                }
                String text = transcribe(audio);
                state = State.READY;
                Minecraft.getInstance().execute(() -> {
                    if (text == null || text.isBlank()) {
                        if (!restartIfOpenMic) {
                            overlay("[Voice] Didn't catch anything.", 2000);
                        }
                    } else {
                        overlay("[Voice] \"" + text + "\"", 3000);
                        Minecraft client = Minecraft.getInstance();
                        if (client.player != null) {
                            send(client, text);
                        }
                    }
                    VoiceToTextConfig cfg = VoiceToTextConfig.getInstance();
                    if (restartIfOpenMic && cfg.isEnabled() && cfg.getMode() == VoiceToTextConfig.Mode.OPEN_MIC) {
                        startRecording();
                    }
                });
            } catch (Throwable t) {
                LOGGER.warn("[VoiceToText] Transcription failed", t);
                state = State.READY;
                Minecraft.getInstance().execute(() ->
                        overlay("§c[Voice] Transcription failed: " + t.getMessage(), 3000));
            }
        }, "killer560smod-voice-transcribe").start();
    }

    /** Sends a finished transcription to the configured {@link com.killer560.hub.spotify.ChatDestination}. Its prefix is a
     *  chat-line prefix ({@code "/pc "}) but {@code sendCommand} wants no slash, hence the strip; an empty prefix goes
     *  out as an ordinary chat line. */
    private static void send(Minecraft client, String text) {
        com.killer560.hub.spotify.ChatDestination dest = VoiceToTextConfig.getInstance().getChatDestination();
        if (dest == com.killer560.hub.spotify.ChatDestination.MOD_CHAT) {
            com.killer560.hub.modchat.ModChatChannel.sendLine(text);
            return;
        }
        String prefix = dest.prefix;
        if (prefix.isEmpty()) {
            client.player.connection.sendChat(text);
            return;
        }
        client.player.connection.sendCommand(prefix.substring(1).trim() + " " + text);
    }

    /** Background thread only, once the model is loaded: a native-library problem surfaces as a caught Throwable at the caller. */
    private static String transcribe(byte[] audio) throws Exception {
        String json = vosk.recognize(loadedModel, 16000f, audio);
        var parsed = JsonParser.parseString(json).getAsJsonObject();
        return parsed.has("text") ? parsed.get("text").getAsString() : null;
    }
}
