package com.killer560.hub.hud;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

/** What the HUD editor and renderer ask of Health and Mana Bars (the playerstats feature); every answer is "none" while it is absent. */
public interface StatsHud {

    /** Set by the feature at boot. */
    StatsHud[] HOLDER = {new StatsHud() { }};

    static StatsHud get() {
        return HOLDER[0];
    }

    default boolean isStatElementId(String id) {
        return false;
    }

    /** The element is a Predefined readout placed by the layout. */
    default boolean manages(HudElement e) {
        return false;
    }

    default boolean enabled() {
        return false;
    }

    default void beginFrame() {
    }

    default void newFrame() {
    }

    /** The element is a Predefined readout sitting in Hidden. */
    default boolean isHidden(HudElement e) {
        return false;
    }

    default void clearPreview() {
    }

    /** Starts dragging a Predefined readout, or null. */
    default Drag startDrag(HudElement e, double mx, double my) {
        return null;
    }

    /** The Hidden tray, and while {@code drag} is live every area it can go to; {@code pos} is the dragged box's corner or null. */
    default void drawAreas(GuiGraphicsExtractor g, Font font, Drag drag, int[] pos) {
    }

    /** The wheel over a Predefined readout: all share one scale. Returns true when it took the notch. */
    default boolean scaleBy(float delta, float min) {
        return false;
    }

    /** Edit Bars' settings panel, or null. */
    default Panel panel() {
        return null;
    }

    interface Drag {
        void update(String id, double mx, double my);

        /** Drops the readout where the pointer is. */
        void commit(String id);
    }

    interface Panel {
        List<AbstractWidget> layout(int sw, int sh, List<int[]> avoid, Runnable rebuild);

        boolean contains(double mx, double my);

        boolean scroll(double mx, double my, double dy);

        void drawBackground(GuiGraphicsExtractor g, int mx, int my);

        boolean barPress(double mx, double my);

        boolean barDrag(double my);

        boolean barRelease();

        void drawTooltip(GuiGraphicsExtractor g, List<? extends AbstractWidget> widgets, int mx, int my, int sw, int sh);

        int x();

        int w();
    }
}
