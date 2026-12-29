package com.killer560.hub.gui;

import com.killer560.hub.cape.CapeConfig;
import com.killer560.hub.cape.CustomCapeTexture;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.hud.CoversHud;
import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The Make Your Own cape designer. The grid is the cape's back panel, one square per pixel of the 10 x 16 sheet: left click
 * (or drag) paints with the brush, right click clears a pixel back to the pattern. Changes reach the cape at once and are saved
 * when you let go.
 * <p>
 * Copy and Paste move a design as text: 16 rows of 10 entries, each a {@code RRGGBB} color or {@code -} for a pixel that takes
 * the pattern color, so a design can be shared or kept in a message.
 */
public class CapeDesignerScreen extends WindowScreen implements CoversHud {

    private static final int[] PALETTE = {
            0xFFFFFF, 0x000000, 0xFF3333, 0xFF8800, 0xFFFF33, 0x33CC33, 0x2D6CDF, 0xAA33FF};
    /** The column beside the grid: its width, and its height with a heading over each of its three groups. */
    private static final int SIDE_W = 166;
    private static final int SIDE_H = 185;

    private final CapeConfig cfg = CapeConfig.getInstance();
    private int brush = PALETTE[6];
    private boolean painting;
    private boolean erasing;
    private int loadIndex = -1;
    private AbstractWidget secondColor;

    private int cell;
    private int brushY;
    private int patternY;
    private int designY;
    private boolean headings;

    public CapeDesignerScreen(Screen parent) {
        super("Make Your Own", parent, 0, 0);
    }

    @Override
    protected String headerNote() {
        return "Left paints, right clears";
    }

    @Override
    protected void fit() {
        int frame = CONTENT_Y + GAP + CONTROL_H + PAD;
        cell = Math.clamp((this.height - 8 - frame) / CapeConfig.PANEL_H, 6, 14);
        maxW = PAD * 2 + CapeConfig.PANEL_W * cell + 12 + SIDE_W;
        maxH = frame + Math.max(CapeConfig.PANEL_H * cell, 152);
    }

    @Override
    protected void build() {
        add(SettingsButtonWidget.confirming("Clear Design", () -> {
            cfg.clearPixels();
            cfg.save();
        }), "Erases every painted pixel, so the whole cape shows the pattern. Press twice.", right - 110, footer(CONTROL_H), 110);

        int x = right - SIDE_W;
        int spare = (bottom - top - SIDE_H) / 2;
        headings = bottom - top >= SIDE_H;
        brushY = top + (headings ? 11 : 0);
        patternY = brushY + SwatchButton.SIZE + (headings ? 17 + spare : GAP);
        designY = patternY + ROW_H * 3 + (headings ? 13 + spare : 0);

        for (int i = 0; i < PALETTE.length; i++) {
            int color = PALETTE[i];
            addTipped(new SwatchButton(x + i * 18, brushY, color, () -> color == brush, () -> {
                brush = color;
                rebuildWidgets();
            }), "Paints with this color.");
        }
        addTipped(new SwatchButton(right - SwatchButton.SIZE, brushY, brush, () -> false, () ->
                McCompat.setScreen(this.minecraft, new ColorPickerScreen(this, "Brush", 0xFF000000 | brush, 0xFF000000 | brush,
                        argb -> brush = argb & 0xFFFFFF))), "The color you paint with. Click to pick any other one.");

        // The pattern fills every pixel nobody has painted.
        add(SettingsButtonWidget.cycleEnum(() -> Component.literal("Pattern: §6" + cfg.getCustomPattern().label),
                cfg::getCustomPattern, cfg::setCustomPattern, () -> {
                    cfg.save();
                    showSecondColor();
                }), "The pattern drawn on every pixel you did not paint, in Pattern Colors A and B. Left click forward, right click back.",
                x, patternY, SIDE_W);
        addTipped(ColorSwatch.button("Pattern Color A", 0xFF000000 | cfg.getCustomColourA(), 0xFF2D6CDF, argb -> {
            cfg.setCustomColourA(argb);
            cfg.save();
        }, x, patternY + ROW_H, SIDE_W), "The first color of the pattern. Click to open the color picker.");
        secondColor = addTipped(ColorSwatch.button("Pattern Color B", 0xFF000000 | cfg.getCustomColourB(), 0xFFF2B134, argb -> {
            cfg.setCustomColourB(argb);
            cfg.save();
        }, x, patternY + ROW_H * 2, SIDE_W), "The second color of the pattern. Click to open the color picker.");
        showSecondColor();

        ScreenTip.tip(bareBox("Design name", "Name this design", 24, x, designY, SIDE_W - 54),
                "A name for this design. Enter or Save keeps it in your saved designs.").onEnter(this::saveNamed);
        button("Save", "Saves the design under the name in the box, so Load can bring it back.", right - 50, designY, 50, this::saveNamed);
        add(SettingsButtonWidget.cycling(loadText(), (b, dir) -> {
            int n = cfg.getSaved().size();
            if (n > 0) {
                loadIndex = Math.floorMod(loadIndex + dir, n);
                cfg.loadDesign(loadIndex);
                cfg.save();
            }
            b.setMessage(loadText());
        }), "Steps through your saved designs and loads each one. Left click forward, right click back.", x, designY + ROW_H, SIDE_W);
        int half = (SIDE_W - GAP) / 2;
        button("Copy", "Copies the painted design to your clipboard as text, to share or keep.", x, designY + ROW_H * 2, half,
                this::copyDesign);
        button("Paste", "Replaces the design with one copied as text to your clipboard.", right - half, designY + ROW_H * 2, half,
                this::pasteDesign);
    }

    /** A solid cape has one color. */
    private void showSecondColor() {
        secondColor.visible = cfg.getCustomPattern() != CapeConfig.Pattern.SOLID;
    }

    private Component loadText() {
        int n = cfg.getSaved().size();
        if (n == 0) {
            return Component.literal("Load: §7no saved designs");
        }
        int i = Math.max(0, loadIndex);
        return Component.literal("Load: §6" + cfg.getSaved().get(i).name());
    }

    private void saveNamed() {
        String name = textOf("Design name").trim();
        if (name.isEmpty()) {
            flash("Type a name first", true);
            return;
        }
        cfg.saveDesign(name);
        cfg.save();
        flash("Saved \"" + name + "\"", false);
        rebuildWidgets(); // Load may name it now
    }

    /** Puts the design on the clipboard as 16 rows of 10 entries. */
    private void copyDesign() {
        StringBuilder b = new StringBuilder();
        for (int y = 0; y < CapeConfig.PANEL_H; y++) {
            for (int x = 0; x < CapeConfig.PANEL_W; x++) {
                int p = cfg.getPixel(x, y);
                b.append(p == CapeConfig.UNSET ? "-" : String.format("%06X", p));
                b.append(x == CapeConfig.PANEL_W - 1 ? "\n" : " ");
            }
        }
        try {
            this.minecraft.keyboardHandler.setClipboard(b.toString().trim());
            flash("Design copied", false);
        } catch (RuntimeException e) {
            flash("Could not reach the clipboard", true);
        }
    }

    /** Loads a design from the clipboard: exactly 160 entries, each a color or {@code -}. Anything else changes nothing. */
    private void pasteDesign() {
        String clip;
        try {
            clip = this.minecraft.keyboardHandler.getClipboard();
        } catch (RuntimeException e) {
            clip = null;
        }
        String[] parts = clip == null ? new String[0] : clip.trim().split("\\s+");
        if (parts.length != CapeConfig.PANEL_W * CapeConfig.PANEL_H) {
            flash("Clipboard is not a cape design", true);
            return;
        }
        int[] pixels = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i];
            if (t.equals("-")) {
                pixels[i] = CapeConfig.UNSET;
            } else if (t.matches("[0-9A-Fa-f]{6}")) {
                pixels[i] = Integer.parseInt(t, 16);
            } else {
                flash("Clipboard is not a cape design", true);
                return;
            }
        }
        for (int i = 0; i < pixels.length; i++) {
            cfg.setPixel(i % CapeConfig.PANEL_W, i / CapeConfig.PANEL_W, pixels[i]);
        }
        cfg.save();
        flash("Design pasted", false);
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        // The back panel: each square is the color that pixel will wear (the paint, or the pattern underneath).
        GuiRects r = GuiRects.begin(g);
        for (int y = 0; y < CapeConfig.PANEL_H; y++) {
            for (int x = 0; x < CapeConfig.PANEL_W; x++) {
                int painted = cfg.getPixel(x, y);
                int rgb = painted != CapeConfig.UNSET ? painted : CustomCapeTexture.patternColour(cfg, x, y);
                int px = left + x * cell;
                int py = top + y * cell;
                r.fill(px, py, px + cell, py + cell, 0xFF000000 | rgb);
            }
        }
        r.outline(left - 1, top - 1, cell * CapeConfig.PANEL_W + 2, cell * CapeConfig.PANEL_H + 2, MenuStyle.BLACK);
        int over = pixelAt(mouseX, mouseY);
        if (over >= 0) {
            r.outline(left + over % CapeConfig.PANEL_W * cell, top + over / CapeConfig.PANEL_W * cell, cell, cell, MenuStyle.OR);
        }
        r.submit();
        if (headings) {
            ScreenChrome.section(g, "Brush", right - SIDE_W, brushY - 10, right, false);
            ScreenChrome.section(g, "Pattern", right - SIDE_W, patternY - 10, right, false);
            ScreenChrome.section(g, "Design", right - SIDE_W, designY - 10, right, false);
        }
    }

    /** The pixel under the mouse as {@code y * PANEL_W + x}, or -1 when it is off the grid. */
    private int pixelAt(double mouseX, double mouseY) {
        int x = (int) Math.floor((mouseX - left) / cell);
        int y = (int) Math.floor((mouseY - top) / cell);
        return x < 0 || y < 0 || x >= CapeConfig.PANEL_W || y >= CapeConfig.PANEL_H ? -1 : y * CapeConfig.PANEL_W + x;
    }

    private void applyAt(double mouseX, double mouseY) {
        int p = pixelAt(mouseX, mouseY);
        if (p < 0) {
            return;
        }
        int x = p % CapeConfig.PANEL_W;
        int y = p / CapeConfig.PANEL_W;
        cfg.setPixel(x, y, erasing ? CapeConfig.UNSET : brush);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int button = McInput.button(event);
        if ((button == 0 || button == 1) && pixelAt(event.x(), event.y()) >= 0) {
            painting = true;
            erasing = button == 1;
            applyAt(event.x(), event.y());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (painting) {
            applyAt(event.x(), event.y());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (painting) {
            painting = false;
            cfg.save();
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void onClose() {
        cfg.save();
        super.onClose();
    }
}
