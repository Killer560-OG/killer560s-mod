package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;

/** Landing category: the mod/HUD actions plus Discord Rich Presence, each its own collapsible section, in a fixed order (see buildTabs).
 *  The cheat build adds the Correction Alarm as the LAST section, below every legit one. */
public class HomeTab extends FolderTab {

    public HomeTab() {
        super("Home", buildTabs());
        // Mod & HUD is what you open Home FOR - it sits inline at the top instead of behind a dropdown.
        pinAllSections();
    }

    private static List<BaseTab> buildTabs() {
        // Home's cards are in THIS order, not alphabetical (MenuCategories.cheatLast never touches Home): Mod & HUD, Click Sounds,
        // Descriptions, Discord Rich Presence, Auto Update. Menu Theme is built too but Home shows it as its own row, not a card.
        // Testkit 519 holds the order. Sound Effects is in Misc (see GeneralTab).
        List<BaseTab> tabs = new ArrayList<>(List.of(
                new HomeMainTab(),
                new ClickSoundsTab(),
                new DescriptionsTab(),
                new DiscordRpcTab(),
                new AutoUpdateTab(),
                new MenuThemeTab(),
                // Auto Report Bans: after the ordered cards, in both builds; a very noticeable switch, so it sits on Home rather than deep in Misc.
                new BanReportTab(),
                // Auto Crash Reports: next to Ban Reports, both builds, OFF by default.
                new CrashReportTab(),
                // Discord Link: link your Discord with a one-time code; named on crash reports.
                new DiscordLinkTab(),
                // Share To Website: ON by default, both builds, after Discord Link.
                new ShareToWebsiteTab()
        ));
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            tabs.add(new CorrectionAlarmTab());
            tabs.add(new StreamerModeTab());
        }
        return tabs;
    }
}
