package com.killer560.hub.voicetotext;

import com.killer560.hub.gui.tab.VoiceToTextTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

public final class VoiceToTextModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("voice", "social/voicetotext");
        ctx.menuFile();
        ctx.card("Chat", VoiceToTextTab::new);
        ctx.config(VoiceToTextConfig::load);
        VoiceToTextFeature.register();
    }
}
