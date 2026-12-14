package com.killer560.hub.gui.tab;

import com.killer560.hub.commandkeybinds.CommandKeybindsConfig;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.network.chat.Component;

/** A tab whose rows each bind a key or mouse button ({@link CommandKeybindsTab}, {@link CustomCommandsTab}). */
abstract class KeyRowsTab extends BaseTab implements KeyCaptureTab {

    static final int GAP = 6;
    static final int TOGGLE_W = 40;
    static final int DELETE_W = 50;

    /** The row whose key is being captured, else null. */
    Object capturing = null;

    KeyRowsTab(String name) {
        super(name);
    }

    /** Stores the captured code (-1 clears) on {@code row} and saves. */
    abstract void applyCapture(Object row, int code);

    @Override
    public boolean isListeningForKey() {
        return capturing != null;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = null;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        captured(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
    }

    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    /** Mouse half of the capture. */
    @Override
    public void onMouseCaptured(int button) {
        captured(CommandKeybindsConfig.codeForMouseButton(button));
    }

    private void captured(int code) {
        if (capturing != null) {
            Object row = capturing;
            capturing = null;
            applyCapture(row, code);
        }
    }

    /** Key width shared by both tabs' rows, so the key column lines up down a tab. */
    static int keyWidth(int contentWidth) {
        return Math.max(60, Math.min(90, contentWidth / 5));
    }

    static Component toggleText(boolean on) {
        return Component.literal(on ? "§aON" : "§cOFF");
    }

    Component keyText(Object row, int code) {
        return capturing == row ? Component.literal("Press any key...") : Component.literal("Key: " + KeyUtil.bindDisplayName(code));
    }
}
