package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderConfig;
import com.killer560.hub.pathfinding.IslandDetector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * "Disable fog": forces {@code FogMode.NONE}; also fixes the thick Crimson Isle fog while Night Vision is on.
 * Only a GPU fog selection, nothing sent to the server.
 */
@Mixin(FogRenderer.class)
public abstract class ObjectHiderFogMixin {

    @ModifyVariable(method = "getBuffer", at = @At("HEAD"), argsOnly = true, require = 0)
    private FogRenderer.FogMode killer560smod$objectHider$fogMode(FogRenderer.FogMode mode) {
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        if (cfg.isDisableFog()) return FogRenderer.FogMode.NONE;
        if (cfg.isFixCrimsonIsleFog() && "CRIMSON_ISLE".equals(IslandDetector.graphIsland())) {
            Player player = Minecraft.getInstance().player;
            if (player != null && player.hasEffect(MobEffects.NIGHT_VISION)) return FogRenderer.FogMode.NONE;
        }
        return mode;
    }
}
