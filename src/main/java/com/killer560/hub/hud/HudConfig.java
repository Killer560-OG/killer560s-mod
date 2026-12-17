package com.killer560.hub.hud;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.BoolFields;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Persisted positions for draggable HUD overlays, plus the keybind that opens the position editor. */
public final class HudConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-hud.json");

    private static HudConfig instance;

    private final Map<String, int[]> positions = new HashMap<>();
    private final Map<String, Float> scales = new HashMap<>();
    /** GLFW key code for opening the HUD editor, or -1 if unbound. */
    private int editKeyCode = -1;
    /** GLFW key code that opens the mod's menu, or -1 if unbound (default backslash). Kept beside the Edit HUD key. */
    private int openMenuKeyCode = com.killer560.hub.util.Keys.BACKSLASH;
    /** HUD editor "Show Unseen" toggle: make every element whose setting is ON draggable, not just those that drew within
     *  {@link HudSeen#GRACE_MS} of the editor opening. The key keeps its old {@code editorShowAll} name so existing
     *  configs load. Default off. */
    private boolean editorShowAll = false;
    /**
     * The global HUD scale on the Home tab (5% to 300% in 5% steps). Every element is drawn at its own scale TIMES this;
     * the per-element scale is stored separately. Lives in this file so a profile carries it with the positions.
     */
    public static final float MIN_GLOBAL_SCALE = 0.05f;
    public static final float MAX_GLOBAL_SCALE = 3.0f;
    /** A hand-edited file cannot make one element fill the screen. */
    private static final float MAX_ELEMENT_SCALE = 10.0f;
    private float globalScale = 1.0f;
    /** Auto Scale (monitor), ON by default: multiplies the HUD and the mod's screens by {@link AutoScale#current()}. The
     *  HUD Scale slider multiplies on top. Lives here so profiles carry it with the positions it affects. */
    private boolean autoScale = true;
    /** HUD editor snapping: the master switch and what a dragged or resized box snaps to; all on by default. See {@link HudSnap}. */
    private boolean editorSnap = true;
    private boolean snapElementEdges = true;
    private boolean snapElementCentres = true;
    private boolean snapScreenEdges = true;
    private boolean snapScreenCentre = true;
    private boolean snapEqualSpacing = true;

    /** Bumped by every load and every scale change, so a cached layout that depends on scales (the Health and Mana
     *  Bars Predefined layout) knows to recompute. */
    private static int version;

    private HudConfig() {
    }

    public static int version() {
        return version;
    }

    public static HudConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    /** The plain on/off settings: key, default, and how to read and write the field. */
    private static final BoolFields<HudConfig> BOOLS = new BoolFields<HudConfig>()
            .add("editorShowAll", false, c -> c.editorShowAll, (c, v) -> c.editorShowAll = v)
            .add("autoScale", true, c -> c.autoScale, (c, v) -> c.autoScale = v)
            .add("editorSnap", true, c -> c.editorSnap, (c, v) -> c.editorSnap = v)
            .add("snapElementEdges", true, c -> c.snapElementEdges, (c, v) -> c.snapElementEdges = v)
            .add("snapElementCentres", true, c -> c.snapElementCentres, (c, v) -> c.snapElementCentres = v)
            .add("snapScreenEdges", true, c -> c.snapScreenEdges, (c, v) -> c.snapScreenEdges = v)
            .add("snapScreenCentre", true, c -> c.snapScreenCentre, (c, v) -> c.snapScreenCentre = v)
            .add("snapEqualSpacing", true, c -> c.snapEqualSpacing, (c, v) -> c.snapEqualSpacing = v);

    public static void load() {
        version++;
        HudConfig cfg = new HudConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            try {
                cfg.editKeyCode = com.killer560.hub.util.KeyUtil.sanitize(ConfigJson.getInt(obj, "editKeyCode", -1));
                cfg.openMenuKeyCode = com.killer560.hub.util.KeyUtil.sanitize(ConfigJson.getInt(obj, "openMenuKeyCode",
                        cfg.openMenuKeyCode));
                BOOLS.load(cfg, obj);
                cfg.globalScale = clampGlobalScale(ConfigJson.getFloat(obj, "globalScale", 1.0f));
                JsonObject positions = ConfigJson.getObject(obj, "positions");
                if (positions != null) {
                    for (String id : positions.keySet()) {
                        // One bad element is skipped on its own instead of dropping every HUD position.
                        JsonObject pos = ConfigJson.getObject(positions, id);
                        if (pos == null) {
                            continue;
                        }
                        if (pos.has("x") && pos.has("y")) {
                            int x = ConfigJson.getInt(pos, "x", Integer.MIN_VALUE);
                            int y = ConfigJson.getInt(pos, "y", Integer.MIN_VALUE);
                            if (x != Integer.MIN_VALUE && y != Integer.MIN_VALUE) {
                                cfg.positions.put(id, new int[]{x, y});
                            }
                        }
                        float scale = ConfigJson.getFloat(pos, "scale", Float.NaN);
                        if (!Float.isNaN(scale) && scale > 0f) {
                            cfg.scales.put(id, Math.max(MIN_GLOBAL_SCALE, Math.min(MAX_ELEMENT_SCALE, scale)));
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("editKeyCode", editKeyCode);
        obj.addProperty("openMenuKeyCode", openMenuKeyCode);
        BOOLS.save(this, obj);
        obj.addProperty("globalScale", globalScale);
        JsonObject positions = new JsonObject();
        for (Map.Entry<String, int[]> entry : this.positions.entrySet()) {
            JsonObject pos = new JsonObject();
            pos.addProperty("x", entry.getValue()[0]);
            pos.addProperty("y", entry.getValue()[1]);
            Float scale = scales.get(entry.getKey());
            if (scale != null) {
                pos.addProperty("scale", scale);
            }
            positions.add(entry.getKey(), pos);
        }
        // An element resized in the editor but never dragged has a scale and no position: write it scale-only.
        for (Map.Entry<String, Float> entry : this.scales.entrySet()) {
            if (!this.positions.containsKey(entry.getKey())) {
                JsonObject pos = new JsonObject();
                pos.addProperty("scale", entry.getValue());
                positions.add(entry.getKey(), pos);
            }
        }
        obj.add("positions", positions);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public int[] getPosition(String id, int defaultX, int defaultY) {
        // getOrDefault evaluates its default eagerly (a fresh int[2] per call); look up first.
        int[] saved = positions.get(id);
        return saved != null ? saved : new int[]{defaultX, defaultY};
    }

    /** The position the player saved for this element, or null if it was never moved. The array is the stored one:
     *  read it, never write it. */
    public int[] savedPosition(String id) {
        return positions.get(id);
    }

    /** True once the player has moved this element themselves (a scale-only entry does not count). Used by
     *  {@link HudElementRegistry#resolvePosition} to clamp only defaults, never a deliberate placement. */
    public boolean hasPosition(String id) {
        return positions.containsKey(id);
    }

    public void setPosition(String id, int x, int y) {
        positions.put(id, new int[]{x, y});
    }

    /** Forgets a saved position: the element goes back to its default spot. */
    public void clearPosition(String id) {
        positions.remove(id);
    }

    public float getScale(String id, float defaultScale) {
        // Same trap as getPosition: getOrDefault boxes defaultScale before the call (Float.valueOf has no cache) on a per-element per-frame path.
        Float saved = scales.get(id);
        return saved != null ? saved : defaultScale;
    }

    public void setScale(String id, float scale) {
        scales.put(id, scale);
        version++;
    }

    public int getEditKeyCode() {
        return editKeyCode;
    }

    public void setEditKeyCode(int editKeyCode) {
        this.editKeyCode = editKeyCode;
    }

    public int getOpenMenuKeyCode() {
        return openMenuKeyCode;
    }

    public void setOpenMenuKeyCode(int openMenuKeyCode) {
        this.openMenuKeyCode = openMenuKeyCode;
    }

    public float getGlobalScale() {
        return globalScale;
    }

    public void setGlobalScale(float globalScale) {
        this.globalScale = clampGlobalScale(globalScale);
        version++;
    }

    /** The multiplier every HUD element is drawn at on top of its own scale: the HUD Scale slider times the Auto Scale
     *  factor (1.0 when off). {@link HudElementRegistry#resolveScale} and the HUD editor both read it. */
    public float getEffectiveGlobalScale() {
        return globalScale * AutoScale.current();
    }

    public boolean isAutoScale() {
        return autoScale;
    }

    public void setAutoScale(boolean autoScale) {
        this.autoScale = autoScale;
        version++;
    }

    /** Snaps to the slider's 5% steps and keeps it inside 5%..300%; NaN (a hand-edited file) means 100%. */
    public static float clampGlobalScale(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return 1.0f;
        }
        float stepped = Math.round(value * 20.0f) / 20.0f;
        return Math.max(MIN_GLOBAL_SCALE, Math.min(MAX_GLOBAL_SCALE, stepped));
    }

    public boolean isEditorShowAll() {
        return editorShowAll;
    }

    public void setEditorShowAll(boolean editorShowAll) {
        this.editorShowAll = editorShowAll;
    }

    public boolean isEditorSnap() {
        return editorSnap;
    }

    public void setEditorSnap(boolean v) {
        this.editorSnap = v;
    }

    public boolean isSnapElementEdges() {
        return snapElementEdges;
    }

    public void setSnapElementEdges(boolean v) {
        this.snapElementEdges = v;
    }

    public boolean isSnapElementCentres() {
        return snapElementCentres;
    }

    public void setSnapElementCentres(boolean v) {
        this.snapElementCentres = v;
    }

    public boolean isSnapScreenEdges() {
        return snapScreenEdges;
    }

    public void setSnapScreenEdges(boolean v) {
        this.snapScreenEdges = v;
    }

    public boolean isSnapScreenCentre() {
        return snapScreenCentre;
    }

    public void setSnapScreenCentre(boolean v) {
        this.snapScreenCentre = v;
    }

    public boolean isSnapEqualSpacing() {
        return snapEqualSpacing;
    }

    public void setSnapEqualSpacing(boolean v) {
        this.snapEqualSpacing = v;
    }
}
