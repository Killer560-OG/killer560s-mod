package com.killer560.hub.relay.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ProfileKeyPairManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads the {@code profileKeyPairManager} field directly: mods such as No Chat Reports hook the public getter and
 * return an empty manager, which would break {@link com.killer560.hub.relay.RelayAuth}. RelayAuth falls back to the
 * getter if this mixin did not apply.
 */
@Mixin(Minecraft.class)
public interface MinecraftProfileKeysAccessor {

    @Accessor("profileKeyPairManager")
    ProfileKeyPairManager killer560smod$getProfileKeyPairManager();
}
