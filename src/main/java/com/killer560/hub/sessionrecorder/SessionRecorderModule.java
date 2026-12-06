package com.killer560.hub.sessionrecorder;

import com.killer560.hub.gui.tab.SessionRecorderTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Session Recorder's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class SessionRecorderModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        // Session Recorder: records feature log lines to a file while switched on; never acts on the game.
        SessionRecorder.register();
        ctx.config(SessionRecorderConfig::load);
        ctx.card("Misc", SessionRecorderTab::new);
        ctx.blurb("SessionRecorderTab", "Logs what features do.");
        ctx.tooltip("session recorder", "Records what the dungeon features do to one file per session in config/killer560/diagnostics, for analysis; it never clicks or moves anything (off by default).");
        ctx.tooltip("open diagnostics folder", "Opens the folder the session files are saved in.");
    }
}
