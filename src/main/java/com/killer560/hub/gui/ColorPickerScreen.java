package com.killer560.hub.gui;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.hud.GuiRects;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.awt.Color;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The color picker every color setting opens: a saturation and brightness field, a hue bar and an alpha slider. The setting
 * gets the color at once while you drag; "Set Default" puts back the default the caller passed in.
 * <p>
 * Moving colors between menus: a hex box that shows the color and takes a typed one, Copy (the color as {@code #RRGGBB}, or
 * {@code #AARRGGBB} when it is translucent) and Paste (anything {@link ColourHex#parse} reads; anything else is refused and
 * changes nothing), Ctrl+C and Ctrl+V for both while the hex box is not focused, and a Recent row ({@link RecentColours}: the
 * last eight colors picked, copied or pasted in any picker). A color without alpha keeps this setting's own alpha.
 * <p>
 * The exact ARGB is kept in {@link #argb}; the HSV fields only drive the field and the bar, so a pasted {@code #123456} is
 * saved as exactly that and not as its HSV round trip.
 */
public class ColorPickerScreen extends WindowScreen {

    /** Height of everything but the color field. */
    private static final int REST = CONTENT_Y + 6 + 12 + 6 + ROW_H * 2 + SwatchButton.SIZE + GAP + CONTROL_H + PAD;
    private static final int HUE_H = 12;
    /** Distance between two Recent swatches. */
    private static final int SWATCH_STEP = 20;

    private final int defaultArgb;
    private final int initialArgb;
    private final IntConsumer onChange;

    private int argb;
    private float hue;
    private float saturation;
    private float value;
    private float alpha;

    /** The color field: {@link #inner} wide and this high. */
    private int svSize;
    private int svX, svY;
    private int hueY;
    private int recentX, recentY;
    private boolean draggingSv = false;
    private boolean draggingHue = false;

    private ThemedEditBox hexBox;
    private AlphaSlider alphaSlider;
    /** True while the hex box is being written by the screen itself, so its responder does not answer it. */
    private boolean syncingHex = false;
    /** True while a typed hex is being applied, so the box is not rewritten under the cursor. */
    private boolean fromHexBox = false;

    /** An optional full-width button over the footer (Custom Items' Hypixel Dyes), or null. */
    private String extraLabel;
    private Consumer<ColorPickerScreen> extraAction;

    public ColorPickerScreen(Screen parent, String title, int initialArgb, int defaultArgb, IntConsumer onChange) {
        super(title, parent, 240, 0);
        this.defaultArgb = defaultArgb;
        this.initialArgb = initialArgb;
        this.onChange = onChange;
        setFromArgb(initialArgb);
    }

    private void setFromArgb(int c) {
        this.argb = c;
        this.alpha = ((c >>> 24) & 0xFF) / 255f;
        float[] hsv = Color.RGBtoHSB((c >> 16) & 0xFF, (c >> 8) & 0xFF, c & 0xFF, null);
        this.hue = hsv[0] * 360f;
        this.saturation = hsv[1];
        this.value = hsv[2];
    }

    /** After the square, bar or alpha moved: the ARGB from HSV and alpha. */
    private void argbFromHsv() {
        int rgb = Color.HSBtoRGB(hue / 360f, saturation, value);
        argb = (Math.round(alpha * 255) << 24) | (rgb & 0x00FFFFFF);
    }

    public int currentArgb() {
        return argb;
    }

    @Override
    protected String tipScope() {
        return "color picker";
    }

    /** Adds one full-width button over the footer; {@code action} gets this screen. Returns this. */
    public ColorPickerScreen withExtraButton(String label, Consumer<ColorPickerScreen> action) {
        this.extraLabel = label;
        this.extraAction = action;
        return this;
    }

    /** Sets the color from outside (a dye picked from a list) on every control and applies it, as a paste does. */
    public void setColour(int c) {
        applyArgb(c);
    }

    /** While the square or hue bar is dragged, onChange (whose callers write a config file) runs at most every 150 ms;
     *  the release, a close and a hex or slider edit apply the final value. */
    private long lastLiveMs;
    private boolean liveDirty;

    private void flushLive() {
        if (liveDirty) {
            liveDirty = false;
            onChange.accept(argb);
        }
    }

    private void applyLive() {
        if (draggingSv || draggingHue) {
            long now = System.currentTimeMillis();
            if (now - lastLiveMs < 150) {
                liveDirty = true;
                syncWidgets();
                return;
            }
            lastLiveMs = now;
        }
        liveDirty = false;
        onChange.accept(argb);
        syncWidgets();
    }

    /** Puts a color set from outside the square (paste, recent, default, typed hex) on every control and applies it. */
    private void applyArgb(int c) {
        setFromArgb(c);
        applyLive();
    }

    private void syncWidgets() {
        if (!fromHexBox) {
            showHex();
        }
        if (alphaSlider != null) {
            alphaSlider.sync(alpha);
        }
    }

    /** Writes the current color into the hex box without its responder answering. */
    private void showHex() {
        if (hexBox != null) {
            syncingHex = true;
            try {
                hexBox.setValue(ColourHex.format(argb));
            } finally {
                syncingHex = false;
            }
        }
    }

    /** Copy: the color onto the system clipboard and into Recent. */
    public void copyColour() {
        String hex = ColourHex.format(argb);
        try {
            this.minecraft.keyboardHandler.setClipboard(hex);
        } catch (RuntimeException e) {
            flash("Could not reach the clipboard", true);
            return;
        }
        flash("Copied " + hex, false);
        addRecent();
    }

    /** Paste: the clipboard's color, if it is one; otherwise a red line and nothing changes. Never throws. */
    public boolean pasteColour() {
        String clip;
        try {
            clip = this.minecraft.keyboardHandler.getClipboard();
        } catch (RuntimeException e) {
            clip = null;
        }
        ColourHex.Parsed p = ColourHex.parse(clip);
        if (p == null) {
            flash("Clipboard is not a color", true);
            return false;
        }
        applyArgb(ColourHex.applyTo(argb, p));
        flash("Pasted " + ColourHex.format(argb), false);
        addRecent();
        return true;
    }

    private void addRecent() {
        RecentColours.getInstance().add(argb);
        rebuildWidgets();
    }

    /** Applies Recent color {@code index} (0 = newest); false when there is none there. */
    public boolean useRecent(int index) {
        List<Integer> recent = RecentColours.getInstance().getRecent();
        if (index < 0 || index >= recent.size()) {
            return false;
        }
        int c = recent.get(index);
        applyArgb(ColourHex.applyTo(argb, new ColourHex.Parsed(c, ((c >>> 24) & 0xFF) != 0xFF)));
        flash("Using " + ColourHex.format(argb), false);
        return true;
    }

    /** Recent swatch {@code index}'s box {x, y, w, h} in this screen's layout units (read by the testkit). */
    public int[] recentBounds(int index) {
        return new int[]{recentX + index * SWATCH_STEP, recentY, SwatchButton.SIZE, SwatchButton.SIZE};
    }

    @Override
    protected void fit() {
        int rest = REST + (extraLabel == null ? 0 : ROW_H);
        svSize = Math.clamp(this.height - 8 - rest, 40, 150);
        maxH = rest + svSize;
    }

    @Override
    protected void build() {
        int foot = footer(CONTROL_H);
        button("Set Default", null, right - 80, foot, 80, () -> applyArgb(defaultArgb));
        svX = left;
        svY = top;
        hueY = svY + svSize + 6;
        int y = hueY + HUE_H + 6;
        alphaSlider = addTipped(new AlphaSlider(left, y, inner, CONTROL_H, alpha), SettingTooltips.describe(tipScope(), "Alpha"));
        y += ROW_H;
        int each = (inner - 18 - 84 - GAP * 3) / 2;
        hexBox = bareBox("Hex", null, 16, left + 18 + GAP, y, 84);
        showHex();
        hexBox.setResponder(this::onHexTyped);
        // Enter applies the typed color and closes.
        hexBox.onEnter(() -> {
            onHexTyped(hexBox.getValue());
            onClose();
        });
        button("Copy", null, right - each * 2 - GAP, y, each, this::copyColour);
        button("Paste", null, right - each, y, each, this::pasteColour);
        recentX = right - RecentColours.MAX * SWATCH_STEP + SWATCH_STEP - SwatchButton.SIZE;
        recentY = y + ROW_H;
        label("Recent", left, recentY + 4);
        List<Integer> recent = RecentColours.getInstance().getRecent();
        for (int i = 0; i < recent.size(); i++) {
            int index = i;
            int[] at = recentBounds(i);
            addTipped(new SwatchButton(at[0], at[1], recent.get(i), () -> false, () -> useRecent(index)),
                    ColourHex.format(recent.get(i)) + " - click to use this color");
        }
        if (extraLabel != null) {
            button(extraLabel, null, left, bottom - CONTROL_H, inner, () -> extraAction.accept(this));
        }
    }

    private void onHexTyped(String text) {
        if (syncingHex) {
            return;
        }
        ColourHex.Parsed p = ColourHex.parse(text);
        if (p == null) {
            if (text != null && !text.isBlank()) {
                flash("Not a color: use #RRGGBB", true);
            }
            return;
        }
        fromHexBox = true;
        try {
            applyArgb(ColourHex.applyTo(argb, p));
        } finally {
            fromHexBox = false;
        }
        say(null, 0);
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiRects r = GuiRects.begin(g);
        // Saturation to the right, brightness up: each 2 px column is its full color fading to black.
        for (int x = 0; x < inner; x += 2) {
            r.gradient(svX + x, svY, svX + x + 2, svY + svSize, Color.HSBtoRGB(hue / 360f, x / (float) inner, 1f), 0xFF000000);
            r.fill(svX + x, hueY, svX + x + 2, hueY + HUE_H, Color.HSBtoRGB(x / (float) inner, 1f, 1f));
        }
        r.outline(svX - 1, svY - 1, inner + 2, svSize + 2, MenuStyle.BLACK);
        r.outline(svX - 1, hueY - 1, inner + 2, HUE_H + 2, MenuStyle.BLACK);
        int cursorX = svX + Math.round(saturation * inner);
        int cursorY = svY + Math.round((1f - value) * svSize);
        r.fill(cursorX - 4, cursorY - 1, cursorX + 4, cursorY + 1, 0xFFFFFFFF);
        r.fill(cursorX - 1, cursorY - 4, cursorX + 1, cursorY + 4, 0xFFFFFFFF);
        int hueX = svX + Math.round(hue / 360f * inner);
        r.fill(hueX - 1, hueY - 2, hueX + 1, hueY + HUE_H + 2, 0xFFFFFFFF);

        // The color itself beside its hex, and a well for each place in Recent that has none yet.
        int y = recentY - ROW_H;
        MenuStyle.well(r, left, y, 18, 18, MenuStyle.WELL);
        r.fill(left + 1, y + 1, left + 17, y + 17, argb);
        for (int i = RecentColours.getInstance().getRecent().size(); i < RecentColours.MAX; i++) {
            MenuStyle.well(r, recentX + i * SWATCH_STEP, recentY, SwatchButton.SIZE, SwatchButton.SIZE, MenuStyle.WELL);
        }
        r.submit();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (McInput.button(event) == 0 && event.x() >= svX && event.x() <= svX + inner) {
            draggingSv = event.y() >= svY && event.y() <= svY + svSize;
            draggingHue = event.y() >= hueY && event.y() <= hueY + HUE_H;
            if (draggingSv || draggingHue) {
                setFocused(null);
                return mouseDragged(event, 0, 0);
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingSv) {
            updateSv(event.x(), event.y());
            return true;
        }
        if (draggingHue) {
            updateHue(event.x());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingSv = false;
        draggingHue = false;
        flushLive();
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.hasControlDown() && (hexBox == null || !hexBox.isFocused())) {
            if (event.key() == InputConstants.KEY_C) {
                copyColour();
                return true;
            }
            if (event.key() == InputConstants.KEY_V) {
                pasteColour();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    private void updateSv(double mouseX, double mouseY) {
        saturation = clamp01((float) ((mouseX - svX) / inner));
        value = 1f - clamp01((float) ((mouseY - svY) / svSize));
        argbFromHsv();
        applyLive();
    }

    private void updateHue(double mouseX) {
        hue = clamp01((float) ((mouseX - svX) / inner)) * 360f;
        argbFromHsv();
        applyLive();
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    @Override
    public void onClose() {
        flushLive();
        if (argb != initialArgb) {
            RecentColours.getInstance().add(argb);
        }
        super.onClose();
    }

    /** The alpha slider; {@link #sync} moves it when the color changed elsewhere (a paste, a Recent swatch). */
    private final class AlphaSlider extends ThemedSliderButton {
        AlphaSlider(int x, int y, int w, int h, double v) {
            super(x, y, w, h, Component.literal(label((float) v)), v);
        }

        private static String label(float a) {
            return String.format(Locale.US, "Alpha: %.0f%%", a * 100);
        }

        void sync(float a) {
            this.value = a;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(label((float) this.value)));
        }

        @Override
        protected void applyValue() {
            alpha = (float) this.value;
            argb = (Math.round(alpha * 255) << 24) | (argb & 0x00FFFFFF);
            onChange.accept(argb);
            showHex();
        }
    }
}
