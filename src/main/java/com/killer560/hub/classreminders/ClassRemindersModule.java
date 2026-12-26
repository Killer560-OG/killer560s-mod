package com.killer560.hub.classreminders;

import com.killer560.hub.gui.tab.ClassRemindersTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Class Reminders. */
public final class ClassRemindersModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        ctx.path("classreminders", "dungeons/classreminders");
        ctx.card("Dungeons", ClassRemindersTab::new);
        for (String typed : new String[]{"ult reminder", "ultimate reminder", "wish reminder", "castle of stone", "healer reminder", "tank reminder"}) {
            ctx.searchAlias(typed, "class reminders");
        }
        ClassReminders.register();
    }
}
