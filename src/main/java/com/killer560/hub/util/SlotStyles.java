package com.killer560.hub.util;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.nio.file.Path;
import java.util.EnumMap;

/**
 * Whether a menu slot highlight is drawn as an outline, a fill or both, one choice per {@link SlotHighlights.Layer}
 * (a card with several layers shares its first one's). Defaults are the look each highlight had before it had a choice.
 * A site wraps the piece it already draws in {@link #fills} / {@link #outlines} and adds the other with {@link #wash} /
 * {@link #ring}.
 */
public final class SlotStyles {

    private static final Path FILE = ModPaths.config("killer560smod-slotstyles.json");
    private static final EnumMap<SlotHighlights.Layer, BoxStyle> STYLES = new EnumMap<>(SlotHighlights.Layer.class);
    private static boolean loaded;

    private SlotStyles() {
    }

    /** The layer whose setting {@code l} follows. */
    public static SlotHighlights.Layer root(SlotHighlights.Layer l) {
        return switch (l) {
            case CHOCOLATE_STRAY, CHOCOLATE_TIME_TOWER -> SlotHighlights.Layer.CHOCOLATE_BEST;
            case CROESUS_RUN -> SlotHighlights.Layer.CROESUS_CHEST;
            default -> l;
        };
    }

    public static BoxStyle def(SlotHighlights.Layer l) {
        return switch (root(l)) {
            case AUTO_RECLAIM, INVENTORY_SEARCH, SALVAGE, PARTY_FINDER -> BoxStyle.FILL;
            case CHOCOLATE_BEST, EXPERIMENT, REFORGE, SLOT_BINDS, TERMINAL -> BoxStyle.OUTLINE;
            default -> BoxStyle.FILL_OUTLINE;
        };
    }

    public static BoxStyle of(SlotHighlights.Layer l) {
        if (!loaded) load();
        return STYLES.getOrDefault(root(l), def(l));
    }

    public static void set(SlotHighlights.Layer l, BoxStyle s) {
        STYLES.put(root(l), s);
    }

    public static boolean fills(SlotHighlights.Layer l) { return of(l).fill(); }

    public static boolean outlines(SlotHighlights.Layer l) { return of(l).outline(); }

    /** A pulsing fill over the 16x16 slot at {@code x, y}, for a highlight whose own look is an outline. */
    public static void wash(GuiGraphicsExtractor g, int x, int y, int argb) {
        g.fill(x, y, x + 16, y + 16, HighlightPulse.fill(argb));
    }

    /** A 1 px ring around the slot, for a highlight whose own look is a fill. */
    public static void ring(GuiGraphicsExtractor g, int x, int y, int argb) {
        g.outline(x - 1, y - 1, 18, 18, HighlightPulse.edge(argb));
    }

    public static void load() {
        loaded = true;
        STYLES.clear();
        JsonObject obj = ConfigJson.read(FILE);
        if (obj == null) return;
        for (SlotHighlights.Layer l : SlotHighlights.Layer.values()) {
            BoxStyle s = ConfigJson.getEnum(obj, l.name(), BoxStyle.class, def(l));
            if (s != def(l)) STYLES.put(l, s);
        }
    }

    public static void save() {
        JsonObject obj = new JsonObject();
        STYLES.forEach((l, s) -> {
            if (s != def(l)) obj.addProperty(l.name(), s.name());
        });
        ConfigJson.write(FILE, obj);
    }
}
