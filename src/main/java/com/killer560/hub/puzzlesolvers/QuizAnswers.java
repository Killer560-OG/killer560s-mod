package com.killer560.hub.puzzlesolvers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The Quiz answer tables: the jar's two files, overlaid by our website's {@code quiz-answers.json} when that is newer
 * ({@code {"version": n, "game_version": "SkyBlock v0.28", "main": {question: [answers]}, "alpha": {...}}}; an empty
 * answer list withdraws an answer, and {@code ["?"]} under alpha says that main's answer does not hold there and alpha's is unknown).
 */
public final class QuizAnswers {

    /** Date and serial of the bundled quiz-answers files: bump it whenever they change. */
    public static final long BUNDLED_VERSION = 2026122301L;
    /** The update, as Hypixel's join message names it, that the bundled counts were checked for: bump it with them. */
    private static final String BUNDLED_FOR = "SkyBlock v0.28";
    private static final String URL = "https://killer560smod.pages.dev/quiz-answers.json";
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_QUESTIONS = 200;
    private static final long EVERY_MS = 3 * 3_600_000L;
    private static final long RETRY_MS = 15 * 60_000L;
    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-puzzlesolvers");

    public record Tables(Map<String, List<String>> main, Map<String, List<String>> alpha) {
    }

    public static final Tables BUNDLED = new Tables(bundled("quiz-answers.json"), bundled("quiz-answers-alpha.json"));
    private static volatile Tables live = BUNDLED;
    private static volatile long liveVersion = BUNDLED_VERSION;
    private static volatile String checkedFor = BUNDLED_FOR;
    /** Our website's clock minus this PC's, in ms. */
    private static volatile long clockOffset;
    private static volatile long nextFetch;
    private static boolean cacheRead;

    private QuizAnswers() {
    }

    private static Map<String, List<String>> bundled(String file) {
        return SolverData.load(file, new TypeToken<Map<String, List<String>>>() { }.getType(), Map.of(),
                "killer560smod-puzzlesolvers", "[QuizSolver]", file + " missing", file);
    }

    public static Tables live() {
        return live;
    }

    /** The update the counts in use were checked for ("SkyBlock v0.28"). */
    static String checkedFor() {
        return checkedFor;
    }

    /** The time by our website's clock once it has answered: the SkyBlock year follows from the time, and a PC's clock can be hours off. */
    static long now() {
        return System.currentTimeMillis() + clockOffset;
    }

    private static Path cache() {
        return ModPaths.config("killer560smod-quizsolver-remote.txt");
    }

    /** Fetches off the calling thread when the last try is old enough; cheap to call every tick. */
    public static void refresh() {
        long now = System.currentTimeMillis();
        if (now < nextFetch) return;
        nextFetch = now + EVERY_MS;
        CompletableFuture.runAsync(QuizAnswers::update);
    }

    private static synchronized void update() {
        try {
            if (!cacheRead) {
                cacheRead = true;
                if (Files.isRegularFile(cache()) && Files.size(cache()) <= MAX_BYTES) apply(Files.readString(cache()));
            }
        } catch (Exception e) {
            LOGGER.info("[QuizSolver] cached answers unusable: {}", e.toString());
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(ModNet.url("quiz-answers", URL)))
                .timeout(Duration.ofSeconds(10)).header("User-Agent", "killer560smod").build();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            HttpResponse<InputStream> response = ModNet.send(http, request, HttpResponse.BodyHandlers.ofInputStream());
            response.headers().firstValue("date").ifPresent(QuizAnswers::setClock);
            try (InputStream in = response.body()) {
                byte[] body = in.readNBytes(MAX_BYTES + 1);
                if (response.statusCode() != 200 || body.length > MAX_BYTES) {
                    throw new java.io.IOException("HTTP " + response.statusCode() + ", " + body.length + " bytes");
                }
                String text = new String(body, StandardCharsets.UTF_8);
                if (apply(text)) Files.writeString(ModPaths.forWrite(cache()), text);
            }
        } catch (Exception e) {
            nextFetch = System.currentTimeMillis() + RETRY_MS;
            LOGGER.info("[QuizSolver] answers not fetched, keeping version {}: {}", liveVersion, e.toString());
        }
    }

    private static void setClock(String date) {
        try {
            clockOffset = ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - System.currentTimeMillis();
        } catch (DateTimeParseException e) {
            LOGGER.info("[QuizSolver] website date \"{}\" unusable", date);
        }
    }

    /** True when {@code json} is well formed and at least as new as the tables in use; throws when it is malformed. */
    private static boolean apply(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        long version = root.get("version").getAsLong();
        if (version <= BUNDLED_VERSION || version < liveVersion) return false;
        Tables next = new Tables(overlay(BUNDLED.main(), root.getAsJsonObject("main")),
                overlay(BUNDLED.alpha(), root.getAsJsonObject("alpha")));
        String game = root.has("game_version") ? checked(root.get("game_version").getAsString(), 1) : checkedFor;
        live = next;
        liveVersion = version;
        checkedFor = game;
        LOGGER.info("[QuizSolver] using website answers version {}", version);
        return true;
    }

    private static Map<String, List<String>> overlay(Map<String, List<String>> base, JsonObject over) {
        if (over.size() > MAX_QUESTIONS) throw new IllegalArgumentException("too many questions");
        Map<String, List<String>> out = new LinkedHashMap<>(base);
        for (Map.Entry<String, JsonElement> e : over.entrySet()) {
            // A short key would prefix-match unrelated chat lines.
            String question = checked(e.getKey(), 15);
            List<String> answers = new ArrayList<>();
            for (JsonElement a : e.getValue().getAsJsonArray()) answers.add(checked(a.getAsString(), 1));
            if (answers.size() > 20) throw new IllegalArgumentException("too many answers");
            if (answers.isEmpty()) out.remove(question);
            else out.put(question, answers);
        }
        return out;
    }

    private static String checked(String s, int min) {
        if (s.strip().length() < min || s.length() > 200) throw new IllegalArgumentException("bad text length");
        return s;
    }

    /** For the testkit: back to the jar's tables, with the cache unread. */
    public static synchronized void resetForTest() {
        live = BUNDLED;
        liveVersion = BUNDLED_VERSION;
        checkedFor = BUNDLED_FOR;
        clockOffset = 0;
        nextFetch = System.currentTimeMillis() + EVERY_MS;
        cacheRead = false;
    }

    /** For the testkit: one cache read and fetch on the calling thread. */
    public static void updateForTest() {
        update();
    }
}
