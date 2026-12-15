package com.killer560.hub.util;

import net.minecraft.world.inventory.Slot;

import java.util.Arrays;

/**
 * One highlight per container slot. Every slot fill or outline asks {@link #claim} first and draws only when no
 * higher layer wants that slot this frame or the last one: the overlays draw in different passes (behind the item,
 * over it), so the previous frame's claims cover a higher layer that draws later in the frame. Icons and text that do
 * not blend (the Item Protect star, labels, glyphs) do not claim.
 */
public final class SlotHighlights {

    /** Highest first: click now, warnings, best-choice pointers, searches, information, cosmetic. */
    public enum Layer {
        TERMINAL, EXPERIMENT, FOSSIL, CHOCOLATE_STRAY,
        BAZAAR_ORDER,
        RNG_BEST, CHOCOLATE_BEST, CHOCOLATE_TIME_TOWER, REFORGE, CROESUS_CHEST, SALVAGE,
        STORAGE_SEARCH, ROW_HOVER, INVENTORY_SEARCH, AUTO_RECLAIM,
        CROESUS_RUN, PARTY_FINDER, LOADOUT, COMMISSION, COMPACTOR, SLOT_BINDS,
        RARITY
    }

    private static final Layer[] LAYERS = Layer.values();
    private static final int SLOTS = 256;
    private static final byte NONE = Byte.MAX_VALUE;
    private static byte[] cur = new byte[SLOTS];
    private static byte[] prev = new byte[SLOTS];
    private static Object screen;

    static {
        Arrays.fill(cur, NONE);
        Arrays.fill(prev, NONE);
    }

    private SlotHighlights() {
    }

    /** From the container screen's render HEAD: the last frame's claims become {@code prev}; a new screen starts clean. */
    public static void beginFrame(Object s) {
        byte[] t = prev;
        prev = cur;
        cur = t;
        Arrays.fill(cur, NONE);
        if (s != screen) {
            screen = s;
            Arrays.fill(prev, NONE);
        }
    }

    /** Records {@code layer}'s wish for menu slot {@code index}; true when it is the highest this frame and the last. */
    public static boolean claim(Layer layer, int index) {
        if (index < 0 || index >= SLOTS) {
            return true;
        }
        byte o = (byte) layer.ordinal();
        if (o < cur[index]) {
            cur[index] = o;
        }
        return o == cur[index] && o <= prev[index];
    }

    public static boolean claim(Layer layer, Slot slot) {
        return claim(layer, slot.index);
    }

    private static final int[] DREW = new int[LAYERS.length];

    /** Passes {@code argb} through and keeps it as the color {@code layer} last drew, for the testkit. */
    public static int drew(Layer layer, int argb) {
        DREW[layer.ordinal()] = argb;
        return argb;
    }

    public static int drewForTest(Layer layer) {
        return DREW[layer.ordinal()];
    }

    /** The highest layer that wanted slot {@code index} in the last frame, or null (testkit, between frames). */
    public static Layer topForTest(int index) {
        return index < 0 || index >= SLOTS || cur[index] == NONE ? null : LAYERS[cur[index]];
    }
}
