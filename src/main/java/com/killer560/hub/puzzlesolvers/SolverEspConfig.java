package com.killer560.hub.puzzlesolvers;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

/**
 * The world highlight settings of every puzzle/boss solver, one set per solver (Through Walls, Waypoint Style, colors), read by
 * {@link SolverEspRender}. A file from before the split holds the shared values at its top level, which every solver starts from.
 * Saved in {@code killer560smod-solveresp.json}. Not cheat-gated: a solver highlight only redraws an answer already worked out from data given.
 */
public final class SolverEspConfig {

    /** Every solver that draws a world highlight through {@link SolverEspRender}. */
    public enum Solver {
        BOULDER("Boulder Solver"), QUIZ("Quiz Solver"), ICE_FILL("Ice Fill Solver"), ICE_PATH("Ice Path Solver"),
        WEIRDOS("Weirdos Solver"), WATER("Water Board Solver"), BEAMS("Creeper Beams Solver"), BLAZE("Blaze Solver"),
        TIC_TAC_TOE("Tic Tac Toe Solver"), TELEPORT_MAZE("Teleport Maze Solver"), LIVID("Livid Solver"),
        P4_PLATFORM("P4 Platform Highlight");

        public final String label;

        Solver(String label) {
            this.label = label;
        }
    }

    public enum WaypointStyle {
        OUTLINE("Outline"), FULL("Fill"), FILL_OUTLINE("Fill + Outline");

        public final String label;

        WaypointStyle(String label) {
            this.label = label;
        }

        public WaypointStyle next() { return values()[(ordinal() + 1) % values().length]; }

        public WaypointStyle previous() { return values()[(ordinal() + values().length - 1) % values().length]; }
    }

    /** One solver's highlight settings. Default ON; each solver is itself off by default. */
    private static final class Entry {
        boolean enabled = true;
        boolean throughWalls = true;
        /** How waypoint-style highlights are drawn: full block or outline. */
        WaypointStyle waypointStyle = WaypointStyle.OUTLINE;
        /** Per-slot color override as ARGB; 0 = the solver's own color. What each slot means is in gui/tab/SolverEspRows. */
        final int[] colors = new int[COLOR_SLOTS];
        /** Line width override for every line and outline this solver draws; 0 = each call's own width. */
        float lineWidth;
        /** Precise Outline: a highlighted block is traced in its exact shape. */
        boolean precise;
    }

    public static final int COLOR_SLOTS = 4;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-solveresp.json");

    private static SolverEspConfig instance;

    private final Map<Solver, Entry> entries = new EnumMap<>(Solver.class);

    private SolverEspConfig() {
        for (Solver s : Solver.values()) {
            entries.put(s, new Entry());
        }
    }

    public static SolverEspConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new SolverEspConfig();
            return;
        }
        try {
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            SolverEspConfig cfg = new SolverEspConfig();
            // The shared values of a file from before the split are every solver's starting point.
            boolean sharedThroughWalls = ConfigJson.getBool(obj, "throughWalls", true);
            boolean sharedEnabled = ConfigJson.getBool(obj, "enabled", true);
            WaypointStyle sharedStyle = ConfigJson.getEnum(obj, "waypointStyle", WaypointStyle.class, WaypointStyle.OUTLINE);
            JsonObject solvers = obj.has("solvers") && obj.get("solvers").isJsonObject()
                    ? obj.getAsJsonObject("solvers") : new JsonObject();
            for (Solver s : Solver.values()) {
                Entry e = cfg.entries.get(s);
                JsonElement own = solvers.get(s.name());
                if (own != null && own.isJsonObject()) {
                    JsonObject o = own.getAsJsonObject();
                    e.enabled = ConfigJson.getBool(o, "enabled", sharedEnabled);
                    e.throughWalls = ConfigJson.getBool(o, "throughWalls", sharedThroughWalls);
                    e.waypointStyle = ConfigJson.getEnum(o, "waypointStyle", WaypointStyle.class, sharedStyle);
                    for (int i = 0; i < COLOR_SLOTS; i++) {
                        e.colors[i] = o.has("color" + i) ? o.get("color" + i).getAsInt() : 0;
                    }
                    e.lineWidth = o.has("lineWidth") ? o.get("lineWidth").getAsFloat() : 0f;
                    e.precise = ConfigJson.getBool(o, "precise", false);
                } else {
                    e.enabled = sharedEnabled;
                    e.throughWalls = sharedThroughWalls;
                    e.waypointStyle = sharedStyle;
                }
            }
            instance = cfg;
        } catch (Exception e) {
            instance = new SolverEspConfig();
        }
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            JsonObject solvers = new JsonObject();
            for (Solver s : Solver.values()) {
                Entry e = entries.get(s);
                JsonObject o = new JsonObject();
                o.addProperty("enabled", e.enabled);
                o.addProperty("throughWalls", e.throughWalls);
                o.addProperty("waypointStyle", e.waypointStyle.name());
                for (int i = 0; i < COLOR_SLOTS; i++) {
                    o.addProperty("color" + i, e.colors[i]);
                }
                o.addProperty("lineWidth", e.lineWidth);
                o.addProperty("precise", e.precise);
                solvers.add(s.name(), o);
            }
            obj.add("solvers", solvers);
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }

    public boolean isEnabled(Solver solver) { return entries.get(solver).enabled; }

    public void setEnabled(Solver solver, boolean enabled) { entries.get(solver).enabled = enabled; }

    public boolean isThroughWalls(Solver solver) { return entries.get(solver).throughWalls; }

    public void setThroughWalls(Solver solver, boolean throughWalls) { entries.get(solver).throughWalls = throughWalls; }

    /** One-time move of a solver's old private fill switch onto the shared style; saves the shared file. */
    public void migrateFill(Solver solver, boolean fill) {
        setWaypointStyle(solver, fill ? WaypointStyle.FULL : WaypointStyle.OUTLINE);
        save();
    }

    public WaypointStyle getWaypointStyle(Solver solver) { return entries.get(solver).waypointStyle; }

    public void setWaypointStyle(Solver solver, WaypointStyle s) {
        entries.get(solver).waypointStyle = s == null ? WaypointStyle.OUTLINE : s;
    }

    /** The ARGB the player picked for a color slot of this solver, 0 when none (draw the solver's own color) or {@code slot} is negative. */
    public int getColor(Solver solver, int slot) { return slot < 0 ? 0 : entries.get(solver).colors[slot]; }

    public void setColor(Solver solver, int slot, int argb) { entries.get(solver).colors[slot] = argb == 0 ? 0 : argb | 0xFF000000; }

    public boolean isPrecise(Solver solver) { return entries.get(solver).precise; }

    public void setPrecise(Solver solver, boolean on) { entries.get(solver).precise = on; }

    public float getLineWidth(Solver solver) { return entries.get(solver).lineWidth; }

    public void setLineWidth(Solver solver, float width) { entries.get(solver).lineWidth = Math.max(0f, Math.min(8f, width)); }
}
