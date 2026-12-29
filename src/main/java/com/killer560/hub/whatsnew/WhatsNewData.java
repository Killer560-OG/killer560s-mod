package com.killer560.hub.whatsnew;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RemoveFor20;
import org.slf4j.Logger;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The What's New screen's data: the bundled {@code assets/killer560smod/whatsnew.json}, a list (newest first) of
 * {@code {date, summary, sections:[{title, blurb, items:[text | {text, cheat}]}]}}. Read once, lazily, off the render
 * thread (the screen starts it); an item marked {@code cheat} only shows in a cheat build, one marked {@code removed20}
 * (a Remove-for-2.0 feature, tools/whatsnew_removed20.py) only while {@link RemoveFor20#ACTIVE}, and a section left
 * with no items is dropped. {@code tools/whatsnew-add.py} appends a ship's changelog lines and picks the day's summary
 * from them, a whole phrase, or "" when no line has a short one.
 */
public final class WhatsNewData {

    public record Section(String title, String blurb, List<String> items) {
    }

    private static final Pattern BRACKETS = Pattern.compile(" ?\\([^()]*\\)?");
    /** Where a phrase of a line ends: a sentence, a clause, a ", and ..." turn, or the line itself. */
    private static final Pattern PHRASE_END = Pattern.compile(
            "(?<=\\w{4})\\.(?= )|[;:](?= )|, (?=(?:and|so|but|which|with|instead|even|not) )|$");

    public record Update(String date, String summary, List<Section> sections) {
        /** A summary written by hand stays while it fits. One that does not, or is only the start of a line, is picked again: the
         *  longest whole phrase of a line that fits, else the number of changes. */
        public String heading(Predicate<String> fits) {
            List<String> lines = sections.stream().flatMap(s -> s.items().stream()).toList();
            if (!summary.isEmpty() && fits.test(summary) && lines.stream().noneMatch(l -> l.startsWith(summary))) {
                return summary;
            }
            for (String line : lines) {
                String l = BRACKETS.matcher(line).replaceAll("").strip();
                if (l.endsWith(".")) {
                    l = l.substring(0, l.length() - 1);
                }
                String best = "";
                for (Matcher m = PHRASE_END.matcher(l); m.find(); ) {
                    String start = l.substring(0, m.start());
                    boolean inList = m.group().equals(", ") && start.contains(","); // "a, b, and c" does not end after b
                    if (!inList && start.split(" ").length >= 5 && start.chars().filter(c -> c == '"').count() % 2 == 0
                            && fits.test(start)) {
                        best = start;
                    }
                }
                if (!best.isEmpty()) {
                    return best;
                }
            }
            return lines.size() == 1 ? "1 change" : lines.size() + " changes";
        }
    }

    private static final Logger LOGGER = ModLog.get("killer560smod-whatsnew");
    private static final String RESOURCE = "/assets/killer560smod/whatsnew.json";
    private static volatile List<Update> loaded;
    private static CompletableFuture<Void> loading;

    private WhatsNewData() {
    }

    /** The updates once read, else null (the read runs in the background after the first call). */
    public static synchronized List<Update> get() {
        if (loaded == null && loading == null) {
            loading = CompletableFuture.runAsync(() -> loaded = parse());
        }
        return loaded;
    }

    static List<Update> parse() {
        List<Update> out = new ArrayList<>();
        try (var in = WhatsNewData.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return out;
            }
            JsonArray arr = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
            for (JsonElement e : arr) {
                JsonObject u = e.getAsJsonObject();
                List<Section> secs = new ArrayList<>();
                for (JsonElement se : u.getAsJsonArray("sections")) {
                    JsonObject s = se.getAsJsonObject();
                    List<String> items = new ArrayList<>();
                    for (JsonElement ie : s.getAsJsonArray("items")) {
                        boolean cheat = flag(ie, "cheat");
                        if ((!cheat || BuildVariant.CHEAT_FEATURES_ENABLED) && (RemoveFor20.ACTIVE || !flag(ie, "removed20"))) {
                            items.add(ie.isJsonObject() ? ie.getAsJsonObject().get("text").getAsString() : ie.getAsString());
                        }
                    }
                    if (!items.isEmpty()) {
                        secs.add(new Section(s.get("title").getAsString(), s.get("blurb").getAsString(), items));
                    }
                }
                if (!secs.isEmpty()) {
                    // The file cuts a summary taken from an item at 60 letters; the window cuts it to its own width.
                    String summary = u.get("summary").getAsString();
                    out.add(new Update(u.get("date").getAsString(), secs.stream().flatMap(s -> s.items().stream())
                            .filter(i -> i.startsWith(summary)).findFirst().orElse(summary), secs));
                }
            }
        } catch (Exception ex) {
            LOGGER.warn("whatsnew.json unreadable: {}", ex.toString());
        }
        return out;
    }

    private static boolean flag(JsonElement item, String name) {
        return item.isJsonObject() && item.getAsJsonObject().has(name) && item.getAsJsonObject().get(name).getAsBoolean();
    }
}
