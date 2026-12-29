package com.killer560.hub.util;

import net.minecraft.world.entity.Entity;

/**
 * How a mob highlight is drawn: on its hitbox, as vanilla's glow outline, or on its model ({@link ModelHighlights}).
 * Saved by name, so the hitbox and glow names stay the ones older config files hold.
 */
public enum MobStyle {
    OUTLINE("Outline", false, true), FILL("Fill", true, false), FILLED("Fill + Outline", true, true),
    GLOW("Glow", false, false),
    MOB_OUTLINE("Mob Outline", false, true), MOB_FILL("Mob Fill", true, false), MOB_FILLED("Mob Fill + Outline", true, true);

    public final String label;
    /** Whether the hitbox, or the model, is filled and outlined. Both false for Glow. */
    public final boolean fill, outline;

    MobStyle(String label, boolean fill, boolean outline) {
        this.label = label;
        this.fill = fill;
        this.outline = outline;
    }

    /** A Mob style: drawn on the model. */
    public boolean model() { return ordinal() > GLOW.ordinal(); }

    /** Whether {@code entity}'s hitbox is drawn: a hitbox style, or a Mob style on an invisible mob (no model is drawn for it). */
    public boolean hitbox(Entity entity) { return this != GLOW && (!model() || entity.isInvisible()); }

    public MobStyle step(int dir) {
        MobStyle[] all = values();
        return all[Math.floorMod(ordinal() + dir, all.length)];
    }
}
