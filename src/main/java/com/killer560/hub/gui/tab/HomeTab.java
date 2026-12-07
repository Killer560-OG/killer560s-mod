package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Landing category: the mod/HUD actions plus Discord Rich Presence, each its own collapsible section, in a fixed order (see buildTabs).
 *  The cheat build adds the Correction Alarm as the LAST section, below every legit one. */
public class HomeTab extends FolderTab {

    public HomeTab() {
        super("Home", buildTabs());
        // Mod & HUD is what you open Home FOR - it sits inline at the top instead of behind a dropdown.
        pinAllSections();
    }

    /** The feature set's Home cards, put at their positions between core's own (see buildTabs). */
    public static java.util.function.Consumer<Map<Integer, BaseTab>> extraCards = cards -> { };

    private static List<BaseTab> buildTabs() {
        // Home's cards are in THIS order, not alphabetical (MenuCategories.cheatLast never touches Home), by position:
        // Mod & HUD 0, Click Sounds 10, Descriptions 20, Discord Rich Presence 30, Auto Update 40, Menu Theme 50 (Home shows
        // it as its own row, not a card), Ban Reports 60, Crash Reports 70, Discord Link 80, Share To Website 90, and in a
        // cheat build Correction Alarm 100 and Streamer Mode 110. Testkit 519 holds the order.
        Map<Integer, BaseTab> cards = new TreeMap<>();
        cards.put(0, new HomeMainTab());
        cards.put(20, new DescriptionsTab());
        // Auto Report Bans: a very noticeable switch, so it sits on Home rather than deep in Misc.
        cards.put(60, new BanReportTab());
        cards.put(70, new CrashReportTab());
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            cards.put(100, new CorrectionAlarmTab());
        }
        // Only a jar built from a pick of modules says what it holds.
        if (!com.killer560.hub.modules.Modules.full()) {
            cards.put(120, new ModulesTab());
        }
        extraCards.accept(cards);
        return new ArrayList<>(cards.values());
    }
}
