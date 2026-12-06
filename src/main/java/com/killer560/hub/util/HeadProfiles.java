package com.killer560.hub.util;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Player-head profiles from a skin texture value, shared by Custom Items and the dungeon sim's armor and masks. */
public final class HeadProfiles {

    /** One resolved profile per texture, built once: a fresh UUID per call would miss the skin cache every frame. */
    private static final Map<String, ResolvableProfile> HEADS = new ConcurrentHashMap<>();

    private HeadProfiles() {
    }

    public static ResolvableProfile of(String texture) {
        if (texture == null || texture.isBlank()) {
            return null;
        }
        return HEADS.computeIfAbsent(texture.trim(), t -> {
            com.google.common.collect.Multimap<String, Property> backing = com.google.common.collect.HashMultimap.create();
            backing.put("textures", new Property("textures", t));
            GameProfile profile = new GameProfile(
                    UUID.nameUUIDFromBytes(t.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "CustomItem",
                    new PropertyMap(backing));
            return ResolvableProfile.createResolved(profile);
        });
    }
}
