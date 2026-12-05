package com.killer560.hub.hud;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The visual-order text of the mod's own HUD strings, kept between frames.
 *
 * <p>{@code GuiGraphicsExtractor.text(Font, String, ...)} runs ICU's {@code Bidi} over the string and splits it into
 * styled runs every call; a {@code Component} keeps its visual order but a {@code String} does not, and nearly every
 * HUD line here is a String.
 *
 * <p>While {@link #begin()}..{@link #end()} is open (the mod's own HUD layers and menu, render thread only),
 * {@code hud/mixin/HudTextVisualOrderMixin} draws such a string with the sequence kept here. The value is what vanilla
 * computes from the same {@link Language}, and the cache is dropped when the language object changes. Outside the
 * scope nothing changes.
 */
public final class HudTextCache {

    /** Room for the HUD's lines plus the mod menu's (a few hundred strings); too small an LRU misses every string every frame. */
    private static final int MAX = 2048;

    private static final Map<String, FormattedCharSequence> CACHE = new LinkedHashMap<>(MAX * 2, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, FormattedCharSequence> eldest) {
            return size() > MAX;
        }
    };

    private static Language cachedFor;
    private static int depth;

    private HudTextCache() {
    }

    /** Opens the scope (render thread). Always pair with {@link #end()} in a finally. */
    public static void begin() {
        depth++;
    }

    public static void end() {
        if (depth > 0) {
            depth--;
        }
    }

    public static boolean active() {
        return depth > 0;
    }

    /** {@code Language.getInstance().getVisualOrder(FormattedText.of(text))}, from the cache when it has it. */
    public static FormattedCharSequence visualOrder(String text) {
        Language language = Language.getInstance();
        if (language != cachedFor) {
            CACHE.clear();
            cachedFor = language;
        }
        FormattedCharSequence seq = CACHE.get(text);
        if (seq == null) {
            if (!language.isDefaultRightToLeft() && leftToRightOnly(text)) {
                // Formatting codes are applied as vanilla's reorder applies them (iterateFormatted from Style.EMPTY);
                // FormattedCharSequence.forward would draw "§6" literally.
                seq = Replay.of(text);
            } else {
                seq = language.getVisualOrder(FormattedText.of(text));
            }
            CACHE.put(text, seq);
        }
        return seq;
    }

    /**
     * {@code iterateFormatted(text, Style.EMPTY, sink)} run once and replayed: the same (index, style, code point)
     * triples in order with the same early stop. Re-iterating every frame re-parses every formatting code (vanilla's
     * {@code ChatFormatting.getByCode} clones {@code values()}). Styles are immutable, so sharing them is safe.
     */
    private static final class Replay implements FormattedCharSequence {
        private final int[] index;
        private final int[] codePoint;
        private final net.minecraft.network.chat.Style[] style;

        private Replay(int[] index, int[] codePoint, net.minecraft.network.chat.Style[] style) {
            this.index = index;
            this.codePoint = codePoint;
            this.style = style;
        }

        static Replay of(String text) {
            int n = text.length();
            int[] idx = new int[n];
            int[] cps = new int[n];
            net.minecraft.network.chat.Style[] st = new net.minecraft.network.chat.Style[n];
            int[] count = {0};
            net.minecraft.util.StringDecomposer.iterateFormatted(text, net.minecraft.network.chat.Style.EMPTY,
                    (i, style, cp) -> {
                        int c = count[0]++;
                        idx[c] = i;
                        st[c] = style;
                        cps[c] = cp;
                        return true;
                    });
            int c = count[0];
            return new Replay(java.util.Arrays.copyOf(idx, c), java.util.Arrays.copyOf(cps, c), java.util.Arrays.copyOf(st, c));
        }

        @Override
        public boolean accept(net.minecraft.util.FormattedCharSink sink) {
            for (int i = 0; i < index.length; i++) {
                if (!sink.accept(index[i], style[i], codePoint[i])) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * Whether {@code text} has nothing the Bidi pass could reorder: every char below U+0590 (the first right-to-left
     * script) and no dangling formatting code at the end. For such a string under a left-to-right language the reorder
     * yields exactly {@code iterateFormatted(text, Style.EMPTY, sink)}, so the ICU {@code Bidi} is skipped, which is most
     * of the cost of a miss for lines whose numbers change every tick.
     */
    static boolean leftToRightOnly(String text) {
        int n = text.length();
        if (n > 0 && text.charAt(n - 1) == 0x00A7) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            if (text.charAt(i) >= 0x0590) {
                return false;
            }
        }
        return true;
    }
}
