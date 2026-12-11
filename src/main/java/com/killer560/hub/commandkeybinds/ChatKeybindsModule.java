package com.killer560.hub.commandkeybinds;

import com.killer560.hub.commandshortcuts.CommandShortcutsFeature;
import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.tab.CommandKeybindsTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import java.util.Map;

/** Chat Keybinds and Command Shortcuts. */
public final class ChatKeybindsModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.card("Chat", CommandKeybindsTab::new);
        ctx.config(com.killer560.hub.commandshortcuts.CommandShortcutsConfig::load);
        ctx.config(com.killer560.hub.commandkeybinds.CommandKeybindsConfig::load);
        CommandKeybindsFeature.register();
        com.killer560.hub.commandshortcuts.CommandShortcutsFeature.register();
        groupTooltips(ctx);
    }

    /** Each shortcut group's hover: what it adds, then what every command of it sends. */
    private static void groupTooltips(ModuleContext ctx) {
        Map<String, String> base = Map.ofEntries(
                Map.entry("chat keybinds/f0", "Adds /f0 to queue the Catacombs entrance."),
                Map.entry("chat keybinds/f1 & m1", "Adds /f1 and /m1 to queue Catacombs floor 1 and Master Mode floor 1."),
                Map.entry("chat keybinds/f2 & m2", "Adds /f2 and /m2 to queue Catacombs floor 2 and Master Mode floor 2."),
                Map.entry("chat keybinds/f3 & m3", "Adds /f3 and /m3 to queue Catacombs floor 3 and Master Mode floor 3."),
                Map.entry("chat keybinds/f4 & m4", "Adds /f4 and /m4 to queue Catacombs floor 4 and Master Mode floor 4."),
                Map.entry("chat keybinds/f5 & m5", "Adds /f5 and /m5 to queue Catacombs floor 5 and Master Mode floor 5."),
                Map.entry("chat keybinds/f6 & m6", "Adds /f6 and /m6 to queue Catacombs floor 6 and Master Mode floor 6."),
                Map.entry("chat keybinds/f7 & m7", "Adds /f7 and /m7 to queue Catacombs floor 7 and Master Mode floor 7."),
                Map.entry("chat keybinds/basic", "Adds a shortcut that queues the Basic Kuudra tier."),
                Map.entry("chat keybinds/hot", "Adds a shortcut that queues the Hot Kuudra tier."),
                Map.entry("chat keybinds/burning", "Adds a shortcut that queues the Burning Kuudra tier."),
                Map.entry("chat keybinds/fiery", "Adds a shortcut that queues the Fiery Kuudra tier."),
                Map.entry("chat keybinds/infernal", "Adds a shortcut that queues the Infernal Kuudra tier."));
        for (CommandShortcutsFeature.Group g : CommandShortcutsFeature.Group.values()) {
            String k = "chat keybinds/" + SettingTooltips.key(g.label);
            StringBuilder text = new StringBuilder(base.get(k));
            for (CommandShortcutsFeature.Shortcut m : g.members()) {
                text.append(" /").append(m.literal).append(" sends ").append(m.expandsTo()).append(".");
            }
            ctx.tooltip(k, text.toString());
        }
    }
}
