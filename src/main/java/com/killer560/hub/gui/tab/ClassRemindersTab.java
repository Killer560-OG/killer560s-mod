package com.killer560.hub.gui.tab;

import com.killer560.hub.classreminders.ClassReminders;
import com.killer560.hub.classreminders.ClassReminders.Reminder;
import com.killer560.hub.classreminders.ClassReminders.Ult;

/** Class Reminders (Dungeons): the sound, then each class's reminders, see {@link ClassReminders}. */
public class ClassRemindersTab extends IslandFeatureTab {

    public ClassRemindersTab() {
        super("Class Reminders", ClassReminders.CFG, false, "When to use your ultimate.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Reminder Sound", "sound");
        Ult last = null;
        for (Reminder m : Reminder.values()) {
            if (m.ult != last) {
                last = m.ult;
                r.header(last.cls.displayName(), false);
            }
            r.toggle(m.label, m.key);
        }
    }
}
