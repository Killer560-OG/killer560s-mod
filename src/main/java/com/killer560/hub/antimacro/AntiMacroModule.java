package com.killer560.hub.antimacro;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.gui.tab.AntiMacroTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.RemoveFor20;

/** Anti Macro Check's registration point: its check, config reload, menu card and texts. */
public final class AntiMacroModule implements ModModule {

    /** Remove for 2.0, and cheat only once it returns. */
    public static final boolean AVAILABLE = RemoveFor20.ACTIVE && BuildVariant.CHEAT_FEATURES_ENABLED;

    @Override
    public void register(ModuleContext ctx) {
        if (!AVAILABLE) {
            return;
        }
        AntiMacroCheck.register();
        ctx.config(AntiMacroConfig::load);
        ctx.searchAlias("macro check", "anti macro check");
        ctx.searchAlias("staff check", "anti macro check");
        ctx.card("Misc", AntiMacroTab::new);
        ctx.blurb("AntiMacroTab", "Warns of a macro check.");
        ctx.tooltip("anti macro check", "While any mod automation runs, warns in chat with the alarm sound when the server moves or turns you, switches your hotbar slot or a private message arrives. It only warns: nothing is stopped.");
        ctx.tooltip("server teleport", "Warns when the server moves you a block or more outside your own teleports (etherwarp and the like) and the seconds after a world change.");
        ctx.tooltip("server camera turn", "Warns when the server turns your camera 10 degrees or more, under the same conditions as Server Teleport.");
        ctx.tooltip("server hotbar switch", "Warns when the server changes the slot you are holding.");
        ctx.tooltip("private message", "Warns when a private message (From name: text) arrives.");
    }
}
