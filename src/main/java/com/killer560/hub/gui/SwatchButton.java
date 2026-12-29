package com.killer560.hub.gui;

import com.killer560.hub.hud.GuiRects;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;

/** A square of one color to click: a palette, the colors used last. */
public final class SwatchButton extends AbstractWidget {

    public static final int SIZE = 16;

    private final int rgb;
    private final BooleanSupplier chosen;
    private final Runnable press;

    public SwatchButton(int x, int y, int rgb, BooleanSupplier chosen, Runnable press) {
        super(x, y, SIZE, SIZE, Component.literal(ColourHex.format(0xFF000000 | rgb)));
        this.rgb = rgb;
        this.chosen = chosen;
        this.press = press;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        MenuStyle.use();
        int x = getX();
        int y = getY();
        boolean lit = chosen.getAsBoolean() || isHovered || isFocused();
        GuiRects r = GuiRects.begin(graphics);
        r.fill(x, y, x + SIZE, y + SIZE, 0xFF000000 | rgb);
        r.outline(x, y, SIZE, SIZE, lit ? MenuStyle.OR : MenuStyle.BLACK);
        if (lit) {
            r.outline(x - 1, y - 1, SIZE + 2, SIZE + 2, MenuStyle.OR);
        }
        r.submit();
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubleClick) {
        press.run();
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage());
    }
}
