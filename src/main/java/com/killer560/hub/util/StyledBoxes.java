package com.killer560.hub.util;

import com.killer560.hub.compat.McRender;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.world.phys.AABB;

/**
 * Draws world boxes in a card's {@link BoxStyles.Key} style: fill, outline or both. The way to add a box draw:
 * tools/box-style-check.py fails on a raw fill/outline call in a file that names no style.
 * Each key counts the boxes it submitted ({@code submitted[0]} fills, {@code [1]} outlines) for the testkit.
 */
public final class StyledBoxes {

    private StyledBoxes() {
    }

    /** One box; {@code baseFill} is the fill alpha the site used before the setting (Fill Opacity scales it). */
    public static void box(LevelRenderContext ctx, BoxStyles.Key key, AABB box, float r, float g, float b, float baseFill,
                           float lineA, float width, boolean thru) {
        BoxStyle s = key.style();
        if (s.fill()) {
            float fa = key.fillAlpha(baseFill);
            key.submitted[0]++;
            McRender.inCameraSpace(ctx, EspTypes.fill(thru), (pose, buf) -> BoxVerts.filledBox(pose.pose(), buf, box, r, g, b, fa));
        }
        if (s.outline()) {
            key.submitted[1]++;
            McRender.inCameraSpace(ctx, EspTypes.lines(thru), (pose, buf) -> BoxVerts.lineBox(pose, buf, box, r, g, b, lineA, width));
        }
    }

    /** The first {@code n} boxes, color {@code rgba[4i..]}; a fill's alpha is the box's times {@code baseFillScale}. */
    public static void boxes(LevelRenderContext ctx, BoxStyles.Key key, AABB[] boxes, float[] rgba, int n,
                             float baseFillScale, float width, boolean thru) {
        if (n <= 0) return;
        BoxStyle s = key.style();
        if (s.fill()) {
            key.submitted[0] += n;
            WorldRenderUtils.renderFilledBoxes(ctx, boxes, rgba, n, key.fillAlpha(baseFillScale), thru);
        }
        if (s.outline()) {
            key.submitted[1] += n;
            WorldRenderUtils.renderOutlineBoxes(ctx, boxes, rgba, n, width, thru);
        }
    }

    /** A {@link BoxBatch}; a fill's alpha is the box's times {@code baseFillScale}. */
    public static void batch(LevelRenderContext ctx, BoxStyles.Key key, BoxBatch batch, float baseFillScale, float width,
                             boolean thru) {
        if (batch.isEmpty()) return;
        BoxStyle s = key.style();
        if (s.fill()) {
            key.submitted[0] += batch.size();
            batch.drawFilled(ctx, EspTypes.fill(thru), key.fillAlpha(baseFillScale));
        }
        if (s.outline()) {
            key.submitted[1] += batch.size();
            batch.drawOutlines(ctx, EspTypes.lines(thru), width);
        }
    }
}
