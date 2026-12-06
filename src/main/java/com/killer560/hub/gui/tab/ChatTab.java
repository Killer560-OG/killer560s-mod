package com.killer560.hub.gui.tab;

import java.util.List;

/** Folder tab grouping every chat-affecting feature; Translate is first so "/language" (which opens this tab) lands on it. */
public class ChatTab extends FolderTab {

    public ChatTab() {
        super("Chat", List.of(
                new TranslateTab(),
                new AutoCorrectTab(),
                new ChatEmotesTab(),
                new CopyChatTab(),
                new ImagePreviewTab(),
                new AutoMeowTab(),
                new CringeTab(),
                new SpotifyTab(),
                // Hide Chat Messages and Chat Tidy (stack repeated lines, hide damage spam) under one master switch.
                new ChatHiderTab(),
                new ModChatTab(),
                new PartyCommandsTab(),
                // Chat Keybinds is also Command Shortcuts.
                new CommandKeybindsTab(),
                new CommandPrefixesTab(),
                new MentionAlertTab()
        ));
    }
}
