package com.killer560.hub.util;

import com.killer560.hub.compat.McEntities;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Where the server last put an entity; the client draws a moving one up to three ticks behind that. */
public final class EntityPos {

    private EntityPos() {
    }

    public static Vec3 server(Entity e) {
        var interp = e.getInterpolation();
        return interp != null && interp.hasActiveInterpolation() ? McEntities.interpolationTarget(interp) : e.position();
    }
}
