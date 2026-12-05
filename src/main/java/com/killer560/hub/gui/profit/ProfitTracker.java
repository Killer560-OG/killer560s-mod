package com.killer560.hub.gui.profit;

import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Every profit tracker the mod has, in one place: what {@code /profit} lists, what it completes and what the hub
 * draws a card for. The feature behind each one supplies its screen and summary line through {@link #source}; a
 * tracker with no source is not shown.
 *
 * <p>The first word of {@link #words} is the name the hub card shows as its command; the rest are aliases
 * ({@code /profit dungeon} and {@code /profit croesus} open the same screen). Matching ignores case.
 */
public enum ProfitTracker {

    CROESUS("Dungeon Profit", "Croesus dungeon chests", List.of("croesus", "dungeon")),
    /** Coins per hour per floor from the run history and the Croesus claims. */
    FLOORS("Best Floor To Farm", "Coins per hour for each floor", List.of("floors", "bestfloor")),
    EXPERIMENTS("Experimentation Table", "Superpairs, Chronomatron, Ultrasequencer", List.of("etable", "experiments")),
    /** How Lucky Are You: drops against the odds; also {@code /luck}. */
    LUCK("How Lucky Are You", "Drops against the odds: chests, slayers, dyes", List.of("luck", "rng")),
    /** Cheat build only: javac folds each choice, so a legit jar's copy has an empty name and no words. */
    BAZAAR_FLIP(com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? "Bazaar Flipper" : "",
            com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? "Bazaar instant buys sold to the NPC" : "",
            com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED ? List.of("bazaarflip", "bzflip") : List.of("")),
    MINING("Mining Profit", "Items gained per hour", List.of("mining")),
    NUCLEUS("Nucleus Runs", "Crystal Nucleus run loot", List.of("nucleus"));

    /** One line under a card's name: the text, and the color it is drawn in. */
    public record Summary(String text, int color) {
    }

    public final String label;
    public final String blurb;
    public final List<String> words;
    private Function<Screen, Screen> opener;
    private Supplier<Summary> summary;
    /** Run once before the first question: registers every tracker's source without loading them at boot. */
    public static Runnable installer;

    ProfitTracker(String label, String blurb, List<String> words) {
        this.label = label;
        this.blurb = blurb;
        this.words = words;
    }

    /** The screen and the summary line of {@code tracker}, from the feature that owns its records. */
    public static void source(ProfitTracker tracker, Function<Screen, Screen> opener, Supplier<Summary> summary) {
        tracker.opener = opener;
        tracker.summary = summary;
    }

    private static void ready() {
        Runnable install = installer;
        if (install != null) {
            installer = null;
            install.run();
        }
    }

    /** The name shown on the card and in "/profit &lt;name&gt;". */
    public String command() {
        return words.get(0);
    }

    /** This tracker's screen; {@code parent} is where Back / Escape returns to (the hub, or null for the game). */
    public Screen open(Screen parent) {
        ready();
        return opener == null ? parent : opener.apply(parent);
    }

    public Summary summary() {
        ready();
        try {
            return summary.get();
        } catch (RuntimeException e) {
            return new Summary("unavailable", ProfitPanels.DIM);
        }
    }

    /** The trackers this jar shows: every one with a source, minus the Bazaar Flipper's in a legit jar. */
    public static List<ProfitTracker> available() {
        ready();
        List<ProfitTracker> out = new ArrayList<>();
        for (ProfitTracker t : values()) {
            if (t.opener != null && (t != BAZAAR_FLIP || com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED)) {
                out.add(t);
            }
        }
        return out;
    }

    /** The tracker a typed word names, or null. */
    public static ProfitTracker byWord(String word) {
        if (word == null) {
            return null;
        }
        String w = word.toLowerCase(Locale.ROOT);
        for (ProfitTracker t : available()) {
            if (t.words.contains(w)) {
                return t;
            }
        }
        return null;
    }

    /** Every accepted word, in display order: what tab completion offers and what an unknown name is told. */
    public static List<String> allWords() {
        List<String> out = new ArrayList<>();
        for (ProfitTracker t : available()) {
            out.addAll(t.words);
        }
        return out;
    }
}
