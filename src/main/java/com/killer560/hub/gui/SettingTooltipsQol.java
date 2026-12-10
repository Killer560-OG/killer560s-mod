package com.killer560.hub.gui;

import java.util.Map;

/** Setting descriptions for Calculator, Wiki Lookup, Chat Mention Alert, Reminders and Item Pickup Log (qol-port-1126).
 *  Scoped "tab name/label" except each switch. */
final class SettingTooltipsQol {

    private SettingTooltipsQol() {
    }

    static void register(Map<String, String> d) {
        d.put("wiki lookup", "With a menu or your inventory open, the Wiki Key over an item opens that item's wiki page in your browser.");
        d.put("wiki lookup/wiki key", "The key to press over an item (F4 by default). Click, then press a key; Escape clears it.");
        d.put("wiki lookup/wiki", "Independent: hypixelskyblock.minecraft.wiki. Official: wiki.hypixel.net. Left click goes forward, right click back.");
        d.put("wiki lookup/chat line", "A line in chat naming the page being opened.");
    }
}
