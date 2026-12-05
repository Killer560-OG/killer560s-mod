package com.killer560.hub.gui;

import com.killer560.hub.gui.tab.BaseTab;

import java.util.HashMap;
import java.util.Map;

/**
 * The one-line description on each feature card.
 * ... Keyed by the tab class's simple name. Each must word-wrap into the card
 * at its narrowest ({@link FeatureCards#CARD_MIN_W}) without a cut: about 40 characters when the card's name takes one
 * line, 28 when it takes two. The long text is the hover tooltip ({@link FeatureCards#longDescription}). The testkit's
 * 1060 measures every card.
 */
final class CardBlurbs {

    private CardBlurbs() {
    }

    private static final Map<String, String> BY_TAB = new HashMap<>();

    static {
        CardBlurbsData.register(BY_TAB);
    }

    static String get(BaseTab tab) {
        String name = tab.getClass().getSimpleName();
        String v = BY_TAB.get(name);
        return v != null ? v : com.killer560.hub.modules.Modules.blurb(name);
    }

    /** Every tab id with a blurb (read by the testkit). */
    static Map<String, String> all() {
        Map<String, String> out = new HashMap<>(BY_TAB);
        out.putAll(com.killer560.hub.modules.Modules.blurbs());
        return java.util.Collections.unmodifiableMap(out);
    }
}
