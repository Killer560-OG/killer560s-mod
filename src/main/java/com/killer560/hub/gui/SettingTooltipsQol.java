package com.killer560.hub.gui;

import java.util.Map;

/** Setting descriptions for Calculator, Wiki Lookup, Chat Mention Alert, Reminders and Item Pickup Log (qol-port-1126).
 *  Scoped "tab name/label" except each switch. */
final class SettingTooltipsQol {

    private SettingTooltipsQol() {
    }

    static void register(Map<String, String> d) {
        d.put("item pickup log", "A HUD of what came into and went out of your inventory in the last few seconds (+5 Enchanted Coal, -1 Aspect of the End). Display only.");
        d.put("item pickup log/show removed items", "Also lists items that left your inventory, in red. Off, only what you gained.");
        d.put("item pickup log/count menu moves", "Also counts items moved while a menu or your inventory is open (taking from a chest). Off, only changes with no menu open count.");
        d.put("item pickup log/show for", "How long a line stays after its item last changed.");
        d.put("item pickup log/max lines", "The most lines the HUD shows at once, newest first.");
        d.put("item pickup log/pickup text color", "Color of the HUD's plain text.");
        d.put("item pickup log/clear pickup log", "Clears every line and looks at your inventory afresh.");
        d.put("wiki lookup", "With a menu or your inventory open, the Wiki Key over an item opens that item's wiki page in your browser.");
        d.put("wiki lookup/wiki key", "The key to press over an item (F4 by default). Click, then press a key; Escape clears it.");
        d.put("wiki lookup/wiki", "Independent: hypixelskyblock.minecraft.wiki. Official: wiki.hypixel.net. Left click goes forward, right click back.");
        d.put("wiki lookup/chat line", "A line in chat naming the page being opened.");
        d.put("chat mention alert", "A title and a sound when another player's chat line says your name (or one of your Extra Words) as a whole word. Your own lines and server lines never count. Display only.");
        d.put("chat mention alert/party chat", "Count mentions in party chat.");
        d.put("chat mention alert/guild chat", "Count mentions in guild and officer chat.");
        d.put("chat mention alert/co-op chat", "Count mentions in co-op chat.");
        d.put("chat mention alert/private messages", "Count mentions in private messages sent to you.");
        d.put("chat mention alert/all chat", "Count mentions in all chat.");
        d.put("chat mention alert/mention title", "Shows 'Mentioned by <player>' and the chat it was in as a title.");
        d.put("chat mention alert/mention sound", "Plays a ping.");
        d.put("chat mention alert/extra words", "Other words that count as a mention, comma separated (a nickname, your guild tag). Each 2 to 32 letters.");
        d.put("calculator", "/calc <expression> answers in chat, and an expression typed on a sign (Bazaar and Auction House amounts) shows its value above it. + - * / ^, brackets and k m b t.");
        d.put("calculator/calc command", "/calc <expression> answers in chat. Off, /calc goes to the server as typed.");
        d.put("calculator/sign preview", "While you edit a sign, a line like 2.5m*3 shows '= 7,500,000' above it. What you typed is sent as typed.");
        d.put("reminders", "/remind <time> <note> shows the note in chat, and as a title and with a ping when the time is up if those are on. Kept between sessions.");
        d.put("reminders/reminder title", "Shows the note as a title when it is due.");
        d.put("reminders/reminder sound", "Plays a ping when a reminder is due.");
    }
}
