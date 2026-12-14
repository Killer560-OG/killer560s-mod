package com.killer560.hub.hud;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.BooleanSupplier;

/**
 * A HUD element for something drawn only over a container screen. The feature still draws it from the container
 * screen's own pass; this element only gives it a place in Edit HUD: an id, a box, a preview, a saved position and scale.
 * <p>
 * Never saved: it goes where the feature puts it (its {@link #place} "auto" spot, beside the container), which is this
 * element's default, so Edit HUD shows the box where it draws. Once dragged, the saved position wins. It is drawn at
 * {@link HudElementRegistry#resolveScale}. {@code HudInGameRenderer} draws only an allow-list, so registering one never
 * draws it on the plain HUD.
 */
public final class ContainerOverlayElement implements HudElement {

    /** Draws the element's content with its top-left at (x, y), unscaled: the live content or a preview. */
    @FunctionalInterface
    public interface Drawer {
        void draw(GuiGraphicsExtractor graphics, int x, int y);
    }

    private final String id;
    private final String name;
    private final BooleanSupplier enabled;
    private final Drawer preview;
    private volatile int autoX;
    private volatile int autoY;
    /** The size last drawn live, which clicks and the clamp use. */
    private volatile int width;
    private volatile int height;
    /** The size {w, h} of what the preview draws now: the box Edit HUD shows. */
    private volatile java.util.function.Supplier<int[]> previewSize;
    private volatile boolean drawn;
    private boolean clamp;
    /** A sibling whose saved position this element starts from until it is dragged itself (Chest Value's two boxes). */
    private ContainerOverlayElement startFrom;
    private int drawnX;
    private int drawnY;
    private float drawnScale = 1f;
    private boolean menuButton;

    private ContainerOverlayElement(String id, String name, int defaultW, int defaultH, int autoX, int autoY,
                                    BooleanSupplier enabled, Drawer preview) {
        this.id = id;
        this.name = name;
        this.width = defaultW;
        this.height = defaultH;
        this.previewSize = () -> new int[]{defaultW, defaultH};
        this.autoX = autoX;
        this.autoY = autoY;
        this.enabled = enabled;
        this.preview = preview;
    }

    /** Creates and registers one. {@code preview} draws what Edit HUD shows (the last live content when it has one). */
    public static ContainerOverlayElement register(String id, String name, int defaultW, int defaultH, int autoX,
                                                   int autoY, BooleanSupplier enabled, Drawer preview) {
        ContainerOverlayElement e = new ContainerOverlayElement(id, name, defaultW, defaultH, autoX, autoY, enabled, preview);
        HudElementRegistry.register(e);
        HudElementRegistry.markContainerOnly(id);
        return e;
    }

    /**
     * Called by the feature each frame it draws: records where it would put the content on its own ({@code autoX/Y}) and
     * its unscaled size, marks it seen, then draws it at the element's resolved position and scale.
     */
    public void draw(GuiGraphicsExtractor graphics, int autoX, int autoY, int w, int h, Drawer content) {
        this.drawn = true;
        this.autoX = autoX;
        this.autoY = autoY;
        this.width = Math.max(1, w);
        this.height = Math.max(1, h);
        HudSeen.markDrawn(id);
        int[] pos = HudElementRegistry.resolvePosition(this).clone();
        float scale = HudElementRegistry.resolveScale(this);
        if (clamp) {
            net.minecraft.client.gui.screens.Screen s = com.killer560.hub.compat.McCompat.screen(
                    net.minecraft.client.Minecraft.getInstance());
            if (s != null) {
                pos[0] = Math.max(0, Math.min(pos[0], s.width - Math.round(this.width * scale)));
                pos[1] = Math.max(0, Math.min(pos[1], s.height - Math.round(this.height * scale)));
            }
        }
        // Laid out above the Inventory Search bar's fixed bottom-middle spot when it would reach it.
        pos[1] = (int) com.killer560.hub.gui.UiHooks.keepAbove.y(
                com.killer560.hub.compat.McCompat.screen(net.minecraft.client.Minecraft.getInstance()), pos[0], pos[1],
                (this.width + 3) * scale, (this.height + 3) * scale);
        // Over a real menu: no slot under the panel hovers or takes a click (ContainerCover). 3 px of margin: some
        // panels (Chocolate Factory's line) fill a little past their box.
        this.drawnX = pos[0];
        this.drawnY = pos[1];
        this.drawnScale = scale;
        com.killer560.hub.gui.UiHooks.coverRect.cover("hud." + id,
                pos[0] - 3 * scale, pos[1] - 3 * scale, pos[0] + (this.width + 3) * scale, pos[1] + (this.height + 3) * scale);
        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(pos[0], pos[1]);
            graphics.pose().scale(scale, scale);
            if (!HudEditorScreen.drawingParent) {
                content.draw(graphics, 0, 0);
            }
        } finally {
            graphics.pose().popMatrix();
        }
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String displayName() {
        return name;
    }

    @Override
    public int defaultX() {
        return autoX;
    }

    @Override
    public int defaultY() {
        return autoY;
    }

    /** Until this element has its own saved position it takes {@code other}'s (clamped as that one is): nothing jumps when one box becomes two. */
    public ContainerOverlayElement startFrom(ContainerOverlayElement other) {
        this.startFrom = other;
        return this;
    }

    @Override
    public int[] layoutPosition() {
        HudConfig cfg = startFrom == null ? null : HudConfig.getInstance();
        return cfg != null && !cfg.hasPosition(id) && cfg.hasPosition(startFrom.id) ? HudElementRegistry.ownPosition(startFrom) : null;
    }

    /** A button on a menu: shrinks by default on a window too small for it ({@link ContainerButtonSpot#fitScale}). */
    public ContainerOverlayElement menuButton() {
        this.menuButton = true;
        return this;
    }

    @Override
    public float defaultScale() {
        return menuButton ? ContainerButtonSpot.fitScale(1) : 1f;
    }

    /** Keeps the whole box on screen when drawn (a saved spot from a bigger window cannot hang off an edge). */
    public ContainerOverlayElement clampOnScreen() {
        this.clamp = true;
        return this;
    }

    /** Where the last {@link #draw} put the box (screen px) and at what scale; a feature hit-tests clicks with these. */
    public int drawnX() {
        return drawnX;
    }

    public int drawnY() {
        return drawnY;
    }

    public float drawnScale() {
        return drawnScale;
    }

    /** Whether a click at (mx, my) lands on the box as last drawn (needs a {@link #draw} this screen). */
    public boolean hits(double mx, double my) {
        return drawn && mx >= drawnX && mx < drawnX + Math.round(width * drawnScale)
                && my >= drawnY && my < drawnY + Math.round(height * drawnScale);
    }

    /** Sets how big the preview is, when that is not always the registered default. It must match what the preview draws. */
    public ContainerOverlayElement previewSize(java.util.function.Supplier<int[]> size) {
        this.previewSize = size;
        return this;
    }

    private int[] previewNow() {
        try {
            return previewSize.get();
        } catch (RuntimeException e) {
            return new int[]{width, height};
        }
    }

    @Override
    public int width() {
        return previewNow()[0];
    }

    @Override
    public int height() {
        return previewNow()[1];
    }

    @Override
    public boolean isEnabledInSettings() {
        return enabled.getAsBoolean();
    }

    @Override
    public void render(GuiGraphicsExtractor graphics, int x, int y) {
        preview.draw(graphics, x, y);
    }
}
