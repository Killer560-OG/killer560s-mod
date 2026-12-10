package com.killer560.hub.gui.tab;

import java.util.List;

/** Folder tab grouping every chat-affecting feature; Translate is first so "/language" (which opens this tab) lands on it. */
public class ChatTab extends FolderTab {

    public ChatTab() {
        super("Chat", List.of(
                new TranslateTab(),
                new SpotifyTab(),
                new ModChatTab(),
                // Chat Keybinds is also Command Shortcuts.
                new CommandKeybindsTab(),
                new CommandPrefixesTab()
        ));
    }
}
