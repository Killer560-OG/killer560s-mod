package com.killer560.hub.proxy.gui;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.util.Keys;
import com.killer560.hub.compat.McInput;
import net.minecraft.client.input.KeyEvent;
import com.killer560.hub.accounts.gui.AccountWindowScreen;
import com.killer560.hub.gui.HostPortBoxes;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.proxy.config.ProxyType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** The SOCKS proxy form behind both the universal proxy and the per-account one. */
public abstract class ProxyFormScreen extends AccountWindowScreen {

    private static final int PORT_WIDTH = 56;
    /** A label, its box and the gap to the next label. */
    private static final int ROW = LABEL_H + CONTROL_H + GAP;

    private HostPortBoxes address;
    private ThemedEditBox usernameField;
    private ThemedEditBox passwordField;
    private ProxyType selectedType;
    private String[] notes;
    private int notesY;

    protected ProxyFormScreen(Screen parent, String title) {
        super(title, parent, 0, 0);
    }

    /** The saved values the form opens with. */
    public record Saved(ProxyType type, String host, int port, String username, String password) {
    }

    protected abstract Saved saved();

    /** {@code address} is "host:port", or "" for none. */
    protected abstract void save(ProxyType type, String address, String username, String password);

    /** The label of the destructive button, and what it does. */
    protected abstract String removeLabel();

    protected abstract void remove();

    /** Muted lines under the boxes. */
    protected abstract String[] notes();

    /** The color of note line {@code i}. */
    protected int noteColor(int i) {
        return MenuStyle.DIM;
    }

    @Override
    protected void fit() {
        if (address == null) {
            Saved saved = saved();
            selectedType = saved.type();
            boolean hasHost = !saved.host().isBlank();
            typed.put("IP address", hasHost ? saved.host() : "");
            typed.put("Port", hasHost ? Integer.toString(saved.port()) : "");
            typed.put("Username", saved.username());
            typed.put("Password", saved.password());
        } else {
            typed.put("IP address", address.host.getValue());
            typed.put("Port", address.port.getValue());
        }
        notes = notes();
        maxW = 260;
        for (String n : notes) {
            maxW = Math.max(maxW, font.width(n) + 2 * PAD);
        }
        maxH = CONTENT_Y + 4 * ROW + LABEL_H * notes.length + GAP + CONTROL_H + PAD;
    }

    @Override
    protected void build() {
        int y = top;
        label("Type", left, y);
        choice(left, y + LABEL_H, (inner - 2) / 2, selectedType == ProxyType.SOCKS4 ? 0 : 1, i -> {
            selectedType = i == 0 ? ProxyType.SOCKS4 : ProxyType.SOCKS5;
            rebuildWidgets();
            applyWhenWhole();
        }, "Socks4", "Socks5");
        y += ROW;

        label("IP address", left, y);
        label("Port", right - PORT_WIDTH, y);
        address = new HostPortBoxes(font, left, y + LABEL_H, inner, CONTROL_H, PORT_WIDTH, typed.get("IP address"),
                typed.get("Port"), this::addRenderableWidget);
        address.host.hint("Host or IP");
        address.port.hint("1080");
        address.appliesOnFinish(this::applyWhenWhole);
        y += ROW;

        usernameField = box("Username", "Optional", 256, left, y, inner);
        usernameField.appliesOnFinish(this::applyWhenWhole);
        y += ROW;
        passwordField = box("Password", "Optional", 256, left, y, inner);
        passwordField.appliesOnFinish(this::applyWhenWhole);
        // Masked: the saved SOCKS password must not be re-rendered in cleartext every time the screen opens.
        passwordField.addFormatter((text, offset) -> FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        notesY = y + ROW;

        danger(removeLabel(), null, right - 72, footer(CONTROL_H), 72, this::clearAndRemove);
    }

    /** Saves once both address parts are typed: moving from the host box to the port box is not an error. */
    private void applyWhenWhole() {
        if (address.host().isBlank() || address.port().isBlank()) {
            return;
        }
        if (address.badPort()) {
            address.host.rejected();
            address.port.rejected();
            complain("Port must be 1-65535");
            return;
        }
        save(selectedType, address.address(), usernameField.getValue(), passwordField.getValue());
    }

    /** Leaving a box keeps the page open for the next one; Enter is the player saying he is done. */
    @Override
    public boolean keyPressed(KeyEvent event) {
        boolean inBox = getFocused() instanceof CommitEditBox;
        boolean handled = super.keyPressed(event);
        int key = McInput.key(event);
        if (inBox && (key == Keys.ENTER || key == Keys.KP_ENTER) && !address.host().isBlank() && !address.port().isBlank()
                && !address.badPort()) {
            onClose();
        }
        return handled;
    }

    private void clearAndRemove() {
        address.clear();
        usernameField.setValue("");
        passwordField.setValue("");
        remove();
        rebuildWidgets();
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (status != null && !address.badPort()) {
            complain(null);
        }
        for (int i = 0; i < notes.length; i++) {
            ScreenChrome.text(g, notes[i], left, notesY + LABEL_H * i, noteColor(i));
        }
    }
}
