package com.killer560.hub.gui;

import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * A text box in the menu theme for {@link MenuThemedScreen}s: a recessed well (accent ring when focused or hovered) with
 * the text in the theme's color. Vanilla's bordered box draws a fixed dark sprite and a shadowed hint, unreadable on
 * the Light theme (docs/LESSONS-GUI.md, the Profiles name box), so this is an unbordered {@link net.minecraft.client.gui.components.EditBox} placed inside
 * the outer box it was asked for, painting the well and its own hint, and taking clicks anywhere on the outer box
 * ({@code AbstractWidget.mouseClicked} asks {@link #isMouseOver}, javap 26.1.2). Its getters still report the inner
 * text line; {@link #outer()} is the box as drawn.
 */
public class ThemedEditBox extends CommitEditBox {

    private int ox;
    private int oy;
    private int ow;
    private final int oh;
    private String themedHint = "";
    private boolean brightHint;
    private boolean focusedHint;
    /** Alpha of the well's fill, 0 to 255; 255 (the default) draws the theme's well exactly as before. */
    private int wellAlpha = 255;

    public ThemedEditBox(Font font, int x, int y, int w, int h, Component narration) {
        super(font, x + 5, y + (h - 8) / 2, Math.max(8, w - 10), 9, narration);
        this.ox = x;
        this.oy = y;
        this.ow = w;
        this.oh = h;
        setBordered(false);
    }

    /** The hint shown while the box is empty and not focused (drawn flat, in the theme's dim color). */
    public ThemedEditBox hint(String hint) {
        this.themedHint = hint == null ? "" : hint;
        return this;
    }

    /** Keeps the hint behind the caret while the empty box is focused, for a screen that opens with it focused. */
    public ThemedEditBox hintWhileFocused() {
        this.focusedHint = true;
        return this;
    }

    /** Draws the hint in the text color instead of the dim one (the proxy fields). */
    public ThemedEditBox brightHint() {
        this.brightHint = true;
        return this;
    }

    /** The well's background alpha (0 to 255), for a screen that lets the box be see-through. The text stays opaque. */
    public ThemedEditBox wellAlpha(int alpha) {
        this.wellAlpha = Math.max(0, Math.min(255, alpha));
        return this;
    }

    /** NEU's text field instead of the theme's well: a 1 px border (green while focused, else {@code border}) around black,
     *  white text with shadow. Used by the Profile Viewer's NEU Classic style. */
    public ThemedEditBox neuLook(int border) {
        this.neuBorder = border;
        return this;
    }

    private int neuBorder;

    /** A nine-sliced sprite as the box, picked by hovered or focused (the Profile Viewer's SkyBlockPV styles). */
    public ThemedEditBox spriteLook(java.util.function.Function<Boolean, net.minecraft.resources.Identifier> sprite) {
        this.sprite = sprite;
        return this;
    }

    private java.util.function.Function<Boolean, net.minecraft.resources.Identifier> sprite;

    /** {x, y, w, h} of the box as drawn. */
    public int[] outer() {
        return new int[]{ox, oy, ow, oh};
    }

    @Override
    public int[] drawnBox() {
        return outer();
    }

    /** Makes the drawn box (the well) {@code w} wide, the text line inside it following. */
    @Override
    public void setDrawnWidth(int w) {
        this.ow = w;
        super.setDrawnWidth(Math.max(8, w - 10));
    }

    /** Moves the drawn box (and the text line inside it) so its left edge is at {@code x} (screen sweep C: the
     *  scoreboard editor lays its rows out after building them). */
    @Override
    public void setX(int x) {
        this.ox = x;
        super.setX(x + 5);
    }

    /** Moves the drawn box (and the text line inside it) so its top is at {@code y}. */
    @Override
    public void setY(int y) {
        this.oy = y;
        super.setY(y + (oh - 8) / 2);
    }

    @Override
    public boolean isMouseOver(double mx, double my) {
        return isVisible() && mx >= ox && mx < ox + ow && my >= oy && my < oy + oh;
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!isVisible()) {
            return;
        }
        if (neuBorder != 0) {
            setTextColor(0xFFFFFFFF);
            setTextShadow(true);
            g.fill(ox - 1, oy - 1, ox + ow + 1, oy + oh + 1, isFocused() ? 0xFF00FF00 : neuBorder);
            g.fill(ox, oy, ox + ow, oy + oh, 0xFF000000);
            super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
            return;
        }
        if (sprite != null) {
            setTextColor(0xFFFFFFFF);
            setTextShadow(true);
            g.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,
                    sprite.apply(isFocused() || isMouseOver(mouseX, mouseY)), ox, oy, ow, oh);
            if (getValue().isEmpty() && !isFocused() && !themedHint.isEmpty()) {
                MenuStyle.flat(g, MenuStyle.ellipsize(themedHint, ow - 10), getX(), getY(), 0xFFA0A0A0);
            }
            super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
            return;
        }
        MenuStyle.use();
        setTextColor(MenuStyle.TXT);
        setTextShadow(MenuStyle.TEXT_SHADOW);
        boolean hover = mouseX >= ox && mouseX < ox + ow && mouseY >= oy && mouseY < oy + oh;
        GuiRects r = GuiRects.begin(g);
        int fill = wellAlpha >= 255 ? MenuStyle.WELL_DEEP : (MenuStyle.WELL_DEEP & 0x00FFFFFF) | (wellAlpha << 24);
        MenuStyle.well(r, ox, oy, ow, oh, fill);
        if (isFocused() || hover) {
            r.outline(ox - 1, oy - 1, ow + 2, oh + 2, isFocused() ? MenuStyle.OR2 : MenuStyle.KEY_CHIP_EDGE);
        }
        r.submit();
        if (getValue().isEmpty() && (focusedHint || !isFocused()) && !themedHint.isEmpty()) {
            MenuStyle.flat(g, MenuStyle.ellipsize(themedHint, ow - (isFocused() ? 18 : 10)), getX() + (isFocused() ? 8 : 0), getY(),
                    brightHint ? MenuStyle.TXT_SOFT : MenuStyle.DIM);
        }
        super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
    }
}
