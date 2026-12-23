package com.killer560.hub.spotify;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModNet;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * YouTube's captions for a video known only by its title, channel and length (Windows gives no address): the site's
 * search, then the found video's caption list, then one caption file. No key, account or cookie. The title and channel
 * go out as the search words and then the found video's id; the length is only compared here, and nothing about the
 * player is sent.
 *
 * <p>These are the site's own app endpoints, not a public API: they have changed before and can again, and then every
 * lookup fails quietly ({@link VideoCaptions} rests after a few). The app clients are asked for the caption list
 * because their caption addresses need no token; the web player's need one and come back empty without it.
 */
final class YouTubeCaptions implements VideoCaptions.Source {

    private static final String SEARCH = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String PLAYER = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
    /** The only address a caption file is read from, whatever the caption list says. */
    private static final String CAPTION_FILE = "https://www.youtube.com/api/timedtext?";
    /** The search filter "videos only". */
    private static final String VIDEOS_ONLY = "EgIQAQ==";
    private static final String[] SEARCH_CLIENT = {"WEB", "2.20250101.00.00"};
    /** Asked in this order, the second only when the first is refused. */
    private static final String[][] PLAYER_CLIENTS = {{"ANDROID", "20.10.38"}, {"IOS", "20.10.4"}};

    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern FORMAT = Pattern.compile("&fmt=[^&]*");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final int MAX_QUERY = 200;
    private static final int MAX_BYTES = 8 << 20;
    /** One request with its whole answer: a stalled one must not hold the lyrics thread. */
    private static final int ANSWER_SECONDS = 10;
    private static final int MAX_DEPTH = 48;
    private static final int MAX_RESULTS = 40;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Override
    public List<VideoCaptions.Cue> cues(String channel, String title, double seconds, String language) throws Exception {
        String id = search(channel, title, seconds);
        if (id == null) {
            return List.of();
        }
        String refused = null;
        for (String[] client : PLAYER_CLIENTS) {
            JsonObject body = context(client);
            body.addProperty("videoId", id);
            JsonObject player = post(PLAYER, body);
            String status = text(child(player, "playabilityStatus"), "status");
            if (!"OK".equals(status)) {
                refused = "the caption list was refused (" + status + ")";
                continue;
            }
            // The search row was only a hint: the video's own details decide.
            JsonObject details = child(player, "videoDetails");
            if (!VideoCaptions.sameVideo(channel, title, seconds, text(details, "author"), text(details, "title"),
                    number(details, "lengthSeconds"), LyricsEngine.SAME_VERSION_SECONDS)) {
                return List.of();
            }
            JsonObject track = track(child(child(player, "captions"), "playerCaptionsTracklistRenderer"), language);
            if (track == null) {
                return List.of();
            }
            String address = text(track, "baseUrl");
            if (!address.startsWith(CAPTION_FILE) || address.contains("exp=xpe")) {
                refused = "the caption address needs a token";
                continue;
            }
            String file = read(HttpRequest.newBuilder(uri(FORMAT.matcher(address).replaceAll("") + "&fmt=json3")).GET());
            if (file.isBlank()) {
                refused = "the caption file came back empty";
                continue;
            }
            return cues(file);
        }
        throw new IOException(refused);
    }

    /** The id of the first search result that is this video, or null. */
    private static String search(String channel, String title, double seconds) throws Exception {
        String query = (title + " " + channel).trim();
        JsonObject body = context(SEARCH_CLIENT);
        body.addProperty("query", query.length() > MAX_QUERY ? query.substring(0, MAX_QUERY) : query);
        body.addProperty("params", VIDEOS_ONLY);
        List<JsonObject> videos = new ArrayList<>();
        collect(post(SEARCH, body), "videoRenderer", videos, 0);
        for (JsonObject video : videos) {
            String id = text(video, "videoId");
            // A row's length is rounded to the second, so it gets a second more; the video's own length is checked next.
            if (VIDEO_ID.matcher(id).matches() && VideoCaptions.sameVideo(channel, title, seconds, text(video, "ownerText"),
                    text(video, "title"), clock(text(video, "lengthText")), LyricsEngine.SAME_VERSION_SECONDS + 1)) {
                return id;
            }
        }
        return null;
    }

    /**
     * Which captions to read: written ones before automatic ones, and within each the player's language, then English.
     * With neither, the captions of the sound that plays, else the first; null when the video has none.
     */
    private static JsonObject track(JsonObject list, String language) {
        JsonArray tracks = array(list, "captionTracks");
        JsonObject[] best = new JsonObject[4];
        for (JsonElement e : tracks) {
            JsonObject track = e.getAsJsonObject();
            String code = text(track, "languageCode").toLowerCase(Locale.ROOT);
            int slot = "asr".equals(text(track, "kind")) ? 2 : 0;
            if (best[slot] == null && speaks(code, language)) {
                best[slot] = track;
            }
            if (best[slot + 1] == null && speaks(code, "en")) {
                best[slot + 1] = track;
            }
        }
        for (JsonObject track : best) {
            if (track != null) {
                return track;
            }
        }
        if (tracks.isEmpty()) {
            return null;
        }
        int own = 0;
        JsonArray sounds = array(list, "audioTracks");
        int playing = (int) number(list, "defaultAudioTrackIndex");
        if (playing >= 0 && playing < sounds.size()) {
            JsonArray theirs = array(sounds.get(playing).getAsJsonObject(), "captionTrackIndices");
            own = theirs.isEmpty() ? 0 : theirs.get(0).getAsInt();
        }
        return tracks.get(own >= 0 && own < tracks.size() ? own : 0).getAsJsonObject();
    }

    private static boolean speaks(String code, String language) {
        return !language.isEmpty() && (code.equals(language) || code.startsWith(language + "-"));
    }

    /**
     * A caption file's events as captions. Automatic captions time every word; written ones are one text a caption.
     * A window (no text) and the line break that rolls a row up are not captions.
     */
    static List<VideoCaptions.Cue> cues(String json3) {
        List<VideoCaptions.Cue> out = new ArrayList<>();
        for (JsonElement e : array(JsonParser.parseString(json3).getAsJsonObject(), "events")) {
            JsonObject event = e.getAsJsonObject();
            JsonArray segs = array(event, "segs");
            double start = number(event, "tStartMs") / 1000.0;
            if (segs.isEmpty() || event.has("aAppend") || !(start >= 0)) {
                continue;
            }
            StringBuilder text = new StringBuilder();
            List<Double> starts = new ArrayList<>();
            boolean timed = false;
            for (JsonElement s : segs) {
                JsonObject seg = s.getAsJsonObject();
                String part = text(seg, "utf8");
                timed |= seg.has("tOffsetMs");
                double at = start + Math.max(0, number(seg, "tOffsetMs")) / 1000.0;
                for (String word : SPACE.split(part.trim())) {
                    if (!word.isEmpty()) {
                        starts.add(at);
                    }
                }
                text.append(part);
            }
            out.add(new VideoCaptions.Cue(start, start + Math.max(0, number(event, "dDurationMs")) / 1000.0, text.toString(),
                    timed ? starts.stream().mapToDouble(Double::doubleValue).toArray() : null));
        }
        return out;
    }

    private static JsonObject context(String[] client) {
        JsonObject name = new JsonObject();
        name.addProperty("clientName", client[0]);
        name.addProperty("clientVersion", client[1]);
        JsonObject context = new JsonObject();
        context.add("client", name);
        JsonObject body = new JsonObject();
        body.add("context", context);
        return body;
    }

    private static JsonObject post(String address, JsonObject body) throws Exception {
        return JsonParser.parseString(read(HttpRequest.newBuilder(uri(address)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())))).getAsJsonObject();
    }

    /** Read on every call, so a harness can point the service at its own server at run time. */
    private static URI uri(String address) {
        return URI.create(ModNet.url("youtube", address));
    }

    /** The request timeout ends at the answer's first line, so the wait for the whole answer has its own limit. */
    private static String read(HttpRequest.Builder request) throws Exception {
        CompletableFuture<HttpResponse<byte[]>> sent = ModNet.sendAsync(HTTP, request.timeout(Duration.ofSeconds(8)).build(),
                HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(), MAX_BYTES));
        try {
            HttpResponse<byte[]> answer = sent.get(ANSWER_SECONDS, TimeUnit.SECONDS);
            if (answer.statusCode() / 100 != 2) {
                throw new IOException("HTTP " + answer.statusCode());
            }
            return new String(answer.body(), StandardCharsets.UTF_8);
        } finally {
            sent.cancel(true);   // nothing once answered; an answer that stalled is dropped
        }
    }

    /** Every object stored under {@code key}, wherever the site nests it this month. */
    private static void collect(JsonElement at, String key, List<JsonObject> out, int depth) {
        if (depth > MAX_DEPTH || out.size() >= MAX_RESULTS) {
            return;
        }
        if (at.isJsonArray()) {
            for (JsonElement e : at.getAsJsonArray()) {
                collect(e, key, out, depth + 1);
            }
        } else if (at.isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : at.getAsJsonObject().entrySet()) {
                if (e.getKey().equals(key) && e.getValue().isJsonObject()) {
                    out.add(e.getValue().getAsJsonObject());
                } else {
                    collect(e.getValue(), key, out, depth + 1);
                }
            }
        }
    }

    private static JsonObject child(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    /** A plain member, or the text of the site's {@code simpleText} and {@code runs} forms; "" when there is none. */
    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || e.isJsonArray()) {
            return "";
        }
        if (e.isJsonPrimitive()) {
            return e.getAsString();
        }
        JsonObject shaped = e.getAsJsonObject();
        if (shaped.has("simpleText")) {
            return text(shaped, "simpleText");
        }
        StringBuilder all = new StringBuilder();
        for (JsonElement run : array(shaped, "runs")) {
            if (run.isJsonObject()) {
                all.append(text(run.getAsJsonObject(), "text"));
            }
        }
        return all.toString();
    }

    /** A number given as a number or as text, or -1. */
    private static double number(JsonObject o, String key) {
        try {
            return Double.parseDouble(text(o, key));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "8:08" or "1:02:03" in seconds, or -1. */
    private static double clock(String shown) {
        double seconds = 0;
        for (String part : shown.split(":")) {
            if (part.isEmpty() || part.length() > 3 || !part.chars().allMatch(Character::isDigit)) {
                return -1;
            }
            seconds = seconds * 60 + Integer.parseInt(part);
        }
        return seconds;
    }
}
