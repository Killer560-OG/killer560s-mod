package com.killer560.hub.translate;

import com.killer560.hub.util.ModNet;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.autocorrect.AutoCorrectConfig;
import com.killer560.hub.autocorrect.AutoCorrectFeature;
import com.killer560.hub.emotes.ChatEmoteConfig;
import com.killer560.hub.emotes.ChatEmoteFeature;
import com.killer560.hub.notify.ModOverlayMessage;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.compat.McCompat;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates outgoing chat through Google Translate's public web endpoint (needs a browser-like User-Agent or it
 * returns HTTP 429), falling back to MyMemory (no "auto" source, so outgoing chat passes "en"). Hooked in by
 * {@link com.killer560.hub.translate.mixin.ChatScreenMixin}, which cancels the vanilla send and calls
 * {@link #tryIntercept}. That also applies Auto Correct ({@link com.killer560.hub.autocorrect.AutoCorrectFeature})
 * then Chat Emotes ({@link com.killer560.hub.emotes.ChatEmoteFeature}), and what Emotes leaves feeds into Translate.
 */
public final class TranslateFeature {

    /** @param detectedLanguageCode the source language the provider detected (e.g. "ja"), or null; only set for an "auto" source. */
    public record TranslationResult(String text, String detectedLanguageCode) {
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-translate");

    /**
     * Hypixel channel commands (/ac, /pc, /gc, /oc, /cc, whispers, /r) are still chat: only the payload after the
     * command word is translated. Any other leading-"/" input is a real command and is left alone.
     */
    private static final Pattern CHAT_ROUTING_COMMAND =
            Pattern.compile("^/(ac|pc|gc|oc|cc|kc|w|msg|whisper|tell|t|r|reply)\\s+(.+)$", Pattern.CASE_INSENSITIVE);

    /** Routing commands whose first argument is a player, not part of the message. */
    private static final java.util.Set<String> WHISPER_COMMANDS =
            java.util.Set.of("w", "msg", "whisper", "tell", "t");
    /** "&lt;ign&gt; &lt;the actual message&gt;" - the IGN is validated so a non-name first word is left alone. */
    private static final Pattern WHISPER_RECIPIENT = Pattern.compile("^([A-Za-z0-9_]{1,16})\\s+(.+)$");

    private static final String GOOGLE_ENDPOINT = ModNet.url("google-translate", "https://translate.googleapis.com/translate_a/single");
    private static final String MYMEMORY_ENDPOINT = ModNet.url("mymemory", "https://api.mymemory.translated.net/get");
    private static final String BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "killer560smod-translate");
        t.setDaemon(true);
        return t;
    });

    /**
     * Outgoing messages are SENT in the order typed, however long each translation takes: each send is chained
     * behind the previous one (translations still run concurrently), so a slow one is never overtaken.
     * Touched only on the client thread, so no lock; {@code exceptionally} keeps one failure from wedging the chain.
     */
    private static CompletableFuture<Void> sendChain = CompletableFuture.completedFuture(null);

    /** Called by the chat mixin when {@link #tryIntercept} threw, so the line falls through to vanilla's send. */
    public static void logInterceptFailure(RuntimeException e) {
        LOGGER.warn("Translate intercept failed, letting vanilla send the message", e);
    }

    /**
     * @return true if this call was handled here (the vanilla send must be canceled), false if
     * the caller should let the vanilla chat-send logic run as normal.
     */
    public static boolean tryIntercept(String normalizedMessage, boolean addToHistory) {
        if (normalizedMessage.isEmpty()) return false;

        TranslateConfig cfg = TranslateConfig.getInstance();
        boolean translateActive = cfg.isEnabled() && !cfg.getTargetLanguageCode().isBlank()
                // Same language: MyMemory would answer "PLEASE SELECT TWO DISTINCT LANGUAGES" with a 200.
                && !"en".equalsIgnoreCase(cfg.getTargetLanguageCode());
        boolean autoCorrectActive = com.killer560.hub.modules.Modules.installed("autocorrect") && AutoCorrectConfig.getInstance().isEnabled();
        boolean emotesActive = emotesOn();

        if (!translateActive && !autoCorrectActive && !emotesActive) return false;

        String commandWord = null;
        String toProcess = normalizedMessage;
        if (normalizedMessage.startsWith("/")) {
            Matcher m = CHAT_ROUTING_COMMAND.matcher(normalizedMessage);
            if (!m.matches()) {
                return false;
            }
            commandWord = m.group(1);
            toProcess = m.group(2);
            // A whisper's first word is the recipient's IGN: fold it into the command word so it is never translated
            // or corrected. /r and /reply take no recipient.
            if (WHISPER_COMMANDS.contains(commandWord.toLowerCase(java.util.Locale.ROOT))) {
                Matcher recipient = WHISPER_RECIPIENT.matcher(toProcess);
                if (recipient.matches()) {
                    commandWord = commandWord + " " + recipient.group(1);
                    toProcess = recipient.group(2);
                }
            }
        }

        processAndSend(toProcess, commandWord, addToHistory, translateActive, autoCorrectActive, emotesActive, cfg);
        return true;
    }

    /**
     * Runs {@code message} through the outgoing chat pipeline (Chat Emotes -> Translate, never Auto Correct) and sends
     * it, for lines the mod generates rather than the player types (e.g. {@code /cringe}).
     */
    public static void sendGenerated(String message) { sendGenerated(message, null); }

    /**
     * Same as {@link #sendGenerated(String)}, but routed to a specific Hypixel chat channel (e.g. "pc").
     */
    public static void sendGenerated(String message, String commandWord) {
        if (message == null || message.isBlank()) return;
        TranslateConfig cfg = TranslateConfig.getInstance();
        boolean translateActive = cfg.isEnabled() && !cfg.getTargetLanguageCode().isBlank()
                && !"en".equalsIgnoreCase(cfg.getTargetLanguageCode());
        // No Auto Correct here: generated text has no typos and often carries a player name it would mangle.
        boolean autoCorrectActive = false;
        boolean emotesActive = emotesOn();
        // addToHistory=false: the player never typed it, so Up Arrow must not recall it.
        processAndSend(message, commandWord, false, translateActive, autoCorrectActive, emotesActive, cfg);
    }

    private static boolean emotesOn() {
        return com.killer560.hub.modules.Modules.installed("emotes") && ChatEmoteConfig.getInstance().isEnabled();
    }

    private static void processAndSend(String toProcess, String commandWord, boolean addToHistory,
            boolean translateActive, boolean autoCorrectActive, boolean emotesActive, TranslateConfig cfg) {
        String finalCommandWord = commandWord;

        // Auto Correct is local, so it runs synchronously first.
        String corrected = autoCorrectActive ? AutoCorrectFeature.correct(toProcess) : toProcess;

        // Emote triggers convert next and are never sent to a translator; only the body between them is translated.
        String prefix = "";
        String body = corrected;
        String suffix = "";
        if (emotesActive) {
            ChatEmoteFeature.Split split = ChatEmoteFeature.split(corrected);
            prefix = split.prefix();
            body = split.body();
            suffix = split.suffix();
        }
        String correctedWithEmotes = emotesActive ? ChatEmoteFeature.join(prefix, body, suffix) : corrected;

        Minecraft client = Minecraft.getInstance();
        if (addToHistory) {
            String historyText = finalCommandWord == null
                    ? correctedWithEmotes : "/" + finalCommandWord + " " + correctedWithEmotes;
            McCompat.chat(client).addRecentChat(historyText);
        }

        if (!translateActive || body.isEmpty()) {
            // Translate is off, or only emote triggers remained.
            if (client.player != null) {
                sendFinal(client, finalCommandWord, correctedWithEmotes, addToHistory);
            }
            return;
        }

        String targetCode = cfg.getTargetLanguageCode();
        String bodyToTranslate = body;
        String emotePrefix = prefix;
        String emoteSuffix = suffix;
        CompletableFuture<TranslationResult> translating = CompletableFuture.supplyAsync(() -> {
            try {
                return translate(bodyToTranslate, targetCode);
            } catch (Exception e) {
                LOGGER.warn("Translate request failed, sending original message instead", e);
                return (TranslationResult) null;
            }
        }, EXECUTOR).completeOnTimeout(null, 25, TimeUnit.SECONDS);
        // Wait for this translation AND every earlier send (see sendChain).
        sendChain = sendChain
                .exceptionally(t -> null)
                .thenCombine(translating, (ignored, result) -> result)
                .thenAccept(result -> client.execute(() -> {
                    if (client.player == null) {
                        return;
                    }
                    String translatedBody = result != null ? result.text() : null;
                    if (translatedBody == null) {
                        ModOverlayMessage.show("§c[Killer560's Mod] Translation failed, sent in English instead", 3000);
                    }
                    // Never send a blank payload (a provider once returned "" on a 2xx): it would become a bare "/ac".
                    String bodyOut = (translatedBody != null && !translatedBody.isBlank())
                            ? translatedBody : bodyToTranslate;
                    String outgoing = emotesActive ? ChatEmoteFeature.join(emotePrefix, bodyOut, emoteSuffix) : bodyOut;
                    sendFinal(client, finalCommandWord, outgoing, addToHistory);
                }))
                .exceptionally(t -> {
                    LOGGER.warn("Outgoing translate send failed", t);
                    return null;
                });
    }

    /** @param typed true for a typed line (it goes out the way vanilla sends a command), false for a generated one. */
    private static void sendFinal(Minecraft client, String commandWord, String text, boolean typed) {
        if (!"kc".equalsIgnoreCase(commandWord)) {
            // A line over 256 characters makes the packet encoder throw, and a section sign or control character gets
            // a kick: strip those and cap the line (as Spotify lyrics' chatSafe), counting "/" and the command.
            text = com.killer560.hub.spotify.SpotifyLyricsFeature.chatSafe(text,
                    commandWord == null ? "" : "/" + commandWord + " ");
            if (text.isEmpty()) {
                return;
            }
        }
        if (commandWord == null) {
            // Plain chat: while his channel is Mod Chat (/chat k), Fabric's ALLOW_CHAT hands this to the relay.
            if (typed) {
                client.player.connection.sendChat(text);
            } else {
                OutgoingChat.chat(text);
            }
        } else if ("kc".equalsIgnoreCase(commandWord)) {
            // Mod Chat is this mod's own channel, not a Hypixel command: straight to the relay, never to Hypixel.
            com.killer560.hub.modchat.ModChatChannel.sendLine(text);
        } else if (typed) {
            client.player.connection.sendCommand(commandWord + " " + text);
        } else {
            // A generated line is always for Hypixel's channel commands (/pc, /ac, /msg ...): it goes out at once, below
            // the client dispatcher (util/OutgoingChat -> ServerCommands), where no client command can catch it.
            OutgoingChat.command(commandWord + " " + text);
        }
    }

    /** Convenience overload for outgoing chat, where the typed text is always assumed English. */
    public static TranslationResult translate(String text, String targetCode) throws Exception {
        return translate(text, "en", targetCode);
    }

    /**
     * Tries Google Translate first ({@code sl=auto} ignores {@code sourceCode}), then MyMemory, which has no real
     * "auto", so pass a real code ("en" for outgoing chat) or {@code "auto"} when the source is unknown (Click
     * Translate). A wrong fixed source asks MyMemory for English -&gt; English, which it rejects with a 200
     * "PLEASE SELECT TWO DISTINCT LANGUAGES".
     */
    public static TranslationResult translate(String text, String sourceCode, String targetCode) throws Exception {
        try {
            return translateGoogle(text, targetCode);
        } catch (Exception e) {
            LOGGER.warn("Google Translate failed ({}), falling back to MyMemory", e.getMessage());
            return translateMyMemory(text, sourceCode, targetCode);
        }
    }

    /** One translation request; the real one asks the service, a test passes its own. */
    public interface Fetch {
        TranslationResult get(String text) throws Exception;
    }

    /**
     * Click Translate's call: a result that is only the source text again is a failure, never a translation. When
     * the service detects a language whose own script is not Latin (Bulgarian typed in Latin letters, say) and hands
     * the text back, the text is put into that script and asked ONCE more. Returns null when nothing real came back.
     */
    public static TranslationResult translateReadable(String text, String targetCode) throws Exception {
        return translateReadable(text, targetCode, t -> translate(t, "auto", targetCode));
    }

    public static TranslationResult translateReadable(String text, String targetCode, Fetch fetch) throws Exception {
        TranslationResult first = fetch.get(text);
        if (!sameText(first.text(), text)) {
            return first;
        }
        String lang = first.detectedLanguageCode();
        if (lang != null && lang.regionMatches(true, 0, targetCode, 0, 2)) {
            return first; // already in the target language
        }
        String script = RomanizedText.toNative(text, lang);
        if (script == null) {
            return null;
        }
        TranslationResult second = fetch.get(script);
        return sameText(second.text(), script) || sameText(second.text(), text) ? null
                : new TranslationResult(second.text(), lang);
    }

    private static boolean sameText(String a, String b) {
        return a.trim().replaceAll("\s+", " ").equalsIgnoreCase(b.trim().replaceAll("\s+", " "));
    }

    private static TranslationResult translateGoogle(String text, String targetCode) throws Exception {
        String url = GOOGLE_ENDPOINT + "?client=gtx&sl=auto&tl=" + urlEncode(targetCode) + "&dt=t&q=" + urlEncode(text);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("User-Agent", BROWSER_USER_AGENT)
                .GET().build();
        HttpResponse<String> response = ModNet.send(HTTP, request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new RuntimeException("Google Translate returned HTTP " + response.statusCode());
        }

        JsonArray root = JsonParser.parseString(response.body()).getAsJsonArray();
        JsonArray sentences = root.get(0).getAsJsonArray();
        StringBuilder result = new StringBuilder();
        for (JsonElement el : sentences) {
            JsonArray sentence = el.getAsJsonArray();
            if (!sentence.isEmpty() && !sentence.get(0).isJsonNull()) {
                result.append(sentence.get(0).getAsString());
            }
        }

        // Element 2 of the root array is the detected source code (e.g. "ja") when sl=auto; unofficial endpoint, so
        // extracted defensively: a shape mismatch leaves it unknown rather than breaking the translation.
        String detected = null;
        try {
            if (root.size() > 2 && root.get(2) != null && root.get(2).isJsonPrimitive()) {
                detected = root.get(2).getAsString();
            }
        } catch (Exception ignored) {
        }
        return new TranslationResult(result.toString(), detected);
    }

    /**
     * MyMemory's keyword for "detect the source language" is "autodetect"; its response then carries
     * {@code responseData.detectedLanguage}.
     */
    private static TranslationResult translateMyMemory(String text, String sourceCode, String targetCode) throws Exception {
        String myMemorySource = "auto".equalsIgnoreCase(sourceCode) ? "autodetect" : sourceCode;
        String url = MYMEMORY_ENDPOINT + "?q=" + urlEncode(text) + "&langpair=" + urlEncode(myMemorySource + "|" + targetCode);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(java.time.Duration.ofSeconds(10))
                .header("User-Agent", BROWSER_USER_AGENT)
                .GET().build();
        HttpResponse<String> response = ModNet.send(HTTP, request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) throw new RuntimeException("MyMemory returned HTTP " + response.statusCode());

        JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
        JsonObject responseData = root.getAsJsonObject("responseData");
        if (responseData == null || !responseData.has("translatedText")) {
            throw new RuntimeException("MyMemory response missing translatedText");
        }
        // MyMemory reports quota, length and same-language errors as a normal-looking translatedText (with the real
        // status in the body): never let one of those be sent to chat as if it were the translation.
        String translated = responseData.get("translatedText").getAsString();
        if ((root.has("responseStatus") && root.get("responseStatus").isJsonPrimitive()
                && !"200".equals(root.get("responseStatus").getAsString()))
                || translated.startsWith("MYMEMORY WARNING") || translated.startsWith("PLEASE SELECT TWO DISTINCT")) {
            throw new RuntimeException("MyMemory refused: " + root.get("responseStatus"));
        }
        String detected = responseData.has("detectedLanguage") && !responseData.get("detectedLanguage").isJsonNull()
                ? responseData.get("detectedLanguage").getAsString() : null;
        return new TranslationResult(translated, detected);
    }

    private static String urlEncode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private TranslateFeature() {
    }
}
