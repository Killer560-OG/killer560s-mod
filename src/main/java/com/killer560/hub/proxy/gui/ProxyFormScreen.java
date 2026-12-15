package com.killer560.hub.proxy.gui;

import com.killer560.hub.accounts.gui.AccountScreenBackground;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.HostPortBoxes;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.proxy.config.ProxyType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** The SOCKS proxy form behind both the universal proxy and the per-account one. */
public abstract class ProxyFormScreen extends Screen implements MenuThemedScreen {

    /** This screen's own Theme setting (Theme Default follows the menu). */
    public static final String THEME_ID = "accounts";

    private static final int MIN_FIELD_WIDTH = 240;
    private static final int FIELD_HEIGHT = 20;
    private static final int PORT_WIDTH = 56;
    private static final int BUTTON_GAP = 6;
    /** A label (11) above its box (20), then 3 to the next label. */
    private static final int ROW = 34;

    private final Screen parent;

    private HostPortBoxes address;
    private ThemedEditBox usernameField;
    private ThemedEditBox passwordField;
    private SettingsButtonWidget socks4Button;
    private SettingsButtonWidget socks5Button;
    private ProxyType selectedType = ProxyType.SOCKS5;
    private boolean badPort;
    /** The one width every row shares: the widest note when that is wider. */
    private int fieldWidth;
    private String[] notes;
    private int notesY;
    private int panelX, panelY, panelW, panelH;

    protected ProxyFormScreen(Screen parent, Component title) {
        super(title);
        this.parent = parent;
    }

    /** The saved values the form opens with. */
    public record Saved(ProxyType type, String host, int port, String username, String password) {
    }

    protected abstract Saved saved();

    /** Saves and closes; {@code address} is "host:port", or "" for none. */
    protected abstract void save(ProxyType type, String address, String username, String password);

    /** The label of the destructive button, and what it does. */
    protected abstract String removeLabel();

    protected abstract void remove();

    /** Muted lines under the buttons. */
    protected abstract String[] notes();

    /** The color of note line {@code i}. */
    protected int noteColor(int i) {
        return MenuStyle.DIM;
    }

    @Override
    protected void init() {
        Saved saved = saved();
        this.selectedType = saved.type();
        this.badPort = false;

        this.notes = notes();
        this.fieldWidth = MIN_FIELD_WIDTH;
        for (String n : this.notes) {
            this.fieldWidth = Math.max(this.fieldWidth, this.font.width(n));
        }
        this.panelW = this.fieldWidth + 24;
        // Header 30, four labeled rows, buttons, notes.
        this.panelH = 30 + 4 * ROW + 6 + FIELD_HEIGHT + 8 + 12 * this.notes.length + 4;
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = Math.max(2, (this.height - this.panelH) / 2);

        int x = (this.width - this.fieldWidth) / 2;
        int y = this.panelY + 41;

        this.socks4Button = typeButton(ProxyType.SOCKS4, "Socks4", x, y);
        this.socks5Button = typeButton(ProxyType.SOCKS5, "Socks5", x + this.fieldWidth / 2, y);
        y += ROW;

        boolean hasHost = !saved.host().isBlank();
        this.address = new HostPortBoxes(this.font, x, y, this.fieldWidth, FIELD_HEIGHT, PORT_WIDTH,
                hasHost ? saved.host() : "", hasHost ? Integer.toString(saved.port()) : "", this::addRenderableWidget);
        this.address.host.hint("Host or IP");
        this.address.port.hint("1080");
        this.address.appliesOnFinish(this::applyWhenWhole);
        y += ROW;

        this.usernameField = loginField("Username", saved.username(), x, y);
        y += ROW;
        this.passwordField = loginField("Password", saved.password(), x, y);
        // Masked: the saved SOCKS password must not be re-rendered in cleartext every time the screen opens.
        this.passwordField.addFormatter((text, offset) -> FormattedCharSequence.forward(
                "*".repeat(text.length()), Style.EMPTY));
        y += FIELD_HEIGHT + 9;

        int w = (this.fieldWidth - 2 * BUTTON_GAP) / 3;
        this.addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Go Back"), b -> onClose())
                .bounds(x, y, w, FIELD_HEIGHT).build());
        this.addRenderableWidget(SettingsButtonWidget.builder(Component.literal(removeLabel()), b -> clearAndRemove())
                .danger(true).bounds(x + this.fieldWidth - w, y, w, FIELD_HEIGHT).build());
        this.notesY = y + FIELD_HEIGHT + 8;
    }

    private SettingsButtonWidget typeButton(ProxyType type, String name, int x, int y) {
        return this.addRenderableWidget(SettingsButtonWidget.builder(Component.literal(name), b -> selectType(type))
                .toggle(this.selectedType == type).bounds(x, y, this.fieldWidth / 2, FIELD_HEIGHT).build());
    }

    private ThemedEditBox loginField(String name, String value, int x, int y) {
        ThemedEditBox box = new ThemedEditBox(this.font, x, y, this.fieldWidth, FIELD_HEIGHT, Component.literal(name));
        box.hint("Optional").setMaxLength(256);
        box.setValue(value);
        box.appliesOnFinish(this::applyWhenWhole);
        return this.addRenderableWidget(box);
    }

    private void selectType(ProxyType type) {
        this.selectedType = type;
        this.socks4Button.setToggle(type == ProxyType.SOCKS4);
        this.socks5Button.setToggle(type == ProxyType.SOCKS5);
        applyWhenWhole();
    }

    /** Saves once both address parts are typed: moving from the host box to the port box is not an error. */
    private void applyWhenWhole() {
        if (!this.address.host.getValue().isBlank() && !this.address.port.getValue().isBlank()) {
            apply();
        }
    }

    private void apply() {
        this.badPort = this.address.badPort();
        if (this.badPort) {
            this.address.host.rejected();
            this.address.port.rejected();
            return;
        }
        save(this.selectedType, this.address.address(), this.usernameField.getValue(), this.passwordField.getValue());
    }

    private void clearAndRemove() {
        this.address.clear();
        this.usernameField.setValue("");
        this.passwordField.setValue("");
        this.badPort = false;
        remove();
        this.notes = notes();
    }

    /** Same animated title-screen background as the account switcher - see {@link AccountScreenBackground}. */
    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!AccountScreenBackground.draw(graphics, this)) {
            super.extractBackground(graphics, mouseX, mouseY, partialTick);
        }
    }

    @Override
    public String themeId() {
        return THEME_ID;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // The menu theme's panel over the animated title background (or the dim, in a world).
        if (AccountScreenBackground.themed()) {
            MenuStyle.use();
        } else {
            ScreenChrome.backdrop(g, this.width, this.height);
        }
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.header(g, panelX, panelY, panelW, this.title.getString());
        label(g, "Type", this.socks4Button.getX(), this.socks4Button.getY());
        int[] host = this.address.host.outer();
        label(g, "IP address", host[0], host[1]);
        int[] port = this.address.port.outer();
        label(g, "Port", port[0], port[1]);
        int[] user = this.usernameField.outer();
        label(g, "Username", user[0], user[1]);
        int[] pass = this.passwordField.outer();
        label(g, "Password", pass[0], pass[1]);
        if (this.badPort && this.address.badPort()) {
            String error = "Port must be 1-65535";
            label(g, error, port[0] + port[2] - this.font.width(error), user[1], ScreenChrome.bad());
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        for (int i = 0; i < notes.length; i++) {
            ScreenChrome.centered(g, notes[i], this.width / 2, this.notesY + 12 * i, noteColor(i));
        }
    }

    private static void label(GuiGraphicsExtractor g, String s, int x, int boxY) {
        label(g, s, x, boxY, MenuStyle.DIM);
    }

    private static void label(GuiGraphicsExtractor g, String s, int x, int boxY, int color) {
        ScreenChrome.text(g, s, x, boxY - 11, color);
    }

    @Override
    public void onClose() {
        McCompat.setScreen(this.minecraft, this.parent);
    }
}
