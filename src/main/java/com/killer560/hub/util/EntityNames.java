package com.killer560.hub.util;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.WeakHashMap;

/** A named entity's plain text, built once per name instead of on every read. Client thread. */
public final class EntityNames {

    private record Memo(Component source, String plain) {
    }

    private static final Map<Entity, Memo> MEMO = new WeakHashMap<>();

    private EntityNames() {
    }

    /**
     * The custom name without formatting codes, or null when the entity has none. The client keeps the Component a data
     * packet set until the next packet replaces it, so the same object is the same text and a rename is seen at once.
     */
    public static String plain(Entity entity) {
        Component c = entity.getCustomName();
        if (c == null) {
            return null;
        }
        Memo m = MEMO.get(entity);
        if (m == null || m.source() != c) {
            m = new Memo(c, ChatFormatting.stripFormatting(c.getString()));
            MEMO.put(entity, m);
        }
        return m.plain();
    }
}
